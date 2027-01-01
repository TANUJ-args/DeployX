# DeployX Mission Control

React and TypeScript dashboard for the **live** DeployX Control Plane, built with Vite, Tailwind CSS, Framer Motion, and Lucide. Typography pairs **Inter Variable** for UI chrome with **JetBrains Mono** for URLs, ports, deployment IDs, environment variable keys, and build logs.

## Run locally

Use Node.js 22.12+ and npm, with the DeployX Control Plane running on `http://localhost:8080`:

```sh
cd frontend
npm ci
npm run dev
```

Open [http://localhost:5173](http://localhost:5173). The dashboard always connects directly to the live Control Plane API (no mock or demo mode). If the backend is unreachable, an error banner appears with a **Retry** button.

To target a different API origin, create `frontend/.env.local` and restart Vite:

```dotenv
VITE_API_BASE_URL=http://localhost:8080/api/v1
```

For a same-origin reverse proxy, set `VITE_API_BASE_URL=/api/v1`. Vite embeds this value at build time. Never place secrets in frontend environment variables.

## Features

- **Project Fleet & Live Deployments:** Create projects (`POST /api/v1/projects` + `POST /api/v1/deployments`), delete projects with confirmation (`DELETE /api/v1/projects/{id}`), inspect deployment history (`GET /api/v1/projects/{id}/deployments`), and trigger zero-downtime redeploys.
- **Lifecycle & Live SSE Console:** Streams persisted and live logs via `EventSource` (`GET /api/v1/deployments/{id}/logs/stream`), deduplicating sequences and closing cleanly on the named `done` event.
- **Persisted Failure Banner:** Displays `errorMessage` prominently above the Build Console whenever a deployment ends in `FAILED`, with one-click copy.
- **Env & Secrets Vault:** Manage encrypted environment variables per project (`GET/PUT /api/v1/projects/{id}/env`, `DELETE /api/v1/projects/{id}/env/{key}`) with masked display (`••••••`), key validation, duplicate-key prevention, inline delete confirmation, and a **Redeploy to Apply** action.
- **One-Click Rollback:** Roll back to any previously healthy (`LIVE` or `activeHostPort != null`) deployment from the history rail (`POST /api/v1/deployments/{deploymentId}/rollback`) and automatically follow the new deployment's SSE log stream.
- **Live Preview:** Embeds the project's active Caddy route (`GET /api/v1/projects/{id}/route`) with refresh and open-in-new-tab controls.

## Production build

```sh
npm run build
npm run preview
```

`npm run build` type-checks with `tsc --noEmit` and outputs the production bundle to `dist/`.
