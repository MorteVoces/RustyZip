import React, { useEffect, useState } from "react";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { Copy, Minus, Search, Square, X } from "lucide-react";

interface TitleBarProps {
  appVersion: string;
  onOpenCommandPalette: () => void;
}

export const TitleBar: React.FC<TitleBarProps> = ({
  appVersion,
  onOpenCommandPalette,
}) => {
  const [maximized, setMaximized] = useState(false);

  useEffect(() => {
    const win = getCurrentWindow();
    let mounted = true;
    const syncMax = () => {
      void win
        .isMaximized()
        .then((val) => {
          if (mounted) setMaximized(val);
        })
        .catch(() => {});
    };
    syncMax();

    const unlistenPromise = win.onResized(() => {
      syncMax();
    });

    return () => {
      mounted = false;
      void unlistenPromise.then((u) => u());
    };
  }, []);

  const handleMinimize = () => {
    void getCurrentWindow().minimize().catch(() => {});
  };

  const handleToggleMaximize = () => {
    void getCurrentWindow()
      .toggleMaximize()
      .then(() => getCurrentWindow().isMaximized())
      .then(setMaximized)
      .catch(() => {});
  };

  const handleClose = () => {
    void getCurrentWindow().close().catch(() => {});
  };

  return (
    <div
      data-rz-surface="titlebar"
      className="h-[38px] shrink-0 bg-[#1B1D22] border-b border-[#2A2D36] flex items-center justify-between select-none z-40 transition-colors duration-150"
    >
      {/* Left: Brand + Dynamic Version Pill (Draggable) */}
      <div
        data-tauri-drag-region
        className="flex items-center gap-2 pl-3 pr-4 h-full min-w-0 shrink-0 cursor-default"
      >
        <div className="w-5 h-5 rounded-md bg-gradient-to-br from-[#EB8B72] to-[#C25D44] flex items-center justify-center shadow-sm border border-white/10 pointer-events-none shrink-0">
          <svg
            viewBox="0 0 24 24"
            className="w-3 h-3 text-[#151619]"
            fill="none"
            stroke="currentColor"
            strokeWidth="2.6"
            strokeLinecap="round"
            strokeLinejoin="round"
          >
            <rect x="4" y="3" width="16" height="18" rx="3" />
            <path d="M12 3v9" />
            <path d="M9.5 6h2.5M12 9h2.5" />
            <rect x="10" y="13" width="4" height="4" rx="1" />
          </svg>
        </div>
        <span className="text-[12.5px] font-semibold tracking-tight text-[#F1F3F5] pointer-events-none">
          RustyZip
        </span>
        <span className="text-[10px] font-semibold font-mono tabular-nums px-1.5 py-0.5 rounded-md bg-[var(--accent-soft)] text-[var(--accent)] border border-[var(--accent)]/25 pointer-events-none">
          v{appVersion}
        </span>
      </div>

      {/* Center: Draggable Area + Clickable Search / Commands Pill */}
      <div
        data-tauri-drag-region
        className="flex-1 h-full flex items-center justify-center px-3 min-w-0"
      >
        <button
          type="button"
          onClick={onOpenCommandPalette}
          title="Open Command Palette (Ctrl+K)"
          className="h-[26px] w-full max-w-[300px] px-2.5 rounded-lg bg-[#151619]/70 hover:bg-[#252831] border border-[#2A2D36] hover:border-[#3A3F4D] text-[11.5px] text-[#8B93A4] hover:text-[#E5E7EB] flex items-center justify-between gap-2 transition-all duration-150 cursor-pointer"
        >
          <span className="flex items-center gap-1.5 min-w-0 truncate">
            <Search className="w-3 h-3 shrink-0 text-[#7C8494]" />
            <span className="truncate">Search / Commands…</span>
          </span>
          <kbd className="text-[10px] font-mono px-1.5 py-0.25 rounded bg-[#1E2026] border border-[#2A2D36] text-[#9CA3AF] shrink-0">
            Ctrl+K
          </kbd>
        </button>
      </div>

      {/* Right: Windows 11 Caption Controls */}
      <div className="flex items-center h-full shrink-0">
        <button
          type="button"
          onClick={handleMinimize}
          title="Minimize"
          aria-label="Minimize window"
          className="w-[46px] h-full flex items-center justify-center text-[#9CA3AF] hover:text-[#F1F3F5] hover:bg-white/[0.06] transition-colors duration-150 cursor-pointer"
        >
          <Minus className="w-3.5 h-3.5" />
        </button>
        <button
          type="button"
          onClick={handleToggleMaximize}
          title={maximized ? "Restore" : "Maximize"}
          aria-label={maximized ? "Restore window" : "Maximize window"}
          className="w-[46px] h-full flex items-center justify-center text-[#9CA3AF] hover:text-[#F1F3F5] hover:bg-white/[0.06] transition-colors duration-150 cursor-pointer"
        >
          {maximized ? (
            <Copy className="w-3 h-3 rotate-180" />
          ) : (
            <Square className="w-3 h-3" />
          )}
        </button>
        <button
          type="button"
          onClick={handleClose}
          title="Close"
          aria-label="Close window"
          data-keep-white="true"
          className="w-[46px] h-full flex items-center justify-center text-[#9CA3AF] hover:bg-red-600 hover:text-white transition-colors duration-150 cursor-pointer"
        >
          <X className="w-3.5 h-3.5" />
        </button>
      </div>
    </div>
  );
};
