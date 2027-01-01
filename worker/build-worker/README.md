# DeployX Build Worker

The worker consumes one job at a time from `deployx.build.jobs`. It shallow-clones the requested branch, resolves repository and API settings, builds the image, and starts a candidate on a fresh host port. It checks the candidate's HTTP endpoint, switches the project's Caddy route when configured, and then removes the previous container.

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
| `CONTROL_PLANE_URL` | Empty. Set to the Control Plane base URL, for example `http://localhost:8080`, to send live logs, status callbacks (`PATCH /internal/deployments/{deploymentId}/status`), and delegate Caddy route writes to the Control Plane (single Caddy writer). |
| `INTERNAL_SERVICE_TOKEN` | Empty. Match the Control Plane's value when it requires a token. |
| `CADDY_ADMIN_URL` | Empty. Used only in standalone worker mode when `CONTROL_PLANE_URL` is unset. For local Compose, use `http://localhost:2019`. |
| `CADDY_HTTP_SERVER` | `srv0`. This HTTP server must already have a routes array. |
| `CADDY_UPSTREAM_HOST` | `host.docker.internal`. Must resolve from Caddy to the Docker host's published ports. On Linux, configure the Caddy container's host-gateway alias or set a reachable host address. |
| `DEPLOYX_BASE_DOMAIN` | `localhost`. Set to the Control Plane's routing base domain. |
| `DEPLOYX_DOCKER_NETWORK` | `deployx-net`. Routed apps join this existing network. |
| `HEALTHCHECK_HOST` | `127.0.0.1`. Change to a reachable Docker host if the worker probes remotely. |
| `STARTUP_LOG_SECONDS` | `0`. Set to 1–30 to follow initial container output and check health again before cutover. |

Export overrides or put them in a local `.env` file. Shell environment variables take precedence. Use the same broker, virtual host, and queue as the Control Plane when testing together.

## Repository manifest

Add `deployx.yaml` or `deployx.yml` to the checkout root. When both are present, the worker reads `deployx.yaml`. A job's `deployxConfigPath` can select another file inside the checkout.

```yaml
version: 1
build:
  context: ./app
  dockerfile: Dockerfile
run:
  port: 8080
  env:
    APP_MODE: production
healthcheck:
  path: /ready
  expectedStatus: 200
routing:
  subdomain: my-app
```

The Dockerfile path is relative to the build context. Both must stay inside the checkout. Keep `run.env` values non-secret and quote values that must remain strings.

Settings apply in this order, from lowest to highest priority.

1. The defaults are context `.`, `Dockerfile`, port `8080` when omitted, health path `/` with HTTP 200, and direct access on the published host port.
2. The repository manifest supplies project defaults.
3. The job's `deployxYamlOverride` supplies the Control Plane's serialized JSON override. The worker accepts its flat `containerPort`, `healthCheckPath`, and `env` fields, as well as the nested manifest sections.
4. Explicit job fields supply the final values. Nested `build`, `run`, `healthcheck`, and `routing` fields override the corresponding override fields in their section. The top-level `containerPort`, `healthCheckPath`, `envVars`, and `hostname` or `subdomain` take priority over corresponding nested values. Environment keys merge individually. A full `hostname` takes priority over a subdomain.
5. With `CONTROL_PLANE_URL` configured, the worker requests `GET /internal/projects/{id}/env` using `X-Internal-Token` before logging the job. The returned string map overrides matching keys for the running container only. HTTP 404 leaves defaults in place. Other errors stop deployment before cloning to avoid launching with missing secrets.

A Phase 1 job can still use the same seven JSON fields and a root Dockerfile. Its app must now respond on the default health path or supply an explicit path and status.

## Live logs and routing

The worker mirrors output to stdout and sends up to 25 lines per HTTP request to `POST /api/v1/deployments/{id}/logs`. The body has `lines` entries with `sequence`, `timestamp`, and `line`, plus a `done` flag. The worker finishes with an empty batch and `done: true`. It sends `X-Internal-Token` when configured. If delivery fails or the live queue fills, stdout retains the output.

When `CONTROL_PLANE_URL` is set, the worker reports lifecycle transitions (`CLONING`, `BUILDING`, `DEPLOYING`, `HEALTH_CHECKING`, `LIVE` with `assignedPort` and `imageDigest`, and `FAILED` with redacted `errorMessage`) to `PATCH /internal/deployments/{deploymentId}/status` and **never writes to Caddy directly**—the Control Plane is the single Caddy writer. Queued logs are flushed before `LIVE` is reported, and `FAILED` is sent after the final log batch finishes. When `CONTROL_PLANE_URL` is unset (standalone mode), the worker writes Caddy routes directly using `CADDY_ADMIN_URL`.

Run one deployment worker per Docker host. Use Docker-compatible project names with ASCII letters, digits, dots, underscores, or hyphens. The worker preserves the previous container on a failed health check or rejected route update. If the outcome of a Caddy write is uncertain, it retains both containers. A successful later rollout can remove superseded containers by project label. Keep supplying the routing hostname or subdomain on redeployments of routed projects.

Caddy uses the stable route ID `deployx-project-<projectId>` and proxies to the Docker host's fresh published port. The candidate takes the name `deployx-<projectName>` after the previous container is removed. Containers and images carry `deployx.project-id` and `deployx.deployment-id` labels. Inspect these labels and the active route before pruning project images or containers.

## Tests

Run from `worker/build-worker` after installing the requirements.

```sh
python -m unittest discover -s tests -v
```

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

Use public HTTP(S) Git repositories. A broker disconnect before acknowledgement can cause redelivery. Malformed messages and failed jobs are logged and acknowledged so later jobs can proceed.

Deploy only repositories you trust. Docker publishes the assigned port on the host's configured interfaces. `[LIVE]` means the candidate passed its health check and Caddy accepted its route when routing was configured.
