import type { Run, Item, Line } from "./data";
import { stages } from "./stages";
const iso = (t: number) => new Date(t).toISOString();
export function demoRun(
  projectId: string,
  start = Date.now(),
  id = crypto
    .getRandomValues(new Uint32Array(1))[0]
    .toString(16)
    .padStart(8, "0"),
  failed = false,
): Run {
  const steps = [0, 2600, 15900, 20500, 23400].map((n) => start + n);
  return {
    id,
    projectId,
    createdAt: iso(start),
    steps,
    status: failed
      ? "FAILED"
      : stages[steps.filter((n) => n <= Date.now()).length - 1],
    failedAt: failed ? 1 : undefined,
  };
}
export function advance(p: Item): Item {
  const [run, ...rest] = p.runs;
  const status = stages[run.steps!.filter((n) => n <= Date.now()).length - 1];
  const live = status === "LIVE";
  return {
    ...p,
    runs: [{ ...run, status }, ...rest],
    route: {
      active: live || !!p.route?.active,
      caddySynced: true,
      url: "https://" + p.subdomain,
      activeHostPort: live
        ? 31000 + parseInt(run.id.slice(-3), 16)
        : (p.route?.activeHostPort ?? null),
    },
  };
}
export function seed(): Item[] {
  const now = Date.now();
  return [
    "orbit-web",
    "core-api",
    "pulse-worker",
    "atlas-docs",
    "auth-service",
    "edge-proxy",
    "metrics-db",
  ].map((name, i) => {
    const id = String(i);
    const runs = [120, 2520, 7260, 18000, 37800, 86400, 172800, 259200].map(
      (seconds, j) =>
        demoRun(
          id,
          now - 1000 * (i === 2 && !j ? 4 : seconds + i * 300),
          i || j ? undefined : "a7f3c92d",
          j === 2 || (!j && i === 4),
        ),
    );
    const p = {
      name,
      id,
      branch: "main",
      repoUrl: "https://github.com/deployx/" + name,
      containerPort: 3000,
      healthCheckPath: "/",
      subdomain: name + ".deployx.dev",
      runs,
    };
    return {
      ...p,
      route: {
        active: true,
        url: "https://" + p.subdomain,
        caddySynced: true,
        activeHostPort: 32768 + i,
      },
    };
  });
}

export function demoLogs(p: Item, r: Run, now: number): Line[] {
  const start = Date.parse(r.createdAt);
  const entries: [number, string][] = [
    [0, "Deployment " + r.id + " initiated"],
    [0.4, "Cloning repository deployx/" + p.name + " …"],
    [1.3, "Checking out branch " + p.branch],
    [2.5, "Repository cloned successfully"],
    [2.6, "Building Docker image"],
    [3, "Step 1/6 : FROM node:22-alpine"],
    [4, "Step 2/6 : WORKDIR /app"],
    [5, "Step 3/6 : COPY package*.json ./"],
    [6, "Step 4/6 : RUN npm ci"],
    [8, "Added 287 packages in 2.1s"],
    [9, "Step 5/6 : COPY . ."],
    [10, "Step 6/6 : RUN npm run build"],
    [11, "vite building for production…"],
    ...(r.status === "FAILED"
      ? [
          [13, "ERROR Build failed: unresolved import ./config"] as [
            number,
            string,
          ],
        ]
      : ([
          [14, "✓ 1426 modules transformed."],
          [15.8, "Image built successfully"],
          [16, "Starting container " + p.name + "-" + r.id],
          [19, "Container running on port " + p.containerPort],
          [20.5, "Running health checks at " + p.healthCheckPath],
          [22, "Health check passed · HTTP 200"],
          [22.6, "Syncing route with Caddy edge"],
          [23, "Route active → " + p.subdomain],
          [23.4, "Deployment successful · " + p.name + " is live!"],
        ] as [number, string][])),
  ];
  return entries
    .filter(([t]) => start + t * 1000 <= now)
    .map(([t, line], i) => ({
      line,
      timestamp: iso(start + t * 1000),
      sequence: i + 1,
    }));
}
