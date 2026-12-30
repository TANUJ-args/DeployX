import json
import logging
import os
import re
import shutil
import stat
import subprocess
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlsplit
from uuid import UUID

import docker
from docker.errors import BuildError, NotFound

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class BuildJob:
    deployment_id: str
    project_name: str
    repo_url: str
    branch: str
    container_port: int
    image_tag: str

    @classmethod
    def from_message(cls, body: bytes) -> "BuildJob":
        payload = json.loads(body.decode("utf-8"))
        if not isinstance(payload, dict):
            raise ValueError("expected a JSON object")
        if payload.get("jobType", "BUILD_AND_DEPLOY") != "BUILD_AND_DEPLOY":
            raise ValueError("jobType must be BUILD_AND_DEPLOY when supplied")

        for key in ("deploymentId", "projectId", "projectName", "repoUrl", "branch", "imageTag"):
            value = payload.get(key)
            if not isinstance(value, str) or not value.strip() or not value.isprintable():
                raise ValueError(f"{key} must be a nonempty string without control characters")

        for key in ("deploymentId", "projectId"):
            try:
                canonical_id = str(UUID(payload[key]))
            except ValueError:
                raise ValueError(f"{key} must be a hyphenated UUID") from None
            if payload[key].lower() != canonical_id:
                raise ValueError(f"{key} must be a hyphenated UUID")
        if not re.fullmatch(r"[A-Za-z0-9_.-]+", payload["projectName"]):
            raise ValueError("projectName must use only letters, digits, dots, underscores or hyphens")

        try:
            repo = urlsplit(payload["repoUrl"])
            valid_repo = (
                repo.scheme in {"http", "https"} and repo.hostname and repo.path.strip("/")
                and repo.username is None and not repo.query and not repo.fragment
                and not any(char.isspace() for char in payload["repoUrl"])
            )
        except ValueError:
            valid_repo = False
        if not valid_repo:
            raise ValueError("repoUrl must be an HTTP(S) repository URL without credentials, query or fragment")

        port = payload.get("containerPort")
        if type(port) is not int or not 1 <= port <= 65535:
            raise ValueError("containerPort must be an integer from 1 to 65535")
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_./:-]*", payload["imageTag"]):
            raise ValueError("imageTag must be a Docker image reference")

        return cls(
            deployment_id=payload["deploymentId"],
            project_name=payload["projectName"],
            repo_url=payload["repoUrl"],
            branch=payload["branch"],
            container_port=port,
            image_tag=payload["imageTag"],
        )


def _print_build_logs(events):
    for event in events:
        message = event.get("stream") or event.get("status") or event.get("error")
        if message:
            print(message.rstrip("\r\n"), flush=True)


def _remove_read_only(function, path, exc_info):
    # Python 3.11 uses onerror; Windows git pack files can be read-only.
    if os.name != "nt" or not isinstance(exc_info[1], PermissionError):
        raise exc_info[1]
    os.chmod(path, stat.S_IWRITE)
    function(path)


def build_and_deploy(job: BuildJob, work_dir: Path) -> None:
    temp_dir = work_dir / job.deployment_id
    temp_dir.mkdir(parents=True)
    try:
        try:
            subprocess.run(
                ["git", "clone", "--depth", "1", "--branch", job.branch, "--", job.repo_url, str(temp_dir)],
                check=True,
                env={**os.environ, "GIT_TERMINAL_PROMPT": "0"},
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
        except subprocess.CalledProcessError as exc:
            raise RuntimeError(f"git clone failed (exit {exc.returncode}). Check repository access and branch.") from None

        if not (temp_dir / "Dockerfile").is_file():
            raise RuntimeError("Repository has no Dockerfile at its root")

        client = docker.from_env()
        try:
            try:
                image, events = client.images.build(path=str(temp_dir), tag=job.image_tag, rm=True)
            except BuildError as exc:
                _print_build_logs(exc.build_log)
                raise RuntimeError("Docker image build failed. See the build output.") from None
            _print_build_logs(events)

            name = f"deployx-{job.project_name}"
            try:
                old_container = client.containers.get(name)
            except NotFound:
                pass
            else:
                old_container.stop()
                old_container.remove()

            port_key = f"{job.container_port}/tcp"
            container = client.containers.run(image.id, detach=True, name=name, ports={port_key: None})
            container.reload()
            bindings = container.attrs["NetworkSettings"]["Ports"].get(port_key)
            if not bindings or not bindings[0].get("HostPort"):
                raise RuntimeError(f"Docker assigned no host port for {port_key}")
            logger.info("[LIVE] %s is running at http://localhost:%s", job.project_name, bindings[0]["HostPort"])
        finally:
            client.close()
    finally:
        shutil.rmtree(temp_dir, onerror=_remove_read_only)
