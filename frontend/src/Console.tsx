import { useEffect, useRef, useState } from "react";
import {
  ArrowDownToLine,
  Check,
  ChevronDown,
  Copy,
  Maximize2,
  Minimize2,
  RotateCw,
  Terminal,
} from "lucide-react";
import { type Line, type Run, base, formatUtcTime } from "./data";

function classifyLevel(line: string) {
  if (/\b(error|failed|fatal)\b/i.test(line)) return "ERROR";
  if (/\bwarn(ing)?\b/i.test(line)) return "WARN";
  if (/success|passed|✓|route active|healthy at/i.test(line)) return "SUCCESS";
  return "INFO";
}

export default function Console({
  run,
  onCopySuccess,
}: {
  run?: Run;
  onCopySuccess?: (message: string) => void;
}) {
  const [lines, setLines] = useState<Line[]>([]);
  const [streamState, setStreamState] = useState("Connecting");
  const [filter, setFilter] = useState("All levels");
  const [follow, setFollow] = useState(true);
  const [full, setFull] = useState(false);
  const [copied, setCopied] = useState(false);
  const [retry, setRetry] = useState(0);
  const box = useRef<HTMLDivElement>(null);
  const id = run?.id;

  useEffect(() => {
    if (!id) return;
    setLines([]);
    setStreamState("Connecting");
    const stream = new EventSource(
      `${base}/deployments/${id}/logs/stream`,
    );
    const seen = new Set<number>();
    let pending: Line[] = [];
    let closed = false;

    const flush = () => {
      if (!pending.length) return;
      const batch = pending;
      pending = [];
      setLines((prev) => prev.concat(batch));
    };

    const timer = window.setInterval(flush, 100);

    const complete = () => {
      if (closed) return;
      closed = true;
      flush();
      clearInterval(timer);
      stream.close();
      setStreamState("Complete");
    };

    const read = (e: MessageEvent) => {
      if (closed) return;
      try {
        const data = JSON.parse(e.data);
        if (data.done) {
          complete();
          return;
        }
        if (
          typeof data.line !== "string" ||
          !Number.isInteger(data.sequence) ||
          seen.has(data.sequence)
        ) {
          return;
        }
        seen.add(data.sequence);
        pending.push(data);
      } catch {
        setStreamState("Malformed event");
      }
    };

    stream.addEventListener("log", read);
    stream.onmessage = read;
    stream.addEventListener("done", complete);
    stream.onopen = () => {
      if (!closed) setStreamState("Streaming");
    };
    stream.onerror = () => {
      if (closed) return;
      setStreamState(stream.readyState === 2 ? "Disconnected" : "Reconnecting");
    };

    return () => {
      closed = true;
      clearInterval(timer);
      stream.close();
    };
  }, [id, retry]);

  useEffect(() => {
    if (!full) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") setFull(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [full]);

  const visible = lines.filter(
    (l) => filter === "All levels" || classifyLevel(l.line) === filter,
  );

  useEffect(() => {
    if (follow && box.current) {
      box.current.scrollTop = box.current.scrollHeight;
    }
  }, [visible.length, follow, filter, full]);

  const label = !run ? "Idle" : streamState;
  const ledTone =
    label === "Complete"
      ? "LIVE"
      : label === "Disconnected" || label === "Malformed event"
        ? "FAILED"
        : label === "Idle"
          ? "IDLE"
          : label === "Reconnecting"
            ? "BUILDING"
            : "CLONING";

  return (
    <section className={`panel terminal ${full ? "full" : ""}`}>
      <div className="bar">
        <Terminal className="accent" />
        <h2>Build console</h2>
        {id && (
          <code className="chip-mono" title={id}>
            {id.slice(0, 8)}
          </code>
        )}
        <div className="grow" />
        <label className="select-wrap">
          <select
            aria-label="Filter log level"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
          >
            {["All levels", "INFO", "SUCCESS", "WARN", "ERROR"].map((lvl) => (
              <option key={lvl}>{lvl}</option>
            ))}
          </select>
          <ChevronDown />
        </label>
        <button
          type="button"
          className="icon-btn"
          title="Copy logs"
          aria-label="Copy logs"
          disabled={!visible.length}
          onClick={async () => {
            await navigator.clipboard.writeText(
              visible.map((l) => `${l.timestamp} ${l.line}`).join("\n"),
            );
            setCopied(true);
            onCopySuccess?.("Build logs copied to clipboard");
            window.setTimeout(() => setCopied(false), 1500);
          }}
        >
          {copied ? <Check /> : <Copy />}
        </button>
        <button
          type="button"
          className="icon-btn"
          title={full ? "Minimize console" : "Expand console"}
          aria-label={full ? "Minimize console" : "Expand console"}
          onClick={() => setFull(!full)}
        >
          {full ? <Minimize2 /> : <Maximize2 />}
        </button>
      </div>

      <div ref={box} className="output">
        {visible.map((l) => {
          const kind = classifyLevel(l.line);
          return (
            <div key={l.sequence} className={`line ${kind}`}>
              <span className="seq">{l.sequence}</span>
              <time className="ts">{formatUtcTime(l.timestamp)}</time>
              <b className="lvl">{kind}</b>
              <div className="msg">{l.line}</div>
            </div>
          );
        })}

        {!visible.length && (
          <div className="console-empty">
            {!id ? (
              <p>Trigger a deployment to stream live build logs.</p>
            ) : lines.length ? (
              <p>No lines match level filter &ldquo;{filter}&rdquo;.</p>
            ) : label === "Complete" ? (
              <p>No logs recorded for this deployment.</p>
            ) : label === "Disconnected" ? (
              <p>Log stream disconnected before completion.</p>
            ) : (
              <div className="console-skeleton">
                <div className="skeleton sk-line w-3/4" />
                <div className="skeleton sk-line w-1/2" />
                <div className="skeleton sk-line w-2/3" />
              </div>
            )}
          </div>
        )}

        {label === "Streaming" && <div className="cursor" />}
      </div>

      <div className="foot">
        <span className="inline-row">
          <i className={`led ${ledTone}`} />
          <span>{label}</span>
        </span>
        {label === "Disconnected" && (
          <button
            type="button"
            className="text-btn"
            onClick={() => setRetry((n) => n + 1)}
          >
            <RotateCw />
            Retry stream
          </button>
        )}
        <span className="muted-count">{visible.length} lines</span>
        <button
          type="button"
          className="toggle-btn ml-auto"
          aria-pressed={follow}
          onClick={() => setFollow(!follow)}
        >
          <ArrowDownToLine />
          <span>Auto-scroll</span>
          <i className="switch" />
        </button>
      </div>
    </section>
  );
}
