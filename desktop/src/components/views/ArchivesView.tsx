import React, { useEffect, useMemo, useState } from "react";
import {
  ArrowLeft,
  Edit3,
  Eye,
  FileArchive,
  FileCode2,
  FileText,
  Folder,
  FolderOpen,
  FolderOutput,
  Image as ImageIcon,
  Lock,
  Plus,
  RefreshCw,
  Search,
  Trash2,
  Unlock,
  Zap,
} from "lucide-react";
import {
  api,
  formatBytes,
  formatTimeAgo,
  getBaseName,
  isImagePreviewable,
  isTextPreviewable,
  pickArchiveFile,
  pickFiles,
  pickFolder,
  RUSTYZIP_DRAG_MIME,
} from "../../api/tauri";
import type {
  ArchiveEntry,
  ArchiveInfo,
  DiscoveredArchiveItem,
} from "../../types/rustyzip";

interface ArchivesViewProps {
  viewMode: "grid" | "list";
  openedArchivePath: string | null;
  defaultScanRoots: string[];
  onOpenArchivePath: (path: string | null) => void;
  onSelectArchiveForInspector: (item: { path: string; name: string; size?: number; format?: string }) => void;
  onExtractAllPrompt: (path: string) => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

export const ArchivesView: React.FC<ArchivesViewProps> = ({
  viewMode,
  openedArchivePath,
  defaultScanRoots,
  onOpenArchivePath,
  onSelectArchiveForInspector,
  onExtractAllPrompt,
  onNotify,
}) => {
  const [catalog, setCatalog] = useState<DiscoveredArchiveItem[]>([]);
  const [scanLoading, setScanLoading] = useState(false);
  const [catalogFilter, setCatalogFilter] = useState("");
  const [scanRoots, setScanRoots] = useState<string[]>(defaultScanRoots);

  // Open archive inspector state
  const [archiveInfo, setArchiveInfo] = useState<ArchiveInfo | null>(null);
  const [entries, setEntries] = useState<ArchiveEntry[]>([]);
  const [archiveError, setArchiveError] = useState<string | null>(null);
  const [archiveLoading, setArchiveLoading] = useState(false);
  const [loadDurationMs, setLoadDurationMs] = useState<number | null>(null);
  const [password, setPassword] = useState("");
  const [entryFilter, setEntryFilter] = useState("");
  const [selectedEntry, setSelectedEntry] = useState<ArchiveEntry | null>(null);

  // Preview state
  const [previewKind, setPreviewKind] = useState<"none" | "text" | "image" | "binary">("none");
  const [previewText, setPreviewText] = useState("");
  const [previewTruncated, setPreviewTruncated] = useState(false);
  const [previewImageUri, setPreviewImageUri] = useState("");
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);

  // ZIP edit rename modal inline
  const [renameTarget, setRenameTarget] = useState<string | null>(null);
  const [renameValue, setRenameValue] = useState("");

  useEffect(() => {
    if (defaultScanRoots.length > 0 && scanRoots.length === 0) {
      setScanRoots(defaultScanRoots);
    }
  }, [defaultScanRoots, scanRoots.length]);

  const scanCatalog = async (rootsToScan = scanRoots) => {
    if (rootsToScan.length === 0) return;
    setScanLoading(true);
    try {
      const items = await api.scanFolderArchives(rootsToScan);
      setCatalog(items);
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setScanLoading(false);
    }
  };

  useEffect(() => {
    if (!openedArchivePath && scanRoots.length > 0 && catalog.length === 0) {
      void scanCatalog(scanRoots);
    }
  }, [openedArchivePath, scanRoots.length]);

  const loadArchiveEntries = async (path: string, pw: string | null) => {
    setArchiveLoading(true);
    setArchiveError(null);
    setSelectedEntry(null);
    setPreviewKind("none");
    const t0 = performance.now();
    try {
      const res = await api.listArchive(path, pw);
      setLoadDurationMs(Math.round(performance.now() - t0));
      if (!res.ok) {
        setArchiveInfo(null);
        setEntries([]);
        setArchiveError(res.error ?? "Failed to open archive");
      } else {
        setArchiveInfo(res.info ?? null);
        setEntries(res.entries);
        onSelectArchiveForInspector({
          path,
          name: getBaseName(path),
          size: res.info?.compressedSize,
          format: res.info?.format,
        });
      }
    } catch (err) {
      setArchiveError(String(err));
    } finally {
      setArchiveLoading(false);
    }
  };

  useEffect(() => {
    if (openedArchivePath) {
      void loadArchiveEntries(openedArchivePath, password || null);
    }
  }, [openedArchivePath]);

  const handleSelectEntry = async (entry: ArchiveEntry) => {
    setSelectedEntry(entry);
    if (entry.isDir || !openedArchivePath) {
      setPreviewKind("none");
      return;
    }

    setPreviewError(null);
    if (isImagePreviewable(entry.name)) {
      setPreviewKind("image");
      setPreviewImageUri("");
      setPreviewLoading(true);
      try {
        const uri = await api.readEntryPreviewImage(
          openedArchivePath,
          entry.path,
          password || null
        );
        setPreviewImageUri(uri);
      } catch (err) {
        setPreviewError(String(err));
      } finally {
        setPreviewLoading(false);
      }
    } else if (isTextPreviewable(entry.name) || entry.size <= 64 * 1024) {
      setPreviewKind("text");
      setPreviewText("");
      setPreviewLoading(true);
      try {
        const res = await api.readEntryText(
          openedArchivePath,
          entry.path,
          password || null,
          256 * 1024
        );
        if (res.ok) {
          setPreviewText(res.text ?? "");
          setPreviewTruncated(res.truncated);
        } else {
          setPreviewError(res.error ?? "Failed to read entry");
        }
      } catch (err) {
        setPreviewError(String(err));
      } finally {
        setPreviewLoading(false);
      }
    } else {
      setPreviewKind("binary");
    }
  };

  const handleExtractSingle = async (entry: ArchiveEntry) => {
    if (!openedArchivePath) return;
    const dest = await pickFolder(`Extract "${entry.name}" to...`);
    if (!dest) return;
    try {
      const saved = await api.extractSingle(
        openedArchivePath,
        entry.path,
        dest,
        password || null
      );
      onNotify(`Extracted ${entry.name} to ${saved}`);
    } catch (err) {
      onNotify(String(err), true);
    }
  };

  const handleAddFilesToZip = async () => {
    if (!openedArchivePath) return;
    const files = await pickFiles(true);
    if (files.length === 0) return;
    try {
      const modified = await api.modifyZip(
        openedArchivePath,
        files,
        [],
        {},
        password || null
      );
      onNotify(`Updated ZIP (${modified} change(s))`);
      await loadArchiveEntries(openedArchivePath, password || null);
    } catch (err) {
      onNotify(String(err), true);
    }
  };

  const handleDeleteZipEntry = async (entryPath: string) => {
    if (!openedArchivePath) return;
    try {
      await api.modifyZip(openedArchivePath, [], [entryPath], {}, password || null);
      onNotify(`Removed ${entryPath} from ZIP`);
      await loadArchiveEntries(openedArchivePath, password || null);
    } catch (err) {
      onNotify(String(err), true);
    }
  };

  const handleConfirmRenameZipEntry = async () => {
    if (!openedArchivePath || !renameTarget || !renameValue.trim()) return;
    try {
      await api.modifyZip(
        openedArchivePath,
        [],
        [],
        { [renameTarget]: renameValue.trim() },
        password || null
      );
      onNotify(`Renamed entry to ${renameValue.trim()}`);
      setRenameTarget(null);
      await loadArchiveEntries(openedArchivePath, password || null);
    } catch (err) {
      onNotify(String(err), true);
    }
  };

  const filteredCatalog = useMemo(() => {
    const q = catalogFilter.trim().toLowerCase();
    if (!q) return catalog;
    return catalog.filter(
      (c) =>
        c.name.toLowerCase().includes(q) ||
        c.parentDir.toLowerCase().includes(q) ||
        c.format.toLowerCase().includes(q)
    );
  }, [catalog, catalogFilter]);

  const filteredEntries = useMemo(() => {
    const q = entryFilter.trim().toLowerCase();
    if (!q) return entries;
    return entries.filter((e) => e.path.toLowerCase().includes(q));
  }, [entries, entryFilter]);

  const handlePickScanFolder = async () => {
    const folder = await pickFolder("Scan Folder for Archives");
    if (!folder) return;
    const next = [folder];
    setScanRoots(next);
    await scanCatalog(next);
  };

  const handleOpenAnyArchive = async () => {
    const chosen = await pickArchiveFile();
    if (chosen) {
      onOpenArchivePath(chosen);
    }
  };

  // ARCHIVE INSPECTOR MODE
  if (openedArchivePath) {
    const isZip = openedArchivePath.toLowerCase().endsWith(".zip");
    const isRzx = archiveInfo?.format === "RZX" || openedArchivePath.toLowerCase().endsWith(".rzx");
    const ratio =
      archiveInfo && archiveInfo.totalSize > 0
        ? Math.max(
            0,
            Math.round((1 - archiveInfo.compressedSize / archiveInfo.totalSize) * 100)
          )
        : 0;

    return (
      <div className="h-full flex flex-col gap-3">
        {/* Top Inspector Bar */}
        <div className="p-3.5 rounded-xl bg-[#1E2026] border border-[#2A2D36] flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={() => onOpenArchivePath(null)}
              className="px-2.5 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
            >
              <ArrowLeft className="w-3.5 h-3.5" />
              Catalog
            </button>
            <div className="min-w-0">
              <div className="flex items-center gap-2">
                <span className="text-[14px] font-semibold text-[#F1F3F5] truncate">
                  {getBaseName(openedArchivePath)}
                </span>
                {archiveInfo && (
                  <span className="text-[10px] font-semibold px-1.5 py-0.5 rounded bg-[var(--accent-soft)] text-[var(--accent)]">
                    {archiveInfo.format}
                  </span>
                )}
                {isRzx && loadDurationMs !== null && (
                  <span className="text-[10px] font-medium px-1.5 py-0.5 rounded bg-emerald-500/12 text-emerald-400 flex items-center gap-1">
                    <Zap className="w-2.5 h-2.5" />
                    {loadDurationMs}ms index
                  </span>
                )}
                {archiveInfo?.encrypted && (
                  <span className="text-[10px] font-medium px-1.5 py-0.5 rounded bg-amber-500/15 text-amber-400 flex items-center gap-1">
                    <Lock className="w-2.5 h-2.5" />
                    Encrypted
                  </span>
                )}
              </div>
              {archiveInfo && (
                <p className="text-[11px] text-[#8B93A4] tabular-nums mt-0.5">
                  {archiveInfo.fileCount} files · {formatBytes(archiveInfo.totalSize)} →{" "}
                  {formatBytes(archiveInfo.compressedSize)} ({ratio}% saved)
                </p>
              )}
            </div>
          </div>

          <div className="flex items-center gap-2">
            {isZip && (
              <button
                type="button"
                onClick={handleAddFilesToZip}
                className="px-3 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
              >
                <Plus className="w-3.5 h-3.5 text-[var(--accent)]" />
                Add to ZIP
              </button>
            )}
            <button
              type="button"
              onClick={() => onExtractAllPrompt(openedArchivePath)}
              className="px-3 py-1.5 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
            >
              <FolderOutput className="w-3.5 h-3.5" />
              Extract All
            </button>
          </div>
        </div>

        {/* Password / Search Row */}
        <div className="flex flex-wrap items-center gap-2">
          <div className="relative flex-1 min-w-[200px]">
            <Search className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={entryFilter}
              onChange={(e) => setEntryFilter(e.target.value)}
              placeholder="Filter entries inside archive..."
              className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
            />
          </div>

          <div className="flex items-center gap-1.5">
            <div className="relative">
              <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-2.5 top-1/2 -translate-y-1/2" />
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="Archive password..."
                className="w-44 bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
              />
            </div>
            <button
              type="button"
              onClick={() => loadArchiveEntries(openedArchivePath, password || null)}
              className="px-3 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
            >
              <Unlock className="w-3.5 h-3.5 text-[var(--accent)]" />
              Reload
            </button>
          </div>
        </div>

        {archiveError ? (
          <div className="p-6 rounded-xl bg-red-500/10 border border-red-500/25 text-red-300 text-[13px]">
            {archiveError}
          </div>
        ) : (
          <div className="flex-1 min-h-0 grid grid-cols-1 lg:grid-cols-12 gap-3">
            {/* Entries List */}
            <div className="lg:col-span-7 rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden flex flex-col min-h-0">
              <div className="px-3.5 py-2 border-b border-[#2A2D36] text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] flex items-center justify-between">
                <span>Entries ({filteredEntries.length})</span>
                <span>Size</span>
              </div>
              <div className="flex-1 overflow-y-auto divide-y divide-[#2A2D36]/60">
                {archiveLoading ? (
                  <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                    Reading archive table...
                  </div>
                ) : filteredEntries.length === 0 ? (
                  <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                    No entries match your filter.
                  </div>
                ) : (
                  filteredEntries.map((entry) => {
                    const isSel = selectedEntry?.path === entry.path;
                    return (
                      <div
                        key={entry.path}
                        onClick={() => void handleSelectEntry(entry)}
                        className={`px-3.5 py-2 flex items-center justify-between gap-2 cursor-pointer transition-colors ${
                          isSel ? "bg-[var(--accent-soft)]" : "hover:bg-white/[0.03]"
                        }`}
                      >
                        <div className="flex items-center gap-2.5 min-w-0">
                          {entry.isDir ? (
                            <Folder className="w-4 h-4 text-[var(--accent)] shrink-0" />
                          ) : isImagePreviewable(entry.name) ? (
                            <ImageIcon className="w-4 h-4 text-sky-400 shrink-0" />
                          ) : (
                            <FileCode2 className="w-4 h-4 text-[#8B93A4] shrink-0" />
                          )}
                          <div className="min-w-0">
                            <div className="text-[12px] font-medium text-[#F1F3F5] truncate">
                              {entry.path}
                            </div>
                          </div>
                        </div>

                        <div className="flex items-center gap-2 shrink-0">
                          {!entry.isDir && (
                            <span className="text-[11px] text-[#8B93A4] tabular-nums">
                              {formatBytes(entry.size)}
                            </span>
                          )}
                          {!entry.isDir && (
                            <button
                              type="button"
                              onClick={(e) => {
                                e.stopPropagation();
                                void handleExtractSingle(entry);
                              }}
                              title="Extract this file"
                              className="p-1 rounded hover:bg-white/10 text-[#9CA3AF] hover:text-white cursor-pointer"
                            >
                              <FolderOutput className="w-3.5 h-3.5" />
                            </button>
                          )}
                          {isZip && (
                            <>
                              <button
                                type="button"
                                onClick={(e) => {
                                  e.stopPropagation();
                                  setRenameTarget(entry.path);
                                  setRenameValue(entry.path);
                                }}
                                title="Rename in ZIP"
                                className="p-1 rounded hover:bg-white/10 text-[#9CA3AF] hover:text-white cursor-pointer"
                              >
                                <Edit3 className="w-3.5 h-3.5" />
                              </button>
                              <button
                                type="button"
                                onClick={(e) => {
                                  e.stopPropagation();
                                  void handleDeleteZipEntry(entry.path);
                                }}
                                title="Delete from ZIP"
                                className="p-1 rounded hover:bg-red-500/20 text-[#9CA3AF] hover:text-red-400 cursor-pointer"
                              >
                                <Trash2 className="w-3.5 h-3.5" />
                              </button>
                            </>
                          )}
                        </div>
                      </div>
                    );
                  })
                )}
              </div>
            </div>

            {/* Entry Preview Pane */}
            <div className="lg:col-span-5 rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden flex flex-col min-h-0">
              <div className="px-3.5 py-2 border-b border-[#2A2D36] flex items-center justify-between">
                <span className="text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] flex items-center gap-1.5">
                  <Eye className="w-3.5 h-3.5 text-[var(--accent)]" />
                  Entry Preview
                </span>
                {selectedEntry && !selectedEntry.isDir && (
                  <button
                    type="button"
                    onClick={() => void handleExtractSingle(selectedEntry)}
                    className="text-[11px] text-[var(--accent)] hover:underline cursor-pointer"
                  >
                    Extract Entry
                  </button>
                )}
              </div>

              <div className="flex-1 overflow-auto p-3.5">
                {!selectedEntry ? (
                  <div className="h-full flex flex-col items-center justify-center text-center text-[12px] text-[#7C8494]">
                    <FileText className="w-8 h-8 mb-2 opacity-40" />
                    Click any file inside the archive to preview text, code, or images instantly.
                  </div>
                ) : selectedEntry.isDir ? (
                  <div className="text-[12px] text-[#8B93A4]">
                    Folder: <span className="text-[#F1F3F5]">{selectedEntry.path}</span>
                  </div>
                ) : previewLoading ? (
                  <div className="text-[12px] text-[#8B93A4]">Loading preview...</div>
                ) : previewError ? (
                  <div className="text-[12px] text-red-400">{previewError}</div>
                ) : previewKind === "image" && previewImageUri ? (
                  <div className="flex flex-col items-center gap-2">
                    <img
                      src={previewImageUri}
                      alt={selectedEntry.name}
                      className="max-h-[340px] rounded-lg border border-[#2A2D36] object-contain bg-[#151619]"
                    />
                    <span className="text-[11px] text-[#8B93A4]">
                      {selectedEntry.name} · {formatBytes(selectedEntry.size)}
                    </span>
                  </div>
                ) : previewKind === "text" ? (
                  <div>
                    {previewTruncated && (
                      <div className="mb-2 text-[11px] text-amber-400">
                        Showing first 256 KB of file.
                      </div>
                    )}
                    <pre className="text-[11.5px] leading-relaxed font-mono text-[#D1D5DB] whitespace-pre-wrap break-words bg-[#151619] p-3 rounded-lg border border-[#2A2D36]">
                      {previewText}
                    </pre>
                  </div>
                ) : (
                  <div className="text-[12px] text-[#8B93A4] space-y-2">
                    <p>
                      Binary entry:{" "}
                      <span className="text-[#F1F3F5] font-medium">{selectedEntry.name}</span>
                    </p>
                    <p>Uncompressed size: {formatBytes(selectedEntry.size)}</p>
                    <p>Compressed size: {formatBytes(selectedEntry.compressedSize)}</p>
                  </div>
                )}
              </div>
            </div>
          </div>
        )}

        {/* Rename ZIP Entry Modal */}
        {renameTarget && (
          <div className="fixed inset-0 z-50 bg-black/60 flex items-center justify-center p-4">
            <div className="w-full max-w-sm bg-[#1B1D22] border border-[#2A2D36] rounded-2xl p-4 space-y-3">
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Rename ZIP Entry</h3>
              <input
                type="text"
                value={renameValue}
                onChange={(e) => setRenameValue(e.target.value)}
                className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setRenameTarget(null)}
                  className="px-3 py-1.5 rounded-lg text-[12px] text-[#9CA3AF] hover:text-white cursor-pointer"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={() => void handleConfirmRenameZipEntry()}
                  className="px-3 py-1.5 rounded-lg bg-[var(--accent)] text-[#151619] text-[12px] font-semibold cursor-pointer"
                >
                  Save Rename
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    );
  }

  // CATALOG BROWSER MODE
  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="relative flex-1 min-w-[220px]">
          <Search className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            value={catalogFilter}
            onChange={(e) => setCatalogFilter(e.target.value)}
            placeholder="Filter discovered archives by name, folder, or format..."
            className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
          />
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={handlePickScanFolder}
            className="px-3 py-2 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
          >
            <FolderOpen className="w-3.5 h-3.5 text-[var(--accent)]" />
            Scan Folder
          </button>
          <button
            type="button"
            onClick={() => void scanCatalog()}
            disabled={scanLoading}
            className="px-3 py-2 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${scanLoading ? "animate-spin" : ""}`} />
            Rescan
          </button>
          <button
            type="button"
            onClick={handleOpenAnyArchive}
            className="px-3 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
          >
            <FileArchive className="w-3.5 h-3.5" />
            Open File...
          </button>
        </div>
      </div>

      {filteredCatalog.length === 0 ? (
        <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-10 text-center">
          <FileArchive className="w-9 h-9 text-[#5B6373] mx-auto mb-2.5" />
          <p className="text-[13px] text-[#9CA3AF]">
            {scanLoading
              ? "Scanning folders for archives..."
              : "No archives found in the current scan folders."}
          </p>
        </div>
      ) : viewMode === "grid" ? (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3">
          {filteredCatalog.map((item) => (
            <div
              key={item.path}
              draggable
              onDragStart={(e) =>
                e.dataTransfer.setData(RUSTYZIP_DRAG_MIME, JSON.stringify([item.path]))
              }
              onClick={() =>
                onSelectArchiveForInspector({
                  path: item.path,
                  name: item.name,
                  size: item.sizeBytes,
                  format: item.format,
                })
              }
              onDoubleClick={() => onOpenArchivePath(item.path)}
              className="p-4 rounded-xl bg-[#1E2026] hover:bg-[#242730] border border-[#2A2D36] hover:border-[var(--accent)]/50 transition-all cursor-pointer flex flex-col justify-between gap-3"
            >
              <div className="flex items-start gap-3">
                <div className="w-10 h-10 rounded-xl bg-[#151619] border border-[#2A2D36] flex items-center justify-center shrink-0">
                  <FileArchive className="w-5 h-5 text-[var(--accent)]" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-[13px] font-semibold text-[#F1F3F5] truncate" title={item.name}>
                    {item.name}
                  </div>
                  <div className="text-[11px] text-[#7C8494] truncate mt-0.5" title={item.parentDir}>
                    {item.parentDir}
                  </div>
                </div>
              </div>
              <div className="flex items-center justify-between text-[11px] text-[#8B93A4]">
                <span className="px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] font-semibold text-[10px] text-[var(--accent)]">
                  {item.format}
                </span>
                <span className="tabular-nums">
                  {formatBytes(item.sizeBytes)} · {formatTimeAgo(item.modifiedMs)}
                </span>
              </div>
            </div>
          ))}
        </div>
      ) : (
        <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] divide-y divide-[#2A2D36]">
          {filteredCatalog.map((item) => (
            <div
              key={item.path}
              draggable
              onDragStart={(e) =>
                e.dataTransfer.setData(RUSTYZIP_DRAG_MIME, JSON.stringify([item.path]))
              }
              onClick={() =>
                onSelectArchiveForInspector({
                  path: item.path,
                  name: item.name,
                  size: item.sizeBytes,
                  format: item.format,
                })
              }
              onDoubleClick={() => onOpenArchivePath(item.path)}
              className="px-4 py-2.5 hover:bg-white/[0.03] flex items-center justify-between gap-3 cursor-pointer"
            >
              <div className="flex items-center gap-3 min-w-0">
                <FileArchive className="w-4 h-4 text-[var(--accent)] shrink-0" />
                <div className="min-w-0">
                  <div className="text-[13px] font-medium text-[#F1F3F5] truncate">{item.name}</div>
                  <div className="text-[11px] text-[#7C8494] truncate">{item.parentDir}</div>
                </div>
              </div>
              <div className="flex items-center gap-3 shrink-0 text-[12px] text-[#8B93A4] tabular-nums">
                <span className="px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] text-[10px] font-semibold text-[var(--accent)]">
                  {item.format}
                </span>
                <span>{formatBytes(item.sizeBytes)}</span>
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    onOpenArchivePath(item.path);
                  }}
                  className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] cursor-pointer"
                >
                  Inspect
                </button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
};
