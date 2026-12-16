import React from "react";
import {
  Archive,
  HardDrive,
  Home,
  Settings,
  Smartphone,
  Wifi,
  Wrench,
} from "lucide-react";
import type { LinkStatusResponse, NavTab } from "../types/rustyzip";
import { RUSTYZIP_DRAG_MIME } from "../api/tauri";

interface SidebarProps {
  activeTab: NavTab;
  onSelectTab: (tab: NavTab) => void;
  linkStatus: LinkStatusResponse | null;
  phonePillRef: React.RefObject<HTMLButtonElement | null>;
  isPhoneDropHovered: boolean;
  onPhoneDropHoverChange: (hovered: boolean) => void;
  onDropPathsToPhone: (paths: string[]) => void;
}

const PRIMARY_TABS: Array<{ id: NavTab; label: string; icon: React.ComponentType<{ className?: string }> }> = [
  { id: "home", label: "Home", icon: Home },
  { id: "archives", label: "Archives", icon: Archive },
  { id: "files", label: "Files", icon: HardDrive },
  { id: "phone-link", label: "Phone Link", icon: Smartphone },
];

const SECONDARY_TABS: Array<{ id: NavTab; label: string; icon: React.ComponentType<{ className?: string }> }> = [
  { id: "toolkit", label: "Toolkit", icon: Wrench },
  { id: "settings", label: "Settings", icon: Settings },
];

export const Sidebar: React.FC<SidebarProps> = ({
  activeTab,
  onSelectTab,
  linkStatus,
  phonePillRef,
  isPhoneDropHovered,
  onPhoneDropHoverChange,
  onDropPathsToPhone,
}) => {
  const primaryPeer = linkStatus?.trustedPeers?.[0] ?? null;
  const serverRunning = linkStatus?.running ?? false;

  const handleDragOver = (e: React.DragEvent) => {
    if (e.dataTransfer.types.includes(RUSTYZIP_DRAG_MIME) || e.dataTransfer.types.includes("Files")) {
      e.preventDefault();
      e.dataTransfer.dropEffect = "copy";
      onPhoneDropHoverChange(true);
    }
  };

  const handleDragLeave = () => {
    onPhoneDropHoverChange(false);
  };

  const handleDrop = (e: React.DragEvent) => {
    e.preventDefault();
    onPhoneDropHoverChange(false);
    const raw = e.dataTransfer.getData(RUSTYZIP_DRAG_MIME);
    if (raw) {
      try {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed) && parsed.length > 0) {
          onDropPathsToPhone(parsed);
        }
      } catch {
        // Ignore invalid payload
      }
    }
  };

  const renderNavItem = (item: { id: NavTab; label: string; icon: React.ComponentType<{ className?: string }> }) => {
    const Icon = item.icon;
    const isActive = activeTab === item.id;
    const isPhone = item.id === "phone-link";

    return (
      <button
        key={item.id}
        type="button"
        onClick={() => onSelectTab(item.id)}
        className={`group w-full flex items-center justify-between px-3 py-2.5 rounded-xl text-[13px] font-medium transition-all duration-150 cursor-pointer ${
          isActive
            ? "bg-[var(--accent-soft)] text-[var(--accent)]"
            : "text-[#9CA3AF] hover:text-[#F1F3F5] hover:bg-white/[0.04]"
        }`}
      >
        <span className="flex items-center gap-2.5">
          <Icon
            className={`w-4 h-4 transition-colors ${
              isActive ? "text-[var(--accent)]" : "text-[#7C8494] group-hover:text-[#D1D5DB]"
            }`}
          />
          <span>{item.label}</span>
        </span>
        {isPhone && (
          <span
            className={`w-2 h-2 rounded-full ${
              primaryPeer
                ? "bg-emerald-400 shadow-[0_0_8px_rgba(52,211,153,0.7)]"
                : serverRunning
                ? "bg-amber-400"
                : "bg-[#4B5563]"
            }`}
          />
        )}
      </button>
    );
  };

  return (
    <aside className="w-[216px] shrink-0 bg-[#1B1D22] border-r border-[#2A2D36] flex flex-col justify-between select-none">
      <div>
        {/* Brand Header */}
        <div className="px-4 pt-5 pb-4 flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-gradient-to-br from-[#EB8B72] to-[#C25D44] flex items-center justify-center shadow-sm border border-white/10">
              <svg viewBox="0 0 24 24" className="w-4.5 h-4.5 text-[#151619]" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round">
                <rect x="4" y="3" width="16" height="18" rx="3" />
                <path d="M12 3v9" />
                <path d="M9.5 6h2.5M12 9h2.5" />
                <rect x="10" y="13" width="4" height="4" rx="1" />
              </svg>
            </div>
            <div className="flex items-center gap-1.5">
              <span className="text-[15px] font-semibold tracking-tight text-[#F1F3F5]">
                RustyZip
              </span>
              <span className="text-[10px] font-semibold px-1.5 py-0.5 rounded-md bg-[var(--accent-soft)] text-[var(--accent)] border border-[var(--accent)]/20">
                v2.0
              </span>
            </div>
          </div>
        </div>

        {/* Navigation */}
        <nav className="px-3 space-y-1">
          {PRIMARY_TABS.map(renderNavItem)}

          <div className="my-3 border-t border-[#2A2D36]" />

          {SECONDARY_TABS.map(renderNavItem)}
        </nav>
      </div>

      {/* Bottom Mini Phone Pill (Global Drop Target) */}
      <div className="p-3">
        <button
          ref={phonePillRef}
          type="button"
          onClick={() => onSelectTab("phone-link")}
          onDragOver={handleDragOver}
          onDragLeave={handleDragLeave}
          onDrop={handleDrop}
          title="Drag files here to send straight to your paired phone"
          className={`w-full text-left p-3 rounded-xl border transition-all duration-150 cursor-pointer ${
            isPhoneDropHovered
              ? "bg-[var(--accent-soft)] border-[var(--accent)] ring-2 ring-[var(--accent)]/40 scale-[1.02]"
              : "bg-[#151619]/70 border-[#2A2D36] hover:border-[#3A3F4C]"
          }`}
        >
          <div className="flex items-center justify-between gap-2 mb-1">
            <div className="flex items-center gap-2 min-w-0">
              <span
                className={`w-2 h-2 rounded-full shrink-0 ${
                  primaryPeer
                    ? "bg-emerald-400"
                    : serverRunning
                    ? "bg-amber-400"
                    : "bg-[#6B7280]"
                }`}
              />
              <span className="text-[12px] font-medium text-[#F1F3F5] truncate">
                {primaryPeer ? primaryPeer.deviceName : "Pair Phone"}
              </span>
            </div>
            <Wifi className="w-3.5 h-3.5 text-[#7C8494] shrink-0" />
          </div>
          <p className="text-[11px] text-[#8B93A4] truncate">
            {isPhoneDropHovered
              ? "Drop files to send now"
              : primaryPeer
              ? `${primaryPeer.lastRoute.toUpperCase()} · Drop files to send`
              : serverRunning
              ? `PIN ${linkStatus?.pairingInfo.pin ?? "------"} · Ready`
              : "Link server stopped"}
          </p>
        </button>
      </div>
    </aside>
  );
};
