import React, { useMemo, useState } from "react";
import {
  Archive,
  ChevronDown,
  ChevronRight,
  Flame,
  FolderOpen,
  Lock,
  ShieldCheck,
  Trash2,
  X,
} from "lucide-react";
import { getBaseName, getParentDir, pickSaveArchivePath } from "../api/tauri";
import type { CompressProRequest } from "../types/rustyzip";

interface CompressModalProps {
  inputPaths: string[];
  defaultFormat: string;
  defaultMode: number;
  onClose: () => void;
  onStartCompress: (req: CompressProRequest) => void;
}

const FORMATS = [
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

const SPLIT_PRESETS = [
  { label: "No Split", bytes: 0 },
  { label: "25 MB (Email)", bytes: 25 * 1024 * 1024 },
  { label: "100 MB", bytes: 100 * 1024 * 1024 },
  { label: "700 MB (CD)", bytes: 700 * 1024 * 1024 },
  { label: "4 GB (FAT32)", bytes: 4 * 1024 * 1024 * 1024 },
];

const RECOVERY_PRESETS = [
  { label: "Off", value: 0 },
  { label: "Auto (2–5%)", value: -1 },
  { label: "5%", value: 5 },
  { label: "10%", value: 10 },
];

export const CompressModal: React.FC<CompressModalProps> = ({
  inputPaths,
  defaultFormat,
  defaultMode,
  onClose,
  onStartCompress,
}) => {
  const initialBase = useMemo(() => {
    if (inputPaths.length === 1) {
      const base = getBaseName(inputPaths[0]);
      const dot = base.lastIndexOf(".");
      return dot > 0 ? base.slice(0, dot) : base;
    }
    return "Archive";
  }, [inputPaths]);

  const initialDir = useMemo(() => {
    return inputPaths.length > 0 ? getParentDir(inputPaths[0]) : "";
  }, [inputPaths]);

  const [format, setFormat] = useState<string>(defaultFormat || "rzx");
  const [mode, setMode] = useState<number>(defaultMode ?? 1);
  const [outputPath, setOutputPath] = useState<string>(() => {
    const sep = initialDir.endsWith("\\") || initialDir.endsWith("/") ? "" : "\\";
    return `${initialDir}${sep}${initialBase}.${defaultFormat || "rzx"}`;
  });
  const [password, setPassword] = useState("");
  const [splitBytes, setSplitBytes] = useState(0);
  const [recoveryPercent, setRecoveryPercent] = useState(-1);
  const [autoVerify, setAutoVerify] = useState(true);
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [deleteSourceAfterVerify, setDeleteSourceAfterVerify] = useState(false);
  const [shredSourceFiles, setShredSourceFiles] = useState(false);

  const handleFormatChange = (nextFmt: string) => {
    setFormat(nextFmt);
    // Replace extension in outputPath cleanly
    const dir = getParentDir(outputPath);
    const sep = dir.endsWith("\\") || dir.endsWith("/") ? "" : "\\";
    setOutputPath(`${dir}${sep}${initialBase}.${nextFmt}`);
  };

  const handleBrowseOutput = async () => {
    const chosen = await pickSaveArchivePath(outputPath, format);
    if (chosen) {
      setOutputPath(chosen);
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!outputPath.trim() || inputPaths.length === 0) return;
    onStartCompress({
      inputPaths,
      outputPath: outputPath.trim(),
      format,
      mode,
      password: password.trim() ? password : null,
      splitSizeBytes: splitBytes,
      recoveryPercent,
      autoVerify: autoVerify || deleteSourceAfterVerify,
      deleteSourceAfterVerify,
      shredSourceFiles: deleteSourceAfterVerify && shredSourceFiles,
    });
  };

  return (
    <div className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-4">
      <form
        onSubmit={handleSubmit}
        className="w-full max-w-lg bg-[#1B1D22] border border-[#2A2D36] rounded-2xl shadow-2xl overflow-hidden flex flex-col max-h-[90vh]"
      >
        <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between shrink-0">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-[var(--accent-soft)] flex items-center justify-center">
              <Archive className="w-4 h-4 text-[var(--accent)]" />
            </div>
            <div>
              <h2 className="text-[15px] font-semibold text-[#F1F3F5]">Create Archive</h2>
              <p className="text-[12px] text-[#8B93A4]">
                {inputPaths.length === 1
                  ? getBaseName(inputPaths[0])
                  : `${inputPaths.length} items selected`}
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

        <div className="p-5 space-y-4 overflow-y-auto">
          {/* Format Selector */}
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-2">
              Archive Format
            </label>
            <div className="grid grid-cols-5 gap-2">
              {FORMATS.map((f) => (
                <button
                  key={f.id}
                  type="button"
                  onClick={() => handleFormatChange(f.id)}
                  title={f.hint}
                  className={`py-2 px-2 rounded-xl border text-[12px] font-semibold transition-all cursor-pointer ${
                    format === f.id
                      ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                      : "bg-[#1E2026] border-[#2A2D36] text-[#D1D5DB] hover:border-[#3B404E]"
                  }`}
                >
                  {f.label}
                </button>
              ))}
            </div>
          </div>

          {/* Output Path */}
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Output File
            </label>
            <div className="flex gap-2">
              <input
                type="text"
                value={outputPath}
                onChange={(e) => setOutputPath(e.target.value)}
                className="flex-1 bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
              <button
                type="button"
                onClick={handleBrowseOutput}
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

          {/* Password & Recovery */}
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                Password (Optional)
              </label>
              <div className="relative">
                <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="Leave blank for none"
                  className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>
            </div>

            <div>
              <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                Recovery Record (RS)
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
          </div>

          {/* Split & Verify */}
          <div className="grid grid-cols-2 gap-3 items-center">
            <div>
              <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                Split Volume
              </label>
              <select
                value={splitBytes}
                onChange={(e) => setSplitBytes(Number(e.target.value))}
                className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              >
                {SPLIT_PRESETS.map((s) => (
                  <option key={s.bytes} value={s.bytes}>
                    {s.label}
                  </option>
                ))}
              </select>
            </div>

            <label className="flex items-center gap-2.5 pt-5 cursor-pointer select-none">
              <input
                type="checkbox"
                checked={autoVerify || deleteSourceAfterVerify}
                disabled={deleteSourceAfterVerify}
                onChange={(e) => setAutoVerify(e.target.checked)}
                className="accent-[var(--accent)] w-4 h-4 rounded disabled:opacity-70"
              />
              <span className="text-[12px] text-[#D1D5DB] flex items-center gap-1.5">
                <ShieldCheck className="w-3.5 h-3.5 text-emerald-400" />
                Verify after compression
              </span>
            </label>
          </div>

          {/* Collapsible Advanced Section */}
          <div className="pt-1 border-t border-[#2A2D36]/70">
            <button
              type="button"
              onClick={() => setShowAdvanced((v) => !v)}
              className="flex items-center justify-between w-full py-1.5 text-[11.5px] font-semibold uppercase tracking-wider text-[#8B93A4] hover:text-[#E5E7EB] transition-colors cursor-pointer select-none"
            >
              <span className="flex items-center gap-1.5">
                {showAdvanced ? (
                  <ChevronDown className="w-3.5 h-3.5" />
                ) : (
                  <ChevronRight className="w-3.5 h-3.5" />
                )}
                Advanced
              </span>
              {deleteSourceAfterVerify && !showAdvanced && (
                <span className="text-[10.5px] font-medium normal-case tracking-normal text-amber-400/90">
                  {shredSourceFiles ? "Delete + Shred enabled" : "Delete source enabled"}
                </span>
              )}
            </button>

            {showAdvanced && (
              <div className="mt-2 p-3 rounded-xl bg-[#151619] border border-[#2A2D36] space-y-2.5">
                <label className="flex items-start gap-2.5 cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={deleteSourceAfterVerify}
                    onChange={(e) => {
                      const checked = e.target.checked;
                      setDeleteSourceAfterVerify(checked);
                      if (checked) {
                        setAutoVerify(true);
                      } else {
                        setShredSourceFiles(false);
                      }
                    }}
                    className="accent-amber-500 w-4 h-4 rounded mt-0.5 shrink-0"
                  />
                  <div>
                    <span className="text-[12.5px] font-medium text-[#E5E7EB] flex items-center gap-1.5">
                      <Trash2 className="w-3.5 h-3.5 text-amber-400" />
                      Delete source files after verified
                    </span>
                    <span className="block text-[11px] text-amber-400/80 mt-0.5">
                      Only removes originals after archive passes integrity verification.
                    </span>
                  </div>
                </label>

                {deleteSourceAfterVerify && (
                  <label className="flex items-start gap-2.5 pl-6 pt-1 cursor-pointer select-none border-t border-[#2A2D36]/60">
                    <input
                      type="checkbox"
                      checked={shredSourceFiles}
                      onChange={(e) => setShredSourceFiles(e.target.checked)}
                      className="accent-red-500 w-4 h-4 rounded mt-0.5 shrink-0"
                    />
                    <span className="text-[12px] text-[#D1D5DB] flex items-center gap-1.5">
                      <Flame className="w-3.5 h-3.5 text-red-400 shrink-0" />
                      Secure Shred (overwrite with random bytes before deleting)
                    </span>
                  </label>
                )}
              </div>
            )}
          </div>
        </div>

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
            className="px-4 py-2 rounded-xl text-[13px] font-semibold bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] cursor-pointer"
          >
            Compress Now
          </button>
        </div>
      </form>
    </div>
  );
};
