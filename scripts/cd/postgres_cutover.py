"""Operate the one-time shared PostgreSQL cutover on an existing Coolify test application."""

import json
import secrets
import subprocess
import time

import yaml

from release import PUBLIC_URLS, SHA, UUID

NORMAL_COMPOSE = "/docker-compose.coolify.yml"
BRIDGE_COMPOSE = "/docker-compose.postgres-migration.coolify.yml"
SERVICES = ("catalog", "content", "amendment", "document", "identity", "editor", "search", "ingestion", "audit")
OWNER_SECRETS = {name.upper() + "_DB_PASSWORD" for name in SERVICES}
PLAN = "ATLAS_TEST_POSTGRES_CUTOVER"
COPIED = "ATLAS_TEST_POSTGRES_COPIED"


def storage_inventory(api, application):
    data = api.request("GET", f"/applications/{application}/storages")
    rows = data.get("persistent_storages") if isinstance(data, dict) else None
    if not isinstance(rows, list) or any(not isinstance(row, dict) for row in rows):
        raise ValueError("Coolify did not return this application's persistent storage inventory")
    return rows


def legacy_storage_names(application):
    return {f"{application}_{name}-db-data" for name in SERVICES}


def require_legacy_inventory(api, application):
    rows = storage_inventory(api, application)
    expected = legacy_storage_names(application)
    if any(row.get("name") == f"{application}_postgres-data" for row in rows):
        raise ValueError("Legacy test application already has a shared PostgreSQL storage entry; verify its history")
    matches = [row for row in rows if row.get("name") in expected]
    if ({row["name"] for row in matches} != expected or len(matches) != len(expected)
            or any(row.get("mount_path") != "/var/lib/postgresql/data" or row.get("host_path") for row in matches)):
        raise ValueError("The nine legacy PostgreSQL named volumes were not verified on the selected test application")


def journal(settings, application):
    def read(key):
        if key not in settings:
            return None
        try:
            record = json.loads(settings[key]["comment"])
            if (record["app"] == application and SHA.fullmatch(record["previous"])
                    and SHA.fullmatch(record["target"]) and type(record["setup"]) is bool
                    and set(record) == {"app", "previous", "target", "setup"}):
                return record
        except (ValueError, KeyError, TypeError):
            pass
        raise ValueError("The existing test cutover record does not match this application")

    plan = read(PLAN)
    copied = read(COPIED)
    if copied and copied != plan:
        raise ValueError("The completed test copy record does not match its cutover plan")
    return plan, copied


def write_record(api, path, key, record):
    api.request("POST", path, {"key": key, "value": "recorded", "is_literal": True,
                               "comment": json.dumps(record, separators=(",", ":"))})


def revision_topology(sha):
    if not SHA.fullmatch(sha or ""):
        raise ValueError("Missing deployed Git commit")
    result = subprocess.run(["git", "show", sha + ":docker-compose.coolify.yml"], capture_output=True, text=True)
    if result.returncode:
        raise ValueError("Cannot inspect the deployed commit's Compose definition in the repository history")
    compose = yaml.safe_load(result.stdout)
    services = compose["services"]
    if "postgres" in services and "postgres-bootstrap" in services and all(name + "-db" not in services for name in SERVICES):
        if "postgres-data:/var/lib/postgresql/data" in services["postgres"].get("volumes", []):
            return "shared"
    for name in SERVICES:
        database = services.get(name + "-db", {})
        if (database.get("image") != "postgres:16"
                or database.get("environment", {}).get("POSTGRES_DB") != name + "_db"
                or name + "-db-data:/var/lib/postgresql/data" not in database.get("volumes", [])):
            raise ValueError("The deployed commit has an unsupported PostgreSQL topology")
    return "legacy"


def bridge_key(deployment):
    if not isinstance(deployment, str) or not UUID.fullmatch(deployment):
        raise ValueError("A migration deployment has an invalid identifier")
    return "ATLAS_TEST_POSTGRES_BRIDGE_" + deployment.upper().replace("-", "_")


def latest_deployment(api, application, known_bridges=(), successful=False):
    result = api.request("GET", f"/deployments/applications/{application}?take=100")
    rows = result.get("deployments") if isinstance(result, dict) else None
    if not isinstance(rows, list) or not rows or any(not isinstance(row, dict) for row in rows):
        raise ValueError("The existing test application has no verifiable deployment history")
    if any(row.get("status") not in {"finished", "failed", "cancelled-by-user", "cancelled", "skipped"}
           and not (row is rows[0] and row.get("deployment_uuid") in known_bridges) for row in rows):
        raise ValueError("A deployment is in progress or has unknown status; wait before retrying the cutover")
    if rows[0].get("pull_request_id") not in {0, "0", None}:
        raise ValueError("A preview deployment cannot be used as the migration source")
    if successful:
        for row in rows:
            if row.get("status") == "finished" and row.get("pull_request_id") in {0, "0", None}:
                return row
        raise ValueError("No successful application release could be verified in the recent deployment history")
    return rows[0]


def stop_and_wait(api, application, timeout=300, sleep=time.sleep, now=time.monotonic):
    path = f"/applications/{application}"
    api.request("POST", path + "/stop?docker_cleanup=false", deploy=True)
    deadline = now() + timeout
    while now() < deadline:
        app = api.request("GET", path)
        if app.get("status", "").split(":", 1)[0] == "exited":
            return
        sleep(5)
    raise TimeoutError("The legacy test application did not confirm a stop; no migration was started")


def normal_mode(api, project, application, manifest, app, settings):
    prod_receipt = "ATLAS_PROD_POSTGRES_REQUIRE_RECEIPT"
    if manifest["environment"] == "prod" and prod_receipt in settings:
        if settings[prod_receipt].get("comment") != application:
            raise ValueError("The production migration record belongs to a different application")
        return "require-copy"
    if manifest["environment"] == "test":
        plan, copied = journal(settings, application)
        if copied:
            last = latest_deployment(api, application, successful=True)
            if revision_topology(last.get("commit")) != "shared" or revision_topology(app.get("git_commit_sha")) != "shared":
                raise ValueError("The test application returned to legacy storage after migration; reconcile it before redeploying")
            return "require-copy"
        if plan or app.get("docker_compose_location") == BRIDGE_COMPOSE:
            raise ValueError("An unfinished test PostgreSQL migration must resume with --migrate-test-postgres")
    inventory = storage_inventory(api, application)
    legacy_keys = tuple(f"{service}-db-data" for service in SERVICES)
    if any(str(row.get("name", "")).endswith(legacy_keys) for row in inventory):
        if manifest["environment"] == "test":
            raise ValueError("Select --migrate-test-postgres to move the existing test databases")
        # Remember the receipt requirement even after Coolify reparses the new topology.
        api.request("POST", f"/projects/{project}/environments/prod/envs",
                    {"key": prod_receipt, "value": "recorded", "comment": application, "is_literal": True})
        return "require-copy"
    shared_name = f"{application}_postgres-data"
    if any(row.get("name") == shared_name and row.get("mount_path") == "/var/lib/postgresql/data"
           and not row.get("host_path") for row in inventory):
        return "operator"
    history = api.request("GET", f"/deployments/applications/{application}?take=1")
    if not isinstance(history, dict) or history.get("count") != 0 or history.get("deployments") != []:
        raise ValueError("Cannot verify an empty new installation or an existing shared PostgreSQL volume")
    return "operator"


def migrate(api, project, application, manifest, app, settings, read_setup, deploy_bridge, wait_bridge):
    if manifest["environment"] != "test" or manifest["public_url"] != PUBLIC_URLS["test"]:
        raise ValueError("Automatic PostgreSQL migration is restricted to the test deployment")
    plan, copied = journal(settings, application)
    sha = manifest["source_sha"]
    path = f"/projects/{project}/environments/test/envs"
    location = app.get("docker_compose_location")
    revision = app.get("git_commit_sha")
    state = app.get("status", "").split(":", 1)[0]
    if location not in {NORMAL_COMPOSE, BRIDGE_COMPOSE} or app.get("git_branch") != "main":
        raise ValueError("The existing test application has an unexpected source configuration")
    if any(app.get("settings", {}).get(key) is not False for key in
           ("is_auto_deploy_enabled", "is_preview_deployments_enabled")):
        raise ValueError("Automatic and preview deployments must be disabled on the source application")
    known_bridges = {item["comment"] for key, item in settings.items()
                     if key.startswith("ATLAS_TEST_POSTGRES_BRIDGE_") and isinstance(item.get("comment"), str)
                     and key == bridge_key(item["comment"])}
    latest = latest_deployment(api, application, known_bridges if location == BRIDGE_COMPOSE else ())
    if plan and plan["target"] != sha:
        raise ValueError("An existing test migration belongs to a different release; resume its original tag")
    if copied:
        active = latest_deployment(api, application, successful=True)
        if revision != sha or latest.get("commit") != sha or active.get("commit") != sha:
            raise ValueError("The application revision no longer matches the completed test cutover")
        return plan["setup"]

    if not plan:
        if (location != NORMAL_COMPOSE or not SHA.fullmatch(revision or "") or revision == sha
                or state != "running" or latest.get("status") != "finished" or latest.get("commit") != revision):
            raise ValueError("The migration needs the running legacy test release and its matching successful deployment")
        if revision_topology(revision) != "legacy":
            raise ValueError("The previous release does not use the nine legacy PostgreSQL databases")
        require_legacy_inventory(api, application)
        plan = {"app": application, "previous": revision, "target": sha, "setup": read_setup(manifest["public_url"])}
        if type(plan["setup"]) is not bool:
            raise RuntimeError("Cannot capture the legacy site's setup state")
        # All checks run before writing secrets, recording the plan, or requesting a stop.
        for key in sorted(OWNER_SECRETS - settings.keys()):
            api.request("POST", path, {"key": key, "value": secrets.token_urlsafe(48), "is_literal": True,
                                       "is_shown_once": True})
        write_record(api, path, PLAN, plan)
    elif OWNER_SECRETS - settings.keys():
        raise ValueError("Existing cutover credentials are missing; recover them before resuming")

    if location == NORMAL_COMPOSE:
        # Secret creation and the public setup probe can take time. Recheck the live
        # pin and queue immediately before quiescing the old application.
        live = api.request("GET", f"/applications/{application}")
        latest = latest_deployment(api, application)
        state = live.get("status", "").split(":", 1)[0]
        if (live.get("docker_compose_location") != NORMAL_COMPOSE or live.get("git_commit_sha") != revision
                or revision != plan["previous"] or latest.get("commit") != revision or latest.get("status") != "finished"):
            raise ValueError("Legacy release changed after the cutover was recorded")
        require_legacy_inventory(api, application)
        if state == "running":
            stop_and_wait(api, application)
        elif state != "exited":
            raise ValueError("Cannot confirm that the legacy application is stopped")
    elif revision != sha:
        raise ValueError("The migration-only application is pinned to an unexpected Git revision")

    # The bridge's terminal service depends on the copy's successful exit. Each retry
    # checks the durable SQL receipt and source identities before it can return success.
    deployment = latest.get("deployment_uuid")
    if (location == BRIDGE_COMPOSE and latest.get("commit") == sha and deployment in known_bridges
            and latest.get("status") in {"queued", "in_progress", "pending", "running", "finished"}):
        wait_bridge(deployment)
    else:
        def record_bridge(deployment_uuid):
            api.request("POST", path, {"key": bridge_key(deployment_uuid), "value": "recorded",
                                       "comment": deployment_uuid, "is_literal": True})
        deploy_bridge(record_bridge)
    write_record(api, path, COPIED, plan)
    return plan["setup"]
