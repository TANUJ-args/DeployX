import logging
import os
import re

import requests

from caddy import RouteUpdateUncertain

logger = logging.getLogger(__name__)


def fetch_project_env(
    project_id: str, *, base_url: str | None = None, token: str | None = None,
) -> dict[str, str]:
    if base_url is None:
        base_url = os.getenv("CONTROL_PLANE_URL", "")
    if not base_url:
        return {}
    if token is None:
        token = os.getenv("INTERNAL_SERVICE_TOKEN", "")
    url = f"{base_url.rstrip('/')}/internal/projects/{project_id}/env"
    try:
        with requests.Session() as session:
            session.trust_env = False
            with session.get(
                url, headers={"X-Internal-Token": token.strip()},
                timeout=(2, 10), allow_redirects=False,
            ) as response:
                if response.status_code == 404:
                    return {}
                if response.status_code != 200:
                    raise RuntimeError(f"Project environment request failed (HTTP {response.status_code})")
                env = response.json()
    except (ValueError, RecursionError):
        raise RuntimeError("Invalid project environment response") from None
    except requests.RequestException:
        raise RuntimeError("Could not reach the Control Plane for project environment") from None

    if not isinstance(env, dict) or any(
        not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", key)
        or not isinstance(value, str) or "\0" in value
        for key, value in env.items()
    ):
        raise RuntimeError("Invalid project environment response")
    return env


def report_status(
    base_url: str,
    deployment_id: str,
    token: str,
    status: str,
    *,
    assigned_port: int | None = None,
    image_digest: str | None = None,
    error_message: str | None = None,
    strict: bool = False,
) -> None:
    if not base_url:
        return

    url = f"{base_url.rstrip('/')}/internal/deployments/{deployment_id}/status"
    cleaned_token = token.strip() if token else ""
    headers = {"X-Internal-Token": cleaned_token} if cleaned_token else {}
    payload: dict[str, object] = {"status": status}
    if assigned_port is not None:
        payload["assignedPort"] = assigned_port
    if image_digest is not None:
        payload["imageDigest"] = image_digest
    if error_message is not None:
        payload["errorMessage"] = error_message

    try:
        with requests.Session() as session:
            session.trust_env = False
            with session.patch(
                url,
                json=payload,
                headers=headers,
                timeout=(2, 10),
                allow_redirects=False,
            ) as response:
                if 200 <= response.status_code < 300:
                    return
                reason = f"HTTP {response.status_code}"
                if strict:
                    if response.status_code < 500:
                        raise RuntimeError(
                            f"Control Plane rejected {status} status update ({reason})"
                        )
                    raise RouteUpdateUncertain(
                        f"Control Plane returned {reason} while activating {status}. "
                        "Both containers were retained."
                    )
    except requests.RequestException as exc:
        reason = type(exc).__name__
        if strict:
            raise RouteUpdateUncertain(
                f"Control Plane {status} callback could not be confirmed ({reason}). "
                "Both containers were retained."
            ) from None

    logger.warning(
        "Deployment status callback (%s -> %s) failed (%s).",
        deployment_id,
        status,
        reason,
    )
