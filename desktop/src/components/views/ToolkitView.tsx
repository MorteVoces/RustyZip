import React, { useEffect, useState } from "react";
import {
  CheckCircle2,
  Copy,
  FileArchive,
  Flame,
  FolderOpen,
  Lock,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
  Trash2,
  X,
} from "lucide-react";
import {
  api,
  buildConvertedOutputPath,
  formatBytes,
  getBaseName,
  getParentDir,
  pickArchiveFile,
  pickArchiveFiles,
  pickFiles,
  pickFolder,
} from "../../api/tauri";
import type {
  ArchiveSearchMatch,
  DuplicateGroup,
  ProgressPayload,
} from "../../types/rustyzip";

export type ToolkitToolId = "heal" | "search" | "duplicates" | "shred" | "convert";

interface ConvertQueueItem {
  path: string;
  status: "pending" | "converting" | "done" | "error" | "cancelled";
  message?: string;
}

const CONVERT_FORMATS = [
  { id: "rzx", label: ".rzx" },
  { id: "zip", label: ".zip" },
  { id: "7z", label: ".7z" },
  { id: "tar.zst", label: ".tar.zst" },
  { id: "tar.gz", label: ".tar.gz" },
];

const CONVERT_MODES = [
  { id: 0, label: "Store" },
  { id: 1, label: "Smart Lossless" },
  { id: 2, label: "Balanced" },
  { id: 3, label: "Max" },
];

interface ToolkitViewProps {
  initialTool?: ToolkitToolId;
  initialArchivePath?: string | null;
  initialSearchRoot?: string | null;
  onInspectArchive: (path: string) => void;
  onJobProgress: (title: string, p: ProgressPayload) => void;
  onJobEnd: () => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

export const ToolkitView: React.FC<ToolkitViewProps> = ({
  initialTool,
  initialArchivePath,
  initialSearchRoot,
  onInspectArchive,
  onJobProgress,
  onJobEnd,
  onNotify,
}) => {
  const [activeTool, setActiveTool] = useState<ToolkitToolId>(initialTool ?? "heal");

  // Auto-Heal & Repair state
  const [healPath, setHealPath] = useState(initialArchivePath ?? "");
  const [healPassword, setHealPassword] = useState("");
  const [healStatus, setHealStatus] = useState<string | null>(null);
  const [healLoading, setHealLoading] = useState(false);

  // Global Archive Search state
  const [searchRoots, setSearchRoots] = useState<string[]>(
    initialSearchRoot ? [initialSearchRoot] : []
  );
  const [searchQuery, setSearchQuery] = useState("");
  const [searchMatches, setSearchMatches] = useState<ArchiveSearchMatch[]>([]);
  const [scannedArchives, setScannedArchives] = useState<number | null>(null);
  const [searchLoading, setSearchLoading] = useState(false);

  // Duplicate Finder (BLAKE3) state
  const [dupRoots, setDupRoots] = useState<string[]>([]);
  const [dupMinSizeKb, setDupMinSizeKb] = useState(64);
  const [dupGroups, setDupGroups] = useState<DuplicateGroup[]>([]);
  const [dupTotalWasted, setDupTotalWasted] = useState(0);
  const [dupSelectedPaths, setDupSelectedPaths] = useState<string[]>([]);
  const [dupLoading, setDupLoading] = useState(false);

  // Secure Shredder state
  const [shredPaths, setShredPaths] = useState<string[]>([]);
  const [shredPasses, setShredPasses] = useState(3);
  const [shredConfirmed, setShredConfirmed] = useState(false);
  const [shredLoading, setShredLoading] = useState(false);

  // Universal Batch Converter state
  const [convQueue, setConvQueue] = useState<ConvertQueueItem[]>(() =>
    initialArchivePath ? [{ path: initialArchivePath, status: "pending" }] : []
  );
  const [convTargetFormat, setConvTargetFormat] = useState("rzx");
  const [convDestDir, setConvDestDir] = useState("");
  const [convMode, setConvMode] = useState(2);
  const [convRecovery, setConvRecovery] = useState(3);
  const [convSrcPassword, setConvSrcPassword] = useState("");
  const [convDstPassword, setConvDstPassword] = useState("");
  const [convDeleteSource, setConvDeleteSource] = useState(false);
  const [convLoading, setConvLoading] = useState(false);

  useEffect(() => {
    if (initialTool) setActiveTool(initialTool);
  }, [initialTool]);

  useEffect(() => {
    if (initialArchivePath) {
      setHealPath(initialArchivePath);
      setConvQueue((prev) => {
        if (
          prev.some(
            (item) => item.path.toLowerCase() === initialArchivePath.toLowerCase()
          )
        ) {
          return prev;
        }
        return [...prev, { path: initialArchivePath, status: "pending" }];
      });
      if (initialArchivePath.toLowerCase().endsWith(".rzx")) {
        setConvTargetFormat("zip");
      }
    }
  }, [initialArchivePath]);

  useEffect(() => {
    if (initialSearchRoot) {
      setSearchRoots([initialSearchRoot]);
    }
  }, [initialSearchRoot]);

  const tools = [
    {
      id: "heal" as const,
      title: "Auto-Heal & Repair",
      desc: "Verify CRC32/BLAKE3 & repair via Reed-Solomon",
      icon: ShieldCheck,
      color: "text-emerald-400",
    },
    {
      id: "search" as const,
      title: "Global Archive Search",
      desc: "Parallel search inside .rzx, .zip, .7z, .rar & .tar",
      icon: Search,
      color: "text-[var(--accent)]",
    },
    {
      id: "duplicates" as const,
      title: "Duplicate Finder",
      desc: "BLAKE3 content-exact deduplication scanner",
      icon: Copy,
      color: "text-sky-400",
    },
    {
      id: "shred" as const,
      title: "Secure Shredder",
      desc: "CSPRNG overwrite + sync + obfuscated unlink",
      icon: Flame,
      color: "text-red-400",
    },
    {
      id: "convert" as const,
      title: "Universal Converter",
      desc: "Batch-convert .rar, .zip, .7z, .tar.* & .rzx",
      icon: RefreshCw,
      color: "text-amber-400",
    },
  ];

  // Handlers
  const handlePickHealArchive = async () => {
    const p = await pickArchiveFile();
    if (p) {
      setHealPath(p);
      setHealStatus(null);
    }
  };

  const handleTestIntegrity = async () => {
    if (!healPath.trim()) return;
    setHealLoading(true);
    try {
      const res = await api.testArchive(healPath.trim(), healPassword || null);
      if (res.valid) {
        setHealStatus(`Integrity OK: verified ${res.checkedFiles} file(s) with 0 errors.`);
      } else {
        setHealStatus(`Integrity check failed: ${res.error}`);
      }
    } catch (err) {
      setHealStatus(`Error: ${String(err)}`);
    } finally {
      setHealLoading(false);
    }
  };

  const handleRepairArchive = async () => {
    if (!healPath.trim()) return;
    setHealLoading(true);
    try {
      const res = await api.repairArchive(healPath.trim());
      if (res.ok) {
        setHealStatus(
          res.repairedShards > 0
            ? `Repaired ${res.repairedShards} corrupted shard(s) across ${res.totalStripes} stripe(s)!`
            : `Archive verified healthy across ${res.totalStripes} stripe(s); 0 repairs needed.`
        );
      } else {
        setHealStatus(`Repair failed: ${res.error}`);
      }
    } catch (err) {
      setHealStatus(`Error: ${String(err)}`);
    } finally {
      setHealLoading(false);
    }
  };

  const handleGenerateRecovery = async () => {
    if (!healPath.trim()) return;
    setHealLoading(true);
    try {
      const rec = await api.generateRecovery(healPath.trim(), -1);
      setHealStatus(
        rec
          ? `Generated Reed-Solomon recovery record: ${rec}`
          : "Recovery record disabled or archive empty."
      );
    } catch (err) {
      setHealStatus(`Error: ${String(err)}`);
    } finally {
      setHealLoading(false);
    }
  };

  const handleRunSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    if (searchRoots.length === 0 || !searchQuery.trim()) return;
    setSearchLoading(true);
    try {
      const res = await api.searchArchives(searchRoots, searchQuery.trim(), 300);
      setSearchMatches(res.matches);
      setScannedArchives(res.scannedArchives);
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setSearchLoading(false);
    }
  };

  const handleRunDuplicateScan = async () => {
    if (dupRoots.length === 0) return;
    setDupLoading(true);
    setDupSelectedPaths([]);
    try {
      const res = await api.findDuplicates(dupRoots, dupMinSizeKb * 1024, (p) =>
        onJobProgress("Scanning duplicates (BLAKE3)", p)
      );
      if (res.ok) {
        setDupGroups(res.groups);
        setDupTotalWasted(res.totalWastedBytes);
      } else if (res.error) {
        onNotify(res.error, !res.cancelled);
      }
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setDupLoading(false);
      onJobEnd();
    }
  };

  const handleShredSelectedDuplicates = async () => {
    if (dupSelectedPaths.length === 0) return;
    try {
      const res = await api.shredPaths(dupSelectedPaths, 1);
      onNotify(`Shredded ${res.shreddedCount} duplicate file(s)`);
      setDupSelectedPaths([]);
      await handleRunDuplicateScan();
    } catch (err) {
      onNotify(String(err), true);
    }
  };

  const handleRunShredder = async () => {
    if (shredPaths.length === 0 || !shredConfirmed) return;
    setShredLoading(true);
    try {
      const res = await api.shredPaths(shredPaths, shredPasses);
      if (res.ok) {
        onNotify(`Securely shredded ${res.shreddedCount} item(s).`);
        setShredPaths([]);
        setShredConfirmed(false);
      } else {
        onNotify(res.error ?? "Some items failed to shred", true);
      }
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setShredLoading(false);
    }
  };

  const handleRunConvert = async () => {
    if (convQueue.length === 0) return;
    setConvLoading(true);
    setConvQueue((prev) =>
      prev.map((item) => ({ ...item, status: "pending", message: undefined }))
    );

    let succeeded = 0;
    let failed = 0;
    let cancelled = false;

    try {
      for (let i = 0; i < convQueue.length; i++) {
        const src = convQueue[i].path;
        if (cancelled) {
          setConvQueue((prev) =>
            prev.map((item, idx) =>
              idx === i
                ? { ...item, status: "cancelled", message: "Skipped" }
                : item
            )
          );
          continue;
        }

        setConvQueue((prev) =>
          prev.map((item, idx) =>
            idx === i ? { ...item, status: "converting", message: "Converting..." } : item
          )
        );

        const destPath = buildConvertedOutputPath(
          src,
          convTargetFormat,
          convDestDir.trim() || null
        );

        try {
          const res = await api.convertArchive(
            {
              srcPath: src,
              destPath,
              targetFormat: convTargetFormat,
              mode: convMode,
              srcPassword: convSrcPassword.trim() ? convSrcPassword : null,
              dstPassword: convDstPassword.trim() ? convDstPassword : null,
              recoveryPercent: convRecovery,
              deleteSourceAfterVerify: convDeleteSource,
            },
            (p) =>
              onJobProgress(
                `Converting (${i + 1}/${convQueue.length}): ${getBaseName(src)}`,
                p
              )
          );

          if (res.cancelled) {
            cancelled = true;
            setConvQueue((prev) =>
              prev.map((item, idx) =>
                idx === i
                  ? { ...item, status: "cancelled", message: "Cancelled" }
                  : item
              )
            );
          } else if (res.ok) {
            succeeded += 1;
            const summary = `${formatBytes(res.outputSize ?? 0)}${
              res.verified ? " · Verified" : ""
            }${
              res.dedupSavedBytes
                ? ` · ${formatBytes(res.dedupSavedBytes)} deduped`
                : ""
            }`;
            setConvQueue((prev) =>
              prev.map((item, idx) =>
                idx === i ? { ...item, status: "done", message: summary } : item
              )
            );
          } else {
            failed += 1;
            setConvQueue((prev) =>
              prev.map((item, idx) =>
                idx === i
                  ? {
                      ...item,
                      status: "error",
                      message: res.error ?? "Conversion failed",
                    }
                  : item
              )
            );
          }
        } catch (err) {
          failed += 1;
          setConvQueue((prev) =>
            prev.map((item, idx) =>
              idx === i ? { ...item, status: "error", message: String(err) } : item
            )
          );
        }
      }

      if (cancelled) {
        onNotify(
          `Batch conversion cancelled (${succeeded} completed before cancel)`
        );
      } else if (failed > 0) {
        onNotify(
          `Converted ${succeeded} archive(s), ${failed} failed`,
          succeeded === 0
        );
      } else {
        onNotify(
          `Converted ${succeeded} archive(s) to .${convTargetFormat}`
        );
      }
    } finally {
      setConvLoading(false);
      onJobEnd();
    }
  };

  return (
    <div className="space-y-4">
      {/* Tool Cards */}
      <div className="grid grid-cols-2 lg:grid-cols-5 gap-2.5">
        {tools.map((tool) => {
          const Icon = tool.icon;
          const active = activeTool === tool.id;
          return (
            <button
              key={tool.id}
              type="button"
              onClick={() => setActiveTool(tool.id)}
              className={`text-left p-3.5 rounded-xl border transition-all cursor-pointer ${
                active
                  ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                  : "bg-[#1E2026] border-[#2A2D36] hover:border-[#3A3F4D]"
              }`}
            >
              <Icon className={`w-5 h-5 ${tool.color} mb-2`} />
              <div className="text-[13px] font-semibold text-[#F1F3F5]">{tool.title}</div>
              <div className="text-[11px] text-[#8B93A4] mt-0.5 leading-snug">{tool.desc}</div>
            </button>
          );
        })}
      </div>

      {/* Active Tool Workspace */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-5">
        {activeTool === "heal" && (
          <div className="space-y-4">
            <div>
              <h3 className="text-[15px] font-semibold text-[#F1F3F5]">
                Auto-Heal, Integrity Check &amp; Reed-Solomon Recovery
              </h3>
              <p className="text-[12px] text-[#8B93A4] mt-0.5">
                Verify archive integrity, repair bit-rot in <code className="text-[#D1D5DB]">.rzx</code> or <code className="text-[#D1D5DB]">.rprrec</code> protected archives, or generate a new recovery record.
              </p>
            </div>

            <div className="flex flex-wrap gap-2">
              <input
                type="text"
                value={healPath}
                onChange={(e) => setHealPath(e.target.value)}
                placeholder="Select an archive (.rzx, .zip, .7z, ...)"
                className="flex-1 min-w-[260px] bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
              <input
                type="password"
                value={healPassword}
                onChange={(e) => setHealPassword(e.target.value)}
                placeholder="Password (optional)"
                className="w-44 bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
              <button
                type="button"
                onClick={() => void handlePickHealArchive()}
                className="px-3.5 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
              >
                <FolderOpen className="w-3.5 h-3.5" />
                Browse
              </button>
            </div>

            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={healLoading || !healPath}
                onClick={() => void handleTestIntegrity()}
                className="px-4 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-semibold text-[#F1F3F5] cursor-pointer disabled:opacity-45"
              >
                Test Integrity
              </button>
              <button
                type="button"
                disabled={healLoading || !healPath}
                onClick={() => void handleRepairArchive()}
                className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold cursor-pointer disabled:opacity-45"
              >
                Repair / Auto-Heal
              </button>
              <button
                type="button"
                disabled={healLoading || !healPath || healPath.toLowerCase().endsWith(".rzx")}
                onClick={() => void handleGenerateRecovery()}
                className="px-4 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] cursor-pointer disabled:opacity-45"
              >
                Create .rprrec Recovery
              </button>
            </div>

            {healStatus && (
              <div className="p-3.5 rounded-xl bg-[#151619] border border-[#2A2D36] text-[13px] text-[#E5E7EB] flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-[var(--accent)] shrink-0" />
                <span>{healStatus}</span>
              </div>
            )}
          </div>
        )}

        {activeTool === "search" && (
          <div className="space-y-4">
            <div>
              <h3 className="text-[15px] font-semibold text-[#F1F3F5]">
                Global Parallel Archive Search
              </h3>
              <p className="text-[12px] text-[#8B93A4] mt-0.5">
                Search filenames inside all archives in selected folders simultaneously using RustyZip&apos;s parallel Rayon + memmem engine.
              </p>
            </div>

            <form onSubmit={handleRunSearch} className="space-y-3">
              <div className="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  onClick={async () => {
                    const folder = await pickFolder("Add Folder to Search");
                    if (folder && !searchRoots.includes(folder)) {
                      setSearchRoots([...searchRoots, folder]);
                    }
                  }}
                  className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
                >
                  <FolderOpen className="w-3.5 h-3.5 text-[var(--accent)]" />
                  Add Search Root
                </button>
                <div className="flex flex-wrap gap-1.5">
                  {searchRoots.map((r) => (
                    <span
                      key={r}
                      className="px-2.5 py-1 rounded-lg bg-[#151619] border border-[#2A2D36] text-[11px] text-[#D1D5DB] flex items-center gap-1.5"
                    >
                      {r}
                      <button
                        type="button"
                        onClick={() => setSearchRoots(searchRoots.filter((x) => x !== r))}
                        className="text-[#7C8494] hover:text-red-400 cursor-pointer"
                      >
                        ×
                      </button>
                    </span>
                  ))}
                </div>
              </div>

              <div className="flex gap-2">
                <input
                  type="text"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder="Filename or path inside archives (e.g., invoice.pdf, config.json)..."
                  className="flex-1 bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
                />
                <button
                  type="submit"
                  disabled={searchLoading || searchRoots.length === 0 || !searchQuery.trim()}
                  className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[13px] font-semibold cursor-pointer disabled:opacity-45"
                >
                  {searchLoading ? "Searching..." : "Search"}
                </button>
              </div>
            </form>

            {scannedArchives !== null && (
              <div className="text-[12px] text-[#8B93A4]">
                Found {searchMatches.length} match(es) across {scannedArchives} archive(s).
              </div>
            )}

            {searchMatches.length > 0 && (
              <div className="max-h-72 overflow-y-auto rounded-xl border border-[#2A2D36] divide-y divide-[#2A2D36] bg-[#151619]">
                {searchMatches.map((m, idx) => (
                  <div
                    key={`${m.archivePath}-${m.entryPath}-${idx}`}
                    onClick={() => onInspectArchive(m.archivePath)}
                    className="px-3.5 py-2.5 hover:bg-white/[0.03] flex items-center justify-between gap-3 cursor-pointer"
                  >
                    <div className="min-w-0">
                      <div className="text-[13px] font-medium text-[#F1F3F5] truncate">
                        {m.entryPath}
                      </div>
                      <div className="text-[11px] text-[#7C8494] truncate">
                        in {m.archiveName} ({m.archivePath})
                      </div>
                    </div>
                    <span className="text-[11px] text-[#9CA3AF] tabular-nums shrink-0">
                      {m.isDir ? "Dir" : formatBytes(m.size)}
                    </span>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {activeTool === "duplicates" && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h3 className="text-[15px] font-semibold text-[#F1F3F5]">
                  BLAKE3 Duplicate File Finder
                </h3>
                <p className="text-[12px] text-[#8B93A4] mt-0.5">
                  Groups files by exact byte size first, then verifies identical content with high-speed BLAKE3 hashing.
                </p>
              </div>
              {dupSelectedPaths.length > 0 && (
                <button
                  type="button"
                  onClick={() => void handleShredSelectedDuplicates()}
                  className="px-3.5 py-2 rounded-xl bg-red-500/15 hover:bg-red-500/25 border border-red-500/30 text-red-300 text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                >
                  <Trash2 className="w-3.5 h-3.5" />
                  Shred Selected ({dupSelectedPaths.length})
                </button>
              )}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={async () => {
                  const folder = await pickFolder("Add Folder to Scan for Duplicates");
                  if (folder && !dupRoots.includes(folder)) {
                    setDupRoots([...dupRoots, folder]);
                  }
                }}
                className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
              >
                <FolderOpen className="w-3.5 h-3.5 text-[var(--accent)]" />
                Add Folder
              </button>
              <select
                value={dupMinSizeKb}
                onChange={(e) => setDupMinSizeKb(Number(e.target.value))}
                className="bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[12px] text-[#F1F3F5] outline-none"
              >
                <option value={1}>Min 1 KB</option>
                <option value={64}>Min 64 KB</option>
                <option value={1024}>Min 1 MB</option>
                <option value={10240}>Min 10 MB</option>
              </select>
              <button
                type="button"
                disabled={dupLoading || dupRoots.length === 0}
                onClick={() => void handleRunDuplicateScan()}
                className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold cursor-pointer disabled:opacity-45"
              >
                {dupLoading ? "Scanning..." : "Scan Duplicates"}
              </button>
            </div>

            {dupRoots.length > 0 && (
              <div className="flex flex-wrap gap-1.5">
                {dupRoots.map((r) => (
                  <span
                    key={r}
                    className="px-2.5 py-1 rounded-lg bg-[#151619] border border-[#2A2D36] text-[11px] text-[#D1D5DB] flex items-center gap-1.5"
                  >
                    {r}
                    <button
                      type="button"
                      onClick={() => setDupRoots(dupRoots.filter((x) => x !== r))}
                      className="text-[#7C8494] hover:text-red-400 cursor-pointer"
                    >
                      ×
                    </button>
                  </span>
                ))}
              </div>
            )}

            {dupGroups.length > 0 && (
              <div className="space-y-2">
                <div className="text-[12px] text-[#8B93A4] tabular-nums">
                  {dupGroups.length} duplicate group(s) · {formatBytes(dupTotalWasted)} reclaimable
                </div>
                <div className="max-h-72 overflow-y-auto space-y-2">
                  {dupGroups.map((g) => (
                    <div
                      key={g.blake3Hex}
                      className="p-3 rounded-xl bg-[#151619] border border-[#2A2D36] space-y-1.5"
                    >
                      <div className="flex items-center justify-between text-[11px] text-[#8B93A4] tabular-nums">
                        <span className="font-mono text-[#9CA3AF]">
                          BLAKE3: {g.blake3Hex.slice(0, 16)}…
                        </span>
                        <span>
                          {g.files.length} copies · {formatBytes(g.fileSize)} each (
                          {formatBytes(g.wastedBytes)} wasted)
                        </span>
                      </div>
                      {g.files.map((f, idx) => {
                        const checked = dupSelectedPaths.includes(f.path);
                        return (
                          <label
                            key={f.path}
                            className="flex items-center justify-between gap-2 text-[12px] py-1 px-2 rounded hover:bg-white/[0.03] cursor-pointer"
                          >
                            <span className="flex items-center gap-2 min-w-0">
                              <input
                                type="checkbox"
                                checked={checked}
                                onChange={() =>
                                  setDupSelectedPaths((prev) =>
                                    prev.includes(f.path)
                                      ? prev.filter((p) => p !== f.path)
                                      : [...prev, f.path]
                                  )
                                }
                                className="accent-[var(--accent)]"
                              />
                              <span className="truncate text-[#E5E7EB]">{f.path}</span>
                            </span>
                            {idx === 0 && (
                              <span className="text-[10px] px-1.5 py-0.5 rounded bg-emerald-500/12 text-emerald-400 shrink-0">
                                Original
                              </span>
                            )}
                          </label>
                        );
                      })}
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        )}

        {activeTool === "shred" && (
          <div className="space-y-4">
            <div>
              <h3 className="text-[15px] font-semibold text-red-400 flex items-center gap-2">
                <Flame className="w-4 h-4" />
                Secure File &amp; Folder Shredder
              </h3>
              <p className="text-[12px] text-[#8B93A4] mt-0.5">
                Overwrites every byte with CSPRNG random data, flushes disk buffers, renames to an obfuscated name, and permanently unlinks without sending to Recycle Bin.
              </p>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={async () => {
                  const files = await pickFiles(true);
                  if (files.length > 0) {
                    setShredPaths((prev) => Array.from(new Set([...prev, ...files])));
                  }
                }}
                className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer"
              >
                + Add Files
              </button>
              <button
                type="button"
                onClick={async () => {
                  const folder = await pickFolder("Select Folder to Shred");
                  if (folder) {
                    setShredPaths((prev) => Array.from(new Set([...prev, folder])));
                  }
                }}
                className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer"
              >
                + Add Folder
              </button>
              <select
                value={shredPasses}
                onChange={(e) => setShredPasses(Number(e.target.value))}
                className="bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[12px] text-[#F1F3F5] outline-none"
              >
                <option value={1}>1 Pass (Fast CSPRNG)</option>
                <option value={3}>3 Passes (DoD-style)</option>
                <option value={7}>7 Passes (Paranoid)</option>
              </select>
            </div>

            {shredPaths.length > 0 && (
              <div className="rounded-xl bg-[#151619] border border-[#2A2D36] divide-y divide-[#2A2D36] max-h-48 overflow-y-auto">
                {shredPaths.map((p) => (
                  <div key={p} className="px-3 py-2 flex items-center justify-between gap-2 text-[12px]">
                    <span className="truncate text-[#D1D5DB]">{p}</span>
                    <button
                      type="button"
                      onClick={() => setShredPaths(shredPaths.filter((x) => x !== p))}
                      className="text-[#7C8494] hover:text-red-400 cursor-pointer"
                    >
                      ×
                    </button>
                  </div>
                ))}
              </div>
            )}

            <label className="flex items-center gap-2 text-[12px] text-red-300 cursor-pointer select-none">
              <input
                type="checkbox"
                checked={shredConfirmed}
                onChange={(e) => setShredConfirmed(e.target.checked)}
                className="accent-red-500 w-4 h-4"
              />
              I understand shredded files cannot be recovered.
            </label>

            <button
              type="button"
              disabled={shredLoading || shredPaths.length === 0 || !shredConfirmed}
              onClick={() => void handleRunShredder()}
              className="px-4 py-2 rounded-xl bg-red-500 hover:bg-red-600 text-white text-[12px] font-semibold cursor-pointer disabled:opacity-45"
            >
              {shredLoading ? "Shredding..." : `Shred ${shredPaths.length} Item(s)`}
            </button>
          </div>
        )}

        {activeTool === "convert" && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h3 className="text-[15px] font-semibold text-[#F1F3F5] flex items-center gap-2">
                  <RefreshCw className="w-4 h-4 text-[var(--accent)]" />
                  Universal Batch Format Converter
                </h3>
                <p className="text-[12px] text-[#8B93A4] mt-0.5">
                  Convert 1 or multiple archives (.rar, .zip, .7z, .tar.*, .rzx, .iso) into .rzx, .zip, .7z, .tar.zst, or .tar.gz with integrity verification.
                </p>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  disabled={convLoading}
                  onClick={async () => {
                    const picked = await pickArchiveFiles(true);
                    if (picked.length === 0) return;
                    setConvQueue((prev) => {
                      const seen = new Set(prev.map((x) => x.path.toLowerCase()));
                      const next = [...prev];
                      for (const p of picked) {
                        if (!seen.has(p.toLowerCase())) {
                          seen.add(p.toLowerCase());
                          next.push({ path: p, status: "pending" });
                        }
                      }
                      return next;
                    });
                  }}
                  className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer disabled:opacity-45"
                >
                  <Plus className="w-3.5 h-3.5 text-[var(--accent)]" />
                  Add Archives
                </button>
                {convQueue.length > 0 && (
                  <button
                    type="button"
                    disabled={convLoading}
                    onClick={() => setConvQueue([])}
                    className="px-2.5 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#9CA3AF] hover:text-white cursor-pointer disabled:opacity-45"
                  >
                    Clear
                  </button>
                )}
              </div>
            </div>

            {/* Archive Queue */}
            <div className="rounded-xl bg-[#151619] border border-[#2A2D36] divide-y divide-[#2A2D36]/70 max-h-48 overflow-y-auto">
              {convQueue.length === 0 ? (
                <div className="p-6 text-center text-[12px] text-[#7C8494]">
                  No archives queued. Click &quot;Add Archives&quot; to select one or more archives.
                </div>
              ) : (
                convQueue.map((item) => (
                  <div
                    key={item.path}
                    className="px-3 py-2 flex items-center justify-between gap-3 text-[12px]"
                  >
                    <div className="flex items-center gap-2 min-w-0">
                      <FileArchive className="w-4 h-4 text-[var(--accent)] shrink-0" />
                      <div className="min-w-0">
                        <div className="text-[#F1F3F5] font-medium truncate">
                          {getBaseName(item.path)}
                        </div>
                        <div className="text-[11px] text-[#7C8494] truncate">
                          {getParentDir(item.path)}
                        </div>
                      </div>
                    </div>

                    <div className="flex items-center gap-2 shrink-0">
                      {item.status !== "pending" && (
                        <span
                          className={`text-[11px] px-2 py-0.5 rounded-md font-medium ${
                            item.status === "done"
                              ? "bg-emerald-500/15 text-emerald-400"
                              : item.status === "error"
                              ? "bg-red-500/15 text-red-400"
                              : item.status === "converting"
                              ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                              : "bg-amber-500/15 text-amber-400"
                          }`}
                        >
                          {item.message || item.status}
                        </span>
                      )}
                      {!convLoading && (
                        <button
                          type="button"
                          onClick={() =>
                            setConvQueue((prev) =>
                              prev.filter((x) => x.path !== item.path)
                            )
                          }
                          className="text-[#7C8494] hover:text-red-400 cursor-pointer p-0.5"
                        >
                          <X className="w-3.5 h-3.5" />
                        </button>
                      )}
                    </div>
                  </div>
                ))
              )}
            </div>

            {/* Target Format & Output Directory */}
            <div className="grid grid-cols-1 lg:grid-cols-2 gap-3">
              <div>
                <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                  Target Format
                </label>
                <div className="grid grid-cols-5 gap-1.5">
                  {CONVERT_FORMATS.map((f) => (
                    <button
                      key={f.id}
                      type="button"
                      disabled={convLoading}
                      onClick={() => setConvTargetFormat(f.id)}
                      className={`py-1.5 px-1.5 rounded-xl border text-[12px] font-semibold cursor-pointer transition-all ${
                        convTargetFormat === f.id
                          ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                          : "bg-[#151619] border-[#2A2D36] text-[#D1D5DB] hover:border-[#3B404E]"
                      }`}
                    >
                      {f.label}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                  Output Folder (Optional)
                </label>
                <div className="flex gap-2">
                  <input
                    type="text"
                    value={convDestDir}
                    onChange={(e) => setConvDestDir(e.target.value)}
                    placeholder="Same folder as each source archive"
                    className="flex-1 bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                  />
                  <button
                    type="button"
                    disabled={convLoading}
                    onClick={async () => {
                      const folder = await pickFolder("Select Output Folder");
                      if (folder) setConvDestDir(folder);
                    }}
                    className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer"
                  >
                    Browse
                  </button>
                </div>
              </div>
            </div>

            {/* Mode, Recovery, Passwords */}
            <div className="grid grid-cols-2 lg:grid-cols-4 gap-2.5">
              <select
                value={convMode}
                disabled={convLoading}
                onChange={(e) => setConvMode(Number(e.target.value))}
                className="bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[12px] text-[#F1F3F5] outline-none"
              >
                {CONVERT_MODES.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.label}
                  </option>
                ))}
              </select>

              <select
                value={convRecovery}
                disabled={convLoading}
                onChange={(e) => setConvRecovery(Number(e.target.value))}
                className="bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[12px] text-[#F1F3F5] outline-none"
              >
                <option value={0}>Recovery: Off</option>
                <option value={3}>Recovery: 3%</option>
                <option value={5}>Recovery: 5%</option>
                <option value={10}>Recovery: 10%</option>
                <option value={20}>Recovery: 20%</option>
              </select>

              <div className="relative">
                <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-2.5 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  value={convSrcPassword}
                  disabled={convLoading}
                  onChange={(e) => setConvSrcPassword(e.target.value)}
                  placeholder="Source password"
                  className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl pl-8 pr-2.5 py-2 text-[12px] text-[#F1F3F5] outline-none"
                />
              </div>

              <div className="relative">
                <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-2.5 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  value={convDstPassword}
                  disabled={convLoading}
                  onChange={(e) => setConvDstPassword(e.target.value)}
                  placeholder="Output password"
                  className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl pl-8 pr-2.5 py-2 text-[12px] text-[#F1F3F5] outline-none"
                />
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
              <label className="flex items-center gap-2 text-[12px] text-[#D1D5DB] cursor-pointer select-none">
                <input
                  type="checkbox"
                  checked={convDeleteSource}
                  disabled={convLoading}
                  onChange={(e) => setConvDeleteSource(e.target.checked)}
                  className="accent-red-500 w-4 h-4 rounded"
                />
                <span>Delete source archive(s) after verified</span>
              </label>

              <button
                type="button"
                disabled={convLoading || convQueue.length === 0}
                onClick={() => void handleRunConvert()}
                className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold cursor-pointer disabled:opacity-45"
              >
                {convLoading
                  ? "Converting..."
                  : `Convert ${convQueue.length || ""} Archive${
                      convQueue.length === 1 ? "" : "s"
                    } to .${convTargetFormat}`}
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
