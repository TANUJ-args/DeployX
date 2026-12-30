# DeployX Mission Control

React and TypeScript dashboard built with Vite, Tailwind CSS, Framer Motion and Lucide. Fonts and the demo site are served locally.

## Run locally

Use Node.js 22.12+ and npm. From the repository root run

```sh
cd frontend
npm ci
npm run dev
```

Open [localhost:5173](http://localhost:5173). With no environment configuration the dashboard starts in **Mock**. Select **Live** in the top bar to connect to `http://localhost:8080/api/v1`. Live actions create and delete real projects and start real builds. Switching modes clears the current selection, observed timings and in-memory mock changes.

To start in Live mode or change the API origin, create `frontend/.env.local` with the full API prefix and restart Vite.

```dotenv
VITE_API_BASE_URL=http://localhost:8080/api/v1
```

For a same-origin reverse proxy use `VITE_API_BASE_URL=/api/v1`. Vite embeds this value at build time. Keep secrets out of frontend environment variables. For cross-origin use, the control plane must allow the dashboard origin. Its local defaults include port 5173. Use HTTPS API and preview URLs when serving the dashboard over HTTPS.

## Try the dashboard

- In Mock mode select **Redeploy** on orbit-web. Watch the pipeline packets, stage timers and console for about 24 seconds. Select a failed history row to inspect its error and use **Back to latest deployment** to return. The preview uses a bundled sample page.
- In Live mode use **+ Deploy** with a public repository containing a Dockerfile, the app's container port and its health check path. The dashboard creates the project and then submits a deployment. If the second request fails, retry from the created project.
- Check the active host port, Caddy sync status and preview after the deployment reaches LIVE. The preview follows the current route even when inspecting an old build. If framing is blocked by X-Frame-Options or CSP, use the external-link button in the preview header. Redeploy submits the standard deployment request. Continuity during cutover depends on the worker and router.
- Delete a project with the trash icon beside its name and confirm in the dialog.

## Data and timing

The dashboard polls projects, each project's deployment history and the selected route 2.5 seconds after each completed refresh. Pipeline packets indicate in-progress deployments. The strip depicts the architecture and does not probe individual service health.

The API exposes deployment creation time and current status. Stage times are estimates from transitions observed in this tab. A dash indicates unavailable timing. IMAGE_READY is grouped with Building. Selecting a deployment opens its EventSource stream, including persisted logs. The console deduplicates sequence numbers during reconnects and closes on the named `done` event. Timestamps are UTC. Log levels are inferred from line text.

## Production build

```sh
npm run build
npm run preview
```

The build type-checks the app and writes static files to `dist/`. Preview normally runs on port 4173, which may require its own allowed origin for Live mode.
