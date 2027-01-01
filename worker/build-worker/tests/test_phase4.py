import io
import json
import os
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import Mock, patch

import requests

from builder import _tail_startup
from config import Config
from control_plane import fetch_project_env
from job_logs import JobLogs
from main import _process_job


class ProjectEnvTests(unittest.TestCase):
    def setUp(self):
        factory = self.enterContext(patch("requests.Session"))
        self.session = factory.return_value.__enter__.return_value
        self.response = self.session.get.return_value.__enter__.return_value
        self.response.status_code = 200
        self.session.post.return_value.__enter__.return_value.status_code = 200
        self.session.patch.return_value.__enter__.return_value.status_code = 200
        self.stdout = self.enterContext(redirect_stdout(io.StringIO()))
        self.config = Config(
            "localhost", 5672, "user", "pass", "/", "jobs",
            Path(self.enterContext(tempfile.TemporaryDirectory())),
            control_plane_url="http://control/", internal_service_token="internal-token",
        )
        self.body = json.dumps({
            "deploymentId": "550e8400-e29b-41d4-a716-446655440000",
            "projectId": "111e8400-e29b-41d4-a716-446655440000",
            "projectName": "web", "repoUrl": "https://example.test/web",
            "branch": "main", "imageTag": "deployx/web:test",
            "envVars": {"MODE": "job"},
        }).encode()

    def test_unconfigured_skips_request(self):
        with patch.dict(os.environ, {"CONTROL_PLANE_URL": ""}):
            self.assertEqual(fetch_project_env("p"), {})
        self.session.get.assert_not_called()

    def test_404_preserves_defaults(self):
        self.response.status_code = 404
        with patch.dict(os.environ, {
            "CONTROL_PLANE_URL": "http://control/", "INTERNAL_SERVICE_TOKEN": " tok ",
        }):
            self.assertEqual(fetch_project_env("p"), {})
        self.session.get.assert_called_once_with(
            "http://control/internal/projects/p/env", headers={"X-Internal-Token": "tok"},
            timeout=(2, 10), allow_redirects=False,
        )
        self.response.json.assert_not_called()
        self.assertFalse(self.session.trust_env)

    def test_unreachable_reports_safe_failure_before_clone(self):
        self.session.get.side_effect = requests.ConnectionError("sensitive-details")
        with patch("builder._clone") as clone:
            _process_job(Mock(), Mock(), 1, self.body, self.config)
        clone.assert_not_called()
        payload = self.session.patch.call_args.kwargs["json"]
        self.assertEqual(payload["status"], "FAILED")
        self.assertIn("Control Plane", payload["errorMessage"])
        self.assertNotIn("sensitive-details", str(payload) + self.stdout.getvalue())

    def test_rejects_invalid_responses_without_echoing_values(self):
        for status, body in [(403, {}), (500, {}), (200, {"A": ["private-value"]}),
                             (200, {"BAD=KEY": "private-value"})]:
            with self.subTest(status=status, body=body):
                self.response.status_code = status
                self.response.json.return_value = body
                with self.assertRaises(RuntimeError) as error:
                    fetch_project_env("p", base_url="http://control", token="tok")
                self.assertNotIn("private-value", str(error.exception))

    def test_runtime_precedence_and_redacted_failure(self):
        def clone(job, root, logs):
            (root / "Dockerfile").touch()
            (root / "deployx.yaml").write_text(
                "version: 1\nrun:\n  env:\n    KEY: default\n    KEEP: from-file\n"
            )

        self.response.json.return_value = {"KEY": "abcdef", "MODE": "private-mode"}
        with (
            patch("builder._clone", side_effect=clone),
            patch("builder.docker.from_env") as docker,
            patch("builder._previous_containers", return_value=[]),
            patch("builder._build", return_value="image") as build,
        ):
            create = docker.return_value.containers.create
            create.side_effect = RuntimeError("failed abcdef\nprivate-mode internal-token " + "x" * 600)
            _process_job(Mock(), Mock(), 1, self.body, self.config)

        self.assertEqual(build.call_args.args[1].env, {"KEY": "default", "KEEP": "from-file", "MODE": "job"})
        self.assertEqual(create.call_args.kwargs["environment"],
                         {"KEY": "abcdef", "KEEP": "from-file", "MODE": "private-mode"})
        payload = self.session.patch.call_args.kwargs["json"]
        self.assertEqual(payload["status"], "FAILED")
        self.assertLessEqual(len(payload["errorMessage"]), 500)
        self.assertTrue(payload["errorMessage"].startswith("failed [redacted] [redacted] [redacted]"))
        posted = [call.kwargs["json"] for call in self.session.post.call_args_list]
        for output in (self.stdout.getvalue(), str(posted), payload["errorMessage"]):
            self.assertIn("[redacted]", output)
            for secret in ("abcdef", "private-mode", "internal-token"):
                self.assertNotIn(secret, output)

    def test_startup_secret_split_across_frames(self):
        container = Mock()
        container.logs.return_value = [b"key=abc", b"def\nsecond", b"-part"]
        with JobLogs("http://control", "deployment", "token") as logs:
            logs.redact(["abcdef\nsecond-part"])
            self.assertEqual(logs.redact_text("abcdef\nsecond-part"), "[redacted]")
            _tail_startup(container, 1, logs)
        self.assertEqual(self.stdout.getvalue().splitlines(), ["key=[redacted]", "[redacted]"])
        lines = [item["line"] for call in self.session.post.call_args_list
                 for item in call.kwargs["json"]["lines"]]
        self.assertEqual(lines, self.stdout.getvalue().splitlines())
