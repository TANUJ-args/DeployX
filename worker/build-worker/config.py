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

    @classmethod
    def from_env(cls) -> "Config":
        load_dotenv()
        try:
            port = int(os.getenv("RABBITMQ_PORT", "5672"))
        except ValueError as exc:
            raise ValueError("RABBITMQ_PORT must be an integer from 1 to 65535") from exc
        if not 1 <= port <= 65535:
            raise ValueError("RABBITMQ_PORT must be an integer from 1 to 65535")

        return cls(
            rabbitmq_host=os.getenv("RABBITMQ_HOST", "localhost"),
            rabbitmq_port=port,
            rabbitmq_user=os.getenv("RABBITMQ_USER", "deployx"),
            rabbitmq_pass=os.getenv("RABBITMQ_PASS", os.getenv("RABBITMQ_PASSWORD", "changeme")),
            rabbitmq_vhost=os.getenv("RABBITMQ_VHOST", "/"),
            queue_name=os.getenv("QUEUE_NAME", "deployx.build.jobs"),
            work_dir=Path(os.getenv("WORK_DIR", str(Path(tempfile.gettempdir()) / "deployx"))),
        )
