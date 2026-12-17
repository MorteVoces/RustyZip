import React, { useMemo, useState } from "react";
import {
  FileArchive,
  FolderOpen,
  Lock,
  Plus,
  RefreshCw,
  ShieldCheck,
  Trash2,
  X,
} from "lucide-react";
import {
  buildConvertedOutputPath,
  getBaseName,
  getParentDir,
  pickArchiveFiles,
  pickFolder,
  pickSaveArchivePath,
} from "../api/tauri";
import type { ConvertArchiveRequest } from "../types/rustyzip";

interface ConvertModalProps {
  initialSourcePaths: string[];
  defaultMode?: number;
  onClose: () => void;
  onStartConvert: (req: ConvertArchiveRequest) => void;
}

const TARGET_FORMATS = [
  { id: "rzx", label: ".rzx", hint: "Zstd + Dedup + Recovery" },
  { id: "zip", label: ".zip", hint: "Universal AES-256" },
  { id: "7z", label: ".7z", hint: "LZMA2 High Ratio" },
  { id: "tar.zst", label: ".tar.zst", hint: "Fast Stream Archive" },
  { id: "tar.gz", label: ".tar.gz", hint: "Standard Unix" },
];

const MODES = [
  { id: 0, label: "Store" },
  { id: 1, label: "Smart Lossless" },
  { id: 2, label: "Balanced" },
  { id: 3, label: "Max" },
];

const RECOVERY_PRESETS = [
  { label: "Off (0%)", value: 0 },
  { label: "3% (Recommended)", value: 3 },
  { label: "5%", value: 5 },
  { label: "10%", value: 10 },
  { label: "20%", value: 20 },
];

export const ConvertModal: React.FC<ConvertModalProps> = ({
  initialSourcePaths,
  defaultMode = 2,
  onClose,
  onStartConvert,
}) => {
  const [srcPaths, setSrcPaths] = useState<string[]>(initialSourcePaths);

  const initialFormat = useMemo(() => {
    if (
      initialSourcePaths.length === 1 &&
      initialSourcePaths[0].toLowerCase().endsWith(".rzx")
    ) {
      return "zip";
    }
    return "rzx";
  }, [initialSourcePaths]);

  const [targetFormat, setTargetFormat] = useState<string>(initialFormat);
  const [mode, setMode] = useState<number>(defaultMode);
  const [singleDestPath, setSingleDestPath] = useState<string>(() =>
    initialSourcePaths.length === 1
      ? buildConvertedOutputPath(initialSourcePaths[0], initialFormat)
      : ""
  );
  const [batchDestDir, setBatchDestDir] = useState<string>("");
  const [srcPassword, setSrcPassword] = useState("");
  const [dstPassword, setDstPassword] = useState("");
  const [recoveryPercent, setRecoveryPercent] = useState<number>(3);
  const [deleteSourceAfterVerify, setDeleteSourceAfterVerify] = useState(false);

  const isSingle = srcPaths.length === 1;

  const handleFormatChange = (nextFmt: string) => {
    setTargetFormat(nextFmt);
    if (srcPaths.length === 1) {
      const currentDir = singleDestPath ? getParentDir(singleDestPath) : null;
      setSingleDestPath(buildConvertedOutputPath(srcPaths[0], nextFmt, currentDir));
    }
  };

  const handleAddArchives = async () => {
    const picked = await pickArchiveFiles(true);
    if (picked.length === 0) return;
    setSrcPaths((prev) => {
      const seen = new Set(prev.map((p) => p.toLowerCase()));
      const merged = [...prev];
      for (const p of picked) {
        if (!seen.has(p.toLowerCase())) {
          seen.add(p.toLowerCase());
          merged.push(p);
        }
      }
      if (merged.length === 1) {
        setSingleDestPath(buildConvertedOutputPath(merged[0], targetFormat));
      }
      return merged;
    });
  };

  const handleRemoveSource = (path: string) => {
    setSrcPaths((prev) => {
      const next = prev.filter((p) => p !== path);
      if (next.length === 1) {
        setSingleDestPath(buildConvertedOutputPath(next[0], targetFormat, batchDestDir || null));
      }
      return next;
    });
  };

  const handleBrowseOutput = async () => {
    if (isSingle) {
      const defaultP =
        singleDestPath.trim() || buildConvertedOutputPath(srcPaths[0], targetFormat);
      const chosen = await pickSaveArchivePath(defaultP, targetFormat);
      if (chosen) setSingleDestPath(chosen);
    } else {
      const folder = await pickFolder("Select Output Folder for Converted Archives");
      if (folder) setBatchDestDir(folder);
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (srcPaths.length === 0) return;
    if (isSingle && !singleDestPath.trim()) return;

    onStartConvert({
      srcPaths,
      destDir: isSingle ? null : batchDestDir.trim() || null,
      destPath: isSingle ? singleDestPath.trim() : undefined,
      targetFormat,
      mode,
      srcPassword: srcPassword.trim() ? srcPassword : null,
      dstPassword: dstPassword.trim() ? dstPassword : null,
      recoveryPercent,
      deleteSourceAfterVerify,
    });
  };

  return (
    <div className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-4">
      <form
        onSubmit={handleSubmit}
        className="w-full max-w-xl bg-[#1B1D22] border border-[#2A2D36] rounded-2xl shadow-2xl overflow-hidden flex flex-col max-h-[90vh]"
      >
        {/* Header */}
        <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between shrink-0">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-[var(--accent-soft)] flex items-center justify-center">
              <RefreshCw className="w-4 h-4 text-[var(--accent)]" />
            </div>
            <div>
              <h2 className="text-[15px] font-semibold text-[#F1F3F5]">
                Universal Format Converter
              </h2>
              <p className="text-[12px] text-[#8B93A4]">
                {srcPaths.length === 1
                  ? `Converting ${getBaseName(srcPaths[0])}`
                  : `Batch converting ${srcPaths.length} archives`}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded-lg text-[#8B93A4] hover:text-white hover:bg-white/5 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Body */}
        <div className="p-5 space-y-4 overflow-y-auto">
          {/* Source Archives */}
          <div>
            <div className="flex items-center justify-between mb-1.5">
              <label className="text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4]">
                Source Archive{srcPaths.length !== 1 ? "s" : ""} ({srcPaths.length})
              </label>
              <button
                type="button"
                onClick={() => void handleAddArchives()}
                className="text-[11px] font-medium text-[var(--accent)] hover:underline flex items-center gap-1 cursor-pointer"
              >
                <Plus className="w-3 h-3" />
                Add Archives...
              </button>
            </div>
            <div className="max-h-28 overflow-y-auto rounded-xl bg-[#151619] border border-[#2A2D36] divide-y divide-[#2A2D36]/70">
              {srcPaths.length === 0 ? (
                <div className="px-3 py-3 text-[12px] text-[#7C8494] text-center">
                  No source archives selected. Click &quot;Add Archives...&quot; above.
                </div>
              ) : (
                srcPaths.map((p) => (
                  <div
                    key={p}
                    className="px-3 py-1.5 flex items-center justify-between gap-2 text-[12px]"
                  >
                    <div className="flex items-center gap-2 min-w-0">
                      <FileArchive className="w-3.5 h-3.5 text-[var(--accent)] shrink-0" />
                      <span className="text-[#F1F3F5] font-medium truncate" title={p}>
                        {getBaseName(p)}
                      </span>
                      <span className="text-[11px] text-[#7C8494] truncate hidden sm:inline">
                        {getParentDir(p)}
                      </span>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleRemoveSource(p)}
                      title="Remove"
                      className="text-[#7C8494] hover:text-red-400 cursor-pointer shrink-0 p-0.5"
                    >
                      <X className="w-3.5 h-3.5" />
                    </button>
                  </div>
                ))
              )}
            </div>
          </div>

          {/* Target Format */}
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-2">
              Target Format
            </label>
            <div className="grid grid-cols-5 gap-2">
              {TARGET_FORMATS.map((f) => (
                <button
                  key={f.id}
                  type="button"
                  onClick={() => handleFormatChange(f.id)}
                  title={f.hint}
                  className={`py-2 px-2 rounded-xl border text-[12px] font-semibold transition-all cursor-pointer ${
                    targetFormat === f.id
                      ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                      : "bg-[#1E2026] border-[#2A2D36] text-[#D1D5DB] hover:border-[#3B404E]"
                  }`}
                >
                  {f.label}
                </button>
              ))}
            </div>
          </div>

          {/* Output Path / Folder */}
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              {isSingle ? "Output File" : "Output Folder (Optional — defaults to source folder)"}
            </label>
            <div className="flex gap-2">
              <input
                type="text"
                value={isSingle ? singleDestPath : batchDestDir}
                onChange={(e) =>
                  isSingle
                    ? setSingleDestPath(e.target.value)
                    : setBatchDestDir(e.target.value)
                }
                placeholder={
                  isSingle
                    ? "Destination archive path..."
                    : "Leave blank to save alongside each source archive"
                }
                className="flex-1 bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
              <button
                type="button"
                onClick={() => void handleBrowseOutput()}
                className="px-3 py-2 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
              >
                <FolderOpen className="w-3.5 h-3.5" />
                Browse
              </button>
            </div>
          </div>

          {/* Compression Mode */}
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Compression Mode
            </label>
            <div className="grid grid-cols-4 gap-2">
              {MODES.map((m) => (
                <button
                  key={m.id}
                  type="button"
                  onClick={() => setMode(m.id)}
                  className={`py-2 px-2 rounded-xl border text-[12px] font-medium transition-all cursor-pointer ${
                    mode === m.id
                      ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                      : "bg-[#1E2026] border-[#2A2D36] text-[#9CA3AF] hover:text-[#F1F3F5]"
                  }`}
                >
                  {m.label}
                </button>
              ))}
            </div>
          </div>

          {/* Source & Destination Passwords */}
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                Source Password (Optional)
              </label>
              <div className="relative">
                <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  value={srcPassword}
                  onChange={(e) => setSrcPassword(e.target.value)}
                  placeholder="If source is encrypted"
                  className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>
            </div>

            <div>
              <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                Destination Password (Optional)
              </label>
              <div className="relative">
                <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  value={dstPassword}
                  onChange={(e) => setDstPassword(e.target.value)}
                  placeholder="Encrypt converted output"
                  className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>
            </div>
          </div>

          {/* Recovery & Delete Source toggle */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 items-center">
            <div>
              <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                Recovery Record %
              </label>
              <select
                value={recoveryPercent}
                onChange={(e) => setRecoveryPercent(Number(e.target.value))}
                className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              >
                {RECOVERY_PRESETS.map((r) => (
                  <option key={r.value} value={r.value}>
                    {r.label}
                  </option>
                ))}
              </select>
            </div>

            <label className="flex items-start gap-2.5 pt-4 cursor-pointer select-none">
              <input
                type="checkbox"
                checked={deleteSourceAfterVerify}
                onChange={(e) => setDeleteSourceAfterVerify(e.target.checked)}
                className="accent-red-500 w-4 h-4 rounded mt-0.5 shrink-0"
              />
              <div>
                <span className="text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5">
                  <Trash2 className="w-3.5 h-3.5 text-red-400" />
                  Delete source after verified
                </span>
                <span className="block text-[10.5px] text-[#7C8494]">
                  Auto-verifies output via <ShieldCheck className="w-3 h-3 inline text-emerald-400" /> before removing source
                </span>
              </div>
            </label>
          </div>
        </div>

        {/* Footer */}
        <div className="px-5 py-3.5 bg-[#151619]/60 border-t border-[#2A2D36] flex items-center justify-end gap-2 shrink-0">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 rounded-xl text-[13px] font-medium text-[#9CA3AF] hover:text-white hover:bg-white/5 cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={srcPaths.length === 0 || (isSingle && !singleDestPath.trim())}
            className="px-4 py-2 rounded-xl text-[13px] font-semibold bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] cursor-pointer disabled:opacity-45"
          >
            {isSingle ? `Convert to .${targetFormat}` : `Convert ${srcPaths.length} Archives`}
          </button>
        </div>
      </form>
    </div>
  );
};
