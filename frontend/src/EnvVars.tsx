import { useCallback, useEffect, useMemo, useState, type FormEvent } from "react";
import {
  AlertTriangle,
  Eye,
  EyeOff,
  KeyRound,
  Lock,
  Pencil,
  Plus,
  Rocket,
  Save,
  Trash2,
} from "lucide-react";
import {
  type MaskedEnvVar,
  ENV_KEY_PATTERN,
  request,
} from "./data";
import type { ToastTone } from "./Toast";

type DraftRow = {
  id: number;
  key: string;
  value: string;
  reveal: boolean;
};

let nextRowId = 1;
const makeRow = (key = ""): DraftRow => ({
  id: nextRowId++,
  key,
  value: "",
  reveal: false,
});

function formatUpdated(iso: string) {
  const ts = Date.parse(iso);
  if (Number.isNaN(ts)) return "";
  return new Date(ts).toISOString().replace("T", " ").slice(0, 16) + " UTC";
}

export default function EnvVars({
  projectId,
  projectName,
  deployBusy,
  onRedeploy,
  onCountChange,
  notify,
}: {
  projectId: string;
  projectName: string;
  deployBusy: boolean;
  onRedeploy: () => void;
  onCountChange: (projectId: string, count: number) => void;
  notify: (tone: ToastTone, title: string, description?: string) => void;
}) {
  const [vars, setVars] = useState<MaskedEnvVar[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [drafts, setDrafts] = useState<DraftRow[]>([makeRow()]);
  const [formError, setFormError] = useState("");
  const [saving, setSaving] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState<string | null>(null);
  const [deletingKey, setDeletingKey] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError("");
    try {
      const list = await request<MaskedEnvVar[]>(
        `/projects/${projectId}/env`,
      );
      setVars(list);
    } catch (e) {
      setLoadError((e as Error).message || "Failed to load secrets");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    if (!loading && !loadError) {
      onCountChange(projectId, vars.length);
    }
  }, [projectId, vars.length, loading, loadError, onCountChange]);

  useEffect(() => {
    setDrafts([makeRow()]);
    setFormError("");
    setConfirmDelete(null);
    load();
  }, [projectId, load]);

  const existingKeys = useMemo(
    () => new Set(vars.map((v) => v.key)),
    [vars],
  );

  const duplicateKeys = useMemo(() => {
    const counts = new Map<string, number>();
    for (const row of drafts) {
      const k = row.key.trim();
      if (!k) continue;
      counts.set(k, (counts.get(k) ?? 0) + 1);
    }
    return new Set(
      Array.from(counts.entries())
        .filter(([, count]) => count > 1)
        .map(([k]) => k),
    );
  }, [drafts]);

  function updateRow(id: number, patch: Partial<DraftRow>) {
    setFormError("");
    setDrafts((prev) =>
      prev.map((row) => (row.id === id ? { ...row, ...patch } : row)),
    );
  }

  function removeRow(id: number) {
    setFormError("");
    setDrafts((prev) => (prev.length === 1 ? [makeRow()] : prev.filter((r) => r.id !== id)));
  }

  function editExistingKey(key: string) {
    setFormError("");
    setDrafts((prev) => {
      if (prev.some((r) => r.key.trim() === key)) return prev;
      const hasBlank = prev.length === 1 && !prev[0].key.trim() && !prev[0].value;
      return hasBlank ? [makeRow(key)] : [...prev, makeRow(key)];
    });
  }

  async function handleSave(e: FormEvent) {
    e.preventDefault();
    setFormError("");

    const payload = drafts
      .map((row) => ({ key: row.key.trim(), value: row.value }))
      .filter((row) => row.key !== "" || row.value !== "");

    if (!payload.length) {
      setFormError("Add at least one environment variable key and value.");
      return;
    }

    const seen = new Set<string>();
    for (const item of payload) {
      if (!item.key) {
        setFormError("Every row requires a variable key.");
        return;
      }
      if (item.key.length > 255 || !ENV_KEY_PATTERN.test(item.key)) {
        setFormError(
          `Invalid key "${item.key}". Start with a letter or underscore and use only letters, digits, or underscores.`,
        );
        return;
      }
      if (item.value.length > 8192) {
        setFormError(`Value for "${item.key}" exceeds 8192 characters.`);
        return;
      }
      if (seen.has(item.key)) {
        setFormError(`Duplicate key "${item.key}" in batch. Remove or rename the duplicate before saving.`);
        return;
      }
      seen.add(item.key);
    }

    setSaving(true);
    try {
      const updated = await request<MaskedEnvVar[]>(
        `/projects/${projectId}/env`,
        { vars: payload },
        "PUT",
      );
      setVars(updated);
      setDrafts([makeRow()]);
      notify(
        "success",
        payload.length === 1
          ? `Saved ${payload[0].key}`
          : `Saved ${payload.length} environment variables`,
        "Encrypted at rest. Redeploy to apply to running containers.",
      );
    } catch (err) {
      const msg = (err as Error).message;
      setFormError(msg);
      notify("error", "Failed to save environment variables", msg);
    } finally {
      setSaving(false);
    }
  }

  async function handleDelete(key: string) {
    setDeletingKey(key);
    try {
      await request<void>(
        `/projects/${projectId}/env/${encodeURIComponent(key)}`,
        undefined,
        "DELETE",
      );
      setVars((prev) => prev.filter((item) => item.key !== key));
      setConfirmDelete(null);
      notify(
        "success",
        `Deleted ${key}`,
        "Redeploy to remove this variable from the active container.",
      );
    } catch (err) {
      notify("error", `Failed to delete ${key}`, (err as Error).message);
    } finally {
      setDeletingKey(null);
    }
  }

  return (
    <div className="env-workspace">
      <div className="hint-banner">
        <Lock className="hint-icon" />
        <div className="hint-copy">
          <strong>Encrypted vault for {projectName}</strong>
          <span>
            Values are stored encrypted with AES-256-GCM and never returned in
            plaintext. Changes take effect on the next redeploy.
          </span>
        </div>
        <button
          type="button"
          className="btn-secondary shrink-0"
          disabled={deployBusy}
          onClick={onRedeploy}
        >
          <Rocket />
          <span>Redeploy to Apply</span>
        </button>
      </div>

      <section className="panel env-panel">
        <div className="bar">
          <KeyRound className="accent" />
          <h2>Stored secrets</h2>
          <code className="chip-mono">{vars.length}</code>
        </div>

        <div className="env-list">
          {loading ? (
            <div className="env-skeletons">
              {[0, 1, 2].map((i) => (
                <div key={i} className="skeleton sk-env" />
              ))}
            </div>
          ) : loadError ? (
            <div className="env-state error">
              <AlertTriangle />
              <span>{loadError}</span>
              <button type="button" className="btn-secondary" onClick={load}>
                Retry
              </button>
            </div>
          ) : !vars.length ? (
            <div className="env-state">
              <Lock />
              <div>
                <strong>No secrets configured yet</strong>
                <p>Add environment variables below to inject them securely at runtime.</p>
              </div>
            </div>
          ) : (
            <div className="env-table">
              {vars.map((item) => {
                const isConfirming = confirmDelete === item.key;
                const isDeleting = deletingKey === item.key;
                return (
                  <div key={item.key} className="env-row">
                    <div className="env-key-cell">
                      <code className="env-key">{item.key}</code>
                      <small>{formatUpdated(item.updatedAt)}</small>
                    </div>
                    <code className="env-mask" aria-label="Masked value">
                      {item.value || "••••••"}
                    </code>
                    <div className="env-actions">
                      {isConfirming ? (
                        <>
                          <span className="inline-confirm-label">Remove?</span>
                          <button
                            type="button"
                            className="btn-ghost-sm"
                            disabled={isDeleting}
                            onClick={() => setConfirmDelete(null)}
                          >
                            Cancel
                          </button>
                          <button
                            type="button"
                            className="btn-danger-sm"
                            disabled={isDeleting}
                            onClick={() => handleDelete(item.key)}
                          >
                            {isDeleting ? "Removing…" : "Confirm"}
                          </button>
                        </>
                      ) : (
                        <>
                          <button
                            type="button"
                            className="icon-btn"
                            title={`Rotate ${item.key}`}
                            aria-label={`Rotate ${item.key}`}
                            onClick={() => editExistingKey(item.key)}
                          >
                            <Pencil />
                          </button>
                          <button
                            type="button"
                            className="icon-btn icon-danger"
                            title={`Delete ${item.key}`}
                            aria-label={`Delete ${item.key}`}
                            onClick={() => setConfirmDelete(item.key)}
                          >
                            <Trash2 />
                          </button>
                        </>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </section>

      <section className="panel env-panel">
        <div className="bar">
          <Plus className="accent" />
          <h2>Add or update variables</h2>
          <button
            type="button"
            className="btn-ghost-sm ml-auto"
            disabled={saving || drafts.length >= 200}
            onClick={() => setDrafts((prev) => [...prev, makeRow()])}
          >
            <Plus />
            <span>Add row</span>
          </button>
        </div>

        <form className="env-form" onSubmit={handleSave} noValidate>
          <div className="env-draft-list">
            {drafts.map((row) => {
              const trimmed = row.key.trim();
              const isInvalidKey =
                trimmed.length > 0 && !ENV_KEY_PATTERN.test(trimmed);
              const isDuplicate = trimmed.length > 0 && duplicateKeys.has(trimmed);
              const willOverwrite =
                trimmed.length > 0 &&
                !isInvalidKey &&
                !isDuplicate &&
                existingKeys.has(trimmed);

              return (
                <div key={row.id} className="env-draft-group">
                  <div className="env-draft-row">
                    <input
                      type="text"
                      className={`mono-input ${isInvalidKey || isDuplicate ? "input-error" : ""}`}
                      aria-label="Environment variable key"
                      placeholder="DATABASE_URL"
                      value={row.key}
                      maxLength={255}
                      autoComplete="off"
                      spellCheck={false}
                      onChange={(e) =>
                        updateRow(row.id, { key: e.target.value })
                      }
                    />
                    <div className="secret-input-wrap">
                      <input
                        type={row.reveal ? "text" : "password"}
                        className="mono-input"
                        aria-label="Environment variable value"
                        placeholder="Enter secret value"
                        value={row.value}
                        maxLength={8192}
                        autoComplete="new-password"
                        spellCheck={false}
                        onChange={(e) =>
                          updateRow(row.id, { value: e.target.value })
                        }
                      />
                      <button
                        type="button"
                        className="icon-btn reveal-btn"
                        aria-label={row.reveal ? "Hide value" : "Show value"}
                        onClick={() =>
                          updateRow(row.id, { reveal: !row.reveal })
                        }
                      >
                        {row.reveal ? <EyeOff /> : <Eye />}
                      </button>
                    </div>
                    <button
                      type="button"
                      className="icon-btn"
                      title="Remove row"
                      aria-label="Remove row"
                      disabled={saving}
                      onClick={() => removeRow(row.id)}
                    >
                      <Trash2 />
                    </button>
                  </div>
                  {(isInvalidKey || isDuplicate || willOverwrite) && (
                    <div className="env-row-hint">
                      {isDuplicate ? (
                        <span className="hint-rose">
                          Duplicate key in this batch.
                        </span>
                      ) : isInvalidKey ? (
                        <span className="hint-rose">
                          Must match A–Z, 0–9, _ and start with a letter or _.
                        </span>
                      ) : (
                        <span className="hint-amber">
                          Existing secret will be overwritten on save.
                        </span>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>

          {formError && (
            <p className="inline-error" role="alert">
              <AlertTriangle />
              <span>{formError}</span>
            </p>
          )}

          <div className="env-form-footer">
            <span className="env-footnote">
              Up to 200 variables per save · Empty batch rows are ignored.
            </span>
            <button
              type="submit"
              className="primary"
              disabled={saving || duplicateKeys.size > 0}
            >
              <Save />
              <span>{saving ? "Encrypting & saving…" : "Save secrets"}</span>
            </button>
          </div>
        </form>
      </section>
    </div>
  );
}
