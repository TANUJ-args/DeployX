import json
import logging
import os
import re
import shutil
import stat
import subprocess
import threading
import time
from dataclasses import dataclass, field
from pathlib import Path
from urllib.parse import urlsplit
from uuid import UUID, uuid4

import docker
import requests
from docker.errors import DockerException, ImageNotFound, NotFound

from caddy import RouteUpdateUncertain, route_payload, update_route
from config import Config
from control_plane import fetch_project_env, report_status
from job_logs import MAX_LINE_LENGTH, JobLogs
from manifest import Settings, resolve_settings

logger = logging.getLogger(__name__)

PROJECT_LABEL = "deployx.project-id"
DEPLOYMENT_LABEL = "deployx.deployment-id"
HOSTNAME_LABEL = "deployx.hostname"


@dataclass(frozen=True)
class BuildJob:
    deployment_id: str
    project_id: str
    project_name: str
    repo_url: str
    branch: str
    image_tag: str
    settings: dict = field(repr=False)
    job_type: str = "BUILD_AND_DEPLOY"

    @classmethod
    def from_message(cls, body: bytes) -> "BuildJob":
        payload = json.loads(body.decode("utf-8"))
        if not isinstance(payload, dict):
            raise ValueError("expected a JSON object")
        raw_job_type = payload.get("jobType", "BUILD_AND_DEPLOY")
        job_type = "BUILD_AND_DEPLOY" if raw_job_type is None else raw_job_type
        if job_type not in {"BUILD_AND_DEPLOY", "ROLLBACK"}:
            raise ValueError("jobType must be BUILD_AND_DEPLOY or ROLLBACK when supplied")

        required_keys = ("deploymentId", "projectId", "projectName", "imageTag")
        if job_type == "BUILD_AND_DEPLOY":
            required_keys = ("deploymentId", "projectId", "projectName", "repoUrl", "branch", "imageTag")
        for key in required_keys:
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

        repo_url = payload.get("repoUrl") or ""
        branch = payload.get("branch") or ""
        if job_type == "BUILD_AND_DEPLOY":
            try:
                repo = urlsplit(repo_url)
                valid_repo = (
                    repo.scheme in {"http", "https"} and repo.hostname and repo.path.strip("/")
                    and repo.username is None and not repo.query and not repo.fragment
                    and not any(char.isspace() for char in repo_url)
                )
            except ValueError:
                valid_repo = False
            if not valid_repo:
                raise ValueError("repoUrl must be an HTTP(S) repository URL without credentials, query or fragment")

        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_./:-]*", payload["imageTag"]):
            raise ValueError("imageTag must be a Docker image reference")

        return cls(
            deployment_id=payload["deploymentId"],
            project_id=str(UUID(payload["projectId"])),
            project_name=payload["projectName"],
            repo_url=repo_url if isinstance(repo_url, str) else "",
            branch=branch if isinstance(branch, str) else "",
            image_tag=payload["imageTag"],
            settings=payload,
            job_type=job_type,
        )


def _remove_read_only(function, path, exc_info):
    # Python 3.11 uses onerror; Windows git pack files can be read-only.
    if os.name != "nt" or not isinstance(exc_info[1], PermissionError):
        raise exc_info[1]
    os.chmod(path, stat.S_IWRITE)
    function(path)


def _clone(job: BuildJob, directory: Path, logs: JobLogs) -> None:
    command = ["git", "clone", "--depth", "1", "--progress", "--branch", job.branch, "--", job.repo_url, str(directory)]
    with subprocess.Popen(
        command, env={**os.environ, "GIT_TERMINAL_PROMPT": "0"},
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace",
    ) as process:
        for line in process.stdout:
            logs.write(line)
        if code := process.wait():
            raise RuntimeError(f"git clone failed (exit {code}). Check repository access and branch.")


_PULL_NOISE_STATUSES = {
    "pulling fs layer",
    "waiting",
    "downloading",
    "verifying checksum",
    "download complete",
    "extracting",
    "pull complete",
    "already exists",
    "preparing",
}


def _is_pull_noise(event: dict) -> bool:
    if event.get("error") or event.get("errorDetail") or event.get("stream"):
        return False
    status = event.get("status")
    if not isinstance(status, str):
        return False
    normalized = status.strip().lower()
    if normalized in _PULL_NOISE_STATUSES:
        return True
    return normalized.startswith(("downloading ", "extracting "))


def _build(client, settings: Settings, tag: str, labels: dict, logs: JobLogs) -> str:
    events = client.api.build(
        path=str(settings.context), dockerfile=settings.dockerfile, tag=tag,
        decode=True, rm=True, forcerm=True, labels=labels, use_config_proxy=False,
    )
    try:
        for event in events:
            if _is_pull_noise(event):
                continue
            error = event.get("error") or event.get("errorDetail", {}).get("message")
            line = error or event.get("stream") or event.get("status")
            if line:
                logs.write(line)
            if error:
                raise RuntimeError("Docker image build failed. See the build output.")
    finally:
        events.close()
    return client.images.get(tag).id


def _previous_containers(client, name, project_id):
    previous = client.containers.list(all=True, filters={"label": f"{PROJECT_LABEL}={project_id}"})
    try:
        canonical = client.containers.get(name)
    except NotFound:
        return previous
    if canonical.labels.get(PROJECT_LABEL) not in (None, project_id):
        raise RuntimeError("The canonical container name belongs to a different project")
    if all(container.id != canonical.id for container in previous):
        previous.append(canonical)
    return previous


def _health_check(container, url: str, expected_status: int, logs: JobLogs, attempts: int = 15) -> None:
    with requests.Session() as session:
        session.trust_env = False
        for attempt in range(1, attempts + 1):
            container.reload()
            if container.status in {"exited", "dead", "restarting"}:
                raise RuntimeError(f"Candidate container is {container.status}")
            try:
                with session.get(url, timeout=2, allow_redirects=False, stream=True) as response:
                    logs.write(f"Health check {attempt}/{attempts}: HTTP {response.status_code}")
                    if response.status_code == expected_status:
                        return
            except requests.RequestException as exc:
                logs.write(f"Health check {attempt}/{attempts}: {type(exc).__name__}")
            if attempt < attempts:
                time.sleep(1)
    raise RuntimeError(f"Candidate did not return HTTP {expected_status} on its health path")


def _tail_startup(container, seconds: int, logs: JobLogs) -> None:
    # Docker stops following automatically at the server-side deadline.
    try:
        stream = container.logs(stream=True, follow=True, tail=100, until=int(time.time()) + seconds + 1)
        # Docker can split a secret across frames. Redact only complete lines.
        pending = bytearray()
        for chunk in stream:
            for part in chunk.splitlines(keepends=True):
                if len(pending) <= MAX_LINE_LENGTH:
                    pending.extend(part[:MAX_LINE_LENGTH + 1])
                if part.endswith((b"\n", b"\r")):
                    logs.write(pending.decode("utf-8", errors="replace")
                               if len(pending) <= MAX_LINE_LENGTH else "[oversized startup line omitted]")
                    pending.clear()
        if pending and len(pending) <= MAX_LINE_LENGTH:
            logs.write(pending.decode("utf-8", errors="replace"))
    except (DockerException, requests.RequestException) as exc:
        logs.write(f"Container log tail unavailable ({type(exc).__name__})")


def _remove_container(container, logs: JobLogs, *, force: bool = False, local_only: bool = False) -> None:
    try:
        if not force:
            container.stop()
        container.remove(force=force)
    except NotFound:
        pass
    except (DockerException, requests.RequestException) as exc:
        message = f"Container cleanup failed for {container.name} ({type(exc).__name__})"
        if local_only:
            logger.warning("%s", logs.redact_text(message))
        else:
            logs.write(message)


def _resolve_rollback_image(client, job: BuildJob, config: Config, logs: JobLogs) -> str:
    try:
        image = client.images.get(job.image_tag)
    except ImageNotFound:
        if not config.pull_missing_rollback_image:
            raise RuntimeError(f"Rollback image '{job.image_tag}' was not found locally") from None
        logs.write(f"Rollback image {job.image_tag} not found locally; pulling from registry")
        try:
            image = client.images.pull(job.image_tag)
        except (DockerException, requests.RequestException) as exc:
            raise RuntimeError(f"Failed to pull rollback image '{job.image_tag}': {exc}") from None
    logs.write(f"Using rollback image {job.image_tag}")
    return image.id


def _deploy(
    client, job: BuildJob, settings: Settings, config: Config, logs: JobLogs,
    *, project_env: dict[str, str] | None = None,
) -> None:
    name = f"deployx-{job.project_name}"
    hostname = settings.hostname
    previous = _previous_containers(client, name, job.project_id)
    if hostname and not config.control_plane_url and not config.caddy_admin_url:
        raise ValueError("CADDY_ADMIN_URL or CONTROL_PLANE_URL is required for a routed deployment")
    if not hostname and any(container.labels.get(HOSTNAME_LABEL) for container in previous):
        raise ValueError("An existing routed project requires hostname or routing.subdomain")

    labels = {PROJECT_LABEL: job.project_id, DEPLOYMENT_LABEL: job.deployment_id}
    if job.job_type == "ROLLBACK":
        image = _resolve_rollback_image(client, job, config, logs)
    else:
        logs.write("Building Docker image")
        report_status(config.control_plane_url, job.deployment_id, config.internal_service_token, "BUILDING")
        image = _build(client, settings, job.image_tag, labels, logs)
    port_key = f"{settings.port}/tcp"
    if hostname:
        labels = {**labels, HOSTNAME_LABEL: hostname}
    network = {"network": config.docker_network} if hostname else {}
    candidate = client.containers.create(
        image, detach=True, name=f"{name}-{uuid4().hex[:12]}", ports={port_key: None},
        environment=settings.env | (project_env or {}), labels=labels, **network,
    )
    keep_candidate = False
    try:
        logs.write(f"Starting candidate container {candidate.name}")
        report_status(config.control_plane_url, job.deployment_id, config.internal_service_token, "DEPLOYING")
        candidate.start()
        candidate.reload()
        bindings = candidate.attrs["NetworkSettings"]["Ports"].get(port_key)
        if not bindings:
            raise RuntimeError("Docker assigned no host port")
        port = int(bindings[0]["HostPort"])
        health_url = f"http://{config.healthcheck_host}:{port}{settings.health_path}"
        report_status(config.control_plane_url, job.deployment_id, config.internal_service_token, "HEALTH_CHECKING")
        if config.startup_log_seconds:
            tail = threading.Thread(target=_tail_startup, args=(candidate, config.startup_log_seconds, logs), daemon=True)
            tail.start()
            try:
                _health_check(candidate, health_url, settings.health_status, logs)
            finally:
                tail.join(timeout=config.startup_log_seconds + 3)
            _health_check(candidate, health_url, settings.health_status, logs, attempts=1)
        else:
            _health_check(candidate, health_url, settings.health_status, logs)

        live_reported = False
        if config.control_plane_url:
            # Java is the single Caddy writer when CONTROL_PLANE_URL is configured.
            # Flush final remote log line before PATCH LIVE triggers notifyComplete() / event:done.
            route_note = f" (target route http://{hostname})" if hostname else ""
            logs.write(
                f"Candidate {job.project_name} is healthy at http://localhost:{port}{route_note}; "
                "reporting LIVE status to control plane"
            )
            logs.flush()
            try:
                report_status(
                    config.control_plane_url,
                    job.deployment_id,
                    config.internal_service_token,
                    "LIVE",
                    assigned_port=port,
                    image_digest=image,
                    strict=True,
                )
            except RouteUpdateUncertain:
                keep_candidate = True
                raise
            live_reported = True
        elif hostname:
            logs.write(f"Updating Caddy route for {hostname}")
            try:
                update_route(config.caddy_admin_url, config.caddy_server,
                             route_payload(job.project_id, hostname, config.caddy_upstream_host, port))
            except RouteUpdateUncertain:
                keep_candidate = True
                raise
        keep_candidate = True
        for old in previous:
            _remove_container(old, logs, local_only=live_reported)
        try:
            candidate.rename(name)
        except (DockerException, requests.RequestException):
            message = f"Candidate remains active as {candidate.name}. Its project label is available for cleanup."
            if live_reported:
                logger.warning("%s", logs.redact_text(message))
            else:
                logs.write(message)
        live_message = f"[LIVE] {job.project_name} is running at http://localhost:{port}"
        if live_reported:
            logger.info("%s", logs.redact_text(live_message))
        else:
            logs.write(live_message)
    finally:
        if not keep_candidate:
            _remove_container(candidate, logs, force=True)


def build_and_deploy(job: BuildJob, config: Config, logs: JobLogs) -> None:
    project_env = fetch_project_env(
        job.project_id, base_url=config.control_plane_url, token=config.internal_service_token,
    )
    logs.redact(project_env.values())
    if job.job_type == "ROLLBACK":
        logs.write(
            f"Starting rollback deployment {job.deployment_id} for {job.project_name} "
            f"using image {job.image_tag}"
        )
        settings = resolve_settings(None, job.settings, config.routing_domain, require_repo=False)
        logs.redact(settings.secret_values)
        client = docker.from_env()
        try:
            _deploy(client, job, settings, config, logs, project_env=project_env)
        finally:
            client.close()
        return

    logs.write(f"Starting deployment {job.deployment_id} for {job.project_name}")
    temp_dir = config.work_dir / job.deployment_id
    temp_dir.mkdir(parents=True)
    try:
        logs.write("Cloning repository")
        report_status(config.control_plane_url, job.deployment_id, config.internal_service_token, "CLONING")
        _clone(job, temp_dir, logs)
        settings = resolve_settings(temp_dir, job.settings, config.routing_domain)
        logs.redact(settings.secret_values)
        client = docker.from_env()
        try:
            _deploy(client, job, settings, config, logs, project_env=project_env)
        finally:
            client.close()
    finally:
        shutil.rmtree(temp_dir, onerror=_remove_read_only)
