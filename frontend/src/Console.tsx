import { useEffect, useRef, useState } from "react";
import {
  Terminal,
  Copy,
  Check,
  Maximize2,
  Minimize2,
  ChevronDown,
  ArrowDownToLine,
} from "lucide-react";
import { type Line, type Run, type Item, active, base, time } from "./data";

import { demoLogs } from "./mock";
function level(line: string) {
  if (/\b(error|failed|fatal)\b/i.test(line)) return "ERROR";
  if (/\bwarn(ing)?\b/i.test(line)) return "WARN";
  if (/success|passed|✓|route active/i.test(line)) return "SUCCESS";
  return "INFO";
}
export default function Console({
  p,
  run,
  mock,
  now,
}: {
  p: Item;
  run?: Run;
  mock: boolean;
  now: number;
}) {
  const [lines, set] = useState<Line[]>([]);
  const [state, status] = useState("Connecting");
  const [filter, choose] = useState("All levels");
  const [follow, toggle] = useState(true);
  const [full, expand] = useState(false);
  const [copied, copy] = useState(false);
  const [retry, restart] = useState(0);
  const box = useRef<HTMLDivElement>(null);
  const id = run?.id;
  useEffect(() => {
    if (mock || !id) return;
    const stream = new EventSource(
      base + "/deployments/" + id + "/logs/stream",
    );
    const seen = new Set<number>();
    let pending: Line[] = [];
    let closed = false;
    const flush = () => {
      if (!pending.length) return;
      const batch = pending;
      pending = [];
      set((prev) => prev.concat(batch));
    };
    const timer = setInterval(flush, 100);
    const done = () => {
      if (closed) return;
      closed = true;
      flush();
      clearInterval(timer);
      stream.close();
      status("Complete");
    };
    function read(e: MessageEvent) {
      if (closed) return;
      try {
        const data = JSON.parse(e.data);
        if (data.done) return done();
        if (
          typeof data.line !== "string" ||
          !Number.isInteger(data.sequence) ||
          seen.has(data.sequence)
        )
          return;
        seen.add(data.sequence);
        pending.push(data);
      } catch {
        status("Malformed event");
      }
    }
    stream.addEventListener("log", read);
    stream.onmessage = read;
    stream.addEventListener("done", done);
    stream.onopen = () => {
      if (!closed) status("Streaming");
    };
    stream.onerror = () => {
      if (closed) return;
      status(stream.readyState === 2 ? "Disconnected" : "Reconnecting");
    };
    return () => {
      closed = true;
      clearInterval(timer);
      stream.close();
    };
  }, [id, mock, retry]);
  useEffect(() => {
    const exit = (e: KeyboardEvent) => {
      if (e.key === "Escape") expand(false);
    };
    window.addEventListener("keydown", exit);
    return () => window.removeEventListener("keydown", exit);
  }, []);
  const logs = mock && run ? demoLogs(p, run, now) : lines;
  const visible = logs.filter(
    (l) => filter === "All levels" || level(l.line) === filter,
  );
  useEffect(() => {
    if (follow && box.current) box.current.scrollTop = box.current.scrollHeight;
  }, [visible.length, follow, filter, full]);
  const label = !run
    ? "Idle"
    : mock
      ? active(run)
        ? "Streaming"
        : "Complete"
      : state;
  return (
    <section className={"panel terminal " + (full ? "full" : "")}>
      <div className="bar">
        <Terminal className="accent" />
        <h2>Build console</h2>
        <div className="grow" />
        <label className="select">
          <select
            aria-label="Filter log level"
            value={filter}
            onChange={(e) => choose(e.target.value)}
          >
            {["All levels", "INFO", "SUCCESS", "WARN", "ERROR"].map((x) => (
              <option key={x}>{x}</option>
            ))}
          </select>
          <ChevronDown />
        </label>
        <button
          title="Copy logs"
          disabled={!visible.length}
          onClick={async () => {
            await navigator.clipboard.writeText(
              visible.map((l) => l.timestamp + " " + l.line).join("\n"),
            );
            copy(true);
            setTimeout(() => copy(false), 1500);
          }}
        >
          {copied ? <Check /> : <Copy />}
        </button>
        <button
          title={full ? "Minimize" : "Expand console"}
          onClick={() => expand(!full)}
        >
          {full ? <Minimize2 /> : <Maximize2 />}
        </button>
      </div>
      <div ref={box} className="output">
        {visible.map((l) => {
          const kind = level(l.line);
          return (
            <div key={l.sequence} className={"line " + kind}>
              <span>{l.sequence}</span>
              <time>{time(l.timestamp)}</time>
              <b>{kind}</b>
              <div>{l.line}</div>
            </div>
          );
        })}
        {!visible.length && (
          <p className="empty">
            {!id
              ? "No deployment selected"
              : logs.length
                ? "No matching logs"
                : label === "Complete"
                  ? "No logs recorded"
                  : "Waiting for logs…"}
          </p>
        )}
        {label === "Streaming" && <div className="cursor" />}
      </div>
      <div className="foot">
        <span className="flex items-center gap-2">
          <i
            className={
              "led " +
              (label === "Complete"
                ? "LIVE"
                : label === "Disconnected" || label === "Malformed event"
                  ? "FAILED"
                  : "ROUTING")
            }
          />
          {label}
        </span>
        {label === "Disconnected" && (
          <button
            onClick={() => {
              set([]);
              restart(retry + 1);
            }}
          >
            Retry
          </button>
        )}
        <span>{visible.length} lines</span>
        <button
          className="ml-auto flex items-center gap-2"
          aria-pressed={follow}
          onClick={() => toggle(!follow)}
        >
          <ArrowDownToLine />
          Auto-scroll
          <i className="switch" />
        </button>
      </div>
    </section>
  );
}
