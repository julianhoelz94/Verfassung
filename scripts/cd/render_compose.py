#!/usr/bin/env python3
"""Generate the prebuilt-image Coolify definition from the canonical service wiring."""

import argparse
import copy
from pathlib import Path

import yaml

from release import image_paths, image_variable


class ComposeDumper(yaml.SafeDumper):
    pass


def represent_string(dumper, value):
    return dumper.represent_scalar("tag:yaml.org,2002:str", value, style="|" if "\n" in value else None)


ComposeDumper.add_representer(str, represent_string)


def environment_map(value):
    if isinstance(value, dict):
        return value.copy()
    return dict(item.split("=", 1) for item in (value or []))


MASKED = "unavailable-in-this-service"
APPLICATION_SECRETS = (
    "EDITOR_SERVICE_TOKEN", "INGESTION_PUBLISH_TOKEN", "INGESTION_AUDIT_TOKEN", "INGESTION_SEARCH_TOKEN",
    "IDENTITY_AUDIT_TOKEN", "IDENTITY_MFA_ENCRYPTION_KEY", "PROD_ADMIN_PASSWORD", "SMTP_PASSWORD",
    "MCP_CURSOR_SECRET",
)


def consolidate_databases(root, document, migration):
    services = document["services"]
    databases = [name for name in services if name.endswith("-db")]
    admin_password = "${POSTGRES_PASSWORD:?Set the PostgreSQL administrator password}"
    bootstrap_environment = {
        "PGHOST": "postgres", "PGDATABASE": "postgres", "PGUSER": "postgres",
        "PGPASSWORD": admin_password,
        "AUDIT_RUNTIME_PASSWORD": "${AUDIT_RUNTIME_PASSWORD:?Set a separate Audit runtime password}",
    }
    for database in databases:
        name = database.removesuffix("-db")
        service = services[name + "-service"]
        env = service["environment"]
        password_key = name.upper() + "_DB_PASSWORD"
        password = "${" + password_key + ":?Set the " + name + " database owner password}"
        bootstrap_environment[password_key] = password
        env["SPRING_DATASOURCE_URL"] = f"jdbc:postgresql://postgres:5432/{name}_db"
        # Nine pools share PostgreSQL's default 100 connections. Leave 28 for
        # migrations and maintenance; idle services keep a single warm connection.
        env["SPRING_DATASOURCE_HIKARI_MINIMUMIDLE"] = "1"
        env["SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE"] = "8"
        if name == "audit":
            env["SPRING_DATASOURCE_PASSWORD"] = bootstrap_environment["AUDIT_RUNTIME_PASSWORD"]
            env["AUDIT_RUNTIME_PASSWORD"] = env["SPRING_DATASOURCE_PASSWORD"]
            env["SPRING_FLYWAY_USER"] = "audit_owner"
            env["SPRING_FLYWAY_PASSWORD"] = password
            env["AUDIT_RUNTIME_ROLE_PREPROVISIONED"] = "true"
        else:
            env["SPRING_DATASOURCE_USERNAME"] = name + "_owner"
            env["SPRING_DATASOURCE_PASSWORD"] = password
        del service["depends_on"][database]
        service["depends_on"]["postgres-bootstrap"] = {"condition": "service_completed_successfully"}
        del services[database]
        del document["volumes"][database + "-data"]

    document["volumes"]["postgres-data"] = None
    services["postgres"] = {
        "image": "postgres:16", "restart": "unless-stopped",
        "environment": {"POSTGRES_PASSWORD": admin_password},
        "volumes": ["postgres-data:/var/lib/postgresql/data"],
        "healthcheck": {
            "test": ["CMD", "pg_isready", "-h", "127.0.0.1", "-U", "postgres", "-d", "postgres"],
            "interval": "5s", "timeout": "3s", "retries": 20, "start_period": "5s",
        },
    }
    # A Coolify release uses only images and named volumes. Embed the script so a
    # checkout on the Docker host is unnecessary. Compose consumes one dollar sign.
    bootstrap = (root / "infra/postgres/init-service-databases.sh").read_text()
    if not migration:
        bootstrap_environment.update({
            "COPY_TARGET_MODE": "${COPY_TARGET_MODE:?Select the database cutover mode}",
            "CUTOVER_SOURCE_APP": "${CUTOVER_SOURCE_APP:-unconfigured}",
        })
        guard = (root / "infra/postgres/check-copy-target.sh").read_text()
        bootstrap = "(\n" + guard + "\n)\n" + bootstrap
    services["postgres-bootstrap"] = {
        "image": services["postgres"]["image"], "restart": "no",
        "environment": bootstrap_environment,
        "depends_on": {"postgres": {"condition": "service_healthy"}},
        "entrypoint": ["/bin/sh", "-ec"], "command": [bootstrap.replace("$", "$$")],
    }

    if migration:
        configure_migration(root, document, databases)
    # Coolify injects its .env into every container. A nonempty literal per key
    # overrides that file even on versions that expand empty values from .env.
    protected = ["POSTGRES_PASSWORD", "AUDIT_RUNTIME_PASSWORD", *APPLICATION_SECRETS,
                 *(name.removesuffix("-db").upper() + "_DB_PASSWORD" for name in databases)]
    for service in document["services"].values():
        environment = service.setdefault("environment", {})
        for key in protected:
            environment.setdefault(key, MASKED)


def configure_migration(root, document, databases):
    services = {name: document["services"][name] for name in ("postgres", "postgres-bootstrap")}
    document["services"] = services
    document["volumes"] = {"postgres-data": None, **{name + "-data": None for name in databases}}
    document["networks"] = {"cutover": {"internal": True}}
    copy_script = (root / "infra/postgres/copy-legacy-databases.sh").read_text()
    services["postgres-copy"] = {
        "image": services["postgres"]["image"], "restart": "no",
        "environment": {
            "PGHOST": "postgres", "PGDATABASE": "postgres", "PGUSER": "postgres",
            "PGPASSWORD": services["postgres-bootstrap"]["environment"]["PGPASSWORD"],
            "CUTOVER_SOURCE_APP": "${CUTOVER_SOURCE_APP:?Select the source application for this test cutover}",
        },
        "depends_on": {"postgres-bootstrap": {"condition": "service_completed_successfully"}},
        "volumes": [f"{name}-data:/legacy/{name.removesuffix('-db')}:ro" for name in databases],
        # Docker creates /scratch in this disposable container's writable layer.
        "working_dir": "/scratch",
        "entrypoint": ["/bin/bash", "-ec"], "command": [copy_script.replace("$", "$$")],
    }
    # Coolify keeps the app's domain mapping. Give it an inert service with
    # that name; Compose must observe a successful copy before it can start.
    services["edge-proxy"] = {
        "image": services["postgres"]["image"], "restart": "no",
        "entrypoint": ["/bin/true"],
        "depends_on": {"postgres-copy": {"condition": "service_completed_successfully"}},
    }
    for service in services.values():
        service["networks"] = ["cutover"]


def render(root, migration=False):
    root = Path(root)
    document = copy.deepcopy(yaml.safe_load((root / "docker-compose.yml").read_text()))
    # This host is backed up by the operator; do not start an application dump container.
    document["services"].pop("backup-service", None)
    images = image_paths(root)
    for name, service in document["services"].items():
        service.pop("ports", None)
        service.pop("container_name", None)
        service["restart"] = "unless-stopped"
        environment = environment_map(service.get("environment"))
        if "build" in service and name not in images:
            raise ValueError(f"Unpackaged source build: {name}")
        service.pop("build", None)
        if name in images:
            service["image"] = "${" + image_variable(name) + ":?Select an image using the manual deployment workflow}"
        if "SPRING_PROFILES_ACTIVE" in environment:
            environment["SPRING_PROFILES_ACTIVE"] = "production"
            service["healthcheck"] = {
                "test": ["CMD", "bash", "-ec", "exec 3<>/dev/tcp/127.0.0.1/8080; printf 'GET /actuator/health HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3; grep -q '\"status\":\"UP\"' <&3"],
                "interval": "15s", "timeout": "5s", "retries": 12, "start_period": "60s",
            }
        if name == "identity-service":
            environment = {key: value for key, value in environment.items()
                           if not key.startswith(("LOCAL_", "CI_", "TEST_", "IDENTITY_SEED_"))}
            environment.update({
                "IDENTITY_SEED_MODE": "off",
                "IDENTITY_MFA_ENCRYPTION_KEY": "${IDENTITY_MFA_ENCRYPTION_KEY:?Set the persistent encryption key}",
                "PROD_ADMIN_EMAIL": "${PROD_ADMIN_EMAIL:?Set the bootstrap admin email}",
                "PROD_ADMIN_PASSWORD": "${PROD_ADMIN_PASSWORD:?Set the bootstrap admin password}",
                "INGESTION_MANAGED_CREDENTIALS": "true",
                "EDITOR_MANAGED_CREDENTIALS": "true",
                "IDENTITY_MANAGED_AUDIT_CREDENTIAL": "true",
                "AUDIT_API_BEARER": "${IDENTITY_AUDIT_TOKEN:?Deploy using the manual deployment workflow}",
            })
        if name in {"identity-service", "editor-service"}:
            environment["EDITOR_SERVICE_TOKEN"] = "${EDITOR_SERVICE_TOKEN:?Deploy using the manual deployment workflow}"
        if name in {"identity-service", "ingestion-service"}:
            for purpose in ("PUBLISH", "AUDIT", "SEARCH"):
                key = "INGESTION_" + purpose + "_TOKEN"
                environment[key] = "${" + key + ":?Deploy using the manual deployment workflow}"
        if name in {"gateway-web", "mcp-server", "identity-service", "edge-proxy"}:
            environment["PUBLIC_BASE_URL"] = "${PUBLIC_BASE_URL:?Set the public HTTPS origin}"
        if name in {"gateway-web", "edge-proxy", "identity-service"}:
            environment["TLS_MODE"] = "external-proxy"
        if name == "gateway-web":
            environment.update({"SESSION_COOKIE_SECURE": "true", "IDENTITY_SEED_MODE": "off",
                                "NEXT_PUBLIC_BASE_URL": "${PUBLIC_BASE_URL:?Set the public HTTPS origin}"})
        if name == "edge-proxy":
            environment.update({"PROFILE": "production", "CADDY_EXPOSE_API_DOCS": "true",
                                "CADDY_BIND_ADDRESS": "0.0.0.0",
                                "TLS_TRUSTED_PROXIES": "${TLS_TRUSTED_PROXIES:?Set the actual Coolify proxy CIDRs}"})
            environment.pop("ACME_TEST_DIRECTORY", None)
            service["expose"] = ["80"]
        if environment:
            service["environment"] = environment
    consolidate_databases(root, document, migration)
    header = "# Generated by scripts/cd/render_compose.py; keep service wiring in docker-compose.yml.\n"
    return header + yaml.dump(document, Dumper=ComposeDumper, sort_keys=False, width=110)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    for name, migration in [("docker-compose.coolify.yml", False), ("docker-compose.postgres-migration.coolify.yml", True)]:
        path = Path(name)
        result = render(Path.cwd(), migration=migration)
        if args.check:
            if path.read_text() != result:
                raise SystemExit(f"Regenerate {path} with scripts/cd/render_compose.py")
        else:
            path.write_text(result)
