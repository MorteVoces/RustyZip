import React, { useEffect, useMemo, useRef, useState } from "react";
import {
  Archive,
  ArrowLeftRight,
  FolderArchive,
  HardDrive,
  Home,
  Moon,
  Power,
  Search,
  Settings,
  Smartphone,
  Sparkles,
  Sun,
  Wrench,
} from "lucide-react";
import { getBaseName, getParentDir } from "../api/tauri";
import type { NavTab, SurfaceMode } from "../types/rustyzip";

interface CommandItem {
  id: string;
  group: string;
  label: string;
  subtitle?: string;
  keywords?: string;
  icon: React.ComponentType<{ className?: string }>;
  badge?: string;
  onRun: () => void;
}

interface CommandPaletteProps {
  open: boolean;
  activeTab: NavTab;
  currentSurface: SurfaceMode;
  remoteHubActive: boolean;
  recentArchives: string[];
  onClose: () => void;
  onNavigateTab: (tab: NavTab) => void;
  onToggleRemoteHub: () => void;
  onSelectSurface: (surface: SurfaceMode) => void;
  onOpenArchive: (path: string) => void;
  onCompressFiles: () => void;
  onConvertArchive: () => void;
}

export const CommandPalette: React.FC<CommandPaletteProps> = ({
  open,
  activeTab,
  currentSurface,
  remoteHubActive,
  recentArchives,
  onClose,
  onNavigateTab,
  onToggleRemoteHub,
  onSelectSurface,
  onOpenArchive,
  onCompressFiles,
  onConvertArchive,
}) => {
  const [query, setQuery] = useState("");
  const [activeIndex, setActiveIndex] = useState(0);
  const inputRef = useRef<HTMLInputElement | null>(null);
  const itemRefs = useRef<Array<HTMLButtonElement | null>>([]);

  useEffect(() => {
    if (open) {
      setQuery("");
      setActiveIndex(0);
      requestAnimationFrame(() => {
        inputRef.current?.focus();
      });
    }
  }, [open]);

  const items = useMemo<CommandItem[]>(() => {
    const list: CommandItem[] = [
      // Quick Actions
      {
        id: "action-compress",
        group: "Actions",
        label: "Compress Files…",
        subtitle: "Pack files or folders into .rzx, .zip, .7z, or .tar.zst",
        keywords: "pack zip archive create new",
        icon: FolderArchive,
        onRun: onCompressFiles,
      },
      {
        id: "action-convert",
        group: "Actions",
        label: "Convert Archive…",
        subtitle: "Re-pack an existing archive to another format",
        keywords: "transform repack rzx zip 7z rar",
        icon: ArrowLeftRight,
        onRun: onConvertArchive,
      },
      {
        id: "action-hub-toggle",
        group: "Actions",
        label: remoteHubActive ? "Remote Hub: OFF" : "Remote Hub: ON",
        subtitle: remoteHubActive
          ? "Turn off Link server & remote hub services"
          : "Turn on Link server & remote hub services",
        keywords: "remote hub phone link server start stop toggle on off",
        icon: Power,
        badge: remoteHubActive ? "Currently ON" : "Currently OFF",
        onRun: onToggleRemoteHub,
      },
      // Navigation
      {
        id: "nav-home",
        group: "Navigation",
        label: "Go to Home",
        subtitle: "Workspace overview & quick drop zone",
        keywords: "dashboard start",
        icon: Home,
        badge: activeTab === "home" ? "Active" : undefined,
        onRun: () => onNavigateTab("home"),
      },
      {
        id: "nav-archives",
        group: "Navigation",
        label: "Go to Archives",
        subtitle: "Discovered archives & entry explorer",
        keywords: "zip rzx 7z rar peek inspect",
        icon: Archive,
        badge: activeTab === "archives" ? "Active" : undefined,
        onRun: () => onNavigateTab("archives"),
      },
      {
        id: "nav-files",
        group: "Navigation",
        label: "Go to Files",
        subtitle: "Browse local folders & Windows drives",
        keywords: "explorer drives browse disk",
        icon: HardDrive,
        badge: activeTab === "files" ? "Active" : undefined,
        onRun: () => onNavigateTab("files"),
      },
      {
        id: "nav-phone-link",
        group: "Navigation",
        label: "Go to Phone Link",
        subtitle: "QR pairing, transfers, Mirror & Remote Hub",
        keywords: "android phone mobile pair qr mirror scrcpy",
        icon: Smartphone,
        badge: activeTab === "phone-link" ? "Active" : undefined,
        onRun: () => onNavigateTab("phone-link"),
      },
      {
        id: "nav-toolkit",
        group: "Navigation",
        label: "Go to Toolkit",
        subtitle: "Repair, parallel search, dedup & shredder",
        keywords: "heal reed solomon search duplicate blake3 shred",
        icon: Wrench,
        badge: activeTab === "toolkit" ? "Active" : undefined,
        onRun: () => onNavigateTab("toolkit"),
      },
      {
        id: "nav-settings",
        group: "Navigation",
        label: "Go to Settings",
        subtitle: "Theme, defaults, Explorer menu & updates",
        keywords: "preferences theme accent surface update",
        icon: Settings,
        badge: activeTab === "settings" ? "Active" : undefined,
        onRun: () => onNavigateTab("settings"),
      },
      // Surface Switcher
      {
        id: "surface-dark",
        group: "Appearance",
        label: "Surface: Dark",
        subtitle: "Crisp matte obsidian workspace",
        keywords: "theme dark obsidian night",
        icon: Moon,
        badge: currentSurface === "dark" ? "Current" : undefined,
        onRun: () => onSelectSurface("dark"),
      },
      {
        id: "surface-light",
        group: "Appearance",
        label: "Surface: Light",
        subtitle: "Warm neutral alabaster workspace",
        keywords: "theme light alabaster day bright",
        icon: Sun,
        badge: currentSurface === "light" ? "Current" : undefined,
        onRun: () => onSelectSurface("light"),
      },
      {
        id: "surface-translucent",
        group: "Appearance",
        label: "Surface: Translucent",
        subtitle: "Windows 11 Mica / Acrylic glass backdrop",
        keywords: "theme mica acrylic glass translucent blur",
        icon: Sparkles,
        badge: currentSurface === "translucent" ? "Current" : undefined,
        onRun: () => onSelectSurface("translucent"),
      },
    ];

    recentArchives.slice(0, 8).forEach((archivePath) => {
      list.push({
        id: `recent-${archivePath}`,
        group: "Recent Archives",
        label: getBaseName(archivePath),
        subtitle: getParentDir(archivePath),
        keywords: archivePath,
        icon: Archive,
        onRun: () => onOpenArchive(archivePath),
      });
    });

    return list;
  }, [
    activeTab,
    currentSurface,
    onCompressFiles,
    onConvertArchive,
    onNavigateTab,
    onOpenArchive,
    onSelectSurface,
    onToggleRemoteHub,
    recentArchives,
    remoteHubActive,
  ]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return items;
    const tokens = q.split(/\s+/).filter(Boolean);
    return items.filter((item) => {
      const hay = `${item.label} ${item.subtitle ?? ""} ${item.group} ${item.keywords ?? ""}`.toLowerCase();
      return tokens.every((tok) => hay.includes(tok));
    });
  }, [items, query]);

  useEffect(() => {
    setActiveIndex(0);
  }, [query]);

  useEffect(() => {
    if (!open) return;
    const el = itemRefs.current[activeIndex];
    el?.scrollIntoView({ block: "nearest" });
  }, [activeIndex, open]);

  if (!open) return null;

  const executeItem = (item: CommandItem) => {
    onClose();
    item.onRun();
  };

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === "Escape") {
      e.preventDefault();
      e.stopPropagation();
      onClose();
      return;
    }
    if (e.key === "ArrowDown") {
      e.preventDefault();
      setActiveIndex((prev) => (filtered.length === 0 ? 0 : (prev + 1) % filtered.length));
      return;
    }
    if (e.key === "ArrowUp") {
      e.preventDefault();
      setActiveIndex((prev) =>
        filtered.length === 0 ? 0 : (prev - 1 + filtered.length) % filtered.length
      );
      return;
    }
    if (e.key === "Enter" && filtered[activeIndex]) {
      e.preventDefault();
      executeItem(filtered[activeIndex]);
    }
  };

  // Group filtered items while preserving global keyboard index
  const grouped: Array<{ group: string; entries: Array<{ item: CommandItem; flatIndex: number }> }> = [];
  filtered.forEach((item, flatIndex) => {
    const last = grouped[grouped.length - 1];
    if (last && last.group === item.group) {
      last.entries.push({ item, flatIndex });
    } else {
      grouped.push({ group: item.group, entries: [{ item, flatIndex }] });
    }
  });

  return (
    <div
      className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[3px] flex items-start justify-center pt-[12vh] px-4 rz-fade-in"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      onKeyDown={handleKeyDown}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="Command Palette"
        className="w-full max-w-[560px] rounded-2xl bg-[#1B1D22] border border-[#2A2D36] shadow-2xl overflow-hidden rz-pop-in"
      >
        {/* Search Input */}
        <div className="px-4 py-3 border-b border-[#2A2D36] flex items-center gap-3">
          <Search className="w-4 h-4 text-[var(--accent)] shrink-0" />
          <input
            ref={inputRef}
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Type a command, switch tab, or open a recent archive…"
            className="flex-1 bg-transparent text-[13.5px] text-[#F1F3F5] placeholder:text-[#7C8494] outline-none"
          />
          <kbd className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] text-[#8B93A4]">
            Esc
          </kbd>
        </div>

        {/* Results */}
        <div className="max-h-[380px] overflow-y-auto p-2 space-y-2">
          {filtered.length === 0 ? (
            <div className="py-10 text-center text-[13px] text-[#8B93A4]">
              No matching commands for “{query}”.
            </div>
          ) : (
            grouped.map((section) => (
              <div key={section.group}>
                <div className="px-2.5 pt-1 pb-1 text-[10px] font-semibold uppercase tracking-wider text-[#7C8494]">
                  {section.group}
                </div>
                <div className="space-y-0.5">
                  {section.entries.map(({ item, flatIndex }) => {
                    const Icon = item.icon;
                    const isActive = flatIndex === activeIndex;
                    return (
                      <button
                        key={item.id}
                        ref={(el) => {
                          itemRefs.current[flatIndex] = el;
                        }}
                        type="button"
                        onMouseEnter={() => setActiveIndex(flatIndex)}
                        onClick={() => executeItem(item)}
                        className={`w-full px-3 py-2 rounded-xl flex items-center justify-between gap-3 text-left transition-colors duration-100 cursor-pointer ${
                          isActive
                            ? "bg-[var(--accent-soft)] text-[#F1F3F5]"
                            : "text-[#D1D5DB] hover:bg-white/[0.04]"
                        }`}
                      >
                        <div className="flex items-center gap-2.5 min-w-0">
                          <span
                            className={`w-7 h-7 rounded-lg flex items-center justify-center shrink-0 ${
                              isActive
                                ? "bg-[var(--accent)]/20 text-[var(--accent)]"
                                : "bg-[#151619] border border-[#2A2D36] text-[#8B93A4]"
                            }`}
                          >
                            <Icon className="w-3.5 h-3.5" />
                          </span>
                          <div className="min-w-0">
                            <div className="text-[13px] font-medium truncate">
                              {item.label}
                            </div>
                            {item.subtitle && (
                              <div className="text-[11px] text-[#8B93A4] truncate">
                                {item.subtitle}
                              </div>
                            )}
                          </div>
                        </div>
                        {item.badge && (
                          <span
                            className={`text-[10px] font-medium px-1.5 py-0.5 rounded-md border shrink-0 ${
                              isActive
                                ? "border-[var(--accent)]/40 text-[var(--accent)] bg-[var(--accent-soft)]"
                                : "border-[#2A2D36] text-[#8B93A4] bg-[#151619]"
                            }`}
                          >
                            {item.badge}
                          </span>
                        )}
                      </button>
                    );
                  })}
                </div>
              </div>
            ))
          )}
        </div>

        {/* Footer Hints */}
        <div className="px-4 py-2 border-t border-[#2A2D36] bg-[#151619]/60 flex items-center justify-between text-[10.5px] text-[#7C8494]">
          <div className="flex items-center gap-3">
            <span>
              <kbd className="font-mono px-1 rounded bg-[#1E2026] border border-[#2A2D36] text-[#9CA3AF]">
                ↑↓
              </kbd>{" "}
              Navigate
            </span>
            <span>
              <kbd className="font-mono px-1 rounded bg-[#1E2026] border border-[#2A2D36] text-[#9CA3AF]">
                Enter
              </kbd>{" "}
              Run
            </span>
          </div>
          <span className="tabular-nums">{filtered.length} command(s)</span>
        </div>
      </div>
    </div>
  );
};
