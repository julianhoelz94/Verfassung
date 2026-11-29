# Move an existing Coolify installation to shared PostgreSQL

This is the operator-led production procedure. The existing **test** application has a dedicated automated migration in the manual release workflow. [Manual deployment](../manual-deployment.md)

The new release runs one PostgreSQL 16 instance per Coolify application. Each service keeps its database name and Flyway history. An existing installation needs a logical dump and restore from each of its nine old volumes. Selecting a fresh shared volume and running the application against it would start an empty site.

## Prepare the maintenance window

Take a PostgreSQL-consistent host backup covering all nine legacy volumes, the application's encryption keys and Coolify's configuration. Verify that the backup can be restored on an isolated host. Rehearse the cutover with that recovered installation. Work on one environment at a time. Record the existing release, Coolify application, database container IDs and mounted volume names. Preserve the existing `IDENTITY_MFA_ENCRYPTION_KEY`, Audit runtime password, database credentials and Coolify settings. Record a published document/version ID and a known search result for verification. Allow disk space for all nine dumps, the populated destination volume, PostgreSQL WAL and index builds, and the original volumes together. Check each backing filesystem when these are on separate devices.

Use Bash on the Docker host with the new release checked out. Read the existing production application UUID from **Projects → Constitution Atlas → prod**. Set `app_uuid` to that UUID and `old_project` to its exact Compose project label from the host. Coolify's managed Compose parser gives the new logical volume `postgres-data` the physical name `<application UUID>_postgres-data`. This cutover requires the same application's existing volumes to use that prefix. If they differ, stop and inspect the installed Coolify parser and resolved Compose before creating storage. The example discovers only database containers belonging to the selected project. Confirm the IDs and mounts against the recorded environment before proceeding.

```bash
set -euo pipefail
umask 077
: "${old_project:?Set the existing Compose project label}"
: "${app_uuid:?Set the existing production Coolify application UUID}"
[[ $app_uuid =~ ^[a-zA-Z0-9_-]+$ ]]
target_volume=${app_uuid}_postgres-data
services=(catalog content amendment identity editor audit document ingestion search)
declare -A old
for service in "${services[@]}"; do
  old[$service]=$(docker ps -q --filter "label=com.docker.compose.project=$old_project" \
    --filter "label=com.docker.compose.service=$service-db")
  [[ ${old[$service]} =~ ^[0-9a-f]{12}$ ]]
  mounted=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql/data"}}{{.Type}} {{.Name}}{{end}}{{end}}' "${old[$service]}")
  [[ $mounted == "volume ${app_uuid}_${service}-db-data" ]]
  printf '%s  %s\n' "$service" "$mounted"
done
```

To measure the change in idle database RAM, record `docker stats --no-stream "${old[@]}"` during a quiet period before stopping writers. After cutover, record the same metric for the shared PostgreSQL container after the services have warmed up under comparable traffic. Compare the sum of the nine former containers with the new container and check the host's available RAM with `free -h` on both occasions.

Block incoming traffic at the upstream proxy for the maintenance window. Pause any deployment or scheduled job that restarts containers. Stop this environment's nine `*-service` containers, the gateway, MCP server and edge proxy. Leave the nine source databases running. Confirm there are no other writers, including import jobs and outbox workers. Keep this write freeze through the final dumps, restore and offline checks.

## Dump and record the source

The following commands create a new private backup directory. The table counts cover every ordinary table in `public`, including Flyway history. Keep the complete directory in a protected backup location independent of the new volume.

```bash
backup=$(mktemp -d "${TMPDIR:-/tmp}/atlas-cutover.XXXXXXXX")
table_counts() {
  docker exec -i "$1" psql -XqAt --set ON_ERROR_STOP=1 -U postgres -d "$2" <<'SQL'
SELECT format('SELECT %L, count(*) FROM %I.%I', tablename, schemaname, tablename)
  FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename
\gexec
SELECT 'flyway_digest', md5(string_agg(row_to_json(f)::text, E'\n' ORDER BY installed_rank))
FROM public.flyway_schema_history f;
SQL
}
for service in "${services[@]}"; do
  db=${service}_db
  table_counts "${old[$service]}" "$db" > "$backup/$service.counts"
  grep -Eq '^flyway_schema_history\|[1-9][0-9]*$' "$backup/$service.counts"
  docker exec "${old[$service]}" pg_dump -U postgres -Fc -d "$db" > "$backup/$service.dump"
  docker exec -i "${old[$service]}" pg_restore --list < "$backup/$service.dump" > /dev/null
done
(cd "$backup" && sha256sum -- *.dump > SHA256SUMS && sha256sum --check SHA256SUMS)
```

## Restore before starting the release

Prepare independent stable passwords for all nine database owners. Load `POSTGRES_PASSWORD` into the shell environment from the secret store. Set `bootstrap_env` to a protected Docker `--env-file` containing `PGPASSWORD` (the same PostgreSQL administrator password), `AUDIT_RUNTIME_PASSWORD`, and the nine `<SERVICE>_DB_PASSWORD` values from the deployment guide. Keep this file outside the repository. The staging container uses loopback only and mounts the new environment-specific volume. The target name is fixed by the production application UUID. An existing target could contain data from an earlier deployment or restore. Stop and inspect its ownership and backup history if it already exists.

```bash
: "${POSTGRES_PASSWORD:?Load the cluster administrator password}"
export POSTGRES_PASSWORD
: "${bootstrap_env:?Set the private bootstrap env file path}"
if docker volume inspect "$target_volume" >/dev/null 2>&1; then
  echo 'The managed destination already exists. Preserve it and inspect its contents before continuing.' >&2
  exit 1
fi
source_volume=${app_uuid}_catalog-db-data
project_label=$(docker volume inspect --format '{{index .Labels "com.docker.compose.project"}}' "$source_volume")
logical_label=$(docker volume inspect --format '{{index .Labels "com.docker.compose.volume"}}' "$source_volume")
[[ $project_label == "$old_project" ]]
case "$logical_label" in
  catalog-db-data) target_label=postgres-data ;;
  "${app_uuid}_catalog-db-data") target_label=$target_volume ;;
  *) echo 'Unrecognized source volume labels. Check the resolved Coolify Compose project.' >&2; exit 1 ;;
esac
docker volume create --label "com.docker.compose.project=$project_label" \
  --label "com.docker.compose.volume=$target_label" "$target_volume"
staging=$(docker run -d --network none --env POSTGRES_PASSWORD \
  --mount "type=volume,source=$target_volume,target=/var/lib/postgresql/data" postgres:16)
for attempt in {1..60}; do
  if docker exec "$staging" pg_isready -h 127.0.0.1 -U postgres; then break; fi
  sleep 1
done
docker exec -i --env-file "$bootstrap_env" -e PGHOST=127.0.0.1 -e PGDATABASE=postgres \
  -e PGUSER=postgres "$staging" sh < infra/postgres/init-service-databases.sh
(cd "$backup" && sha256sum --check SHA256SUMS)
for service in "${services[@]}"; do
  db=${service}_db
  docker exec -i "$staging" pg_restore -U postgres --role="${service}_owner" \
    --no-owner --exit-on-error --single-transaction -d "$db" < "$backup/$service.dump"
  table_counts "$staging" "$db" > "$backup/$service.restored-counts"
  diff -u "$backup/$service.counts" "$backup/$service.restored-counts"
done
```

Restoring with `--role` and `--no-owner` assigns application objects to the destination owner. The archive retains grants, including Audit runtime access. Verify cross-database isolation and the restored Audit grants. Both queries must return `t`. They use privilege checks and leave the restored contents intact.

```bash
docker exec -i "$staging" psql -XAt -U postgres -d audit_db --set ON_ERROR_STOP=1 <<'SQL'
SELECT bool_and(has_database_privilege(r.oid, d.oid, 'CONNECT') =
                (r.rolname = replace(d.datname, '_db', '_owner')
                 OR (r.rolname = 'audit_runtime' AND d.datname = 'audit_db')))
  FROM pg_roles r CROSS JOIN pg_database d
 WHERE r.rolname IN ('catalog_owner','content_owner','amendment_owner','identity_owner',
                     'editor_owner','audit_owner','document_owner','ingestion_owner',
                     'search_owner','audit_runtime')
   AND d.datname IN ('catalog_db','content_db','amendment_db','identity_db','editor_db',
                     'audit_db','document_db','ingestion_db','search_db');
SELECT has_schema_privilege('audit_runtime', 'public', 'USAGE')
   AND has_table_privilege('audit_runtime', 'public.audit_events', 'SELECT')
   AND has_table_privilege('audit_runtime', 'public.audit_events', 'INSERT')
   AND NOT has_table_privilege('audit_runtime', 'public.audit_events', 'UPDATE,DELETE,TRUNCATE');
SQL
```

A failed check or interrupted restore leaves the source recovery point intact. Keep the destination and its diagnostic evidence. Recover the old release using its original volumes, or rehearse the correction on an isolated copy before replacing the destination. Production has a fixed target volume name.

After all nine archives, row counts, Flyway histories and grants have been verified, issue the completion receipt on this staging instance. It binds the source UUID and verified archive set to the restored cluster. The runtime bootstrap checks that UUID before starting the upgraded application. Creating a fresh receipt table deliberately fails if a prior receipt is present.

```bash
(cd "$backup" && sha256sum --check SHA256SUMS)
for service in "${services[@]}"; do
  table_counts "$staging" "${service}_db" > "$backup/$service.restored-counts"
  diff -u "$backup/$service.counts" "$backup/$service.restored-counts"
done
manifest=$(sha256sum "$backup/SHA256SUMS" | awk '{print $1}')
docker exec -i "$staging" psql -X -U postgres -d postgres --set ON_ERROR_STOP=1 \
  -v app="$app_uuid" -v manifest="$manifest" <<'SQL'
BEGIN;
CREATE TABLE public.atlas_legacy_cutover (
  singleton boolean PRIMARY KEY CHECK (singleton),
  source_app text NOT NULL, source_manifest text NOT NULL,
  complete boolean NOT NULL DEFAULT false
);
REVOKE ALL ON public.atlas_legacy_cutover FROM PUBLIC;
INSERT INTO public.atlas_legacy_cutover(singleton, source_app, source_manifest, complete)
VALUES (true, :'app', :'manifest', true);
COMMIT;
SQL
```

## Cut over and retain a rollback point

1. Stop and remove only the staging **container** (`docker stop "$staging"` followed by `docker rm "$staging"`). Preserve its named volume. Stop the old database containers to reclaim their idle RAM and keep their volumes. Confirm no active container mounts the destination before letting the new PostgreSQL instance start.
2. In the selected production Coolify environment, set the nine matching owner passwords. Retain the same Coolify application UUID so the runtime mounts the restored managed volume. Keep the existing MFA key and application secrets. Run the normal manual release with prepopulate disabled. Leave the maintenance gate active.
3. Verify the new `postgres` container mounts the exact restored volume at `/var/lib/postgresql/data`. Check bootstrap completion, service health, Flyway validation, a known version and attachment, search results, and authentication/MFA through operator access. The setup wizard on a previously configured site indicates the wrong state. Keep it closed and check the volume and Identity database. Allow CD's HTTPS probe through the maintenance gate or verify its result independently if that gate blocks it.
4. Reopen traffic after verification. Add the shared volume and all database credentials to the host backup and restore drill. Retain the pre-cutover archives and all old named volumes until the verified recovery and retention period ends.

Before the new application starts writing, rollback consists of remounting the original nine volumes with the prior release and credentials. Once the new application starts, background jobs can write even while public traffic is closed. For a rollback after that point, freeze writers again, preserve the shared cluster and reconcile new data and migration compatibility before switching. Reusing old volumes alone would lose every write made since cutover.
