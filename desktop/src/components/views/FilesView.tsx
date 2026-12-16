import React, { useEffect, useMemo, useState } from "react";
import {
  ArrowUp,
  CheckSquare,
  ChevronRight,
  File,
  FileArchive,
  Folder,
  HardDrive,
  Search,
  Square,
} from "lucide-react";
import {
  api,
  formatBytes,
  formatTimeAgo,
  getParentDir,
  RUSTYZIP_DRAG_MIME,
} from "../../api/tauri";
import type { DefaultPathsInfo, DriveInfo, FsEntry } from "../../types/rustyzip";

interface FilesViewProps {
  drives: DriveInfo[];
  defaultPaths: DefaultPathsInfo | null;
  viewMode: "grid" | "list";
  currentPath: string | null;
  selectedDriveMount: string | null;
  selectedPaths: string[];
  onNavigatePath: (path: string | null) => void;
  onSelectDrive: (drive: DriveInfo) => void;
  onSelectFiles: (items: FsEntry[]) => void;
  onOpenArchive: (archivePath: string) => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

export const FilesView: React.FC<FilesViewProps> = ({
  drives,
  defaultPaths,
  viewMode,
  currentPath,
  selectedDriveMount,
  selectedPaths,
  onNavigatePath,
  onSelectDrive,
  onSelectFiles,
  onOpenArchive,
  onNotify,
}) => {
  const [entries, setEntries] = useState<FsEntry[]>([]);
  const [loading, setLoading] = useState(false);
  const [filter, setFilter] = useState("");
  const [lastClickedIdx, setLastClickedIdx] = useState<number | null>(null);

  const loadDir = async (dir: string) => {
    setLoading(true);
    try {
      const list = await api.listDirectory(dir);
      setEntries(list);
      setLastClickedIdx(null);
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (currentPath) {
      void loadDir(currentPath);
    } else {
      setEntries([]);
    }
  }, [currentPath]);

  const filteredEntries = useMemo(() => {
    const q = filter.trim().toLowerCase();
    if (!q) return entries;
    return entries.filter((e) => e.name.toLowerCase().includes(q));
  }, [entries, filter]);

  const breadcrumbs = useMemo(() => {
    if (!currentPath) return [];
    const clean = currentPath.replace(/\\+$/, "");
    const parts = clean.split("\\").filter(Boolean);
    const out: Array<{ label: string; fullPath: string }> = [];
    let acc = "";
    parts.forEach((part, idx) => {
      if (idx === 0 && part.endsWith(":")) {
        acc = `${part}\\`;
      } else {
        acc = acc.endsWith("\\") ? `${acc}${part}` : `${acc}\\${part}`;
      }
      out.push({ label: part, fullPath: acc });
    });
    return out;
  }, [currentPath]);

  const handleRowClick = (entry: FsEntry, idx: number, e: React.MouseEvent) => {
    let nextSelected: FsEntry[] = [];
    if (e.shiftKey && lastClickedIdx !== null) {
      const start = Math.min(lastClickedIdx, idx);
      const end = Math.max(lastClickedIdx, idx);
      nextSelected = filteredEntries.slice(start, end + 1);
    } else if (e.ctrlKey || e.metaKey) {
      const set = new Set(selectedPaths);
      if (set.has(entry.path)) {
        set.delete(entry.path);
      } else {
        set.add(entry.path);
      }
      nextSelected = filteredEntries.filter((x) => set.has(x.path));
      setLastClickedIdx(idx);
    } else {
      nextSelected = [entry];
      setLastClickedIdx(idx);
    }
    onSelectFiles(nextSelected);
  };

  const toggleCheckbox = (entry: FsEntry, e: React.MouseEvent) => {
    e.stopPropagation();
    const set = new Set(selectedPaths);
    if (set.has(entry.path)) set.delete(entry.path);
    else set.add(entry.path);
    onSelectFiles(filteredEntries.filter((x) => set.has(x.path)));
  };

  const handleEntryDoubleClick = (entry: FsEntry) => {
    if (entry.isDir) {
      onSelectFiles([]);
      onNavigatePath(entry.path);
    } else if (entry.isArchive) {
      onOpenArchive(entry.path);
    }
  };

  const handleGoUp = () => {
    if (!currentPath) return;
    const isDriveRoot = /^[A-Za-z]:\\?$/.test(currentPath.trim());
    if (isDriveRoot) {
      onSelectFiles([]);
      onNavigatePath(null);
      return;
    }
    const parent = getParentDir(currentPath);
    onSelectFiles([]);
    onNavigatePath(parent);
  };

  const dragPayloadForEntry = (entry: FsEntry): string => {
    if (selectedPaths.includes(entry.path) && selectedPaths.length > 0) {
      return JSON.stringify(selectedPaths);
    }
    return JSON.stringify([entry.path]);
  };

  const getBarTone = (pct: number) => {
    if (pct >= 90) return { bar: "bg-red-500", badge: "bg-red-500/15 text-red-400 border-red-500/25" };
    if (pct >= 75) return { bar: "bg-amber-400", badge: "bg-amber-500/15 text-amber-400 border-amber-500/25" };
    return { bar: "bg-emerald-400", badge: "bg-emerald-500/15 text-emerald-400 border-emerald-500/25" };
  };

  // DRIVES OVERVIEW
  if (!currentPath) {
    return (
      <div className="space-y-5">
        {/* Quick User Shortcuts */}
        {defaultPaths && (
          <div className="flex flex-wrap items-center gap-2">
            {[
              { label: "Desktop", path: defaultPaths.desktopDir },
              { label: "Downloads", path: defaultPaths.downloadsDir },
              { label: "Documents", path: defaultPaths.documentsDir },
              { label: "User Home", path: defaultPaths.homeDir },
            ].map((loc) => (
              <button
                key={loc.label}
                type="button"
                onClick={() => onNavigatePath(loc.path)}
                className="px-3 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
              >
                <Folder className="w-3.5 h-3.5 text-[var(--accent)]" />
                {loc.label}
              </button>
            ))}
          </div>
        )}

        {/* Windows Drives Cards */}
        <div>
          <h3 className="text-[12px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-3">
            Windows Drives ({drives.length})
          </h3>
          <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-3.5">
            {drives.map((drive) => {
              const tone = getBarTone(drive.usagePercent);
              const isSelected = selectedDriveMount === drive.mountPoint;
              const title = drive.name
                ? `${drive.name} (${drive.mountPoint.replace(/\\$/, "")})`
                : `Local Disk (${drive.mountPoint.replace(/\\$/, "")})`;

              return (
                <div
                  key={drive.mountPoint}
                  onClick={() => onSelectDrive(drive)}
                  onDoubleClick={() => onNavigatePath(drive.mountPoint)}
                  className={`p-4 rounded-xl bg-[#1E2026] border transition-all cursor-pointer ${
                    isSelected
                      ? "border-[var(--accent)] bg-[var(--accent-soft)]"
                      : "border-[#2A2D36] hover:border-[#3A3F4D]"
                  }`}
                >
                  <div className="flex items-start justify-between gap-2 mb-3">
                    <div className="flex items-center gap-2.5 min-w-0">
                      <div className="w-9 h-9 rounded-lg bg-[#151619] border border-[#2A2D36] flex items-center justify-center shrink-0">
                        <HardDrive className="w-4.5 h-4.5 text-[var(--accent)]" />
                      </div>
                      <div className="min-w-0">
                        <div className="text-[14px] font-semibold text-[#F1F3F5] truncate">
                          {title}
                        </div>
                        <div className="text-[11px] text-[#7C8494]">
                          {drive.fileSystem || "NTFS"} · {drive.kind}
                          {drive.isRemovable ? " · Removable" : ""}
                        </div>
                      </div>
                    </div>

                    <span
                      className={`text-[11px] font-semibold px-2 py-0.5 rounded-md border tabular-nums shrink-0 ${tone.badge}`}
                    >
                      {drive.usagePercent.toFixed(0)}%
                    </span>
                  </div>

                  {/* Capacity Progress Bar */}
                  <div className="w-full h-2 rounded-full bg-[#151619] overflow-hidden border border-[#2A2D36]">
                    <div
                      className={`h-full rounded-full transition-all duration-300 ${tone.bar}`}
                      style={{ width: `${Math.min(100, Math.max(0, drive.usagePercent))}%` }}
                    />
                  </div>

                  <div className="mt-2.5 flex items-center justify-between text-[11px] text-[#9CA3AF] tabular-nums">
                    <span>{formatBytes(drive.usedBytes)} used</span>
                    <span className="text-[#D1D5DB] font-medium">
                      {formatBytes(drive.availableBytes)} free of {formatBytes(drive.totalBytes)}
                    </span>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      </div>
    );
  }

  // FOLDER BROWSER MODE
  const allSelected =
    filteredEntries.length > 0 &&
    filteredEntries.every((e) => selectedPaths.includes(e.path));

  return (
    <div className="h-full flex flex-col gap-3">
      {/* Breadcrumb & Toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 flex-wrap min-w-0">
          <button
            type="button"
            onClick={handleGoUp}
            title="Go Up"
            className="p-2 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[#D1D5DB] cursor-pointer"
          >
            <ArrowUp className="w-3.5 h-3.5" />
          </button>

          <button
            type="button"
            onClick={() => {
              onSelectFiles([]);
              onNavigatePath(null);
            }}
            className="px-2.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] cursor-pointer"
          >
            Drives
          </button>

          {breadcrumbs.map((bc) => (
            <React.Fragment key={bc.fullPath}>
              <ChevronRight className="w-3.5 h-3.5 text-[#5E6676]" />
              <button
                type="button"
                onClick={() => {
                  onSelectFiles([]);
                  onNavigatePath(bc.fullPath);
                }}
                className="px-2.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#F1F3F5] cursor-pointer max-w-[160px] truncate"
              >
                {bc.label}
              </button>
            </React.Fragment>
          ))}
        </div>

        <div className="flex items-center gap-2">
          <div className="relative w-52">
            <Search className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
              placeholder="Filter folder..."
              className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
            />
          </div>
          <button
            type="button"
            onClick={() =>
              onSelectFiles(allSelected ? [] : filteredEntries)
            }
            className="px-2.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
          >
            {allSelected ? (
              <CheckSquare className="w-3.5 h-3.5 text-[var(--accent)]" />
            ) : (
              <Square className="w-3.5 h-3.5 text-[#7C8494]" />
            )}
            {allSelected ? "Clear" : "Select All"}
          </button>
        </div>
      </div>

      {/* File List / Grid */}
      <div className="flex-1 min-h-0 rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-y-auto">
        {loading ? (
          <div className="p-8 text-center text-[13px] text-[#8B93A4]">Loading folder...</div>
        ) : filteredEntries.length === 0 ? (
          <div className="p-8 text-center text-[13px] text-[#8B93A4]">
            This folder is empty.
          </div>
        ) : viewMode === "grid" ? (
          <div className="p-3 grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 gap-2.5">
            {filteredEntries.map((entry, idx) => {
              const isSel = selectedPaths.includes(entry.path);
              return (
                <div
                  key={entry.path}
                  draggable
                  onDragStart={(e) =>
                    e.dataTransfer.setData(RUSTYZIP_DRAG_MIME, dragPayloadForEntry(entry))
                  }
                  onClick={(e) => handleRowClick(entry, idx, e)}
                  onDoubleClick={() => handleEntryDoubleClick(entry)}
                  className={`p-3 rounded-xl border transition-all cursor-pointer select-none ${
                    isSel
                      ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                      : "bg-[#151619]/50 border-[#2A2D36] hover:border-[#3A3F4D]"
                  }`}
                >
                  <div className="flex items-center justify-between mb-2">
                    {entry.isDir ? (
                      <Folder className="w-5 h-5 text-[var(--accent)]" />
                    ) : entry.isArchive ? (
                      <FileArchive className="w-5 h-5 text-amber-400" />
                    ) : (
                      <File className="w-5 h-5 text-[#8B93A4]" />
                    )}
                    <button
                      type="button"
                      onClick={(e) => toggleCheckbox(entry, e)}
                      className="text-[#8B93A4] hover:text-white cursor-pointer"
                    >
                      {isSel ? (
                        <CheckSquare className="w-3.5 h-3.5 text-[var(--accent)]" />
                      ) : (
                        <Square className="w-3.5 h-3.5" />
                      )}
                    </button>
                  </div>
                  <div className="text-[12px] font-medium text-[#F1F3F5] truncate" title={entry.name}>
                    {entry.name}
                  </div>
                  <div className="text-[11px] text-[#7C8494] mt-0.5 tabular-nums">
                    {entry.isDir ? "Folder" : formatBytes(entry.size)}
                  </div>
                </div>
              );
            })}
          </div>
        ) : (
          <div className="divide-y divide-[#2A2D36]/60">
            {filteredEntries.map((entry, idx) => {
              const isSel = selectedPaths.includes(entry.path);
              return (
                <div
                  key={entry.path}
                  draggable
                  onDragStart={(e) =>
                    e.dataTransfer.setData(RUSTYZIP_DRAG_MIME, dragPayloadForEntry(entry))
                  }
                  onClick={(e) => handleRowClick(entry, idx, e)}
                  onDoubleClick={() => handleEntryDoubleClick(entry)}
                  className={`px-3.5 py-2 flex items-center justify-between gap-3 cursor-pointer select-none transition-colors ${
                    isSel ? "bg-[var(--accent-soft)]" : "hover:bg-white/[0.03]"
                  }`}
                >
                  <div className="flex items-center gap-2.5 min-w-0">
                    <button
                      type="button"
                      onClick={(e) => toggleCheckbox(entry, e)}
                      className="text-[#7C8494] hover:text-white cursor-pointer shrink-0"
                    >
                      {isSel ? (
                        <CheckSquare className="w-4 h-4 text-[var(--accent)]" />
                      ) : (
                        <Square className="w-4 h-4" />
                      )}
                    </button>
                    {entry.isDir ? (
                      <Folder className="w-4 h-4 text-[var(--accent)] shrink-0" />
                    ) : entry.isArchive ? (
                      <FileArchive className="w-4 h-4 text-amber-400 shrink-0" />
                    ) : (
                      <File className="w-4 h-4 text-[#8B93A4] shrink-0" />
                    )}
                    <span className="text-[13px] text-[#F1F3F5] truncate">{entry.name}</span>
                  </div>

                  <div className="flex items-center gap-4 text-[11px] text-[#8B93A4] tabular-nums shrink-0">
                    <span className="w-20 text-right">
                      {entry.isDir ? "Folder" : formatBytes(entry.size)}
                    </span>
                    <span className="w-20 text-right hidden sm:inline">
                      {formatTimeAgo(entry.modifiedMs)}
                    </span>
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
