import React from "react";
import {
  Archive,
  Clock,
  FileArchive,
  FolderOpen,
  HardDrive,
  Send,
  ShieldCheck,
  Smartphone,
  UploadCloud,
} from "lucide-react";
import type {
  DriveInfo,
  LinkStatusResponse,
  NavTab,
} from "../../types/rustyzip";
import { getBaseName, getParentDir, isArchivePath } from "../../api/tauri";

interface HomeViewProps {
  drives: DriveInfo[];
  linkStatus: LinkStatusResponse | null;
  recentArchives: string[];
  selectedArchivePath: string | null;
  isDropHovering: boolean;
  onSelectArchiveForInspector: (path: string) => void;
  onInspectArchive: (path: string) => void;
  onExtractArchive: (path: string) => void;
  onPickFilesToCompress: () => void;
  onPickArchiveToOpen: () => void;
  onPickFilesToSendPhone: () => void;
  onNavigateTab: (tab: NavTab) => void;
  onOpenInExplorer: (path: string) => void;
}

export const HomeView: React.FC<HomeViewProps> = ({
  drives,
  linkStatus,
  recentArchives,
  selectedArchivePath,
  isDropHovering,
  onSelectArchiveForInspector,
  onInspectArchive,
  onExtractArchive,
  onPickFilesToCompress,
  onPickArchiveToOpen,
  onPickFilesToSendPhone,
  onNavigateTab,
  onOpenInExplorer,
}) => {
  const peerCount = linkStatus?.trustedPeers.length ?? 0;
  const totalDriveFree = drives.reduce((acc, d) => acc + d.availableBytes, 0);
  const freeGb = (totalDriveFree / (1024 * 1024 * 1024)).toFixed(0);

  return (
    <div className="space-y-5">
      {/* Hero Drag & Drop Zone */}
      <div
        className={`relative rounded-xl border-2 border-dashed transition-all duration-150 p-7 text-center ${
          isDropHovering
            ? "border-[var(--accent)] bg-[var(--accent-soft)] scale-[1.005]"
            : "border-[#2F3440] bg-[#1E2026] hover:border-[#3E4454]"
        }`}
      >
        <div className="w-12 h-12 rounded-2xl bg-[var(--accent-soft)] border border-[var(--accent)]/25 flex items-center justify-center mx-auto mb-3">
          <UploadCloud className="w-6 h-6 text-[var(--accent)]" />
        </div>
        <h2 className="text-[16px] font-semibold text-[#F1F3F5]">
          Drop files to Compress, or drop an Archive to Extract
        </h2>
        <p className="text-[12px] text-[#8B93A4] mt-1 max-w-md mx-auto">
          Supports <span className="text-[#D1D5DB] font-medium">.rzx</span>,{" "}
          <span className="text-[#D1D5DB] font-medium">.zip</span>,{" "}
          <span className="text-[#D1D5DB] font-medium">.7z</span>,{" "}
          <span className="text-[#D1D5DB] font-medium">.rar</span>,{" "}
          <span className="text-[#D1D5DB] font-medium">.tar.zst</span> &amp;{" "}
          <span className="text-[#D1D5DB] font-medium">.iso</span> — or drop files onto the Phone pill below to beam wirelessly.
        </p>

        <div className="mt-5 flex flex-wrap items-center justify-center gap-2.5">
          <button
            type="button"
            onClick={onPickFilesToCompress}
            className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[13px] font-semibold flex items-center gap-2 cursor-pointer transition-colors"
          >
            <Archive className="w-4 h-4" />
            Compress Files
          </button>
          <button
            type="button"
            onClick={onPickArchiveToOpen}
            className="px-4 py-2 rounded-xl bg-[#252831] hover:bg-[#2C303B] border border-[#343946] text-[#F1F3F5] text-[13px] font-medium flex items-center gap-2 cursor-pointer transition-colors"
          >
            <FolderOpen className="w-4 h-4 text-[var(--accent)]" />
            Open Archive
          </button>
          <button
            type="button"
            onClick={onPickFilesToSendPhone}
            className="px-4 py-2 rounded-xl bg-[#252831] hover:bg-[#2C303B] border border-[#343946] text-[#F1F3F5] text-[13px] font-medium flex items-center gap-2 cursor-pointer transition-colors"
          >
            <Send className="w-4 h-4 text-emerald-400" />
            Send to Phone
          </button>
        </div>
      </div>

      {/* Quick Stats */}
      <div className="grid grid-cols-4 gap-3">
        <button
          type="button"
          onClick={() => onNavigateTab("files")}
          className="text-left p-4 rounded-xl bg-[#1E2026] border border-[#2A2D36] hover:border-[#3A3F4D] transition-colors cursor-pointer"
        >
          <div className="flex items-center justify-between text-[#8B93A4] text-[12px]">
            <span>Windows Drives</span>
            <HardDrive className="w-4 h-4 text-[var(--accent)]" />
          </div>
          <div className="text-[20px] font-semibold text-[#F1F3F5] mt-1.5 tabular-nums">
            {drives.length}
          </div>
          <div className="text-[11px] text-[#7C8494] mt-0.5 tabular-nums">
            {freeGb} GB free total
          </div>
        </button>

        <button
          type="button"
          onClick={() => onNavigateTab("phone-link")}
          className="text-left p-4 rounded-xl bg-[#1E2026] border border-[#2A2D36] hover:border-[#3A3F4D] transition-colors cursor-pointer"
        >
          <div className="flex items-center justify-between text-[#8B93A4] text-[12px]">
            <span>Paired Phones</span>
            <Smartphone className="w-4 h-4 text-emerald-400" />
          </div>
          <div className="text-[20px] font-semibold text-[#F1F3F5] mt-1.5 tabular-nums">
            {peerCount}
          </div>
          <div className="text-[11px] text-[#7C8494] mt-0.5">
            {linkStatus?.running ? `PIN ${linkStatus.pairingInfo.pin}` : "Server stopped"}
          </div>
        </button>

        <button
          type="button"
          onClick={() => onNavigateTab("archives")}
          className="text-left p-4 rounded-xl bg-[#1E2026] border border-[#2A2D36] hover:border-[#3A3F4D] transition-colors cursor-pointer"
        >
          <div className="flex items-center justify-between text-[#8B93A4] text-[12px]">
            <span>Recent Archives</span>
            <Clock className="w-4 h-4 text-[var(--accent)]" />
          </div>
          <div className="text-[20px] font-semibold text-[#F1F3F5] mt-1.5 tabular-nums">
            {recentArchives.length}
          </div>
          <div className="text-[11px] text-[#7C8494] mt-0.5">Quick access</div>
        </button>

        <button
          type="button"
          onClick={() => onNavigateTab("toolkit")}
          className="text-left p-4 rounded-xl bg-[#1E2026] border border-[#2A2D36] hover:border-[#3A3F4D] transition-colors cursor-pointer"
        >
          <div className="flex items-center justify-between text-[#8B93A4] text-[12px]">
            <span>Rust Toolkit</span>
            <ShieldCheck className="w-4 h-4 text-amber-400" />
          </div>
          <div className="text-[20px] font-semibold text-[#F1F3F5] mt-1.5">Ready</div>
          <div className="text-[11px] text-[#7C8494] mt-0.5">
            Heal · Dedup · Shred
          </div>
        </button>
      </div>

      {/* Recent Archives */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden">
        <div className="px-4 py-3 border-b border-[#2A2D36] flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Clock className="w-4 h-4 text-[var(--accent)]" />
            <h3 className="text-[13px] font-semibold text-[#F1F3F5]">Recent Archives</h3>
          </div>
          <button
            type="button"
            onClick={() => onNavigateTab("archives")}
            className="text-[12px] text-[var(--accent)] hover:underline cursor-pointer"
          >
            Browse All
          </button>
        </div>

        {recentArchives.length === 0 ? (
          <div className="p-8 text-center text-[13px] text-[#7C8494]">
            No recent archives yet. Drop an archive above or browse your folders to get started.
          </div>
        ) : (
          <div className="divide-y divide-[#2A2D36]">
            {recentArchives.map((path) => {
              const name = getBaseName(path);
              const parent = getParentDir(path);
              const isSelected = selectedArchivePath === path;
              const ext = name.split(".").pop()?.toUpperCase() || "ARC";
              const isArc = isArchivePath(path);

              return (
                <div
                  key={path}
                  onClick={() => onSelectArchiveForInspector(path)}
                  onDoubleClick={() => onInspectArchive(path)}
                  className={`px-4 py-3 flex items-center justify-between gap-3 cursor-pointer transition-colors ${
                    isSelected ? "bg-[var(--accent-soft)]" : "hover:bg-white/[0.03]"
                  }`}
                >
                  <div className="flex items-center gap-3 min-w-0">
                    <div className="w-9 h-9 rounded-lg bg-[#151619] border border-[#2A2D36] flex items-center justify-center shrink-0">
                      <FileArchive className="w-4 h-4 text-[var(--accent)]" />
                    </div>
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="text-[13px] font-medium text-[#F1F3F5] truncate">
                          {name}
                        </span>
                        <span className="text-[10px] font-semibold px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] text-[#9CA3AF]">
                          {ext}
                        </span>
                      </div>
                      <div className="text-[11px] text-[#7C8494] truncate">{parent}</div>
                    </div>
                  </div>

                  <div className="flex items-center gap-1.5 shrink-0">
                    {isArc && (
                      <>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onInspectArchive(path);
                          }}
                          className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] cursor-pointer"
                        >
                          Peek
                        </button>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onExtractArchive(path);
                          }}
                          className="px-2.5 py-1 rounded-lg bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 text-[var(--accent)] text-[12px] font-medium cursor-pointer"
                        >
                          Extract
                        </button>
                      </>
                    )}
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        onOpenInExplorer(path);
                      }}
                      title="Show in Explorer"
                      className="p-1.5 rounded-lg text-[#8B93A4] hover:text-white hover:bg-white/5 cursor-pointer"
                    >
                      <FolderOpen className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
