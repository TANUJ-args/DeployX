# DeployX project context

Read this file before working on DeployX. It defines the product and architecture across all phases. Work on the phase requested by the developer and complete its exit gate before beginning the next phase.

## Product vision

DeployX is a self-hosted, single-host mini cloud deployment platform for personal GitHub repositories and private teams. The finished product lets a developer connect a repository, deploy automatically on push, watch build logs in the browser, run isolated Docker containers with resource limits, route apps to HTTPS subdomains, and roll back to a previous deployment with one click. It is designed for trusted personal and team workloads.

Use one machine for development and Git pushes and a dedicated Linux or Windows host for the DeployX stack and deployed apps. For the planned two-laptop setup, keep the server awake with the lid closed and cap battery charge at 60–80% where supported. Cloudflare Tunnel forwards wildcard domain traffic to internal Caddy without router port forwarding. Cloudflare Access protects the admin dashboard while deployed websites remain publicly reachable.

## Locked stack and service boundaries

| Layer | Stack and responsibilities |
| --- | --- |
| Control plane | Java 21, Spring Boot 3.x, Maven, Spring Data JPA, Flyway, Spring AMQP, Spring Data Redis, and Spring Security with JWT in Phase 3. Owns REST, persistence, deployment state, GitHub webhook verification, secret encryption, worker recovery, and SSE. |
| Build worker and deployment agent | Python 3.11+, `pika`, the official `docker` SDK, GitPython or subprocess `git`, `redis-py`, and `requests`. Owns cloning, building, container lifecycle, health checks, resource limits, and Caddy configuration. |
| Database | PostgreSQL 16. Spring Boot owns all reads, writes, and Flyway migrations. |
| Broker | RabbitMQ 3 with Management. Carries deployment jobs from Java to Python. |
| Log bus and cache | Redis 7. Carries live logs over Pub/Sub and transient state. |
| Reverse proxy | Caddy 2. Serves internal HTTP on port 80 and uses its private Admin API on port 2019 for dynamic routes. |
| Ingress | Cloudflare Tunnel via `cloudflared`. Cloudflare Access protects the dashboard. |
| Frontend | React and TypeScript from Phase 2. Handles project setup, deploy triggers, live logs, deployment history, and rollback as the relevant phases deliver them. |
| Runtime | Docker Engine and Docker Compose on one host. Keep this topology and stack fixed. |

The browser reaches the dashboard and API through Caddy. From Phase 3, Java verifies GitHub push webhooks before queuing deployments. Java records deployments in PostgreSQL and publishes jobs to RabbitMQ. Python clones repositories into per-deployment work directories, builds images, and starts containers through the Docker SDK. From Phase 2, Python reports state through internal HTTP, publishes logs through Redis, health-checks apps, and registers routes in Caddy. Java serves persisted and live logs to the browser over SSE.

## Repository layout and ownership

This is the target layout. Create entries as the active phase needs them.

```text
deployx/
├── backend/
│   └── control-plane/      # Dev 1
├── worker/
│   └── build-worker/       # Dev 2
├── frontend/               # React + TypeScript, Phase 2+
├── infrastructure/         # Dev 1
│   ├── caddy/              # Base Caddyfile
│   └── docker/             # Dockerfiles for DeployX services
├── docs/                   # Shared, reviewed by both
│   ├── architecture.md
│   └── api-contract.md
├── docker-compose.yml      # Shared, reviewed by both
├── AGENTS.md
├── PROJECT_CONTEXT.md
├── .env.example
└── .gitignore
```

- Keep `main` stable and deployable. Direct pushes to `main` are forbidden.
- Target all PRs at `dev`. Test end to end on `dev`, then merge `dev` into `main` at the end of each spiral.
- Dev 1 branches use `feat/java-<short-name>` or `fix/java-<short-name>`. Dev 2 branches use `feat/py-<short-name>` or `fix/py-<short-name>`.
- Get prior agreement before editing the other developer’s service folder. Both developers review changes to `docs/` and `docker-compose.yml`.

## Database and deployment lifecycle

All schema changes go through Flyway under `backend/control-plane/src/main/resources/db/migration/`. Python accesses deployment state through Java’s contracts and must never connect directly to PostgreSQL.

| Table | Phase | Key columns |
| --- | --- | --- |
| `projects` | 1, extended in 3 | UUID PK `id`, unique `name`, `repo_url`, `branch`, `container_port`, `webhook_secret`, `created_at`, UUID FK `user_id` in Phase 3 |
| `deployments` | 1, extended in 2–3 | UUID PK `id`, UUID FK `project_id`, `status`, `commit_sha`, `image_tag`, `image_digest`, `assigned_port`, `error_message`, `started_at`, `finished_at`, `created_at` |
| `build_logs` | 2 | BIGSERIAL PK `id`, UUID FK `deployment_id`, integer `sequence`, text `message`, `created_at` |
| `domains` | 2 | UUID PK `id`, UUID FK `project_id`, unique `hostname`, `created_at` |
| `deployment_events` | 2 | UUID PK `id`, UUID FK `deployment_id`, `from_status`, `to_status`, `created_at` |
| `users` | 3 | UUID PK `id`, unique `email`, `password_hash`, `role`, `created_at` |
| `environment_variables` | 3 | UUID PK `id`, UUID FK `project_id`, `key`, `encrypted_value`, `iv`, `created_at` |
| `workers` | 3 | UUID PK `id`, unique `worker_name`, `status`, `last_heartbeat`, `active_deployment_id` |

From Phase 2, Java enforces `QUEUED → CLONING → BUILDING → IMAGE_READY → DEPLOYING → HEALTH_CHECKING → LIVE`. Failure during an in-progress stage can move the deployment to `FAILED`. A retry can move `FAILED → QUEUED`. Invalid transitions return HTTP 409. Every accepted transition appends an immutable `deployment_events` row.

From Phase 3, rollback creates a new deployment referencing a previous successful `image_tag` and follows `QUEUED → DEPLOYING → HEALTH_CHECKING → LIVE`.

## Cross-service contracts

### RabbitMQ jobs (Phase 1+)

Publish plain UTF-8 JSON to durable queue `deployx.build.jobs` using Spring’s `Jackson2JsonMessageConverter` and decode with Python’s `json.loads`. Set `prefetch_count = 1` per worker. The full build job shape is:

```json
{
  "jobType": "BUILD_AND_DEPLOY",
  "deploymentId": "550e8400-e29b-41d4-a716-446655440000",
  "projectId": "111e8400-e29b-41d4-a716-446655440000",
  "projectName": "my-portfolio",
  "repoUrl": "https://github.com/username/my-portfolio.git",
  "branch": "main",
  "commitSha": "a1b2c3d4",
  "containerPort": 8080,
  "imageTag": "deployx/my-portfolio:550e8400",
  "hostname": "my-portfolio.yourdomain.com",
  "envVars": {
    "NODE_ENV": "production"
  },
  "limits": {
    "cpuQuota": 1.0,
    "memoryLimit": "512m",
    "pidsLimit": 128,
    "buildTimeoutSeconds": 300
  }
}
```

Phase 1 allows `commitSha`, `hostname`, `envVars`, and `limits` to be omitted. Phase 3 adds `jobType: "ROLLBACK"`, which runs an existing `imageTag` without cloning or building.

### Worker HTTP callbacks

Send `X-Internal-Token: <INTERNAL_SERVICE_TOKEN>` on internal callbacks.

- Phase 2+ uses `PATCH /internal/deployments/{deploymentId}/status` with fields `status`, `assignedPort`, `imageDigest`, and `errorMessage`.
- Phase 3 adds `POST /internal/workers/heartbeat` every 15 seconds with `workerName`, `status` (for example, `BUSY`), and `activeDeploymentId`.

### Redis and SSE (Phase 2+)

Publish on `logs:deployment:<deploymentId>` with JSON lines shaped like `{"sequence":12,"timestamp":"2026-12-30T10:00:00Z","line":"Step 3/6 : RUN npm install"}`. The end event is `{"sequence":-1,"done":true}`. Java serves `GET /api/v1/deployments/{deploymentId}/logs/stream` as `text/event-stream`, replaying persisted `build_logs` before streaming live lines via Redis Pub/Sub.

### Caddy routing (Phase 2+)

After a health check, the worker uses `http://caddy:2019` to route the deployment hostname to `deployx-<projectName>:<containerPort>` on the shared `deployx-net` Docker bridge network.

## Security and operational requirements

- Mount `/var/run/docker.sock` only in the build worker. Use the official Python Docker SDK for Docker operations.
- Keep secrets out of Git and keep PATs, repository credentials, and environment variable values out of logs.
- Clean up `/tmp/deployx/<deploymentId>` in a worker `finally` block, using the host’s equivalent temporary root where needed and handling read-only Git files on Windows.
- In Phase 3, enforce `mem_limit`, `nano_cpus`, `pids_limit`, and build timeouts. Encrypt environment variables and private GitHub PATs in PostgreSQL with AES-256-GCM.
- In Phase 3, validate GitHub’s `X-Hub-Signature-256` using HMAC-SHA256 before enqueuing webhook jobs. Monitor worker heartbeats and mark stale deployments in `BUILDING` or `DEPLOYING` as failed, or retry within a configured limit.

## Roadmap and exit gates

### Phase 0 — Repository and infrastructure foundation

Create the public GitHub repository, `.gitignore`, `.env.example`, base Compose services for PostgreSQL and RabbitMQ, this context file, and the `main` and `dev` branches.

**Exit gate** — Both developers clone `dev`, run `docker compose up -d`, and can reach PostgreSQL on 5432 and RabbitMQ Management on 15672.

### Phase 1 — Core pipeline proof

- Dev 1 (`feat/java-core-queue`) implements `GET /api/v1/system/health`, Flyway `V1__init.sql` for projects and deployments, `POST /api/v1/projects`, `GET /api/v1/projects`, and `POST /api/v1/deployments` publishing the build job.
- Dev 2 (`feat/py-build-worker`) consumes jobs with `pika`, shallow-clones the repo, builds with the Docker SDK, replaces the old container, runs the new container on a random host port, logs `http://localhost:<port>`, and removes the work directory.

**Exit gate** — A single Postman or curl request to `POST /api/v1/deployments` clones, builds, and starts a public sample repository with a Dockerfile. The app opens locally in a browser.

### Phase 2 — Live logs, state, Caddy routing, and minimal dashboard

- Dev 1 (`feat/java-state-sse`) implements state validation, status callbacks, Flyway V2 for build logs, domains and deployment events, batched log persistence, and Redis-to-SSE streaming. Deliver a minimal React and TypeScript dashboard to trigger deploys and view live logs.
- Dev 2 (`feat/py-logs-caddy`) publishes Docker build logs line by line, reports deployment transitions, health-checks containers, attaches apps to `deployx-net`, and registers Caddy routes.

**Exit gate** — Deploy from the dashboard, watch build logs stream, and open the live app at its Caddy subdomain.

### Phase 3 — Auth, push-to-deploy, limits, and rollback

- Dev 1 (`feat/java-auth-webhooks`) implements Spring Security and JWT, Flyway migrations for users, encrypted environment variables and workers, GitHub webhook verification, worker lease monitoring and recovery, and the rollback endpoint.
- Dev 2 (`feat/py-limits-rollback`) implements limits, build timeouts, worker heartbeats, rollback jobs, and private repository PAT support with masked logs. AI Build Doctor is optional.

**Exit gate** — A push to a real personal website repo triggers deployment, updates the site through Cloudflare Tunnel, and allows rollback to restore the previous version.

### Phase 4 — Hardening and self-hosted launch

Run DeployX on the dedicated laptop behind Cloudflare Tunnel and Cloudflare Access. Deploy one or two personal sites, add build duration and history metrics, prune unused Docker images, and write a polished README with an architecture diagram and a 90-second demo video.

**Exit gate** — The dedicated laptop serves live personal sites over HTTPS, and the README documents a one-command `docker compose up` for self-hosters.

### Phase 5 — Optional stretch after Phase 4

Add blue/green cutover, Prometheus and Grafana, or a JUnit 5 and Testcontainers integration suite. For blue/green, start the new container, health-check it, switch the Caddy route, then stop the previous container.
