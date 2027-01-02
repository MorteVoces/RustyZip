import { useCallback, useEffect, useRef, useState } from "react";
import { listen } from "@tauri-apps/api/event";
import { getCurrentWebviewWindow } from "@tauri-apps/api/webviewWindow";
import { getCurrentWindow, ProgressBarStatus } from "@tauri-apps/api/window";
import { confirm } from "@tauri-apps/plugin-dialog";
import {
  LayoutGrid,
  List as ListIcon,
  RefreshCw,
  X,
  XCircle,
} from "lucide-react";
import {
  api,
  buildConvertedOutputPath,
  checkGitHubUpdates,
  formatBytes,
  formatFriendlyError,
  getBaseName,
  getParentDir,
  isArchivePath,
  isDocumentPath,
  pickArchiveFile,
  pickArchiveFiles,
  pickFiles,
  stripArchiveExtension,
  type GitHubUpdateInfo,
} from "./api/tauri";
import type {
  ActiveJobState,
  AddonUpdateInfo,
  CompressProRequest,
  ConvertArchiveRequest,
  DefaultPathsInfo,
  DesktopSettings,
  DiscoveredDevice,
  DocumentViewerTarget,
  DriveInfo,
  FsEntry,
  HubServiceSelection,
  InspectorContext,
  LinkConfig,
  LinkStatusResponse,
  NavTab,
  ProgressPayload,
  SelectedArchiveEntrySummary,
  StartupAction,
  SurfaceMode,
  TrustedPeer,
  ShareStatus,
} from "./types/rustyzip";
import { TitleBar } from "./components/TitleBar";
import { CommandPalette } from "./components/CommandPalette";
import { Sidebar } from "./components/Sidebar";
import { Inspector } from "./components/Inspector";
import { CompressModal } from "./components/CompressModal";
import { ExtractModal } from "./components/ExtractModal";
import { ShareModal } from "./components/ShareModal";
import { ConvertModal } from "./components/ConvertModal";
import { DocumentViewerModal } from "./components/DocumentViewerModal";
import { ConfirmDeleteModal } from "./components/ActionOverlays";
import { HomeView } from "./components/views/HomeView";
import { ArchivesView, type ArchivesViewHandle } from "./components/views/ArchivesView";
import { FilesView, type FilesViewHandle } from "./components/views/FilesView";
import { PhoneLinkView } from "./components/views/PhoneLinkView";
import { ToolkitView, type ToolkitToolId } from "./components/views/ToolkitView";
import { SettingsView } from "./components/views/SettingsView";

interface ToastAction {
  label: string;
  onClick: () => void;
}

interface ToastMessage {
  id: number;
  text: string;
  isError: boolean;
  actions?: ToastAction[];
}

const DEFAULT_SETTINGS: DesktopSettings = {
  surface: "dark",
  accent: "copper",
  defaultFormat: "rzx",
  defaultMode: 1,
  autoStartLink: true,
  minimizeToTray: false,
  startWithWindows: false,
  phoneModePreset: "1280x720",
  recentArchives: [],
};

export function App() {
  const [activeTab, setActiveTab] = useState<NavTab>("home");
  const [viewMode, setViewMode] = useState<"grid" | "list">(() =>
    localStorage.getItem("rustyzip.viewMode") === "list" ? "list" : "grid"
  );
  useEffect(() => {
    localStorage.setItem("rustyzip.viewMode", viewMode);
  }, [viewMode]);

  // Core state
  const [drives, setDrives] = useState<DriveInfo[]>([]);
  const [defaultPaths, setDefaultPaths] = useState<DefaultPathsInfo | null>(null);
  const [settings, setSettings] = useState<DesktopSettings>(DEFAULT_SETTINGS);
  const [appVersion, setAppVersion] = useState<string>("3.2.0");
  const [updateInfo, setUpdateInfo] = useState<GitHubUpdateInfo | null>(null);
  const [updateError, setUpdateError] = useState<string | null>(null);
  const [addonUpdates, setAddonUpdates] = useState<AddonUpdateInfo[] | null>(null);
  const [checkingUpdates, setCheckingUpdates] = useState(false);
  const [updatingAddonIds, setUpdatingAddonIds] = useState<string[]>([]);
  const [addonUpdateProgress, setAddonUpdateProgress] = useState<
    Record<string, { current: number; total: number; message: string }>
  >({});
  const [remoteHubActive, setRemoteHubActive] = useState<boolean>(false);
  const [isCommandPaletteOpen, setIsCommandPaletteOpen] = useState<boolean>(false);
  const [contextMenuEnabled, setContextMenuEnabled] = useState(false);
  const [linkStatus, setLinkStatus] = useState<LinkStatusResponse | null>(null);
  const [discoveredDevices, setDiscoveredDevices] = useState<DiscoveredDevice[]>([]);
  const [discoveringPhones, setDiscoveringPhones] = useState(false);

  // Files & Archives state
  const [filesCurrentPath, setFilesCurrentPath] = useState<string | null>(null);
  const [selectedDrive, setSelectedDrive] = useState<DriveInfo | null>(null);
  const [selectedFileItems, setSelectedFileItems] = useState<FsEntry[]>([]);
  const [openedArchivePath, setOpenedArchivePath] = useState<string | null>(null);
  const [selectedArchiveEntries, setSelectedArchiveEntries] = useState<
    SelectedArchiveEntrySummary[]
  >([]);
  const [openArchiveEditable, setOpenArchiveEditable] = useState(false);
  const [inspectorArchive, setInspectorArchive] = useState<{
    path: string;
    name: string;
    size?: number;
    format?: string;
  } | null>(null);
  const [inspectorPeer, setInspectorPeer] = useState<TrustedPeer | null>(null);

  // Toolkit initial routing
  const [toolkitTool, setToolkitTool] = useState<ToolkitToolId>("heal");
  const [toolkitArchivePath] = useState<string | null>(null);
  const [toolkitSearchRoot, setToolkitSearchRoot] = useState<string | null>(null);

  // Modals & Drag-Drop state
  const [compressModalPaths, setCompressModalPaths] = useState<string[] | null>(null);
  const [compressModalFormat, setCompressModalFormat] = useState<string>("rzx");
  const [extractModalPath, setExtractModalPath] = useState<string | null>(null);
  const [convertModalPaths, setConvertModalPaths] = useState<string[] | null>(null);
  const [deleteConfirmPaths, setDeleteConfirmPaths] = useState<string[] | null>(null);
  const [deletingLocal, setDeletingLocal] = useState(false);
  const [showPairModal, setShowPairModal] = useState(false);
  const [documentViewerTarget, setDocumentViewerTarget] =
    useState<DocumentViewerTarget | null>(null);

  const [isNativeDropHovering, setIsNativeDropHovering] = useState(false);
  const [isPhonePillDropHovered, setIsPhonePillDropHovered] = useState(false);
  const phonePillRef = useRef<HTMLButtonElement | null>(null);
  const archivesViewRef = useRef<ArchivesViewHandle | null>(null);
  const filesViewRef = useRef<FilesViewHandle | null>(null);

  // Active job progress + Toast
  const [activeJob, setActiveJob] = useState<ActiveJobState | null>(null);
  const activeJobRef = useRef<ActiveJobState | null>(null);
  activeJobRef.current = activeJob;
  const activeTabRef = useRef<NavTab>(activeTab);
  activeTabRef.current = activeTab;
  const openedArchivePathRef = useRef<string | null>(openedArchivePath);
  openedArchivePathRef.current = openedArchivePath;
  const settingsRef = useRef<DesktopSettings>(settings);
  settingsRef.current = settings;
  const linkStatusRef = useRef<LinkStatusResponse | null>(linkStatus);
  linkStatusRef.current = linkStatus;
  const handleSendToPhoneAddrRef = useRef<
    (
      addr: string,
      secretHex: string,
      route: string,
      paths: string[],
      autoPackRzx: boolean
    ) => Promise<void>
  >(async () => {});
  const handleExtractHereRef = useRef<(archivePath: string) => Promise<void>>(async () => {});
  const [shareStatus, setShareStatus] = useState<ShareStatus | null>(null);
  const [shareDraft, setShareDraft] = useState<string[]>([]);
  // Files picked in the share dialog; null while it is closed
  const [shareModalPaths, setShareModalPaths] = useState<string[] | null>(null);
  const [toast, setToast] = useState<ToastMessage | null>(null);
  const seenIncomingToastIdsRef = useRef<Set<string>>(new Set());

  const notify = useCallback(
    (text: string, isError = false, actions?: ToastAction[]) => {
      const id = Date.now() + Math.floor(Math.random() * 1000);
      setToast({ id, text, isError, actions });
      const timeoutMs = actions && actions.length > 0 ? 6500 : 4500;
      setTimeout(() => {
        setToast((curr) => (curr?.id === id ? null : curr));
      }, timeoutMs);
    },
    []
  );

  const openPathInApp = useCallback((p: string) => {
    if (isArchivePath(p)) {
      setInspectorArchive({ path: p, name: getBaseName(p) });
      setOpenedArchivePath(p);
      setActiveTab("archives");
    } else if (isDocumentPath(p)) {
      setDocumentViewerTarget({ mode: "local", path: p, name: getBaseName(p) });
    } else {
      setFilesCurrentPath(getParentDir(p));
      setActiveTab("files");
    }
  }, []);

  const refreshDrives = useCallback(async () => {
    try {
      const list = await api.listDrives();
      setDrives(list);
    } catch (err) {
      notify(String(err), true);
    }
  }, [notify]);

  // A USB drive may have come or gone while another window was in front.
  useEffect(() => {
    const onFocus = () => void refreshDrives();
    window.addEventListener("focus", onFocus);
    return () => window.removeEventListener("focus", onFocus);
  }, [refreshDrives]);

  const refreshLinkStatus = useCallback(async () => {
    try {
      const st = await api.getLinkStatus();
      setLinkStatus(st);
    } catch (err) {
      notify(formatFriendlyError(err), true);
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

  // Theme surface & accent attribute sync
  useEffect(() => {
    const surface = settings.surface || "dark";
    document.documentElement.setAttribute("data-surface", surface);
  }, [settings.surface]);

  useEffect(() => {
    if (settings.accent === "copper") {
      document.documentElement.removeAttribute("data-accent");
    } else {
      document.documentElement.setAttribute("data-accent", settings.accent);
    }
  }, [settings.accent]);

  const handleSelectSurface = useCallback(
    async (surface: SurfaceMode) => {
      const next: DesktopSettings = { ...settingsRef.current, surface };
      setSettings(next);
      document.documentElement.setAttribute("data-surface", surface);
      try {
        await api.applyWindowSurface(surface);
      } catch {
        // Ignore on unsupported platforms
      }
      try {
        const saved = await api.saveDesktopSettings(next);
        setSettings(saved);
      } catch (err) {
        notify(String(err), true);
      }
    },
    [notify]
  );

  const refreshHubActive = useCallback(async () => {
    try {
      const st = await api.getRemoteHubStatus();
      setRemoteHubActive(
        Boolean(
          st.linkServerRunning ||
            st.tailscaleConnected ||
            st.sunshineRunning ||
            st.rustdeskRunning
        )
      );
    } catch {
      // ignore initial probe error
    }
  }, []);

  const handleCheckAllUpdates = useCallback(async () => {
    setCheckingUpdates(true);
    setUpdateError(null);
    try {
      const [appRes, addonsRes] = await Promise.allSettled([
        checkGitHubUpdates(appVersion),
        api.checkAddonUpdates(true),
      ]);
      if (appRes.status === "fulfilled") {
        setUpdateInfo(appRes.value);
      } else {
        setUpdateError(
          appRes.reason instanceof Error ? appRes.reason.message : String(appRes.reason)
        );
      }
      if (addonsRes.status === "fulfilled") {
        setAddonUpdates(addonsRes.value);
      } else {
        notify(
          `Add-on update check failed: ${
            addonsRes.reason instanceof Error
              ? addonsRes.reason.message
              : String(addonsRes.reason)
          }`,
          true
        );
      }
    } finally {
      setCheckingUpdates(false);
    }
  }, [appVersion, notify]);

  const handleUpdateAddon = useCallback(
    async (addon: AddonUpdateInfo) => {
      // Preserve the Apollo conflict guard for legacy Sunshine installations
      if (addon.id === "sunshine" && addon.name === "Sunshine") {
        await api.openExternalUrl(addon.releaseUrl);
        return;
      }
      setUpdatingAddonIds((prev) => (prev.includes(addon.id) ? prev : [...prev, addon.id]));
      setAddonUpdateProgress((prev) => ({
        ...prev,
        [addon.id]: { current: 0, total: 0, message: "Fetching latest release..." },
      }));
      try {
        await api.installAddon(addon.id, (p) => {
          setAddonUpdateProgress((prev) => ({
            ...prev,
            [addon.id]: { current: p.current, total: p.total, message: p.message },
          }));
        });
        const isPortable = addon.id === "scrcpy" || addon.id === "rustdesk";
        if (addon.id !== "tailscale") {
          setAddonUpdates((prev) =>
            prev
              ? prev.map((item) =>
                  item.id === addon.id
                    ? {
                        ...item,
                        installedVersion: item.latestVersion ?? item.installedVersion,
                        hasUpdate: false,
                        error: null,
                      }
                    : item
                )
              : prev
          );
        }
        notify(
          isPortable
            ? `${addon.name} updated to ${addon.latestVersion ?? "latest"}.`
            : `${addon.name} installer launched — follow setup to finish updating.`
        );
      } catch (err) {
        notify(`${addon.name}: ${err instanceof Error ? err.message : String(err)}`, true);
      } finally {
        setUpdatingAddonIds((prev) => prev.filter((id) => id !== addon.id));
        setAddonUpdateProgress((prev) => {
          const next = { ...prev };
          delete next[addon.id];
          return next;
        });
      }
    },
    [notify]
  );

  const handleUpdateAllAddons = useCallback(
    async (addons: AddonUpdateInfo[]) => {
      const queue = addons.filter(
        (a) => a.hasUpdate && !(a.id === "sunshine" && a.name === "Sunshine")
      );
      for (const addon of queue) {
        await handleUpdateAddon(addon);
      }
    },
    [handleUpdateAddon]
  );

  const handleToggleRemoteHubFromPalette = useCallback(async () => {
    const target = !remoteHubActive;
    try {
      let selection: HubServiceSelection = {
        linkServer: true,
        tailscale: true,
        sunshine: true,
        rustdesk: true,
        mirror: true,
      };
      try {
        const raw = localStorage.getItem("rustyzip.hubSelection");
        if (raw) {
          const parsed = JSON.parse(raw) as Partial<HubServiceSelection>;
          selection = {
            linkServer: parsed.linkServer ?? true,
            tailscale: parsed.tailscale ?? true,
            sunshine: parsed.sunshine ?? true,
            rustdesk: parsed.rustdesk ?? true,
            mirror: parsed.mirror ?? true,
          };
        }
      } catch {
        // ignore invalid storage
      }
      const st = await api.setRemoteHubEnabled(target, selection);
      setRemoteHubActive(
        Boolean(
          st.linkServerRunning ||
            st.tailscaleConnected ||
            st.sunshineRunning ||
            st.rustdeskRunning
        )
      );
      await refreshLinkStatus();
      notify(target ? "Remote Hub enabled" : "Remote Hub disabled");
    } catch (err) {
      notify(formatFriendlyError(err), true);
    }
  }, [notify, refreshLinkStatus, remoteHubActive]);

  // Reveal window after first dark frame unless launched with --minimized
  useEffect(() => {
    let cancelled = false;
    const raf = requestAnimationFrame(() => {
      void api
        .takeStartMinimized()
        .then((minimized) => {
          if (!cancelled && !minimized) {
            void getCurrentWindow().show().catch(() => {});
          }
        })
        .catch(() => {
          if (!cancelled) {
            void getCurrentWindow().show().catch(() => {});
          }
        });
    });
    return () => {
      cancelled = true;
      cancelAnimationFrame(raf);
    };
  }, []);

  // Native desktop polish: suppress default WebView context menu & browser shortcuts in production
  useEffect(() => {
    if (import.meta.env.DEV) return;

    const onContextMenu = (e: MouseEvent) => {
      if (e.defaultPrevented) return;
      const target = e.target as HTMLElement | null;
      const isEditable =
        Boolean(target) &&
        (["INPUT", "TEXTAREA"].includes(target!.tagName) || target!.isContentEditable);
      const hasSelection = Boolean(window.getSelection()?.toString());
      if (!isEditable && !hasSelection) {
        e.preventDefault();
      }
    };

    const onBrowserShortcut = (e: KeyboardEvent) => {
      if (e.defaultPrevented) return;
      const mod = e.ctrlKey || e.metaKey;
      const key = e.key.toLowerCase();
      if (
        e.key === "F5" ||
        (mod && (key === "r" || key === "p" || key === "s" || key === "f" || key === "g"))
      ) {
        e.preventDefault();
      }
    };

    window.addEventListener("contextmenu", onContextMenu);
    window.addEventListener("keydown", onBrowserShortcut);
    return () => {
      window.removeEventListener("contextmenu", onContextMenu);
      window.removeEventListener("keydown", onBrowserShortcut);
    };
  }, []);

  // Share links: poll while any link is active (progress, expiry and tunnel state change on their own)
  const hasActiveShares = (shareStatus?.shares.length ?? 0) > 0;
  useEffect(() => {
    const refresh = () =>
      void api.getShareStatus().then(setShareStatus).catch(() => {});
    refresh();
    if (!hasActiveShares) return;
    const timer = window.setInterval(refresh, 2000);
    return () => window.clearInterval(timer);
  }, [hasActiveShares]);

  // Prevent Windows sleep while a job, transfer or share link is active
  const shouldPreventSleep =
    hasActiveShares ||
    Boolean(activeJob) ||
    Boolean(
      linkStatus?.transfers?.some((t) => t.status === "in_progress" || t.status === "resuming")
    );
  useEffect(() => {
    void api.setPreventSleep(shouldPreventSleep).catch(() => {});
  }, [shouldPreventSleep]);
  useEffect(() => {
    return () => {
      void api.setPreventSleep(false).catch(() => {});
    };
  }, []);

  // Mirror active job progress to the Windows taskbar button
  const lastTaskbarStateRef = useRef<string>("");
  useEffect(() => {
    const win = getCurrentWindow();
    if (!activeJob) {
      if (lastTaskbarStateRef.current !== "none") {
        lastTaskbarStateRef.current = "none";
        void win.setProgressBar({ status: ProgressBarStatus.None }).catch(() => {});
      }
      return;
    }

    if (activeJob.total > 0) {
      const pct = Math.max(0, Math.min(100, Math.round((activeJob.current / activeJob.total) * 100)));
      const key = `normal:${pct}`;
      if (lastTaskbarStateRef.current !== key) {
        lastTaskbarStateRef.current = key;
        void win
          .setProgressBar({ status: ProgressBarStatus.Normal, progress: pct })
          .catch(() => {});
      }
    } else if (lastTaskbarStateRef.current !== "indeterminate") {
      lastTaskbarStateRef.current = "indeterminate";
      void win.setProgressBar({ status: ProgressBarStatus.Indeterminate }).catch(() => {});
    }
  }, [activeJob]);

  const dispatchIncomingAction = useCallback(
    async (
      incoming: StartupAction,
      overrideSettings?: DesktopSettings,
      overrideLink?: LinkStatusResponse | null
    ) => {
      if (!incoming || incoming.paths.length === 0) return;
      const sett = overrideSettings ?? settingsRef.current;
      const link = overrideLink ?? linkStatusRef.current;

      if (incoming.action === "compress") {
        setCompressModalFormat(sett.defaultFormat || "rzx");
        setCompressModalPaths(incoming.paths);
      } else if (incoming.action === "extract_here") {
        for (const p of incoming.paths) {
          await handleExtractHere(p);
        }
      } else if (incoming.action === "extract") {
        if (incoming.paths.length === 1) {
          setExtractModalPath(incoming.paths[0]);
        } else {
          const ok = await confirm(
            `Extract ${incoming.paths.length} archives into their own folders?`,
            {
              title: "Batch Extract",
              kind: "info",
              okLabel: "Extract All",
              cancelLabel: "Cancel",
            }
          );
          if (ok) {
            const storageKey = "rustyzip.pendingBatchExtract";
            let remaining = [...incoming.paths];
            try {
              localStorage.setItem(storageKey, JSON.stringify(remaining));
            } catch {
              // ignore quota errors
            }
            for (const archivePath of incoming.paths) {
              await handleExtractHereRef.current(archivePath);
              remaining = remaining.filter((p) => p !== archivePath);
              try {
                if (remaining.length > 0) {
                  localStorage.setItem(storageKey, JSON.stringify(remaining));
                } else {
                  localStorage.removeItem(storageKey);
                }
              } catch {
                // ignore
              }
            }
          }
        }
      } else if (incoming.action === "inspect") {
        setOpenedArchivePath(incoming.paths[0]);
        setActiveTab("archives");
        if (incoming.paths.length > 1) {
          notify(
            `Opened ${getBaseName(incoming.paths[0])}. ${incoming.paths.length - 1} more archive(s) selected — right-click to batch extract.`
          );
        }
      } else if (incoming.action === "share_link") {
        // Explorer starts one process per selected file, so late ones join the open dialog
        setShareModalPaths((prev) => [...new Set([...(prev ?? []), ...incoming.paths])]);
      } else if (incoming.action === "send_to_phone") {
        setActiveTab("phone-link");
        const peer = link?.trustedPeers?.[0];
        if (peer && link) {
          const addr = `${peer.lastAddr}:${link.port || 47821}`;
          void handleSendToPhoneAddrRef.current(
            addr,
            "",
            peer.lastRoute,
            incoming.paths,
            link.config.autoPackRzx
          );
        } else {
          notify("Pair a phone first to send right-clicked files.", true);
        }
      }
    },
    [notify]
  );

  const handleShareViaLink = useCallback(
    (paths: string[], hasFolder: boolean) => {
      if (hasFolder) {
        setCompressModalFormat("zip");
        setCompressModalPaths(paths);
        notify("A link can only hold files. Compress the folder here, then share the .zip.");
        return;
      }
      setShareModalPaths(paths);
    },
    [notify]
  );

  // Initial load + Startup CLI action + Single-instance listener (with batch debounce)
  useEffect(() => {
    let batchTimer: ReturnType<typeof setTimeout> | null = null;
    let pendingBatch: StartupAction | null = null;

    const flushBatch = () => {
      batchTimer = null;
      if (!pendingBatch) return;
      const toRun = pendingBatch;
      pendingBatch = null;
      void dispatchIncomingAction(toRun);
    };

    const queueBatch = (incoming: StartupAction) => {
      if (!incoming || incoming.paths.length === 0) return;
      if (pendingBatch && pendingBatch.action === incoming.action) {
        const seen = new Set(pendingBatch.paths.map((p) => p.toLowerCase()));
        for (const p of incoming.paths) {
          const key = p.toLowerCase();
          if (!seen.has(key)) {
            seen.add(key);
            pendingBatch.paths.push(p);
          }
        }
      } else {
        if (pendingBatch) {
          if (batchTimer) clearTimeout(batchTimer);
          const prev = pendingBatch;
          pendingBatch = null;
          void dispatchIncomingAction(prev);
        }
        pendingBatch = { action: incoming.action, paths: [...incoming.paths] };
      }
      if (batchTimer) clearTimeout(batchTimer);
      batchTimer = setTimeout(flushBatch, 180);
    };

    const unlistenSingleInstance = listen<StartupAction>("single-instance-action", (event) => {
      queueBatch(event.payload);
    });

    void (async () => {
      const [drv, paths, sett, cm, link, ver] = await Promise.all([
        api.listDrives(),
        api.getDefaultPaths(),
        api.getDesktopSettings(),
        api.getContextMenuStatus(),
        api.getLinkStatus(),
        api.getAppVersion().catch(() => "3.2.0"),
      ]);
      setDrives(drv);
      setDefaultPaths(paths);
      setSettings(sett);
      setContextMenuEnabled(cm);
      setLinkStatus(link);
      setAppVersion(ver);
      void api.applyWindowSurface(sett.surface || "dark").catch(() => {});
      void refreshHubActive();

      await unlistenSingleInstance;
      const startup = await api.getStartupAction();
      if (startup && startup.paths.length > 0) {
        void dispatchIncomingAction(startup, sett, link);
      } else {
        // Offer to resume any unfinished batch extract queue from a prior crash/close
        try {
          const raw = localStorage.getItem("rustyzip.pendingBatchExtract");
          if (raw) {
            const saved = JSON.parse(raw);
            if (Array.isArray(saved) && saved.length > 0) {
              const resume = await confirm(
                `Resume unfinished batch extract (${saved.length} archive(s) remaining)?`,
                {
                  title: "Unfinished Batch Extract",
                  kind: "info",
                  okLabel: "Resume",
                  cancelLabel: "Discard",
                }
              );
              localStorage.removeItem("rustyzip.pendingBatchExtract");
              if (resume) {
                void dispatchIncomingAction({ action: "extract", paths: saved }, sett, link);
              }
            } else {
              localStorage.removeItem("rustyzip.pendingBatchExtract");
            }
          }
        } catch {
          // ignore corrupted storage
        }
      }
    })();

    return () => {
      if (batchTimer) clearTimeout(batchTimer);
      void unlistenSingleInstance.then((u) => u());
    };
  }, [dispatchIncomingAction, refreshHubActive]);

  // Listen to LinkEvents emitted from Rust LinkServer
  useEffect(() => {
    const unlistenPromise = listen<Record<string, unknown> | null>("link-event", (event) => {
      void refreshLinkStatus();
      const payload = event.payload;
      if (
        payload &&
        typeof payload === "object" &&
        payload.type === "transferCompleted" &&
        payload.direction === "incoming" &&
        typeof payload.savedPath === "string" &&
        payload.savedPath.length > 0
      ) {
        const txId = typeof payload.id === "string" ? payload.id : payload.savedPath;
        if (!seenIncomingToastIdsRef.current.has(txId)) {
          seenIncomingToastIdsRef.current.add(txId);
          const savedPath = payload.savedPath;
          const fileName =
            typeof payload.fileName === "string" ? payload.fileName : getBaseName(savedPath);
          notify(`Received ${fileName} from phone`, false, [
            { label: "Open in App", onClick: () => openPathInApp(savedPath) },
            { label: "Open Folder", onClick: () => void api.openInExplorer(savedPath) },
          ]);
        }
      }
    });
    const unlistenHub = listen("hub-status-changed", () => {
      void refreshHubActive();
    });
    return () => {
      void unlistenPromise.then((u) => u());
      void unlistenHub.then((u) => u());
    };
  }, [notify, openPathInApp, refreshHubActive, refreshLinkStatus]);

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
        notify(formatFriendlyError(err), true);
      } finally {
        setActiveJob(null);
      }
    },
    [handleJobProgress, notify, refreshLinkStatus]
  );
  handleSendToPhoneAddrRef.current = handleSendToPhoneAddr;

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
        } else if (activeTabRef.current === "archives" && openedArchivePathRef.current) {
          void archivesViewRef.current?.addPathsFromDrop(paths);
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

  // Close-window guard while active job is running
  useEffect(() => {
    const win = getCurrentWindow();
    const unlistenPromise = win.onCloseRequested(async (event) => {
      const runningJob = activeJobRef.current;
      if (!runningJob) return;
      const ok = await confirm(
        `"${runningJob.title}" is currently running. Cancel the operation and close RustyZip?`,
        {
          title: "Operation in Progress",
          kind: "warning",
          okLabel: "Cancel & Close",
          cancelLabel: "Keep Running",
        }
      );
      if (!ok) {
        event.preventDefault();
      } else {
        void api.cancelActiveJob();
      }
    });

    return () => {
      void unlistenPromise.then((u) => u());
    };
  }, []);

  // Global Windows keyboard shortcuts
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const isCtrlOrMeta = e.ctrlKey || e.metaKey;
      const lowerKey = e.key.toLowerCase();

      if (isCtrlOrMeta && lowerKey === "k") {
        e.preventDefault();
        setIsCommandPaletteOpen((prev) => !prev);
        return;
      }

      const target = e.target as HTMLElement | null;
      const inInput =
        Boolean(target) &&
        (["INPUT", "TEXTAREA", "SELECT"].includes(target!.tagName) ||
          target!.isContentEditable);

      if (e.key === "Escape") {
        if (documentViewerTarget) {
          e.preventDefault();
          setDocumentViewerTarget(null);
          return;
        }
        if (isCommandPaletteOpen) {
          e.preventDefault();
          setIsCommandPaletteOpen(false);
          return;
        }
        if (deleteConfirmPaths) {
          e.preventDefault();
          setDeleteConfirmPaths(null);
          return;
        }
        if (convertModalPaths) {
          e.preventDefault();
          setConvertModalPaths(null);
          return;
        }
        if (shareModalPaths) {
          e.preventDefault();
          setShareModalPaths(null);
          return;
        }
        if (compressModalPaths) {
          e.preventDefault();
          setCompressModalPaths(null);
          return;
        }
        if (extractModalPath) {
          e.preventDefault();
          setExtractModalPath(null);
          return;
        }
        if (showPairModal) {
          e.preventDefault();
          setShowPairModal(false);
          return;
        }
        if (filesViewRef.current?.closeMenus()) {
          e.preventDefault();
          return;
        }
        if (archivesViewRef.current?.closeMenus()) {
          e.preventDefault();
          return;
        }
        if (!inInput) {
          if (activeTab === "files") {
            filesViewRef.current?.clearSelection();
          } else if (activeTab === "archives") {
            archivesViewRef.current?.clearSelection();
          }
        }
        return;
      }

      if (inInput) return;

      const hasModalOpen = Boolean(
        documentViewerTarget ||
          isCommandPaletteOpen ||
          compressModalPaths ||
          extractModalPath ||
          convertModalPaths ||
          shareModalPaths ||
          deleteConfirmPaths ||
          showPairModal ||
          filesViewRef.current?.hasOpenOverlay() ||
          archivesViewRef.current?.hasOpenOverlay()
      );
      if (hasModalOpen) return;

      if (isCtrlOrMeta && lowerKey === "a") {
        if (activeTab === "files" && filesCurrentPath) {
          e.preventDefault();
          filesViewRef.current?.selectAll();
        } else if (activeTab === "archives" && openedArchivePath) {
          e.preventDefault();
          archivesViewRef.current?.selectAll();
        }
        return;
      }

      if (isCtrlOrMeta && lowerKey === "f") {
        if (activeTab === "files" && filesCurrentPath) {
          e.preventDefault();
          filesViewRef.current?.focusSearch();
        } else if (activeTab === "archives") {
          e.preventDefault();
          archivesViewRef.current?.focusSearch();
        }
        return;
      }

      if (e.key === "Delete") {
        if (activeTab === "files" && filesCurrentPath && selectedFileItems.length > 0) {
          e.preventDefault();
          filesViewRef.current?.triggerDelete();
        } else if (
          activeTab === "archives" &&
          openedArchivePath &&
          selectedArchiveEntries.length > 0
        ) {
          e.preventDefault();
          archivesViewRef.current?.triggerDelete();
        }
        return;
      }

      if (e.key === "F2") {
        if (activeTab === "files" && filesCurrentPath && selectedFileItems.length === 1) {
          e.preventDefault();
          filesViewRef.current?.triggerRename();
        } else if (
          activeTab === "archives" &&
          openedArchivePath &&
          selectedArchiveEntries.length === 1
        ) {
          e.preventDefault();
          archivesViewRef.current?.triggerRename();
        }
        return;
      }

      if (e.key === "Backspace") {
        if (activeTab === "files" && filesCurrentPath) {
          e.preventDefault();
          filesViewRef.current?.goUp();
        } else if (activeTab === "archives" && openedArchivePath) {
          e.preventDefault();
          archivesViewRef.current?.goUp();
        }
        return;
      }

      if (e.key === "Enter") {
        if (target && (target.tagName === "BUTTON" || target.tagName === "A")) {
          return;
        }
        if (activeTab === "files") {
          e.preventDefault();
          filesViewRef.current?.triggerOpenSelected();
        } else if (activeTab === "archives") {
          e.preventDefault();
          archivesViewRef.current?.triggerOpenSelected();
        }
      }
    };

    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [
    activeTab,
    compressModalPaths,
    convertModalPaths,
    deleteConfirmPaths,
    documentViewerTarget,
    extractModalPath,
    filesCurrentPath,
    isCommandPaletteOpen,
    openedArchivePath,
    selectedArchiveEntries.length,
    selectedFileItems.length,
    shareModalPaths,
    showPairModal,
  ]);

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
        const outPath = res.outputPath ?? req.outputPath;
        const deletedCount = res.deletedSourceCount ?? 0;
        const deletedSuffix =
          deletedCount > 0
            ? ` • ${deletedCount} source item(s) ${req.shredSourceFiles ? "shredded" : "deleted"}`
            : "";
        notify(
          `Created ${getBaseName(outPath)} (${
            res.fileCount ?? 0
          } files · ${formatBytes(res.outputSize ?? 0)}${
            res.verified ? " · Verified" : ""
          })${deletedSuffix}`,
          false,
          [
            { label: "Open in App", onClick: () => openPathInApp(outPath) },
            { label: "Open Folder", onClick: () => void api.openInExplorer(outPath) },
          ]
        );
        if (deletedCount > 0) {
          const deletedSet = new Set(req.inputPaths.map((p) => p.toLowerCase()));
          setSelectedFileItems((prev) =>
            prev.filter((it) => !deletedSet.has(it.path.toLowerCase()))
          );
        }
        filesViewRef.current?.refresh();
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
  handleExtractHereRef.current = handleExtractHere;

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
        const destTarget = res.extractedPath ?? opts.destDir;
        notify(
          `Extracted ${res.extractedCount ?? 0} file(s)${
            res.healed && res.healMessage ? ` (${res.healMessage})` : ""
          }`,
          false,
          [{ label: "Open Folder", onClick: () => void api.openInExplorer(destTarget) }]
        );
        filesViewRef.current?.refresh();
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

  const handleStartConvert = async (req: ConvertArchiveRequest) => {
    setConvertModalPaths(null);
    if (req.srcPaths.length === 0) return;

    let succeeded = 0;
    let failed = 0;
    let cancelled = false;
    let lastOut = "";

    try {
      for (let i = 0; i < req.srcPaths.length; i++) {
        const srcPath = req.srcPaths[i];
        const destPath =
          req.srcPaths.length === 1 && req.destPath
            ? req.destPath
            : buildConvertedOutputPath(srcPath, req.targetFormat, req.destDir);

        const jobTitle =
          req.srcPaths.length > 1
            ? `Converting (${i + 1}/${req.srcPaths.length}) to .${req.targetFormat}`
            : `Converting to .${req.targetFormat}`;

        setActiveJob({
          title: jobTitle,
          phase: "extract",
          current: 0,
          total: 100,
          message: getBaseName(srcPath),
          cancellable: true,
        });

        try {
          const res = await api.convertArchive(
            {
              srcPath,
              destPath,
              targetFormat: req.targetFormat,
              mode: req.mode,
              srcPassword: req.srcPassword,
              dstPassword: req.dstPassword,
              recoveryPercent: req.recoveryPercent,
              deleteSourceAfterVerify: req.deleteSourceAfterVerify,
            },
            (p) => handleJobProgress(jobTitle, p)
          );

          if (res.cancelled) {
            cancelled = true;
            break;
          }
          if (res.ok) {
            succeeded += 1;
            lastOut = res.outputPath ?? destPath;
            if (
              req.deleteSourceAfterVerify &&
              openedArchivePath &&
              openedArchivePath.toLowerCase() === srcPath.toLowerCase()
            ) {
              setOpenedArchivePath(null);
            }
          } else {
            failed += 1;
            if (req.srcPaths.length === 1) {
              notify(res.error ?? "Conversion failed", true);
            }
          }
        } catch (err) {
          failed += 1;
          if (req.srcPaths.length === 1) {
            notify(String(err), true);
          }
        }
      }

      if (cancelled) {
        notify(`Conversion cancelled (${succeeded} completed)`);
      } else if (req.srcPaths.length === 1 && succeeded === 1) {
        const finalOut = lastOut;
        notify(
          `Converted to ${getBaseName(finalOut)} (.${req.targetFormat}) · Verified`,
          false,
          finalOut
            ? [
                { label: "Open in App", onClick: () => openPathInApp(finalOut) },
                { label: "Open Folder", onClick: () => void api.openInExplorer(finalOut) },
              ]
            : undefined
        );
      } else if (failed > 0 && succeeded > 0) {
        notify(`Converted ${succeeded} archive(s), ${failed} failed`, true);
      } else if (failed > 0 && req.srcPaths.length > 1) {
        notify(`All ${failed} conversions failed`, true);
      } else if (succeeded > 0) {
        const finalOut = lastOut;
        notify(
          `Converted ${succeeded} archive(s) to .${req.targetFormat}`,
          false,
          finalOut
            ? [{ label: "Open Folder", onClick: () => void api.openInExplorer(finalOut) }]
            : undefined
        );
      }

      filesViewRef.current?.refresh();
      archivesViewRef.current?.refresh();
      await refreshSettings();
    } finally {
      setActiveJob(null);
    }
  };

  const handleConfirmAppDelete = async () => {
    if (!deleteConfirmPaths || deleteConfirmPaths.length === 0) return;
    setDeletingLocal(true);
    try {
      const count = await api.deleteLocalPaths(deleteConfirmPaths);
      notify(`Deleted ${count} item${count === 1 ? "" : "s"}`);
      const deletedSet = new Set(deleteConfirmPaths.map((p) => p.toLowerCase()));
      if (openedArchivePath && deletedSet.has(openedArchivePath.toLowerCase())) {
        setOpenedArchivePath(null);
      }
      if (inspectorArchive && deletedSet.has(inspectorArchive.path.toLowerCase())) {
        setInspectorArchive(null);
      }
      setSelectedFileItems((prev) =>
        prev.filter((it) => !deletedSet.has(it.path.toLowerCase()))
      );
      setDeleteConfirmPaths(null);
      filesViewRef.current?.refresh();
      archivesViewRef.current?.refresh();
    } catch (err) {
      notify(String(err), true);
    } finally {
      setDeletingLocal(false);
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
      notify(formatFriendlyError(err), true);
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
      const isOpenInArchives =
        activeTab === "archives" &&
        Boolean(openedArchivePath && openedArchivePath === inspectorArchive.path);
      return {
        kind: "archive",
        ...inspectorArchive,
        isOpen: isOpenInArchives,
        editable: isOpenInArchives ? openArchiveEditable : undefined,
        selectedEntries: isOpenInArchives ? selectedArchiveEntries : undefined,
      };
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
    filesViewRef.current?.refresh();
    archivesViewRef.current?.refresh();
    notify("Refreshed");
  };

  const progressPct =
    activeJob && activeJob.total > 0
      ? Math.min(100, Math.round((activeJob.current / activeJob.total) * 100))
      : 0;

  return (
    <div
      data-rz-shell="true"
      className="h-screen w-screen bg-[var(--bg-app)] text-[#F1F3F5] flex flex-col overflow-hidden transition-colors duration-150"
    >
      {/* Custom Frameless Title Bar (38px) */}
      <TitleBar
        appVersion={appVersion}
        onOpenCommandPalette={() => setIsCommandPaletteOpen(true)}
      />

      {/* Main 3-Pane Workspace */}
      <div className="flex-1 min-h-0 flex overflow-hidden">
        {/* Left Navigation Sidebar (216px) */}
        <Sidebar
          activeTab={activeTab}
          onSelectTab={setActiveTab}
          drives={drives}
          openPath={activeTab === "files" ? filesCurrentPath : null}
          onOpenDrive={(drv) => {
            setSelectedDrive(drv);
            setSelectedFileItems([]);
            setFilesCurrentPath(drv.mountPoint);
            setActiveTab("files");
          }}
          linkStatus={linkStatus}
          phonePillRef={phonePillRef}
          isPhoneDropHovered={isPhonePillDropHovered}
          onPhoneDropHoverChange={setIsPhonePillDropHovered}
          onDropPathsToPhone={(paths) => void handleSendPathsToDefaultPhone(paths)}
        />

        {/* Center Main Canvas */}
        <main
          data-rz-main-canvas="true"
          className="flex-1 min-w-0 flex flex-col bg-[var(--bg-app)] transition-colors duration-150"
        >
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
              ref={archivesViewRef}
              viewMode={viewMode}
              openedArchivePath={openedArchivePath}
              isNativeDropHovering={isNativeDropHovering && !isPhonePillDropHovered}
              defaultScanRoots={
                defaultPaths
                  ? [defaultPaths.downloadsDir, defaultPaths.desktopDir, defaultPaths.documentsDir]
                  : []
              }
              onOpenArchivePath={(p) => {
                setOpenedArchivePath(p);
                if (p) setInspectorArchive({ path: p, name: getBaseName(p) });
              }}
              onOpenDocument={(target) => setDocumentViewerTarget(target)}
              onSelectArchiveForInspector={(item) => setInspectorArchive(item)}
              onSelectedEntriesChange={(entries, editable) => {
                setSelectedArchiveEntries(entries);
                setOpenArchiveEditable(editable);
              }}
              onExtractAllPrompt={(p) => setExtractModalPath(p)}
              onNotify={notify}
            />
          )}

          {activeTab === "files" && (
            <FilesView
              ref={filesViewRef}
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
              onOpenDocument={(target) => setDocumentViewerTarget(target)}
              onCompressPaths={(paths, fmt) => {
                setCompressModalFormat(fmt || settings.defaultFormat || "rzx");
                setCompressModalPaths(paths);
              }}
              onExtractHere={(p) => void handleExtractHere(p)}
              onConvertArchives={(paths) => setConvertModalPaths(paths)}
              onSendToPhone={(paths) => void handleSendPathsToDefaultPhone(paths)}
              onShareViaLink={handleShareViaLink}
              onNotify={notify}
            />
          )}

          {activeTab === "phone-link" && (
            <PhoneLinkView
              linkStatus={linkStatus}
              discoveredDevices={discoveredDevices}
              discovering={discoveringPhones}
              showPairModal={showPairModal}
              phoneModePreset={settings.phoneModePreset ?? "1280x720"}
              onChangePhoneModePreset={async (preset) => {
                const next: DesktopSettings = {
                  ...settingsRef.current,
                  phoneModePreset: preset,
                };
                setSettings(next);
                try {
                  const saved = await api.saveDesktopSettings(next);
                  setSettings(saved);
                } catch (err) {
                  notify(formatFriendlyError(err), true);
                }
              }}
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
              onOpenInApp={openPathInApp}
              shareStatus={shareStatus}
              shareDraft={shareDraft}
              onChangeShareDraft={setShareDraft}
              onShareStatusChanged={setShareStatus}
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
              appVersion={appVersion}
              updateInfo={updateInfo}
              updateError={updateError}
              addonUpdates={addonUpdates}
              checkingUpdates={checkingUpdates}
              updatingAddonIds={updatingAddonIds}
              addonUpdateProgress={addonUpdateProgress}
              onCheckAllUpdates={handleCheckAllUpdates}
              onUpdateAddon={handleUpdateAddon}
              onUpdateAllAddons={handleUpdateAllAddons}
              onClearUpdateError={() => setUpdateError(null)}
              onSaveSettings={async (next) => {
                const saved = await api.saveDesktopSettings(next);
                setSettings(saved);
                notify("Settings saved");
              }}
              onSelectSurface={handleSelectSurface}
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
              onNotify={notify}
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
        onConvertArchives={(paths) => setConvertModalPaths(paths)}
        onOpenCompressModal={(paths, fmt) => {
          setCompressModalFormat(fmt || settings.defaultFormat || "rzx");
          setCompressModalPaths(paths);
        }}
        onReadDocument={(p) =>
          setDocumentViewerTarget({ mode: "local", path: p, name: getBaseName(p) })
        }
        onDeleteLocalPaths={(paths) => setDeleteConfirmPaths(paths)}
        onRenameLocalPath={() => filesViewRef.current?.triggerRename()}
        onExtractSelectedArchiveEntries={() =>
          archivesViewRef.current?.triggerExtractSelected()
        }
        onDeleteSelectedArchiveEntries={() =>
          archivesViewRef.current?.triggerDelete()
        }
        onRenameSelectedArchiveEntry={() =>
          archivesViewRef.current?.triggerRename()
        }
        onSendToPhone={(paths) => void handleSendPathsToDefaultPhone(paths)}
        onShareViaLink={handleShareViaLink}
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
      <CommandPalette
        open={isCommandPaletteOpen}
        activeTab={activeTab}
        currentSurface={settings.surface || "dark"}
        remoteHubActive={remoteHubActive}
        recentArchives={settings.recentArchives}
        onClose={() => setIsCommandPaletteOpen(false)}
        onNavigateTab={setActiveTab}
        onToggleRemoteHub={() => void handleToggleRemoteHubFromPalette()}
        onSelectSurface={(surf) => void handleSelectSurface(surf)}
        onOpenArchive={(p) => openPathInApp(p)}
        onCompressFiles={async () => {
          const paths = await pickFiles(true);
          if (paths.length > 0) {
            setCompressModalFormat(settings.defaultFormat || "rzx");
            setCompressModalPaths(paths);
          }
        }}
        onConvertArchive={async () => {
          const paths = await pickArchiveFiles(true);
          if (paths.length > 0) {
            setConvertModalPaths(paths);
          }
        }}
      />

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

      {convertModalPaths && (
        <ConvertModal
          initialSourcePaths={convertModalPaths}
          defaultMode={settings.defaultMode}
          onClose={() => setConvertModalPaths(null)}
          onStartConvert={(req) => void handleStartConvert(req)}
        />
      )}

      {shareModalPaths && (
        <ShareModal
          status={shareStatus}
          draft={shareModalPaths}
          onChangeDraft={setShareModalPaths}
          onStatusChanged={setShareStatus}
          onNotify={notify}
          onClose={() => setShareModalPaths(null)}
        />
      )}

      {deleteConfirmPaths && (
        <ConfirmDeleteModal
          title="Delete Local Item(s)"
          message={`Permanently delete ${deleteConfirmPaths.length} selected item${
            deleteConfirmPaths.length === 1 ? "" : "s"
          }? This removes files and folders directly without moving them to the Recycle Bin.`}
          items={deleteConfirmPaths.map((p) => getBaseName(p))}
          confirmLabel={`Delete (${deleteConfirmPaths.length})`}
          busy={deletingLocal}
          onCancel={() => setDeleteConfirmPaths(null)}
          onConfirm={() => void handleConfirmAppDelete()}
        />
      )}

      {documentViewerTarget && (
        <DocumentViewerModal
          target={documentViewerTarget}
          onClose={() => setDocumentViewerTarget(null)}
          onNotify={notify}
        />
      )}

      {/* Toast Notification */}
      {toast && (
        <div
          className={`fixed bottom-4 right-[272px] z-50 max-w-md px-4 py-2.5 rounded-xl border shadow-xl flex flex-wrap items-center gap-2.5 text-[12px] font-medium rz-toast-in ${
            toast.isError
              ? "bg-[#27181B] border-red-500/40 text-red-200"
              : "bg-[#1E2026] border-[#2A2D36] text-[#F1F3F5]"
          }`}
        >
          <span className="flex-1 min-w-[160px]">{toast.text}</span>
          {toast.actions && toast.actions.length > 0 && (
            <div className="flex items-center gap-1.5 shrink-0">
              {toast.actions.map((action) => (
                <button
                  key={action.label}
                  type="button"
                  onClick={() => {
                    setToast(null);
                    action.onClick();
                  }}
                  className="px-2.5 py-1 rounded-lg bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 border border-[var(--accent)]/35 text-[var(--accent)] text-[11px] font-semibold cursor-pointer transition-colors duration-150"
                >
                  {action.label}
                </button>
              ))}
            </div>
          )}
          <button
            type="button"
            onClick={() => setToast(null)}
            className="text-[#8B93A4] hover:text-white cursor-pointer shrink-0 transition-colors duration-150"
          >
            <X className="w-3.5 h-3.5" />
          </button>
        </div>
      )}
      </div>
    </div>
  );
}

export default App;
