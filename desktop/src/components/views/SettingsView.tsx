import React, { useState } from "react";
import { Check, Laptop, MousePointerClick, Palette, Sliders, Wifi } from "lucide-react";
import type { DesktopSettings, LinkConfig } from "../../types/rustyzip";

interface SettingsViewProps {
  settings: DesktopSettings;
  linkConfig: LinkConfig | null;
  contextMenuEnabled: boolean;
  onSaveSettings: (next: DesktopSettings) => Promise<void>;
  onUpdateLinkConfig: (next: LinkConfig) => Promise<void>;
  onToggleContextMenu: (enabled: boolean) => Promise<void>;
}

const ACCENTS: Array<{
  id: DesktopSettings["accent"];
  label: string;
  swatch: string;
}> = [
  { id: "copper", label: "Rusty Copper", swatch: "#E07A5F" },
  { id: "amber", label: "Warm Amber", swatch: "#E59A45" },
  { id: "teal", label: "Steel Cyan", swatch: "#38BDF8" },
  { id: "emerald", label: "Emerald", swatch: "#34D399" },
];

export const SettingsView: React.FC<SettingsViewProps> = ({
  settings,
  linkConfig,
  contextMenuEnabled,
  onSaveSettings,
  onUpdateLinkConfig,
  onToggleContextMenu,
}) => {
  const [deviceName, setDeviceName] = useState(linkConfig?.deviceName ?? "RustyZip PC");
  const [busyMenu, setBusyMenu] = useState(false);

  const handleApplyDeviceName = async () => {
    if (!linkConfig || !deviceName.trim()) return;
    await onUpdateLinkConfig({
      ...linkConfig,
      deviceName: deviceName.trim(),
    });
  };

  return (
    <div className="max-w-3xl space-y-4">
      {/* Theme Accent */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Palette className="w-4 h-4 text-[var(--accent)]" />
          <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Theme &amp; Accent</h3>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
          {ACCENTS.map((a) => {
            const active = settings.accent === a.id;
            return (
              <button
                key={a.id}
                type="button"
                onClick={() => void onSaveSettings({ ...settings, accent: a.id })}
                className={`p-3 rounded-xl border flex items-center justify-between cursor-pointer transition-all ${
                  active
                    ? "bg-[var(--accent-soft)] border-[var(--accent)]"
                    : "bg-[#151619] border-[#2A2D36] hover:border-[#3A3F4D]"
                }`}
              >
                <span className="flex items-center gap-2 text-[12px] font-medium text-[#E5E7EB]">
                  <span
                    className="w-3.5 h-3.5 rounded-full"
                    style={{ backgroundColor: a.swatch }}
                  />
                  {a.label}
                </span>
                {active && <Check className="w-3.5 h-3.5 text-[var(--accent)]" />}
              </button>
            );
          })}
        </div>
      </div>

      {/* Compression Defaults */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Sliders className="w-4 h-4 text-[var(--accent)]" />
          <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Compression Defaults</h3>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Default Archive Format
            </label>
            <select
              value={settings.defaultFormat}
              onChange={(e) =>
                void onSaveSettings({ ...settings, defaultFormat: e.target.value })
              }
              className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
            >
              <option value="rzx">.rzx (Zstd + Dedup + Recovery)</option>
              <option value="zip">.zip (Universal Compatibility)</option>
              <option value="7z">.7z (LZMA2 High Ratio)</option>
              <option value="tar.zst">.tar.zst (Fast Streaming TAR)</option>
            </select>
          </div>

          <div>
            <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
              Default Compression Mode
            </label>
            <select
              value={settings.defaultMode}
              onChange={(e) =>
                void onSaveSettings({
                  ...settings,
                  defaultMode: Number(e.target.value),
                })
              }
              className="w-full bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
            >
              <option value={0}>Store (Zero recompression)</option>
              <option value={1}>Smart Lossless (Skip media)</option>
              <option value={2}>Balanced</option>
              <option value={3}>Max Compression</option>
            </select>
          </div>
        </div>
      </div>

      {/* Windows Explorer Right-Click Context Menu */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 flex items-center justify-between gap-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <MousePointerClick className="w-4 h-4 text-[var(--accent)]" />
            <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
              Windows Explorer Right-Click Context Menu
            </h3>
          </div>
          <p className="text-[12px] text-[#8B93A4]">
            Adds <span className="text-[#D1D5DB]">Compress with RustyZip</span>,{" "}
            <span className="text-[#D1D5DB]">Extract with RustyZip</span>, and{" "}
            <span className="text-[#D1D5DB]">Send to Phone (RustyZip)</span> to HKCU registry without requiring UAC admin prompts.
          </p>
        </div>

        <button
          type="button"
          disabled={busyMenu}
          onClick={async () => {
            setBusyMenu(true);
            try {
              await onToggleContextMenu(!contextMenuEnabled);
            } finally {
              setBusyMenu(false);
            }
          }}
          className={`px-4 py-2 rounded-xl text-[12px] font-semibold shrink-0 cursor-pointer transition-colors ${
            contextMenuEnabled
              ? "bg-emerald-500/15 text-emerald-400 border border-emerald-500/30 hover:bg-red-500/15 hover:text-red-300 hover:border-red-500/30"
              : "bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619]"
          }`}
        >
          {contextMenuEnabled ? "Installed (Click to Remove)" : "Install Context Menu"}
        </button>
      </div>

      {/* Link Server Startup */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
        <div className="flex items-center justify-between gap-4">
          <div className="flex items-center gap-2">
            <Wifi className="w-4 h-4 text-[var(--accent)]" />
            <div>
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                Auto-Start Phone Link Server on Launch
              </h3>
              <p className="text-[12px] text-[#8B93A4]">
                Keep encrypted LAN &amp; USB discovery ready whenever RustyZip opens.
              </p>
            </div>
          </div>
          <input
            type="checkbox"
            checked={settings.autoStartLink}
            onChange={(e) =>
              void onSaveSettings({
                ...settings,
                autoStartLink: e.target.checked,
              })
            }
            className="accent-[var(--accent)] w-4.5 h-4.5 cursor-pointer"
          />
        </div>

        {linkConfig && (
          <div className="pt-2 border-t border-[#2A2D36] flex items-center gap-2">
            <Laptop className="w-4 h-4 text-[#7C8494]" />
            <input
              type="text"
              value={deviceName}
              onChange={(e) => setDeviceName(e.target.value)}
              placeholder="PC Display Name"
              className="flex-1 bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
            />
            <button
              type="button"
              onClick={() => void handleApplyDeviceName()}
              className="px-3.5 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer"
            >
              Save Name
            </button>
          </div>
        )}
      </div>
    </div>
  );
};
