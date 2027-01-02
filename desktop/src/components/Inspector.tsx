import React, { useState } from "react";
import {
  Archive,
  ChevronDown,
  ChevronRight,
  Edit3,
  Eye,
  FileArchive,
  FileText,
  Flame,
  FolderOpen,
  FolderOutput,
  HardDrive,
  Laptop,
  Play,
  QrCode,
  Radio,
  RefreshCw,
  Search,
  Link2,
  Send,
  Share2,
  ShieldCheck,
  Smartphone,
  Square,
  Trash2,
  Upload,
} from "lucide-react";
import type {
  InspectorContext,
  LinkStatusResponse,
  NavTab,
} from "../types/rustyzip";
import { formatBytes, getBaseName, isDocumentPath } from "../api/tauri";

interface InspectorProps {
  activeTab: NavTab;
  context: InspectorContext;
  linkStatus: LinkStatusResponse | null;
  onExtractHere: (archivePath: string) => void;
  onExtractTo: (archivePath: string) => void;
  onPeekArchive: (archivePath: string) => void;
  onVerifyHeal: (archivePath: string) => void;
  onConvertArchives: (archivePaths: string[]) => void;
  onOpenCompressModal: (paths: string[], format?: string) => void;
  onReadDocument: (path: string) => void;
  onDeleteLocalPaths: (paths: string[]) => void;
  onRenameLocalPath: () => void;
  onExtractSelectedArchiveEntries: () => void;
  onDeleteSelectedArchiveEntries: () => void;
  onRenameSelectedArchiveEntry: () => void;
  onSendToPhone: (paths: string[]) => void;
  onShareViaLink: (paths: string[], hasFolder: boolean) => void;
  onShredPaths: (paths: string[]) => void;
  onOpenDrive: (mountPoint: string) => void;
  onSearchDriveArchives: (mountPoint: string) => void;
  onShareDriveRemotePeek: (mountPoint: string) => void;
  onPickAndSendFilesToPhone: () => void;
  onOpenPairPhoneDialog: () => void;
  onToggleLinkServer: () => void;
  onOpenSaveFolder: () => void;
  onDiscoverPhones: () => void;
  onPickArchiveToOpen: () => void;
  onPickFilesToCompress: () => void;
}

interface ActionRowProps {
  icon: React.ComponentType<{ className?: string }>;
  label: string;
  onClick: () => void;
  primary?: boolean;
  danger?: boolean;
  subtitle?: string;
}

const ActionButton: React.FC<ActionRowProps> = ({
  icon: Icon,
  label,
  onClick,
  primary,
  danger,
  subtitle,
}) => (
  <button
    type="button"
    onClick={onClick}
    className={`w-full flex items-center gap-2.5 px-3 py-2.5 rounded-xl text-left text-[13px] font-medium transition-all duration-150 cursor-pointer border ${
      primary
        ? "bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] border-transparent shadow-sm"
        : danger
        ? "bg-red-500/8 hover:bg-red-500/15 text-red-400 border-red-500/20"
        : "bg-[#1E2026] hover:bg-[#252831] text-[#E5E7EB] border-[#2A2D36]"
    }`}
  >
    <Icon className="w-4 h-4 shrink-0" />
    <div className="min-w-0 flex-1">
      <div className="truncate">{label}</div>
      {subtitle && (
        <div
          className={`text-[10px] truncate ${
            primary ? "text-[#151619]/75" : "text-[#8B93A4]"
          }`}
        >
          {subtitle}
        </div>
      )}
    </div>
  </button>
);

export const Inspector: React.FC<InspectorProps> = ({
  activeTab,
  context,
  linkStatus,
  onExtractHere,
  onExtractTo,
  onPeekArchive,
  onVerifyHeal,
  onConvertArchives,
  onOpenCompressModal,
  onReadDocument,
  onDeleteLocalPaths,
  onRenameLocalPath,
  onExtractSelectedArchiveEntries,
  onDeleteSelectedArchiveEntries,
  onRenameSelectedArchiveEntry,
  onSendToPhone,
  onShareViaLink,
  onShredPaths,
  onOpenDrive,
  onSearchDriveArchives,
  onShareDriveRemotePeek,
  onPickAndSendFilesToPhone,
  onOpenPairPhoneDialog,
  onToggleLinkServer,
  onOpenSaveFolder,
  onDiscoverPhones,
  onPickArchiveToOpen,
  onPickFilesToCompress,
}) => {
  const [moreOpen, setMoreOpen] = useState(false);

  const renderHeader = () => {
    if (context.kind === "archive") {
      return (
        <div className="flex items-start gap-3">
          <div className="w-10 h-10 rounded-xl bg-[var(--accent-soft)] border border-[var(--accent)]/25 flex items-center justify-center shrink-0">
            <FileArchive className="w-5 h-5 text-[var(--accent)]" />
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-[13px] font-semibold text-[#F1F3F5] truncate" title={context.name}>
              {context.name}
            </h3>
            <p className="text-[11px] text-[#8B93A4] mt-0.5 tabular-nums">
              {context.format ? `${context.format} · ` : ""}
              {context.size != null ? formatBytes(context.size) : "Archive"}
            </p>
          </div>
        </div>
      );
    }

    if (context.kind === "files" && context.items.length > 0) {
      const count = context.items.length;
      const first = context.items[0];
      const totalSize = context.items.reduce((acc, i) => acc + (i.isDir ? 0 : i.size), 0);
      return (
        <div className="flex items-start gap-3">
          <div className="w-10 h-10 rounded-xl bg-[#242731] border border-[#2A2D36] flex items-center justify-center shrink-0">
            {count === 1 && first.isDir ? (
              <FolderOpen className="w-5 h-5 text-[var(--accent)]" />
            ) : count === 1 && !first.isArchive && isDocumentPath(first.path) ? (
              <FileText className="w-5 h-5 text-sky-400" />
            ) : (
              <Archive className="w-5 h-5 text-[var(--accent)]" />
            )}
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-[13px] font-semibold text-[#F1F3F5] truncate">
              {count === 1 ? first.name : `${count} items selected`}
            </h3>
            <p className="text-[11px] text-[#8B93A4] mt-0.5 tabular-nums">
              {count === 1
                ? first.isDir
                  ? "Folder"
                  : formatBytes(first.size)
                : `Total ${formatBytes(totalSize)}`}
            </p>
          </div>
        </div>
      );
    }

    if (context.kind === "drive") {
      const d = context.drive;
      return (
        <div className="flex items-start gap-3">
          <div className="w-10 h-10 rounded-xl bg-[#242731] border border-[#2A2D36] flex items-center justify-center shrink-0">
            <HardDrive className="w-5 h-5 text-[var(--accent)]" />
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-[13px] font-semibold text-[#F1F3F5] truncate">
              {d.name ? `${d.name} (${d.mountPoint})` : d.mountPoint}
            </h3>
            <p className="text-[11px] text-[#8B93A4] mt-0.5 tabular-nums">
              {d.fileSystem || d.kind} · {formatBytes(d.availableBytes)} free
            </p>
          </div>
        </div>
      );
    }

    if (activeTab === "phone-link" || context.kind === "phone-link") {
      const peer = context.kind === "phone-link" ? context.peer : linkStatus?.trustedPeers[0];
      return (
        <div className="flex items-start gap-3">
          <div className="w-10 h-10 rounded-xl bg-emerald-500/12 border border-emerald-500/25 flex items-center justify-center shrink-0">
            <Smartphone className="w-5 h-5 text-emerald-400" />
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-[13px] font-semibold text-[#F1F3F5] truncate">
              {peer ? peer.deviceName : "Phone Link Hub"}
            </h3>
            <p className="text-[11px] text-[#8B93A4] mt-0.5">
              {linkStatus?.running
                ? `Listening on :${linkStatus.port}`
                : "Server stopped"}
            </p>
          </div>
        </div>
      );
    }

    return (
      <div className="flex items-start gap-3">
        <div className="w-10 h-10 rounded-xl bg-[#242731] border border-[#2A2D36] flex items-center justify-center shrink-0">
          <Laptop className="w-5 h-5 text-[#8B93A4]" />
        </div>
        <div className="min-w-0 flex-1">
          <h3 className="text-[13px] font-semibold text-[#F1F3F5]">Inspector</h3>
          <p className="text-[11px] text-[#8B93A4] mt-0.5">
            Select a file, archive, or drive
          </p>
        </div>
      </div>
    );
  };

  const renderActions = () => {
    if (context.kind === "archive") {
      const p = context.path;
      const selEntries = context.selectedEntries ?? [];
      const hasSelEntries = Boolean(context.isOpen && selEntries.length > 0);
      return (
        <div className="space-y-2">
          {hasSelEntries && (
            <div className="space-y-2 pb-2 mb-2 border-b border-[#2A2D36]">
              <div className="text-[10px] font-semibold uppercase tracking-wider text-[var(--accent)] px-1">
                Selected Entries ({selEntries.length})
              </div>
              <ActionButton
                icon={FolderOutput}
                label="Extract Selected"
                subtitle={
                  selEntries.length === 1
                    ? selEntries[0].name
                    : `${selEntries.length} items`
                }
                onClick={onExtractSelectedArchiveEntries}
                primary
              />
              {context.editable && selEntries.length === 1 && (
                <ActionButton
                  icon={Edit3}
                  label="Rename Entry (F2)"
                  onClick={onRenameSelectedArchiveEntry}
                />
              )}
              {context.editable && (
                <ActionButton
                  icon={Trash2}
                  label={`Delete Selected (${selEntries.length})`}
                  onClick={onDeleteSelectedArchiveEntries}
                  danger
                />
              )}
            </div>
          )}

          <ActionButton
            icon={FolderOutput}
            label="Extract Here"
            subtitle={`Into ${getBaseName(p).replace(/\.[^.]+$/, "")}`}
            onClick={() => onExtractHere(p)}
            primary={!hasSelEntries}
          />
          <ActionButton
            icon={FolderOpen}
            label="Extract To..."
            onClick={() => onExtractTo(p)}
          />
          {!context.isOpen && (
            <ActionButton
              icon={Eye}
              label="Peek Inside"
              onClick={() => onPeekArchive(p)}
            />
          )}
          <ActionButton
            icon={ShieldCheck}
            label="Verify & Auto-Heal"
            onClick={() => onVerifyHeal(p)}
          />
          <ActionButton
            icon={RefreshCw}
            label="Convert Format..."
            onClick={() => onConvertArchives([p])}
          />
          <ActionButton
            icon={Send}
            label="Send to Phone"
            onClick={() => onSendToPhone([p])}
          />
          <ActionButton
            icon={Link2}
            label="Share via Link"
            onClick={() => onShareViaLink([p], false)}
          />

          <button
            type="button"
            onClick={() => setMoreOpen((v) => !v)}
            className="w-full flex items-center justify-between px-2 py-1.5 text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] hover:text-[#D1D5DB] cursor-pointer mt-2"
          >
            <span>More</span>
            {moreOpen ? <ChevronDown className="w-3.5 h-3.5" /> : <ChevronRight className="w-3.5 h-3.5" />}
          </button>

          {moreOpen && (
            <div className="space-y-2">
              <ActionButton
                icon={Trash2}
                label="Delete Archive"
                onClick={() => onDeleteLocalPaths([p])}
                danger
              />
              <ActionButton
                icon={Flame}
                label="Secure Shred"
                onClick={() => onShredPaths([p])}
                danger
              />
            </div>
          )}
        </div>
      );
    }

    if (context.kind === "files" && context.items.length > 0) {
      const paths = context.items.map((i) => i.path);
      const archiveItems = context.items.filter((i) => !i.isDir && i.isArchive);
      const singleDocItem =
        context.items.length === 1 &&
        !context.items[0].isDir &&
        !context.items[0].isArchive &&
        isDocumentPath(context.items[0].path)
          ? context.items[0]
          : null;
      return (
        <div className="space-y-2">
          {singleDocItem && (
            <ActionButton
              icon={FileText}
              label="Read Document"
              subtitle="Open in Universal Reader"
              onClick={() => onReadDocument(singleDocItem.path)}
              primary
            />
          )}
          <ActionButton
            icon={Archive}
            label="Compress to .rzx"
            subtitle="Zstd + Dedup + Recovery"
            onClick={() => onOpenCompressModal(paths, "rzx")}
            primary={!singleDocItem}
          />
          <ActionButton
            icon={FileArchive}
            label="Compress to .zip"
            onClick={() => onOpenCompressModal(paths, "zip")}
          />
          {archiveItems.length === 1 && context.items.length === 1 && (
            <ActionButton
              icon={FolderOutput}
              label="Extract Here"
              onClick={() => onExtractHere(archiveItems[0].path)}
            />
          )}
          {archiveItems.length > 0 && (
            <ActionButton
              icon={RefreshCw}
              label={
                archiveItems.length > 1
                  ? `Convert Format (${archiveItems.length})...`
                  : "Convert Format..."
              }
              onClick={() => onConvertArchives(archiveItems.map((a) => a.path))}
            />
          )}
          {context.items.length === 1 && (
            <ActionButton
              icon={Edit3}
              label="Rename (F2)"
              onClick={onRenameLocalPath}
            />
          )}
          <ActionButton
            icon={Trash2}
            label={paths.length > 1 ? `Delete (${paths.length})` : "Delete (Del)"}
            onClick={() => onDeleteLocalPaths(paths)}
            danger
          />
          <ActionButton
            icon={Send}
            label="Send to Phone"
            onClick={() => onSendToPhone(paths)}
          />
          <ActionButton
            icon={Link2}
            label="Share via Link"
            onClick={() => onShareViaLink(paths, context.items.some((i) => i.isDir))}
          />

          <button
            type="button"
            onClick={() => setMoreOpen((v) => !v)}
            className="w-full flex items-center justify-between px-2 py-1.5 text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] hover:text-[#D1D5DB] cursor-pointer mt-2"
          >
            <span>More</span>
            {moreOpen ? <ChevronDown className="w-3.5 h-3.5" /> : <ChevronRight className="w-3.5 h-3.5" />}
          </button>

          {moreOpen && (
            <div className="space-y-2">
              <ActionButton
                icon={FileArchive}
                label="Compress to .7z"
                onClick={() => onOpenCompressModal(paths, "7z")}
              />
              <ActionButton
                icon={FileArchive}
                label="Compress to .tar.zst"
                onClick={() => onOpenCompressModal(paths, "tar.zst")}
              />
              <ActionButton
                icon={Flame}
                label="Secure Shred"
                onClick={() => onShredPaths(paths)}
                danger
              />
            </div>
          )}
        </div>
      );
    }

    if (context.kind === "drive") {
      const mount = context.drive.mountPoint;
      return (
        <div className="space-y-2">
          <ActionButton
            icon={FolderOpen}
            label="Open Drive"
            onClick={() => onOpenDrive(mount)}
            primary
          />
          <ActionButton
            icon={Search}
            label="Search Archives Here"
            onClick={() => onSearchDriveArchives(mount)}
          />
          <ActionButton
            icon={Share2}
            label="Share for Phone Remote Peek"
            onClick={() => onShareDriveRemotePeek(mount)}
          />
        </div>
      );
    }

    if (activeTab === "phone-link" || context.kind === "phone-link") {
      const running = linkStatus?.running ?? false;
      return (
        <div className="space-y-2">
          <ActionButton
            icon={Upload}
            label="Send Files to Phone"
            onClick={onPickAndSendFilesToPhone}
            primary
          />
          <ActionButton
            icon={QrCode}
            label="Pair New Phone (QR)"
            onClick={onOpenPairPhoneDialog}
          />
          <ActionButton
            icon={running ? Square : Play}
            label={running ? "Stop Link Server" : "Start Link Server"}
            onClick={onToggleLinkServer}
          />
          <ActionButton
            icon={FolderOpen}
            label="Open Save Folder"
            onClick={onOpenSaveFolder}
          />
          <ActionButton
            icon={Radio}
            label="Discover Nearby Phones"
            onClick={onDiscoverPhones}
          />
        </div>
      );
    }

    return (
      <div className="space-y-2">
        <ActionButton
          icon={Archive}
          label="Compress Files..."
          onClick={onPickFilesToCompress}
          primary
        />
        <ActionButton
          icon={FolderOpen}
          label="Open Archive..."
          onClick={onPickArchiveToOpen}
        />
        <ActionButton
          icon={Send}
          label="Send Files to Phone"
          onClick={onPickAndSendFilesToPhone}
        />
      </div>
    );
  };

  return (
    <aside className="w-[256px] shrink-0 bg-[#1B1D22] border-l border-[#2A2D36] flex flex-col select-none">
      <div className="p-4 border-b border-[#2A2D36]">{renderHeader()}</div>

      <div className="flex-1 overflow-y-auto p-3">
        <div className="text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] px-1 mb-2">
          Actions
        </div>
        {renderActions()}
      </div>

      {context.kind === "archive" && (
        <div className="px-4 py-3 border-t border-[#2A2D36] text-[11px] text-[#7C8494] break-all">
          {context.path}
        </div>
      )}
    </aside>
  );
};
