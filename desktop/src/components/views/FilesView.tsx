import React, {
  forwardRef,
  useCallback,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState,
} from "react";
import {
  Archive,
  ArrowDown,
  ArrowUp,
  ArrowUpDown,
  Check,
  CheckSquare,
  ChevronRight,
  Edit3,
  File,
  FileArchive,
  FileText,
  Folder,
  FolderOpen,
  FolderOutput,
  HardDrive,
  RefreshCw,
  Search,
  Link2,
  Send,
  Square,
  Trash2,
  X,
} from "lucide-react";
import {
  api,
  formatBytes,
  formatTimeAgo,
  getParentDir,
  isDocumentPath,
  RUSTYZIP_DRAG_MIME,
  searchTerms,
} from "../../api/tauri";
import type {
  DefaultPathsInfo,
  DocumentViewerTarget,
  DriveInfo,
  FsEntry,
} from "../../types/rustyzip";
import {
  ConfirmDeleteModal,
  ContextMenu,
  type ContextMenuItem,
  RenameModal,
} from "../ActionOverlays";

export interface FilesViewHandle {
  selectAll: () => void;
  clearSelection: () => void;
  triggerDelete: () => void;
  triggerRename: () => void;
  triggerOpenSelected: () => void;
  goUp: () => void;
  focusSearch: () => void;
  refresh: () => void;
  closeMenus: () => boolean;
  hasOpenOverlay: () => boolean;
}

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
  onOpenDocument: (target: DocumentViewerTarget) => void;
  onCompressPaths: (paths: string[], format?: string) => void;
  onExtractHere: (archivePath: string) => void;
  onConvertArchives: (archivePaths: string[]) => void;
  onSendToPhone: (paths: string[]) => void;
  onShareViaLink: (paths: string[], hasFolder: boolean) => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

type SortField = "name" | "type" | "size" | "modified" | "created";
type SortDir = "asc" | "desc";

const SORT_OPTIONS: Array<{ field: SortField; label: string }> = [
  { field: "name", label: "Name" },
  { field: "type", label: "Type" },
  { field: "size", label: "Size" },
  { field: "modified", label: "Date modified" },
  { field: "created", label: "Date created" },
];

// Narrow windows drop the less important columns first. Headers and rows share these widths.
const COLUMNS: Array<{
  field: SortField;
  label: string;
  className: string;
  value: (e: FsEntry) => string;
}> = [
  { field: "type", label: "Type", className: "w-16 hidden @lg:flex", value: typeLabel },
  {
    field: "size",
    label: "Size",
    className: "w-20 flex",
    value: (e) => (e.isDir ? "—" : formatBytes(e.size)),
  },
  {
    field: "modified",
    label: "Modified",
    className: "w-32 hidden @md:flex",
    value: (e) => formatDateTime(e.modifiedMs),
  },
  {
    field: "created",
    label: "Created",
    className: "w-32 hidden @3xl:flex",
    value: (e) => formatDateTime(e.createdMs),
  },
];

const Blank: React.FC<{ className?: string }> = ({ className }) => (
  <span className={className} />
);

function typeLabel(e: FsEntry): string {
  if (e.isDir) return "Folder";
  return e.extension ? e.extension.toUpperCase() : "File";
}

function formatDateTime(ms: number): string {
  if (!ms) return "—";
  return new Date(ms).toLocaleString(undefined, {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

const SORT_STORAGE_KEY = "rustyzip.files.sort";

function loadSort(): { field: SortField; dir: SortDir } {
  const [field, dir] = (localStorage.getItem(SORT_STORAGE_KEY) ?? "").split(":");
  const known = SORT_OPTIONS.find((o) => o.field === field);
  return { field: known?.field ?? "name", dir: dir === "desc" ? "desc" : "asc" };
}

const SEARCH_DEBOUNCE_MS = 250;

export const FilesView = forwardRef<FilesViewHandle, FilesViewProps>(
  (
    {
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
      onOpenDocument,
      onCompressPaths,
      onExtractHere,
      onConvertArchives,
      onSendToPhone,
      onShareViaLink,
      onNotify,
    },
    ref
  ) => {
    const [entries, setEntries] = useState<FsEntry[]>([]);
    const [loading, setLoading] = useState(false);
    const [mutating, setMutating] = useState(false);
    const [filter, setFilter] = useState("");
    const [sortField, setSortField] = useState<SortField>(() => loadSort().field);
    const [sortDir, setSortDir] = useState<SortDir>(() => loadSort().dir);
    const [sortMenu, setSortMenu] = useState<{ x: number; y: number } | null>(null);
    const sortMenuWasOpen = useRef(false);
    const [lastClickedIdx, setLastClickedIdx] = useState<number | null>(null);

    const [contextMenu, setContextMenu] = useState<{
      x: number;
      y: number;
      anchor: FsEntry;
    } | null>(null);
    const [deleteTargets, setDeleteTargets] = useState<FsEntry[] | null>(null);
    const [renameTarget, setRenameTarget] = useState<FsEntry | null>(null);

    const searchInputRef = useRef<HTMLInputElement | null>(null);
    const listRef = useRef<HTMLDivElement | null>(null);
    const revealPathRef = useRef<string | null>(null);

    const [found, setFound] = useState<FsEntry[]>([]);
    const [searching, setSearching] = useState(false);
    const [truncated, setTruncated] = useState(false);
    const [searchRun, setSearchRun] = useState(0);
    const terms = useMemo(() => searchTerms(filter), [filter]);
    const termsKey = terms.join(" ");
    const isSearch = terms.length > 0;

    const loadDir = useCallback(
      async (dir: string, reselectPath?: string) => {
        setLoading(true);
        try {
          const list = await api.listDirectory(dir);
          setEntries(list);
          setLastClickedIdx(null);
          setSearchRun((n) => n + 1);
          if (reselectPath) {
            const match = list.find(
              (e) => e.path.toLowerCase() === reselectPath.toLowerCase()
            );
            onSelectFiles(match ? [match] : []);
          }
        } catch (err) {
          onNotify(String(err), true);
        } finally {
          setLoading(false);
        }
      },
      [onNotify, onSelectFiles]
    );

    useEffect(() => {
      setFilter("");
      if (currentPath) {
        void loadDir(currentPath, revealPathRef.current ?? undefined);
      } else {
        setEntries([]);
      }
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [currentPath]);

    useEffect(() => {
      setFound([]);
      setTruncated(false);
      if (!currentPath || !termsKey) {
        setSearching(false);
        return;
      }
      setSearching(true);
      let active = true;
      let started = false;
      const timer = window.setTimeout(() => {
        started = true;
        api
          .searchFiles(currentPath, termsKey, (batch) => {
            if (!active) return;
            if (batch.entries.length > 0) {
              setFound((prev) => [...prev, ...batch.entries]);
            }
            if (batch.done) {
              setSearching(false);
              setTruncated(batch.truncated);
              // Rows are sorted now, so an old Shift+click anchor would point elsewhere.
              setLastClickedIdx(null);
            }
          })
          .catch((err) => {
            if (!active) return;
            setSearching(false);
            onNotify(String(err), true);
          });
      }, SEARCH_DEBOUNCE_MS);
      return () => {
        active = false;
        window.clearTimeout(timer);
        if (started) void api.cancelFileSearch();
      };
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [currentPath, termsKey, searchRun]);

    // After "Open File Location", bring the selected item into view.
    useEffect(() => {
      const path = revealPathRef.current;
      if (!path || !entries.some((e) => e.path === path)) return;
      revealPathRef.current = null;
      listRef.current
        ?.querySelector('[data-selected="true"]')
        ?.scrollIntoView({ block: "center" });
    }, [entries, selectedPaths]);

    const sortedEntries = useMemo(() => {
      let base = [...entries];
      if (terms.length > 0) {
        const matches = (e: FsEntry) => {
          const name = e.name.toLowerCase();
          return terms.every((t) => name.includes(t));
        };
        const here = entries.filter(matches);
        const herePaths = new Set(here.map((e) => e.path));
        base = [...here, ...found.filter((e) => matches(e) && !herePaths.has(e.path))];
        // Keep arrival order until the search ends, so rows do not move under the pointer.
        if (searching) return base;
      }

      base.sort((a, b) => {
        if (a.isDir !== b.isDir) return a.isDir ? -1 : 1;
        let cmp = 0;
        if (sortField === "name") {
          cmp = a.name.localeCompare(b.name, undefined, {
            sensitivity: "base",
            numeric: true,
          });
        } else if (sortField === "type") {
          cmp = a.extension.localeCompare(b.extension);
        } else if (sortField === "created") {
          cmp = a.createdMs - b.createdMs;
        } else if (sortField === "size") {
          cmp = a.size - b.size;
        } else {
          cmp = a.modifiedMs - b.modifiedMs;
        }
        if (cmp === 0) {
          cmp = a.name.localeCompare(b.name, undefined, {
            sensitivity: "base",
            numeric: true,
          });
        }
        return sortDir === "asc" ? cmp : -cmp;
      });
      return base;
    }, [entries, found, searching, sortDir, sortField, terms]);

    const selectedEntries = useMemo(() => {
      if (selectedPaths.length === 0) return [];
      const set = new Set(selectedPaths);
      return sortedEntries.filter((e) => set.has(e.path));
    }, [selectedPaths, sortedEntries]);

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

    const applySort = (field: SortField, dir: SortDir) => {
      setSortField(field);
      setSortDir(dir);
      setLastClickedIdx(null);
      localStorage.setItem(SORT_STORAGE_KEY, `${field}:${dir}`);
    };

    const defaultDir = (field: SortField): SortDir =>
      field === "name" || field === "type" ? "asc" : "desc";

    const toggleSort = (field: SortField) => {
      if (sortField !== field) applySort(field, defaultDir(field));
      else applySort(field, sortDir === "asc" ? "desc" : "asc");
    };

    const sortMenuItems: ContextMenuItem[] = [
      ...SORT_OPTIONS.map((o) => ({
        id: o.field,
        label: o.label,
        icon: sortField === o.field ? Check : Blank,
        onClick: () => {
          if (o.field !== sortField) applySort(o.field, defaultDir(o.field));
        },
      })),
      {
        id: "asc",
        label: "Ascending",
        icon: sortDir === "asc" ? Check : Blank,
        dividerBefore: true,
        onClick: () => applySort(sortField, "asc"),
      },
      {
        id: "desc",
        label: "Descending",
        icon: sortDir === "desc" ? Check : Blank,
        onClick: () => applySort(sortField, "desc"),
      },
    ];

    const handleRowClick = (entry: FsEntry, idx: number, e: React.MouseEvent) => {
      setContextMenu(null);
      let nextSelected: FsEntry[] = [];
      if (e.shiftKey && lastClickedIdx !== null) {
        const start = Math.min(lastClickedIdx, idx);
        const end = Math.max(lastClickedIdx, idx);
        nextSelected = sortedEntries.slice(start, end + 1);
      } else if (e.ctrlKey || e.metaKey) {
        const set = new Set(selectedPaths);
        if (set.has(entry.path)) {
          set.delete(entry.path);
        } else {
          set.add(entry.path);
        }
        nextSelected = sortedEntries.filter((x) => set.has(x.path));
        setLastClickedIdx(idx);
      } else {
        nextSelected = [entry];
        setLastClickedIdx(idx);
      }
      onSelectFiles(nextSelected);
    };

    const toggleCheckbox = (entry: FsEntry, idx: number, e: React.MouseEvent) => {
      e.stopPropagation();
      const set = new Set(selectedPaths);
      if (set.has(entry.path)) set.delete(entry.path);
      else set.add(entry.path);
      onSelectFiles(sortedEntries.filter((x) => set.has(x.path)));
      setLastClickedIdx(idx);
    };

    const openEntry = useCallback(
      (entry: FsEntry) => {
        if (entry.isDir) {
          onSelectFiles([]);
          onNavigatePath(entry.path);
        } else if (entry.isArchive) {
          onOpenArchive(entry.path);
        } else if (isDocumentPath(entry.path)) {
          onOpenDocument({ mode: "local", path: entry.path, name: entry.name });
        } else {
          void api.openInExplorer(entry.path);
        }
      },
      [onNavigatePath, onOpenArchive, onOpenDocument, onSelectFiles]
    );

    const openFileLocation = (entry: FsEntry) => {
      const parent = getParentDir(entry.path);
      revealPathRef.current = entry.path;
      if (parent.toLowerCase() === currentPath?.toLowerCase()) {
        setFilter("");
        void loadDir(parent, entry.path);
      } else {
        onNavigatePath(parent);
      }
    };

    const locationLabel = (entry: FsEntry): string => {
      const parent = getParentDir(entry.path);
      const root = (currentPath ?? "").replace(/\\+$/, "");
      const inside = parent.slice(root.length).replace(/^\\+/, "");
      return inside || "This folder";
    };

    const handleGoUp = useCallback(() => {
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
    }, [currentPath, onNavigatePath, onSelectFiles]);

    const handleConfirmDelete = async () => {
      if (!currentPath || !deleteTargets || deleteTargets.length === 0) return;
      setMutating(true);
      try {
        const paths = deleteTargets.map((t) => t.path);
        const count = await api.deleteLocalPaths(paths);
        onNotify(`Deleted ${count} item${count === 1 ? "" : "s"}`);
        setDeleteTargets(null);
        onSelectFiles([]);
        await loadDir(currentPath);
      } catch (err) {
        onNotify(String(err), true);
      } finally {
        setMutating(false);
      }
    };

    const handleConfirmRename = async (newName: string) => {
      if (!currentPath || !renameTarget) return;
      setMutating(true);
      try {
        const nextFullPath = await api.renameLocalPath(renameTarget.path, newName);
        onNotify(`Renamed "${renameTarget.name}" to "${newName}"`);
        setRenameTarget(null);
        await loadDir(currentPath, nextFullPath);
      } catch (err) {
        onNotify(String(err), true);
      } finally {
        setMutating(false);
      }
    };

    const handleRowContextMenu = (
      entry: FsEntry,
      idx: number,
      e: React.MouseEvent
    ) => {
      e.preventDefault();
      e.stopPropagation();
      if (!selectedPaths.includes(entry.path)) {
        onSelectFiles([entry]);
        setLastClickedIdx(idx);
      }
      setContextMenu({ x: e.clientX, y: e.clientY, anchor: entry });
    };

    useImperativeHandle(
      ref,
      () => ({
        selectAll: () => {
          if (!currentPath) return;
          onSelectFiles(sortedEntries);
        },
        clearSelection: () => {
          onSelectFiles([]);
          setLastClickedIdx(null);
        },
        triggerDelete: () => {
          if (currentPath && selectedEntries.length > 0) {
            setDeleteTargets(selectedEntries);
          }
        },
        triggerRename: () => {
          if (currentPath && selectedEntries.length === 1) {
            setRenameTarget(selectedEntries[0]);
          }
        },
        triggerOpenSelected: () => {
          if (!currentPath) {
            if (selectedDriveMount) {
              onNavigatePath(selectedDriveMount);
            }
            return;
          }
          if (selectedEntries.length === 1) {
            openEntry(selectedEntries[0]);
          }
        },
        goUp: () => {
          handleGoUp();
        },
        focusSearch: () => {
          searchInputRef.current?.focus();
          searchInputRef.current?.select();
        },
        refresh: () => {
          if (currentPath) {
            void loadDir(currentPath);
          }
        },
        closeMenus: () => {
          if (contextMenu) {
            setContextMenu(null);
            return true;
          }
          if (sortMenu) {
            setSortMenu(null);
            return true;
          }
          if (renameTarget) {
            setRenameTarget(null);
            return true;
          }
          if (deleteTargets) {
            setDeleteTargets(null);
            return true;
          }
          return false;
        },
        hasOpenOverlay: () => Boolean(contextMenu || sortMenu || renameTarget || deleteTargets),
      }),
      [
        contextMenu,
        currentPath,
        deleteTargets,
        handleGoUp,
        loadDir,
        onNavigatePath,
        onSelectFiles,
        openEntry,
        renameTarget,
        selectedDriveMount,
        selectedEntries,
        sortMenu,
        sortedEntries,
      ]
    );

    const dragPayloadForEntry = (entry: FsEntry): string => {
      if (selectedPaths.includes(entry.path) && selectedPaths.length > 0) {
        return JSON.stringify(selectedPaths);
      }
      return JSON.stringify([entry.path]);
    };

    const getBarTone = (pct: number) => {
      if (pct >= 90)
        return { bar: "bg-red-500", badge: "bg-red-500/15 text-red-400 border-red-500/25" };
      if (pct >= 75)
        return {
          bar: "bg-amber-400",
          badge: "bg-amber-500/15 text-amber-400 border-amber-500/25",
        };
      return {
        bar: "bg-emerald-400",
        badge: "bg-emerald-500/15 text-emerald-400 border-emerald-500/25",
      };
    };

    // DRIVES OVERVIEW
    if (!currentPath) {
      return (
        <div className="space-y-5">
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

                    <div className="w-full h-2 rounded-full bg-[#151619] overflow-hidden border border-[#2A2D36]">
                      <div
                        className={`h-full rounded-full transition-all duration-300 ${tone.bar}`}
                        style={{
                          width: `${Math.min(100, Math.max(0, drive.usagePercent))}%`,
                        }}
                      />
                    </div>

                    <div className="mt-2.5 flex items-center justify-between text-[11px] text-[#9CA3AF] tabular-nums">
                      <span>{formatBytes(drive.usedBytes)} used</span>
                      <span className="text-[#D1D5DB] font-medium">
                        {formatBytes(drive.availableBytes)} free of{" "}
                        {formatBytes(drive.totalBytes)}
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
      sortedEntries.length > 0 &&
      sortedEntries.every((e) => selectedPaths.includes(e.path));
    const selectedArchives = selectedEntries.filter((e) => !e.isDir && e.isArchive);
    const selectedBytes = selectedEntries.reduce(
      (acc, e) => acc + (e.isDir ? 0 : e.size),
      0
    );

    const contextTargets =
      contextMenu &&
      selectedPaths.includes(contextMenu.anchor.path) &&
      selectedEntries.length > 0
        ? selectedEntries
        : contextMenu
        ? [contextMenu.anchor]
        : [];
    const contextTargetPaths = contextTargets.map((t) => t.path);
    const contextArchiveTargets = contextTargets.filter((t) => !t.isDir && t.isArchive);
    const singleDocTarget =
      contextTargets.length === 1 &&
      !contextTargets[0].isDir &&
      !contextTargets[0].isArchive &&
      isDocumentPath(contextTargets[0].path)
        ? contextTargets[0]
        : null;

    const contextMenuItems: ContextMenuItem[] = contextMenu
      ? [
          ...(singleDocTarget
            ? [
                {
                  id: "read-document",
                  label: "Read Document",
                  icon: FileText,
                  onClick: () =>
                    onOpenDocument({
                      mode: "local",
                      path: singleDocTarget.path,
                      name: singleDocTarget.name,
                    }),
                } satisfies ContextMenuItem,
              ]
            : []),
          {
            id: "open",
            label:
              contextTargets.length === 1 && contextTargets[0].isDir
                ? "Open Folder"
                : contextTargets.length === 1 && contextTargets[0].isArchive
                ? "Open Archive"
                : "Show in Explorer",
            icon:
              contextTargets.length === 1 && contextTargets[0].isArchive
                ? FileArchive
                : FolderOpen,
            disabled: contextTargets.length !== 1,
            onClick: () => {
              if (!contextTargets[0]) return;
              if (singleDocTarget) {
                void api.openInExplorer(singleDocTarget.path);
              } else {
                openEntry(contextTargets[0]);
              }
            },
          },
          ...(isSearch && contextTargets.length === 1
            ? [
                {
                  id: "open-location",
                  label: "Open File Location",
                  icon: FolderOpen,
                  onClick: () => openFileLocation(contextTargets[0]),
                } satisfies ContextMenuItem,
              ]
            : []),
          {
            id: "compress-rzx",
            label: "Compress to .rzx",
            icon: Archive,
            dividerBefore: true,
            onClick: () => onCompressPaths(contextTargetPaths, "rzx"),
          },
          {
            id: "compress-zip",
            label: "Compress to .zip",
            icon: FileArchive,
            onClick: () => onCompressPaths(contextTargetPaths, "zip"),
          },
          ...(contextArchiveTargets.length === 1 && contextTargets.length === 1
            ? [
                {
                  id: "extract-here",
                  label: "Extract Here",
                  icon: FolderOutput,
                  dividerBefore: true,
                  onClick: () => onExtractHere(contextArchiveTargets[0].path),
                } satisfies ContextMenuItem,
              ]
            : []),
          ...(contextArchiveTargets.length > 0
            ? [
                {
                  id: "convert-format",
                  label:
                    contextArchiveTargets.length > 1
                      ? `Convert Format (${contextArchiveTargets.length})...`
                      : "Convert Format...",
                  icon: RefreshCw,
                  dividerBefore: !(
                    contextArchiveTargets.length === 1 && contextTargets.length === 1
                  ),
                  onClick: () =>
                    onConvertArchives(contextArchiveTargets.map((a) => a.path)),
                } satisfies ContextMenuItem,
              ]
            : []),
          {
            id: "rename",
            label: "Rename",
            icon: Edit3,
            shortcut: "F2",
            dividerBefore: true,
            disabled: contextTargets.length !== 1,
            onClick: () => {
              if (contextTargets[0]) setRenameTarget(contextTargets[0]);
            },
          },
          {
            id: "delete",
            label:
              contextTargets.length > 1
                ? `Delete (${contextTargets.length})`
                : "Delete",
            icon: Trash2,
            shortcut: "Del",
            danger: true,
            onClick: () => setDeleteTargets(contextTargets),
          },
          {
            id: "send-phone",
            label: "Send to Phone",
            icon: Send,
            dividerBefore: true,
            onClick: () => onSendToPhone(contextTargetPaths),
          },
          {
            id: "share-link",
            label: "Share via Link",
            icon: Link2,
            onClick: () =>
              onShareViaLink(contextTargetPaths, contextTargets.some((t) => t.isDir)),
          },
        ]
      : [];

    return (
      <div className="h-full flex flex-col gap-3">
        {/* Clickable Breadcrumb & Search Toolbar */}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-1.5 flex-wrap min-w-0">
            <button
              type="button"
              onClick={handleGoUp}
              title="Go Up (Backspace)"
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

            {breadcrumbs.map((bc, idx) => {
              const isLast = idx === breadcrumbs.length - 1;
              return (
                <React.Fragment key={bc.fullPath}>
                  <ChevronRight className="w-3.5 h-3.5 text-[#5E6676]" />
                  <button
                    type="button"
                    onClick={() => {
                      onSelectFiles([]);
                      onNavigatePath(bc.fullPath);
                    }}
                    className={`px-2.5 py-1.5 rounded-xl border text-[12px] cursor-pointer max-w-[160px] truncate ${
                      isLast
                        ? "bg-[var(--accent-soft)] border-[var(--accent)]/40 text-[var(--accent)] font-medium"
                        : "bg-[#1E2026] hover:bg-[#252831] border-[#2A2D36] text-[#F1F3F5]"
                    }`}
                  >
                    {bc.label}
                  </button>
                </React.Fragment>
              );
            })}
          </div>

          <div className="flex items-center gap-2">
            <div className="relative w-52">
              <Search className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                ref={searchInputRef}
                type="text"
                value={filter}
                onChange={(e) => setFilter(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key !== "Escape") return;
                  if (filter) setFilter("");
                  else e.currentTarget.blur();
                }}
                aria-label="Search this folder and its subfolders"
                title="Searches this folder and its subfolders"
                placeholder="Search files (Ctrl+F)..."
                className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-7 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
              />
              {filter && (
                <button
                  type="button"
                  onClick={() => setFilter("")}
                  aria-label="Clear search"
                  className="absolute right-2 top-1/2 -translate-y-1/2 text-[#7C8494] hover:text-white cursor-pointer"
                >
                  <X className="w-3.5 h-3.5" />
                </button>
              )}
            </div>
            <button
              type="button"
              aria-haspopup="menu"
              title="Sort by"
              onPointerDown={() => {
                // The menu closes on mousedown, so remember whether this click should only close it.
                sortMenuWasOpen.current = sortMenu !== null;
              }}
              onClick={(e) => {
                if (sortMenuWasOpen.current) {
                  sortMenuWasOpen.current = false;
                  return;
                }
                const rect = e.currentTarget.getBoundingClientRect();
                setSortMenu({ x: rect.left, y: rect.bottom + 4 });
              }}
              className="px-2.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer whitespace-nowrap"
            >
              <ArrowUpDown className="w-3.5 h-3.5 text-[#7C8494]" />
              Sort: {SORT_OPTIONS.find((o) => o.field === sortField)?.label}
              {sortDir === "asc" ? (
                <ArrowUp className="w-3 h-3 text-[var(--accent)]" />
              ) : (
                <ArrowDown className="w-3 h-3 text-[var(--accent)]" />
              )}
            </button>
            <button
              type="button"
              onClick={() => onSelectFiles(allSelected ? [] : sortedEntries)}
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

        {/* Contextual Selection Bar */}
        {selectedEntries.length > 0 && (
          <div className="px-3.5 py-2 rounded-xl bg-[#1E2026] border border-[var(--accent)]/40 flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2.5 text-[12px]">
              <span className="font-semibold text-[var(--accent)]">
                {selectedEntries.length} selected
              </span>
              {selectedBytes > 0 && (
                <span className="text-[#8B93A4] tabular-nums">
                  {formatBytes(selectedBytes)}
                </span>
              )}
              <button
                type="button"
                onClick={() => onSelectFiles([])}
                className="text-[11px] text-[#8B93A4] hover:text-white cursor-pointer flex items-center gap-0.5"
              >
                <X className="w-3 h-3" />
                Clear
              </button>
            </div>

            <div className="flex items-center gap-1.5 flex-wrap">
              {selectedEntries.length === 1 &&
                !selectedEntries[0].isDir &&
                !selectedEntries[0].isArchive &&
                isDocumentPath(selectedEntries[0].path) && (
                  <button
                    type="button"
                    onClick={() =>
                      onOpenDocument({
                        mode: "local",
                        path: selectedEntries[0].path,
                        name: selectedEntries[0].name,
                      })
                    }
                    className="px-2.5 py-1 rounded-lg bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 border border-[var(--accent)]/40 text-[var(--accent)] text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
                  >
                    <FileText className="w-3.5 h-3.5" />
                    Read Document
                  </button>
                )}
              <button
                type="button"
                onClick={() => onCompressPaths(selectedPaths, "rzx")}
                className="px-2.5 py-1 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
              >
                <Archive className="w-3.5 h-3.5" />
                Compress
              </button>
              <button
                type="button"
                onClick={() =>
                  onShareViaLink(selectedPaths, selectedEntries.some((e) => e.isDir))
                }
                className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
              >
                <Link2 className="w-3.5 h-3.5 text-[var(--accent)]" />
                Share via Link
              </button>
              {selectedArchives.length === 1 && selectedEntries.length === 1 && (
                <button
                  type="button"
                  onClick={() => onExtractHere(selectedArchives[0].path)}
                  className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
                >
                  <FolderOutput className="w-3.5 h-3.5 text-[var(--accent)]" />
                  Extract Here
                </button>
              )}
              {selectedArchives.length > 0 && (
                <button
                  type="button"
                  onClick={() =>
                    onConvertArchives(selectedArchives.map((a) => a.path))
                  }
                  className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
                >
                  <RefreshCw className="w-3.5 h-3.5 text-[var(--accent)]" />
                  Convert Format...
                </button>
              )}
              {selectedEntries.length === 1 && (
                <button
                  type="button"
                  onClick={() => setRenameTarget(selectedEntries[0])}
                  className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
                >
                  <Edit3 className="w-3.5 h-3.5" />
                  Rename (F2)
                </button>
              )}
              <button
                type="button"
                onClick={() => setDeleteTargets(selectedEntries)}
                className="px-2.5 py-1 rounded-lg bg-red-500/15 hover:bg-red-500/25 border border-red-500/30 text-red-300 text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Delete (Del)
              </button>
              <button
                type="button"
                onClick={() => onSendToPhone(selectedPaths)}
                className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
              >
                <Send className="w-3.5 h-3.5 text-emerald-400" />
                Phone
              </button>
            </div>
          </div>
        )}

        {isSearch && (
          <div
            role="status"
            className="px-1 text-[12px] text-[#8B93A4] flex items-center gap-1.5"
          >
            {searching && (
              <RefreshCw className="w-3.5 h-3.5 animate-spin text-[var(--accent)]" />
            )}
            {searching
              ? `Searching subfolders... ${sortedEntries.length} found`
              : truncated
              ? `Showing the first ${sortedEntries.length} results. Type more of the name to narrow it down.`
              : `${sortedEntries.length} found in this folder and its subfolders`}
          </div>
        )}

        {/* File List / Grid */}
        <div className="flex-1 min-h-0 rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden flex flex-col @container">
          {/* Column Header Sorting Bar */}
          <div className="px-3.5 py-2 border-b border-[#2A2D36] text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] flex items-center justify-between gap-3 select-none shrink-0 bg-[#1B1D22]/60">
            <div className="flex items-center gap-2.5 min-w-0">
              <button
                type="button"
                onClick={() => onSelectFiles(allSelected ? [] : sortedEntries)}
                title={allSelected ? "Clear selection" : "Select all"}
                className="text-[#7C8494] hover:text-white cursor-pointer shrink-0"
              >
                {allSelected ? (
                  <CheckSquare className="w-4 h-4 text-[var(--accent)]" />
                ) : (
                  <Square className="w-4 h-4" />
                )}
              </button>
              <button
                type="button"
                onClick={() => toggleSort("name")}
                className={`flex items-center gap-1 hover:text-white cursor-pointer ${
                  sortField === "name" ? "text-[#F1F3F5]" : ""
                }`}
              >
                <span>Name ({sortedEntries.length})</span>
                {sortField === "name" &&
                  (sortDir === "asc" ? (
                    <ArrowUp className="w-3 h-3 text-[var(--accent)]" />
                  ) : (
                    <ArrowDown className="w-3 h-3 text-[var(--accent)]" />
                  ))}
              </button>
            </div>

            <div className="flex items-center gap-4 shrink-0">
              {COLUMNS.map((col) => (
                <button
                  key={col.field}
                  type="button"
                  onClick={() => toggleSort(col.field)}
                  className={`${col.className} items-center justify-end gap-1 hover:text-white cursor-pointer ${
                    sortField === col.field ? "text-[#F1F3F5]" : ""
                  }`}
                >
                  <span>{col.label}</span>
                  {sortField === col.field &&
                    (sortDir === "asc" ? (
                      <ArrowUp className="w-3 h-3 text-[var(--accent)]" />
                    ) : (
                      <ArrowDown className="w-3 h-3 text-[var(--accent)]" />
                    ))}
                </button>
              ))}
            </div>
          </div>

          <div ref={listRef} className="flex-1 overflow-y-auto">
            {loading ? (
              <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                Loading folder...
              </div>
            ) : sortedEntries.length === 0 ? (
              <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                {isSearch
                  ? searching
                    ? "Searching..."
                    : "No files or folders match your search."
                  : "This folder is empty."}
              </div>
            ) : viewMode === "grid" ? (
              <div className="p-3 grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 gap-2.5">
                {sortedEntries.map((entry, idx) => {
                  const isSel = selectedPaths.includes(entry.path);
                  return (
                    <div
                      key={entry.path}
                      data-selected={isSel}
                      draggable
                      onDragStart={(e) =>
                        e.dataTransfer.setData(
                          RUSTYZIP_DRAG_MIME,
                          dragPayloadForEntry(entry)
                        )
                      }
                      onClick={(e) => handleRowClick(entry, idx, e)}
                      onDoubleClick={() => openEntry(entry)}
                      onContextMenu={(e) => handleRowContextMenu(entry, idx, e)}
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
                        ) : isDocumentPath(entry.path) ? (
                          <FileText className="w-5 h-5 text-sky-400" />
                        ) : (
                          <File className="w-5 h-5 text-[#8B93A4]" />
                        )}
                        <button
                          type="button"
                          onClick={(e) => toggleCheckbox(entry, idx, e)}
                          className="text-[#8B93A4] hover:text-white cursor-pointer"
                        >
                          {isSel ? (
                            <CheckSquare className="w-3.5 h-3.5 text-[var(--accent)]" />
                          ) : (
                            <Square className="w-3.5 h-3.5" />
                          )}
                        </button>
                      </div>
                      <div
                        className="text-[12px] font-medium text-[#F1F3F5] truncate"
                        title={entry.name}
                      >
                        {entry.name}
                      </div>
                      {isSearch && (
                        <div
                          className="text-[11px] text-[#8B93A4] truncate"
                          title={entry.path}
                        >
                          {locationLabel(entry)}
                        </div>
                      )}
                      <div className="text-[11px] text-[#7C8494] mt-0.5 tabular-nums flex items-center justify-between gap-1">
                        <span>{entry.isDir ? "Folder" : formatBytes(entry.size)}</span>
                        <span>{formatTimeAgo(entry.modifiedMs)}</span>
                      </div>
                    </div>
                  );
                })}
              </div>
            ) : (
              <div className="divide-y divide-[#2A2D36]/60">
                {sortedEntries.map((entry, idx) => {
                  const isSel = selectedPaths.includes(entry.path);
                  return (
                    <div
                      key={entry.path}
                      data-selected={isSel}
                      draggable
                      onDragStart={(e) =>
                        e.dataTransfer.setData(
                          RUSTYZIP_DRAG_MIME,
                          dragPayloadForEntry(entry)
                        )
                      }
                      onClick={(e) => handleRowClick(entry, idx, e)}
                      onDoubleClick={() => openEntry(entry)}
                      onContextMenu={(e) => handleRowContextMenu(entry, idx, e)}
                      className={`px-3.5 py-2 flex items-center justify-between gap-3 cursor-pointer select-none transition-colors ${
                        isSel ? "bg-[var(--accent-soft)]" : "hover:bg-white/[0.03]"
                      }`}
                    >
                      <div className="flex items-center gap-2.5 min-w-0">
                        <button
                          type="button"
                          onClick={(e) => toggleCheckbox(entry, idx, e)}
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
                        ) : isDocumentPath(entry.path) ? (
                          <FileText className="w-4 h-4 text-sky-400 shrink-0" />
                        ) : (
                          <File className="w-4 h-4 text-[#8B93A4] shrink-0" />
                        )}
                        <div className="min-w-0">
                          <div className="text-[13px] text-[#F1F3F5] truncate">
                            {entry.name}
                          </div>
                          {isSearch && (
                            <div
                              className="text-[11px] text-[#8B93A4] truncate"
                              title={entry.path}
                            >
                              {locationLabel(entry)}
                            </div>
                          )}
                        </div>
                      </div>

                      <div className="flex items-center gap-4 text-[11px] text-[#8B93A4] tabular-nums shrink-0">
                        {COLUMNS.map((col) => (
                          <span key={col.field} className={`${col.className} justify-end`}>
                            <span className="truncate">{col.value(entry)}</span>
                          </span>
                        ))}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>

        {sortMenu && (
          <ContextMenu
            x={sortMenu.x}
            y={sortMenu.y}
            items={sortMenuItems}
            onClose={() => setSortMenu(null)}
          />
        )}

        {/* Right-Click Context Menu */}
        {contextMenu && (
          <ContextMenu
            x={contextMenu.x}
            y={contextMenu.y}
            items={contextMenuItems}
            onClose={() => setContextMenu(null)}
          />
        )}

        {/* Rename Modal */}
        {renameTarget && (
          <RenameModal
            title={renameTarget.isDir ? "Rename Folder" : "Rename File"}
            subtitle={renameTarget.path}
            initialValue={renameTarget.name}
            selectStemOnly={!renameTarget.isDir}
            busy={mutating}
            onCancel={() => setRenameTarget(null)}
            onConfirm={(newName) => void handleConfirmRename(newName)}
          />
        )}

        {/* Delete Confirmation Modal */}
        {deleteTargets && (
          <ConfirmDeleteModal
            title="Delete Local Item(s)"
            message={`Permanently delete ${deleteTargets.length} selected item${
              deleteTargets.length === 1 ? "" : "s"
            }? This removes files and folders directly without moving them to the Recycle Bin.`}
            items={deleteTargets.map((t) => t.name)}
            confirmLabel={`Delete (${deleteTargets.length})`}
            busy={mutating}
            onCancel={() => setDeleteTargets(null)}
            onConfirm={() => void handleConfirmDelete()}
          />
        )}
      </div>
    );
  }
);

FilesView.displayName = "FilesView";
