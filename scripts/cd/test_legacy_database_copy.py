"""Run the production cold-copy job against nine disposable PostgreSQL 16 clusters."""

import os
import subprocess
import unittest
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SERVICES = "catalog content amendment identity editor audit document ingestion search".split()


@unittest.skipUnless(os.environ.get("TEST_SHARED_POSTGRES") == "1", "requires local Docker and PostgreSQL 16")
class LegacyDatabaseCopyTests(unittest.TestCase):
    def docker(self, *args, stdin=None, check=True):
        result = subprocess.run(["docker", *args], input=stdin, text=True, capture_output=True)
        if check:
            self.assertEqual(result.returncode, 0, result.stderr[-2500:])
        return result

    def make_volume(self, suffix):
        name = self.project + "-" + suffix
        self.docker("volume", "create", name)
        self.addCleanup(self.docker, "volume", "rm", name)
        return name

    def setUp(self):
        self.project = "atlas-copy-drill-" + uuid.uuid4().hex
        self.image = os.environ.get("TEST_POSTGRES_IMAGE", "postgres:16")
        self.source_app = "local-drill"
        self.volumes = {name: self.make_volume(name) for name in SERVICES}
        self.scratch = self.make_volume("scratch")
        target_volume = self.make_volume("target")
        self.target = self.project + "-db"
        self.docker("run", "-d", "--network", "none", "--name", self.target,
                    "-e", "POSTGRES_PASSWORD=local-admin", "-v", target_volume + ":/var/lib/postgresql/data",
                    self.image)
        self.addCleanup(self.docker, "rm", "-fv", self.target)
        self.docker("exec", self.target, "sh", "-ec",
                    "for i in $(seq 1 120); do pg_isready -h 127.0.0.1 && exit 0; sleep 1; done; exit 1")
        environment = ["PGHOST=127.0.0.1", "PGUSER=postgres", "PGPASSWORD=local-admin",
                       "PGDATABASE=postgres", "AUDIT_RUNTIME_PASSWORD=local-audit",
                       "CUTOVER_SOURCE_APP=" + self.source_app]
        environment += [name.upper() + "_DB_PASSWORD=local-" + name for name in SERVICES]
        self.environment_args = [part for entry in environment for part in ("-e", entry)]
        self.docker("exec", "-i", *self.environment_args, self.target, "sh",
                    stdin=(ROOT / "infra/postgres/init-service-databases.sh").read_text())

    def sql(self, database, sql, user="postgres"):
        return self.docker("exec", "-i", self.target, "psql", "-XAtq", "-U", user, "-d", database,
                           "-v", "ON_ERROR_STOP=1", stdin=sql).stdout.strip()

    def source_mounts(self, read_only):
        return [arg for name, volume in self.volumes.items() for arg in
                ("--mount", "type=volume,src=" + volume + ",dst=/legacy/" + name + (",readonly" if read_only else ""))]

    def create_sources(self):
        fixture = ["set -eu"]
        for service in SERVICES:
            migrations = ROOT / "services" / (service + "-service") / "src/main/resources/db/migration"
            paths = sorted(migrations.glob("V*.sql"),
                           key=lambda p: tuple(int(i) for i in p.name[1:].split("__")[0].split("_")))
            data = "/legacy/" + service
            fixture.extend([
                f"chown postgres:postgres {data}",
                f"gosu postgres initdb -D {data} --encoding=UTF8 -A trust >/dev/null",
                f"gosu postgres pg_ctl -D {data} -w -l /tmp/server.log -o \"-k /tmp -c listen_addresses=''\" start",
                f"createdb -h /tmp -U postgres {service}_db",
                f"psql -Xq -h /tmp -U postgres -d {service}_db -v ON_ERROR_STOP=1 <<'SQL'",
                """CREATE TABLE flyway_schema_history (
                    installed_rank integer PRIMARY KEY, version text, description text, type text, script text,
                    checksum integer, installed_by text, installed_on timestamp DEFAULT now(),
                    execution_time integer, success boolean NOT NULL);""",
            ])
            for rank, path in enumerate(paths, 1):
                fixture.extend([path.read_text(), f"INSERT INTO flyway_schema_history VALUES ({rank},"
                                f"'{path.name[1:].split('__')[0]}','drill','SQL','{path.name}',0,'postgres',now(),0,true);"])
            fixture.extend([
                "CREATE TABLE cutover_probe (id bigint GENERATED ALWAYS AS IDENTITY, value text);",
                f"INSERT INTO cutover_probe(value) VALUES ('{service} — §1');",
                "SQL",
                f"gosu postgres pg_ctl -D {data} -w stop",
            ])
        self.docker("run", "--rm", "-i", "--network", "none", *self.source_mounts(False),
                    self.image, "bash", stdin="\n".join(fixture))

    def worker_args(self, source_app=None):
        environment = list(self.environment_args)
        if source_app is not None:
            environment.extend(["-e", "CUTOVER_SOURCE_APP=" + source_app])
        return ["run", "--rm", "-i", "--name", self.project + "-worker",
                "--network", "container:" + self.target, *self.source_mounts(True),
                *environment, "-v", self.scratch + ":/scratch", self.image, "bash", "-s"]

    def copy(self, source_app=None, verify_only=False):
        script = (ROOT / "infra/postgres/copy-legacy-databases.sh").read_text()
        if verify_only:
            # All nine receipts already exist. A verification retry must be able
            # to finish without making another physical copy of any source.
            script = 'cp() { echo "unexpected PGDATA copy" >&2; return 1; }\n' + script
        return self.docker(*self.worker_args(source_app), stdin=script, check=False)

    def interrupt_after_catalog(self):
        # The worker logs the next source only after committing and verifying Catalog.
        # Terminate its container, as if Coolify had interrupted the job at that point.
        with (ROOT / "infra/postgres/copy-legacy-databases.sh").open() as script:
            with subprocess.Popen(["docker", *self.worker_args()], stdin=script, stdout=subprocess.PIPE,
                                  stderr=subprocess.STDOUT, text=True) as process:
                for line in process.stdout:
                    if line.strip() == "Verifying legacy content":
                        self.docker("kill", self.project + "-worker")
                        process.communicate(timeout=30)
                        self.assertNotEqual(process.returncode, 0)
                        return
                self.fail("Copy exited before reaching its second service")

    def completed(self):
        if self.sql("postgres", "SELECT to_regclass('public.atlas_legacy_cutover') IS NULL") == "t":
            return False
        return self.sql("postgres", "SELECT complete FROM public.atlas_legacy_cutover WHERE singleton") == "t"

    def test_cold_copy_requires_an_empty_target_and_recovers_all_schemas(self):
        self.create_sources()
        self.sql("catalog_db", "CREATE TABLE unrelated_record (value text); INSERT INTO unrelated_record VALUES ('keep')")
        self.assertNotEqual(self.copy().returncode, 0)
        self.assertFalse(self.completed())
        self.assertEqual(self.sql("catalog_db", "TABLE unrelated_record"), "keep")
        self.sql("catalog_db", "DROP TABLE unrelated_record")
        self.interrupt_after_catalog()
        self.assertFalse(self.completed())
        self.assertEqual(self.sql("catalog_db", "SELECT value FROM cutover_probe"), "catalog — §1")
        for attempt in ("resume interrupted copy", "repeat completed copy"):
            with self.subTest(attempt=attempt):
                result = self.copy(verify_only=attempt == "repeat completed copy")
                self.assertEqual(result.returncode, 0, result.stderr[-3000:])
                self.assertTrue(self.completed())
                for name in SERVICES:
                    value = self.sql(name + "_db", "SELECT id, value FROM cutover_probe", name + "_owner")
                    self.assertEqual(value, "1|" + name + " — §1")
        self.assertNotEqual(self.copy(source_app="unrelated-deployment").returncode, 0)
        self.assertTrue(self.completed())
        self.assertEqual(self.sql("audit_db", "SELECT has_table_privilege(current_user, 'audit_events','INSERT')"
                                  " AND NOT has_table_privilege(current_user, 'audit_events', 'DELETE')",
                                  "audit_runtime"), "t")
        self.sql("catalog_db", "UPDATE cutover_probe SET value='unexpected destination write' WHERE id=1")
        self.assertNotEqual(self.copy().returncode, 0)
        self.assertFalse(self.completed())


if __name__ == "__main__":
    unittest.main()
