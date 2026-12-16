import React, { useState } from "react";
import { FolderOpen, FolderOutput, Lock, ShieldCheck, X } from "lucide-react";
import { getBaseName, getParentDir, pickFolder, stripArchiveExtension } from "../api/tauri";

interface ExtractModalProps {
  archivePath: string;
  onClose: () => void;
  onStartExtract: (opts: {
    archivePath: string;
    destDir: string;
    password: string | null;
    autoHeal: boolean;
    overwrite: boolean;
  }) => void;
}

export const ExtractModal: React.FC<ExtractModalProps> = ({
  archivePath,
  onClose,
  onStartExtract,
}) => {
  const defaultDest = (() => {
    const dir = getParentDir(archivePath);
    const name = stripArchiveExtension(getBaseName(archivePath));
    const sep = dir.endsWith("\\") || dir.endsWith("/") ? "" : "\\";
    return `${dir}${sep}${name}`;
  })();

  const [destDir, setDestDir] = useState(defaultDest);
  const [password, setPassword] = useState("");
  const [autoHeal, setAutoHeal] = useState(true);
  const [overwrite, setOverwrite] = useState(true);

  const handleBrowseDest = async () => {
    const folder = await pickFolder("Select Extraction Destination");
    if (folder) setDestDir(folder);
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!destDir.trim()) return;
    onStartExtract({
      archivePath,
      destDir: destDir.trim(),
      password: password.trim() ? password : null,
      autoHeal,
      overwrite,
    });
  };

  return (
    <div className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-4">
      <form
        onSubmit={handleSubmit}
        className="w-full max-w-md bg-[#1B1D22] border border-[#2A2D36] rounded-2xl shadow-2xl overflow-hidden"
      >
        <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-[var(--accent-soft)] flex items-center justify-center">
              <FolderOutput className="w-4 h-4 text-[var(--accent)]" />
            </div>
            <div className="min-w-0">
              <h2 className="text-[15px] font-semibold text-[#F1F3F5]">Extract Archive</h2>
              <p className="text-[12px] text-[#8B93A4] truncate">{getBaseName(archivePath)}</p>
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

        <div className="p-5 space-y-4">
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Destination Folder
            </label>
            <div className="flex gap-2">
              <input
                type="text"
                value={destDir}
                onChange={(e) => setDestDir(e.target.value)}
                className="flex-1 bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
              <button
                type="button"
                onClick={handleBrowseDest}
                className="px-3 py-2 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
              >
                <FolderOpen className="w-3.5 h-3.5" />
                Browse
              </button>
            </div>
          </div>

          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Password (If Encrypted)
            </label>
            <div className="relative">
              <Lock className="w-3.5 h-3.5 text-[#7C8494] absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="Optional archive password"
                className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
              />
            </div>
          </div>

          <div className="flex flex-col gap-2.5 pt-1">
            <label className="flex items-center gap-2.5 cursor-pointer select-none">
              <input
                type="checkbox"
                checked={autoHeal}
                onChange={(e) => setAutoHeal(e.target.checked)}
                className="accent-[var(--accent)] w-4 h-4 rounded"
              />
              <span className="text-[12px] text-[#D1D5DB] flex items-center gap-1.5">
                <ShieldCheck className="w-3.5 h-3.5 text-emerald-400" />
                Auto-Heal damaged archives (Reed-Solomon / Salvage)
              </span>
            </label>

            <label className="flex items-center gap-2.5 cursor-pointer select-none">
              <input
                type="checkbox"
                checked={overwrite}
                onChange={(e) => setOverwrite(e.target.checked)}
                className="accent-[var(--accent)] w-4 h-4 rounded"
              />
              <span className="text-[12px] text-[#D1D5DB]">Overwrite existing destination files</span>
            </label>
          </div>
        </div>

        <div className="px-5 py-3.5 bg-[#151619]/60 border-t border-[#2A2D36] flex items-center justify-end gap-2">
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
            Extract All
          </button>
        </div>
      </form>
    </div>
  );
};
