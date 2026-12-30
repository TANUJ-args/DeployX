import { useState, useEffect, useRef, Fragment, type FormEvent } from "react";
import { createRoot } from "react-dom/client";
import { motion, MotionConfig } from "framer-motion";
import {
  Server,
  Rabbit,
  Codesandbox,
  Container,
  ShieldCheck,
  Clock3,
  Search,
  Plus,
  Layers,
  Orbit,
  Boxes,
  Activity,
  BookOpen,
  Shield,
  Network,
  Database,
  Box,
  Trash2,
  GitBranch,
  Rocket,
  ExternalLink,
  Globe,
  Cable,
  Check,
  LoaderCircle,
  X,
  Monitor,
  RefreshCw,
  History,
  ChevronRight,
  GitCommitHorizontal,
  Timer,
  Workflow,
  Radio,
  ArrowLeft,
  CodeXml,
} from "lucide-react";
import {
  type Input,
  type Project,
  type Item,
  type Run,
  active,
  request,
  useFleet,
  time,
} from "./data";
import { demoRun, advance } from "./mock";
import { indexOf } from "./stages";
import Console from "./Console";
import "@fontsource-variable/inter";
import "@fontsource/ibm-plex-mono/400.css";
import "@fontsource/ibm-plex-mono/500.css";
import "./style.css";

const pipeline = [
  ["Control plane", Server],
  ["RabbitMQ", Rabbit],
  ["Python worker", CodeXml],
  ["Docker", Container],
  ["Caddy edge", ShieldCheck],
] as const;
function Header({
  mock,
  switchMode,
  running,
  now,
  locked,
}: {
  mock: boolean;
  switchMode: () => void;
  running: boolean;
  now: number;
  locked: boolean;
}) {
  return (
    <header>
      <div className="top flex items-center">
        <svg className="logo" viewBox="0 0 38 34" fill="currentColor">
          <path d="M0 32 18 1h6L6 32zM11 32 25 8l13 24h-7l-6-12-7 12z" />
        </svg>
        <strong>
          Deploy<span>X</span>
        </strong>
        <div className="breadcrumb">Mission Control</div>
        <div className="clock ml-auto">
          <Clock3 />
          {time(now)} UTC
        </div>
        <div className="mode">
          {["Mock", "Live"].map((m, i) => (
            <button
              key={m}
              disabled={locked}
              aria-pressed={mock === (i === 0)}
              onClick={() => {
                if (mock !== (i === 0)) switchMode();
              }}
            >
              {i ? <Radio /> : <Codesandbox />}
              {m}
            </button>
          ))}
        </div>
      </div>
      <div className="pipeline">
        <div>
          {pipeline.map(([label, Icon], i) => (
            <Fragment key={label}>
              {i > 0 && (
                <div className="track">
                  {running && (
                    <motion.i
                      initial={{ left: 0 }}
                      animate={{ left: "98%" }}
                      transition={{
                        repeat: Infinity,
                        duration: 1.4,
                        delay: i * 0.25,
                        ease: "linear",
                      }}
                    />
                  )}
                </div>
              )}
              <span>
                <Icon />
                {label}
                {!i && <small>(8080)</small>}
              </span>
            </Fragment>
          ))}
        </div>
      </div>
    </header>
  );
}

function Badge({ status = "IDLE" }: { status?: string }) {
  return (
    <span className={"badge " + status}>
      <i className="led" />
      {status.replace("_", " ")}
    </span>
  );
}
function age(r: Run, now: number) {
  const seconds = Math.max(0, (now - Date.parse(r.createdAt)) / 1000);
  return seconds < 60
    ? "Just now"
    : seconds < 3600
      ? Math.floor(seconds / 60) + "m ago"
      : seconds < 86400
        ? Math.floor(seconds / 3600) + "h ago"
        : Math.floor(seconds / 86400) + "d ago";
}
function Lifecycle({ run: r, now }: { run?: Run; now: number }) {
  const failed = r?.status === "FAILED";
  const current = r ? (failed ? (r.failedAt ?? -1) : indexOf(r.status)) : -1;
  const steps = r?.steps ?? [];
  const total = steps[0] && (current === 4 ? steps[4] : now) - steps[0];
  return (
    <section className="panel lifecycle">
      <div className="flex items-center gap-2">
        <Workflow className="accent" />
        <h2>Deployment lifecycle</h2>
        <code title={r?.id} className="id">
          {r?.id.slice(0, 8)}
        </code>
        <span className="elapsed ml-auto">
          <Timer />
          {!failed && total ? Math.max(0, total / 1000).toFixed(1) + "s" : "—"}
        </span>
      </div>
      <div className="steps">
        {["Cloning", "Building", "Deploying", "Health check", "Live"].map(
          (stage, i) => {
            const done = i < current || current === 4;
            const here = i === current && !done;
            const end = here ? now : steps[i + 1];
            const elapsed =
              steps[i] != null && end != null ? end - steps[i] : undefined;
            return (
              <div
                key={stage}
                className={
                  done ? "done" : here ? (failed ? "bad" : "working") : ""
                }
              >
                <motion.div
                  className="circle"
                  key={done ? "done" : here ? "current" : "waiting"}
                  initial={{ scale: 0.8, opacity: 0 }}
                  animate={{ scale: 1, opacity: 1 }}
                  transition={{ duration: 0.24, delay: i * 0.04 }}
                >
                  {done ? (
                    <Check />
                  ) : here ? (
                    failed ? (
                      <X />
                    ) : (
                      <LoaderCircle className="animate-spin" />
                    )
                  ) : (
                    i + 1
                  )}
                </motion.div>
                {stage}
                <small>
                  {i === 4 && done
                    ? "Ready"
                    : here && failed
                      ? "Failed"
                      : i <= current && elapsed != null
                        ? Math.max(0, elapsed / 1000).toFixed(1) + "s"
                        : "—"}
                </small>
              </div>
            );
          },
        )}
      </div>
    </section>
  );
}

function previewUrl(p: Item, mock: boolean) {
  if (!p.route?.active) return "";
  return mock
    ? "/preview.html?name=" +
        encodeURIComponent(p.name === "orbit-web" ? "Orbit" : p.name)
    : p.route.url;
}
function Preview({ mock, p }: { mock: boolean; p: Item }) {
  const [key, refresh] = useState(0);
  const live = p.runs.find((r) => r.status === "LIVE");
  const url = previewUrl(p, mock);
  return (
    <section className="panel preview">
      <div className="bar">
        <Monitor className="accent" />
        <h2>Live preview</h2>
        <button
          className="ml-auto"
          disabled={!url}
          title="Refresh preview"
          onClick={() => refresh(key + 1)}
        >
          <RefreshCw />
        </button>
        {url && (
          <a
            title="Open in New Tab"
            href={url}
            target="_blank"
            rel="noreferrer"
          >
            <ExternalLink />
          </a>
        )}
      </div>
      {url ? (
        <>
          <iframe
            key={key + "-" + live?.id + "-" + p.route?.activeHostPort}
            src={url}
            title="Live app preview"
            sandbox="allow-scripts allow-forms allow-same-origin"
            referrerPolicy="no-referrer"
          />
          <a href={url} target="_blank" rel="noreferrer" className="address">
            <Globe />
            {p.route?.url.replace(/^https?:\/\//, "")}
            <ExternalLink className="ml-auto" />
          </a>
        </>
      ) : (
        <p className="empty">No active route</p>
      )}
    </section>
  );
}

function Modal({
  remove,
  onClose,
  submit,
  busy,
  error,
}: {
  remove?: Item;
  onClose: () => void;
  submit: (e: FormEvent<HTMLFormElement>) => void;
  busy: boolean;
  error: string;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    ref.current?.showModal();
  }, []);
  return (
    <dialog ref={ref} onCancel={(e) => (busy ? e.preventDefault() : onClose())}>
      <form onSubmit={submit}>
        <div className="flex items-center justify-between">
          <h2>{remove ? "Delete project?" : "Deploy a project"}</h2>
          <button type="button" title="Close" disabled={busy} onClick={onClose}>
            <X />
          </button>
        </div>
        {remove ? (
          <p>
            This permanently deletes <strong>{remove.name}</strong> and its
            deployment history.
          </p>
        ) : (
          <>
            <label>
              Project name
              <input
                required
                name="name"
                placeholder="orbit-web"
                maxLength={100}
                pattern="[a-z0-9]+(-[a-z0-9]+)*"
                title="Lowercase letters, digits and single hyphens"
              />
            </label>
            <label>
              Repository URL
              <input
                required
                name="repoUrl"
                type="url"
                maxLength={500}
                pattern="https?://.+"
                placeholder="https://github.com/team/orbit-web"
              />
            </label>
            <div className="flex gap-4">
              <label>
                Branch
                <input
                  name="branch"
                  required
                  maxLength={100}
                  defaultValue="main"
                />
              </label>
              <label>
                Container port
                <input
                  name="containerPort"
                  type="number"
                  min={1}
                  max={65535}
                  required
                  defaultValue={3000}
                />
              </label>
            </div>
            <label>
              Health check path
              <input
                name="healthCheckPath"
                pattern="/.*"
                required
                maxLength={255}
                defaultValue="/"
              />
            </label>
          </>
        )}
        {error && <p role="alert">{error}</p>}
        <button
          disabled={busy}
          className={"primary " + (remove ? "danger" : "")}
        >
          {busy ? "Working…" : remove ? "Delete project" : "Create & deploy"}
        </button>
      </form>
    </dialog>
  );
}

const icons = [Orbit, Boxes, Activity, BookOpen, Shield, Network, Database];
function Dashboard({
  mock,
  switchMode,
}: {
  mock: boolean;
  switchMode: () => void;
}) {
  const [now, tick] = useState(Date.now);
  useEffect(() => {
    const timer = setInterval(() => tick(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  const [selected, select] = useState("");
  const [past, inspect] = useState("");
  const [filter, search] = useState("");
  const [modal, show] = useState<"create" | Item | null>(null);
  const [busy, lock] = useState(false);
  const [issue, warn] = useState("");
  const [revision, bump] = useState(0);
  const { data, set, error, loading } = useFleet(mock, revision, selected);
  const p = data.find((p) => p.id === selected) ?? data[0];
  const latest = p?.runs[0];
  const run = p?.runs.find((r) => r.id === past) ?? latest;
  const route = p?.route;
  const running = data.filter((x) => x.runs.some(active)).length;
  const visible = data.filter((p) =>
    (p.name + " " + p.subdomain).toLowerCase().includes(filter.toLowerCase()),
  );
  function pick(id: string) {
    select(id);
    inspect("");
    warn("");
  }
  function close() {
    show(null);
    warn("");
  }
  async function act(e?: FormEvent<HTMLFormElement>) {
    e?.preventDefault();
    lock(true);
    warn("");
    let created = false;
    try {
      if (modal && modal !== "create") {
        if (!mock) await request("/projects/" + modal.id, undefined, "DELETE");
        set((old) => old.filter((x) => x.id !== modal.id));
        if (p.id === modal.id) pick("");
        close();
        return;
      }
      let project = p;
      if (e) {
        const fields = new FormData(e.currentTarget);
        const form: Input = {
          name: String(fields.get("name")),
          repoUrl: String(fields.get("repoUrl")),
          branch: String(fields.get("branch")),
          containerPort: Number(fields.get("containerPort")),
          healthCheckPath: String(fields.get("healthCheckPath")),
        };
        const url = new URL(form.repoUrl);
        if (url.username || url.password)
          throw Error("Use a URL without credentials.");
        if (data.some((x) => x.name === form.name))
          throw Error("Project name already exists.");
        const result: Project = mock
          ? {
              ...form,
              id: "mock-" + Date.now(),
              subdomain: form.name + ".deployx.dev",
            }
          : await request("/projects", form);
        project = { ...result, runs: [] };
        set((old) => [project, ...old]);
        search("");
        pick(project.id);
        close();
        created = true;
      }
      const result: Run = mock
        ? demoRun(project.id)
        : await request("/deployments", { projectId: project.id });
      set((old) =>
        old.map((x) => {
          if (x.id !== project.id) return x;
          const next = {
            ...x,
            runs: [result, ...x.runs.filter((r) => r.id !== result.id)],
          };
          return mock ? advance(next) : next;
        }),
      );
      inspect("");
    } catch (err) {
      warn(
        (created ? "Project created. Deployment failed. " : "") +
          (err as Error).message,
      );
    } finally {
      lock(false);
      bump((n) => n + 1);
    }
  }
  return (
    <>
      <Header
        {...{ mock, switchMode, now, locked: busy, running: !!running }}
      />
      <main>
        <aside>
          <div className="flex items-center gap-2">
            <Layers className="accent" />
            <h2>Project fleet</h2>
            <code className="count">{data.length}</code>
            <button
              className="primary ml-auto"
              disabled={busy}
              onClick={() => {
                warn("");
                show("create");
              }}
            >
              <Plus />
              Deploy
            </button>
          </div>
          <label className="search">
            <Search />
            <input
              type="search"
              aria-label="Search projects"
              placeholder="Search projects…"
              value={filter}
              onChange={(e) => search(e.target.value)}
            />
          </label>
          <nav>
            {visible.map((x) => {
              const Icon = mock ? (icons[Number(x.id)] ?? Box) : Box;
              return (
                <button
                  key={x.id}
                  className="project"
                  aria-current={p === x}
                  disabled={busy}
                  onClick={() => pick(x.id)}
                >
                  <span className={"tile t" + x.id}>
                    <Icon />
                  </span>
                  <div className="min-w-0 grow">
                    <strong className="block truncate">{x.name}</strong>
                    <small className="block truncate" title={x.subdomain}>
                      {x.subdomain}
                    </small>
                  </div>
                  <i
                    title={x.issue || x.runs[0]?.status || "Idle"}
                    className={
                      "led " +
                      (x.issue ? "IDLE" : (x.runs[0]?.status ?? "IDLE"))
                    }
                  />
                </button>
              );
            })}
            {!visible.length && (
              <p className="empty">
                {loading
                  ? "Connecting…"
                  : filter
                    ? "No matching projects"
                    : "No projects"}
              </p>
            )}
          </nav>
          <div className="summary">
            {[
              ["LIVE", data.filter((x) => x.runs[0]?.status === "LIVE").length],
              ["Building", running],
              [
                "FAILED",
                data.filter((x) => x.runs[0]?.status === "FAILED").length,
              ],
            ].map(([label, count]) => (
              <span key={label}>
                <i className={"led " + label} />
                {count} {String(label).toLowerCase()}
              </span>
            ))}
          </div>
        </aside>
        <div className="center">
          {(error || (!modal && issue) || p?.issue || route?.syncError) && (
            <div role="alert">
              {error || issue || p?.issue || route?.syncError}{" "}
              <button
                onClick={() => {
                  warn("");
                  bump((n) => n + 1);
                }}
              >
                Refresh
              </button>
            </div>
          )}
          {p ? (
            <>
              <section className="panel overview">
                <div className="flex items-center gap-3 flex-wrap">
                  <h1>{p.name}</h1>
                  <Badge status={latest?.status} />
                  <button
                    title="Delete project"
                    disabled={busy}
                    onClick={() => {
                      warn("");
                      show(p);
                    }}
                  >
                    <Trash2 />
                  </button>
                  <button
                    className="primary redeploy ml-auto"
                    aria-label="Trigger Zero-Downtime Redeploy"
                    title="Trigger Zero-Downtime Redeploy"
                    disabled={
                      busy ||
                      p.runs.some(active) ||
                      !!error ||
                      p.issue === "History unavailable"
                    }
                    onClick={() => act()}
                  >
                    <Rocket />
                    {p.runs.some(active) ? (
                      "Deploying…"
                    ) : latest ? (
                      <span>
                        <span className="long">Trigger Zero-Downtime </span>
                        Redeploy
                      </span>
                    ) : (
                      "Deploy"
                    )}
                  </button>
                </div>
                <div className="branch">
                  <GitBranch />
                  {p.branch}
                </div>
                <div className="metrics">
                  <div>
                    <small>
                      <Globe />
                      Subdomain
                    </small>
                    {route?.active ? (
                      <a
                        className="accent"
                        href={previewUrl(p, mock)}
                        target="_blank"
                        rel="noreferrer"
                      >
                        {route.url.replace(/^https?:\/\//, "")}
                        <ExternalLink />
                      </a>
                    ) : (
                      p.subdomain
                    )}
                  </div>
                  <div>
                    <small>
                      <Cable />
                      Active port
                    </small>
                    {route?.activeHostPort ?? "—"}
                  </div>
                  <div>
                    <small>
                      <ShieldCheck />
                      Caddy sync
                    </small>
                    <span className={route?.caddySynced ? "LIVE" : "IDLE"}>
                      <i className="led" />
                      {route?.caddySynced ? "Synced" : route ? "Offline" : "—"}
                    </span>
                  </div>
                </div>
              </section>
              {past && run !== latest && (
                <button
                  className="accent flex items-center gap-2"
                  onClick={() => inspect("")}
                >
                  <ArrowLeft />
                  Back to latest deployment
                </button>
              )}
              <Lifecycle {...{ run, now }} />
              <Console key={run?.id ?? p.id} {...{ mock, run, p, now }} />
            </>
          ) : (
            <p className="empty">
              {loading
                ? "Connecting to control plane…"
                : "Select + Deploy to create a project."}
            </p>
          )}
        </div>
        {p && (
          <div className="right">
            <Preview mock={mock} p={p} />
            <section className="panel history">
              <div className="bar">
                <History className="accent" />
                <h2>Deployment history</h2>
                <code className="count">{p.runs.length}</code>
              </div>
              <div className="feed">
                {p.runs.map((r) => (
                  <button
                    key={r.id}
                    aria-current={run === r}
                    title={"Inspect logs · " + r.id + " · " + r.createdAt}
                    onClick={() => inspect(r === latest ? "" : r.id)}
                  >
                    <div>
                      <code>
                        <GitCommitHorizontal />
                        {r.id.slice(0, 8)}
                      </code>
                      <small>{age(r, now)}</small>
                    </div>
                    <Badge status={r.status} />
                    <ChevronRight />
                  </button>
                ))}
                {!p.runs.length && <p className="empty">No deployments yet</p>}
              </div>
            </section>
          </div>
        )}
      </main>
      {modal && (
        <Modal
          remove={modal === "create" ? undefined : modal}
          onClose={close}
          submit={act}
          busy={busy}
          error={issue}
        />
      )}
    </>
  );
}
function App() {
  const [mock, mode] = useState(!import.meta.env.VITE_API_BASE_URL);
  return (
    <MotionConfig reducedMotion="user">
      <Dashboard
        key={String(mock)}
        mock={mock}
        switchMode={() => mode(!mock)}
      />
    </MotionConfig>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
