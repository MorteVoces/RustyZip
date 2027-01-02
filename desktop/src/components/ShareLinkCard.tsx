import React, { useEffect, useRef, useState } from "react";
import { Check, Copy, Link2, Loader2, Lock, Plus, Square, X } from "lucide-react";
import { api, formatBytes, getBaseName, pickFiles } from "../api/tauri";
import type { ShareInfo, ShareStatus, ShareTunnelState } from "../types/rustyzip";

const LIFETIMES = [
  { secs: 3600, label: "1 hour" },
  { secs: 24 * 3600, label: "24 hours" },
  { secs: 7 * 24 * 3600, label: "7 days" },
] as const;

const SECONDARY_BUTTON =
  "px-3 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer disabled:opacity-50";
const PRIMARY_BUTTON =
  "px-3 py-1.5 rounded-lg bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 border border-[var(--accent)]/40 text-[var(--accent)] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer disabled:opacity-50";

export interface ShareLinkCardProps {
  status: ShareStatus | null;
  draft: string[];
  onChangeDraft: (paths: string[]) => void;
  onStatusChanged: (status: ShareStatus) => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

function timeLeft(expiresAtMs: number): string {
  const minutes = Math.ceil((expiresAtMs - Date.now()) / 60_000);
  if (minutes <= 0) return "Expired, finishing downloads";
  if (minutes <= 90) return `Ends in ${minutes} min`;
  const hours = Math.ceil(minutes / 60);
  return hours <= 48 ? `Ends in ${hours} hours` : `Ends in ${Math.ceil(hours / 24)} days`;
}

function shareTitle(share: ShareInfo): string {
  const [first, ...rest] = share.files;
  return rest.length > 0 ? `${first.name} + ${rest.length} more` : first.name;
}

function shareActivity(share: ShareInfo): string {
  if (share.activeDownloads > 0) {
    return `Downloading now, ${formatBytes(share.bytesSent)} sent`;
  }
  if (share.completedDownloads > 0) {
    return `Downloaded ${share.completedDownloads}×`;
  }
  return "Not downloaded yet";
}

const TunnelNotice: React.FC<{ tunnel: ShareTunnelState }> = ({ tunnel }) => {
  if (tunnel.status === "needsSetup") {
    return (
      <div
        role="status"
        className="p-3 rounded-lg bg-amber-500/10 border border-amber-500/30 flex items-center justify-between gap-3"
      >
        <p className="text-[12px] text-amber-200">
          One-time setup: allow Funnel for your Tailscale account. The link appears here once it is
          on.
        </p>
        <button
          type="button"
          onClick={() => void api.openExternalUrl(tunnel.url)}
          className={`${SECONDARY_BUTTON} shrink-0`}
        >
          Turn On Funnel
        </button>
      </div>
    );
  }
  if (tunnel.status === "error") {
    return (
      <div
        role="alert"
        className="p-3 rounded-lg bg-red-500/10 border border-red-500/30 text-[12px] text-red-300 whitespace-pre-wrap break-words"
      >
        {tunnel.message}
        {"\n"}Trying again in a few seconds. Check that Tailscale is connected.
      </div>
    );
  }
  return null;
};

export const ShareLinkCard: React.FC<ShareLinkCardProps> = ({
  status,
  draft,
  onChangeDraft,
  onStatusChanged,
  onNotify,
}) => {
  const [lifetime, setLifetime] = useState<number>(LIFETIMES[1].secs);
  const [password, setPassword] = useState("");
  const [creating, setCreating] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const cardRef = useRef<HTMLDivElement | null>(null);

  const shares = status?.shares ?? [];

  // Arriving from "Share via Link" in Files: bring the card into view.
  useEffect(() => {
    if (draft.length > 0) cardRef.current?.scrollIntoView({ block: "nearest" });
  }, [draft]);

  const handlePick = async () => {
    const picked = await pickFiles(true);
    if (picked.length > 0) onChangeDraft([...new Set([...draft, ...picked])]);
  };

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    setCreating(true);
    try {
      onStatusChanged(await api.createShare(draft, lifetime, password.trim() || null));
      onChangeDraft([]);
      setPassword("");
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setCreating(false);
    }
  };

  const handleStop = async (id: string) => {
    try {
      onStatusChanged(await api.stopShare(id));
      onNotify("Link stopped");
    } catch (err) {
      onNotify(String(err), true);
    }
  };

  const handleCopy = async (share: ShareInfo) => {
    if (!share.url) return;
    try {
      await navigator.clipboard.writeText(share.url);
      setCopiedId(share.id);
      setTimeout(() => setCopiedId(null), 1500);
    } catch {
      onNotify("Failed to copy to clipboard", true);
    }
  };

  return (
    <div
      ref={cardRef}
      className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 flex flex-col gap-3"
    >
      <div className="flex items-start justify-between gap-3">
        <div className="flex items-start gap-2 min-w-0">
          <Link2 className="w-4 h-4 mt-0.5 text-[var(--accent)] shrink-0" />
          <div>
            <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Share via Link</h3>
            <p className="text-[11px] text-[#8B93A4] mt-0.5">
              Anyone with the link downloads straight from this PC in a browser. Links end when
              RustyZip closes or the PC turns off.
            </p>
          </div>
        </div>
        <button type="button" onClick={() => void handlePick()} className={`${SECONDARY_BUTTON} shrink-0`}>
          <Plus className="w-3.5 h-3.5" />
          {draft.length > 0 ? "Add Files" : "Choose Files"}
        </button>
      </div>

      {draft.length > 0 && (
        <form
          onSubmit={(e) => void handleCreate(e)}
          className="p-3 rounded-xl bg-[#151619]/70 border border-[#2A2D36] flex flex-col gap-3"
        >
          <ul className="flex flex-wrap gap-1.5">
            {draft.map((path) => (
              <li
                key={path}
                title={path}
                className="pl-2.5 pr-1 py-1 rounded-lg bg-[#1E2026] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1 max-w-full"
              >
                <span className="truncate max-w-[280px]">{getBaseName(path)}</span>
                <button
                  type="button"
                  aria-label={`Remove ${getBaseName(path)}`}
                  onClick={() => onChangeDraft(draft.filter((p) => p !== path))}
                  className="p-1 rounded text-[#8B93A4] hover:text-white cursor-pointer"
                >
                  <X className="w-3 h-3" />
                </button>
              </li>
            ))}
          </ul>
          <div className="flex flex-wrap items-center gap-2">
            <div role="group" aria-label="Link lifetime" className="flex gap-1">
              {LIFETIMES.map((option) => (
                <button
                  key={option.secs}
                  type="button"
                  aria-pressed={lifetime === option.secs}
                  onClick={() => setLifetime(option.secs)}
                  className={lifetime === option.secs ? PRIMARY_BUTTON : SECONDARY_BUTTON}
                >
                  {option.label}
                </button>
              ))}
            </div>
            <input
              type="text"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              aria-label="Password (optional)"
              placeholder="Password (optional)"
              autoComplete="off"
              className="flex-1 min-w-[160px] px-3 py-1.5 rounded-lg bg-[#151619] border border-[#2A2D36] text-[12px] text-[#F1F3F5] placeholder:text-[#7C8494] focus:outline-none focus:border-[var(--accent)]"
            />
            <button type="submit" disabled={creating} className={PRIMARY_BUTTON}>
              {creating && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
              Create Link
            </button>
          </div>
        </form>
      )}

      {shares.length > 0 && status && <TunnelNotice tunnel={status.tunnel} />}

      {shares.map((share) => (
        <div
          key={share.id}
          className="p-3 rounded-xl bg-[#151619]/70 border border-[#2A2D36] flex items-center justify-between gap-3"
        >
          <div className="min-w-0">
            <div
              title={share.files.map((f) => f.name).join("\n")}
              className="text-[13px] font-semibold text-[#F1F3F5] flex items-center gap-1.5"
            >
              <span className="truncate">{shareTitle(share)}</span>
              {share.hasPassword && (
                <Lock aria-label="Password protected" className="w-3 h-3 text-[#8B93A4] shrink-0" />
              )}
            </div>
            <div className="text-[11px] text-[#8B93A4] tabular-nums">
              {formatBytes(share.files.reduce((sum, f) => sum + f.size, 0))} ·{" "}
              {timeLeft(share.expiresAtMs)} · {shareActivity(share)}
            </div>
            <div className="text-[11px] text-[#9CA3AF] font-mono truncate mt-0.5">
              {share.url ??
                (status?.tunnel.status === "starting" ? "Getting the link ready…" : "Link not ready")}
            </div>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              disabled={!share.url}
              onClick={() => void handleCopy(share)}
              className={PRIMARY_BUTTON}
            >
              {copiedId === share.id ? (
                <Check className="w-3.5 h-3.5" />
              ) : (
                <Copy className="w-3.5 h-3.5" />
              )}
              {copiedId === share.id ? "Copied" : "Copy Link"}
            </button>
            <button type="button" onClick={() => void handleStop(share.id)} className={SECONDARY_BUTTON}>
              <Square className="w-3 h-3" />
              Stop
            </button>
          </div>
        </div>
      ))}
    </div>
  );
};
