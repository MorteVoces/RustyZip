import { Channel, invoke } from "@tauri-apps/api/core";
import { open, save } from "@tauri-apps/plugin-dialog";
import type {
  AddonUpdateInfo,
  ArchiveEntry,
  CompressProRequest,
  CompressProResult,
  DefaultPathsInfo,
  DesktopSettings,
  DiscoveredArchiveItem,
  DiscoveredDevice,
  DisplayModeStatus,
  TouchPrefs,
  DocumentContent,
  DriveInfo,
  DuplicateScanResult,
  ExtractProResult,
  FileSearchBatch,
  FsEntry,
  HubServiceSelection,
  LinkConfig,
  LinkStatusResponse,
  ListArchiveResult,
  ProgressPayload,
  ReadEntryTextResult,
  RemoteArchiveItem,
  RemoteHubStatus,
  RepairArchiveResult,
  SearchArchivesResult,
  ShareStatus,
  ShredResult,
  StartupAction,
  SurfaceMode,
  TestArchiveResult,
  TransferRecord,
  TrustedPeer,
} from "../types/rustyzip";

export const RUSTYZIP_DRAG_MIME = "application/x-rustyzip-paths";

export function formatFriendlyError(err: unknown): string {
  const raw = (err instanceof Error ? err.message : String(err)).trim();
  const lower = raw.toLowerCase();
  if (
    lower.includes("os error 10061") ||
    lower.includes("actively refused") ||
    lower.includes("connection refused")
  ) {
    return "Could not reach phone — make sure RustyZip is open on your phone and PC Link is ON.";
  }
  if (lower.includes("server_nonce")) {
    return "Pairing handshake failed — make sure RustyZip is open on both devices on the same network, then try again.";
  }
  if (
    lower.includes("timed out") ||
    lower.includes("os error 10060") ||
    lower.includes("connection timed out")
  ) {
    if (lower.includes("tailscale")) {
      return raw;
    }
    return "Connection timed out — make sure RustyZip is open on your phone, PC Link is ON, and both devices can reach each other.";
  }
  return raw;
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  const units = ["B", "KB", "MB", "GB", "TB"];
  const idx = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
  const val = bytes / Math.pow(1024, idx);
  return `${val >= 100 || idx === 0 ? val.toFixed(0) : val >= 10 ? val.toFixed(1) : val.toFixed(2)} ${units[idx]}`;
}

export function formatSpeed(bytesPerSec: number): string {
  if (!Number.isFinite(bytesPerSec) || bytesPerSec <= 0) return "0 MB/s";
  const mb = bytesPerSec / (1024 * 1024);
  if (mb >= 1) return `${mb.toFixed(1)} MB/s`;
  return `${(bytesPerSec / 1024).toFixed(0)} KB/s`;
}

export function formatTimeAgo(ms: number): string {
  if (!ms) return "—";
  const diff = Math.max(0, Date.now() - ms);
  const sec = Math.floor(diff / 1000);
  if (sec < 60) return "Just now";
  const min = Math.floor(sec / 60);
  if (min < 60) return `${min}m ago`;
  const hr = Math.floor(min / 60);
  if (hr < 24) return `${hr}h ago`;
  const days = Math.floor(hr / 24);
  if (days < 30) return `${days}d ago`;
  return new Date(ms).toLocaleDateString();
}

export function getBaseName(p: string): string {
  const clean = p.replace(/[\\/]+$/, "");
  const parts = clean.split(/[\\/]/);
  return parts[parts.length - 1] || p;
}

/** Words that must all appear in a name. Keep in step with `search_terms` in search_commands.rs. */
export function searchTerms(query: string): string[] {
  return query.toLowerCase().split(/[\s*]+/).filter(Boolean);
}

export function getParentDir(p: string): string {
  const clean = p.replace(/[\\/]+$/, "");
  const idx = Math.max(clean.lastIndexOf("\\"), clean.lastIndexOf("/"));
  if (idx <= 0) return clean;
  if (idx === 2 && clean[1] === ":") return `${clean.slice(0, 3)}`;
  return clean.slice(0, idx);
}

export function stripArchiveExtension(name: string): string {
  const lower = name.toLowerCase();
  const suffixes = [
    ".tar.gz",
    ".tar.bz2",
    ".tar.xz",
    ".tar.zst",
    ".rzx",
    ".zip",
    ".7z",
    ".rar",
    ".tar",
    ".tgz",
    ".txz",
    ".tzst",
    ".tbz2",
    ".iso",
    ".gz",
    ".bz2",
    ".xz",
    ".zst",
  ];
  for (const s of suffixes) {
    if (lower.endsWith(s) && name.length > s.length) {
      return name.slice(0, name.length - s.length);
    }
  }
  const dot = name.lastIndexOf(".");
  return dot > 0 ? name.slice(0, dot) : name;
}

export function isArchivePath(p: string): boolean {
  const lower = p.toLowerCase();
  const effective = lower.endsWith(".001") ? lower.slice(0, -4) : lower;
  return [
    ".rzx",
    ".zip",
    ".7z",
    ".rar",
    ".tar",
    ".tar.gz",
    ".tgz",
    ".tar.bz2",
    ".tbz2",
    ".tbz",
    ".tar.xz",
    ".txz",
    ".tar.zst",
    ".tzst",
    ".gz",
    ".bz2",
    ".xz",
    ".zst",
    ".iso",
    ".cbz",
    ".cbr",
    ".jar",
    ".apk",
    ".xapk",
  ].some((ext) => effective.endsWith(ext));
}

export function isEditableArchivePath(p: string): boolean {
  const lower = p.toLowerCase();
  return lower.endsWith(".zip") || lower.endsWith(".rzx");
}

export function joinWinPath(dir: string, name: string): string {
  if (!dir) return name;
  const sep = dir.endsWith("\\") || dir.endsWith("/") ? "" : "\\";
  return `${dir}${sep}${name}`;
}

export function buildConvertedOutputPath(
  srcPath: string,
  targetFormat: string,
  destDir?: string | null
): string {
  const dir = destDir && destDir.trim() ? destDir.trim() : getParentDir(srcPath);
  const stem = stripArchiveExtension(getBaseName(srcPath));
  const fmt = targetFormat.replace(/^\./, "").toLowerCase();
  let candidate = joinWinPath(dir, `${stem}.${fmt}`);
  if (candidate.toLowerCase() === srcPath.trim().toLowerCase()) {
    candidate = joinWinPath(dir, `${stem}_converted.${fmt}`);
  }
  return candidate;
}

export function isPdfPath(p: string): boolean {
  return p.toLowerCase().trim().endsWith(".pdf");
}

export function isDocumentPath(p: string): boolean {
  const lower = p.toLowerCase().trim();
  return [
    ".pdf",
    ".docx",
    ".xlsx",
    ".xls",
    ".xlsm",
    ".xlsb",
    ".ods",
    ".csv",
    ".tsv",
    ".pptx",
    ".md",
    ".markdown",
  ].some((ext) => lower.endsWith(ext));
}

export function isImagePreviewable(name: string): boolean {
  const lower = name.toLowerCase();
  return [".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".svg", ".ico"].some((e) =>
    lower.endsWith(e)
  );
}

export function isTextPreviewable(name: string): boolean {
  const lower = name.toLowerCase();
  return [
    ".txt",
    ".md",
    ".json",
    ".toml",
    ".yaml",
    ".yml",
    ".xml",
    ".html",
    ".css",
    ".js",
    ".ts",
    ".tsx",
    ".jsx",
    ".rs",
    ".py",
    ".kt",
    ".java",
    ".c",
    ".cpp",
    ".h",
    ".go",
    ".sh",
    ".ps1",
    ".bat",
    ".ini",
    ".cfg",
    ".conf",
    ".log",
    ".csv",
    ".sql",
    ".env",
    ".gitignore",
    "license",
    "readme",
  ].some((e) => lower.endsWith(e) || lower === e);
}

// Dialog helpers
export async function pickFiles(multiple = true): Promise<string[]> {
  const res = await open({ multiple, directory: false });
  if (!res) return [];
  return Array.isArray(res) ? res : [res];
}

export async function pickArchiveFile(): Promise<string | null> {
  const res = await pickArchiveFiles(false);
  return res[0] ?? null;
}

export async function pickArchiveFiles(multiple = true): Promise<string[]> {
  const res = await open({
    multiple,
    directory: false,
    filters: [
      {
        name: "Archives",
        extensions: [
          "rzx",
          "zip",
          "7z",
          "rar",
          "tar",
          "gz",
          "tgz",
          "xz",
          "bz2",
          "zst",
          "iso",
          "cbz",
          "cbr",
          "001",
        ],
      },
      { name: "All Files", extensions: ["*"] },
    ],
  });
  if (!res) return [];
  return Array.isArray(res) ? res : [res];
}

export async function pickFolder(title = "Select Folder"): Promise<string | null> {
  const res = await open({ multiple: false, directory: true, title });
  return typeof res === "string" ? res : null;
}

export async function pickSaveArchivePath(defaultPath: string, format: string): Promise<string | null> {
  const fmt = format.toLowerCase().replace(/^\./, "");
  const extensions =
    fmt === "tar.zst"
      ? ["tar.zst", "tzst"]
      : fmt === "tar.gz"
      ? ["tar.gz", "tgz"]
      : [fmt.split(".")[0]];
  const res = await save({
    defaultPath,
    filters: [{ name: `${fmt.toUpperCase()} Archive`, extensions }],
  });
  return res ?? null;
}

// Tauri backend wrappers
export const api = {
  listDrives: () => invoke<DriveInfo[]>("list_drives"),

  listDirectory: (path: string) => invoke<FsEntry[]>("list_directory", { path }),

  /** Hits arrive through onBatch; the last batch has `done` set. Starting a search stops the previous one. */
  searchFiles: (
    root: string,
    query: string,
    onBatch: (batch: FileSearchBatch) => void
  ) => {
    const channel = new Channel<FileSearchBatch>();
    channel.onmessage = onBatch;
    return invoke<void>("search_files_cmd", { root, query, onBatch: channel });
  },

  cancelFileSearch: () => invoke<void>("cancel_file_search_cmd"),

  openInExplorer: (path: string) => invoke<void>("open_in_explorer_cmd", { path }),

  deleteLocalPaths: (paths: string[]) =>
    invoke<number>("delete_local_paths_cmd", { paths }),

  renameLocalPath: (path: string, newName: string) =>
    invoke<string>("rename_local_path_cmd", { path, newName }),

  scanFolderArchives: (roots: string[]) =>
    invoke<DiscoveredArchiveItem[]>("scan_folder_archives_cmd", { roots }),

  compressPro: (
    request: CompressProRequest,
    onProgress: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = onProgress;
    return invoke<CompressProResult>("compress_pro_cmd", {
      request,
      onProgress: channel,
    });
  },

  listArchive: (path: string, password: string | null = null) =>
    invoke<ListArchiveResult>("list_archive_cmd", { path, password }),

  extractAll: (
    path: string,
    destDir: string,
    password: string | null,
    autoHeal: boolean,
    overwrite: boolean,
    onProgress: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = onProgress;
    return invoke<ExtractProResult>("extract_all_cmd", {
      path,
      destDir,
      password,
      autoHeal,
      overwrite,
      onProgress: channel,
    });
  },

  extractSingle: (
    path: string,
    entryPath: string,
    destDir: string,
    password: string | null = null
  ) =>
    invoke<string>("extract_single_cmd", {
      path,
      entryPath,
      destDir,
      password,
    }),

  extractSelected: (
    archivePath: string,
    entryPaths: string[],
    destDir: string,
    password: string | null = null,
    overwrite = true
  ) =>
    invoke<string[]>("extract_selected_cmd", {
      archivePath,
      entryPaths,
      destDir,
      password,
      overwrite,
    }),

  readEntryText: (
    path: string,
    entryPath: string,
    password: string | null = null,
    maxBytes = 512 * 1024
  ) =>
    invoke<ReadEntryTextResult>("read_entry_text_cmd", {
      path,
      entryPath,
      password,
      maxBytes,
    }),

  readEntryPreviewImage: (
    path: string,
    entryPath: string,
    password: string | null = null
  ) =>
    invoke<string>("read_entry_preview_image_cmd", {
      path,
      entryPath,
      password,
    }),

  modifyArchive: (
    path: string,
    addPaths: string[],
    deleteEntries: string[],
    renameMap: Record<string, string>,
    password: string | null = null
  ) =>
    invoke<number>("modify_archive_cmd", {
      path,
      addPaths,
      deleteEntries,
      renameMap,
      password,
    }),

  modifyZip: (
    path: string,
    addPaths: string[],
    deleteEntries: string[],
    renameMap: Record<string, string>,
    password: string | null = null
  ) =>
    invoke<number>("modify_zip_cmd", {
      path,
      addPaths,
      deleteEntries,
      renameMap,
      password,
    }),

  testArchive: (path: string, password: string | null = null) =>
    invoke<TestArchiveResult>("test_archive_cmd", { path, password }),

  repairArchive: (path: string) =>
    invoke<RepairArchiveResult>("repair_archive_cmd", { path }),

  generateRecovery: (path: string, recoveryPercent: number) =>
    invoke<string | null>("generate_recovery_cmd", { path, recoveryPercent }),

  convertArchive: (
    opts: {
      srcPath: string;
      destPath: string;
      targetFormat: string;
      mode: number;
      srcPassword: string | null;
      dstPassword: string | null;
      recoveryPercent: number;
      deleteSourceAfterVerify: boolean;
    },
    onProgress: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = onProgress;
    return invoke<CompressProResult>("convert_archive_cmd", {
      srcPath: opts.srcPath,
      destPath: opts.destPath,
      targetFormat: opts.targetFormat,
      mode: opts.mode,
      srcPassword: opts.srcPassword,
      dstPassword: opts.dstPassword,
      recoveryPercent: opts.recoveryPercent,
      deleteSourceAfterVerify: opts.deleteSourceAfterVerify,
      onProgress: channel,
    });
  },

  convertToRzx: (
    sourcePath: string,
    outputPath: string,
    mode: number,
    password: string | null,
    recoveryPercent: number,
    onProgress: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = onProgress;
    return invoke<CompressProResult>("convert_to_rzx_cmd", {
      sourcePath,
      outputPath,
      mode,
      password,
      recoveryPercent,
      onProgress: channel,
    });
  },

  cancelActiveJob: () => invoke<void>("cancel_active_job_cmd"),

  parseDocument: (path: string) =>
    invoke<DocumentContent>("parse_document_cmd", { path }),

  parseArchiveDocument: (
    archivePath: string,
    entryPath: string,
    password: string | null = null
  ) =>
    invoke<DocumentContent>("parse_archive_document_cmd", {
      archivePath,
      entryPath,
      password,
    }),

  readPdfBytes: (path: string) =>
    invoke<number[]>("read_pdf_bytes_cmd", { path }),

  readArchivePdfBytes: (
    archivePath: string,
    entryPath: string,
    password: string | null = null
  ) =>
    invoke<number[]>("read_archive_pdf_bytes_cmd", {
      archivePath,
      entryPath,
      password,
    }),

  openDocumentDefaultApp: (opts: {
    path?: string;
    archivePath?: string;
    entryPath?: string;
    password?: string | null;
  }) =>
    invoke<void>("open_document_default_app_cmd", {
      path: opts.path ?? null,
      archivePath: opts.archivePath ?? null,
      entryPath: opts.entryPath ?? null,
      password: opts.password ?? null,
    }),

  searchArchives: (roots: string[], query: string, maxResults = 250) =>
    invoke<SearchArchivesResult>("search_archives_cmd", {
      roots,
      query,
      maxResults,
    }),

  findDuplicates: (
    roots: string[],
    minSizeBytes: number,
    onProgress: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = onProgress;
    return invoke<DuplicateScanResult>("find_duplicates_cmd", {
      roots,
      minSizeBytes,
      onProgress: channel,
    });
  },

  shredPaths: (paths: string[], passes = 1) =>
    invoke<ShredResult>("shred_paths_cmd", { paths, passes }),

  getLinkStatus: () => invoke<LinkStatusResponse>("get_link_status_cmd"),

  startLinkServer: (config: LinkConfig | null = null) =>
    invoke<LinkStatusResponse>("start_link_server_cmd", { config }),

  stopLinkServer: () => invoke<LinkStatusResponse>("stop_link_server_cmd"),

  updateLinkConfig: (config: LinkConfig) =>
    invoke<LinkStatusResponse>("update_link_config_cmd", { config }),

  regenerateLinkCredentials: () =>
    invoke<LinkStatusResponse>("regenerate_link_credentials_cmd"),

  discoverPhones: (timeoutMs = 1100) =>
    invoke<DiscoveredDevice[]>("discover_phones_cmd", { timeoutMs }),

  pairPhone: (addr: string, pin: string, secretHex: string | null = null) =>
    invoke<TrustedPeer>("pair_phone_cmd", { addr, pin, secretHex }),

  pingPhone: (addr: string, secretHex = "") =>
    invoke<{ ok: boolean; deviceName?: string; sharedArchiveCount?: number }>(
      "ping_phone_cmd",
      { addr, secretHex }
    ),

  sendFilesToPhone: (
    addr: string,
    secretHex: string,
    paths: string[],
    autoPackRzx: boolean,
    route: string,
    onProgress: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = onProgress;
    return invoke<TransferRecord[]>("send_files_to_phone_cmd", {
      addr,
      secretHex,
      paths,
      autoPackRzx,
      route,
      onProgress: channel,
    });
  },

  listRemoteArchives: (addr: string, secretHex = "") =>
    invoke<RemoteArchiveItem[]>("list_remote_archives_cmd", { addr, secretHex }),

  peekRemoteArchive: (
    addr: string,
    archivePath: string,
    password: string | null = null,
    secretHex = ""
  ) =>
    invoke<ArchiveEntry[]>("peek_remote_archive_cmd", {
      addr,
      secretHex,
      archivePath,
      password,
    }),

  pullRemoteEntry: (
    addr: string,
    archivePath: string,
    entryPath: string,
    destDir: string,
    password: string | null = null,
    secretHex = ""
  ) =>
    invoke<string>("pull_remote_entry_cmd", {
      addr,
      secretHex,
      archivePath,
      entryPath,
      destDir,
      password,
    }),

  forgetTrustedPeer: (deviceId: string) =>
    invoke<LinkStatusResponse>("forget_trusted_peer_cmd", { deviceId }),

  getContextMenuStatus: () => invoke<boolean>("get_context_menu_status_cmd"),

  setContextMenuEnabled: (enabled: boolean) =>
    invoke<boolean>("set_context_menu_enabled_cmd", { enabled }),

  getStartupAction: () => invoke<StartupAction | null>("get_startup_action_cmd"),

  takeStartMinimized: () => invoke<boolean>("take_start_minimized_cmd"),

  getStartWithWindows: () => invoke<boolean>("get_start_with_windows_cmd"),

  setStartWithWindows: (enabled: boolean) =>
    invoke<boolean>("set_start_with_windows_cmd", { enabled }),

  getDesktopSettings: () => invoke<DesktopSettings>("get_desktop_settings_cmd"),

  saveDesktopSettings: (settings: DesktopSettings) =>
    invoke<DesktopSettings>("save_desktop_settings_cmd", { settings }),

  applyWindowSurface: (surface: SurfaceMode) =>
    invoke<void>("apply_window_surface_cmd", { surface }),

  getDefaultPaths: () => invoke<DefaultPathsInfo>("get_default_paths_cmd"),

  getAppVersion: () => invoke<string>("get_app_version_cmd"),

  getChangelog: () => invoke<string>("get_changelog_cmd"),

  openExternalUrl: (url: string) => invoke<void>("open_external_url_cmd", { url }),

  downloadAndRunInstaller: (
    url: string,
    fileName: string,
    expectedSize?: number,
    onProgress?: (p: ProgressPayload) => void
  ) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = (msg) => onProgress?.(msg);
    return invoke<string>("download_and_run_installer_cmd", {
      url,
      fileName,
      expectedSize: expectedSize ?? 0,
      onProgress: channel,
    });
  },

  getShareStatus: () => invoke<ShareStatus>("get_share_status_cmd"),

  createShare: (paths: string[], expiresInSecs: number, password: string | null) =>
    invoke<ShareStatus>("create_share_cmd", { request: { paths, expiresInSecs, password } }),

  stopShare: (id: string) => invoke<ShareStatus>("stop_share_cmd", { id }),

  setPreventSleep: (prevent: boolean) =>
    invoke<void>("set_prevent_sleep_cmd", { prevent }),

  getIncompleteCacheInfo: () =>
    invoke<{ fileCount: number; totalBytes: number }>("get_incomplete_cache_info_cmd"),

  clearIncompleteCache: () =>
    invoke<{ fileCount: number; totalBytes: number }>("clear_incomplete_cache_cmd"),

  listAddons: () => invoke<AddonInfo[]>("list_addons_cmd"),

  installAddon: (id: string, onProgress?: (p: ProgressPayload) => void) => {
    const channel = new Channel<ProgressPayload>();
    channel.onmessage = (msg) => onProgress?.(msg);
    return invoke<AddonInfo>("install_addon_cmd", { id, onProgress: channel });
  },

  launchAddon: (id: string) => invoke<void>("launch_addon_cmd", { id }),

  uninstallAddon: (id: string) => invoke<AddonInfo>("uninstall_addon_cmd", { id }),

  checkAddonUpdates: (force?: boolean) =>
    invoke<AddonUpdateInfo[]>("check_addon_updates_cmd", { force: force ?? false }),

  getMirrorStatus: () => invoke<MirrorStatus>("get_mirror_status_cmd"),

  downloadScrcpy: () => invoke<MirrorStatus>("download_scrcpy_cmd"),

  startMirror: (options: MirrorOptions) =>
    invoke<string>("start_mirror_cmd", { options }),

  stopMirror: () => invoke<boolean>("stop_mirror_cmd"),

  adbPairWireless: (addr: string, code: string) =>
    invoke<string>("adb_pair_wireless_cmd", { addr, code }),

  adbConnectWireless: (addr: string) =>
    invoke<string>("adb_connect_wireless_cmd", { addr }),

  enableUsbDirectLink: (serial?: string | null) =>
    invoke<string>("enable_usb_direct_link_cmd", { serial: serial ?? null }),

  getRemoteHubStatus: () => invoke<RemoteHubStatus>("get_remote_hub_status_cmd"),

  setRemoteHubEnabled: (enabled: boolean, include: HubServiceSelection) =>
    invoke<RemoteHubStatus>("set_remote_hub_enabled_cmd", { enabled, include }),

  toggleSingleHubService: (service: string, enabled: boolean) =>
    invoke<RemoteHubStatus>("toggle_single_hub_service_cmd", { service, enabled }),

  sunshinePairPin: (
    pin: string,
    deviceName: string,
    username: string,
    password: string
  ) =>
    invoke<string>("sunshine_pair_pin_cmd", {
      pin,
      deviceName,
      username,
      password,
    }),

  sunshineOptimizeGpu: (username: string, password: string) =>
    invoke<string>("sunshine_optimize_gpu_cmd", { username, password }),

  getDisplayMode: () => invoke<DisplayModeStatus>("get_display_mode_cmd"),

  setPhoneDisplayMode: (enabled: boolean, width?: number, height?: number) =>
    invoke<DisplayModeStatus>("set_phone_display_mode_cmd", {
      enabled,
      width: width ?? null,
      height: height ?? null,
    }),

  getTouchPrefs: () => invoke<TouchPrefs>("get_touch_prefs_cmd"),

  setTouchPrefs: (prefs: TouchPrefs) => invoke<TouchPrefs>("set_touch_prefs_cmd", { prefs }),
};

export interface AdbDevice {
  serial: string;
  state: string;
  model: string;
  transport: "usb" | "wireless" | string;
}

export interface MirrorStatus {
  installed: boolean;
  scrcpyPath: string | null;
  adbPath: string | null;
  version: string | null;
  running: boolean;
  devices: AdbDevice[];
}

export interface MirrorOptions {
  serial?: string | null;
  mode: "usb" | "wireless_auto" | "wireless_ip" | "virtual_display" | "hid_only";
  targetIp?: string | null;
  maxSize: number;
  maxFps: number;
  turnScreenOff: boolean;
  stayAwake: boolean;
  audioMode: "forward" | "duplicate" | "off";
  alwaysOnTop: boolean;
  virtualResolution?: string | null;
  startApp?: string | null;
  windowTitle?: string | null;
}

export interface AddonInfo {
  id: string;
  name: string;
  direction: string;
  description: string;
  license: string;
  repoUrl: string;
  installed: boolean;
  executablePath: string | null;
  installKind: "portable" | "installer";
  warning?: string | null;
}

export interface GitHubUpdateInfo {
  currentVersion: string;
  latestVersion: string;
  hasUpdate: boolean;
  releaseUrl: string;
  releaseNotes: string;
  publishedAt: string;
  installerName: string | null;
  installerUrl: string | null;
  installerSize: number;
}

export const GITHUB_RELEASES_URL = "https://github.com/MorteVoces/RustyZip/releases";

function compareSemver(a: string, b: string): number {
  const pa = a.replace(/^v/i, "").split(".").map((n) => parseInt(n, 10) || 0);
  const pb = b.replace(/^v/i, "").split(".").map((n) => parseInt(n, 10) || 0);
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i++) {
    const da = pa[i] ?? 0;
    const db = pb[i] ?? 0;
    if (da !== db) return da > db ? 1 : -1;
  }
  return 0;
}

export async function checkGitHubUpdates(currentVersion: string): Promise<GitHubUpdateInfo> {
  const res = await fetch("https://api.github.com/repos/MorteVoces/RustyZip/releases/latest", {
    headers: { Accept: "application/vnd.github+json" },
  });
  if (!res.ok) {
    throw new Error(`GitHub API returned HTTP ${res.status}`);
  }
  const data = (await res.json()) as {
    tag_name?: string;
    html_url?: string;
    body?: string;
    published_at?: string;
    assets?: Array<{ name?: string; browser_download_url?: string; size?: number }>;
  };
  const latestVersion = (data.tag_name ?? currentVersion).replace(/^v/i, "");
  const winAsset = (data.assets ?? []).find((a) =>
    (a.name ?? "").toLowerCase().endsWith("-windows-setup.exe")
  );
  return {
    currentVersion,
    latestVersion,
    hasUpdate: compareSemver(latestVersion, currentVersion) > 0,
    releaseUrl: data.html_url || GITHUB_RELEASES_URL,
    releaseNotes: data.body || "",
    publishedAt: data.published_at || "",
    installerName: winAsset?.name ?? null,
    installerUrl: winAsset?.browser_download_url ?? null,
    installerSize: winAsset?.size ?? 0,
  };
}
