import logging
import queue
import threading
import time
from datetime import datetime, timezone

import requests

logger = logging.getLogger(__name__)
BATCH_SIZE = 25
BATCH_INTERVAL = 0.5
MAX_LINE_LENGTH = 4096
_FLUSH = object()


class JobLogs:
    def __init__(self, base_url: str, deployment_id: str, token: str):
        cleaned_token = token.strip() if token else ""
        self._url = f"{base_url.rstrip('/')}/api/v1/deployments/{deployment_id}/logs" if base_url else ""
        self._headers = {"X-Internal-Token": cleaned_token} if cleaned_token else {}
        self._secrets = (cleaned_token,) if cleaned_token else ()
        self._queue = queue.Queue(maxsize=256)
        self._closed = threading.Event()
        self._failed = threading.Event()
        self._sequence = 0
        self._dropped = 0
        self._lock = threading.Lock()
        self._sender = None

    def __enter__(self):
        if self._url:
            self._sender = threading.Thread(target=self._send, daemon=True)
            self._sender.start()
        return self

    def __exit__(self, *_):
        self._closed.set()
        if self._sender:
            self._sender.join(timeout=5)
            if self._sender.is_alive():
                self._failed.set()
                logger.warning("Timed out flushing deployment logs. The full output is on stdout.")
        if self._dropped:
            logger.warning("%s deployment log lines exceeded the HTTP backlog. See stdout.", self._dropped)

    def redact(self, values):
        # Mask whole values in errors and individual lines in streamed output.
        secrets = set(self._secrets)
        for value in values:
            if value:
                secrets.add(value)
                secrets.update(line for line in value.splitlines() if line)
        self._secrets = tuple(sorted(secrets, key=len, reverse=True))

    def redact_text(self, text: str) -> str:
        for secret in self._secrets:
            text = text.replace(secret, "[redacted]")
        return text

    def flush(self, timeout: float = 5.0) -> None:
        if not self._sender or self._failed.is_set() or self._closed.is_set():
            return
        done_event = threading.Event()
        try:
            self._queue.put((_FLUSH, done_event), timeout=timeout)
        except queue.Full:
            logger.warning("Timed out queuing deployment log flush.")
            return
        if not done_event.wait(timeout=timeout):
            logger.warning("Timed out waiting for deployment logs to flush.")

    def write(self, text: str):
        text = self.redact_text(text)
        with self._lock:
            for line in text.splitlines():
                if not line:
                    continue
                print(line, flush=True)
                if not self._sender or self._failed.is_set() or self._closed.is_set():
                    continue
                self._sequence += 1
                entry = {
                    "sequence": self._sequence,
                    "timestamp": datetime.now(timezone.utc).isoformat(),
                    "line": line[:MAX_LINE_LENGTH],
                }
                try:
                    self._queue.put_nowait(entry)
                except queue.Full:
                    self._dropped += 1

    def _send(self):
        flush_waiters: list[threading.Event] = []
        with requests.Session() as session:
            session.trust_env = False
            while not self._failed.is_set() and (not self._closed.is_set() or not self._queue.empty()):
                try:
                    first = self._queue.get(timeout=BATCH_INTERVAL)
                except queue.Empty:
                    continue
                if isinstance(first, tuple) and first[0] is _FLUSH:
                    first[1].set()
                    continue
                batch = [first]
                deadline = time.monotonic() + BATCH_INTERVAL
                while len(batch) < BATCH_SIZE:
                    try:
                        if self._closed.is_set():
                            item = self._queue.get_nowait()
                        else:
                            remaining = deadline - time.monotonic()
                            if remaining <= 0:
                                break
                            item = self._queue.get(timeout=remaining)
                    except queue.Empty:
                        break
                    if isinstance(item, tuple) and item[0] is _FLUSH:
                        flush_waiters.append(item[1])
                        break
                    batch.append(item)
                self._post(session, batch, done=False)
                for waiter in flush_waiters:
                    waiter.set()
                flush_waiters.clear()
            if not self._failed.is_set():
                self._post(session, [], done=True)
        for waiter in flush_waiters:
            waiter.set()
        while True:
            try:
                item = self._queue.get_nowait()
            except queue.Empty:
                break
            if isinstance(item, tuple) and item[0] is _FLUSH:
                item[1].set()

    def _post(self, session, lines, *, done):
        try:
            with session.post(
                self._url, json={"lines": lines, "done": done}, headers=self._headers,
                timeout=(1, 2), allow_redirects=False, stream=True,
            ) as response:
                if 200 <= response.status_code < 300:
                    return
                reason = f"HTTP {response.status_code}"
        except requests.RequestException as exc:
            reason = type(exc).__name__
        self._failed.set()
        logger.warning("Deployment log endpoint unavailable (%s). See stdout.", reason)
