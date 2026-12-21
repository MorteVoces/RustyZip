import React, { useCallback, useEffect, useState } from "react";
import {
  ChevronDown,
  ChevronUp,
  Download,
  Keyboard,
  Link2,
  Monitor,
  MonitorSmartphone,
  Play,
  RefreshCw,
  Square,
  Usb,
  Wifi,
} from "lucide-react";
import {
  api,
  type AdbDevice,
  type MirrorOptions,
  type MirrorStatus,
} from "../api/tauri";

interface MirrorPhoneCardProps {
  defaultPeerIp?: string;
  onNotify: (msg: string, isError?: boolean) => void;
}

export const MirrorPhoneCard: React.FC<MirrorPhoneCardProps> = ({
  defaultPeerIp = "",
  onNotify,
}) => {
  const [status, setStatus] = useState<MirrorStatus | null>(null);
  const [loading, setLoading] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [selectedSerial, setSelectedSerial] = useState<string>("");
  const [showOptions, setShowOptions] = useState(false);

  const [mode, setMode] = useState<MirrorOptions["mode"]>("usb");
  const [maxSize, setMaxSize] = useState<number>(1080);
  const [maxFps, setMaxFps] = useState<number>(60);
  const [audioMode, setAudioMode] = useState<MirrorOptions["audioMode"]>("forward");
  const [turnScreenOff, setTurnScreenOff] = useState(false);
  const [stayAwake, setStayAwake] = useState(true);
  const [alwaysOnTop, setAlwaysOnTop] = useState(false);
  const [virtualResolution, setVirtualResolution] = useState("1920x1080");
  const [startApp, setStartApp] = useState("");
  const [targetIp, setTargetIp] = useState(defaultPeerIp);

  // Android 11+ wireless ADB pairing
  const [pairAddr, setPairAddr] = useState("");
  const [pairCode, setPairCode] = useState("");
  const [connectAddr, setConnectAddr] = useState("");

  useEffect(() => {
    if (!targetIp && defaultPeerIp) {
      setTargetIp(defaultPeerIp);
    }
  }, [defaultPeerIp, targetIp]);

  const refreshStatus = useCallback(async () => {
    setLoading(true);
    try {
      const next = await api.getMirrorStatus();
      setStatus(next);
      setSelectedSerial((prev) => {
        if (prev && next.devices.some((d) => d.serial === prev)) return prev;
        const ready = next.devices.find((d) => d.state === "device");
        return ready?.serial ?? next.devices[0]?.serial ?? "";
      });
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setLoading(false);
    }
  }, [onNotify]);

  useEffect(() => {
    void refreshStatus();
  }, [refreshStatus]);

  const handleDownload = async () => {
    setDownloading(true);
    try {
      const next = await api.downloadScrcpy();
      setStatus(next);
      onNotify(
        `scrcpy ${next.version ? `v${next.version} ` : ""}installed and extracted via RustyZip Core!`
      );
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setDownloading(false);
    }
  };

  const handleStart = async (overrideMode?: MirrorOptions["mode"]) => {
    const activeMode = overrideMode ?? mode;
    setBusy(true);
    try {
      const selectedDev = status?.devices.find((d) => d.serial === selectedSerial);
      const msg = await api.startMirror({
        serial: selectedSerial || null,
        mode: activeMode,
        targetIp: activeMode === "wireless_ip" ? targetIp.trim() : null,
        maxSize,
        maxFps,
        turnScreenOff,
        stayAwake,
        audioMode,
        alwaysOnTop,
        virtualResolution: activeMode === "virtual_display" ? virtualResolution : null,
        startApp: activeMode === "virtual_display" && startApp.trim() ? startApp.trim() : null,
        windowTitle: selectedDev
          ? `RustyZip — ${selectedDev.model}`
          : "RustyZip — Phone Mirror",
      });
      onNotify(
        activeMode === "wireless_auto"
          ? "Switching to Wireless (--tcpip)... You can unplug USB once mirrored!"
          : msg
      );
      window.setTimeout(() => void refreshStatus(), 700);
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setBusy(false);
    }
  };

  const handleStop = async () => {
    setBusy(true);
    try {
      await api.stopMirror();
      onNotify("Phone mirror stopped");
      await refreshStatus();
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setBusy(false);
    }
  };

  const handleEnableUsbDirect = async () => {
    setBusy(true);
    try {
      const msg = await api.enableUsbDirectLink(selectedSerial || null);
      onNotify(msg);
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setBusy(false);
    }
  };

  const handleAdbPair = async () => {
    if (!pairAddr.trim() || !pairCode.trim()) return;
    setBusy(true);
    try {
      const msg = await api.adbPairWireless(pairAddr, pairCode);
      onNotify(msg || "Wireless debugging paired!");
      setPairCode("");
      await refreshStatus();
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setBusy(false);
    }
  };

  const handleAdbConnect = async () => {
    if (!connectAddr.trim()) return;
    setBusy(true);
    try {
      const msg = await api.adbConnectWireless(connectAddr);
      onNotify(msg || "Connected wirelessly!");
      await refreshStatus();
    } catch (e) {
      onNotify(e instanceof Error ? e.message : String(e), true);
    } finally {
      setBusy(false);
    }
  };

  const readyDevices: AdbDevice[] = (status?.devices ?? []).filter(
    (d) => d.state === "device"
  );

  return (
    <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <MonitorSmartphone className="w-4 h-4 text-[var(--accent)]" />
          <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
            Mirror &amp; Remote Control
          </h3>
          {status?.installed ? (
            <span className="text-[11px] px-2 py-0.5 rounded-full bg-emerald-500/15 border border-emerald-500/30 text-emerald-300 font-mono">
              scrcpy {status.version ? `v${status.version}` : "ready"}
            </span>
          ) : (
            <span className="text-[11px] px-2 py-0.5 rounded-full bg-[#151619] border border-[#2A2D36] text-[#9CA3AF]">
              scrcpy not installed
            </span>
          )}
          {status?.running && (
            <span className="text-[11px] px-2 py-0.5 rounded-full bg-[var(--accent-soft)] border border-[var(--accent)]/40 text-[var(--accent)] font-medium">
              Live
            </span>
          )}
        </div>

        <button
          type="button"
          onClick={() => void refreshStatus()}
          disabled={loading}
          className="px-2.5 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? "animate-spin" : ""}`} />
          Refresh ADB
        </button>
      </div>

      {/* Not installed -> 1-click Auto-Download */}
      {!status?.installed ? (
        <div className="rounded-xl bg-[#151619] border border-dashed border-[#2F3440] p-4 flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-0.5">
            <div className="text-[13px] font-medium text-[#F1F3F5]">
              Control your Android screen at 60–120 FPS (USB &amp; Wi-Fi)
            </div>
            <div className="text-[11px] text-[#8B93A4]">
              Downloads official <span className="text-[#D1D5DB]">Genymobile/scrcpy</span>{" "}
              (Apache 2.0, ~15 MB) and extracts automatically with RustyZip Rust Core. Keeps
              the main installer tiny.
            </div>
          </div>
          <button
            type="button"
            disabled={downloading}
            onClick={() => void handleDownload()}
            className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-60 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer shrink-0"
          >
            <Download className={`w-3.5 h-3.5 ${downloading ? "animate-bounce" : ""}`} />
            {downloading ? "Downloading & Extracting..." : "Download scrcpy"}
          </button>
        </div>
      ) : (
        <>
          {/* Detected ADB Devices */}
          <div className="flex flex-wrap items-center gap-2">
            {status.devices.length === 0 ? (
              <div className="text-[12px] text-[#8B93A4] bg-[#151619] border border-[#2A2D36] rounded-lg px-3 py-1.5">
                No USB/Wireless ADB device detected. Plug in USB with{" "}
                <span className="text-[#D1D5DB]">USB Debugging</span> enabled, or use{" "}
                <span className="text-[#D1D5DB]">Options ▾</span> for Wireless Debugging.
              </div>
            ) : (
              status.devices.map((dev) => {
                const selected = dev.serial === selectedSerial;
                const isReady = dev.state === "device";
                return (
                  <button
                    key={dev.serial}
                    type="button"
                    onClick={() => setSelectedSerial(dev.serial)}
                    className={`px-3 py-1.5 rounded-lg border text-[12px] flex items-center gap-1.5 cursor-pointer transition-colors ${
                      selected
                        ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[#F1F3F5]"
                        : "bg-[#151619] border-[#2A2D36] text-[#B5BCCB] hover:border-[#3A3F4D]"
                    }`}
                  >
                    {dev.transport === "wireless" ? (
                      <Wifi className="w-3.5 h-3.5 text-[var(--accent)]" />
                    ) : (
                      <Usb className="w-3.5 h-3.5 text-sky-400" />
                    )}
                    <span className="font-medium">{dev.model}</span>
                    {!isReady && (
                      <span className="text-[10px] px-1.5 py-0.5 rounded bg-amber-500/20 text-amber-300">
                        {dev.state}
                      </span>
                    )}
                  </button>
                );
              })
            )}
          </div>

          {/* Mode Pills */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
            {[
              { id: "usb" as const, label: "Mirror (USB)", icon: MonitorSmartphone },
              { id: "wireless_auto" as const, label: "Auto Wi-Fi", icon: Wifi },
              { id: "virtual_display" as const, label: "Virtual Display", icon: Monitor },
              { id: "hid_only" as const, label: "KB / Mouse Only", icon: Keyboard },
            ].map((item) => {
              const Icon = item.icon;
              const active = mode === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setMode(item.id)}
                  className={`px-3 py-2 rounded-xl border text-[12px] font-medium flex items-center justify-center gap-1.5 cursor-pointer transition-all ${
                    active
                      ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                      : "bg-[#151619] border-[#2A2D36] text-[#9CA3AF] hover:text-[#E5E7EB]"
                  }`}
                >
                  <Icon className="w-3.5 h-3.5" />
                  {item.label}
                </button>
              );
            })}
          </div>

          {/* Primary Actions + Collapsible Options */}
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-2">
              {status.running ? (
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void handleStop()}
                  className="px-4 py-2 rounded-xl bg-red-500/15 hover:bg-red-500/25 border border-red-500/40 text-red-300 text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                >
                  <Square className="w-3.5 h-3.5 fill-current" />
                  Stop Mirror
                </button>
              ) : (
                <button
                  type="button"
                  disabled={busy || (readyDevices.length === 0 && mode !== "wireless_ip")}
                  onClick={() => void handleStart()}
                  className="px-4 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] disabled:opacity-50 text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                >
                  <Play className="w-3.5 h-3.5 fill-current" />
                  {mode === "hid_only"
                    ? "Start KB / Mouse"
                    : mode === "virtual_display"
                      ? "Open Virtual Display"
                      : "Start Mirror & Remote"}
                </button>
              )}

              <button
                type="button"
                disabled={busy || readyDevices.length === 0}
                onClick={() => void handleEnableUsbDirect()}
                title="Runs adb reverse tcp:47823 tcp:47821 for ultra-fast USB file transfer"
                className="px-3 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] disabled:opacity-50 border border-[#2A2D36] text-[12px] text-[#D1D5DB] flex items-center gap-1.5 cursor-pointer"
              >
                <Usb className="w-3.5 h-3.5 text-sky-400" />
                Enable USB Direct
              </button>
            </div>

            <button
              type="button"
              onClick={() => setShowOptions((v) => !v)}
              className="px-2.5 py-1.5 rounded-lg text-[12px] text-[#9CA3AF] hover:text-[#F1F3F5] flex items-center gap-1 cursor-pointer"
            >
              Options
              {showOptions ? (
                <ChevronUp className="w-3.5 h-3.5" />
              ) : (
                <ChevronDown className="w-3.5 h-3.5" />
              )}
            </button>
          </div>

          {/* Collapsible Advanced Options */}
          {showOptions && (
            <div className="pt-3 border-t border-[#2A2D36] space-y-3">
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                <label className="block space-y-1">
                  <span className="text-[11px] text-[#8B93A4]">Max Resolution</span>
                  <select
                    value={maxSize}
                    onChange={(e) => setMaxSize(Number(e.target.value))}
                    className="w-full bg-[#151619] border border-[#2A2D36] rounded-lg px-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                  >
                    <option value={0}>Native (Best)</option>
                    <option value={1440}>1440p</option>
                    <option value={1080}>1080p (Balanced)</option>
                    <option value={720}>720p (Low Latency)</option>
                  </select>
                </label>

                <label className="block space-y-1">
                  <span className="text-[11px] text-[#8B93A4]">Max FPS</span>
                  <select
                    value={maxFps}
                    onChange={(e) => setMaxFps(Number(e.target.value))}
                    className="w-full bg-[#151619] border border-[#2A2D36] rounded-lg px-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                  >
                    <option value={120}>120 FPS</option>
                    <option value={60}>60 FPS</option>
                    <option value={30}>30 FPS</option>
                  </select>
                </label>

                <label className="block space-y-1">
                  <span className="text-[11px] text-[#8B93A4]">Audio</span>
                  <select
                    value={audioMode}
                    onChange={(e) =>
                      setAudioMode(e.target.value as MirrorOptions["audioMode"])
                    }
                    className="w-full bg-[#151619] border border-[#2A2D36] rounded-lg px-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                  >
                    <option value="forward">Forward to PC</option>
                    <option value="duplicate">Duplicate (PC + Phone, A13+)</option>
                    <option value="off">Off (Mute)</option>
                  </select>
                </label>
              </div>

              <div className="flex flex-wrap gap-4 text-[12px] text-[#D1D5DB]">
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={turnScreenOff}
                    onChange={(e) => setTurnScreenOff(e.target.checked)}
                    className="accent-[var(--accent)]"
                  />
                  Turn phone screen off (-S)
                </label>
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={stayAwake}
                    onChange={(e) => setStayAwake(e.target.checked)}
                    className="accent-[var(--accent)]"
                  />
                  Stay awake (-w)
                </label>
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={alwaysOnTop}
                    onChange={(e) => setAlwaysOnTop(e.target.checked)}
                    className="accent-[var(--accent)]"
                  />
                  Always on top
                </label>
              </div>

              {mode === "virtual_display" && (
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                  <input
                    type="text"
                    value={virtualResolution}
                    onChange={(e) => setVirtualResolution(e.target.value)}
                    placeholder="Resolution (e.g. 1920x1080)"
                    className="bg-[#151619] border border-[#2A2D36] rounded-lg px-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                  />
                  <input
                    type="text"
                    value={startApp}
                    onChange={(e) => setStartApp(e.target.value)}
                    placeholder="Optional app package (e.g. com.whatsapp)"
                    className="bg-[#151619] border border-[#2A2D36] rounded-lg px-2.5 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                  />
                </div>
              )}

              {/* Wireless IP Reconnect (+IP) & Android 11+ Wireless Pair */}
              <div className="grid grid-cols-1 lg:grid-cols-2 gap-2.5 pt-2 border-t border-[#2A2D36]">
                <div className="space-y-1.5">
                  <div className="text-[11px] font-medium text-[#8B93A4]">
                    Reconnect Wireless IP (--tcpip=+IP)
                  </div>
                  <div className="flex gap-1.5">
                    <input
                      type="text"
                      value={targetIp}
                      onChange={(e) => setTargetIp(e.target.value)}
                      placeholder="192.168.1.74:5555"
                      className="flex-1 bg-[#151619] border border-[#2A2D36] rounded-lg px-2.5 py-1.5 text-[12px] text-[#F1F3F5] font-mono outline-none"
                    />
                    <button
                      type="button"
                      disabled={busy || !targetIp.trim()}
                      onClick={() => void handleStart("wireless_ip")}
                      className="px-3 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[var(--accent)] cursor-pointer disabled:opacity-50"
                    >
                      Connect
                    </button>
                  </div>
                </div>

                <div className="space-y-1.5">
                  <div className="text-[11px] font-medium text-[#8B93A4] flex items-center gap-1">
                    <Link2 className="w-3 h-3" />
                    Android 11+ Wireless Debugging (No Cable)
                  </div>
                  <div className="flex gap-1.5">
                    <input
                      type="text"
                      value={pairAddr}
                      onChange={(e) => setPairAddr(e.target.value)}
                      placeholder="Pair IP:port"
                      className="flex-1 min-w-0 bg-[#151619] border border-[#2A2D36] rounded-lg px-2 py-1.5 text-[12px] text-[#F1F3F5] font-mono outline-none"
                    />
                    <input
                      type="text"
                      value={pairCode}
                      onChange={(e) => setPairCode(e.target.value)}
                      placeholder="Code"
                      className="w-20 bg-[#151619] border border-[#2A2D36] rounded-lg px-2 py-1.5 text-[12px] text-[#F1F3F5] font-mono outline-none"
                    />
                    <button
                      type="button"
                      disabled={busy || !pairAddr.trim() || !pairCode.trim()}
                      onClick={() => void handleAdbPair()}
                      className="px-2.5 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] cursor-pointer disabled:opacity-50"
                    >
                      Pair
                    </button>
                  </div>
                  <div className="flex gap-1.5">
                    <input
                      type="text"
                      value={connectAddr}
                      onChange={(e) => setConnectAddr(e.target.value)}
                      placeholder="Connect IP:port (after pair)"
                      className="flex-1 bg-[#151619] border border-[#2A2D36] rounded-lg px-2 py-1.5 text-[12px] text-[#F1F3F5] font-mono outline-none"
                    />
                    <button
                      type="button"
                      disabled={busy || !connectAddr.trim()}
                      onClick={() => void handleAdbConnect()}
                      className="px-2.5 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] cursor-pointer disabled:opacity-50"
                    >
                      ADB Connect
                    </button>
                  </div>
                </div>
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
};
