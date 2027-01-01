import {
  Fragment,
  useCallback,
  useEffect,
  useRef,
  useState,
  type FormEvent,
} from "react";
import { createRoot } from "react-dom/client";
import { AnimatePresence, MotionConfig, motion } from "framer-motion";
import {
  AlertOctagon,
  ArrowLeft,
  Box,
  Cable,
  Check,
  ChevronRight,
  Clock3,
  CodeXml,
  Container,
  Copy,
  ExternalLink,
  GitBranch,
  GitCommitHorizontal,
  Globe,
  History,
  KeyRound,
  Layers,
  LoaderCircle,
  Monitor,
  Plus,
  Rabbit,
  RefreshCw,
  Rocket,
  RotateCcw,
  Search,
  Server,
  ShieldCheck,
  Trash2,
  Timer,
  WifiOff,
  Workflow,
  X,
} from "lucide-react";
import {
  type Item,
  type Project,
  type ProjectInput,
  type Run,
  base,
  canRollbackRun,
  formatUtcTime,
  isRunActive,
  request,
  useFleet,
} from "./data";
import { indexOf } from "./stages";
import Console from "./Console";
import EnvVars from "./EnvVars";
import Toasts, { type ToastItem, type ToastTone } from "./Toast";
import "@fontsource-variable/inter";
import "@fontsource/jetbrains-mono/400.css";
import "@fontsource/jetbrains-mono/500.css";
import "./style.css";

const pipeline = [
  ["Control plane", Server],
  ["RabbitMQ", Rabbit],
  ["Python worker", CodeXml],
  ["Docker", Container],
  ["Caddy edge", ShieldCheck],
] as const;

type ModalState =
  | { kind: "create" }
  | { kind: "delete"; project: Item }
  | { kind: "rollback"; project: Item; target: Run }
  | null;

type ActiveTab = "overview" | "env";

function Header({
  connected,
  loading,
  running,
  now,
}: {
  connected: boolean;
  loading: boolean;
  running: boolean;
  now: number;
}) {
  return (
    <header>
      <div className="top flex items-center">
        <svg className="logo" viewBox="0 0 38 34" fill="currentColor" aria-hidden="true">
          <path d="M0 32 18 1h6L6 32zM11 32 25 8l13 24h-7l-6-12-7 12z" />
        </svg>
        <strong>
          Deploy<span>X</span>
        </strong>
        <div className="breadcrumb">Mission Control</div>

        <div className="top-right ml-auto">
          <div className="clock">
            <Clock3 />
            <span className="mono">{formatUtcTime(now)} UTC</span>
          </div>
          <div
            className={`conn-pill ${loading ? "connecting" : connected ? "online" : "offline"}`}
            title={`Control Plane API: ${base}`}
          >
            <i className="led" />
            <span>
              {loading ? "Connecting" : connected ? "Live API" : "Offline"}
            </span>
          </div>
        </div>
      </div>

      <div className="pipeline" aria-label="Deployment pipeline architecture">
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
                {!i && <small className="mono">(8080)</small>}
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
    <span className={`badge ${status}`}>
      <i className="led" />
      {status.replace("_", " ")}
    </span>
  );
}

function formatAge(run: Run, now: number) {
  const seconds = Math.max(0, (now - Date.parse(run.createdAt)) / 1000);
  if (seconds < 60) return "Just now";
  if (seconds < 3600) return `${Math.floor(seconds / 60)}m ago`;
  if (seconds < 86400) return `${Math.floor(seconds / 3600)}h ago`;
  return `${Math.floor(seconds / 86400)}d ago`;
}

function Lifecycle({ run, now }: { run?: Run; now: number }) {
  const failed = run?.status === "FAILED";
  const current = run
    ? failed
      ? (run.failedAt ?? -1)
      : indexOf(run.status)
    : -1;
  const steps = run?.steps ?? [];
  const total = steps[0] && (current === 4 ? steps[4] : now) - steps[0];

  return (
    <section className="panel lifecycle">
      <div className="panel-head-inline">
        <Workflow className="accent" />
        <h2>Deployment lifecycle</h2>
        {run && (
          <code title={run.id} className="chip-mono">
            {run.id.slice(0, 8)}
          </code>
        )}
        <span className="elapsed ml-auto">
          <Timer />
          <span className="mono">
            {!failed && total ? `${Math.max(0, total / 1000).toFixed(1)}s` : "—"}
          </span>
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
                  initial={{ scale: 0.85, opacity: 0 }}
                  animate={{ scale: 1, opacity: 1 }}
                  transition={{ duration: 0.22, delay: i * 0.03 }}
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
                <span className="stage-label">{stage}</span>
                <small className="mono">
                  {i === 4 && done
                    ? "Ready"
                    : here && failed
                      ? "Failed"
                      : i <= current && elapsed != null
                        ? `${Math.max(0, elapsed / 1000).toFixed(1)}s`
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

function ErrorCallout({
  errorMessage,
  onCopy,
}: {
  errorMessage: string;
  onCopy: () => void;
}) {
  const [copied, setCopied] = useState(false);

  return (
    <motion.div
      className="error-callout"
      role="alert"
      initial={{ opacity: 0, y: -6 }}
      animate={{ opacity: 1, y: 0 }}
      exit={{ opacity: 0, y: -6 }}
      transition={{ duration: 0.18 }}
    >
      <AlertOctagon className="error-callout-icon" />
      <div className="error-callout-body">
        <div className="error-callout-head">
          <strong>Deployment failed</strong>
          <button
            type="button"
            className="btn-ghost-sm error-copy-btn"
            onClick={async () => {
              await navigator.clipboard.writeText(errorMessage);
              setCopied(true);
              onCopy();
              window.setTimeout(() => setCopied(false), 1500);
            }}
          >
            {copied ? <Check /> : <Copy />}
            <span>{copied ? "Copied" : "Copy error"}</span>
          </button>
        </div>
        <pre className="error-callout-msg">{errorMessage}</pre>
      </div>
    </motion.div>
  );
}

function Preview({ project }: { project: Item }) {
  const [refreshKey, setRefreshKey] = useState(0);
  const live = project.runs.find((r) => r.status === "LIVE");
  const url = project.route?.active ? project.route.url : "";

  return (
    <section className="panel preview">
      <div className="bar">
        <Monitor className="accent" />
        <h2>Live preview</h2>
        <button
          type="button"
          className="icon-btn ml-auto"
          disabled={!url}
          title="Refresh preview"
          aria-label="Refresh preview"
          onClick={() => setRefreshKey((n) => n + 1)}
        >
          <RefreshCw />
        </button>
        {url && (
          <a
            className="icon-btn"
            title="Open in new tab"
            aria-label="Open live app in new tab"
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
          <div className="iframe-wrap">
            <iframe
              key={`${refreshKey}-${live?.id ?? "none"}-${project.route?.activeHostPort ?? "none"}`}
              src={url}
              title={`Live preview for ${project.name}`}
              sandbox="allow-scripts allow-forms allow-same-origin"
              referrerPolicy="no-referrer"
            />
          </div>
          <a href={url} target="_blank" rel="noreferrer" className="address">
            <Globe />
            <span className="mono truncate">
              {url.replace(/^https?:\/\//, "")}
            </span>
            <ExternalLink className="ml-auto shrink-0" />
          </a>
        </>
      ) : (
        <div className="preview-empty">
          <Globe />
          <strong>No active route</strong>
          <p>Deploy this service to bring up its Caddy-routed preview.</p>
        </div>
      )}
    </section>
  );
}

function ModalDialog({
  modal,
  onClose,
  onSubmit,
  busy,
  error,
}: {
  modal: NonNullable<ModalState>;
  onClose: () => void;
  onSubmit: (e: FormEvent<HTMLFormElement>) => void;
  busy: boolean;
  error: string;
}) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (dialog && !dialog.open) dialog.showModal();
  }, []);

  const title =
    modal.kind === "create"
      ? "Deploy a service"
      : modal.kind === "delete"
        ? "Delete project?"
        : "Roll back deployment?";

  const actionLabel = busy
    ? "Working…"
    : modal.kind === "create"
      ? "Create & deploy"
      : modal.kind === "delete"
        ? "Delete project"
        : "Confirm rollback";

  return (
    <dialog
      ref={ref}
      onCancel={(e) => {
        if (busy) {
          e.preventDefault();
        } else {
          onClose();
        }
      }}
      onClick={(e) => {
        if (e.target === ref.current && !busy) onClose();
      }}
    >
      <form onSubmit={onSubmit} className="modal-form">
        <div className="modal-head">
          <h2>{title}</h2>
          <button
            type="button"
            className="icon-btn"
            title="Close dialog"
            aria-label="Close dialog"
            disabled={busy}
            onClick={onClose}
          >
            <X />
          </button>
        </div>

        {modal.kind === "delete" ? (
          <p className="modal-copy">
            This permanently deletes <strong>{modal.project.name}</strong>, its
            deployment history, encrypted secrets, and Caddy route.
          </p>
        ) : modal.kind === "rollback" ? (
          <div className="modal-copy-stack">
            <p className="modal-copy">
              DeployX will start a new container for{" "}
              <strong>{modal.project.name}</strong> from the existing image
              without cloning or rebuilding, run the health check, and switch
              Caddy with zero downtime.
            </p>
            <div className="rollback-meta">
              <div>
                <span>Target deployment</span>
                <code className="mono">{modal.target.id.slice(0, 8)}</code>
              </div>
              {modal.target.imageTag && (
                <div>
                  <span>Image tag</span>
                  <code className="mono">{modal.target.imageTag}</code>
                </div>
              )}
            </div>
          </div>
        ) : (
          <div className="modal-fields">
            <label>
              <span>Project name</span>
              <input
                required
                name="name"
                placeholder="my-service"
                maxLength={100}
                pattern="[a-z0-9]+(-[a-z0-9]+)*"
                title="Lowercase letters, digits and single hyphens"
                autoFocus
              />
            </label>
            <label>
              <span>Repository URL</span>
              <input
                required
                name="repoUrl"
                type="url"
                className="mono-input"
                maxLength={500}
                pattern="https?://.+"
                placeholder="https://github.com/org/my-service.git"
              />
            </label>
            <div className="field-row">
              <label>
                <span>Branch</span>
                <input
                  name="branch"
                  className="mono-input"
                  required
                  maxLength={100}
                  defaultValue="main"
                />
              </label>
              <label>
                <span>Container port</span>
                <input
                  name="containerPort"
                  className="mono-input"
                  type="number"
                  min={1}
                  max={65535}
                  required
                  defaultValue={3000}
                />
              </label>
            </div>
            <label>
              <span>Health check path</span>
              <input
                name="healthCheckPath"
                className="mono-input"
                pattern="/.*"
                required
                maxLength={255}
                defaultValue="/"
              />
            </label>
          </div>
        )}

        {error && (
          <p className="inline-error" role="alert">
            <AlertOctagon />
            <span>{error}</span>
          </p>
        )}

        <div className="modal-actions">
          <button
            type="button"
            className="btn-secondary"
            disabled={busy}
            onClick={onClose}
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={busy}
            className={`primary ${modal.kind === "delete" ? "danger" : ""}`}
          >
            {modal.kind === "rollback" && <RotateCcw />}
            {modal.kind === "delete" && <Trash2 />}
            {modal.kind === "create" && <Rocket />}
            <span>{actionLabel}</span>
          </button>
        </div>
      </form>
    </dialog>
  );
}

function Dashboard() {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);

  const [selected, setSelected] = useState("");
  const [inspectedRunId, setInspectedRunId] = useState("");
  const [activeTab, setActiveTab] = useState<ActiveTab>("overview");
  const [filter, setFilter] = useState("");
  const [modal, setModal] = useState<ModalState>(null);
  const [busy, setBusy] = useState(false);
  const [actionError, setActionError] = useState("");
  const [revision, setRevision] = useState(0);
  const [envCounts, setEnvCounts] = useState<Record<string, number>>({});
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastId = useRef(1);

  const dismissToast = useCallback((id: number) => {
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const notify = useCallback(
    (tone: ToastTone, title: string, description?: string) => {
      const id = toastId.current++;
      setToasts((prev) => [...prev.slice(-3), { id, tone, title, description }]);
      window.setTimeout(() => {
        setToasts((prev) => prev.filter((item) => item.id !== id));
      }, 4200);
    },
    [],
  );

  const { data, setData, error, loading } = useFleet(revision, selected);
  const project = data.find((p) => p.id === selected) ?? data[0];
  const latest = project?.runs[0];
  const activeRun =
    project?.runs.find((r) => r.id === inspectedRunId) ?? latest;
  const currentActiveId =
    project?.runs.find((r) => r.status === "LIVE")?.id ?? latest?.id;
  const route = project?.route;
  const projectIsBuilding = !!project?.runs.some(isRunActive);
  const buildingCount = data.filter((p) => p.runs.some(isRunActive)).length;
  const visible = data.filter((p) =>
    `${p.name} ${p.subdomain}`.toLowerCase().includes(filter.trim().toLowerCase()),
  );

  const handleEnvCountChange = useCallback(
    (projectId: string, count: number) => {
      setEnvCounts((prev) =>
        prev[projectId] === count ? prev : { ...prev, [projectId]: count },
      );
    },
    [],
  );

  function pickProject(id: string) {
    setSelected(id);
    setInspectedRunId("");
    setActiveTab("overview");
    setActionError("");
  }

  function closeModal() {
    setModal(null);
    setActionError("");
  }

  async function triggerRedeploy(targetProject: Item) {
    if (busy || targetProject.runs.some(isRunActive)) return;
    setBusy(true);
    setActionError("");
    try {
      const created = await request<Run>("/deployments", {
        projectId: targetProject.id,
      });
      setData((old) =>
        old.map((item) =>
          item.id === targetProject.id
            ? {
                ...item,
                runs: [created, ...item.runs.filter((r) => r.id !== created.id)],
              }
            : item,
        ),
      );
      setInspectedRunId("");
      setActiveTab("overview");
      notify(
        "success",
        `Deployment queued for ${targetProject.name}`,
        `Tracking ${created.id.slice(0, 8)} via live SSE logs.`,
      );
    } catch (err) {
      const msg = (err as Error).message;
      setActionError(msg);
      notify("error", "Failed to trigger deployment", msg);
    } finally {
      setBusy(false);
      setRevision((n) => n + 1);
    }
  }

  async function handleModalSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!modal) return;
    setBusy(true);
    setActionError("");
    let createdProject: Item | null = null;

    try {
      if (modal.kind === "delete") {
        const target = modal.project;
        await request<void>(`/projects/${target.id}`, undefined, "DELETE");
        setData((old) => old.filter((p) => p.id !== target.id));
        if (project?.id === target.id) {
          setSelected("");
          setInspectedRunId("");
          setActiveTab("overview");
        }
        closeModal();
        notify("success", `Deleted ${target.name}`, "Project and route removed.");
        return;
      }

      if (modal.kind === "rollback") {
        const { project: targetProject, target: targetRun } = modal;
        const queued = await request<Run>(
          `/deployments/${targetRun.id}/rollback`,
          undefined,
          "POST",
        );
        setData((old) =>
          old.map((item) =>
            item.id === targetProject.id
              ? {
                  ...item,
                  runs: [queued, ...item.runs.filter((r) => r.id !== queued.id)],
                }
              : item,
          ),
        );
        setInspectedRunId(queued.id);
        setActiveTab("overview");
        closeModal();
        notify(
          "success",
          `Rollback queued to ${targetRun.id.slice(0, 8)}`,
          `Streaming live logs for ${queued.id.slice(0, 8)}.`,
        );
        return;
      }

      const fields = new FormData(e.currentTarget);
      const form: ProjectInput = {
        name: String(fields.get("name")).trim(),
        repoUrl: String(fields.get("repoUrl")).trim(),
        branch: String(fields.get("branch")).trim(),
        containerPort: Number(fields.get("containerPort")),
        healthCheckPath: String(fields.get("healthCheckPath")).trim(),
      };
      const parsedUrl = new URL(form.repoUrl);
      if (parsedUrl.username || parsedUrl.password) {
        throw Error("Use a repository URL without embedded credentials.");
      }
      if (data.some((p) => p.name === form.name)) {
        throw Error(`Project "${form.name}" already exists.`);
      }

      const result = await request<Project>("/projects", form);
      createdProject = { ...result, runs: [] };
      setData((old) => [createdProject!, ...old]);
      setFilter("");
      setSelected(result.id);
      setInspectedRunId("");
      setActiveTab("overview");
      closeModal();

      const deployment = await request<Run>("/deployments", {
        projectId: result.id,
      });
      setData((old) =>
        old.map((item) =>
          item.id === result.id
            ? { ...item, runs: [deployment, ...item.runs] }
            : item,
        ),
      );
      notify(
        "success",
        `Created & queued ${result.name}`,
        `Streaming logs for ${deployment.id.slice(0, 8)}.`,
      );
    } catch (err) {
      const msg =
        (createdProject ? "Project created, but initial deploy failed. " : "") +
        (err as Error).message;
      setActionError(msg);
      notify("error", "Action failed", msg);
    } finally {
      setBusy(false);
      setRevision((n) => n + 1);
    }
  }

  return (
    <>
      <Header
        connected={!error && !loading}
        loading={loading}
        running={buildingCount > 0}
        now={now}
      />

      <main>
        <aside>
          <div className="aside-head">
            <Layers className="accent" />
            <h2>Project fleet</h2>
            <code className="chip-mono">{data.length}</code>
            <button
              type="button"
              className="primary btn-sm ml-auto"
              disabled={busy || !!error}
              onClick={() => {
                setActionError("");
                setModal({ kind: "create" });
              }}
            >
              <Plus />
              <span>Deploy</span>
            </button>
          </div>

          <label className="search">
            <Search />
            <input
              type="search"
              aria-label="Search projects"
              placeholder="Search services…"
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
            />
          </label>

          <nav aria-label="Projects">
            {loading && !data.length ? (
              <div className="fleet-skeletons">
                {[0, 1, 2].map((i) => (
                  <div key={i} className="skeleton sk-project" />
                ))}
              </div>
            ) : (
              visible.map((item) => {
                const status = item.issue
                  ? "IDLE"
                  : (item.runs[0]?.status ?? "IDLE");
                return (
                  <button
                    key={item.id}
                    type="button"
                    className="project"
                    aria-current={project?.id === item.id}
                    disabled={busy}
                    onClick={() => pickProject(item.id)}
                  >
                    <span className="tile">
                      <Box />
                    </span>
                    <div className="min-w-0 grow">
                      <strong className="block truncate">{item.name}</strong>
                      <small className="block truncate mono" title={item.subdomain}>
                        {item.subdomain}
                      </small>
                    </div>
                    <i
                      title={item.issue || item.runs[0]?.status || "Idle"}
                      className={`led ${status}`}
                    />
                  </button>
                );
              })
            )}

            {!loading && !visible.length && (
              <div className="aside-empty">
                {error
                  ? "Backend offline"
                  : filter
                    ? "No matching services"
                    : "No services yet"}
              </div>
            )}
          </nav>

          <div className="summary">
            {[
              [
                "LIVE",
                data.filter((x) => x.runs[0]?.status === "LIVE").length,
              ],
              ["BUILDING", buildingCount],
              [
                "FAILED",
                data.filter((x) => x.runs[0]?.status === "FAILED").length,
              ],
            ].map(([label, count]) => (
              <span key={label}>
                <i className={`led ${label}`} />
                <span className="mono">{count}</span>{" "}
                {String(label).toLowerCase()}
              </span>
            ))}
          </div>
        </aside>

        <div className="center">
          {error && (
            <div className="unreachable-banner" role="alert">
              <WifiOff className="unreachable-icon" />
              <div className="unreachable-copy">
                <strong>Backend unreachable</strong>
                <span>
                  Cannot connect to <code className="mono">{base}</code> ·{" "}
                  {error}
                </span>
              </div>
              <button
                type="button"
                className="btn-secondary shrink-0"
                onClick={() => {
                  setActionError("");
                  setRevision((n) => n + 1);
                }}
              >
                <RefreshCw />
                <span>Retry</span>
              </button>
            </div>
          )}

          {!error && ((!modal && actionError) || project?.issue || route?.syncError) && (
            <div className="warn-banner" role="alert">
              <AlertOctagon />
              <span>{actionError || project?.issue || route?.syncError}</span>
              <button
                type="button"
                className="btn-ghost-sm ml-auto"
                onClick={() => {
                  setActionError("");
                  setRevision((n) => n + 1);
                }}
              >
                Refresh
              </button>
            </div>
          )}

          {loading && !data.length ? (
            <div className="center-skeletons">
              <div className="skeleton sk-overview" />
              <div className="skeleton sk-lifecycle" />
              <div className="skeleton sk-console" />
            </div>
          ) : project ? (
            <>
              <section className="panel overview">
                <div className="overview-top">
                  <div className="overview-title-group">
                    <h1>{project.name}</h1>
                    <Badge status={latest?.status} />
                    <button
                      type="button"
                      className="icon-btn icon-danger"
                      title="Delete project"
                      aria-label="Delete project"
                      disabled={busy}
                      onClick={() => {
                        setActionError("");
                        setModal({ kind: "delete", project });
                      }}
                    >
                      <Trash2 />
                    </button>
                  </div>

                  <button
                    type="button"
                    className="primary redeploy"
                    disabled={
                      busy ||
                      projectIsBuilding ||
                      !!error ||
                      project.issue === "Deployment history unavailable"
                    }
                    onClick={() => triggerRedeploy(project)}
                  >
                    <Rocket />
                    <span>
                      {projectIsBuilding
                        ? "Deploying…"
                        : latest
                          ? "Trigger Zero-Downtime Redeploy"
                          : "Deploy"}
                    </span>
                  </button>
                </div>

                <div className="branch">
                  <GitBranch />
                  <span className="mono">{project.branch}</span>
                  <span className="dot-sep">·</span>
                  <span className="mono truncate repo-hint" title={project.repoUrl}>
                    {project.repoUrl.replace(/^https?:\/\//, "")}
                  </span>
                </div>

                <div className="metrics">
                  <div>
                    <small>
                      <Globe />
                      Subdomain
                    </small>
                    {route?.active ? (
                      <a
                        className="accent mono metric-link"
                        href={route.url}
                        target="_blank"
                        rel="noreferrer"
                      >
                        {route.url.replace(/^https?:\/\//, "")}
                        <ExternalLink />
                      </a>
                    ) : (
                      <span className="mono">{project.subdomain}</span>
                    )}
                  </div>
                  <div>
                    <small>
                      <Cable />
                      Active port
                    </small>
                    <span className="mono">
                      {route?.activeHostPort ?? "—"}
                    </span>
                  </div>
                  <div>
                    <small>
                      <ShieldCheck />
                      Caddy sync
                    </small>
                    <span
                      className={`sync-val ${route?.caddySynced ? "LIVE" : "IDLE"}`}
                    >
                      <i className="led" />
                      {route?.caddySynced
                        ? "Synced"
                        : route
                          ? "Offline"
                          : "—"}
                    </span>
                  </div>
                </div>
              </section>

              <div className="tabs" role="tablist" aria-label="Project sections">
                {(
                  [
                    ["overview", "Overview & Logs", Workflow],
                    ["env", "Env & Secrets", KeyRound],
                  ] as const
                ).map(([tabKey, label, Icon]) => {
                  const selectedTab = activeTab === tabKey;
                  const count =
                    tabKey === "env" ? envCounts[project.id] : undefined;
                  return (
                    <button
                      key={tabKey}
                      type="button"
                      role="tab"
                      aria-selected={selectedTab}
                      className={`tab-btn ${selectedTab ? "active" : ""}`}
                      onClick={() => setActiveTab(tabKey)}
                    >
                      {selectedTab && (
                        <motion.span
                          layoutId="project-tab-indicator"
                          className="tab-pill"
                          transition={{
                            type: "spring",
                            stiffness: 420,
                            damping: 34,
                          }}
                        />
                      )}
                      <Icon />
                      <span>{label}</span>
                      {count != null && (
                        <code className="tab-count">{count}</code>
                      )}
                    </button>
                  );
                })}
              </div>

              <AnimatePresence mode="wait" initial={false}>
                {activeTab === "overview" ? (
                  <motion.div
                    key="tab-overview"
                    className="tab-content"
                    initial={{ opacity: 0, y: 6 }}
                    animate={{ opacity: 1, y: 0 }}
                    exit={{ opacity: 0, y: -4 }}
                    transition={{ duration: 0.16 }}
                  >
                    {inspectedRunId && activeRun !== latest && (
                      <button
                        type="button"
                        className="back-latest"
                        onClick={() => setInspectedRunId("")}
                      >
                        <ArrowLeft />
                        <span>Back to latest deployment</span>
                      </button>
                    )}

                    <Lifecycle run={activeRun} now={now} />

                    <AnimatePresence>
                      {activeRun?.status === "FAILED" &&
                        activeRun.errorMessage && (
                          <ErrorCallout
                            key={activeRun.id}
                            errorMessage={activeRun.errorMessage}
                            onCopy={() =>
                              notify("success", "Failure message copied")
                            }
                          />
                        )}
                    </AnimatePresence>

                    <Console
                      key={activeRun?.id ?? project.id}
                      run={activeRun}
                      onCopySuccess={(msg) => notify("success", msg)}
                    />
                  </motion.div>
                ) : (
                  <motion.div
                    key={`tab-env-${project.id}`}
                    className="tab-content env-scroll"
                    initial={{ opacity: 0, y: 6 }}
                    animate={{ opacity: 1, y: 0 }}
                    exit={{ opacity: 0, y: -4 }}
                    transition={{ duration: 0.16 }}
                  >
                    <EnvVars
                      projectId={project.id}
                      projectName={project.name}
                      deployBusy={busy || projectIsBuilding || !!error}
                      onRedeploy={() => triggerRedeploy(project)}
                      onCountChange={handleEnvCountChange}
                      notify={notify}
                    />
                  </motion.div>
                )}
              </AnimatePresence>
            </>
          ) : !error ? (
            <section className="panel welcome-card">
              <div className="welcome-icon">
                <Rocket />
              </div>
              <h1>Deploy your first service</h1>
              <p>
                Connect any public GitHub repository with a root{" "}
                <code className="mono">Dockerfile</code>. DeployX builds the
                image, verifies health checks, configures Caddy routing, and
                streams live SSE logs.
              </p>
              <button
                type="button"
                className="primary"
                onClick={() => {
                  setActionError("");
                  setModal({ kind: "create" });
                }}
              >
                <Plus />
                <span>Deploy your first service</span>
              </button>
            </section>
          ) : null}
        </div>

        {project && (
          <div className="right">
            <Preview project={project} />

            <section className="panel history">
              <div className="bar">
                <History className="accent" />
                <h2>Deployment history</h2>
                <code className="chip-mono">{project.runs.length}</code>
              </div>

              <div className="feed">
                {project.runs.map((run) => {
                  const selectedRow = activeRun?.id === run.id;
                  const rollbackAllowed = canRollbackRun(run, currentActiveId);
                  return (
                    <div
                      key={run.id}
                      className={`feed-row ${selectedRow ? "current" : ""}`}
                    >
                      <button
                        type="button"
                        className="feed-select"
                        aria-current={selectedRow}
                        title={`Inspect logs · ${run.id}`}
                        onClick={() => {
                          setInspectedRunId(run === latest ? "" : run.id);
                          setActiveTab("overview");
                        }}
                      >
                        <div className="feed-meta">
                          <code className="feed-id">
                            <GitCommitHorizontal />
                            {run.id.slice(0, 8)}
                          </code>
                          <small>{formatAge(run, now)}</small>
                        </div>
                        <Badge status={run.status} />
                        <ChevronRight className="feed-chev" />
                      </button>

                      {rollbackAllowed && (
                        <button
                          type="button"
                          className="rollback-btn"
                          disabled={busy || projectIsBuilding || !!error}
                          title={`Roll back to ${run.id.slice(0, 8)}`}
                          onClick={(e) => {
                            e.stopPropagation();
                            setActionError("");
                            setModal({
                              kind: "rollback",
                              project,
                              target: run,
                            });
                          }}
                        >
                          <RotateCcw />
                          <span>Rollback</span>
                        </button>
                      )}
                    </div>
                  );
                })}

                {!project.runs.length && (
                  <p className="feed-empty">No deployments recorded yet.</p>
                )}
              </div>
            </section>
          </div>
        )}
      </main>

      {modal && (
        <ModalDialog
          modal={modal}
          onClose={closeModal}
          onSubmit={handleModalSubmit}
          busy={busy}
          error={actionError}
        />
      )}

      <Toasts items={toasts} onDismiss={dismissToast} />
    </>
  );
}

createRoot(document.getElementById("root")!).render(
  <MotionConfig reducedMotion="user">
    <Dashboard />
  </MotionConfig>,
);
