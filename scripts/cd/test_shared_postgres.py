"""Exercise the generated production database services in a disposable Compose project."""

import os
import subprocess
import tempfile
import unittest
import uuid
from pathlib import Path

import yaml

import render_compose


ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.environ.get("TEST_SHARED_POSTGRES") == "1", "requires Docker and PostgreSQL 16")
class SharedPostgresTests(unittest.TestCase):
    def setUp(self):
        document = yaml.safe_load(render_compose.render(ROOT))
        self.databases = sorted(name.removesuffix("-service") for name, service in document["services"].items()
                           if "SPRING_DATASOURCE_URL" in service.get("environment", {}))
        document["services"] = {key: document["services"][key] for key in ("postgres", "postgres-bootstrap")}
        document["volumes"] = {"postgres-data": document["volumes"]["postgres-data"]}
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        compose_file = Path(temporary.name) / "compose.yml"
        compose_file.write_text(yaml.safe_dump(document))
        project = "atlas-pg-test-" + uuid.uuid4().hex
        environment = dict(os.environ, COPY_TARGET_MODE="operator", POSTGRES_PASSWORD="admin-test",
                           AUDIT_RUNTIME_PASSWORD="audit-runtime-test")
        for database in self.databases:
            environment[database.upper() + "_DB_PASSWORD"] = database + "-$'quoted\\test"
        compose = ["docker", "compose", "-f", str(compose_file), "-p", project]
        self.addCleanup(subprocess.run, [*compose, "down", "--volumes"], env=environment, check=True)
        subprocess.run([*compose, "up", "--wait", "postgres"], env=environment, check=True)

        self.compose = compose
        self.environment = environment

    def bootstrap(self, *, check=True, **settings):
        return subprocess.run([*self.compose, "run", "--rm", "--no-deps", "postgres-bootstrap"],
                              env={**self.environment, **settings}, check=check, text=True, capture_output=True)

    def sql(self, user, password, database, query):
        return subprocess.run(
            [*self.compose, "exec", "-T", "-e", "PGPASSWORD", "postgres", "psql", "-h", "127.0.0.1",
             "-U", user, "-d", database, "-XAtq", "-v", "ON_ERROR_STOP=1"],
            input=query, env={**self.environment, "PGPASSWORD": password}, check=True,
            stdout=subprocess.PIPE, text=True,
        ).stdout.strip()

    def test_bootstrap_can_repeat_and_isolates_service_logins(self):
        environment = self.environment
        self.bootstrap()
        for database in self.databases:
            with self.subTest(database=database):
                user = database + "_owner"
                allowed = self.sql(user, environment[database.upper() + "_DB_PASSWORD"], database + "_db",
                              "SELECT datname FROM pg_database WHERE right(datname, 3) = '_db' "
                              "AND has_database_privilege(current_user, oid, 'CONNECT') ORDER BY datname")
                self.assertEqual(allowed, database + "_db")
        migrations = ROOT / "services/audit-service/src/main/resources/db/migration"
        for migration in sorted(migrations.glob("V*.sql"), key=lambda f: int(f.name.split("__")[0][1:])):
            self.sql("audit_owner", environment["AUDIT_DB_PASSWORD"], "audit_db", migration.read_text())
        audit_password = environment["AUDIT_RUNTIME_PASSWORD"]
        self.sql("audit_runtime", audit_password, "audit_db",
            "INSERT INTO audit_events (id, action, entity_type, entity_id) "
            "VALUES (gen_random_uuid(), 'test', 'bootstrap', gen_random_uuid())")
        self.bootstrap()
        self.assertEqual(self.sql("audit_runtime", audit_password, "audit_db", "SELECT count(*) FROM audit_events"), "1")
        self.assertEqual(self.sql("audit_runtime", audit_password, "audit_db",
                             "SELECT has_table_privilege('audit_events', 'UPDATE') "
                             "OR has_table_privilege('audit_events', 'DELETE') "
                             "OR has_table_privilege('audit_events', 'TRUNCATE') "
                             "OR has_database_privilege('catalog_db', 'CONNECT')"), "f")
        mistyped_password = self.bootstrap(check=False, CATALOG_DB_PASSWORD="incorrect-password")
        self.assertNotEqual(mistyped_password.returncode, 0)
        self.assertIn("password authentication failed", mistyped_password.stderr)
        self.assertEqual(self.sql("catalog_owner", environment["CATALOG_DB_PASSWORD"], "catalog_db", "SELECT 1"), "1")

    def test_existing_test_site_requires_its_own_completed_copy(self):
        target = {"COPY_TARGET_MODE": "require-copy", "CUTOVER_SOURCE_APP": "existing-test-app"}
        admin = ("postgres", self.environment["POSTGRES_PASSWORD"], "postgres")
        self.assertNotEqual(self.bootstrap(check=False, **target).returncode, 0)
        self.sql(*admin, """
            CREATE TABLE public.atlas_legacy_cutover (
                singleton boolean PRIMARY KEY, source_app text NOT NULL, complete boolean NOT NULL
            );
            INSERT INTO public.atlas_legacy_cutover VALUES (true, 'existing-test-app', false);
        """)
        self.assertNotEqual(self.bootstrap(check=False, **target).returncode, 0)
        self.assertNotEqual(self.bootstrap(check=False, **{**target, "COPY_TARGET_MODE": "operator"}).returncode, 0)
        self.sql(*admin, "UPDATE public.atlas_legacy_cutover SET complete = true")
        self.assertNotEqual(self.bootstrap(check=False, COPY_TARGET_MODE="require-copy",
                                           CUTOVER_SOURCE_APP="another-app").returncode, 0)
        self.bootstrap(**target)


if __name__ == "__main__":
    unittest.main()
