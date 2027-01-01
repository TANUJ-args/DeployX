import os
import tempfile
from dataclasses import dataclass, field
from pathlib import Path

from dotenv import load_dotenv


@dataclass(frozen=True)
class Config:
    rabbitmq_host: str
    rabbitmq_port: int
    rabbitmq_user: str
    rabbitmq_pass: str = field(repr=False)
    rabbitmq_vhost: str
    queue_name: str
    work_dir: Path
    control_plane_url: str = ""
    internal_service_token: str = field(default="", repr=False)
    caddy_admin_url: str = ""
    caddy_server: str = "srv0"
    caddy_upstream_host: str = "host.docker.internal"
    routing_domain: str = "localhost"
    docker_network: str = "deployx-net"
    healthcheck_host: str = "127.0.0.1"
    startup_log_seconds: int = 0
    pull_missing_rollback_image: bool = False

    @classmethod
    def from_env(cls) -> "Config":
        load_dotenv()
        try:
            port = int(os.getenv("RABBITMQ_PORT", "5672"))
        except ValueError as exc:
            raise ValueError("RABBITMQ_PORT must be an integer from 1 to 65535") from exc
        if not 1 <= port <= 65535:
            raise ValueError("RABBITMQ_PORT must be an integer from 1 to 65535")
        try:
            startup_log_seconds = int(os.getenv("STARTUP_LOG_SECONDS", "0"))
        except ValueError:
            raise ValueError("STARTUP_LOG_SECONDS must be an integer from 0 to 30") from None
        if not 0 <= startup_log_seconds <= 30:
            raise ValueError("STARTUP_LOG_SECONDS must be an integer from 0 to 30")

        return cls(
            rabbitmq_host=os.getenv("RABBITMQ_HOST", "localhost"),
            rabbitmq_port=port,
            rabbitmq_user=os.getenv("RABBITMQ_USER", "deployx"),
            rabbitmq_pass=os.getenv("RABBITMQ_PASS", os.getenv("RABBITMQ_PASSWORD", "changeme")),
            rabbitmq_vhost=os.getenv("RABBITMQ_VHOST", "/"),
            queue_name=os.getenv("QUEUE_NAME", "deployx.build.jobs"),
            work_dir=Path(os.getenv("WORK_DIR", str(Path(tempfile.gettempdir()) / "deployx"))),
            control_plane_url=os.getenv("CONTROL_PLANE_URL", ""),
            internal_service_token=os.getenv("INTERNAL_SERVICE_TOKEN", ""),
            caddy_admin_url=os.getenv("CADDY_ADMIN_URL", ""),
            caddy_server=os.getenv("CADDY_HTTP_SERVER", "srv0"),
            caddy_upstream_host=os.getenv("CADDY_UPSTREAM_HOST", "host.docker.internal"),
            routing_domain=os.getenv("DEPLOYX_BASE_DOMAIN", "localhost"),
            docker_network=os.getenv("DEPLOYX_DOCKER_NETWORK", "deployx-net"),
            healthcheck_host=os.getenv("HEALTHCHECK_HOST", "127.0.0.1"),
            startup_log_seconds=startup_log_seconds,
            pull_missing_rollback_image=os.getenv("ROLLBACK_PULL_IMAGE", "").strip().lower() in {"1", "true", "yes"},
        )
