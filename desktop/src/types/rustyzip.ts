export type NavTab =
  | "home"
  | "archives"
  | "files"
  | "phone-link"
  | "toolkit"
  | "settings";

export interface ProgressPayload {
  current: number;
  total: number;
  message: string;
  phase: string;
}

export interface DriveInfo {
  name: string;
  mountPoint: string;
  fileSystem: string;
  totalBytes: number;
  availableBytes: number;
  usedBytes: number;
  usagePercent: number;
  isRemovable: boolean;
  kind: string;
}

export interface FsEntry {
  name: string;
  path: string;
  isDir: boolean;
  size: number;
  modifiedMs: number;
  /** 0 when the drive does not record it. */
  createdMs: number;
  extension: string;
  isArchive: boolean;
}

export interface FileSearchBatch {
  entries: FsEntry[];
  done: boolean;
  truncated: boolean;
}

export interface ArchiveEntry {
  path: string;
  name: string;
  isDir: boolean;
  size: number;
  compressedSize: number;
  encrypted: boolean;
  modified: number;
}

export interface ArchiveInfo {
  format: string;
  fileCount: number;
  dirCount: number;
  totalSize: number;
  compressedSize: number;
  encrypted: boolean;
}

export interface CompressProRequest {
  inputPaths: string[];
  outputPath: string;
  format: string;
  mode: number;
  password: string | null;
  splitSizeBytes: number;
  recoveryPercent: number;
  autoVerify: boolean;
  deleteSourceAfterVerify?: boolean;
  shredSourceFiles?: boolean;
}

export interface CompressProResult {
  ok: boolean;
  cancelled: boolean;
  outputPath?: string;
  fileCount?: number;
  outputSize?: number;
  splitCount?: number;
  recoveryPath?: string;
  recoveryEmbedded?: boolean;
  dedupSavedBytes?: number;
  verified: boolean;
  deletedSourceCount?: number | null;
  error?: string;
}

export interface ListArchiveResult {
  ok: boolean;
  info?: ArchiveInfo;
  entries: ArchiveEntry[];
  error?: string;
}

export interface ExtractProResult {
  ok: boolean;
  cancelled: boolean;
  extractedCount?: number;
  extractedPath?: string;
  healed: boolean;
  healMessage?: string;
  error?: string;
}

export interface ReadEntryTextResult {
  ok: boolean;
  text?: string;
  truncated: boolean;
  error?: string;
}

export interface TestArchiveResult {
  ok: boolean;
  valid: boolean;
  checkedFiles: number;
  error?: string;
}

export interface RepairArchiveResult {
  ok: boolean;
  repairedShards: number;
  totalStripes: number;
  error?: string;
}

export interface ArchiveSearchMatch {
  archivePath: string;
  archiveName: string;
  entryPath: string;
  entryName: string;
  size: number;
  isDir: boolean;
}

export interface SearchArchivesResult {
  ok: boolean;
  matches: ArchiveSearchMatch[];
  scannedArchives: number;
  error?: string;
}

export interface DuplicateFileItem {
  path: string;
  name: string;
  modifiedMs: number;
}

export interface DuplicateGroup {
  blake3Hex: string;
  fileSize: number;
  wastedBytes: number;
  files: DuplicateFileItem[];
}

export interface DuplicateScanResult {
  ok: boolean;
  cancelled: boolean;
  groups: DuplicateGroup[];
  scannedFiles: number;
  totalWastedBytes: number;
  error?: string;
}

export interface ShredResult {
  ok: boolean;
  shreddedCount: number;
  failedCount: number;
  error?: string;
}

export interface DiscoveredArchiveItem {
  name: string;
  path: string;
  parentDir: string;
  sizeBytes: number;
  format: string;
  modifiedMs: number;
}

export interface LinkConfig {
  deviceName: string;
  saveDir: string;
  sharedArchiveDirs: string[];
  autoAccept: boolean;
  autoPackRzx: boolean;
  allowLan: boolean;
  allowUsb: boolean;
  allowP2p: boolean;
  allowFullBrowse: boolean;
  allowRemoteDelete: boolean;
  pin: string;
  secretHex: string;
}

export interface PairingInfo {
  version: number;
  deviceId: string;
  deviceName: string;
  lanAddrs: string[];
  usbAddr: string;
  tailscaleIp?: string | null;
  port: number;
  pin: string;
  secretHex: string;
  p2pEnabled: boolean;
  p2pNodeId?: string;
  p2pRelayUrl?: string;
}

export interface TrustedPeer {
  deviceId: string;
  deviceName: string;
  lastAddr: string;
  lastRoute: string;
  pairedAtMs: number;
}

export interface TransferRecord {
  id: string;
  direction: string;
  peerName: string;
  fileName: string;
  savedPath?: string;
  totalBytes: number;
  transferredBytes: number;
  speedBytesPerSec: number;
  status: string;
  route: string;
  timestampMs: number;
  error?: string;
}

export interface DiscoveredDevice {
  deviceId: string;
  deviceName: string;
  addr: string;
  port: number;
  route: string;
}

export interface RemoteArchiveItem {
  name: string;
  path: string;
  sizeBytes: number;
  format: string;
  modifiedMs: number;
}

export interface LinkStatusResponse {
  running: boolean;
  port: number;
  config: LinkConfig;
  pairingInfo: PairingInfo;
  trustedPeers: TrustedPeer[];
  transfers: TransferRecord[];
}

export type SurfaceMode = "dark" | "light" | "translucent";

export type AccentPalette =
  | "copper"
  | "amber"
  | "teal"
  | "emerald"
  | "violet"
  | "rose"
  | "slate"
  | "indigo";

export interface DesktopSettings {
  surface: SurfaceMode;
  accent: AccentPalette;
  defaultFormat: string;
  defaultMode: number;
  autoStartLink: boolean;
  minimizeToTray: boolean;
  startWithWindows: boolean;
  p2pMigratedV3?: boolean;
  phoneModePreset?: "1280x720" | "1600x900";
  recentArchives: string[];
}

export interface DisplayModeSpec {
  width: number;
  height: number;
  refreshHz: number;
  bitsPerPel: number;
}

export interface DisplayModeStatus {
  supported: boolean;
  phoneMode: boolean;
  current: DisplayModeSpec | null;
  original: DisplayModeSpec | null;
  presetWidth: number;
  presetHeight: number;
  message: string;
  touch?: TouchProfileStatus;
}

export interface TouchProfileStatus {
  active: boolean;
  scalePercent: number | null;
  keyboard: boolean;
}

/** PC-side Touch Profile preferences, applied together with Phone Display Mode. */
export interface TouchPrefs {
  scaleEnabled: boolean;
  /** 0 = automatic, otherwise a Windows scale step such as 150. */
  scalePercent: number;
  keyboard: boolean;
  keepResolution: boolean;
}

export type ShareTunnelState =
  | { status: "off" }
  | { status: "starting" }
  | { status: "needsSetup"; url: string }
  | { status: "online"; url: string }
  | { status: "error"; message: string };

export interface ShareInfo {
  id: string;
  url: string | null;
  files: Array<{ name: string; size: number }>;
  expiresAtMs: number;
  hasPassword: boolean;
  activeDownloads: number;
  completedDownloads: number;
  bytesSent: number;
}

export interface ShareStatus {
  tunnel: ShareTunnelState;
  shares: ShareInfo[];
}

export interface RemoteHubStatus {
  linkServerRunning: boolean;
  lanIps: string[];
  tailscaleInstalled: boolean;
  tailscaleConnected: boolean;
  tailscaleIp: string | null;
  sunshineInstalled: boolean;
  sunshineRunning: boolean;
  streamHostName?: "Apollo" | "Sunshine";
  rustdeskInstalled: boolean;
  rustdeskRunning: boolean;
  mirrorRunning: boolean;
}

export interface HubServiceSelection {
  linkServer: boolean;
  tailscale: boolean;
  sunshine: boolean;
  rustdesk: boolean;
  mirror: boolean;
}

export interface DefaultPathsInfo {
  homeDir: string;
  downloadsDir: string;
  documentsDir: string;
  desktopDir: string;
  defaultSaveDir: string;
}

export interface StartupAction {
  action: "compress" | "extract" | "extract_here" | "send_to_phone" | "share_link" | "inspect";
  paths: string[];
}

export interface ActiveJobState {
  title: string;
  phase: string;
  current: number;
  total: number;
  message: string;
  cancellable: boolean;
}

export interface ConvertArchiveRequest {
  srcPaths: string[];
  destDir: string | null;
  destPath?: string;
  targetFormat: string;
  mode: number;
  srcPassword: string | null;
  dstPassword: string | null;
  recoveryPercent: number;
  deleteSourceAfterVerify: boolean;
}

export interface SelectedArchiveEntrySummary {
  path: string;
  name: string;
  isDir: boolean;
  size: number;
}

export type InspectorContext =
  | { kind: "none" }
  | {
      kind: "archive";
      path: string;
      name: string;
      size?: number;
      format?: string;
      isOpen?: boolean;
      editable?: boolean;
      selectedEntries?: SelectedArchiveEntrySummary[];
    }
  | { kind: "files"; items: FsEntry[] }
  | { kind: "drive"; drive: DriveInfo }
  | { kind: "phone-link"; peer?: TrustedPeer };

export interface DocBlock {
  kind: string;
  text?: string;
  rows?: string[][];
}

export interface DocSheet {
  name: string;
  rows: string[][];
  totalRows: number;
  truncated: boolean;
}

export interface DocSlide {
  number: number;
  title: string;
  lines: string[];
}

export interface DocumentContent {
  ok: boolean;
  kind: "docx" | "spreadsheet" | "pptx" | "markdown" | "text";
  title: string;
  blocks: DocBlock[];
  sheets: DocSheet[];
  slides: DocSlide[];
  text?: string;
  error?: string;
}

export type DocumentViewerTarget =
  | {
      mode: "local";
      path: string;
      name: string;
    }
  | {
      mode: "archive";
      archivePath: string;
      entryPath: string;
      name: string;
      password?: string | null;
    };

export interface AddonUpdateInfo {
  id: string;
  name: string;
  installedVersion: string | null;
  latestVersion: string | null;
  hasUpdate: boolean;
  releaseUrl: string;
  error: string | null;
}
