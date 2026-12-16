import { useCallback, useEffect, useRef, useState } from "react";
import { listen } from "@tauri-apps/api/event";
import { getCurrentWebviewWindow } from "@tauri-apps/api/webviewWindow";
import {
  LayoutGrid,
  List as ListIcon,
  RefreshCw,
  X,
  XCircle,
} from "lucide-react";
import {
  api,
  formatBytes,
  getBaseName,
  getParentDir,
  isArchivePath,
  pickArchiveFile,
  pickFiles,
  stripArchiveExtension,
} from "./api/tauri";
import type {
  ActiveJobState,
  CompressProRequest,
  DefaultPathsInfo,
  DesktopSettings,
  DiscoveredDevice,
  DriveInfo,
  FsEntry,
  InspectorContext,
  LinkConfig,
  LinkStatusResponse,
  NavTab,
  ProgressPayload,
  TrustedPeer,
} from "./types/rustyzip";
import { Sidebar } from "./components/Sidebar";
import { Inspector } from "./components/Inspector";
import { CompressModal } from "./components/CompressModal";
import { ExtractModal } from "./components/ExtractModal";
import { HomeView } from "./components/views/HomeView";
import { ArchivesView } from "./components/views/ArchivesView";
import { FilesView } from "./components/views/FilesView";
import { PhoneLinkView } from "./components/views/PhoneLinkView";
import { ToolkitView, type ToolkitToolId } from "./components/views/ToolkitView";
import { SettingsView } from "./components/views/SettingsView";

interface ToastMessage {
  id: number;
  text: string;
  isError: boolean;
}

const DEFAULT_SETTINGS: DesktopSettings = {
  accent: "copper",
  defaultFormat: "rzx",
  defaultMode: 1,
  autoStartLink: true,
  recentArchives: [],
};

export function App() {
  const [activeTab, setActiveTab] = useState<NavTab>("home");
  const [viewMode, setViewMode] = useState<"grid" | "list">("grid");

  // Core state
  const [drives, setDrives] = useState<DriveInfo[]>([]);
  const [defaultPaths, setDefaultPaths] = useState<DefaultPathsInfo | null>(null);
  const [settings, setSettings] = useState<DesktopSettings>(DEFAULT_SETTINGS);
  const [contextMenuEnabled, setContextMenuEnabled] = useState(false);
  const [linkStatus, setLinkStatus] = useState<LinkStatusResponse | null>(null);
  const [discoveredDevices, setDiscoveredDevices] = useState<DiscoveredDevice[]>([]);
  const [discoveringPhones, setDiscoveringPhones] = useState(false);

  // Files & Archives state
  const [filesCurrentPath, setFilesCurrentPath] = useState<string | null>(null);
  const [selectedDrive, setSelectedDrive] = useState<DriveInfo | null>(null);
  const [selectedFileItems, setSelectedFileItems] = useState<FsEntry[]>([]);
  const [openedArchivePath, setOpenedArchivePath] = useState<string | null>(null);
  const [inspectorArchive, setInspectorArchive] = useState<{
    path: string;
    name: string;
    size?: number;
    format?: string;
  } | null>(null);
  const [inspectorPeer, setInspectorPeer] = useState<TrustedPeer | null>(null);

  // Toolkit initial routing
  const [toolkitTool, setToolkitTool] = useState<ToolkitToolId>("heal");
  const [toolkitArchivePath, setToolkitArchivePath] = useState<string | null>(null);
  const [toolkitSearchRoot, setToolkitSearchRoot] = useState<string | null>(null);

  // Modals & Drag-Drop state
  const [compressModalPaths, setCompressModalPaths] = useState<string[] | null>(null);
  const [compressModalFormat, setCompressModalFormat] = useState<string>("rzx");
  const [extractModalPath, setExtractModalPath] = useState<string | null>(null);
  const [showPairModal, setShowPairModal] = useState(false);

  const [isNativeDropHovering, setIsNativeDropHovering] = useState(false);
  const [isPhonePillDropHovered, setIsPhonePillDropHovered] = useState(false);
  const phonePillRef = useRef<HTMLButtonElement | null>(null);

  // Active job progress + Toast
  const [activeJob, setActiveJob] = useState<ActiveJobState | null>(null);
  const [toast, setToast] = useState<ToastMessage | null>(null);

  const notify = useCallback((text: string, isError = false) => {
    const id = Date.now();
    setToast({ id, text, isError });
    setTimeout(() => {
      setToast((curr) => (curr?.id === id ? null : curr));
    }, 4500);
  }, []);

  const refreshDrives = useCallback(async () => {
    try {
      const list = await api.listDrives();
      setDrives(list);
    } catch (err) {
      notify(String(err), true);
    }
  }, [notify]);

  const refreshLinkStatus = useCallback(async () => {
    try {
      const st = await api.getLinkStatus();
      setLinkStatus(st);
    } catch (err) {
      notify(String(err), true);
    }
  }, [notify]);

  const refreshSettings = useCallback(async () => {
    try {
      const [s, cm] = await Promise.all([
        api.getDesktopSettings(),
        api.getContextMenuStatus(),
      ]);
      setSettings(s);
      setContextMenuEnabled(cm);
    } catch {
      // ignore initial settings read failure
    }
  }, []);

  // Theme attribute sync
  useEffect(() => {
    if (settings.accent === "copper") {
      document.documentElement.removeAttribute("data-accent");
    } else {
      document.documentElement.setAttribute("data-accent", settings.accent);
    }
  }, [settings.accent]);

  // Initial load + Startup CLI action
  useEffect(() => {
    void (async () => {
      const [drv, paths, sett, cm, link] = await Promise.all([
        api.listDrives(),
        api.getDefaultPaths(),
        api.getDesktopSettings(),
        api.getContextMenuStatus(),
        api.getLinkStatus(),
      ]);
      setDrives(drv);
      setDefaultPaths(paths);
      setSettings(sett);
      setContextMenuEnabled(cm);
      setLinkStatus(link);

      const startup = await api.getStartupAction();
      if (startup && startup.paths.length > 0) {
        if (startup.action === "compress") {
          setCompressModalFormat(sett.defaultFormat || "rzx");
          setCompressModalPaths(startup.paths);
        } else if (startup.action === "extract") {
          setExtractModalPath(startup.paths[0]);
        } else if (startup.action === "inspect") {
          setOpenedArchivePath(startup.paths[0]);
          setActiveTab("archives");
        } else if (startup.action === "send_to_phone") {
          setActiveTab("phone-link");
          const peer = link.trustedPeers[0];
          if (peer) {
            const addr = `${peer.lastAddr}:${link.port || 47821}`;
            void handleSendToPhoneAddr(
              addr,
              "",
              peer.lastRoute,
              startup.paths,
              link.config.autoPackRzx
            );
          } else {
            notify("Pair a phone first to send right-clicked files.", true);
          }
        }
      }
    })();
  }, []);

  // Listen to LinkEvents emitted from Rust LinkServer
  useEffect(() => {
    const unlistenPromise = listen("link-event", () => {
      void refreshLinkStatus();
    });
    return () => {
      void unlistenPromise.then((u) => u());
    };
  }, [refreshLinkStatus]);

  const handleJobProgress = useCallback((title: string, p: ProgressPayload) => {
    setActiveJob({
      title,
      phase: p.phase,
      current: p.current,
      total: p.total,
      message: p.message,
      cancellable: true,
    });
  }, []);

  const handleSendToPhoneAddr = useCallback(
    async (
      addr: string,
      secretHex: string,
      route: string,
      paths: string[],
      autoPackRzx: boolean
    ) => {
      if (paths.length === 0) return;
      setActiveJob({
        title: "Sending to Phone",
        phase: "transfer",
        current: 0,
        total: 1,
        message: getBaseName(paths[0]),
        cancellable: true,
      });
      try {
        const recs = await api.sendFilesToPhone(
          addr,
          secretHex,
          paths,
          autoPackRzx,
          route,
          (p) => handleJobProgress("Sending to Phone", p)
        );
        notify(`Sent ${recs.length} transfer(s) to phone`);
        await refreshLinkStatus();
      } catch (err) {
        notify(String(err), true);
      } finally {
        setActiveJob(null);
      }
    },
    [handleJobProgress, notify, refreshLinkStatus]
  );

  const handleSendPathsToDefaultPhone = useCallback(
    async (paths: string[]) => {
      if (paths.length === 0) return;
      const peer = linkStatus?.trustedPeers?.[0];
      if (!peer) {
        setActiveTab("phone-link");
        notify("No paired phone yet — pair your phone in Phone Link first.", true);
        return;
      }
      const addr = `${peer.lastAddr}:${linkStatus?.port || 47821}`;
      await handleSendToPhoneAddr(
        addr,
        "",
        peer.lastRoute,
        paths,
        linkStatus?.config.autoPackRzx ?? true
      );
    },
    [handleSendToPhoneAddr, linkStatus, notify]
  );

  // Tauri native OS Drag & Drop handling (handles dropping on Phone Pill OR Main Canvas)
  useEffect(() => {
    const win = getCurrentWebviewWindow();
    const isPointOverPhonePill = (physX: number, physY: number): boolean => {
      const el = phonePillRef.current;
      if (!el) return false;
      const rect = el.getBoundingClientRect();
      const dpr = window.devicePixelRatio || 1;
      const lx = physX / dpr;
      const ly = physY / dpr;
      return lx >= rect.left && lx <= rect.right && ly >= rect.top && ly <= rect.bottom;
    };

    const unlistenPromise = win.onDragDropEvent((event) => {
      const payload = event.payload;
      if (payload.type === "enter" || payload.type === "over") {
        const overPill = isPointOverPhonePill(payload.position.x, payload.position.y);
        setIsPhonePillDropHovered(overPill);
        setIsNativeDropHovering(!overPill);
      } else if (payload.type === "leave") {
        setIsPhonePillDropHovered(false);
        setIsNativeDropHovering(false);
      } else if (payload.type === "drop") {
        const overPill = isPointOverPhonePill(payload.position.x, payload.position.y);
        setIsPhonePillDropHovered(false);
        setIsNativeDropHovering(false);
        const paths = payload.paths;
        if (!paths || paths.length === 0) return;

        if (overPill) {
          void handleSendPathsToDefaultPhone(paths);
        } else if (paths.length === 1 && isArchivePath(paths[0])) {
          setInspectorArchive({ path: paths[0], name: getBaseName(paths[0]) });
          setExtractModalPath(paths[0]);
        } else {
          setCompressModalFormat(settings.defaultFormat || "rzx");
          setCompressModalPaths(paths);
        }
      }
    });

    return () => {
      void unlistenPromise.then((u) => u());
    };
  }, [handleSendPathsToDefaultPhone, settings.defaultFormat]);

  // Archive operations
  const handleStartCompress = async (req: CompressProRequest) => {
    setCompressModalPaths(null);
    setActiveJob({
      title: `Compressing to ${req.format.toUpperCase()}`,
      phase: "compress",
      current: 0,
      total: req.inputPaths.length,
      message: getBaseName(req.outputPath),
      cancellable: true,
    });
    try {
      const res = await api.compressPro(req, (p) =>
        handleJobProgress(`Compressing to ${req.format.toUpperCase()}`, p)
      );
      if (res.ok) {
        notify(
          `Created ${getBaseName(res.outputPath ?? req.outputPath)} (${
            res.fileCount ?? 0
          } files · ${formatBytes(res.outputSize ?? 0)}${
            res.verified ? " · Verified" : ""
          })`
        );
        await refreshSettings();
      } else {
        notify(res.error ?? "Compression failed", !res.cancelled);
      }
    } catch (err) {
      notify(String(err), true);
    } finally {
      setActiveJob(null);
    }
  };

  const handleExtractHere = async (archivePath: string) => {
    const dir = getParentDir(archivePath);
    const stem = stripArchiveExtension(getBaseName(archivePath));
    const sep = dir.endsWith("\\") || dir.endsWith("/") ? "" : "\\";
    const destDir = `${dir}${sep}${stem}`;
    await handleStartExtract({
      archivePath,
      destDir,
      password: null,
      autoHeal: true,
      overwrite: true,
    });
  };

  const handleStartExtract = async (opts: {
    archivePath: string;
    destDir: string;
    password: string | null;
    autoHeal: boolean;
    overwrite: boolean;
  }) => {
    setExtractModalPath(null);
    setActiveJob({
      title: `Extracting ${getBaseName(opts.archivePath)}`,
      phase: "extract",
      current: 0,
      total: 1,
      message: getBaseName(opts.archivePath),
      cancellable: true,
    });
    try {
      const res = await api.extractAll(
        opts.archivePath,
        opts.destDir,
        opts.password,
        opts.autoHeal,
        opts.overwrite,
        (p) => handleJobProgress(`Extracting ${getBaseName(opts.archivePath)}`, p)
      );
      if (res.ok) {
        notify(
          `Extracted ${res.extractedCount ?? 0} file(s)${
            res.healed && res.healMessage ? ` (${res.healMessage})` : ""
          }`
        );
        await refreshSettings();
      } else {
        notify(res.error ?? "Extraction failed", !res.cancelled);
      }
    } catch (err) {
      notify(String(err), true);
    } finally {
      setActiveJob(null);
    }
  };

  const handleVerifyAndHeal = async (archivePath: string) => {
    setActiveJob({
      title: "Verifying & Auto-Healing",
      phase: "verify",
      current: 0,
      total: 1,
      message: getBaseName(archivePath),
      cancellable: false,
    });
    try {
      const testRes = await api.testArchive(archivePath, null);
      if (testRes.valid) {
        notify(`Archive OK (${testRes.checkedFiles} files verified)`);
      } else {
        const repairRes = await api.repairArchive(archivePath);
        if (repairRes.ok) {
          notify(
            `Auto-healed ${repairRes.repairedShards} shard(s) across ${repairRes.totalStripes} stripe(s)!`
          );
        } else {
          notify(testRes.error ?? repairRes.error ?? "Verification failed", true);
        }
      }
    } catch (err) {
      notify(String(err), true);
    } finally {
      setActiveJob(null);
    }
  };

  const handleShredDirect = async (paths: string[]) => {
    if (paths.length === 0) return;
    setToolkitTool("shred");
    setActiveTab("toolkit");
    notify(
      `Ready in Toolkit → Secure Shredder (${paths.length} item${
        paths.length > 1 ? "s" : ""
      }). Confirm destruction before shredding.`
    );
  };

  const handleShareDriveForPeek = async (mountPoint: string) => {
    if (!linkStatus) return;
    const existing = linkStatus.config.sharedArchiveDirs;
    if (existing.includes(mountPoint)) {
      notify(`${mountPoint} is already shared for Phone Remote Peek`);
      return;
    }
    const nextCfg: LinkConfig = {
      ...linkStatus.config,
      sharedArchiveDirs: [...existing, mountPoint],
    };
    const updated = await api.updateLinkConfig(nextCfg);
    setLinkStatus(updated);
    notify(`Shared ${mountPoint} for Phone Remote Peek`);
  };

  const handleDiscoverPhones = async () => {
    setDiscoveringPhones(true);
    try {
      const found = await api.discoverPhones(1200);
      setDiscoveredDevices(found);
      if (found.length === 0) {
        notify("No nearby RustyZip phones responded on LAN/USB");
      } else {
        notify(`Found ${found.length} nearby device(s)`);
      }
    } catch (err) {
      notify(String(err), true);
    } finally {
      setDiscoveringPhones(false);
    }
  };

  // Compute contextual Inspector selection
  const inspectorContext: InspectorContext = (() => {
    if (activeTab === "phone-link") {
      return { kind: "phone-link", peer: inspectorPeer ?? linkStatus?.trustedPeers?.[0] };
    }
    if (activeTab === "files") {
      if (filesCurrentPath && selectedFileItems.length > 0) {
        return { kind: "files", items: selectedFileItems };
      }
      if (!filesCurrentPath && selectedDrive) {
        return { kind: "drive", drive: selectedDrive };
      }
    }
    if (inspectorArchive) {
      return { kind: "archive", ...inspectorArchive };
    }
    return { kind: "none" };
  })();

  const sectionMeta: Record<NavTab, { title: string; subtitle: string; showViewToggle: boolean }> = {
    home: {
      title: "Workspace Home",
      subtitle: "Drag & drop files or archives anywhere",
      showViewToggle: false,
    },
    archives: {
      title: openedArchivePath ? getBaseName(openedArchivePath) : "Archives",
      subtitle: openedArchivePath
        ? "Archive entry explorer & instant preview"
        : "Discovered archives across your folders",
      showViewToggle: !openedArchivePath,
    },
    files: {
      title: filesCurrentPath ? filesCurrentPath : "Files & Windows Drives",
      subtitle: filesCurrentPath
        ? "Multi-select files to compress or drag to Phone pill"
        : "Click a drive to inspect or double-click to browse",
      showViewToggle: Boolean(filesCurrentPath),
    },
    "phone-link": {
      title: "Phone Link",
      subtitle: "Encrypted PC ↔ Android transfers & Remote Peek",
      showViewToggle: false,
    },
    toolkit: {
      title: "Rust Toolkit",
      subtitle: "Reed-Solomon repair, parallel search, BLAKE3 dedup & shredder",
      showViewToggle: false,
    },
    settings: {
      title: "Settings",
      subtitle: "Defaults, Windows Explorer integration & Link preferences",
      showViewToggle: false,
    },
  };

  const currentMeta = sectionMeta[activeTab];

  const handleGlobalRefresh = async () => {
    await Promise.all([refreshDrives(), refreshLinkStatus(), refreshSettings()]);
    notify("Refreshed");
  };

  const progressPct =
    activeJob && activeJob.total > 0
      ? Math.min(100, Math.round((activeJob.current / activeJob.total) * 100))
      : 0;

  return (
    <div className="h-screen w-screen bg-[#151619] text-[#F1F3F5] flex overflow-hidden">
      {/* Left Navigation Sidebar (216px) */}
      <Sidebar
        activeTab={activeTab}
        onSelectTab={setActiveTab}
        linkStatus={linkStatus}
        phonePillRef={phonePillRef}
        isPhoneDropHovered={isPhonePillDropHovered}
        onPhoneDropHoverChange={setIsPhonePillDropHovered}
        onDropPathsToPhone={(paths) => void handleSendPathsToDefaultPhone(paths)}
      />

      {/* Center Main Canvas */}
      <main className="flex-1 min-w-0 flex flex-col bg-[#151619]">
        {/* Header */}
        <header className="h-14 shrink-0 px-5 border-b border-[#2A2D36] flex items-center justify-between gap-4 select-none">
          <div className="min-w-0">
            <h1 className="text-[15px] font-semibold text-[#F1F3F5] truncate">
              {currentMeta.title}
            </h1>
            <p className="text-[11px] text-[#8B93A4] truncate">{currentMeta.subtitle}</p>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            {currentMeta.showViewToggle && (
              <div className="flex items-center bg-[#1B1D22] border border-[#2A2D36] rounded-xl p-0.5">
                <button
                  type="button"
                  onClick={() => setViewMode("grid")}
                  title="Grid view"
                  className={`p-1.5 rounded-lg cursor-pointer ${
                    viewMode === "grid"
                      ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                      : "text-[#8B93A4] hover:text-white"
                  }`}
                >
                  <LayoutGrid className="w-3.5 h-3.5" />
                </button>
                <button
                  type="button"
                  onClick={() => setViewMode("list")}
                  title="List view"
                  className={`p-1.5 rounded-lg cursor-pointer ${
                    viewMode === "list"
                      ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                      : "text-[#8B93A4] hover:text-white"
                  }`}
                >
                  <ListIcon className="w-3.5 h-3.5" />
                </button>
              </div>
            )}

            <button
              type="button"
              onClick={() => void handleGlobalRefresh()}
              title="Refresh"
              className="px-3 py-1.5 rounded-xl bg-[#1B1D22] hover:bg-[#23262E] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              Refresh
            </button>
          </div>
        </header>

        {/* Live Progress Banner */}
        {activeJob && (
          <div className="mx-5 mt-3 p-3 rounded-xl bg-[#1E2026] border border-[var(--accent)]/40 flex items-center justify-between gap-4">
            <div className="flex-1 min-w-0 space-y-1.5">
              <div className="flex items-center justify-between text-[12px]">
                <span className="font-semibold text-[#F1F3F5] truncate">
                  {activeJob.title}
                  {activeJob.message ? ` — ${activeJob.message}` : ""}
                </span>
                <span className="text-[var(--accent)] font-mono tabular-nums shrink-0 ml-2">
                  {activeJob.total > 0 ? `${progressPct}%` : `${activeJob.current}`}
                </span>
              </div>
              <div className="w-full h-1.5 rounded-full bg-[#151619] overflow-hidden">
                <div
                  className="h-full bg-[var(--accent)] transition-all duration-150"
                  style={{ width: `${activeJob.total > 0 ? progressPct : 100}%` }}
                />
              </div>
            </div>
            {activeJob.cancellable && (
              <button
                type="button"
                onClick={() => void api.cancelActiveJob()}
                className="px-2.5 py-1.5 rounded-lg bg-red-500/15 hover:bg-red-500/25 text-red-300 text-[11px] font-semibold flex items-center gap-1 cursor-pointer shrink-0"
              >
                <XCircle className="w-3.5 h-3.5" />
                Cancel
              </button>
            )}
          </div>
        )}

        {/* Active View Content */}
        <div className="flex-1 min-h-0 overflow-y-auto p-5">
          {activeTab === "home" && (
            <HomeView
              drives={drives}
              linkStatus={linkStatus}
              recentArchives={settings.recentArchives}
              selectedArchivePath={inspectorArchive?.path ?? null}
              isDropHovering={isNativeDropHovering}
              onSelectArchiveForInspector={(path) =>
                setInspectorArchive({ path, name: getBaseName(path) })
              }
              onInspectArchive={(path) => {
                setInspectorArchive({ path, name: getBaseName(path) });
                setOpenedArchivePath(path);
                setActiveTab("archives");
              }}
              onExtractArchive={(path) => setExtractModalPath(path)}
              onPickFilesToCompress={async () => {
                const paths = await pickFiles(true);
                if (paths.length > 0) {
                  setCompressModalFormat(settings.defaultFormat || "rzx");
                  setCompressModalPaths(paths);
                }
              }}
              onPickArchiveToOpen={async () => {
                const p = await pickArchiveFile();
                if (p) {
                  setInspectorArchive({ path: p, name: getBaseName(p) });
                  setOpenedArchivePath(p);
                  setActiveTab("archives");
                }
              }}
              onPickFilesToSendPhone={async () => {
                const paths = await pickFiles(true);
                if (paths.length > 0) {
                  await handleSendPathsToDefaultPhone(paths);
                }
              }}
              onNavigateTab={setActiveTab}
              onOpenInExplorer={(path) => void api.openInExplorer(path)}
            />
          )}

          {activeTab === "archives" && (
            <ArchivesView
              viewMode={viewMode}
              openedArchivePath={openedArchivePath}
              defaultScanRoots={
                defaultPaths
                  ? [defaultPaths.downloadsDir, defaultPaths.desktopDir, defaultPaths.documentsDir]
                  : []
              }
              onOpenArchivePath={(p) => {
                setOpenedArchivePath(p);
                if (p) setInspectorArchive({ path: p, name: getBaseName(p) });
              }}
              onSelectArchiveForInspector={(item) => setInspectorArchive(item)}
              onExtractAllPrompt={(p) => setExtractModalPath(p)}
              onNotify={notify}
            />
          )}

          {activeTab === "files" && (
            <FilesView
              drives={drives}
              defaultPaths={defaultPaths}
              viewMode={viewMode}
              currentPath={filesCurrentPath}
              selectedDriveMount={selectedDrive?.mountPoint ?? null}
              selectedPaths={selectedFileItems.map((i) => i.path)}
              onNavigatePath={setFilesCurrentPath}
              onSelectDrive={(drv) => {
                setSelectedDrive(drv);
                setSelectedFileItems([]);
              }}
              onSelectFiles={(items) => {
                setSelectedFileItems(items);
                if (items.length === 1 && items[0].isArchive) {
                  setInspectorArchive({
                    path: items[0].path,
                    name: items[0].name,
                    size: items[0].size,
                  });
                }
              }}
              onOpenArchive={(p) => {
                setInspectorArchive({ path: p, name: getBaseName(p) });
                setOpenedArchivePath(p);
                setActiveTab("archives");
              }}
              onNotify={notify}
            />
          )}

          {activeTab === "phone-link" && (
            <PhoneLinkView
              linkStatus={linkStatus}
              discoveredDevices={discoveredDevices}
              discovering={discoveringPhones}
              showPairModal={showPairModal}
              onClosePairModal={() => setShowPairModal(false)}
              onOpenPairModal={() => setShowPairModal(true)}
              onRefreshStatus={refreshLinkStatus}
              onDiscoverPhones={handleDiscoverPhones}
              onToggleServer={async () => {
                const st = linkStatus?.running
                  ? await api.stopLinkServer()
                  : await api.startLinkServer(null);
                setLinkStatus(st);
              }}
              onUpdateConfig={async (cfg) => {
                const st = await api.updateLinkConfig(cfg);
                setLinkStatus(st);
              }}
              onRegenerateCreds={async () => {
                const st = await api.regenerateLinkCredentials();
                setLinkStatus(st);
                notify("Generated new 6-digit PIN & encryption key");
              }}
              onSendFilesToPeer={async (addr, secret, route, paths) => {
                await handleSendToPhoneAddr(
                  addr,
                  secret,
                  route,
                  paths,
                  linkStatus?.config.autoPackRzx ?? true
                );
              }}
              onSelectPeerForInspector={(peer) => setInspectorPeer(peer)}
              onNotify={notify}
            />
          )}

          {activeTab === "toolkit" && (
            <ToolkitView
              initialTool={toolkitTool}
              initialArchivePath={toolkitArchivePath}
              initialSearchRoot={toolkitSearchRoot}
              onInspectArchive={(p) => {
                setInspectorArchive({ path: p, name: getBaseName(p) });
                setOpenedArchivePath(p);
                setActiveTab("archives");
              }}
              onJobProgress={handleJobProgress}
              onJobEnd={() => setActiveJob(null)}
              onNotify={notify}
            />
          )}

          {activeTab === "settings" && (
            <SettingsView
              settings={settings}
              linkConfig={linkStatus?.config ?? null}
              contextMenuEnabled={contextMenuEnabled}
              onSaveSettings={async (next) => {
                const saved = await api.saveDesktopSettings(next);
                setSettings(saved);
                notify("Settings saved");
              }}
              onUpdateLinkConfig={async (nextCfg) => {
                const st = await api.updateLinkConfig(nextCfg);
                setLinkStatus(st);
                notify("Link configuration updated");
              }}
              onToggleContextMenu={async (enabled) => {
                try {
                  const res = await api.setContextMenuEnabled(enabled);
                  setContextMenuEnabled(res);
                  notify(
                    res
                      ? "Installed Windows Explorer Context Menu"
                      : "Removed Windows Explorer Context Menu"
                  );
                } catch (err) {
                  notify(String(err), true);
                }
              }}
            />
          )}
        </div>
      </main>

      {/* Right Contextual Action Inspector (256px) */}
      <Inspector
        activeTab={activeTab}
        context={inspectorContext}
        linkStatus={linkStatus}
        onExtractHere={(p) => void handleExtractHere(p)}
        onExtractTo={(p) => setExtractModalPath(p)}
        onPeekArchive={(p) => {
          setOpenedArchivePath(p);
          setActiveTab("archives");
        }}
        onVerifyHeal={(p) => void handleVerifyAndHeal(p)}
        onConvertToRzx={(p) => {
          setToolkitArchivePath(p);
          setToolkitTool("convert");
          setActiveTab("toolkit");
        }}
        onOpenCompressModal={(paths, fmt) => {
          setCompressModalFormat(fmt || settings.defaultFormat || "rzx");
          setCompressModalPaths(paths);
        }}
        onSendToPhone={(paths) => void handleSendPathsToDefaultPhone(paths)}
        onShredPaths={(paths) => void handleShredDirect(paths)}
        onOpenDrive={(mount) => {
          setFilesCurrentPath(mount);
          setActiveTab("files");
        }}
        onSearchDriveArchives={(mount) => {
          setToolkitSearchRoot(mount);
          setToolkitTool("search");
          setActiveTab("toolkit");
        }}
        onShareDriveRemotePeek={(mount) => void handleShareDriveForPeek(mount)}
        onPickAndSendFilesToPhone={async () => {
          const paths = await pickFiles(true);
          if (paths.length > 0) {
            await handleSendPathsToDefaultPhone(paths);
          }
        }}
        onOpenPairPhoneDialog={() => {
          setActiveTab("phone-link");
          setShowPairModal(true);
        }}
        onToggleLinkServer={async () => {
          const st = linkStatus?.running
            ? await api.stopLinkServer()
            : await api.startLinkServer(null);
          setLinkStatus(st);
        }}
        onOpenSaveFolder={() => {
          if (linkStatus?.config.saveDir) {
            void api.openInExplorer(linkStatus.config.saveDir);
          }
        }}
        onDiscoverPhones={() => void handleDiscoverPhones()}
        onPickArchiveToOpen={async () => {
          const p = await pickArchiveFile();
          if (p) {
            setInspectorArchive({ path: p, name: getBaseName(p) });
            setOpenedArchivePath(p);
            setActiveTab("archives");
          }
        }}
        onPickFilesToCompress={async () => {
          const paths = await pickFiles(true);
          if (paths.length > 0) {
            setCompressModalFormat(settings.defaultFormat || "rzx");
            setCompressModalPaths(paths);
          }
        }}
      />

      {/* Modals */}
      {compressModalPaths && (
        <CompressModal
          inputPaths={compressModalPaths}
          defaultFormat={compressModalFormat}
          defaultMode={settings.defaultMode}
          onClose={() => setCompressModalPaths(null)}
          onStartCompress={(req) => void handleStartCompress(req)}
        />
      )}

      {extractModalPath && (
        <ExtractModal
          archivePath={extractModalPath}
          onClose={() => setExtractModalPath(null)}
          onStartExtract={(opts) => void handleStartExtract(opts)}
        />
      )}

      {/* Toast Notification */}
      {toast && (
        <div
          className={`fixed bottom-4 right-[272px] z-50 max-w-sm px-4 py-2.5 rounded-xl border shadow-xl flex items-center gap-2.5 text-[12px] font-medium ${
            toast.isError
              ? "bg-[#27181B] border-red-500/40 text-red-200"
              : "bg-[#1E2026] border-[#2A2D36] text-[#F1F3F5]"
          }`}
        >
          <span className="flex-1">{toast.text}</span>
          <button
            type="button"
            onClick={() => setToast(null)}
            className="text-[#8B93A4] hover:text-white cursor-pointer"
          >
            <X className="w-3.5 h-3.5" />
          </button>
        </div>
      )}
    </div>
  );
}

export default App;
