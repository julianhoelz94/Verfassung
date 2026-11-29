import json
import unittest
from unittest.mock import Mock, patch

import postgres_cutover as cutover
from release import PUBLIC_URLS

APP = "legacy123"
OLD = "a" * 40
NEW = "b" * 40
MANIFEST = {"environment": "test", "source_sha": NEW, "public_url": PUBLIC_URLS["test"]}
NORMAL = {"status": "running:healthy", "git_commit_sha": OLD, "git_branch": "main",
          "docker_compose_location": cutover.NORMAL_COMPOSE,
          "settings": {"is_auto_deploy_enabled": False, "is_preview_deployments_enabled": False}}
VOLUMES = [{"name": name, "mount_path": "/var/lib/postgresql/data", "host_path": None}
           for name in sorted(cutover.legacy_storage_names(APP))]


class Coolify:
    def __init__(self):
        self.vars = {"CATALOG_DB_PASSWORD": {"key": "CATALOG_DB_PASSWORD"}}
        self.app = NORMAL.copy()
        self.volumes = VOLUMES.copy()
        self.history = [{"commit": OLD, "status": "finished"}]
        self.calls = []

    def request(self, method, path, payload=None, deploy=False):
        self.calls.append((method, path))
        if method == "GET" and "/deployments/applications/" in path:
            return {"count": len(self.history), "deployments": self.history}
        if path.endswith("/storages") and method == "GET":
            return {"persistent_storages": self.volumes}
        if path.endswith("/stop?docker_cleanup=false") and method == "POST" and deploy:
            self.app["status"] = "exited:unhealthy"
            return {}
        if path == f"/applications/{APP}" and method == "GET":
            return self.app
        if method == "POST" and path.endswith("/envs"):
            if payload["key"] in self.vars:
                raise AssertionError("Overwrote an existing setting")
            self.vars[payload["key"]] = {key: value for key, value in payload.items() if key != "value"}
            return {"id": len(self.vars)}
        raise AssertionError((method, path))

    def migrate(self, deploy_bridge, manifest=MANIFEST):
        with patch.object(cutover, "revision_topology", side_effect=lambda sha: "legacy" if sha == OLD else "shared"):
            return cutover.migrate(self, "project", APP, manifest, self.app.copy(), self.vars.copy(),
                               lambda _: True, deploy_bridge, lambda job: None)

    def copied(self, submitted):
        submitted("migration123")
        assert self.app["status"].startswith("exited")
        self.app.update(git_commit_sha=NEW, docker_compose_location=cutover.BRIDGE_COMPOSE)
        self.history = [{"commit": NEW, "status": "finished", "deployment_uuid": "migration123"}]


class MigrationTests(unittest.TestCase):
    def test_plan_and_owner_secrets_precede_stop_and_successful_copy(self):
        api = Coolify()
        self.assertTrue(api.migrate(api.copied))
        self.assertTrue(cutover.OWNER_SECRETS <= api.vars.keys())
        self.assertEqual(api.vars["CATALOG_DB_PASSWORD"], {"key": "CATALOG_DB_PASSWORD"})
        plan, copied = cutover.journal(api.vars, APP)
        self.assertEqual(copied, {"app": APP, "previous": OLD, "target": NEW, "setup": True})
        self.assertEqual(plan, copied)
        self.assertTrue(api.migrate(Mock(side_effect=AssertionError("Repeated completed copy"))))
        with patch.object(cutover, "revision_topology", return_value="shared"):
            self.assertEqual(cutover.normal_mode(api, "p", APP, MANIFEST, api.app, api.vars), "require-copy")

    def test_failed_shared_rollout_does_not_hide_a_running_legacy_rollback(self):
        api = Coolify()
        api.migrate(api.copied)
        api.history = [{"commit": NEW, "status": "failed"}, {"commit": OLD, "status": "finished"}]
        with patch.object(cutover, "revision_topology", side_effect=lambda sha: "legacy" if sha == OLD else "shared"):
            with self.assertRaisesRegex(ValueError, "returned to legacy"):
                cutover.normal_mode(api, "p", APP, MANIFEST, api.app, api.vars)

    def test_bridge_failure_cannot_mark_copy_or_allow_normal_deployment(self):
        api = Coolify()
        with self.assertRaisesRegex(RuntimeError, "copy failed"):
            api.migrate(Mock(side_effect=RuntimeError("copy failed")))
        self.assertIn(cutover.PLAN, api.vars)
        self.assertNotIn(cutover.COPIED, api.vars)
        with self.assertRaisesRegex(ValueError, "unfinished"):
            cutover.normal_mode(api, "p", APP, MANIFEST, api.app, api.vars)
        api.migrate(api.copied)
        self.assertEqual(sum("/stop?" in path for _, path in api.calls), 1)

    def test_stopped_unverified_source_wrong_volume_and_busy_deploy_are_never_stopped(self):
        for case in ["stopped", "wrong-revision", "wrong-domain", "missing", "host-path", "wrong-mount", "busy", "preview", "shared-target"]:
            api = Coolify()
            manifest = MANIFEST.copy()
            if case == "stopped":
                api.app["status"] = "exited"
            if case == "wrong-revision":
                api.app["git_commit_sha"] = "c" * 40
            if case == "wrong-domain":
                manifest["public_url"] = PUBLIC_URLS["prod"]
            if case == "missing":
                api.volumes.pop()
            if case == "host-path":
                api.volumes[0] = {**api.volumes[0], "host_path": "/elsewhere"}
            if case == "wrong-mount":
                api.volumes[0] = {**api.volumes[0], "mount_path": "/elsewhere"}
            if case == "busy":
                api.history.append({"status": "in_progress"})
            if case == "preview":
                api.history[0]["pull_request_id"] = 9
            if case == "shared-target":
                api.volumes.append({"name": APP + "_postgres-data"})
            with self.subTest(case=case), self.assertRaises(ValueError):
                api.migrate(Mock(), manifest)
            self.assertFalse(any(method != "GET" for method, _ in api.calls))

    def test_finished_bridge_recovers_after_interrupted_wait_without_recopy(self):
        api = Coolify()
        def late_finish(submitted):
            api.copied(submitted)
            raise TimeoutError("Runner timed out")
        with self.assertRaises(TimeoutError):
            api.migrate(late_finish)
        self.assertTrue(api.migrate(Mock(side_effect=AssertionError("Unexpected repeated copy"))))

    def test_stuck_stop_never_proceeds(self):
        api = Mock()
        api.request.return_value = {"status": "running"}
        with self.assertRaises(TimeoutError):
            cutover.stop_and_wait(api, APP, timeout=2, sleep=lambda _: None, now=iter([0, 1, 3]).__next__)
        self.assertEqual(api.request.call_count, 2)

    def test_restart_rejects_mismatched_plan_or_missing_secret(self):
        api = Coolify()
        api.migrate(api.copied)
        with self.assertRaisesRegex(ValueError, "different release"):
            api.migrate(Mock(), {**MANIFEST, "source_sha": "c" * 40})
        tampered = json.loads(api.vars[cutover.COPIED]["comment"])
        api.vars[cutover.COPIED]["comment"] = json.dumps({**tampered, "app": "other"})
        with self.assertRaises(ValueError):
            api.migrate(Mock())
        del api.vars[cutover.COPIED], api.vars["EDITOR_DB_PASSWORD"]
        with self.assertRaisesRegex(ValueError, "credentials"):
            api.migrate(Mock())

    def test_only_demonstrably_fresh_or_known_shared_installs_get_operator_mode(self):
        api = Coolify()
        with self.assertRaisesRegex(ValueError, "migrate-test"):
            cutover.normal_mode(api, "p", APP, MANIFEST, {}, {})
        api.volumes = []
        with self.assertRaisesRegex(ValueError, "empty new installation"):
            cutover.normal_mode(api, "p", APP, MANIFEST, {}, {})
        api.history.clear()
        self.assertEqual(cutover.normal_mode(api, "p", APP, MANIFEST, {}, {}), "operator")

    def test_production_legacy_install_requires_manual_receipt_across_redeploys(self):
        api = Coolify()
        manifest = {**MANIFEST, "environment": "prod", "public_url": PUBLIC_URLS["prod"]}
        with self.assertRaisesRegex(ValueError, "restricted"):
            api.migrate(Mock(), manifest)
        self.assertEqual(api.calls, [])
        self.assertEqual(cutover.normal_mode(api, "p", APP, manifest, api.app, api.vars), "require-copy")
        api.volumes.clear()
        self.assertEqual(cutover.normal_mode(api, "p", APP, manifest, api.app, api.vars), "require-copy")
