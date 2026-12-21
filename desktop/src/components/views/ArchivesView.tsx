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
  ArrowDown,
  ArrowLeft,
  ArrowUp,
  CheckSquare,
  ChevronRight,
  Copy,
  Edit3,
  Eye,
  FileArchive,
  FileCode2,
  FileText,
  Folder,
  FolderOpen,
  FolderOutput,
  FolderTree,
  Image as ImageIcon,
  List as ListIcon,
  Lock,
  Plus,
  RefreshCw,
  Search,
  Square,
  Trash2,
  Unlock,
  UploadCloud,
  X,
  Zap,
} from "lucide-react";
import {
  api,
  formatBytes,
  formatTimeAgo,
  getBaseName,
  getParentDir,
  isDocumentPath,
  isEditableArchivePath,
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
  DocumentViewerTarget,
  SelectedArchiveEntrySummary,
} from "../../types/rustyzip";
import {
  ConfirmDeleteModal,
  ContextMenu,
  type ContextMenuItem,
  RenameModal,
} from "../ActionOverlays";

export interface ArchivesViewHandle {
  selectAll: () => void;
  clearSelection: () => void;
  triggerDelete: () => void;
  triggerRename: () => void;
  triggerOpenSelected: () => void;
  triggerExtractSelected: () => void;
  goUp: () => void;
  focusSearch: () => void;
  addPathsFromDrop: (paths: string[]) => Promise<void>;
  refresh: () => void;
  closeMenus: () => boolean;
  hasOpenOverlay: () => boolean;
}

interface ArchivesViewProps {
  viewMode: "grid" | "list";
  openedArchivePath: string | null;
  defaultScanRoots: string[];
  isNativeDropHovering?: boolean;
  onOpenArchivePath: (path: string | null) => void;
  onOpenDocument: (target: DocumentViewerTarget) => void;
  onSelectArchiveForInspector: (item: {
    path: string;
    name: string;
    size?: number;
    format?: string;
    isOpen?: boolean;
    editable?: boolean;
    selectedEntries?: SelectedArchiveEntrySummary[];
  }) => void;
  onSelectedEntriesChange?: (
    entries: SelectedArchiveEntrySummary[],
    editable: boolean
  ) => void;
  onExtractAllPrompt: (path: string) => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

interface DisplayedArchiveItem {
  path: string; // canonical archive path (folders end with '/')
  displayName: string;
  isDir: boolean;
  size: number;
  compressedSize: number;
  encrypted: boolean;
  modified: number;
  childFileCount: number;
}

function normalizeArchiveEntryPath(raw: string): string {
  return raw.replace(/\\/g, "/").replace(/^\/+/, "").replace(/\/+$/, "");
}

export const ArchivesView = forwardRef<ArchivesViewHandle, ArchivesViewProps>(
  (
    {
      viewMode,
      openedArchivePath,
      defaultScanRoots,
      isNativeDropHovering = false,
      onOpenArchivePath,
      onOpenDocument,
      onSelectArchiveForInspector,
      onSelectedEntriesChange,
      onExtractAllPrompt,
      onNotify,
    },
    ref
  ) => {
    const [catalog, setCatalog] = useState<DiscoveredArchiveItem[]>([]);
    const [scanLoading, setScanLoading] = useState(false);
    const [catalogFilter, setCatalogFilter] = useState("");
    const [selectedCatalogPath, setSelectedCatalogPath] = useState<string | null>(null);
    const [scanRoots, setScanRoots] = useState<string[]>(defaultScanRoots);

    // Open archive state
    const [archiveInfo, setArchiveInfo] = useState<ArchiveInfo | null>(null);
    const [entries, setEntries] = useState<ArchiveEntry[]>([]);
    const [archiveError, setArchiveError] = useState<string | null>(null);
    const [archiveLoading, setArchiveLoading] = useState(false);
    const [modifying, setModifying] = useState(false);
    const [loadDurationMs, setLoadDurationMs] = useState<number | null>(null);
    const [password, setPassword] = useState("");
    const [entryFilter, setEntryFilter] = useState("");

    // Hierarchy, sorting & multi-select
    const [layoutMode, setLayoutMode] = useState<"folder" | "flat">("folder");
    const [currentSubPath, setCurrentSubPath] = useState<string>("");
    const [sortField, setSortField] = useState<"name" | "size">("name");
    const [sortDir, setSortDir] = useState<"asc" | "desc">("asc");
    const [selectedPaths, setSelectedPaths] = useState<string[]>([]);
    const [lastClickedIdx, setLastClickedIdx] = useState<number | null>(null);

    // Preview state
    const [previewEntry, setPreviewEntry] = useState<DisplayedArchiveItem | null>(null);
    const [previewKind, setPreviewKind] = useState<
      "none" | "text" | "image" | "document" | "binary"
    >("none");
    const [previewText, setPreviewText] = useState("");
    const [previewTruncated, setPreviewTruncated] = useState(false);
    const [previewImageUri, setPreviewImageUri] = useState("");
    const [previewLoading, setPreviewLoading] = useState(false);
    const [previewError, setPreviewError] = useState<string | null>(null);

    // Overlays: Context menu, Rename modal, Delete confirm modal
    const [contextMenu, setContextMenu] = useState<{
      x: number;
      y: number;
      anchor: DisplayedArchiveItem;
    } | null>(null);
    const [renameTarget, setRenameTarget] = useState<DisplayedArchiveItem | null>(null);
    const [deleteTargets, setDeleteTargets] = useState<DisplayedArchiveItem[] | null>(null);

    const searchInputRef = useRef<HTMLInputElement | null>(null);

    const isEditable = useMemo(() => {
      if (!openedArchivePath) return false;
      if (archiveInfo) {
        return archiveInfo.format === "ZIP" || archiveInfo.format === "RZX";
      }
      return isEditableArchivePath(openedArchivePath);
    }, [archiveInfo, openedArchivePath]);

    useEffect(() => {
      if (defaultScanRoots.length > 0 && scanRoots.length === 0) {
        setScanRoots(defaultScanRoots);
      }
    }, [defaultScanRoots, scanRoots.length]);

    const scanCatalog = useCallback(
      async (rootsToScan = scanRoots) => {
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
      },
      [onNotify, scanRoots]
    );

    useEffect(() => {
      if (!openedArchivePath && scanRoots.length > 0 && catalog.length === 0) {
        void scanCatalog(scanRoots);
      }
    }, [catalog.length, openedArchivePath, scanCatalog, scanRoots]);

    const loadArchiveEntries = useCallback(
      async (path: string, pw: string | null, preserveNav = false) => {
        setArchiveLoading(true);
        setArchiveError(null);
        if (!preserveNav) {
          setCurrentSubPath("");
          setEntryFilter("");
          setSelectedPaths([]);
          setLastClickedIdx(null);
          setPreviewEntry(null);
          setPreviewKind("none");
        }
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
            const editableNow = res.info
              ? res.info.format === "ZIP" || res.info.format === "RZX"
              : isEditableArchivePath(path);
            onSelectArchiveForInspector({
              path,
              name: getBaseName(path),
              size: res.info?.compressedSize,
              format: res.info?.format,
              isOpen: true,
              editable: editableNow,
              selectedEntries: [],
            });
          }
        } catch (err) {
          setArchiveError(String(err));
        } finally {
          setArchiveLoading(false);
        }
      },
      [onSelectArchiveForInspector]
    );

    useEffect(() => {
      if (openedArchivePath) {
        void loadArchiveEntries(openedArchivePath, password || null, false);
      } else {
        setSelectedPaths([]);
        setCurrentSubPath("");
        setPreviewEntry(null);
        setPreviewKind("none");
        onSelectedEntriesChange?.([], false);
      }
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [openedArchivePath]);

    // If current subfolder no longer exists after reload (e.g., deleted), walk up
    useEffect(() => {
      if (!currentSubPath || entries.length === 0) return;
      const prefix = `${currentSubPath}/`;
      const exists = entries.some((e) => {
        const norm = normalizeArchiveEntryPath(e.path);
        return norm === currentSubPath || norm.startsWith(prefix);
      });
      if (!exists) {
        setCurrentSubPath("");
      }
    }, [currentSubPath, entries]);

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

    // Build displayed items (Folder View hierarchy or Flat View / search)
    const displayedItems = useMemo(() => {
      const q = entryFilter.trim().toLowerCase();
      const list: DisplayedArchiveItem[] = [];

      if (layoutMode === "flat" || q.length > 0) {
        for (const e of entries) {
          const norm = normalizeArchiveEntryPath(e.path);
          if (!norm) continue;
          if (q && !norm.toLowerCase().includes(q)) continue;
          list.push({
            path: e.isDir ? `${norm}/` : norm,
            displayName: norm,
            isDir: e.isDir,
            size: e.size,
            compressedSize: e.compressedSize,
            encrypted: e.encrypted,
            modified: e.modified,
            childFileCount: 0,
          });
        }
      } else {
        const childrenMap = new Map<string, DisplayedArchiveItem>();
        const prefix = currentSubPath ? `${currentSubPath}/` : "";

        for (const e of entries) {
          const norm = normalizeArchiveEntryPath(e.path);
          if (!norm) continue;
          if (currentSubPath) {
            if (norm === currentSubPath) continue;
            if (!norm.startsWith(prefix)) continue;
          }

          const rel = currentSubPath ? norm.slice(prefix.length) : norm;
          if (!rel) continue;
          const slashIdx = rel.indexOf("/");

          if (slashIdx === -1 && !e.isDir) {
            childrenMap.set(norm, {
              path: norm,
              displayName: rel,
              isDir: false,
              size: e.size,
              compressedSize: e.compressedSize,
              encrypted: e.encrypted,
              modified: e.modified,
              childFileCount: 0,
            });
          } else {
            const seg = slashIdx === -1 ? rel : rel.slice(0, slashIdx);
            const folderNorm = currentSubPath ? `${currentSubPath}/${seg}` : seg;
            const folderKey = `${folderNorm}/`;
            let folderItem = childrenMap.get(folderKey);
            if (!folderItem) {
              folderItem = {
                path: folderKey,
                displayName: seg,
                isDir: true,
                size: 0,
                compressedSize: 0,
                encrypted: false,
                modified: e.modified,
                childFileCount: 0,
              };
              childrenMap.set(folderKey, folderItem);
            }
            if (!e.isDir) {
              folderItem.size += e.size;
              folderItem.compressedSize += e.compressedSize;
              folderItem.childFileCount += 1;
            }
            if (e.encrypted) {
              folderItem.encrypted = true;
            }
          }
        }
        list.push(...childrenMap.values());
      }

      list.sort((a, b) => {
        if (a.isDir !== b.isDir) return a.isDir ? -1 : 1;
        let cmp = 0;
        if (sortField === "name") {
          cmp = a.displayName.localeCompare(b.displayName, undefined, {
            sensitivity: "base",
            numeric: true,
          });
        } else {
          cmp = a.size - b.size;
        }
        if (cmp === 0) {
          cmp = a.displayName.localeCompare(b.displayName, undefined, {
            sensitivity: "base",
            numeric: true,
          });
        }
        return sortDir === "asc" ? cmp : -cmp;
      });

      return list;
    }, [currentSubPath, entries, entryFilter, layoutMode, sortDir, sortField]);

    const selectedItems = useMemo(() => {
      if (selectedPaths.length === 0) return [];
      const set = new Set(selectedPaths);
      return displayedItems.filter((it) => set.has(it.path));
    }, [displayedItems, selectedPaths]);

    // Sync selection summaries up to App / Inspector
    useEffect(() => {
      if (!openedArchivePath) return;
      const summaries: SelectedArchiveEntrySummary[] = selectedItems.map((it) => ({
        path: it.path,
        name: it.displayName,
        isDir: it.isDir,
        size: it.size,
      }));
      onSelectedEntriesChange?.(summaries, isEditable);
    }, [isEditable, onSelectedEntriesChange, openedArchivePath, selectedItems]);

    const breadcrumbs = useMemo(() => {
      if (!currentSubPath) return [];
      const parts = currentSubPath.split("/").filter(Boolean);
      const out: Array<{ label: string; subPath: string }> = [];
      let acc = "";
      for (const p of parts) {
        acc = acc ? `${acc}/${p}` : p;
        out.push({ label: p, subPath: acc });
      }
      return out;
    }, [currentSubPath]);

    const openItemInDocumentViewer = useCallback(
      (item: DisplayedArchiveItem) => {
        if (!openedArchivePath || item.isDir) return;
        onOpenDocument({
          mode: "archive",
          archivePath: openedArchivePath,
          entryPath: item.path,
          name: item.displayName,
          password: password || null,
        });
      },
      [onOpenDocument, openedArchivePath, password]
    );

    const loadPreviewForEntry = useCallback(
      async (item: DisplayedArchiveItem) => {
        setPreviewEntry(item);
        if (item.isDir || !openedArchivePath) {
          setPreviewKind("none");
          return;
        }

        setPreviewError(null);
        const fileName = getBaseName(item.path);
        const lowerName = fileName.toLowerCase();
        const isTextReadableDoc =
          lowerName.endsWith(".md") ||
          lowerName.endsWith(".markdown") ||
          lowerName.endsWith(".csv") ||
          lowerName.endsWith(".tsv");

        if (isImagePreviewable(fileName)) {
          setPreviewKind("image");
          setPreviewImageUri("");
          setPreviewLoading(true);
          try {
            const uri = await api.readEntryPreviewImage(
              openedArchivePath,
              item.path,
              password || null
            );
            setPreviewImageUri(uri);
          } catch (err) {
            setPreviewError(String(err));
          } finally {
            setPreviewLoading(false);
          }
        } else if (isDocumentPath(fileName) && !isTextReadableDoc) {
          setPreviewKind("document");
          setPreviewLoading(false);
        } else if (isTextPreviewable(fileName) || isTextReadableDoc || item.size <= 64 * 1024) {
          setPreviewKind("text");
          setPreviewText("");
          setPreviewLoading(true);
          try {
            const res = await api.readEntryText(
              openedArchivePath,
              item.path,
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
      },
      [openedArchivePath, password]
    );

    const handleRowClick = (
      item: DisplayedArchiveItem,
      idx: number,
      e: React.MouseEvent
    ) => {
      setContextMenu(null);
      let nextPaths: string[] = [];
      if (e.shiftKey && lastClickedIdx !== null) {
        const start = Math.min(lastClickedIdx, idx);
        const end = Math.max(lastClickedIdx, idx);
        nextPaths = displayedItems.slice(start, end + 1).map((x) => x.path);
      } else if (e.ctrlKey || e.metaKey) {
        const set = new Set(selectedPaths);
        if (set.has(item.path)) set.delete(item.path);
        else set.add(item.path);
        nextPaths = displayedItems.filter((x) => set.has(x.path)).map((x) => x.path);
        setLastClickedIdx(idx);
      } else {
        nextPaths = [item.path];
        setLastClickedIdx(idx);
        if (!item.isDir) {
          void loadPreviewForEntry(item);
        }
      }
      setSelectedPaths(nextPaths);
    };

    const toggleCheckbox = (
      item: DisplayedArchiveItem,
      idx: number,
      e: React.MouseEvent
    ) => {
      e.stopPropagation();
      const set = new Set(selectedPaths);
      if (set.has(item.path)) set.delete(item.path);
      else set.add(item.path);
      setSelectedPaths(displayedItems.filter((x) => set.has(x.path)).map((x) => x.path));
      setLastClickedIdx(idx);
    };

    const handleRowDoubleClick = (item: DisplayedArchiveItem) => {
      if (item.isDir) {
        const nextSub = normalizeArchiveEntryPath(item.path);
        setCurrentSubPath(nextSub);
        setEntryFilter("");
        setLayoutMode("folder");
        setSelectedPaths([]);
        setLastClickedIdx(null);
      } else if (isDocumentPath(item.displayName)) {
        openItemInDocumentViewer(item);
      } else {
        void loadPreviewForEntry(item);
      }
    };

    const handleExtractTargets = useCallback(
      async (targets: DisplayedArchiveItem[], directDestDir?: string) => {
        if (!openedArchivePath || targets.length === 0) return;
        const dest =
          directDestDir ??
          (await pickFolder(
            targets.length === 1
              ? `Extract "${targets[0].displayName}" to...`
              : `Extract ${targets.length} selected items to...`
          ));
        if (!dest) return;
        try {
          const entryPaths = targets.map((t) => t.path);
          const extracted = await api.extractSelected(
            openedArchivePath,
            entryPaths,
            dest,
            password || null,
            true
          );
          onNotify(
            `Extracted ${extracted.length} file${extracted.length === 1 ? "" : "s"} to ${dest}`
          );
        } catch (err) {
          onNotify(String(err), true);
        }
      },
      [onNotify, openedArchivePath, password]
    );

    const handleAddFiles = useCallback(
      async (pathsToAdd?: string[]) => {
        if (!openedArchivePath) return;
        if (!isEditable) {
          onNotify("Adding files is only supported for .zip and .rzx archives", true);
          return;
        }
        const files = pathsToAdd ?? (await pickFiles(true));
        if (files.length === 0) return;
        setModifying(true);
        try {
          const modified = await api.modifyArchive(
            openedArchivePath,
            files,
            [],
            {},
            password || null
          );
          onNotify(
            `Added ${files.length} item${files.length === 1 ? "" : "s"} (${modified} update${
              modified === 1 ? "" : "s"
            })`
          );
          await loadArchiveEntries(openedArchivePath, password || null, true);
        } catch (err) {
          onNotify(String(err), true);
        } finally {
          setModifying(false);
        }
      },
      [isEditable, loadArchiveEntries, onNotify, openedArchivePath, password]
    );

    const handleConfirmDelete = async () => {
      if (!openedArchivePath || !deleteTargets || deleteTargets.length === 0) return;
      setModifying(true);
      try {
        const pathsToDelete = deleteTargets.map((t) => t.path);
        const modified = await api.modifyArchive(
          openedArchivePath,
          [],
          pathsToDelete,
          {},
          password || null
        );
        onNotify(
          `Removed ${pathsToDelete.length} item${pathsToDelete.length === 1 ? "" : "s"} (${modified} entry update${
            modified === 1 ? "" : "s"
          })`
        );
        setDeleteTargets(null);
        setSelectedPaths([]);
        if (previewEntry && pathsToDelete.includes(previewEntry.path)) {
          setPreviewEntry(null);
          setPreviewKind("none");
        }
        await loadArchiveEntries(openedArchivePath, password || null, true);
      } catch (err) {
        onNotify(String(err), true);
      } finally {
        setModifying(false);
      }
    };

    const handleConfirmRename = async (rawNewName: string) => {
      if (!openedArchivePath || !renameTarget) return;
      const cleanedInput = rawNewName.replace(/\\/g, "/").replace(/^\/+|\/+$/g, "");
      if (!cleanedInput) return;

      const oldKey = normalizeArchiveEntryPath(renameTarget.path);
      let newPath = cleanedInput;
      if (
        layoutMode === "folder" &&
        !entryFilter.trim() &&
        !cleanedInput.includes("/") &&
        currentSubPath
      ) {
        newPath = `${currentSubPath}/${cleanedInput}`;
      }

      if (oldKey === newPath) {
        setRenameTarget(null);
        return;
      }

      setModifying(true);
      try {
        await api.modifyArchive(
          openedArchivePath,
          [],
          [],
          { [oldKey]: newPath },
          password || null
        );
        onNotify(`Renamed "${renameTarget.displayName}" to "${cleanedInput}"`);
        setRenameTarget(null);
        setSelectedPaths([renameTarget.isDir ? `${newPath}/` : newPath]);
        await loadArchiveEntries(openedArchivePath, password || null, true);
      } catch (err) {
        onNotify(String(err), true);
      } finally {
        setModifying(false);
      }
    };

    const toggleSort = (field: "name" | "size") => {
      if (sortField === field) {
        setSortDir((d) => (d === "asc" ? "desc" : "asc"));
      } else {
        setSortField(field);
        setSortDir(field === "size" ? "desc" : "asc");
      }
    };

    const handleRowContextMenu = (
      item: DisplayedArchiveItem,
      idx: number,
      e: React.MouseEvent
    ) => {
      e.preventDefault();
      e.stopPropagation();
      if (!selectedPaths.includes(item.path)) {
        setSelectedPaths([item.path]);
        setLastClickedIdx(idx);
      }
      setContextMenu({ x: e.clientX, y: e.clientY, anchor: item });
    };

    useImperativeHandle(
      ref,
      () => ({
        selectAll: () => {
          if (!openedArchivePath) return;
          setSelectedPaths(displayedItems.map((it) => it.path));
        },
        clearSelection: () => {
          setSelectedPaths([]);
          setLastClickedIdx(null);
        },
        triggerDelete: () => {
          if (!openedArchivePath || selectedItems.length === 0) return;
          if (!isEditable) {
            onNotify("Deleting entries is only supported in .zip and .rzx archives", true);
            return;
          }
          setDeleteTargets(selectedItems);
        },
        triggerRename: () => {
          if (!openedArchivePath || selectedItems.length !== 1) return;
          if (!isEditable) {
            onNotify("Renaming entries is only supported in .zip and .rzx archives", true);
            return;
          }
          setRenameTarget(selectedItems[0]);
        },
        triggerOpenSelected: () => {
          if (!openedArchivePath) {
            if (selectedCatalogPath) {
              onOpenArchivePath(selectedCatalogPath);
            }
            return;
          }
          if (selectedItems.length === 1) {
            handleRowDoubleClick(selectedItems[0]);
          }
        },
        triggerExtractSelected: () => {
          if (openedArchivePath && selectedItems.length > 0) {
            void handleExtractTargets(selectedItems);
          }
        },
        goUp: () => {
          if (!openedArchivePath) return;
          if (currentSubPath) {
            const lastSlash = currentSubPath.lastIndexOf("/");
            setCurrentSubPath(lastSlash === -1 ? "" : currentSubPath.slice(0, lastSlash));
            setSelectedPaths([]);
            setLastClickedIdx(null);
          }
        },
        focusSearch: () => {
          searchInputRef.current?.focus();
          searchInputRef.current?.select();
        },
        addPathsFromDrop: async (paths: string[]) => {
          await handleAddFiles(paths);
        },
        refresh: () => {
          if (openedArchivePath) {
            void loadArchiveEntries(openedArchivePath, password || null, true);
          } else {
            void scanCatalog();
          }
        },
        closeMenus: () => {
          if (contextMenu) {
            setContextMenu(null);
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
        hasOpenOverlay: () => Boolean(contextMenu || renameTarget || deleteTargets),
      }),
      // eslint-disable-next-line react-hooks/exhaustive-deps
      [
        contextMenu,
        currentSubPath,
        deleteTargets,
        displayedItems,
        handleAddFiles,
        handleExtractTargets,
        isEditable,
        loadArchiveEntries,
        onNotify,
        onOpenArchivePath,
        openedArchivePath,
        password,
        renameTarget,
        scanCatalog,
        selectedCatalogPath,
        selectedItems,
      ]
    );

    // ARCHIVE INSPECTOR MODE
    if (openedArchivePath) {
      const isRzx =
        archiveInfo?.format === "RZX" || openedArchivePath.toLowerCase().endsWith(".rzx");
      const ratio =
        archiveInfo && archiveInfo.totalSize > 0
          ? Math.max(
              0,
              Math.round((1 - archiveInfo.compressedSize / archiveInfo.totalSize) * 100)
            )
          : 0;
      const allSelected =
        displayedItems.length > 0 &&
        displayedItems.every((it) => selectedPaths.includes(it.path));
      const selectedTotalBytes = selectedItems.reduce((acc, it) => acc + it.size, 0);

      const contextTargets =
        contextMenu && selectedPaths.includes(contextMenu.anchor.path) && selectedItems.length > 0
          ? selectedItems
          : contextMenu
          ? [contextMenu.anchor]
          : [];

      const contextMenuItems: ContextMenuItem[] = contextMenu
        ? [
            {
              id: "extract-here",
              label:
                contextTargets.length > 1
                  ? `Extract Here (${contextTargets.length})`
                  : "Extract Here",
              icon: FolderOutput,
              onClick: () =>
                void handleExtractTargets(
                  contextTargets,
                  getParentDir(openedArchivePath)
                ),
            },
            {
              id: "extract-selected",
              label:
                contextTargets.length > 1
                  ? `Extract Selected (${contextTargets.length})...`
                  : "Extract Selected...",
              icon: FolderOpen,
              onClick: () => void handleExtractTargets(contextTargets),
            },
            {
              id: "preview",
              label:
                contextTargets.length === 1 &&
                !contextTargets[0].isDir &&
                isDocumentPath(contextTargets[0].displayName)
                  ? "Preview Document"
                  : "Preview",
              icon: Eye,
              disabled: contextTargets.length !== 1 || contextTargets[0].isDir,
              onClick: () => {
                if (!contextTargets[0] || contextTargets[0].isDir) return;
                if (isDocumentPath(contextTargets[0].displayName)) {
                  openItemInDocumentViewer(contextTargets[0]);
                } else {
                  void loadPreviewForEntry(contextTargets[0]);
                }
              },
            },
            {
              id: "rename",
              label: "Rename",
              icon: Edit3,
              shortcut: "F2",
              dividerBefore: true,
              disabled: !isEditable || contextTargets.length !== 1,
              onClick: () => {
                if (contextTargets[0]) {
                  setRenameTarget(contextTargets[0]);
                }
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
              disabled: !isEditable,
              onClick: () => setDeleteTargets(contextTargets),
            },
            {
              id: "copy-name",
              label: "Copy Name",
              icon: Copy,
              dividerBefore: true,
              onClick: () => {
                void navigator.clipboard.writeText(contextMenu.anchor.displayName);
                onNotify(`Copied "${contextMenu.anchor.displayName}"`);
              },
            },
          ]
        : [];

      return (
        <div className="relative h-full flex flex-col gap-3">
          {/* Native OS Drop-to-Add Overlay */}
          {isNativeDropHovering && (
            <div
              className={`pointer-events-none absolute inset-0 z-30 rounded-2xl border-2 border-dashed flex flex-col items-center justify-center backdrop-blur-[2px] ${
                isEditable
                  ? "border-[var(--accent)] bg-[var(--accent)]/10"
                  : "border-amber-400/60 bg-amber-500/10"
              }`}
            >
              <UploadCloud
                className={`w-10 h-10 mb-2 ${
                  isEditable ? "text-[var(--accent)]" : "text-amber-400"
                }`}
              />
              <div className="text-[14px] font-semibold text-[#F1F3F5]">
                {isEditable
                  ? `Drop files or folders to add to ${getBaseName(openedArchivePath)}`
                  : "Read-only archive format"}
              </div>
              <div className="text-[12px] text-[#9CA3AF] mt-0.5">
                {isEditable
                  ? "Supports both .zip and .rzx in-place updates"
                  : "Only .zip and .rzx archives support adding files"}
              </div>
            </div>
          )}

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
                <div className="flex items-center gap-2 flex-wrap">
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
              {isEditable && (
                <button
                  type="button"
                  disabled={modifying}
                  onClick={() => void handleAddFiles()}
                  className="px-3 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer disabled:opacity-50"
                >
                  <Plus className="w-3.5 h-3.5 text-[var(--accent)]" />
                  Add Files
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

          {/* Breadcrumb + Layout Toggle + Search + Password */}
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 flex-wrap min-w-0">
              <div className="flex items-center bg-[#1E2026] border border-[#2A2D36] rounded-xl p-0.5">
                <button
                  type="button"
                  onClick={() => setLayoutMode("folder")}
                  title="Folder View"
                  className={`px-2 py-1 rounded-lg text-[11px] font-medium flex items-center gap-1 cursor-pointer ${
                    layoutMode === "folder"
                      ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                      : "text-[#8B93A4] hover:text-white"
                  }`}
                >
                  <FolderTree className="w-3.5 h-3.5" />
                  Folder View
                </button>
                <button
                  type="button"
                  onClick={() => setLayoutMode("flat")}
                  title="Flat View"
                  className={`px-2 py-1 rounded-lg text-[11px] font-medium flex items-center gap-1 cursor-pointer ${
                    layoutMode === "flat"
                      ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                      : "text-[#8B93A4] hover:text-white"
                  }`}
                >
                  <ListIcon className="w-3.5 h-3.5" />
                  Flat View
                </button>
              </div>

              {layoutMode === "folder" && (
                <div className="flex items-center gap-1 flex-wrap min-w-0">
                  {currentSubPath && (
                    <button
                      type="button"
                      onClick={() => {
                        const lastSlash = currentSubPath.lastIndexOf("/");
                        setCurrentSubPath(
                          lastSlash === -1 ? "" : currentSubPath.slice(0, lastSlash)
                        );
                        setSelectedPaths([]);
                      }}
                      title="Go up one folder (Backspace)"
                      className="p-1.5 rounded-lg bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[#D1D5DB] cursor-pointer"
                    >
                      <ArrowUp className="w-3.5 h-3.5" />
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      setCurrentSubPath("");
                      setSelectedPaths([]);
                    }}
                    className={`px-2.5 py-1 rounded-lg border text-[12px] cursor-pointer truncate max-w-[180px] ${
                      !currentSubPath
                        ? "bg-[var(--accent-soft)] border-[var(--accent)]/40 text-[var(--accent)] font-medium"
                        : "bg-[#1E2026] hover:bg-[#252831] border-[#2A2D36] text-[#D1D5DB]"
                    }`}
                  >
                    {getBaseName(openedArchivePath)}
                  </button>
                  {breadcrumbs.map((bc, idx) => {
                    const isLast = idx === breadcrumbs.length - 1;
                    return (
                      <React.Fragment key={bc.subPath}>
                        <ChevronRight className="w-3.5 h-3.5 text-[#5E6676] shrink-0" />
                        <button
                          type="button"
                          onClick={() => {
                            setCurrentSubPath(bc.subPath);
                            setSelectedPaths([]);
                          }}
                          className={`px-2.5 py-1 rounded-lg border text-[12px] cursor-pointer truncate max-w-[150px] ${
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
              )}
            </div>

            <div className="flex items-center gap-2 flex-1 sm:flex-initial justify-end">
              <div className="relative flex-1 sm:w-56">
                <Search className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
                <input
                  ref={searchInputRef}
                  type="text"
                  value={entryFilter}
                  onChange={(e) => setEntryFilter(e.target.value)}
                  placeholder="Filter entries (Ctrl+F)..."
                  className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-7 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                />
                {entryFilter && (
                  <button
                    type="button"
                    onClick={() => setEntryFilter("")}
                    className="absolute right-2 top-1/2 -translate-y-1/2 text-[#7C8494] hover:text-white cursor-pointer"
                  >
                    <X className="w-3.5 h-3.5" />
                  </button>
                )}
              </div>

              <div className="relative">
                <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-2.5 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="Password..."
                  className="w-36 bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                />
              </div>
              <button
                type="button"
                onClick={() => void loadArchiveEntries(openedArchivePath, password || null, true)}
                className="px-2.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
              >
                <Unlock className="w-3.5 h-3.5 text-[var(--accent)]" />
                Reload
              </button>
            </div>
          </div>

          {/* Contextual Selection Bar */}
          {selectedItems.length > 0 && (
            <div className="px-3.5 py-2 rounded-xl bg-[#1E2026] border border-[var(--accent)]/40 flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2.5 text-[12px]">
                <span className="font-semibold text-[var(--accent)]">
                  {selectedItems.length} selected
                </span>
                <span className="text-[#8B93A4] tabular-nums">
                  {formatBytes(selectedTotalBytes)}
                </span>
                <button
                  type="button"
                  onClick={() => setSelectedPaths([])}
                  className="text-[11px] text-[#8B93A4] hover:text-white cursor-pointer flex items-center gap-0.5"
                >
                  <X className="w-3 h-3" />
                  Clear
                </button>
              </div>

              <div className="flex items-center gap-1.5 flex-wrap">
                <button
                  type="button"
                  onClick={() => void handleExtractTargets(selectedItems)}
                  className="px-2.5 py-1 rounded-lg bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
                >
                  <FolderOutput className="w-3.5 h-3.5" />
                  Extract Selected
                </button>
                {isEditable && selectedItems.length === 1 && (
                  <button
                    type="button"
                    disabled={modifying}
                    onClick={() => setRenameTarget(selectedItems[0])}
                    className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
                  >
                    <Edit3 className="w-3.5 h-3.5" />
                    Rename (F2)
                  </button>
                )}
                {isEditable && (
                  <button
                    type="button"
                    disabled={modifying}
                    onClick={() => setDeleteTargets(selectedItems)}
                    className="px-2.5 py-1 rounded-lg bg-red-500/15 hover:bg-red-500/25 border border-red-500/30 text-red-300 text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                    Delete Selected
                  </button>
                )}
                {isEditable && (
                  <button
                    type="button"
                    disabled={modifying}
                    onClick={() => void handleAddFiles()}
                    className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#E5E7EB] text-[11px] font-medium flex items-center gap-1 cursor-pointer"
                  >
                    <Plus className="w-3.5 h-3.5 text-[var(--accent)]" />
                    Add Files
                  </button>
                )}
              </div>
            </div>
          )}

          {archiveError ? (
            <div className="p-6 rounded-xl bg-red-500/10 border border-red-500/25 text-red-300 text-[13px]">
              {archiveError}
            </div>
          ) : (
            <div className="flex-1 min-h-0 grid grid-cols-1 lg:grid-cols-12 gap-3">
              {/* Entries List */}
              <div className="lg:col-span-7 rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden flex flex-col min-h-0">
                {/* Sortable Column Headers */}
                <div className="px-3.5 py-2 border-b border-[#2A2D36] text-[11px] font-semibold uppercase tracking-wider text-[#7C8494] flex items-center justify-between gap-2 select-none">
                  <div className="flex items-center gap-2.5 min-w-0">
                    <button
                      type="button"
                      onClick={() =>
                        setSelectedPaths(
                          allSelected ? [] : displayedItems.map((it) => it.path)
                        )
                      }
                      title={allSelected ? "Clear selection" : "Select all"}
                      className="text-[#7C8494] hover:text-white cursor-pointer shrink-0"
                    >
                      {allSelected ? (
                        <CheckSquare className="w-3.5 h-3.5 text-[var(--accent)]" />
                      ) : (
                        <Square className="w-3.5 h-3.5" />
                      )}
                    </button>
                    <button
                      type="button"
                      onClick={() => toggleSort("name")}
                      className={`flex items-center gap-1 hover:text-white cursor-pointer ${
                        sortField === "name" ? "text-[#F1F3F5]" : ""
                      }`}
                    >
                      <span>
                        Name ({displayedItems.length})
                        {entryFilter.trim() && layoutMode === "folder" ? " · All" : ""}
                      </span>
                      {sortField === "name" &&
                        (sortDir === "asc" ? (
                          <ArrowUp className="w-3 h-3 text-[var(--accent)]" />
                        ) : (
                          <ArrowDown className="w-3 h-3 text-[var(--accent)]" />
                        ))}
                    </button>
                  </div>

                  <button
                    type="button"
                    onClick={() => toggleSort("size")}
                    className={`flex items-center gap-1 hover:text-white cursor-pointer shrink-0 ${
                      sortField === "size" ? "text-[#F1F3F5]" : ""
                    }`}
                  >
                    <span>Size</span>
                    {sortField === "size" &&
                      (sortDir === "asc" ? (
                        <ArrowUp className="w-3 h-3 text-[var(--accent)]" />
                      ) : (
                        <ArrowDown className="w-3 h-3 text-[var(--accent)]" />
                      ))}
                  </button>
                </div>

                <div className="flex-1 overflow-y-auto divide-y divide-[#2A2D36]/60">
                  {archiveLoading ? (
                    <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                      Reading archive table...
                    </div>
                  ) : displayedItems.length === 0 ? (
                    <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                      {entryFilter.trim()
                        ? "No entries match your filter."
                        : "This folder inside the archive is empty."}
                    </div>
                  ) : (
                    displayedItems.map((item, idx) => {
                      const isSel = selectedPaths.includes(item.path);
                      return (
                        <div
                          key={item.path}
                          onClick={(e) => handleRowClick(item, idx, e)}
                          onDoubleClick={() => handleRowDoubleClick(item)}
                          onContextMenu={(e) => handleRowContextMenu(item, idx, e)}
                          className={`px-3.5 py-2 flex items-center justify-between gap-2 cursor-pointer select-none transition-colors ${
                            isSel ? "bg-[var(--accent-soft)]" : "hover:bg-white/[0.03]"
                          }`}
                        >
                          <div className="flex items-center gap-2.5 min-w-0">
                            <button
                              type="button"
                              onClick={(e) => toggleCheckbox(item, idx, e)}
                              className="text-[#7C8494] hover:text-white cursor-pointer shrink-0"
                            >
                              {isSel ? (
                                <CheckSquare className="w-3.5 h-3.5 text-[var(--accent)]" />
                              ) : (
                                <Square className="w-3.5 h-3.5" />
                              )}
                            </button>
                            {item.isDir ? (
                              <Folder className="w-4 h-4 text-[var(--accent)] shrink-0" />
                            ) : isImagePreviewable(item.displayName) ? (
                              <ImageIcon className="w-4 h-4 text-sky-400 shrink-0" />
                            ) : isDocumentPath(item.displayName) ? (
                              <FileText className="w-4 h-4 text-[var(--accent)] shrink-0" />
                            ) : (
                              <FileCode2 className="w-4 h-4 text-[#8B93A4] shrink-0" />
                            )}
                            <div className="min-w-0">
                              <div className="text-[12px] font-medium text-[#F1F3F5] truncate">
                                {item.displayName}
                              </div>
                            </div>
                          </div>

                          <div className="flex items-center gap-2 shrink-0">
                            <span className="text-[11px] text-[#8B93A4] tabular-nums">
                              {item.isDir
                                ? item.childFileCount > 0
                                  ? `${item.childFileCount} · ${formatBytes(item.size)}`
                                  : "Folder"
                                : formatBytes(item.size)}
                            </span>
                            <button
                              type="button"
                              onClick={(e) => {
                                e.stopPropagation();
                                void handleExtractTargets([item]);
                              }}
                              title="Extract this item"
                              className="p-1 rounded hover:bg-white/10 text-[#9CA3AF] hover:text-white cursor-pointer"
                            >
                              <FolderOutput className="w-3.5 h-3.5" />
                            </button>
                            {isEditable && (
                              <>
                                <button
                                  type="button"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    setRenameTarget(item);
                                  }}
                                  title="Rename entry (F2)"
                                  className="p-1 rounded hover:bg-white/10 text-[#9CA3AF] hover:text-white cursor-pointer"
                                >
                                  <Edit3 className="w-3.5 h-3.5" />
                                </button>
                                <button
                                  type="button"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    setDeleteTargets([item]);
                                  }}
                                  title="Delete entry (Del)"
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
                  {previewEntry && !previewEntry.isDir && (
                    <div className="flex items-center gap-3">
                      {isDocumentPath(previewEntry.displayName) && (
                        <button
                          type="button"
                          onClick={() => openItemInDocumentViewer(previewEntry)}
                          className="text-[11px] font-semibold text-[var(--accent)] hover:underline cursor-pointer"
                        >
                          Read Document
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => void handleExtractTargets([previewEntry])}
                        className="text-[11px] text-[#9CA3AF] hover:text-white cursor-pointer"
                      >
                        Extract Entry
                      </button>
                    </div>
                  )}
                </div>

                <div className="flex-1 overflow-auto p-3.5">
                  {!previewEntry ? (
                    <div className="h-full flex flex-col items-center justify-center text-center text-[12px] text-[#7C8494]">
                      <FileText className="w-8 h-8 mb-2 opacity-40" />
                      Click any file inside the archive to preview text, code, or images
                      instantly.
                    </div>
                  ) : previewEntry.isDir ? (
                    <div className="text-[12px] text-[#8B93A4]">
                      Folder: <span className="text-[#F1F3F5]">{previewEntry.path}</span>
                    </div>
                  ) : previewLoading ? (
                    <div className="text-[12px] text-[#8B93A4]">Loading preview...</div>
                  ) : previewError ? (
                    <div className="text-[12px] text-red-400">{previewError}</div>
                  ) : previewKind === "image" && previewImageUri ? (
                    <div className="flex flex-col items-center gap-2">
                      <img
                        src={previewImageUri}
                        alt={previewEntry.displayName}
                        className="max-h-[340px] rounded-lg border border-[#2A2D36] object-contain bg-[#151619]"
                      />
                      <span className="text-[11px] text-[#8B93A4]">
                        {previewEntry.displayName} · {formatBytes(previewEntry.size)}
                      </span>
                    </div>
                  ) : previewKind === "document" ? (
                    <div className="h-full flex flex-col items-center justify-center text-center gap-3 p-4">
                      <div className="w-12 h-12 rounded-2xl bg-[var(--accent-soft)] border border-[var(--accent)]/30 flex items-center justify-center">
                        <FileText className="w-6 h-6 text-[var(--accent)]" />
                      </div>
                      <div className="space-y-1">
                        <div className="text-[13px] font-semibold text-[#F1F3F5] break-all">
                          {previewEntry.displayName}
                        </div>
                        <div className="text-[11px] text-[#8B93A4] tabular-nums">
                          {formatBytes(previewEntry.size)} uncompressed · Ready for in-app reader
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={() => openItemInDocumentViewer(previewEntry)}
                        className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                      >
                        <Eye className="w-3.5 h-3.5" />
                        Open Document Reader
                      </button>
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
                        <span className="text-[#F1F3F5] font-medium">
                          {previewEntry.displayName}
                        </span>
                      </p>
                      <p>Uncompressed size: {formatBytes(previewEntry.size)}</p>
                      <p>Compressed size: {formatBytes(previewEntry.compressedSize)}</p>
                    </div>
                  )}
                </div>
              </div>
            </div>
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

          {/* Rename Entry Modal */}
          {renameTarget && (
            <RenameModal
              title={`Rename ${archiveInfo?.format ?? "Archive"} Entry`}
              subtitle={renameTarget.path}
              initialValue={
                layoutMode === "folder" && !entryFilter.trim()
                  ? renameTarget.displayName
                  : renameTarget.path.replace(/\/+$/, "")
              }
              selectStemOnly={!renameTarget.isDir}
              busy={modifying}
              onCancel={() => setRenameTarget(null)}
              onConfirm={(nextName) => void handleConfirmRename(nextName)}
            />
          )}

          {/* Delete Entries Confirmation Modal */}
          {deleteTargets && (
            <ConfirmDeleteModal
              title="Delete Archive Entries"
              message={`Remove ${deleteTargets.length} selected ${
                deleteTargets.length === 1 ? "entry" : "entries"
              } from ${getBaseName(openedArchivePath)}?`}
              items={deleteTargets.map((t) => t.path)}
              confirmLabel={`Delete (${deleteTargets.length})`}
              busy={modifying}
              onCancel={() => setDeleteTargets(null)}
              onConfirm={() => void handleConfirmDelete()}
            />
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
              ref={searchInputRef}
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
              onClick={async () => {
                const folder = await pickFolder("Scan Folder for Archives");
                if (!folder) return;
                const next = [folder];
                setScanRoots(next);
                await scanCatalog(next);
              }}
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
              onClick={async () => {
                const chosen = await pickArchiveFile();
                if (chosen) onOpenArchivePath(chosen);
              }}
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
            {filteredCatalog.map((item) => {
              const isSelected = selectedCatalogPath === item.path;
              return (
                <div
                  key={item.path}
                  draggable
                  onDragStart={(e) =>
                    e.dataTransfer.setData(RUSTYZIP_DRAG_MIME, JSON.stringify([item.path]))
                  }
                  onClick={() => {
                    setSelectedCatalogPath(item.path);
                    onSelectArchiveForInspector({
                      path: item.path,
                      name: item.name,
                      size: item.sizeBytes,
                      format: item.format,
                    });
                  }}
                  onDoubleClick={() => onOpenArchivePath(item.path)}
                  className={`p-4 rounded-xl border transition-all cursor-pointer flex flex-col justify-between gap-3 ${
                    isSelected
                      ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                      : "bg-[#1E2026] hover:bg-[#242730] border-[#2A2D36] hover:border-[var(--accent)]/50"
                  }`}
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
              );
            })}
          </div>
        ) : (
          <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] divide-y divide-[#2A2D36]">
            {filteredCatalog.map((item) => {
              const isSelected = selectedCatalogPath === item.path;
              return (
                <div
                  key={item.path}
                  draggable
                  onDragStart={(e) =>
                    e.dataTransfer.setData(RUSTYZIP_DRAG_MIME, JSON.stringify([item.path]))
                  }
                  onClick={() => {
                    setSelectedCatalogPath(item.path);
                    onSelectArchiveForInspector({
                      path: item.path,
                      name: item.name,
                      size: item.sizeBytes,
                      format: item.format,
                    });
                  }}
                  onDoubleClick={() => onOpenArchivePath(item.path)}
                  className={`px-4 py-2.5 flex items-center justify-between gap-3 cursor-pointer ${
                    isSelected ? "bg-[var(--accent-soft)]" : "hover:bg-white/[0.03]"
                  }`}
                >
                  <div className="flex items-center gap-3 min-w-0">
                    <FileArchive className="w-4 h-4 text-[var(--accent)] shrink-0" />
                    <div className="min-w-0">
                      <div className="text-[13px] font-medium text-[#F1F3F5] truncate">
                        {item.name}
                      </div>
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
              );
            })}
          </div>
        )}
      </div>
    );
  }
);

ArchivesView.displayName = "ArchivesView";
