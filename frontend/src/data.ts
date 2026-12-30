import { seed, advance } from "./mock";
import { indexOf } from "./stages";
import { useEffect, useState } from "react";

export type Input = {
  name: string;
  repoUrl: string;
  branch: string;
  containerPort: number;
  healthCheckPath: string;
};
export type Project = Input & {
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
export type Item = Project & { runs: Run[]; route?: Route; issue?: string };
export type Line = { sequence: number; timestamp: string; line: string };
export const base = (
  import.meta.env.VITE_API_BASE_URL || "http://localhost:8080/api/v1"
).replace(/\/+$/, "");
export const active = (run?: Run) =>
  !!run && !["LIVE", "FAILED"].includes(run.status);
export const time = (ms: number | string) =>
  new Date(ms).toISOString().slice(11, 19);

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
    throw Error(detail?.message || path + " · HTTP " + res.status);
  }
  return res.status === 204 ? (undefined as T) : res.json();
}

export function useFleet(mock: boolean, revision: number, selected: string) {
  const [data, set] = useState<Item[]>(() => (mock ? seed() : []));
  const [error, report] = useState("");
  const [loading, load] = useState(!mock);
  useEffect(() => {
    if (mock) return;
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
        const current = projects.find((p) => p.id === selected) ?? projects[0];
        const next = await Promise.all(
          projects.map(async (p) => {
            const prefix = "/projects/" + p.id;
            const [history, route] = await Promise.allSettled([
              request<Run[]>(prefix + "/deployments", undefined, "GET", signal),
              current === p
                ? request<Route>(prefix + "/route", undefined, "GET", signal)
                : undefined,
            ]);
            return {
              ...p,
              route: route.status === "fulfilled" ? route.value : undefined,
              runs: history.status === "fulfilled" ? history.value : [],
              issue:
                history.status === "rejected"
                  ? "History unavailable"
                  : route.status === "rejected"
                    ? "Route unavailable"
                    : "",
            };
          }),
        );
        if (signal.aborted) return;
        set((old) =>
          next.map((p) => {
            const prev = old.find((o) => o.id === p.id);
            if (p.issue === "History unavailable")
              return { ...p, runs: prev?.runs ?? [] };
            const previousRuns = new Map(prev?.runs.map((r) => [r.id, r]));
            return {
              ...p,
              runs: p.runs.map((run) => {
                const prior = previousRuns.get(run.id);
                if (prior?.status === run.status && prior.steps) return prior;
                // Each sample records only the stages seen in this browser session.
                const steps =
                  run.status === "QUEUED" ? [] : (prior?.steps?.slice() ?? []);
                const i = indexOf(run.status);
                if (i >= 0 && steps[i] == null) steps[i] = Date.now();
                return {
                  ...run,
                  steps,
                  failedAt:
                    run.status === "FAILED" && prior
                      ? indexOf(prior.status)
                      : undefined,
                };
              }),
            };
          }),
        );
        report("");
      } catch (e) {
        if (!signal.aborted)
          report("Control plane unavailable · " + (e as Error).message);
      } finally {
        if (!signal.aborted) {
          load(false);
          timer = window.setTimeout(poll, 2500);
        }
      }
    }
    poll();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [mock, revision, selected]);
  useEffect(() => {
    if (!mock) return;
    const timer = setInterval(
      () =>
        set((old) =>
          old.some((p) => active(p.runs[0]))
            ? old.map((p) => (active(p.runs[0]) ? advance(p) : p))
            : old,
        ),
      500,
    );
    return () => clearInterval(timer);
  }, [mock]);
  return { data, set, loading, error };
}
