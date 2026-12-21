import React, { useCallback, useEffect, useState } from "react";
import { listen } from "@tauri-apps/api/event";
import {
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  Gamepad2,
  Loader2,
  Power,
  RefreshCw,
  Send,
  Zap,
} from "lucide-react";
import { api } from "../api/tauri";
import type { HubServiceSelection, RemoteHubStatus } from "../types/rustyzip";

interface RemoteHubCardProps {
  linkRunning: boolean;
  onLinkStatusChanged: () => Promise<void>;
  onNotify: (msg: string, isError?: boolean) => void;
}

const SELECTION_STORAGE_KEY = "rustyzip.hubSelection";

const DEFAULT_SELECTION: HubServiceSelection = {
  linkServer: true,
  tailscale: true,
  sunshine: true,
  rustdesk: true,
  mirror: true,
};

function loadSelection(): HubServiceSelection {
  try {
    const raw = localStorage.getItem(SELECTION_STORAGE_KEY);
    if (!raw) return DEFAULT_SELECTION;
    const parsed = JSON.parse(raw) as Partial<HubServiceSelection>;
    return {
      linkServer: parsed.linkServer ?? true,
      tailscale: parsed.tailscale ?? true,
      sunshine: parsed.sunshine ?? true,
      rustdesk: parsed.rustdesk ?? true,
      mirror: parsed.mirror ?? true,
    };
  } catch {
    return DEFAULT_SELECTION;
  }
}

export const RemoteHubCard: React.FC<RemoteHubCardProps> = ({
  linkRunning,
  onLinkStatusChanged,
  onNotify,
}) => {
  const [status, setStatus] = useState<RemoteHubStatus | null>(null);
  const [loading, setLoading] = useState(false);
  const [toggling, setToggling] = useState(false);
  const [selection, setSelection] = useState<HubServiceSelection>(loadSelection);
  const [copiedIp, setCopiedIp] = useState(false);

  // Collapsible Sunshine Controls
  const [showSunshine, setShowSunshine] = useState(false);
  const [pin, setPin] = useState("");
  const [deviceName, setDeviceName] = useState("");
  const [sunshineUser, setSunshineUser] = useState("admin");
  const [sunshinePass, setSunshinePass] = useState("");
  const [sunshineBusy, setSunshineBusy] = useState<"pin" | "gpu" | null>(null);
  const [sunshineFeedback, setSunshineFeedback] = useState<{
    text: string;
    isError: boolean;
  } | null>(null);

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const next = await api.getRemoteHubStatus();
      setStatus(next);
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setLoading(false);
    }
  }, [onNotify]);

  useEffect(() => {
    void refresh();
  }, [refresh, linkRunning]);

  useEffect(() => {
    const unlistenHub = listen("hub-status-changed", () => {
      void refresh();
    });
    return () => {
      void unlistenHub.then((u) => u());
    };
  }, [refresh]);

  const updateSelection = (key: keyof HubServiceSelection) => {
    setSelection((prev) => {
      const next = { ...prev, [key]: !prev[key] };
      try {
        localStorage.setItem(SELECTION_STORAGE_KEY, JSON.stringify(next));
      } catch {
        // ignore storage errors
      }
      return next;
    });
  };

  const effectiveLinkOn = status?.linkServerRunning ?? linkRunning;

  const isHubActive = Boolean(
    (selection.linkServer && effectiveLinkOn) ||
      (selection.tailscale && status?.tailscaleConnected) ||
      (selection.sunshine && status?.sunshineRunning) ||
      (selection.rustdesk && status?.rustdeskRunning)
  );

  const handleToggleHub = async () => {
    const targetEnabled = !isHubActive;
    setToggling(true);
    try {
      const next = await api.setRemoteHubEnabled(targetEnabled, selection);
      setStatus(next);
      await onLinkStatusChanged();
      onNotify(
        targetEnabled
          ? "Remote Hub enabled for selected services."
          : "Remote Hub turned off for selected services."
      );
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
      await refresh();
      await onLinkStatusChanged();
    } finally {
      setToggling(false);
    }
  };

  const handleCopyTailscaleIp = async () => {
    if (!status?.tailscaleIp) return;
    try {
      await navigator.clipboard.writeText(status.tailscaleIp);
      setCopiedIp(true);
      setTimeout(() => setCopiedIp(false), 1500);
    } catch {
      onNotify("Failed to copy Tailscale IP", true);
    }
  };

  const handleSendPin = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmedPin = pin.trim();
    if (trimmedPin.length !== 4) {
      setSunshineFeedback({
        text: "Enter the 4-digit PIN displayed in Moonlight.",
        isError: true,
      });
      return;
    }
    setSunshineBusy("pin");
    setSunshineFeedback(null);
    try {
      const msg = await api.sunshinePairPin(
        trimmedPin,
        deviceName.trim() || "Moonlight",
        sunshineUser.trim() || "admin",
        sunshinePass
      );
      setSunshineFeedback({ text: msg, isError: false });
      setPin("");
      onNotify(msg);
    } catch (err) {
      const text = err instanceof Error ? err.message : String(err);
      setSunshineFeedback({ text, isError: true });
      onNotify(text, true);
    } finally {
      setSunshineBusy(null);
    }
  };

  const handleOptimizeGpu = async () => {
    setSunshineBusy("gpu");
    setSunshineFeedback(null);
    try {
      const msg = await api.sunshineOptimizeGpu(
        sunshineUser.trim() || "admin",
        sunshinePass
      );
      setSunshineFeedback({ text: msg, isError: false });
      onNotify(msg);
      setTimeout(() => void refresh(), 2000);
    } catch (err) {
      const text = err instanceof Error ? err.message : String(err);
      setSunshineFeedback({ text, isError: true });
      onNotify(text, true);
    } finally {
      setSunshineBusy(null);
    }
  };

  const pillDot = (installed: boolean, running: boolean) =>
    running
      ? "bg-emerald-400"
      : installed
      ? "bg-amber-400"
      : "bg-[#5E6676]";

  const pillClass = (installed: boolean, running: boolean) =>
    running
      ? "bg-emerald-500/12 border-emerald-500/30 text-emerald-300"
      : installed
      ? "bg-[#151619] border-[#2A2D36] text-[#D1D5DB]"
      : "bg-[#151619]/60 border-[#2A2D36]/70 text-[#7C8494]";

  return (
    <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden">
      {/* Master Switch Bar */}
      <div className="p-4 flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2.5">
            <button
              type="button"
              disabled={toggling}
              onClick={() => void handleToggleHub()}
              className={`px-3.5 py-2 rounded-xl text-[12px] font-semibold flex items-center gap-2 cursor-pointer transition-all disabled:opacity-60 border ${
                isHubActive
                  ? "bg-emerald-500/15 hover:bg-emerald-500/25 border-emerald-500/35 text-emerald-300"
                  : "bg-[var(--accent)] hover:bg-[var(--accent-hover)] border-transparent text-[#151619]"
              }`}
            >
              {toggling ? (
                <Loader2 className="w-3.5 h-3.5 animate-spin" />
              ) : (
                <Power className="w-3.5 h-3.5" />
              )}
              {toggling
                ? isHubActive
                  ? "Stopping Hub..."
                  : "Starting Hub..."
                : isHubActive
                ? "Remote Hub: ON"
                : "Remote Hub: OFF"}
            </button>

            <button
              type="button"
              disabled={loading}
              onClick={() => void refresh()}
              title="Refresh service status"
              className="p-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#9CA3AF] hover:text-white cursor-pointer"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loading ? "animate-spin" : ""}`} />
            </button>

            {/* Live Colored Status Pills */}
            <div className="flex flex-wrap items-center gap-1.5">
              <span
                className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 ${pillClass(
                  true,
                  effectiveLinkOn
                )}`}
              >
                <span className={`w-1.5 h-1.5 rounded-full ${pillDot(true, effectiveLinkOn)}`} />
                Link
              </span>

              {status?.tailscaleConnected && status.tailscaleIp ? (
                <button
                  type="button"
                  onClick={() => void handleCopyTailscaleIp()}
                  title="Copy Tailscale IP"
                  className="px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 cursor-pointer bg-emerald-500/12 border-emerald-500/30 text-emerald-300 hover:border-emerald-400/60 font-mono"
                >
                  <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
                  Tailscale {status.tailscaleIp}
                  {copiedIp ? (
                    <Check className="w-3 h-3" />
                  ) : (
                    <Copy className="w-3 h-3 opacity-70" />
                  )}
                </button>
              ) : (
                <span
                  className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 ${pillClass(
                    Boolean(status?.tailscaleInstalled),
                    false
                  )}`}
                >
                  <span
                    className={`w-1.5 h-1.5 rounded-full ${pillDot(
                      Boolean(status?.tailscaleInstalled),
                      false
                    )}`}
                  />
                  Tailscale
                </span>
              )}

              <span
                className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 ${pillClass(
                  Boolean(status?.sunshineInstalled),
                  Boolean(status?.sunshineRunning)
                )}`}
              >
                <span
                  className={`w-1.5 h-1.5 rounded-full ${pillDot(
                    Boolean(status?.sunshineInstalled),
                    Boolean(status?.sunshineRunning)
                  )}`}
                />
                Sunshine
              </span>

              <span
                className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 ${pillClass(
                  Boolean(status?.rustdeskInstalled),
                  Boolean(status?.rustdeskRunning)
                )}`}
              >
                <span
                  className={`w-1.5 h-1.5 rounded-full ${pillDot(
                    Boolean(status?.rustdeskInstalled),
                    Boolean(status?.rustdeskRunning)
                  )}`}
                />
                RustDesk
              </span>
            </div>
          </div>

          <button
            type="button"
            onClick={() => setShowSunshine((v) => !v)}
            className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
          >
            <Gamepad2 className="w-3.5 h-3.5 text-amber-400" />
            Sunshine Controls
            {showSunshine ? (
              <ChevronUp className="w-3.5 h-3.5 text-[#8B93A4]" />
            ) : (
              <ChevronDown className="w-3.5 h-3.5 text-[#8B93A4]" />
            )}
          </button>
        </div>

        {/* Compact Checkboxes for Master Switch Membership */}
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5 pt-2 border-t border-[#2A2D36] text-[11px] text-[#9CA3AF]">
          <span className="uppercase tracking-wider font-semibold text-[#7C8494]">
            Follow Switch:
          </span>
          {(
            [
              { key: "linkServer", label: "Link Server" },
              { key: "tailscale", label: "Tailscale" },
              { key: "sunshine", label: "Sunshine" },
              { key: "rustdesk", label: "RustDesk" },
              { key: "mirror", label: "Stop Mirror on OFF" },
            ] as const
          ).map((item) => (
            <label
              key={item.key}
              className="flex items-center gap-1.5 cursor-pointer hover:text-[#E5E7EB]"
            >
              <input
                type="checkbox"
                checked={selection[item.key]}
                onChange={() => updateSelection(item.key)}
                className="accent-[var(--accent)] w-3.5 h-3.5 cursor-pointer"
              />
              <span>{item.label}</span>
            </label>
          ))}
        </div>
      </div>

      {/* Collapsible Sunshine Controls Panel */}
      {showSunshine && (
        <form
          onSubmit={handleSendPin}
          className="px-4 py-3.5 bg-[#151619]/75 border-t border-[#2A2D36] space-y-3"
        >
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2.5">
            <div>
              <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                Moonlight 4-Digit PIN
              </label>
              <input
                type="text"
                inputMode="numeric"
                maxLength={4}
                value={pin}
                onChange={(e) => setPin(e.target.value.replace(/\D/g, "").slice(0, 4))}
                placeholder="1234"
                className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] font-mono tracking-[0.2em] text-[#F1F3F5] outline-none"
              />
            </div>

            <div>
              <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                Device Name
              </label>
              <input
                type="text"
                value={deviceName}
                onChange={(e) => setDeviceName(e.target.value)}
                placeholder="Phone (Moonlight)"
                className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
              />
            </div>

            <div>
              <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                Sunshine Username
              </label>
              <input
                type="text"
                value={sunshineUser}
                onChange={(e) => setSunshineUser(e.target.value)}
                placeholder="admin"
                className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
              />
            </div>

            <div>
              <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                Sunshine Password
              </label>
              <input
                type="password"
                value={sunshinePass}
                onChange={(e) => setSunshinePass(e.target.value)}
                placeholder="Password"
                className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
              />
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2">
            <p className="text-[11px] text-[#7C8494]">
              Connects to <span className="font-mono text-[#9CA3AF]">https://localhost:47990</span> · Credentials stay in memory only.
            </p>
            <div className="flex items-center gap-2">
              <button
                type="submit"
                disabled={sunshineBusy !== null || pin.trim().length !== 4}
                className="px-3.5 py-1.5 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-50 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
              >
                {sunshineBusy === "pin" ? (
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                ) : (
                  <Send className="w-3.5 h-3.5" />
                )}
                Send PIN
              </button>
              <button
                type="button"
                disabled={sunshineBusy !== null}
                onClick={() => void handleOptimizeGpu()}
                className="px-3.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] disabled:opacity-50 border border-[#2A2D36] text-[12px] font-semibold text-amber-300 flex items-center gap-1.5 cursor-pointer"
              >
                {sunshineBusy === "gpu" ? (
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                ) : (
                  <Zap className="w-3.5 h-3.5" />
                )}
                1-Click Optimize GPU
              </button>
            </div>
          </div>

          {sunshineFeedback && (
            <div
              className={`rounded-xl border px-3 py-2 text-[12px] ${
                sunshineFeedback.isError
                  ? "bg-red-500/10 border-red-500/30 text-red-300"
                  : "bg-emerald-500/10 border-emerald-500/30 text-emerald-300"
              }`}
            >
              {sunshineFeedback.text}
            </div>
          )}
        </form>
      )}
    </div>
  );
};
