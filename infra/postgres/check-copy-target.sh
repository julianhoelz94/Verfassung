#!/bin/sh
# The application services start only after this check and database provisioning.
set -eu
case "${COPY_TARGET_MODE:?Missing database cutover mode}" in
    operator)
        # A manually prepared cluster can have no receipt. A previous automated
        # attempt must still finish before any application can write to it.
        receipt=$(psql -XAtqw -v ON_ERROR_STOP=1 -c "SELECT to_regclass('public.atlas_legacy_cutover') IS NOT NULL")
        if [ "$receipt" = f ]; then exit 0; fi
        ;;
    require-copy) ;;
    *) echo "Unrecognized database cutover mode" >&2; exit 1 ;;
esac

case "${CUTOVER_SOURCE_APP:-}" in
    ''|unconfigured) echo "Missing source application for the database cutover" >&2; exit 1 ;;
esac
complete=$(psql -XAtqw -v ON_ERROR_STOP=1 -v app="$CUTOVER_SOURCE_APP" <<'SQL'
SELECT complete FROM public.atlas_legacy_cutover WHERE singleton AND source_app = :'app';
SQL
)
if [ "$complete" != t ]; then
    echo "The database cutover for this application has no completed receipt" >&2
    exit 1
fi
