import json
import re
from dataclasses import dataclass, field
from pathlib import Path, PureWindowsPath

import yaml


@dataclass(frozen=True)
class Settings:
    context: Path
    dockerfile: str
    port: int
    env: dict[str, str] = field(repr=False)
    health_path: str
    health_status: int
    hostname: str | None
    secret_values: tuple[str, ...] = field(default=(), repr=False, compare=False)


def _mapping(value, name):
    if not isinstance(value, dict) or any(not isinstance(key, str) for key in value):
        raise ValueError(f"{name} must be a mapping with string keys")
    return value


def _inside(root: Path, value, name: str) -> Path:
    if (
        not isinstance(value, str) or not value.strip() or not value.isprintable()
        or "\\" in value or Path(value).is_absolute() or PureWindowsPath(value).drive
    ):
        raise ValueError(f"{name} must be a relative path using forward slashes")
    result = (root / value).resolve()
    if not result.is_relative_to(root):
        raise ValueError(f"{name} must stay inside its parent directory")
    return result


def read_manifest(root: Path, override: str | None) -> dict:
    candidates = [override] if override is not None else ["deployx.yaml", "deployx.yml"]
    for candidate in candidates:
        path = _inside(root, candidate, "deployxConfigPath")
        if not path.is_file():
            if override is not None or path.exists():
                raise ValueError("DeployX manifest is not a file")
            continue
        with path.open("rb") as stream:
            contents = stream.read(65537)
        if len(contents) > 65536:
            raise ValueError("DeployX manifest exceeds 64 KiB")
        try:
            data = yaml.safe_load(contents)
        except (yaml.YAMLError, RecursionError):
            raise ValueError("DeployX manifest contains invalid YAML") from None
        data = _mapping(data, "DeployX manifest")
        if type(data.get("version")) not in (int, str) or str(data["version"]) != "1":
            raise ValueError("DeployX manifest requires version: 1")
        return data
    return {}


def _env(value, name):
    result = {}
    for key, item in _mapping(value, name).items():
        if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", key) or type(item) not in (str, bool, int, float):
            raise ValueError(f"{name} requires shell variable names and scalar values")
        result[key] = str(item).lower() if isinstance(item, bool) else str(item)
        if "\0" in result[key]:
            raise ValueError(f"{name} values must not contain NUL")
    return result


def _dns(value, name):
    if not isinstance(value, str) or len(value) > 253 or not all(
        re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
        for label in value.lower().split(".")
    ):
        raise ValueError(f"{name} must be a DNS name")
    return value.lower()


def _api_override(job: dict) -> dict:
    raw = job.get("deployxYamlOverride")
    if raw is None:
        return {}
    if isinstance(raw, str):
        if len(raw) > 65536:
            raise ValueError("deployxYamlOverride exceeds 64 KiB")
        try:
            # The Control Plane sends its validated YAML override as serialized JSON.
            raw = json.loads(raw)
        except (ValueError, RecursionError):
            raise ValueError("deployxYamlOverride must be a JSON object") from None
    return _mapping(raw, "deployxYamlOverride")


def resolve_settings(
    root: Path | None, job: dict, routing_domain: str, *, require_repo: bool = True,
) -> Settings:
    if require_repo:
        if root is None:
            raise ValueError("Repository root is required for build jobs")
        root = root.resolve()
        manifest = read_manifest(root, job.get("deployxConfigPath"))
    else:
        manifest = {}
    override = _api_override(job)
    override_sections = {key: _mapping(override.get(key, {}), key).copy()
                         for key in ("build", "run", "healthcheck", "routing")}
    if "containerPort" in override:
        override_sections["run"]["port"] = override["containerPort"]
    if "healthCheckPath" in override:
        override_sections["healthcheck"]["path"] = override["healthCheckPath"]
    sections = {
        key: _mapping(manifest.get(key, {}), key) | values | _mapping(job.get(key, {}), key)
        for key, values in override_sections.items()
    }
    build, run, health, routing = (sections[key] for key in ("build", "run", "healthcheck", "routing"))
    if require_repo:
        context = _inside(root, build.get("context", "."), "build.context")
        dockerfile = _inside(context, build.get("dockerfile", "Dockerfile"), "build.dockerfile")
        if not context.is_dir() or not dockerfile.is_file():
            raise ValueError("Build context or Dockerfile does not exist")
        dockerfile_rel = dockerfile.relative_to(context).as_posix()
    else:
        context = Path(".")
        dockerfile_rel = "Dockerfile"

    port = job.get("containerPort", run.get("port", 8080))
    if type(port) is not int or not 1 <= port <= 65535:
        raise ValueError("containerPort or run.port must be an integer from 1 to 65535")
    job_env = (
        _env(override_sections["run"].get("env", {}), "override run.env")
        | _env(override.get("env", {}), "override env")
        | _env(job.get("run", {}).get("env", {}), "job run.env")
        | _env(job.get("envVars", {}), "envVars")
    )
    env = _env(manifest.get("run", {}).get("env", {}), "manifest run.env") | job_env
    path = job.get("healthCheckPath", health.get("path", "/"))
    if (not isinstance(path, str) or not path.startswith("/") or path.startswith("//")
            or any(char.isspace() or not char.isprintable() or char in "#\\" for char in path)):
        raise ValueError("healthcheck.path must be an HTTP path starting with /")
    status = health.get("expectedStatus", 200)
    if type(status) is not int or not 100 <= status <= 599:
        raise ValueError("healthcheck.expectedStatus must be an HTTP status code")

    hostname = job.get("hostname")
    if hostname is not None:
        hostname = _dns(hostname, "hostname")
    elif "subdomain" in job or "subdomain" in routing:
        subdomain = _dns(job.get("subdomain", routing.get("subdomain")), "routing.subdomain")
        if "." in subdomain or not routing_domain:
            raise ValueError("routing.subdomain requires one label and DEPLOYX_BASE_DOMAIN")
        hostname = _dns(f"{subdomain}.{routing_domain}", "routing hostname")
    return Settings(context, dockerfile_rel, port, env, path, status, hostname,
                    tuple(job_env.values()))
