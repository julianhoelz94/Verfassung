#!/bin/bash
# Runs once on a private postgres:16 migration container after the old stack stops.
set -euo pipefail
export LC_ALL=C
umask 077
: "${PGHOST:?target host required}" "${PGUSER:?target admin required}" "${PGPASSWORD:?target password required}"
: "${CUTOVER_SOURCE_APP:?source Coolify application ID required}"
[[ ${PGDATABASE:-postgres} == postgres && $CUTOVER_SOURCE_APP =~ ^[a-zA-Z0-9_-]{1,64}$ ]]
[[ $(id -u) == 0 ]]
services=(catalog content amendment identity editor audit document ingestion search)
declare -A canary=([catalog]=countries [content]=articles [amendment]=amendments [identity]=users [editor]=edit_sessions
                   [audit]=audit_events [document]=documents [ingestion]=import_jobs [search]=search_documents)

fail() { echo "PostgreSQL cutover: $*" >&2; exit 1; }
target() { psql -XwqAt -v ON_ERROR_STOP=1 "$@"; }
# Source connections use only the clone's private socket. Ignore target connection settings.
source_pg() { PGHOST="$work/socket" PGPORT=5432 PGUSER=postgres PGPASSWORD='' "$@"; }
copied() { source_pg psql -XwqAt -v ON_ERROR_STOP=1 "$@"; }

work=$(mktemp -d /scratch/atlas-cutover.XXXXXXXX)
chown postgres:postgres "$work"
data=$work/data
cleanup() {
  if [[ -e $data/postmaster.pid ]]; then
    # Keep the scratch directory if the server could not be stopped.
    gosu postgres pg_ctl -D "$data" -m fast -w stop >/dev/null || return
  fi
  rm -rf -- "$work"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
install -d -m 700 -o postgres -g postgres "$work/socket"

control() {
  local dir=/legacy/$1
  # The exact mount must be read-only; an unmounted directory or a writable parent is unsafe.
  awk -v path="$dir" '$5 == path && $6 ~ /(^|,)ro(,|$)/ { found=1 } END {exit !found}' /proc/self/mountinfo ||
    fail "$1 needs a read-only source mount"
  [[ $(cat "$dir/PG_VERSION") == 16 && ! -e $dir/postmaster.pid ]] || fail "$1 is not a stopped PostgreSQL 16 cluster"
  local info
  info=$(pg_controldata "$dir")
  awk -F ': *' -v name="$1" '
    /^Database system identifier:/ { id=$2 }
    /^Database cluster state:/ { state=$2 }
    /^Latest checkpoint location:/ { lsn=$2 }
    /^Latest checkpoint.s TimeLineID:/ { timeline=$2 }
    END { if (state!="shut down" || id !~ /^[0-9]+$/ || lsn !~ /^[A-F0-9]+\/[A-F0-9]+$/ || timeline !~ /^[0-9]+$/) exit 1
          print name, id, lsn, timeline }' <<< "$info" || fail "$1 needs a clean shutdown checkpoint"
}

# Check all sources before touching the destination. Physical copying assumes the stock
# PostgreSQL Docker PGDATA layout; symlinks could point outside the read-only mount.
declare -A source_blocks
for service in "${services[@]}"; do
  dir=/legacy/$service
  control "$service" >> "$work/sources"
  external_link=$(find "$dir" -type l -print -quit)
  [[ -z $external_link ]] || fail "$service contains an external link"
  [[ ! -e $dir/recovery.signal && ! -e $dir/standby.signal ]] || fail "$service has a pending recovery request"
  source_blocks[$service]=$(du -sk "$dir" | awk '{print $1}')
done
[[ $(awk '{print $2}' "$work/sources" | sort -u | wc -l) -eq ${#services[@]} ]] || fail 'source cluster IDs must be distinct'
manifest=$(sha256sum "$work/sources" | awk '{print $1}')
target_id=$(target -d postgres -c 'SELECT system_identifier FROM pg_control_system()')
! awk '{print $2}' "$work/sources" | grep -Fxq "$target_id" || fail 'target is a source cluster'

expected=$(printf '%s_db\n' "${services[@]}" | sort)
actual=$(target -d postgres -c "SELECT datname FROM pg_database WHERE NOT datistemplate AND datname <> 'postgres' ORDER BY datname")
[[ $actual == "$expected" ]] || fail 'target must contain exactly the nine bootstrapped service databases'

# Bind a resume attempt to the exact same application and nine quiesced snapshots.
bind_manifest() {
  target -d postgres -v app="$CUTOVER_SOURCE_APP" -v manifest="$manifest" <<'SQL'
BEGIN;
SELECT pg_advisory_xact_lock(hashtextextended('constitution-atlas/cold-cutover',0));
CREATE TABLE IF NOT EXISTS public.atlas_legacy_cutover (
  singleton boolean PRIMARY KEY CHECK (singleton), source_app text NOT NULL,
  source_manifest text NOT NULL, complete boolean NOT NULL DEFAULT false
);
REVOKE ALL ON public.atlas_legacy_cutover FROM PUBLIC;
INSERT INTO public.atlas_legacy_cutover(singleton, source_app, source_manifest)
VALUES (true, :'app', :'manifest') ON CONFLICT DO NOTHING;
SELECT source_app = :'app' AND source_manifest = :'manifest' AS matches
FROM public.atlas_legacy_cutover WHERE singleton
\gset
\if :matches
UPDATE public.atlas_legacy_cutover SET complete=false WHERE singleton;
COMMIT;
\else
DO $$ BEGIN RAISE EXCEPTION 'Destination is bound to a different legacy source'; END $$;
\endif
SQL
}

# A service receipt is committed in the same SQL transaction as its restore. A crash
# leaves either an empty DB or a complete DB that can be independently verified.
target_state() {
  target -d "${1}_db" -v owner="${1}_owner" <<'SQL'
SELECT CASE
  WHEN current_setting('server_version_num')::integer / 10000 <> 16
    OR (SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname=current_database()) <> :'owner'
    OR EXISTS (SELECT FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid() AND backend_type='client backend')
    THEN 'unexpected'
  WHEN to_regclass('atlas_cutover.receipt') IS NOT NULL THEN 'receipt'
  WHEN EXISTS (SELECT FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND nspname NOT LIKE 'pg\_%')
    OR EXISTS (SELECT FROM pg_class WHERE relnamespace='public'::regnamespace)
    OR EXISTS (SELECT FROM pg_proc WHERE pronamespace='public'::regnamespace)
    OR EXISTS (SELECT FROM pg_type WHERE typnamespace='public'::regnamespace)
    OR EXISTS (SELECT FROM pg_largeobject_metadata)
    OR EXISTS (SELECT FROM pg_extension WHERE extname <> 'plpgsql') THEN 'populated'
  ELSE 'empty' END;
SQL
}
# The coprocess owns one target session for the lifetime of this worker. EOF on
# shell exit releases the advisory lock, including during an interrupted restore.
coproc GUARD { target -d postgres; }
exec {guard_in}>&"${GUARD[1]}" {guard_out}<&"${GUARD[0]}"
printf '%s\n' "SELECT pg_try_advisory_lock(hashtextextended('constitution-atlas/copy-worker',0));" >&"$guard_in"
read -r locked <&"$guard_out"
[[ $locked == t ]] || fail 'another copy worker is active on the destination'
# An interrupted re-verification of a previously completed copy must close
# the runtime gate until this worker has verified it again.
marker=$(target -d postgres -c "SELECT to_regclass('public.atlas_legacy_cutover') IS NOT NULL")
if [[ $marker == t ]]; then bind_manifest >/dev/null; fi
total=0
largest=0
for service in "${services[@]}"; do
  state=$(target_state "$service")
  if [[ $state == receipt && $marker == t ]]; then continue; fi
  [[ $state == empty ]] || fail "$service destination must be idle, correctly owned and empty or resumable"
  blocks=${source_blocks[$service]}
  total=$((total + blocks))
  if (( blocks > largest )); then largest=$blocks; fi
done
available=$(df -Pk "$work" | awk 'END {print $4}')
# Managed test deployments normally place writable container layers and named volumes
# on one Docker data filesystem. Allow for a clone, all restored data, WAL/index
# creation and a minimum free margin. Separate target disks need their own capacity check.
required=$((largest + total + total / 2 + 262144))
(( available > required )) || fail "shared disk capacity check needs ${required} KiB, ${available} KiB available"
if [[ $marker == f ]]; then bind_manifest >/dev/null; fi

counts() {
  local side=$1 service=$2
  "$side" -d "${service}_db" <<'SQL'
SET TIME ZONE 'UTC';
SET DateStyle = 'ISO, YMD';
SET IntervalStyle = 'postgres';
SET bytea_output = 'hex';
SET extra_float_digits = 3;
-- An order-independent fingerprint streams through each table and detects changed
-- values even when counts match. Both scans execute on PG16 on the same host.
SELECT format($query$SELECT %L, count(*), coalesce(sum(hashtextextended(row_to_json(t)::text, 0)), 0)
                       FROM %I.%I AS t$query$, tablename, schemaname, tablename)
FROM pg_tables WHERE schemaname='public' ORDER BY tablename COLLATE "C"
\gexec
SELECT format('SELECT %L, last_value, is_called FROM %I.%I',sequencename,schemaname,sequencename)
FROM pg_sequences WHERE schemaname='public' ORDER BY sequencename COLLATE "C"
\gexec
SELECT md5(string_agg(row_to_json(f)::text, E'\n' ORDER BY installed_rank)) FROM public.flyway_schema_history f;
SQL
}

start_clone() {
  local service=$1
  local source=/legacy/$service
  cp -a "$source/." "$data"
  [[ $(control "$service") == "$(grep "^$service " "$work/sources")" ]] || fail "$service changed during copy"
  # Only the cloned data files participate. Disable legacy hooks/listeners and conf includes.
  : > "$data/postgresql.auto.conf"
  cat > "$data/postgresql.conf" <<EOF
listen_addresses = ''
port = 5432
unix_socket_directories = '$work/socket'
archive_mode = off
autovacuum = off
default_transaction_read_only = on
EOF
  printf '%s\n' 'local all postgres trust' > "$data/pg_hba.conf"
  chown -R postgres:postgres "$data"
  chmod 700 "$data"
  gosu postgres pg_ctl -D "$data" -l "$work/server.log" -w start >/dev/null
}

restore() {
  local service=$1 db=${1}_db
  # No uncompressed dump is staged. EOF without COMMIT rolls the entire restore
  # back if pg_dump fails, and ON_ERROR_STOP aborts on the first destination error.
  {
    printf 'BEGIN;\nSET LOCAL ROLE "%s_owner";\n' "$service"
    if ! source_pg pg_dump -w --no-owner -d "$db"; then return 1; fi
    cat <<'SQL'
RESET ROLE;
CREATE SCHEMA atlas_cutover;
REVOKE ALL ON SCHEMA atlas_cutover FROM PUBLIC;
CREATE TABLE atlas_cutover.receipt (manifest text PRIMARY KEY, counts_digest text NOT NULL);
INSERT INTO atlas_cutover.receipt VALUES (:'manifest', :'digest');
COMMIT;
SQL
  } | target -d "$db" -v manifest="$manifest" -v digest="$digest" >/dev/null
}

for service in "${services[@]}"; do
  echo "Verifying legacy $service"
  db=${service}_db
  state=$(target_state "$service")
  case "$state" in
    empty)
      start_clone "$service"
      exists=$(copied -d "$db" -v canary="public.${canary[$service]}" <<'SQL'
SELECT to_regclass(:'canary') IS NOT NULL AND count(*) > 0 AND bool_and(success) FROM public.flyway_schema_history;
SQL
)
      [[ $exists == t ]] || fail "$service source lacks its schema or successful Flyway history"
      counts copied "$service" > "$work/source-counts"
      digest=$(sha256sum "$work/source-counts" | awk '{print $1}')
      restore "$service"
      gosu postgres pg_ctl -D "$data" -m fast -w stop >/dev/null
      rm -rf -- "$data"
      ;;
    receipt) ;; # Same source checkpoints; its verified digest was committed with the original restore.
    *) fail "$service destination changed during copy";;
  esac
  counts target "$service" > "$work/target-counts"
  actual_digest=$(sha256sum "$work/target-counts" | awk '{print $1}')
  receipt=$(target -d "$db" -c 'SELECT manifest,counts_digest FROM atlas_cutover.receipt')
  [[ $receipt == "$manifest|$actual_digest" ]] || fail "$service target differs from its verified source receipt"
done

permissions=$(target -d audit_db <<'SQL'
SELECT bool_and(has_database_privilege(r.oid,d.oid,'CONNECT') =
                 (d.datname = regexp_replace(r.rolname,'_owner$','_db') OR (r.rolname='audit_runtime' AND d.datname='audit_db')))
FROM pg_roles r CROSS JOIN pg_database d
WHERE (r.rolname LIKE '%\_owner' AND r.rolname <> 'pg_database_owner' OR r.rolname='audit_runtime')
  AND NOT d.datistemplate AND d.datname <> 'postgres';
SELECT has_schema_privilege('audit_runtime','public','USAGE')
  AND has_table_privilege('audit_runtime','public.audit_events','SELECT')
  AND has_table_privilege('audit_runtime','public.audit_events','INSERT')
  AND NOT has_table_privilege('audit_runtime','public.audit_events','UPDATE,DELETE,TRUNCATE,TRIGGER,REFERENCES')
  AND NOT has_schema_privilege('audit_runtime','public','CREATE');
SQL
)
[[ $permissions == $'t\nt' ]] || fail 'destination database or Audit privileges are incorrect'
for service in "${services[@]}"; do control "$service"; done > "$work/final-sources"
cmp "$work/sources" "$work/final-sources" || fail 'legacy source changed during cutover'
completed_app=$(target -d postgres -v app="$CUTOVER_SOURCE_APP" -v manifest="$manifest" <<'SQL'
UPDATE public.atlas_legacy_cutover SET complete=true
WHERE singleton AND source_app=:'app' AND source_manifest=:'manifest' RETURNING source_app;
SQL
)
[[ $completed_app == "$CUTOVER_SOURCE_APP" ]] || fail 'destination completion receipt was lost'
echo 'All nine legacy databases restored and verified.'
