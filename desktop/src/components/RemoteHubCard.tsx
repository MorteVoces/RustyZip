import React, { useCallback, useEffect, useState } from "react";
import { listen } from "@tauri-apps/api/event";
import {
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  Gamepad2,
  Loader2,
  Power,
  Send,
  SlidersHorizontal,
  Smartphone,
  Zap,
} from "lucide-react";
import { api, formatFriendlyError } from "../api/tauri";
import type {
  DisplayModeStatus,
  HubServiceSelection,
  RemoteHubStatus,
  TouchPrefs,
} from "../types/rustyzip";

// "off" disables scaling, "auto" lets the PC pick from the streamed resolution.
const TOUCH_SCALE_OPTIONS = ["off", "auto", "125", "150", "175", "200", "250"] as const;

function touchScaleValue(prefs: TouchPrefs): string {
  if (!prefs.scaleEnabled) return "off";
  return prefs.scalePercent > 0 ? String(prefs.scalePercent) : "auto";
}

type PhoneModePreset = "1280x720" | "1600x900";

interface RemoteHubCardProps {
  linkRunning: boolean;
  p2pActive?: boolean;
  phoneModePreset?: PhoneModePreset;
  onChangePhoneModePreset?: (preset: PhoneModePreset) => Promise<void> | void;
  onLinkStatusChanged: () => Promise<void>;
  onNotify: (msg: string, isError?: boolean) => void;
}

const PHONE_MODE_PRESETS: Array<{ id: PhoneModePreset; label: string; w: number; h: number }> = [
  { id: "1280x720", label: "1280×720", w: 1280, h: 720 },
  { id: "1600x900", label: "1600×900", w: 1600, h: 900 },
];

function presetDims(preset: PhoneModePreset): { w: number; h: number } {
  return preset === "1600x900" ? { w: 1600, h: 900 } : { w: 1280, h: 720 };
}

type SingleHubService = "link" | "tailscale" | "sunshine" | "rustdesk";

const SELECTION_STORAGE_KEY = "rustyzip.hubSelection";

const DEFAULT_SELECTION: HubServiceSelection = {
  linkServer: true,
  tailscale: true,
  sunshine: true,
  rustdesk: true,
  mirror: true,
};

function loadSelection(): HubServiceSelection {
  try {
    const raw = localStorage.getItem(SELECTION_STORAGE_KEY);
    if (!raw) return DEFAULT_SELECTION;
    const parsed = JSON.parse(raw) as Partial<HubServiceSelection>;
    return {
      linkServer: parsed.linkServer ?? true,
      tailscale: parsed.tailscale ?? true,
      sunshine: parsed.sunshine ?? true,
      rustdesk: parsed.rustdesk ?? true,
      mirror: parsed.mirror ?? true,
    };
  } catch {
    return DEFAULT_SELECTION;
  }
}

export const RemoteHubCard: React.FC<RemoteHubCardProps> = ({
  linkRunning,
  p2pActive = false,
  phoneModePreset = "1280x720",
  onChangePhoneModePreset,
  onLinkStatusChanged,
  onNotify,
}) => {
  const [status, setStatus] = useState<RemoteHubStatus | null>(null);
  const [displayStatus, setDisplayStatus] = useState<DisplayModeStatus | null>(null);
  const [selectedPreset, setSelectedPreset] = useState<PhoneModePreset>(phoneModePreset);
  const [displayBusy, setDisplayBusy] = useState(false);
  const [displayFeedback, setDisplayFeedback] = useState<{
    text: string;
    isError: boolean;
  } | null>(null);
  const [toggling, setToggling] = useState(false);
  const [busyService, setBusyService] = useState<SingleHubService | null>(null);
  const [selection, setSelection] = useState<HubServiceSelection>(loadSelection);
  const [copiedIp, setCopiedIp] = useState(false);

  // Single collapsed Options drawer (Follow Master Switch + Phone Display Mode + Stream Host Controls)
  const [showOptions, setShowOptions] = useState(false);
  const [pin, setPin] = useState("");
  const [deviceName, setDeviceName] = useState("");
  const [sunshineUser, setSunshineUser] = useState("admin");
  const [sunshinePass, setSunshinePass] = useState("");
  const [sunshineBusy, setSunshineBusy] = useState<"pin" | "gpu" | null>(null);
  const [sunshineFeedback, setSunshineFeedback] = useState<{
    text: string;
    isError: boolean;
  } | null>(null);

  const [touchPrefs, setTouchPrefs] = useState<TouchPrefs | null>(null);

  useEffect(() => {
    setSelectedPreset(phoneModePreset);
  }, [phoneModePreset]);

  useEffect(() => {
    api.getTouchPrefs().then(setTouchPrefs).catch(() => undefined);
  }, []);

  const updateTouchPrefs = async (patch: Partial<TouchPrefs>) => {
    if (!touchPrefs) return;
    const previous = touchPrefs;
    setTouchPrefs({ ...previous, ...patch });
    try {
      setTouchPrefs(await api.setTouchPrefs({ ...previous, ...patch }));
    } catch (err) {
      setTouchPrefs(previous);
      onNotify(formatFriendlyError(err), true);
    }
  };

  const refreshDisplayMode = useCallback(async () => {
    try {
      const next = await api.getDisplayMode();
      setDisplayStatus(next);
    } catch {
      // ignore unsupported display probe failure
    }
  }, []);

  const refresh = useCallback(async () => {
    try {
      const next = await api.getRemoteHubStatus();
      setStatus(next);
    } catch (e) {
      onNotify(formatFriendlyError(e), true);
    }
  }, [onNotify]);

  useEffect(() => {
    void refresh();
    void refreshDisplayMode();
  }, [refresh, refreshDisplayMode, linkRunning]);

  useEffect(() => {
    const unlistenHub = listen("hub-status-changed", () => {
      void refresh();
      void refreshDisplayMode();
    });
    const unlistenDisplay = listen<DisplayModeStatus>("display-mode-changed", (event) => {
      if (event.payload) {
        setDisplayStatus(event.payload);
      } else {
        void refreshDisplayMode();
      }
    });
    return () => {
      void unlistenHub.then((u) => u());
      void unlistenDisplay.then((u) => u());
    };
  }, [refresh, refreshDisplayMode]);

  const updateSelection = (key: keyof HubServiceSelection) => {
    setSelection((prev) => {
      const next = { ...prev, [key]: !prev[key] };
      try {
        localStorage.setItem(SELECTION_STORAGE_KEY, JSON.stringify(next));
      } catch {
        // ignore storage errors
      }
      return next;
    });
  };

  const effectiveLinkOn = status?.linkServerRunning ?? linkRunning;

  const trackedStates: boolean[] = [];
  if (selection.linkServer) trackedStates.push(effectiveLinkOn);
  if (selection.tailscale && status?.tailscaleInstalled) {
    trackedStates.push(Boolean(status.tailscaleConnected));
  }
  if (selection.sunshine && status?.sunshineInstalled) {
    trackedStates.push(Boolean(status.sunshineRunning));
  }
  if (selection.rustdesk && status?.rustdeskInstalled) {
    trackedStates.push(Boolean(status.rustdeskRunning));
  }

  const activeCount = trackedStates.filter(Boolean).length;
  const hubState: "on" | "partial" | "off" =
    trackedStates.length > 0 && activeCount === trackedStates.length
      ? "on"
      : activeCount > 0
      ? "partial"
      : "off";

  const handleToggleHub = async () => {
    // ON or Partial -> turn everything OFF cleanly; OFF -> turn everything ON
    const targetEnabled = hubState === "off";
    setToggling(true);
    try {
      const next = await api.setRemoteHubEnabled(targetEnabled, selection);
      setStatus(next);
      await onLinkStatusChanged();
      onNotify(
        targetEnabled
          ? "Remote Hub enabled for selected services."
          : "Remote Hub turned off for selected services."
      );
    } catch (e) {
      onNotify(formatFriendlyError(e), true);
      await refresh();
      await onLinkStatusChanged();
    } finally {
      setToggling(false);
    }
  };

  const handleToggleSingle = async (
    service: SingleHubService,
    currentlyRunning: boolean,
    installed: boolean
  ) => {
    if (!installed || toggling || busyService !== null) return;
    const targetEnabled = !currentlyRunning;
    setBusyService(service);
    try {
      const next = await api.toggleSingleHubService(service, targetEnabled);
      setStatus(next);
      await onLinkStatusChanged();
    } catch (e) {
      onNotify(formatFriendlyError(e), true);
      await refresh();
      await onLinkStatusChanged();
    } finally {
      setBusyService(null);
    }
  };

  const handleCopyTailscaleIp = async (e: React.MouseEvent) => {
    e.stopPropagation();
    if (!status?.tailscaleIp) return;
    try {
      await navigator.clipboard.writeText(status.tailscaleIp);
      setCopiedIp(true);
      onNotify(`Copied Tailscale IP: ${status.tailscaleIp}`);
      setTimeout(() => setCopiedIp(false), 1500);
    } catch {
      onNotify("Failed to copy Tailscale IP", true);
    }
  };

  const handleSendPin = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmedPin = pin.trim();
    if (trimmedPin.length !== 4) {
      setSunshineFeedback({
        text: "Enter the 4-digit PIN displayed in Moonlight.",
        isError: true,
      });
      return;
    }
    setSunshineBusy("pin");
    setSunshineFeedback(null);
    try {
      const msg = await api.sunshinePairPin(
        trimmedPin,
        deviceName.trim() || "Moonlight",
        sunshineUser.trim() || "admin",
        sunshinePass
      );
      setSunshineFeedback({ text: msg, isError: false });
      setPin("");
      onNotify(msg);
    } catch (err) {
      const text = formatFriendlyError(err);
      setSunshineFeedback({ text, isError: true });
      onNotify(text, true);
    } finally {
      setSunshineBusy(null);
    }
  };

  const handleOptimizeGpu = async () => {
    setSunshineBusy("gpu");
    setSunshineFeedback(null);
    try {
      const msg = await api.sunshineOptimizeGpu(
        sunshineUser.trim() || "admin",
        sunshinePass
      );
      setSunshineFeedback({ text: msg, isError: false });
      onNotify(msg);
      setTimeout(() => void refresh(), 2000);
    } catch (err) {
      const text = formatFriendlyError(err);
      setSunshineFeedback({ text, isError: true });
      onNotify(text, true);
    } finally {
      setSunshineBusy(null);
    }
  };

  const pillDot = (installed: boolean, running: boolean) =>
    running
      ? "bg-emerald-400"
      : installed
      ? "bg-amber-400"
      : "bg-[#5E6676]";

  const pillClass = (installed: boolean, running: boolean) =>
    running
      ? "bg-emerald-500/12 border-emerald-500/30 text-emerald-300 hover:border-emerald-400/60"
      : installed
      ? "bg-[#151619] border-[#2A2D36] text-[#D1D5DB] hover:border-[#3B404E]"
      : "bg-[#151619]/60 border-[#2A2D36]/70 text-[#7C8494] opacity-70 cursor-not-allowed";

  const masterButtonClass =
    hubState === "on"
      ? "bg-emerald-500/15 hover:bg-emerald-500/25 border-emerald-500/35 text-emerald-300"
      : hubState === "partial"
      ? "bg-amber-500/15 hover:bg-amber-500/25 border-amber-500/35 text-amber-300"
      : "bg-[#151619] hover:bg-[#252831] border-[#2A2D36] text-[#E5E7EB]";

  const masterLabel = toggling
    ? hubState === "off"
      ? "Starting Hub..."
      : "Stopping Hub..."
    : hubState === "on"
    ? "Remote Hub: ON"
    : hubState === "partial"
    ? "Remote Hub: Partial"
    : "Remote Hub: OFF";

  const handleTogglePhoneMode = async () => {
    if (displayBusy || !displayStatus?.supported) return;
    const targetEnabled = !displayStatus.phoneMode;
    const { w, h } = presetDims(selectedPreset);
    setDisplayBusy(true);
    setDisplayFeedback(null);
    try {
      const next = await api.setPhoneDisplayMode(targetEnabled, w, h);
      setDisplayStatus(next);
      const text = targetEnabled
        ? next.current
          ? `Phone Display Mode ON (${next.current.width}×${next.current.height} @ ${next.current.refreshHz}Hz)`
          : "Phone Display Mode ON"
        : next.current
        ? `Restored display (${next.current.width}×${next.current.height} @ ${next.current.refreshHz}Hz)`
        : "Original display resolution restored";
      setDisplayFeedback({ text, isError: false });
      onNotify(text);
    } catch (err) {
      const text = formatFriendlyError(err);
      setDisplayFeedback({ text, isError: true });
      onNotify(text, true);
    } finally {
      setDisplayBusy(false);
    }
  };

  const handleSelectPreset = async (preset: PhoneModePreset) => {
    setSelectedPreset(preset);
    try {
      await onChangePhoneModePreset?.(preset);
    } catch {
      // ignore settings save failure
    }
    if (displayStatus?.phoneMode && displayStatus.supported && !displayBusy) {
      const { w, h } = presetDims(preset);
      if (
        displayStatus.current &&
        displayStatus.current.width === w &&
        displayStatus.current.height === h
      ) {
        return;
      }
      setDisplayBusy(true);
      setDisplayFeedback(null);
      try {
        const next = await api.setPhoneDisplayMode(true, w, h);
        setDisplayStatus(next);
        const text = `Switched Phone Mode to ${w}×${h}`;
        setDisplayFeedback({ text, isError: false });
        onNotify(text);
      } catch (err) {
        const text = formatFriendlyError(err);
        setDisplayFeedback({ text, isError: true });
        onNotify(text, true);
      } finally {
        setDisplayBusy(false);
      }
    }
  };

  const hostName = status?.streamHostName ?? "Apollo";
  const tailscaleInstalled = Boolean(status?.tailscaleInstalled);
  const tailscaleConnected = Boolean(status?.tailscaleConnected);
  const sunshineInstalled = Boolean(status?.sunshineInstalled);
  const sunshineRunning = Boolean(status?.sunshineRunning);
  const rustdeskInstalled = Boolean(status?.rustdeskInstalled);
  const rustdeskRunning = Boolean(status?.rustdeskRunning);
  const phoneModeActive = Boolean(displayStatus?.phoneMode);
  const currentResLabel = displayStatus?.current
    ? `${displayStatus.current.width}×${displayStatus.current.height} @ ${displayStatus.current.refreshHz}Hz`
    : "Unavailable";
  const displayBadgeLabel = phoneModeActive
    ? `Phone Mode · ${currentResLabel}`
    : currentResLabel;

  return (
    <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden">
      {/* Single Clean Master Bar */}
      <div className="px-4 py-3 flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={toggling || busyService !== null}
            onClick={() => void handleToggleHub()}
            title={
              hubState === "off"
                ? "Turn selected Remote Hub services ON"
                : "Turn selected Remote Hub services OFF"
            }
            className={`px-3.5 py-2 rounded-xl text-[12px] font-semibold flex items-center gap-2 cursor-pointer transition-all disabled:opacity-60 border ${masterButtonClass}`}
          >
            {toggling ? (
              <Loader2 className="w-3.5 h-3.5 animate-spin" />
            ) : (
              <Power className="w-3.5 h-3.5" />
            )}
            {masterLabel}
          </button>

          {/* 4 Compact Clickable Service Status Pills */}
          <div className="flex flex-wrap items-center gap-1.5">
            <button
              type="button"
              disabled={toggling || busyService !== null}
              onClick={() => void handleToggleSingle("link", effectiveLinkOn, true)}
              title={
                effectiveLinkOn
                  ? p2pActive
                    ? "Link Server ON (LAN + Built-in P2P) — click to stop"
                    : "Click to stop Link Server"
                  : "Click to start Link Server"
              }
              className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 cursor-pointer transition-colors disabled:opacity-60 ${pillClass(
                true,
                effectiveLinkOn
              )}`}
            >
              {busyService === "link" ? (
                <Loader2 className="w-2.5 h-2.5 animate-spin" />
              ) : (
                <span className={`w-1.5 h-1.5 rounded-full ${pillDot(true, effectiveLinkOn)}`} />
              )}
              Link
            </button>

            <div
              className={`rounded-full border text-[11px] font-medium flex items-center transition-colors ${pillClass(
                tailscaleInstalled,
                tailscaleConnected
              )} ${toggling || busyService !== null ? "opacity-60" : ""}`}
            >
              <button
                type="button"
                disabled={!tailscaleInstalled || toggling || busyService !== null}
                onClick={() =>
                  void handleToggleSingle("tailscale", tailscaleConnected, tailscaleInstalled)
                }
                title={
                  tailscaleConnected && status?.tailscaleIp
                    ? `Tailscale ${status.tailscaleIp} — click to disconnect`
                    : tailscaleInstalled
                    ? "Click to connect Tailscale"
                    : "Tailscale not installed"
                }
                className={`px-2.5 py-1 flex items-center gap-1.5 ${
                  tailscaleInstalled ? "cursor-pointer" : "cursor-not-allowed"
                } ${tailscaleConnected && status?.tailscaleIp ? "pr-1.5" : ""}`}
              >
                {busyService === "tailscale" ? (
                  <Loader2 className="w-2.5 h-2.5 animate-spin" />
                ) : (
                  <span
                    className={`w-1.5 h-1.5 rounded-full ${pillDot(
                      tailscaleInstalled,
                      tailscaleConnected
                    )}`}
                  />
                )}
                Tailscale
              </button>
              {tailscaleConnected && status?.tailscaleIp && (
                <button
                  type="button"
                  onClick={(e) => void handleCopyTailscaleIp(e)}
                  title={`Copy ${status.tailscaleIp}`}
                  className="pr-2 pl-1 py-1 border-l border-emerald-500/25 hover:text-white cursor-pointer flex items-center"
                >
                  {copiedIp ? (
                    <Check className="w-3 h-3" />
                  ) : (
                    <Copy className="w-3 h-3 opacity-75" />
                  )}
                </button>
              )}
            </div>

            <button
              type="button"
              disabled={!sunshineInstalled || toggling || busyService !== null}
              onClick={() =>
                void handleToggleSingle("sunshine", sunshineRunning, sunshineInstalled)
              }
              title={
                sunshineRunning
                  ? `Click to stop ${hostName}`
                  : sunshineInstalled
                  ? `Click to start ${hostName}`
                  : `${hostName} not installed`
              }
              className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 transition-colors disabled:opacity-60 ${
                sunshineInstalled ? "cursor-pointer" : "cursor-not-allowed"
              } ${pillClass(sunshineInstalled, sunshineRunning)}`}
            >
              {busyService === "sunshine" ? (
                <Loader2 className="w-2.5 h-2.5 animate-spin" />
              ) : (
                <span
                  className={`w-1.5 h-1.5 rounded-full ${pillDot(
                    sunshineInstalled,
                    sunshineRunning
                  )}`}
                />
              )}
              {hostName}
            </button>

            <button
              type="button"
              disabled={!rustdeskInstalled || toggling || busyService !== null}
              onClick={() =>
                void handleToggleSingle("rustdesk", rustdeskRunning, rustdeskInstalled)
              }
              title={
                rustdeskRunning
                  ? "Click to stop RustDesk"
                  : rustdeskInstalled
                  ? "Click to start RustDesk"
                  : "RustDesk not installed"
              }
              className={`px-2.5 py-1 rounded-full border text-[11px] font-medium flex items-center gap-1.5 transition-colors disabled:opacity-60 ${
                rustdeskInstalled ? "cursor-pointer" : "cursor-not-allowed"
              } ${pillClass(rustdeskInstalled, rustdeskRunning)}`}
            >
              {busyService === "rustdesk" ? (
                <Loader2 className="w-2.5 h-2.5 animate-spin" />
              ) : (
                <span
                  className={`w-1.5 h-1.5 rounded-full ${pillDot(
                    rustdeskInstalled,
                    rustdeskRunning
                  )}`}
                />
              )}
              RustDesk
            </button>
          </div>
        </div>

        <div className="flex items-center gap-2">
          {phoneModeActive && (
            <span
              title={`${displayBadgeLabel} — click Options to toggle off`}
              className="px-2.5 py-1 rounded-full border border-sky-500/35 bg-sky-500/12 text-sky-300 text-[11px] font-medium flex items-center gap-1.5 tabular-nums"
            >
              <Smartphone className="w-3 h-3 shrink-0" />
              Phone Mode
            </span>
          )}
          <button
            type="button"
            onClick={() => setShowOptions((v) => !v)}
            className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
          >
            <SlidersHorizontal className="w-3.5 h-3.5 text-[#8B93A4]" />
            Options
            {showOptions ? (
              <ChevronUp className="w-3.5 h-3.5 text-[#8B93A4]" />
            ) : (
              <ChevronDown className="w-3.5 h-3.5 text-[#8B93A4]" />
            )}
          </button>
        </div>
      </div>

      {/* Collapsible Options Drawer: Follow Master Switch + Phone Display Mode + Stream Host Controls */}
      {showOptions && (
        <div className="border-t border-[#2A2D36] bg-[#151619]/65 divide-y divide-[#2A2D36]">
          {/* Follow Master Switch Checkboxes */}
          <div className="px-4 py-3 flex flex-wrap items-center gap-x-4 gap-y-2 text-[11px] text-[#9CA3AF]">
            <span className="uppercase tracking-wider font-semibold text-[#7C8494]">
              Follow Master Switch:
            </span>
            {(
              [
                { key: "linkServer", label: "Link Server" },
                { key: "tailscale", label: "Tailscale" },
                { key: "sunshine", label: hostName },
                { key: "rustdesk", label: "RustDesk" },
                { key: "mirror", label: "Stop Mirror on OFF" },
              ] as const
            ).map((item) => (
              <label
                key={item.key}
                className="flex items-center gap-1.5 cursor-pointer hover:text-[#E5E7EB]"
              >
                <input
                  type="checkbox"
                  checked={selection[item.key]}
                  onChange={() => updateSelection(item.key)}
                  className="accent-[var(--accent)] w-3.5 h-3.5 cursor-pointer"
                />
                <span>{item.label}</span>
              </label>
            ))}
          </div>

          {/* Phone Display Mode Row */}
          <div className="px-4 py-3 space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2.5">
              <div className="flex flex-wrap items-center gap-2 min-w-0">
                <Smartphone className="w-3.5 h-3.5 text-sky-400 shrink-0" />
                <span className="text-[12px] font-semibold text-[#E5E7EB]">
                  Phone Display Mode
                </span>
                <span
                  className={`px-2 py-0.5 rounded-full border text-[10.5px] font-medium tabular-nums ${
                    phoneModeActive
                      ? "bg-sky-500/12 border-sky-500/35 text-sky-300"
                      : "bg-[#1E2026] border-[#2A2D36] text-[#9CA3AF]"
                  }`}
                >
                  {displayBadgeLabel}
                </span>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <div className="flex items-center gap-1">
                  {PHONE_MODE_PRESETS.map((preset) => {
                    const active = selectedPreset === preset.id;
                    return (
                      <button
                        key={preset.id}
                        type="button"
                        disabled={displayBusy || !displayStatus?.supported}
                        onClick={() => void handleSelectPreset(preset.id)}
                        className={`px-2.5 py-1 rounded-lg border text-[11px] font-medium tabular-nums cursor-pointer transition-colors disabled:opacity-50 ${
                          active
                            ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                            : "bg-[#1E2026] border-[#2A2D36] text-[#9CA3AF] hover:border-[#3B404E] hover:text-[#E5E7EB]"
                        }`}
                      >
                        {preset.label}
                      </button>
                    );
                  })}
                </div>

                <button
                  type="button"
                  disabled={displayBusy || !displayStatus?.supported}
                  onClick={() => void handleTogglePhoneMode()}
                  className={`px-3 py-1 rounded-lg border text-[11px] font-semibold flex items-center gap-1.5 cursor-pointer transition-colors disabled:opacity-50 ${
                    phoneModeActive
                      ? "bg-sky-500/15 hover:bg-sky-500/25 border-sky-500/40 text-sky-300"
                      : "bg-[#1E2026] hover:bg-[#252831] border-[#2A2D36] text-[#E5E7EB]"
                  }`}
                >
                  {displayBusy && <Loader2 className="w-3 h-3 animate-spin" />}
                  {phoneModeActive ? "ON" : "OFF"}
                </button>
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-[#7C8494]">
              <span>
                {displayStatus?.original
                  ? `Original: ${displayStatus.original.width}×${displayStatus.original.height} @ ${displayStatus.original.refreshHz}Hz · `
                  : ""}
                Auto-restores on Remote Hub OFF, app exit, or next launch.
              </span>
            </div>

            {/* Touch Profile: applied and restored together with Phone Display Mode */}
            {touchPrefs && (
              <div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-[11px] text-[#9CA3AF]">
                <span className="uppercase tracking-wider font-semibold text-[#7C8494]">
                  Touch Profile:
                </span>
                <label className="flex items-center gap-1.5">
                  <span>Windows scale</span>
                  <select
                    value={touchScaleValue(touchPrefs)}
                    onChange={(e) => {
                      const v = e.target.value;
                      void updateTouchPrefs({
                        scaleEnabled: v !== "off",
                        scalePercent: v === "off" || v === "auto" ? 0 : Number(v),
                      });
                    }}
                    className="bg-[#1E2026] border border-[#2A2D36] rounded-lg px-1.5 py-0.5 text-[11px] text-[#E5E7EB] cursor-pointer"
                  >
                    {TOUCH_SCALE_OPTIONS.map((opt) => (
                      <option key={opt} value={opt}>
                        {opt === "off" ? "Off" : opt === "auto" ? "Auto" : `${opt}%`}
                      </option>
                    ))}
                  </select>
                </label>
                <label
                  title="Windows opens its touch keyboard when you tap a text field in the stream"
                  className="flex items-center gap-1.5 cursor-pointer hover:text-[#E5E7EB]"
                >
                  <input
                    type="checkbox"
                    checked={touchPrefs.keyboard}
                    onChange={(e) => void updateTouchPrefs({ keyboard: e.target.checked })}
                    className="accent-[var(--accent)] w-3.5 h-3.5 cursor-pointer"
                  />
                  <span>Auto touch keyboard</span>
                </label>
                <label
                  title="For Apollo Virtual Display: leave this monitor's resolution alone"
                  className="flex items-center gap-1.5 cursor-pointer hover:text-[#E5E7EB]"
                >
                  <input
                    type="checkbox"
                    checked={touchPrefs.keepResolution}
                    onChange={(e) => void updateTouchPrefs({ keepResolution: e.target.checked })}
                    className="accent-[var(--accent)] w-3.5 h-3.5 cursor-pointer"
                  />
                  <span>Keep resolution</span>
                </label>
                {displayStatus?.touch?.active && displayStatus.touch.scalePercent != null && (
                  <span className="text-sky-300 tabular-nums">
                    Active at {displayStatus.touch.scalePercent}%
                  </span>
                )}
                <span className="text-[#7C8494]">Changes apply the next time Phone Mode turns on.</span>
              </div>
            )}

            {displayFeedback && (
              <div
                className={`rounded-xl border px-3 py-1.5 text-[11.5px] ${
                  displayFeedback.isError
                    ? "bg-red-500/10 border-red-500/30 text-red-300"
                    : "bg-sky-500/10 border-sky-500/30 text-sky-300"
                }`}
              >
                {displayFeedback.text}
              </div>
            )}
          </div>

          {/* Stream Host Controls (Apollo / Sunshine) */}
          <form onSubmit={handleSendPin} className="px-4 py-3.5 space-y-3">
            <div className="flex items-center gap-2 text-[12px] font-semibold text-[#E5E7EB]">
              <Gamepad2 className="w-3.5 h-3.5 text-amber-400" />
              {hostName} Controls
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2.5">
              <div>
                <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                  Moonlight 4-Digit PIN
                </label>
                <input
                  type="text"
                  inputMode="numeric"
                  maxLength={4}
                  value={pin}
                  onChange={(e) => setPin(e.target.value.replace(/\D/g, "").slice(0, 4))}
                  placeholder="1234"
                  className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] font-mono tracking-[0.2em] text-[#F1F3F5] outline-none"
                />
              </div>

              <div>
                <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                  Device Name
                </label>
                <input
                  type="text"
                  value={deviceName}
                  onChange={(e) => setDeviceName(e.target.value)}
                  placeholder="Phone (Moonlight)"
                  className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>

              <div>
                <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                  {hostName} Username
                </label>
                <input
                  type="text"
                  value={sunshineUser}
                  onChange={(e) => setSunshineUser(e.target.value)}
                  placeholder="admin"
                  className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>

              <div>
                <label className="block text-[10px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                  {hostName} Password
                </label>
                <input
                  type="password"
                  value={sunshinePass}
                  onChange={(e) => setSunshinePass(e.target.value)}
                  placeholder="Password"
                  className="w-full bg-[#1E2026] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-1.5 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="text-[11px] text-[#7C8494]">
                Connects to <span className="font-mono text-[#9CA3AF]">https://localhost:47990</span> · Credentials stay in memory only.
              </p>
              <div className="flex items-center gap-2">
                <button
                  type="submit"
                  disabled={sunshineBusy !== null || pin.trim().length !== 4}
                  className="px-3.5 py-1.5 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-50 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                >
                  {sunshineBusy === "pin" ? (
                    <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  ) : (
                    <Send className="w-3.5 h-3.5" />
                  )}
                  Send PIN
                </button>
                <button
                  type="button"
                  disabled={sunshineBusy !== null}
                  onClick={() => void handleOptimizeGpu()}
                  className="px-3.5 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] disabled:opacity-50 border border-[#2A2D36] text-[12px] font-semibold text-amber-300 flex items-center gap-1.5 cursor-pointer"
                >
                  {sunshineBusy === "gpu" ? (
                    <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  ) : (
                    <Zap className="w-3.5 h-3.5" />
                  )}
                  1-Click Optimize GPU
                </button>
              </div>
            </div>

            {sunshineFeedback && (
              <div
                className={`rounded-xl border px-3 py-2 text-[12px] ${
                  sunshineFeedback.isError
                    ? "bg-red-500/10 border-red-500/30 text-red-300"
                    : "bg-emerald-500/10 border-emerald-500/30 text-emerald-300"
                }`}
              >
                {sunshineFeedback.text}
              </div>
            )}
          </form>
        </div>
      )}
    </div>
  );
};
