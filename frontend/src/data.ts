import { useEffect, useState } from "react";
import { indexOf } from "./stages";

export type ProjectInput = {
  name: string;
  repoUrl: string;
  branch: string;
  containerPort: number;
  healthCheckPath: string;
};

export type Project = ProjectInput & {
  id: string;
  subdomain: string;
  deployxConfigJson?: string | null;
  createdAt?: string;
};

export type Run = {
  id: string;
  projectId: string;
  status: string;
  imageTag?: string;
  activeHostPort?: number | null;
  errorMessage?: string | null;
  createdAt: string;
  steps?: number[];
  failedAt?: number;
};

export type Route = {
  projectId?: string;
  projectName?: string;
  subdomain?: string;
  hostname?: string;
  active: boolean;
  url: string;
  activeHostPort: number | null;
  upstream?: string | null;
  healthCheckPath?: string;
  routeId?: string;
  caddySynced: boolean;
  syncError?: string | null;
};

export type MaskedEnvVar = {
  key: string;
  value: string;
  updatedAt: string;
};

export type EnvVarInput = {
  key: string;
  value: string;
};

export type Item = Project & {
  runs: Run[];
  route?: Route;
  issue?: string;
};

export type Line = {
  sequence: number;
  timestamp: string;
  line: string;
};

export const ENV_KEY_PATTERN = /^[A-Za-z_][A-Za-z0-9_]*$/;

export const base = (
  import.meta.env.VITE_API_BASE_URL || "http://localhost:8080/api/v1"
).replace(/\/+$/, "");

export const isRunActive = (run?: Run) =>
  !!run && !["LIVE", "FAILED"].includes(run.status);

export const formatUtcTime = (value: number | string) =>
  new Date(value).toISOString().slice(11, 19);

export const canRollbackRun = (run: Run, currentActiveId?: string) =>
  run.id !== currentActiveId &&
  (run.status === "LIVE" || run.activeHostPort != null);

export async function request<T>(
  path: string,
  body?: object,
  method = body ? "POST" : "GET",
  signal?: AbortSignal,
): Promise<T> {
  const res = await fetch(base + path, {
    method,
    signal,
    headers: body ? { "Content-Type": "application/json" } : {},
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) {
    const detail = await res.json().catch(() => null);
    const fieldError =
      detail?.fieldErrors && typeof detail.fieldErrors === "object"
        ? Object.values(detail.fieldErrors).filter(Boolean).join(" · ")
        : "";
    throw Error(
      fieldError || detail?.message || `${path} · HTTP ${res.status}`,
    );
  }
  return res.status === 204 ? (undefined as T) : res.json();
}

export function useFleet(revision: number, selected: string) {
  const [data, setData] = useState<Item[]>([]);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let timer: number;

    async function poll() {
      try {
        const projects = await request<Project[]>(
          "/projects",
          undefined,
          "GET",
          signal,
        );
        const current =
          projects.find((p) => p.id === selected) ?? projects[0];
        const next = await Promise.all(
          projects.map(async (p) => {
            const prefix = `/projects/${p.id}`;
            const [history, route] = await Promise.allSettled([
              request<Run[]>(
                `${prefix}/deployments`,
                undefined,
                "GET",
                signal,
              ),
              current === p
                ? request<Route>(`${prefix}/route`, undefined, "GET", signal)
                : Promise.resolve(undefined),
            ]);
            return {
              ...p,
              route: route.status === "fulfilled" ? route.value : undefined,
              runs: history.status === "fulfilled" ? history.value : [],
              issue:
                history.status === "rejected"
                  ? "Deployment history unavailable"
                  : route.status === "rejected"
                    ? "Route status unavailable"
                    : "",
            };
          }),
        );
        if (signal.aborted) return;

        setData((old) =>
          next.map((p) => {
            const prev = old.find((o) => o.id === p.id);
            if (p.issue === "Deployment history unavailable") {
              return { ...p, runs: prev?.runs ?? [] };
            }
            const previousRuns = new Map(prev?.runs.map((r) => [r.id, r]));
            return {
              ...p,
              runs: p.runs.map((run) => {
                const prior = previousRuns.get(run.id);
                if (prior?.status === run.status && prior.steps) {
                  return {
                    ...prior,
                    activeHostPort: run.activeHostPort,
                    errorMessage: run.errorMessage,
                    imageTag: run.imageTag,
                  };
                }
                const steps =
                  run.status === "QUEUED"
                    ? []
                    : (prior?.steps?.slice() ?? []);
                const idx = indexOf(run.status);
                if (idx >= 0 && steps[idx] == null) {
                  steps[idx] = Date.now();
                }
                return {
                  ...run,
                  steps,
                  failedAt:
                    run.status === "FAILED" && prior
                      ? prior.failedAt ?? indexOf(prior.status)
                      : undefined,
                };
              }),
            };
          }),
        );
        setError("");
      } catch (e) {
        if (!signal.aborted) {
          setError((e as Error).message || "Unable to reach control plane");
        }
      } finally {
        if (!signal.aborted) {
          setLoading(false);
          timer = window.setTimeout(poll, 2500);
        }
      }
    }

    poll();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [revision, selected]);

  return { data, setData, loading, error };
}
