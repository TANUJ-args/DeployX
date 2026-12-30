# DeployX Build Worker

The Phase 1 worker consumes one build job at a time. It shallow-clones the requested branch, builds the root `Dockerfile`, replaces the project's container, and logs the Docker-assigned host port.

## Run locally

Install Python 3.11+ and Git. Start Docker Desktop in Linux containers mode on Windows or Docker Engine on Linux before running a deployment. If you are using the project's local broker, run this from the repository root in a separate terminal.

```sh
docker compose up -d rabbitmq
```

From the repository root on Windows PowerShell, create the virtual environment and start the worker.

```powershell
Set-Location worker/build-worker
py -3 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe main.py
```

On Linux, run the following.

```sh
cd worker/build-worker
python3 -m venv .venv
./.venv/bin/python -m pip install -r requirements.txt
./.venv/bin/python main.py
```

| Variable | Default |
| --- | --- |
| `RABBITMQ_HOST` | `localhost` |
| `RABBITMQ_PORT` | `5672` |
| `RABBITMQ_USER` | `deployx` |
| `RABBITMQ_PASS` | `RABBITMQ_PASSWORD` from the Compose configuration, or `changeme` |
| `RABBITMQ_VHOST` | `/` |
| `QUEUE_NAME` | `deployx.build.jobs` |
| `WORK_DIR` | The OS temp directory plus `deployx` (usually `/tmp/deployx` on Linux) |

Export overrides or put them in a local `.env` file. Shell environment variables take precedence. Use the same broker, virtual host, and queue as the Control Plane when testing together.

## Publish a sample job

Wait for `Waiting for jobs on deployx.build.jobs` in the worker terminal. In a second terminal from `worker/build-worker`, start the virtual environment's Python prompt.

```powershell
.\.venv\Scripts\python.exe
```

```sh
./.venv/bin/python
```

Paste the following into the Python prompt. It publishes a persistent JSON message to the same durable queue that the worker consumes. The example uses Docker's [welcome-to-docker sample application](https://github.com/docker/welcome-to-docker).

```python
import pika
from config import Config
config = Config.from_env()
params = pika.ConnectionParameters(host=config.rabbitmq_host, port=config.rabbitmq_port, virtual_host=config.rabbitmq_vhost, credentials=pika.PlainCredentials(config.rabbitmq_user, config.rabbitmq_pass))
connection = pika.BlockingConnection(params)
channel = connection.channel()
channel.queue_declare(queue=config.queue_name, durable=True)
body = '''{
  "deploymentId": "550e8400-e29b-41d4-a716-446655440000",
  "projectId": "111e8400-e29b-41d4-a716-446655440000",
  "projectName": "deployx-demo",
  "repoUrl": "https://github.com/docker/welcome-to-docker.git",
  "branch": "main",
  "containerPort": 3000,
  "imageTag": "deployx/deployx-demo:550e8400"
}'''
channel.basic_publish(exchange="", routing_key=config.queue_name, body=body.encode("utf-8"), properties=pika.BasicProperties(content_type="application/json", delivery_mode=2))
connection.close()
exit()
```

Open the URL logged as `[LIVE] deployx-demo is running at http://localhost:<port>`. Publish again with a fresh `deploymentId` and image tag to check that the worker replaces the existing container. The worker removes the checkout from `WORK_DIR` after both successful and failed builds.

Use public HTTP(S) Git repositories with a root `Dockerfile`. Choose project names that use ASCII letters, digits, dots, underscores, and hyphens so the exact `deployx-<projectName>` container name is valid. A broker disconnect before acknowledgement can cause redelivery. Malformed messages and failed jobs are logged and acknowledged so later jobs can proceed.

Deploy only repositories you trust. Docker publishes the assigned port on the host's configured interfaces. `[LIVE]` reports a port assignment. The app may need additional startup time before it responds.
