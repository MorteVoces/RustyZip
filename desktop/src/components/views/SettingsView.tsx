import React, { useEffect, useState } from "react";
import {
  Check,
  Download,
  ExternalLink,
  FileText,
  Laptop,
  MousePointerClick,
  Palette,
  Power,
  RefreshCw,
  Sliders,
  Trash2,
  Wifi,
} from "lucide-react";
import {
  api,
  checkGitHubUpdates,
  formatBytes,
  GITHUB_RELEASES_URL,
  type GitHubUpdateInfo,
} from "../../api/tauri";
import { AddonsSection } from "../AddonsSection";
import type { DesktopSettings, LinkConfig } from "../../types/rustyzip";

interface SettingsViewProps {
  settings: DesktopSettings;
  linkConfig: LinkConfig | null;
  contextMenuEnabled: boolean;
  onSaveSettings: (next: DesktopSettings) => Promise<void>;
  onUpdateLinkConfig: (next: LinkConfig) => Promise<void>;
  onToggleContextMenu: (enabled: boolean) => Promise<void>;
  onNotify?: (msg: string, isError?: boolean) => void;
}

const ACCENTS: Array<{
  id: DesktopSettings["accent"];
  label: string;
  swatch: string;
}> = [
  { id: "copper", label: "Rusty Copper", swatch: "#E07A5F" },
  { id: "amber", label: "Warm Amber", swatch: "#E59A45" },
  { id: "teal", label: "Steel Cyan", swatch: "#38BDF8" },
  { id: "emerald", label: "Emerald", swatch: "#34D399" },
];

export const SettingsView: React.FC<SettingsViewProps> = ({
  settings,
  linkConfig,
  contextMenuEnabled,
  onSaveSettings,
  onUpdateLinkConfig,
  onToggleContextMenu,
  onNotify,
}) => {
  const [deviceName, setDeviceName] = useState(linkConfig?.deviceName ?? "RustyZip PC");
  const [busyMenu, setBusyMenu] = useState(false);
  const [startWithWindows, setStartWithWindows] = useState(settings.startWithWindows);
  const [busyStartup, setBusyStartup] = useState(false);
  const [appVersion, setAppVersion] = useState("2.0.0");
  const [checkingUpdate, setCheckingUpdate] = useState(false);
  const [downloadingUpdate, setDownloadingUpdate] = useState(false);
  const [downloadProgress, setDownloadProgress] = useState<{
    current: number;
    total: number;
    message: string;
  } | null>(null);
  const [updateInfo, setUpdateInfo] = useState<GitHubUpdateInfo | null>(null);
  const [updateError, setUpdateError] = useState<string | null>(null);
  const [showChangelog, setShowChangelog] = useState(false);
  const [changelogText, setChangelogText] = useState<string>("");
  const [cacheInfo, setCacheInfo] = useState<{ fileCount: number; totalBytes: number }>({
    fileCount: 0,
    totalBytes: 0,
  });
  const [clearingCache, setClearingCache] = useState(false);

  useEffect(() => {
    void api.getAppVersion().then(setAppVersion).catch(() => {});
    void api.getIncompleteCacheInfo().then(setCacheInfo).catch(() => {});
    void api.getStartWithWindows().then(setStartWithWindows).catch(() => {});
  }, []);

  const handleCheckUpdate = async () => {
    setCheckingUpdate(true);
    setUpdateError(null);
    try {
      const info = await checkGitHubUpdates(appVersion);
      setUpdateInfo(info);
    } catch (e) {
      setUpdateError(e instanceof Error ? e.message : String(e));
    } finally {
      setCheckingUpdate(false);
    }
  };

  const handleDownloadAndInstall = async () => {
    if (!updateInfo?.installerUrl || !updateInfo.installerName) {
      await api.openExternalUrl(updateInfo?.releaseUrl ?? GITHUB_RELEASES_URL);
      return;
    }
    setDownloadingUpdate(true);
    setDownloadProgress({
      current: 0,
      total: updateInfo.installerSize || 0,
      message: "Downloading update...",
    });
    setUpdateError(null);
    try {
      await api.downloadAndRunInstaller(
        updateInfo.installerUrl,
        updateInfo.installerName,
        updateInfo.installerSize,
        (p) => setDownloadProgress({ current: p.current, total: p.total, message: p.message })
      );
    } catch (e) {
      setUpdateError(e instanceof Error ? e.message : String(e));
    } finally {
      setDownloadingUpdate(false);
    }
  };

  const handleToggleChangelog = async () => {
    if (!showChangelog && !changelogText) {
      try {
        const md = await api.getChangelog();
        setChangelogText(md);
      } catch {
        setChangelogText("Changelog unavailable.");
      }
    }
    setShowChangelog((v) => !v);
  };

  const handleApplyDeviceName = async () => {
    if (!linkConfig || !deviceName.trim()) return;
    await onUpdateLinkConfig({
      ...linkConfig,
      deviceName: deviceName.trim(),
    });
  };

  return (
    <div className="max-w-3xl space-y-4">
      {/* Theme Accent */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Palette className="w-4 h-4 text-[var(--accent)]" />
          <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Theme &amp; Accent</h3>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
          {ACCENTS.map((a) => {
            const active = settings.accent === a.id;
            return (
              <button
                key={a.id}
                type="button"
                onClick={() => void onSaveSettings({ ...settings, accent: a.id })}
                className={`p-3 rounded-xl border flex items-center justify-between cursor-pointer transition-all ${
                  active
                    ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                    : "bg-[#151619] border-[#2A2D36] hover:border-[#3A3F4D]"
                }`}
              >
                <span className="flex items-center gap-2 text-[12px] font-medium text-[#E5E7EB]">
                  <span
                    className="w-3.5 h-3.5 rounded-full"
                    style={{ backgroundColor: a.swatch }}
                  />
                  {a.label}
                </span>
                {active && <Check className="w-3.5 h-3.5 text-[var(--accent)]" />}
              </button>
            );
          })}
        </div>
      </div>

      {/* Compression Defaults */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Sliders className="w-4 h-4 text-[var(--accent)]" />
          <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Compression Defaults</h3>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Default Archive Format
            </label>
            <select
              value={settings.defaultFormat}
              onChange={(e) =>
                void onSaveSettings({ ...settings, defaultFormat: e.target.value })
              }
              className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
            >
              <option value="rzx">.rzx (Zstd + Dedup + Recovery)</option>
              <option value="zip">.zip (Universal Compatibility)</option>
              <option value="7z">.7z (LZMA2 High Ratio)</option>
              <option value="tar.zst">.tar.zst (Fast Streaming TAR)</option>
            </select>
          </div>

          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Default Compression Mode
            </label>
            <select
              value={settings.defaultMode}
              onChange={(e) =>
                void onSaveSettings({
                  ...settings,
                  defaultMode: Number(e.target.value),
                })
              }
              className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
            >
              <option value={0}>Store (Zero recompression)</option>
              <option value={1}>Smart Lossless (Skip media)</option>
              <option value={2}>Balanced</option>
              <option value={3}>Max Compression</option>
            </select>
          </div>
        </div>
      </div>

      {/* Windows Explorer Right-Click Context Menu */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 flex items-center justify-between gap-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <MousePointerClick className="w-4 h-4 text-[var(--accent)]" />
            <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
              Windows Explorer Right-Click Context Menu
            </h3>
          </div>
          <p className="text-[12px] text-[#8B93A4]">
            Adds <span className="text-[#D1D5DB]">Compress with RustyZip</span>,{" "}
            <span className="text-[#D1D5DB]">Extract with RustyZip</span>, and{" "}
            <span className="text-[#D1D5DB]">Send to Phone (RustyZip)</span> to HKCU registry without requiring UAC admin prompts.
          </p>
        </div>

        <button
          type="button"
          disabled={busyMenu}
          onClick={async () => {
            setBusyMenu(true);
            try {
              await onToggleContextMenu(!contextMenuEnabled);
            } finally {
              setBusyMenu(false);
            }
          }}
          className={`px-4 py-2 rounded-xl text-[12px] font-semibold shrink-0 cursor-pointer transition-colors ${
            contextMenuEnabled
              ? "bg-emerald-500/15 text-emerald-400 border border-emerald-500/30 hover:bg-red-500/15 hover:text-red-300 hover:border-red-500/30"
              : "bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619]"
          }`}
        >
          {contextMenuEnabled ? "Installed (Click to Remove)" : "Install Context Menu"}
        </button>
      </div>

      {/* System Tray & Windows Startup */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Power className="w-4 h-4 text-[var(--accent)]" />
          <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
            System Tray &amp; Startup
          </h3>
        </div>

        <label className="flex items-center justify-between gap-4 cursor-pointer">
          <div>
            <div className="text-[13px] font-medium text-[#F1F3F5]">
              Minimize to System Tray
            </div>
            <p className="text-[12px] text-[#8B93A4]">
              Closing the window hides RustyZip to the tray so Phone Link &amp; Remote Hub stay active.
            </p>
          </div>
          <input
            type="checkbox"
            checked={settings.minimizeToTray}
            onChange={(e) =>
              void onSaveSettings({
                ...settings,
                minimizeToTray: e.target.checked,
              })
            }
            className="accent-[var(--accent)] w-4.5 h-4.5 cursor-pointer shrink-0"
          />
        </label>

        <label className="pt-3 border-t border-[#2A2D36] flex items-center justify-between gap-4 cursor-pointer">
          <div>
            <div className="text-[13px] font-medium text-[#F1F3F5]">
              Start RustyZip with Windows
            </div>
            <p className="text-[12px] text-[#8B93A4]">
              Launches minimized in the system tray at login via HKCU Run (zero UAC prompts).
            </p>
          </div>
          <input
            type="checkbox"
            disabled={busyStartup}
            checked={startWithWindows}
            onChange={async (e) => {
              const target = e.target.checked;
              setBusyStartup(true);
              try {
                const actual = await api.setStartWithWindows(target);
                setStartWithWindows(actual);
                await onSaveSettings({
                  ...settings,
                  startWithWindows: actual,
                });
              } catch (err) {
                onNotify?.(err instanceof Error ? err.message : String(err), true);
              } finally {
                setBusyStartup(false);
              }
            }}
            className="accent-[var(--accent)] w-4.5 h-4.5 cursor-pointer shrink-0"
          />
        </label>
      </div>

      {/* Link Server Startup */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center justify-between gap-4">
          <div className="flex items-center gap-2">
            <Wifi className="w-4 h-4 text-[var(--accent)]" />
            <div>
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                Auto-Start Phone Link Server on Launch
              </h3>
              <p className="text-[12px] text-[#8B93A4]">
                Keep encrypted LAN &amp; USB discovery ready whenever RustyZip opens.
              </p>
            </div>
          </div>
          <input
            type="checkbox"
            checked={settings.autoStartLink}
            onChange={(e) =>
              void onSaveSettings({
                ...settings,
                autoStartLink: e.target.checked,
              })
            }
            className="accent-[var(--accent)] w-4.5 h-4.5 cursor-pointer"
          />
        </div>

        {linkConfig && (
          <div className="pt-2 border-t border-[#2A2D36] flex items-center gap-2">
            <Laptop className="w-4 h-4 text-[#7C8494]" />
            <input
              type="text"
              value={deviceName}
              onChange={(e) => setDeviceName(e.target.value)}
              placeholder="PC Display Name"
              className="flex-1 bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
            />
            <button
              type="button"
              onClick={() => void handleApplyDeviceName()}
              className="px-3.5 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer"
            >
              Save Name
            </button>
          </div>
        )}

        <div className="pt-3 border-t border-[#2A2D36] flex flex-wrap items-center justify-between gap-2">
          <div className="space-y-0.5">
            <div className="text-[13px] font-medium text-[#F1F3F5]">
              Incomplete Transfer &amp; Update Cache
            </div>
            <p className="text-[11px] text-[#8B93A4] tabular-nums">
              {cacheInfo.fileCount === 0
                ? "No leftover partial files."
                : `${cacheInfo.fileCount} partial file(s) · ${formatBytes(cacheInfo.totalBytes)} (kept for resume)`}
            </p>
          </div>
          <button
            type="button"
            disabled={clearingCache || cacheInfo.fileCount === 0}
            onClick={async () => {
              setClearingCache(true);
              try {
                const updated = await api.clearIncompleteCache();
                setCacheInfo(updated);
              } finally {
                setClearingCache(false);
              }
            }}
            className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] disabled:opacity-45 border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
          >
            <Trash2 className="w-3.5 h-3.5" />
            {clearingCache ? "Clearing..." : "Clear Cache"}
          </button>
        </div>
      </div>

      {/* Add-ons & Remote Extensions */}
      <AddonsSection />

      {/* Updates & Changelog (GitHub Releases) */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-0.5">
            <div className="flex items-center gap-2">
              <RefreshCw className="w-4 h-4 text-[var(--accent)]" />
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                Updates &amp; Changelog
              </h3>
              <span className="px-2 py-0.5 rounded-full bg-[#151619] border border-[#2A2D36] text-[11px] font-mono text-[#9CA3AF]">
                v{appVersion}
              </span>
            </div>
            <p className="text-[12px] text-[#8B93A4]">
              Check GitHub Releases directly for new RustyZip Desktop &amp; Android versions.
            </p>
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={checkingUpdate}
              onClick={() => void handleCheckUpdate()}
              className="px-3.5 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-60 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer transition-colors"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${checkingUpdate ? "animate-spin" : ""}`} />
              {checkingUpdate ? "Checking..." : "Check for Updates"}
            </button>
            <button
              type="button"
              onClick={() => void api.openExternalUrl(GITHUB_RELEASES_URL)}
              className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
            >
              <ExternalLink className="w-3.5 h-3.5" />
              GitHub Releases
            </button>
            <button
              type="button"
              onClick={() => void handleToggleChangelog()}
              className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
            >
              <FileText className="w-3.5 h-3.5" />
              {showChangelog ? "Hide Changelog" : "Changelog"}
            </button>
          </div>
        </div>

        {updateError && (
          <div className="rounded-xl bg-red-500/10 border border-red-500/30 px-3 py-2 text-[12px] text-red-300">
            Update check failed: {updateError}
          </div>
        )}

        {updateInfo && (
          <div
            className={`rounded-xl border p-3 space-y-2 ${
              updateInfo.hasUpdate
                ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                : "bg-[#151619] border-[#2A2D36]"
            }`}
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="text-[13px] font-semibold text-[#F1F3F5]">
                {updateInfo.hasUpdate
                  ? `New version available: v${updateInfo.latestVersion}`
                  : `You are up to date (v${updateInfo.latestVersion})`}
              </div>
              <div className="flex items-center gap-2">
                {updateInfo.hasUpdate && updateInfo.installerUrl && (
                  <button
                    type="button"
                    disabled={downloadingUpdate}
                    onClick={() => void handleDownloadAndInstall()}
                    className="px-3 py-1.5 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-60 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                  >
                    <Download className="w-3.5 h-3.5" />
                    {downloadingUpdate
                      ? downloadProgress && downloadProgress.total > 0
                        ? `${Math.min(100, Math.round((downloadProgress.current / downloadProgress.total) * 100))}% (${formatBytes(downloadProgress.current)})`
                        : downloadProgress?.message || "Downloading..."
                      : `Download & Install (${formatBytes(updateInfo.installerSize)})`}
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => void api.openExternalUrl(updateInfo.releaseUrl)}
                  className="px-2.5 py-1.5 rounded-lg bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[11px] text-[#D1D5DB] flex items-center gap-1 cursor-pointer"
                >
                  <ExternalLink className="w-3 h-3" />
                  Open on GitHub
                </button>
              </div>
            </div>
            {updateInfo.releaseNotes && (
              <pre className="text-[11px] text-[#B5BCCB] whitespace-pre-wrap font-sans max-h-40 overflow-y-auto bg-[#151619]/70 rounded-lg p-2.5 border border-[#2A2D36]">
                {updateInfo.releaseNotes}
              </pre>
            )}
          </div>
        )}

        {showChangelog && (
          <pre className="text-[11px] text-[#B5BCCB] whitespace-pre-wrap font-sans max-h-64 overflow-y-auto bg-[#151619] rounded-xl p-3 border border-[#2A2D36]">
            {changelogText}
          </pre>
        )}
      </div>
    </div>
  );
};
