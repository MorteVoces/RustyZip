import React, { useCallback, useEffect, useState } from "react";
import {
  Check,
  ChevronDown,
  Download,
  ExternalLink,
  FileText,
  HardDriveDownload,
  Laptop,
  Moon,
  MousePointerClick,
  Palette,
  Power,
  Puzzle,
  RefreshCw,
  Sliders,
  Sparkles,
  Sun,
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
import type {
  AccentPalette,
  DesktopSettings,
  LinkConfig,
  SurfaceMode,
} from "../../types/rustyzip";

interface SettingsViewProps {
  settings: DesktopSettings;
  linkConfig: LinkConfig | null;
  contextMenuEnabled: boolean;
  appVersion: string;
  onSaveSettings: (next: DesktopSettings) => Promise<void>;
  onSelectSurface: (surface: SurfaceMode) => Promise<void>;
  onUpdateLinkConfig: (next: LinkConfig) => Promise<void>;
  onToggleContextMenu: (enabled: boolean) => Promise<void>;
  onNotify?: (msg: string, isError?: boolean) => void;
}

const SURFACES: Array<{
  id: SurfaceMode;
  label: string;
  hint: string;
  icon: React.ComponentType<{ className?: string }>;
}> = [
  { id: "dark", label: "Dark", hint: "Matte obsidian", icon: Moon },
  { id: "light", label: "Light", hint: "Warm alabaster", icon: Sun },
  { id: "translucent", label: "Translucent", hint: "Win11 Mica/Acrylic", icon: Sparkles },
];

const ACCENTS: Array<{
  id: AccentPalette;
  label: string;
  swatch: string;
}> = [
  { id: "copper", label: "Rusty Copper", swatch: "#E07A5F" },
  { id: "amber", label: "Warm Amber", swatch: "#E59A45" },
  { id: "teal", label: "Steel Cyan", swatch: "#38BDF8" },
  { id: "emerald", label: "Emerald", swatch: "#34D399" },
  { id: "violet", label: "Royal Violet", swatch: "#A78BFA" },
  { id: "rose", label: "Rose Quartz", swatch: "#FB7185" },
  { id: "slate", label: "Slate Mono", swatch: "#94A3B8" },
  { id: "indigo", label: "Midnight Indigo", swatch: "#818CF8" },
];

const MODE_LABELS: Record<number, string> = {
  0: "Store",
  1: "Smart Lossless",
  2: "Balanced",
  3: "Max Compression",
};

type SectionKey =
  | "appearance"
  | "compression"
  | "context-menu"
  | "tray"
  | "phone-link"
  | "addons"
  | "cache"
  | "updates";

interface AccordionCardProps {
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  summary: string;
  open: boolean;
  onToggle: () => void;
  children: React.ReactNode;
}

const AccordionCard: React.FC<AccordionCardProps> = ({
  icon: Icon,
  title,
  summary,
  open,
  onToggle,
  children,
}) => {
  return (
    <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden transition-colors duration-150">
      <button
        type="button"
        onClick={onToggle}
        aria-expanded={open}
        className="w-full px-4 py-3.5 flex items-center justify-between gap-3 text-left hover:bg-white/[0.03] transition-colors duration-150 cursor-pointer"
      >
        <div className="flex items-center gap-2.5 min-w-0">
          <Icon className="w-4 h-4 text-[var(--accent)] shrink-0" />
          <span className="text-[14px] font-semibold text-[#F1F3F5] truncate">
            {title}
          </span>
        </div>

        <div className="flex items-center gap-2.5 shrink-0 min-w-0">
          <span className="text-[11px] font-medium tabular-nums px-2 py-0.5 rounded-md bg-[#151619] border border-[#2A2D36] text-[#9CA3AF] truncate max-w-[230px]">
            {summary}
          </span>
          <ChevronDown
            className={`w-4 h-4 text-[#8B93A4] transition-transform duration-200 shrink-0 ${
              open ? "rotate-180 text-[var(--accent)]" : ""
            }`}
          />
        </div>
      </button>

      <div
        className={`grid transition-[grid-template-rows,opacity] duration-200 ease-out ${
          open ? "grid-rows-[1fr] opacity-100" : "grid-rows-[0fr] opacity-0"
        }`}
        aria-hidden={!open}
      >
        <div className="overflow-hidden">
          <div
            className={`px-4 pb-4 pt-3 border-t border-[#2A2D36] space-y-3 ${
              open ? "visible" : "invisible"
            }`}
          >
            {children}
          </div>
        </div>
      </div>
    </div>
  );
};

export const SettingsView: React.FC<SettingsViewProps> = ({
  settings,
  linkConfig,
  contextMenuEnabled,
  appVersion,
  onSaveSettings,
  onSelectSurface,
  onUpdateLinkConfig,
  onToggleContextMenu,
  onNotify,
}) => {
  // All sections start collapsed by default
  const [openSections, setOpenSections] = useState<Partial<Record<SectionKey, boolean>>>({});
  const [deviceName, setDeviceName] = useState(linkConfig?.deviceName ?? "RustyZip PC");
  const [busyMenu, setBusyMenu] = useState(false);
  const [startWithWindows, setStartWithWindows] = useState(settings.startWithWindows);
  const [busyStartup, setBusyStartup] = useState(false);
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
  const [addonsSummary, setAddonsSummary] = useState("Optional extensions");

  useEffect(() => {
    void api.getIncompleteCacheInfo().then(setCacheInfo).catch(() => {});
    void api.getStartWithWindows().then(setStartWithWindows).catch(() => {});
  }, []);

  useEffect(() => {
    if (linkConfig?.deviceName) {
      setDeviceName(linkConfig.deviceName);
    }
  }, [linkConfig?.deviceName]);

  const toggleSection = (key: SectionKey) => {
    setOpenSections((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const handleAddonsCount = useCallback((installed: number, total: number) => {
    setAddonsSummary(total > 0 ? `${installed}/${total} installed` : "Optional extensions");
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

  const activeSurfaceLabel =
    SURFACES.find((s) => s.id === settings.surface)?.label ?? "Dark";
  const activeAccentLabel =
    ACCENTS.find((a) => a.id === settings.accent)?.label ?? "Rusty Copper";
  const modeLabel = MODE_LABELS[settings.defaultMode] ?? "Smart Lossless";

  const traySummary = `Tray ${settings.minimizeToTray ? "ON" : "OFF"} · Startup ${
    startWithWindows ? "ON" : "OFF"
  }`;

  const linkSummary = `Auto-start ${settings.autoStartLink ? "ON" : "OFF"}${
    linkConfig?.deviceName ? ` · ${linkConfig.deviceName}` : ""
  }`;

  const cacheSummary =
    cacheInfo.fileCount === 0
      ? "Clean"
      : `${cacheInfo.fileCount} file(s) · ${formatBytes(cacheInfo.totalBytes)}`;

  const updateSummary = updateInfo?.hasUpdate
    ? `Update v${updateInfo.latestVersion}`
    : `v${appVersion}`;

  return (
    <div className="max-w-3xl space-y-2.5">
      {/* 1. Theme & Appearance */}
      <AccordionCard
        icon={Palette}
        title="Theme & Appearance"
        summary={`${activeSurfaceLabel} · ${activeAccentLabel}`}
        open={Boolean(openSections.appearance)}
        onToggle={() => toggleSection("appearance")}
      >
        <div className="space-y-3">
          <div>
            <div className="text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-2">
              Surface Mode
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
              {SURFACES.map((surf) => {
                const Icon = surf.icon;
                const active = settings.surface === surf.id;
                return (
                  <button
                    key={surf.id}
                    type="button"
                    onClick={() => void onSelectSurface(surf.id)}
                    className={`p-3 rounded-xl border text-left flex items-center justify-between gap-2 transition-all duration-150 cursor-pointer ${
                      active
                        ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                        : "bg-[#151619] border-[#2A2D36] hover:border-[#3A3F4D]"
                    }`}
                  >
                    <div className="flex items-center gap-2.5 min-w-0">
                      <Icon
                        className={`w-4 h-4 shrink-0 ${
                          active ? "text-[var(--accent)]" : "text-[#8B93A4]"
                        }`}
                      />
                      <div className="min-w-0">
                        <div className="text-[12.5px] font-semibold text-[#F1F3F5] truncate">
                          {surf.label}
                        </div>
                        <div className="text-[10.5px] text-[#8B93A4] truncate">
                          {surf.hint}
                        </div>
                      </div>
                    </div>
                    {active && <Check className="w-3.5 h-3.5 text-[var(--accent)] shrink-0" />}
                  </button>
                );
              })}
            </div>
          </div>

          <div>
            <div className="text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-2">
              Accent Palette
            </div>
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
              {ACCENTS.map((a) => {
                const active = settings.accent === a.id;
                return (
                  <button
                    key={a.id}
                    type="button"
                    onClick={() => void onSaveSettings({ ...settings, accent: a.id })}
                    className={`p-2.5 rounded-xl border flex items-center justify-between gap-1.5 cursor-pointer transition-all duration-150 ${
                      active
                        ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                        : "bg-[#151619] border-[#2A2D36] hover:border-[#3A3F4D]"
                    }`}
                  >
                    <span className="flex items-center gap-2 text-[12px] font-medium text-[#E5E7EB] min-w-0">
                      <span
                        className="w-3.5 h-3.5 rounded-full shrink-0 border border-white/10"
                        style={{ backgroundColor: a.swatch }}
                      />
                      <span className="truncate">{a.label}</span>
                    </span>
                    {active && <Check className="w-3.5 h-3.5 text-[var(--accent)] shrink-0" />}
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      </AccordionCard>

      {/* 2. Compression Defaults */}
      <AccordionCard
        icon={Sliders}
        title="Compression Defaults"
        summary={`.${settings.defaultFormat} · ${modeLabel}`}
        open={Boolean(openSections.compression)}
        onToggle={() => toggleSection("compression")}
      >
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
      </AccordionCard>

      {/* 3. Windows Explorer Context Menu */}
      <AccordionCard
        icon={MousePointerClick}
        title="Windows Explorer Context Menu"
        summary={contextMenuEnabled ? "Installed" : "Not installed"}
        open={Boolean(openSections["context-menu"])}
        onToggle={() => toggleSection("context-menu")}
      >
        <div className="flex flex-wrap items-center justify-between gap-4">
          <p className="text-[12px] text-[#8B93A4] flex-1 min-w-[220px]">
            Adds <span className="text-[#D1D5DB]">Compress with RustyZip</span>,{" "}
            <span className="text-[#D1D5DB]">Extract with RustyZip</span>, and{" "}
            <span className="text-[#D1D5DB]">Send to Phone (RustyZip)</span> to HKCU registry
            without requiring UAC admin prompts.
          </p>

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
            className={`px-4 py-2 rounded-xl text-[12px] font-semibold shrink-0 cursor-pointer transition-colors duration-150 ${
              contextMenuEnabled
                ? "bg-emerald-500/15 text-emerald-400 border border-emerald-500/30 hover:bg-red-500/15 hover:text-red-300 hover:border-red-500/30"
                : "bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619]"
            }`}
          >
            {contextMenuEnabled ? "Installed (Click to Remove)" : "Install Context Menu"}
          </button>
        </div>
      </AccordionCard>

      {/* 4. System Tray & Startup */}
      <AccordionCard
        icon={Power}
        title="System Tray & Startup"
        summary={traySummary}
        open={Boolean(openSections.tray)}
        onToggle={() => toggleSection("tray")}
      >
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
      </AccordionCard>

      {/* 5. Phone Link & Remote Access */}
      <AccordionCard
        icon={Wifi}
        title="Phone Link & Remote Access"
        summary={linkSummary}
        open={Boolean(openSections["phone-link"])}
        onToggle={() => toggleSection("phone-link")}
      >
        <div className="flex items-center justify-between gap-4">
          <div>
            <div className="text-[13px] font-medium text-[#F1F3F5]">
              Auto-Start Phone Link Server on Launch
            </div>
            <p className="text-[12px] text-[#8B93A4]">
              Keep encrypted LAN &amp; USB discovery ready whenever RustyZip opens.
            </p>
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
            className="accent-[var(--accent)] w-4.5 h-4.5 cursor-pointer shrink-0"
          />
        </div>

        {linkConfig && (
          <div className="pt-3 border-t border-[#2A2D36] flex items-center gap-2">
            <Laptop className="w-4 h-4 text-[#7C8494] shrink-0" />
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
              className="px-3.5 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer transition-colors duration-150"
            >
              Save Name
            </button>
          </div>
        )}
      </AccordionCard>

      {/* 6. Add-on Manager */}
      <AccordionCard
        icon={Puzzle}
        title="Add-on Manager"
        summary={addonsSummary}
        open={Boolean(openSections.addons)}
        onToggle={() => toggleSection("addons")}
      >
        <p className="text-[11.5px] text-[#8B93A4]">
          Default GPU streaming host: <span className="text-[#E5E7EB] font-medium">Apollo</span> (Virtual Display 20:9 + Clipboard Sync + NVENC). If legacy Sunshine is installed, uninstall it first to avoid port 47989/47990 conflicts.
        </p>
        <AddonsSection
          embedded
          onNotify={onNotify}
          onCountChange={handleAddonsCount}
        />
      </AccordionCard>

      {/* 7. Incomplete Transfer & Update Cache */}
      <AccordionCard
        icon={HardDriveDownload}
        title="Incomplete Transfer & Update Cache"
        summary={cacheSummary}
        open={Boolean(openSections.cache)}
        onToggle={() => toggleSection("cache")}
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-0.5">
            <p className="text-[12px] text-[#8B93A4] tabular-nums">
              {cacheInfo.fileCount === 0
                ? "No leftover partial transfer, add-on, or update files."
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
            className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] disabled:opacity-45 border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer transition-colors duration-150"
          >
            <Trash2 className="w-3.5 h-3.5" />
            {clearingCache ? "Clearing..." : "Clear Cache"}
          </button>
        </div>
      </AccordionCard>

      {/* 8. Updates & Changelog */}
      <AccordionCard
        icon={RefreshCw}
        title="Updates & Changelog"
        summary={updateSummary}
        open={Boolean(openSections.updates)}
        onToggle={() => toggleSection("updates")}
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="text-[12px] text-[#8B93A4]">
            Check GitHub Releases directly for new RustyZip Desktop &amp; Android versions.
          </p>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={checkingUpdate}
              onClick={() => void handleCheckUpdate()}
              className="px-3.5 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-60 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer transition-colors duration-150"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${checkingUpdate ? "animate-spin" : ""}`} />
              {checkingUpdate ? "Checking..." : "Check for Updates"}
            </button>
            <button
              type="button"
              onClick={() => void api.openExternalUrl(GITHUB_RELEASES_URL)}
              className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer transition-colors duration-150"
            >
              <ExternalLink className="w-3.5 h-3.5" />
              GitHub Releases
            </button>
            <button
              type="button"
              onClick={() => void handleToggleChangelog()}
              className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer transition-colors duration-150"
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
              <div className="text-[13px] font-semibold text-[#F1F3F5] tabular-nums">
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
                    className="px-3 py-1.5 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-60 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer tabular-nums transition-colors duration-150"
                  >
                    <Download className="w-3.5 h-3.5" />
                    {downloadingUpdate
                      ? downloadProgress && downloadProgress.total > 0
                        ? `${Math.min(
                            100,
                            Math.round((downloadProgress.current / downloadProgress.total) * 100)
                          )}% (${formatBytes(downloadProgress.current)})`
                        : downloadProgress?.message || "Downloading..."
                      : `Download & Install (${formatBytes(updateInfo.installerSize)})`}
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => void api.openExternalUrl(updateInfo.releaseUrl)}
                  className="px-2.5 py-1.5 rounded-lg bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[11px] text-[#D1D5DB] flex items-center gap-1 cursor-pointer transition-colors duration-150"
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
      </AccordionCard>
    </div>
  );
};
