import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import Mock, call, patch

import requests
from docker.errors import NotFound

from builder import BuildJob, _build, _deploy, _is_pull_noise
from caddy import RouteUpdateUncertain, route_payload, update_route
from config import Config
from control_plane import report_status
from job_logs import BATCH_SIZE, JobLogs
from main import _process_job
from manifest import Settings, resolve_settings


class ManifestTests(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(tempfile.TemporaryDirectory())
        self.root = Path(directory).resolve()
        (self.root / "Dockerfile").touch()

    def test_phase_one_fallback(self):
        settings = resolve_settings(self.root, {"containerPort": 3000}, "")
        self.assertEqual(settings, Settings(self.root, "Dockerfile", 3000, {}, "/", 200, None))

    def test_parses_manifest_and_applies_overrides(self):
        app = self.root / "app"
        app.mkdir()
        (app / "Custom.Dockerfile").touch()
        (self.root / "deployx.yml").write_text(
            """
version: 1
build:
  context: app
  dockerfile: Custom.Dockerfile
run:
  port: 8000
  env:
    RETAIN: true
    MODE: manifest
    SOURCE: manifest
healthcheck:
  path: /ready
  expectedStatus: 204
routing:
  subdomain: web
""", encoding="utf-8",
        )
        defaults = resolve_settings(self.root, {}, "apps.example.test")
        self.assertEqual(defaults.port, 8000)
        self.assertEqual(defaults.hostname, "web.apps.example.test")
        self.assertEqual(defaults.health_path, "/ready")
        self.assertEqual(defaults.dockerfile, "Custom.Dockerfile")
        settings = resolve_settings(self.root, {
            "containerPort": 5000,
            "run": {"port": 4000, "env": {"SOURCE": "job", "MODE": "job"}},
            "envVars": {"MODE": "api"},
            "healthcheck": {"path": "/health"},
            "hostname": "API.example.test",
        }, "")
        self.assertEqual(settings, Settings(
            app, "Custom.Dockerfile", 5000, {"RETAIN": "true", "MODE": "api", "SOURCE": "job"},
            "/health", 204, "api.example.test",
        ))

    def test_explicit_manifest_and_default_order(self):
        for filename, port in (("deployx.yaml", 1234), ("deployx.yml", 2345), ("ci.yaml", 3456)):
            (self.root / filename).write_text(f"version: 1\nrun: {{port: {port}}}", encoding="utf-8")
        self.assertEqual(resolve_settings(self.root, {}, "").port, 1234)
        self.assertEqual(resolve_settings(self.root, {"deployxConfigPath": "ci.yaml"}, "").port, 3456)
        with self.assertRaisesRegex(ValueError, "not a file"):
            resolve_settings(self.root, {"deployxConfigPath": "missing.yaml"}, "")

    def test_control_plane_job_overrides_manifest(self):
        (self.root / "deployx.yaml").write_text(
            "version: 1\nrun: {port: 3000, env: {MODE: manifest, KEEP: value}}\n"
            "routing: {subdomain: manifest}\nhealthcheck: {path: /manifest}",
            encoding="utf-8",
        )
        settings = resolve_settings(self.root, {
            "containerPort": 8080, "healthCheckPath": "/live", "subdomain": "api",
            "deployxYamlOverride": json.dumps({
                "containerPort": 9000, "healthCheckPath": "/override", "env": {"MODE": "api-value"},
            }),
        }, "localhost")
        self.assertEqual(settings, Settings(
            self.root, "Dockerfile", 8080, {"MODE": "api-value", "KEEP": "value"}, "/live", 200, "api.localhost",
        ))
        self.assertEqual(settings.secret_values, ("api-value",))
        nested = resolve_settings(self.root, {
            "run": {"port": 8081}, "healthcheck": {"path": "/job"},
            "deployxYamlOverride": json.dumps({"containerPort": 9000, "healthCheckPath": "/override"}),
        }, "localhost")
        self.assertEqual((nested.port, nested.health_path), (8081, "/job"))

    def test_rejects_invalid_manifest_inputs(self):
        manifest = self.root / "deployx.yaml"
        for contents in (
            "version: 2",
            "!!python/object:bad {}",
            "version: 1\nbuild: {context: ../outside}",
            "version: 1\nbuild: {dockerfile: 'C:/other/Dockerfile'}",
            "version: 1\nrun: {port: true}",
            "version: 1\nhealthcheck: {path: '//another-host/health'}",
        ):
            with self.subTest(contents=contents), self.assertRaises(ValueError):
                manifest.write_text(contents, encoding="utf-8")
                resolve_settings(self.root, {}, "")


class CaddyTests(unittest.TestCase):
    def setUp(self):
        self.desired = route_payload("project-id", "app.example.test", "host.docker.internal", 49152)
        self.url = "http://localhost:2019/config/apps/http/servers/srv0/routes"
        self.other = {"@id": "other", "handle": [{"handler": "static_response", "body": "default"}]}
        self.session = self.enterContext(patch("caddy.requests.Session")).return_value.__enter__.return_value

    def test_payload_and_etag_replacement(self):
        self.assertEqual(self.desired, {
            "@id": "deployx-project-project-id",
            "match": [{"host": ["app.example.test"]}],
            "handle": [{"handler": "reverse_proxy", "upstreams": [{"dial": "host.docker.internal:49152"}]}],
            "terminal": True,
        })
        old = route_payload("project-id", "app.example.test", "host.docker.internal", 40000)
        self.session.get.side_effect = [
            Mock(status_code=200, headers={"ETag": '"old"'}, json=Mock(return_value=[self.other, old])),
            Mock(status_code=200, headers={"ETag": '"new"'}, json=Mock(return_value=[self.other, old])),
        ]
        self.session.patch.side_effect = [Mock(status_code=412), Mock(status_code=200)]
        update_route("http://localhost:2019", "srv0", self.desired)
        self.session.patch.assert_has_calls([
            call(self.url, json=[self.desired, self.other], headers={"If-Match": f'"{tag}"'},
                 timeout=5, allow_redirects=False)
            for tag in ("old", "new")
        ])

    def test_does_not_claim_another_projects_hostname(self):
        conflicting = route_payload("other-id", "app.example.test", "host.docker.internal", 50000)
        self.session.get.return_value = Mock(status_code=200, headers={"ETag": '"old"'}, json=Mock(return_value=[conflicting]))
        with self.assertRaisesRegex(ValueError, "already assigned"):
            update_route("http://localhost:2019", "srv0", self.desired)
        self.session.patch.assert_not_called()

    def test_blind_write_timeout_is_uncertain(self):
        self.session.get.return_value = Mock(status_code=200, headers={"ETag": '"old"'}, json=Mock(return_value=[]))
        self.session.patch.side_effect = requests.Timeout
        with self.assertRaises(RouteUpdateUncertain):
            update_route("http://localhost:2019", "srv0", self.desired)


class RolloutTests(unittest.TestCase):
    def setUp(self):
        self.config = Config("localhost", 5672, "user", "pass", "/", "deployx.build.jobs", Path("."),
                             caddy_admin_url="http://localhost:2019")
        self.job = BuildJob.from_message(json.dumps({
            "deploymentId": "550e8400-e29b-41d4-a716-446655440000",
            "projectId": "111e8400-e29b-41d4-a716-446655440000",
            "projectName": "web", "repoUrl": "https://example.test/web", "branch": "main", "imageTag": "deployx/web:test",
        }).encode())
        self.settings = Settings(Path("."), "Dockerfile", 8080, {}, "/ready", 200, "web.example.test")
        self.actions = Mock()
        self.client = Mock()
        self.client.containers.get.side_effect = NotFound("legacy name absent")
        self.old = self.actions.old
        self.client.containers.list.return_value = [self.old]
        self.candidate = self.actions.candidate
        self.client.containers.create.return_value = self.candidate
        self.candidate.attrs = {"NetworkSettings": {"Ports": {"8080/tcp": [{"HostPort": "49152"}]}}}
        self.enterContext(patch("builder._build", return_value="image-id"))
        self.enterContext(patch("builder._health_check", self.actions.probe))
        self.enterContext(patch("builder.update_route", self.actions.route))
        self.logs = Mock()

    def test_checks_health_and_routes_before_stopping_previous(self):
        _deploy(self.client, self.job, self.settings, self.config, self.logs)
        calls = self.actions.mock_calls
        self.assertLess(next(i for i, item in enumerate(calls) if item[0] == "probe"),
                        next(i for i, item in enumerate(calls) if item[0] == "route"))
        self.assertLess(next(i for i, item in enumerate(calls) if item[0] == "route"),
                        calls.index(call.old.stop()))
        self.old.remove.assert_called_once_with(force=False)
        self.candidate.rename.assert_called_once_with("deployx-web")

    def test_failed_probe_removes_only_candidate(self):
        self.actions.probe.side_effect = RuntimeError("unhealthy")
        with self.assertRaisesRegex(RuntimeError, "unhealthy"):
            _deploy(self.client, self.job, self.settings, self.config, self.logs)
        self.actions.route.assert_not_called()
        self.old.stop.assert_not_called()
        self.candidate.remove.assert_called_once_with(force=True)

    def test_uncertain_route_leaves_both_containers_running(self):
        self.actions.route.side_effect = RouteUpdateUncertain
        with self.assertRaises(RouteUpdateUncertain):
            _deploy(self.client, self.job, self.settings, self.config, self.logs)
        self.old.stop.assert_not_called()
        self.candidate.remove.assert_not_called()


class JobLogsTests(unittest.TestCase):
    def test_ordered_batches_and_stdout_fallback(self):
        with patch("job_logs.requests.Session") as factory, redirect_stdout(io.StringIO()) as stdout:
            post = factory.return_value.__enter__.return_value.post
            post.return_value.__enter__.return_value.status_code = 200
            with JobLogs("http://localhost:8080", "job-id", "worker-token") as logs:
                for i in range(BATCH_SIZE + 2):
                    logs.write(f"line {i} worker-token")
            bodies = [item.kwargs["json"] for item in post.call_args_list]
            self.assertEqual(bodies[-1], {"lines": [], "done": True})
            batches = [body["lines"] for body in bodies[:-1]]
            self.assertTrue(all(0 < len(batch) <= BATCH_SIZE for batch in batches))
            self.assertEqual([item["sequence"] for batch in batches for item in batch], list(range(1, BATCH_SIZE + 3)))
            self.assertEqual(post.call_args.args[0], "http://localhost:8080/api/v1/deployments/job-id/logs")
            self.assertEqual(post.call_args.kwargs["headers"], {"X-Internal-Token": "worker-token"})
            self.assertTrue(all(set(item) == {"sequence", "timestamp", "line"} for batch in batches for item in batch))
            self.assertNotIn("worker-token", stdout.getvalue())
            self.assertIn("[redacted]", batches[0][0]["line"])

            post.reset_mock()
            post.side_effect = requests.ConnectionError
            with self.assertLogs("job_logs", level="WARNING"), JobLogs("http://localhost:8080", "job-id", "") as logs:
                logs.write("endpoint failure remains visible")
            post.assert_called_once()
            self.assertIn("endpoint failure remains visible", stdout.getvalue())

    def test_flush_delivers_queued_lines_before_returning(self):
        with patch("job_logs.requests.Session") as factory, redirect_stdout(io.StringIO()):
            post = factory.return_value.__enter__.return_value.post
            post.return_value.__enter__.return_value.status_code = 202
            with JobLogs("http://localhost:8080", "job-id", " token-with-spaces ") as logs:
                logs.write("ready for live callback")
                logs.flush(timeout=2)
                self.assertEqual(len(post.call_args_list), 1)
                self.assertEqual(post.call_args.kwargs["json"]["done"], False)
                self.assertEqual(post.call_args.kwargs["json"]["lines"][0]["line"], "ready for live callback")
                self.assertEqual(post.call_args.kwargs["headers"], {"X-Internal-Token": "token-with-spaces"})
            self.assertEqual(post.call_args_list[-1].kwargs["json"], {"lines": [], "done": True})


class ControlPlaneAlignmentTests(unittest.TestCase):
    def setUp(self):
        self.job = BuildJob.from_message(json.dumps({
            "deploymentId": "550e8400-e29b-41d4-a716-446655440000",
            "projectId": "111e8400-e29b-41d4-a716-446655440000",
            "projectName": "web", "repoUrl": "https://example.test/web", "branch": "main", "imageTag": "deployx/web:test",
        }).encode())
        self.settings = Settings(Path("."), "Dockerfile", 8080, {}, "/ready", 200, "web.example.test")

    def test_report_status_payload_and_header(self):
        with patch("control_plane.requests.Session") as factory:
            patch_call = factory.return_value.__enter__.return_value.patch
            patch_call.return_value.__enter__.return_value.status_code = 200
            report_status(
                "http://localhost:8080/",
                self.job.deployment_id,
                " secret-token ",
                "LIVE",
                assigned_port=49152,
                image_digest="sha256:abc",
                strict=True,
            )
            patch_call.assert_called_once_with(
                f"http://localhost:8080/internal/deployments/{self.job.deployment_id}/status",
                json={"status": "LIVE", "assignedPort": 49152, "imageDigest": "sha256:abc"},
                headers={"X-Internal-Token": "secret-token"},
                timeout=(2, 10),
                allow_redirects=False,
            )

    def test_report_status_strict_errors(self):
        with patch("control_plane.requests.Session") as factory:
            patch_call = factory.return_value.__enter__.return_value.patch
            patch_call.return_value.__enter__.return_value.status_code = 401
            with self.assertRaisesRegex(RuntimeError, "HTTP 401"):
                report_status("http://localhost:8080", self.job.deployment_id, "bad", "LIVE", assigned_port=49152, strict=True)

            patch_call.return_value.__enter__.return_value.status_code = 502
            with self.assertRaises(RouteUpdateUncertain):
                report_status("http://localhost:8080", self.job.deployment_id, "tok", "LIVE", assigned_port=49152, strict=True)

            patch_call.side_effect = requests.Timeout
            with self.assertRaises(RouteUpdateUncertain):
                report_status("http://localhost:8080", self.job.deployment_id, "tok", "LIVE", assigned_port=49152, strict=True)

    def test_single_caddy_writer_delegates_to_control_plane(self):
        config = Config(
            "localhost", 5672, "user", "pass", "/", "deployx.build.jobs", Path("."),
            control_plane_url="http://localhost:8080",
            internal_service_token="tok",
            caddy_admin_url="http://localhost:2019",
        )
        actions = Mock()
        client = Mock()
        client.containers.get.side_effect = NotFound("legacy name absent")
        old = actions.old
        client.containers.list.return_value = [old]
        candidate = actions.candidate
        client.containers.create.return_value = candidate
        candidate.attrs = {"NetworkSettings": {"Ports": {"8080/tcp": [{"HostPort": "49152"}]}}}
        logs = actions.logs
        logs.redact_text.side_effect = JobLogs("", self.job.deployment_id, config.internal_service_token).redact_text

        with (
            patch("builder._build", return_value="sha256:img"),
            patch("builder._health_check", actions.probe),
            patch("builder.update_route", actions.caddy_write),
            patch("builder.report_status", actions.status),
            self.assertLogs("builder", level="INFO") as builder_logs,
        ):
            _deploy(client, self.job, self.settings, config, logs)

        actions.caddy_write.assert_not_called()
        statuses = [c.args[3] for c in actions.status.call_args_list]
        self.assertEqual(statuses, ["BUILDING", "DEPLOYING", "HEALTH_CHECKING", "LIVE"])
        live_call = actions.status.call_args_list[-1]
        self.assertEqual(live_call.kwargs, {"assigned_port": 49152, "image_digest": "sha256:img", "strict": True})
        logs.flush.assert_called_once()
        calls = actions.mock_calls
        last_write_idx = max(i for i, item in enumerate(calls) if item[0] == "logs.write")
        flush_idx = next(i for i, item in enumerate(calls) if item[0] == "logs.flush")
        live_idx = next(i for i, item in enumerate(calls) if item[0] == "status" and item.args[3] == "LIVE")
        self.assertLess(last_write_idx, flush_idx)
        self.assertLess(flush_idx, live_idx)
        self.assertLess(live_idx, calls.index(call.old.stop()))
        last_remote_line = calls[last_write_idx].args[0]
        self.assertIn("http://localhost:49152", last_remote_line)
        self.assertIn("http://web.example.test", last_remote_line)
        self.assertTrue(any("[LIVE] web is running at http://localhost:49152" in m for m in builder_logs.output))
        old.remove.assert_called_once_with(force=False)

    def test_no_remote_log_after_live_even_when_cleanup_or_rename_fails(self):
        config = Config(
            "localhost", 5672, "user", "pass", "/", "deployx.build.jobs", Path("."),
            control_plane_url="http://localhost:8080",
        )
        actions = Mock()
        client = Mock()
        client.containers.get.side_effect = NotFound("legacy name absent")
        old = actions.old
        old.stop.side_effect = requests.ConnectionError("stop failed")
        client.containers.list.return_value = [old]
        candidate = actions.candidate
        candidate.rename.side_effect = requests.ConnectionError("rename failed")
        client.containers.create.return_value = candidate
        candidate.attrs = {"NetworkSettings": {"Ports": {"8080/tcp": [{"HostPort": "49152"}]}}}
        logs = actions.logs
        logs.redact_text.side_effect = JobLogs("", self.job.deployment_id, config.internal_service_token).redact_text

        with (
            patch("builder._build", return_value="sha256:img"),
            patch("builder._health_check", actions.probe),
            patch("builder.report_status", actions.status),
            self.assertLogs("builder", level="INFO") as builder_logs,
        ):
            _deploy(client, self.job, self.settings, config, logs)

        calls = actions.mock_calls
        last_write_idx = max(i for i, item in enumerate(calls) if item[0] == "logs.write")
        flush_idx = next(i for i, item in enumerate(calls) if item[0] == "logs.flush")
        live_idx = next(i for i, item in enumerate(calls) if item[0] == "status" and item.args[3] == "LIVE")
        self.assertLess(last_write_idx, flush_idx)
        self.assertLess(flush_idx, live_idx)
        self.assertTrue(any("Container cleanup failed" in m for m in builder_logs.output))
        self.assertTrue(any("Candidate remains active" in m for m in builder_logs.output))
        self.assertTrue(any("[LIVE] web is running at http://localhost:49152" in m for m in builder_logs.output))

    def test_failed_live_callback_preserves_previous_or_both_containers(self):
        config = Config(
            "localhost", 5672, "user", "pass", "/", "deployx.build.jobs", Path("."),
            control_plane_url="http://localhost:8080",
        )
        for error, expect_candidate_removed in (
            (RuntimeError("rejected"), True),
            (RouteUpdateUncertain("timeout"), False),
        ):
            with self.subTest(error=type(error).__name__):
                client = Mock()
                client.containers.get.side_effect = NotFound("absent")
                old = Mock()
                client.containers.list.return_value = [old]
                candidate = Mock()
                client.containers.create.return_value = candidate
                candidate.attrs = {"NetworkSettings": {"Ports": {"8080/tcp": [{"HostPort": "49152"}]}}}

                def fake_status(*_args, **kwargs):
                    if _args[3] == "LIVE":
                        raise error

                with (
                    patch("builder._build", return_value="sha256:img"),
                    patch("builder._health_check"),
                    patch("builder.update_route") as caddy_write,
                    patch("builder.report_status", side_effect=fake_status),
                ):
                    with self.assertRaises(type(error)):
                        _deploy(client, self.job, self.settings, config, Mock())
                caddy_write.assert_not_called()
                old.stop.assert_not_called()
                if expect_candidate_removed:
                    candidate.remove.assert_called_once_with(force=True)
                else:
                    candidate.remove.assert_not_called()

    def test_process_job_reports_redacted_failure_after_logs_close(self):
        config = Config(
            "localhost", 5672, "user", "pass", "/", "deployx.build.jobs", Path("."),
            control_plane_url="http://localhost:8080",
            internal_service_token="secret-tok",
        )
        body = json.dumps({
            "deploymentId": "550e8400-e29b-41d4-a716-446655440000",
            "projectId": "111e8400-e29b-41d4-a716-446655440000",
            "projectName": "web", "repoUrl": "https://example.test/web", "branch": "main", "imageTag": "deployx/web:test",
        }).encode()
        events = []

        class FakeLogs:
            def __init__(self, *_args):
                pass
            def __enter__(self):
                return self
            def __exit__(self, *_):
                events.append("logs_closed")
            def redact_text(self, text):
                return text.replace("secret-tok", "[redacted]")
            def write(self, _text):
                pass

        def fake_report(*args, **kwargs):
            events.append(("status", args[3], kwargs.get("error_message")))

        connection = Mock()
        with (
            patch("main.JobLogs", FakeLogs),
            patch("main.build_and_deploy", side_effect=RuntimeError("boom secret-tok")),
            patch("main.report_status", side_effect=fake_report),
            redirect_stdout(io.StringIO()),
        ):
            _process_job(connection, Mock(), 1, body, config)

        self.assertEqual(events, ["logs_closed", ("status", "FAILED", "boom [redacted]")])
        connection.add_callback_threadsafe.assert_called_once()


class BuildLogNoiseFilterTests(unittest.TestCase):
    def test_suppresses_docker_pull_progress_and_keeps_milestones_and_errors(self):
        events = [
            {"status": "Pulling from library/node", "id": "22"},
            {"status": "Pulling fs layer", "id": "abc"},
            {"status": "Waiting", "id": "def"},
            {"status": "Downloading", "progress": "[==> ] 1MB/10MB", "id": "abc"},
            {"status": "Downloading 2.0MB/10MB", "id": "abc"},
            {"status": "Verifying Checksum", "id": "abc"},
            {"status": "Download complete", "id": "abc"},
            {"status": "Extracting", "progress": "[====>] 10MB/10MB", "id": "abc"},
            {"status": "Extracting 10MB/10MB", "id": "abc"},
            {"status": "Pull complete", "id": "abc"},
            {"status": "Already exists", "id": "ghi"},
            {"status": "Preparing", "id": "jkl"},
            {"status": "Digest: sha256:1234"},
            {"status": "Status: Downloaded newer image for node:22"},
            {"status": "DONE"},
            {"stream": "Step 1/4 : FROM node:22\n"},
            {"status": "Downloading", "error": "Downloading failed: timeout"},
        ]
        self.assertTrue(_is_pull_noise({"status": "Downloading"}))
        self.assertFalse(_is_pull_noise({"status": "Pulling from library/node"}))
        self.assertFalse(_is_pull_noise({"status": "Downloading", "error": "boom"}))

        client = Mock()
        client.api.build.return_value = (event for event in events)
        client.images.get.return_value = Mock(id="sha256:done")
        logs = Mock()
        settings = Settings(Path("."), "Dockerfile", 3000, {}, "/", 200, None)

        with self.assertRaisesRegex(RuntimeError, "Docker image build failed"):
            _build(client, settings, "deployx/app:1", {}, logs)

        written = [c.args[0] for c in logs.write.call_args_list]
        self.assertEqual(written, [
            "Pulling from library/node",
            "Digest: sha256:1234",
            "Status: Downloaded newer image for node:22",
            "DONE",
            "Step 1/4 : FROM node:22\n",
            "Downloading failed: timeout",
        ])
