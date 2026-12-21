import React, { useCallback, useEffect, useState } from "react";
import {
  CheckCircle2,
  Download,
  ExternalLink,
  Gamepad2,
  Globe,
  Monitor,
  Play,
  Puzzle,
  RefreshCw,
  Smartphone,
  Trash2,
} from "lucide-react";
import { api, formatBytes, type AddonInfo } from "../api/tauri";

interface AddonsSectionProps {
  compact?: boolean;
  embedded?: boolean;
  onNotify?: (text: string, isError?: boolean) => void;
  onCountChange?: (installed: number, total: number) => void;
}

export const AddonsSection: React.FC<AddonsSectionProps> = ({
  compact = false,
  embedded = false,
  onNotify,
  onCountChange,
}) => {
  const [addons, setAddons] = useState<AddonInfo[]>([]);
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [progress, setProgress] = useState<{
    id: string;
    current: number;
    total: number;
    message: string;
  } | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const list = await api.listAddons();
      setAddons(list);
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  useEffect(() => {
    if (onCountChange && !loading) {
      const installedCount = addons.filter((a) => a.installed).length;
      onCountChange(installedCount, addons.length);
    }
  }, [addons, loading, onCountChange]);

  const visibleAddons = compact ? addons.filter((a) => a.id !== "scrcpy") : addons;

  const iconFor = (id: string) => {
    switch (id) {
      case "scrcpy":
        return <Smartphone className="w-4 h-4 text-[var(--accent)]" />;
      case "deskflow":
        return <Monitor className="w-4 h-4 text-sky-400" />;
      case "sunshine":
        return <Gamepad2 className="w-4 h-4 text-amber-400" />;
      case "tailscale":
        return <Globe className="w-4 h-4 text-sky-400" />;
      default:
        return <Monitor className="w-4 h-4 text-emerald-400" />;
    }
  };

  const handleInstall = async (addon: AddonInfo) => {
    setBusyId(addon.id);
    setErrorMsg(null);
    setProgress({ id: addon.id, current: 0, total: 0, message: "Fetching latest release..." });
    try {
      const updated = await api.installAddon(addon.id, (p) => {
        setProgress({ id: addon.id, current: p.current, total: p.total, message: p.message });
      });
      setAddons((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
      const msg = updated.installed
        ? `${addon.name} is ready.`
        : `${addon.name} installer launched — click Refresh once finished.`;
      onNotify?.(msg);
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setErrorMsg(`${addon.name}: ${msg}`);
      onNotify?.(msg, true);
    } finally {
      setBusyId(null);
      setProgress(null);
    }
  };

  const handleLaunch = async (addon: AddonInfo) => {
    try {
      await api.launchAddon(addon.id);
      if (addon.id === "sunshine") {
        onNotify?.(`${addon.name} started — opening Web UI (https://localhost:47990).`);
      }
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setErrorMsg(msg);
      onNotify?.(msg, true);
    }
  };

  const handleUninstall = async (addon: AddonInfo) => {
    setBusyId(addon.id);
    setErrorMsg(null);
    try {
      const updated = await api.uninstallAddon(addon.id);
      setAddons((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
      onNotify?.(`${addon.name} removed.`);
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      onNotify?.(msg);
      await refresh();
    } finally {
      setBusyId(null);
    }
  };

  const innerContent = (
    <>
      {embedded ? (
        <div className="flex items-center justify-between gap-2">
          <p className="text-[12px] text-[#8B93A4]">
            Download optional open-source add-ons from official GitHub Releases — resumable &amp; zero installer bloat.
          </p>
          <button
            type="button"
            disabled={loading}
            onClick={() => void refresh()}
            className="px-2.5 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[11px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer shrink-0 transition-colors duration-150"
          >
            <RefreshCw className={`w-3 h-3 ${loading ? "animate-spin" : ""}`} />
            Refresh
          </button>
        </div>
      ) : (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="space-y-0.5">
            <div className="flex items-center gap-2">
              <Puzzle className="w-4 h-4 text-[var(--accent)]" />
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                {compact ? "Multi-Device & Remote PC Add-ons" : "Add-ons & Remote Extensions"}
              </h3>
            </div>
            <p className="text-[12px] text-[#8B93A4]">
              {compact
                ? "Optional open-source tools downloaded on demand (resumable) to keep RustyZip lightweight."
                : "Download optional open-source add-ons from official GitHub Releases — resumable & zero installer bloat."}
            </p>
          </div>
          <button
            type="button"
            disabled={loading}
            onClick={() => void refresh()}
            className="px-2.5 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[11px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer transition-colors duration-150"
          >
            <RefreshCw className={`w-3 h-3 ${loading ? "animate-spin" : ""}`} />
            Refresh
          </button>
        </div>
      )}

      {errorMsg && (
        <div className="rounded-lg bg-red-500/10 border border-red-500/30 px-3 py-2 text-[12px] text-red-300">
          {errorMsg}
        </div>
      )}

      <div
        className={
          compact
            ? "grid grid-cols-1 md:grid-cols-2 xl:grid-cols-4 gap-2.5"
            : "space-y-2.5"
        }
      >
        {visibleAddons.map((addon) => {
          const isBusy = busyId === addon.id;
          const prog = progress?.id === addon.id ? progress : null;
          const pct =
            prog && prog.total > 0
              ? Math.min(100, Math.round((prog.current / prog.total) * 100))
              : null;

          return (
            <div
              key={addon.id}
              className="rounded-xl bg-[#151619] border border-[#2A2D36] p-3 flex flex-col justify-between gap-2.5"
            >
              <div className="space-y-1">
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2 min-w-0">
                    {iconFor(addon.id)}
                    <span className="text-[13px] font-semibold text-[#F1F3F5] truncate">
                      {addon.name}
                    </span>
                    <span className="text-[10px] px-1.5 py-0.5 rounded bg-[#1E2026] border border-[#2A2D36] text-[#9CA3AF] shrink-0">
                      {addon.direction}
                    </span>
                  </div>
                  {addon.installed && (
                    <span className="text-[10px] px-1.5 py-0.5 rounded-full bg-emerald-500/15 text-emerald-400 flex items-center gap-1 shrink-0">
                      <CheckCircle2 className="w-3 h-3" />
                      Installed
                    </span>
                  )}
                </div>
                <p className="text-[11px] text-[#8B93A4] leading-relaxed">{addon.description}</p>
                {addon.warning && (
                  <p className="text-[10.5px] text-amber-300 bg-amber-500/10 border border-amber-500/25 rounded-lg px-2 py-1 leading-snug">
                    {addon.warning}
                  </p>
                )}
              </div>

              {prog && (
                <div className="space-y-1">
                  <div className="w-full h-1.5 rounded-full bg-[#2A2D36] overflow-hidden">
                    <div
                      className="h-full bg-[var(--accent)] transition-all duration-150"
                      style={{ width: pct !== null ? `${pct}%` : "40%" }}
                    />
                  </div>
                  <div className="text-[10px] text-[#9CA3AF] tabular-nums">
                    {pct !== null
                      ? `${prog.message} ${pct}% (${formatBytes(prog.current)})`
                      : prog.message}
                  </div>
                </div>
              )}

              <div className="flex items-center justify-between gap-1.5 pt-0.5">
                <div className="flex items-center gap-1.5">
                  {addon.installed ? (
                    <>
                      <button
                        type="button"
                        disabled={isBusy}
                        onClick={() => void handleLaunch(addon)}
                        className="px-2.5 py-1.5 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
                      >
                        <Play className="w-3 h-3" />
                        {addon.id === "sunshine" ? "Open UI" : "Open"}
                      </button>
                      {!compact && (
                        <button
                          type="button"
                          disabled={isBusy}
                          onClick={() => void handleUninstall(addon)}
                          title="Remove add-on"
                          className="p-1.5 rounded-lg bg-[#1E2026] hover:bg-red-500/15 border border-[#2A2D36] text-[#9CA3AF] hover:text-red-400 cursor-pointer"
                        >
                          <Trash2 className="w-3 h-3" />
                        </button>
                      )}
                    </>
                  ) : (
                    <button
                      type="button"
                      disabled={busyId !== null}
                      onClick={() => void handleInstall(addon)}
                      className="px-2.5 py-1.5 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-55 text-[#151619] text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
                    >
                      <Download className="w-3 h-3" />
                      {isBusy ? "Installing..." : "Download"}
                    </button>
                  )}
                </div>

                <button
                  type="button"
                  onClick={() => void api.openExternalUrl(addon.repoUrl)}
                  title={`${addon.license} · Open on GitHub`}
                  className="text-[10px] text-[#7C8494] hover:text-[#D1D5DB] flex items-center gap-1 cursor-pointer"
                >
                  {!compact && <span>{addon.license}</span>}
                  <ExternalLink className="w-3 h-3" />
                </button>
              </div>
            </div>
          );
        })}
      </div>
    </>
  );

  if (embedded) {
    return <div className="space-y-3">{innerContent}</div>;
  }

  return (
    <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
      {innerContent}
    </div>
  );
};
