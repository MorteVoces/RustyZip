import React, { useEffect, useState } from "react";
import QRCode from "qrcode";
import {
  ArrowDownLeft,
  ArrowUpRight,
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  Eye,
  FolderOpen,
  FolderPlus,
  Globe,
  Laptop,
  Link2,
  Play,
  Plus,
  QrCode,
  Radio,
  RefreshCw,
  Send,
  SlidersHorizontal,
  Smartphone,
  Square,
  Trash2,
  Usb,
  Wifi,
  X,
} from "lucide-react";
import {
  api,
  formatBytes,
  formatFriendlyError,
  formatSpeed,
  formatTimeAgo,
  isArchivePath,
  isDocumentPath,
  pickFiles,
  pickFolder,
  RUSTYZIP_DRAG_MIME,
} from "../../api/tauri";
import { MirrorPhoneCard } from "../MirrorPhoneCard";
import { AddonsSection } from "../AddonsSection";
import { ShareLinkCard } from "../ShareLinkCard";
import { RemoteHubCard } from "../RemoteHubCard";
import type {
  ArchiveEntry,
  DiscoveredDevice,
  LinkConfig,
  LinkStatusResponse,
  RemoteArchiveItem,
  ShareStatus,
  TrustedPeer,
} from "../../types/rustyzip";

interface PhoneLinkViewProps {
  linkStatus: LinkStatusResponse | null;
  discoveredDevices: DiscoveredDevice[];
  discovering: boolean;
  showPairModal: boolean;
  phoneModePreset?: "1280x720" | "1600x900";
  onChangePhoneModePreset?: (preset: "1280x720" | "1600x900") => Promise<void> | void;
  onClosePairModal: () => void;
  onOpenPairModal: () => void;
  onRefreshStatus: () => Promise<void>;
  onDiscoverPhones: () => Promise<void>;
  onToggleServer: () => Promise<void>;
  onUpdateConfig: (next: LinkConfig) => Promise<void>;
  onRegenerateCreds: () => Promise<void>;
  onSendFilesToPeer: (peerAddr: string, secretHex: string, route: string, paths: string[]) => Promise<void>;
  onSelectPeerForInspector: (peer: TrustedPeer) => void;
  onOpenInApp?: (path: string) => void;
  shareStatus: ShareStatus | null;
  shareDraft: string[];
  onChangeShareDraft: (paths: string[]) => void;
  onShareStatusChanged: (status: ShareStatus) => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

export const PhoneLinkView: React.FC<PhoneLinkViewProps> = ({
  linkStatus,
  discoveredDevices,
  discovering,
  showPairModal,
  phoneModePreset = "1280x720",
  onChangePhoneModePreset,
  onClosePairModal,
  onOpenPairModal,
  onRefreshStatus,
  onDiscoverPhones,
  onToggleServer,
  onUpdateConfig,
  onRegenerateCreds,
  onSendFilesToPeer,
  onSelectPeerForInspector,
  onOpenInApp,
  shareStatus,
  shareDraft,
  onChangeShareDraft,
  onShareStatusChanged,
  onNotify,
}) => {
  const [qrDataUrl, setQrDataUrl] = useState<string>("");
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [dragHoverPeerId, setDragHoverPeerId] = useState<string | null>(null);
  const [showConnectionOptions, setShowConnectionOptions] = useState(false);

  // Outgoing pair form
  const [pairAddr, setPairAddr] = useState("");
  const [pairPin, setPairPin] = useState("");
  const [pairLoading, setPairLoading] = useState(false);

  // Remote Peek modal
  const [peekTarget, setPeekTarget] = useState<{ name: string; addr: string } | null>(null);
  const [remoteArchives, setRemoteArchives] = useState<RemoteArchiveItem[]>([]);
  const [selectedRemoteArchive, setSelectedRemoteArchive] = useState<RemoteArchiveItem | null>(null);
  const [remoteEntries, setRemoteEntries] = useState<ArchiveEntry[]>([]);
  const [remoteLoading, setRemoteLoading] = useState(false);

  const pairing = linkStatus?.pairingInfo;
  const config = linkStatus?.config;

  useEffect(() => {
    if (!pairing || !pairing.pin) {
      setQrDataUrl("");
      return;
    }
    const payload = JSON.stringify(pairing);
    void QRCode.toDataURL(payload, {
      width: 220,
      margin: 2,
      color: {
        dark: "#151619",
        light: "#FFFFFF",
      },
    })
      .then(setQrDataUrl)
      .catch(() => setQrDataUrl(""));
  }, [
    pairing?.pin,
    pairing?.secretHex,
    pairing?.port,
    pairing?.deviceName,
    pairing?.lanAddrs.join(","),
    pairing?.tailscaleIp,
    pairing?.p2pEnabled,
    pairing?.p2pNodeId,
    pairing?.p2pRelayUrl,
  ]);

  // Refresh briefly after startup/enable so async iroh relay URL enters the QR payload.
  useEffect(() => {
    if (!linkStatus?.running || !pairing?.p2pEnabled || pairing?.p2pRelayUrl) {
      return;
    }
    let attempts = 0;
    const timer = window.setInterval(() => {
      attempts += 1;
      void onRefreshStatus();
      if (attempts >= 6) {
        window.clearInterval(timer);
      }
    }, 2500);
    return () => window.clearInterval(timer);
  }, [linkStatus?.running, pairing?.p2pEnabled, pairing?.p2pRelayUrl, onRefreshStatus]);

  const copyText = async (key: string, text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedKey(key);
      setTimeout(() => setCopiedKey(null), 1500);
    } catch {
      onNotify("Failed to copy to clipboard", true);
    }
  };

  const handleToggleConfigFlag = async (
    field:
      | "allowLan"
      | "allowUsb"
      | "allowP2p"
      | "autoAccept"
      | "autoPackRzx"
      | "allowFullBrowse"
      | "allowRemoteDelete"
  ) => {
    if (!config) return;
    await onUpdateConfig({
      ...config,
      [field]: !config[field],
    });
  };

  const handlePickSaveFolder = async () => {
    if (!config) return;
    const chosen = await pickFolder("Select Save Folder for Received Files");
    if (!chosen) return;
    await onUpdateConfig({ ...config, saveDir: chosen });
  };

  const handleAddSharedFolder = async () => {
    if (!config) return;
    const chosen = await pickFolder("Share Folder for Phone Remote Peek");
    if (!chosen) return;
    if (config.sharedArchiveDirs.includes(chosen)) return;
    await onUpdateConfig({
      ...config,
      sharedArchiveDirs: [...config.sharedArchiveDirs, chosen],
    });
  };

  const handleRemoveSharedFolder = async (dir: string) => {
    if (!config) return;
    await onUpdateConfig({
      ...config,
      sharedArchiveDirs: config.sharedArchiveDirs.filter((d) => d !== dir),
    });
  };

  const handleManualPair = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!pairAddr.trim() || !pairPin.trim()) return;
    setPairLoading(true);
    try {
      const peer = await api.pairPhone(pairAddr.trim(), pairPin.trim(), null);
      onNotify(`Paired with ${peer.deviceName}`);
      setPairPin("");
      onClosePairModal();
      await onRefreshStatus();
    } catch (err) {
      onNotify(formatFriendlyError(err), true);
    } finally {
      setPairLoading(false);
    }
  };

  const handlePeerDrop = (peer: TrustedPeer, e: React.DragEvent) => {
    e.preventDefault();
    setDragHoverPeerId(null);
    const raw = e.dataTransfer.getData(RUSTYZIP_DRAG_MIME);
    if (!raw) return;
    try {
      const paths = JSON.parse(raw);
      if (Array.isArray(paths) && paths.length > 0) {
        const addr = `${peer.lastAddr}:${linkStatus?.port || 47821}`;
        void onSendFilesToPeer(addr, "", peer.lastRoute, paths);
      }
    } catch {
      // ignore
    }
  };

  const handlePickAndSendToPeer = async (peer: TrustedPeer) => {
    const paths = await pickFiles(true);
    if (paths.length === 0) return;
    const addr = `${peer.lastAddr}:${linkStatus?.port || 47821}`;
    await onSendFilesToPeer(addr, "", peer.lastRoute, paths);
  };

  const handlePingPeer = async (peer: TrustedPeer) => {
    const addr = `${peer.lastAddr}:${linkStatus?.port || 47821}`;
    try {
      const res = await api.pingPhone(addr, "");
      if (res.ok) {
        onNotify(
          `${res.deviceName ?? peer.deviceName} is online (${res.sharedArchiveCount ?? 0} shared archives)`
        );
      } else {
        onNotify("Phone did not respond to ping", true);
      }
    } catch (err) {
      onNotify(`Ping failed: ${formatFriendlyError(err)}`, true);
    }
  };

  const handleOpenRemotePeek = async (peer: TrustedPeer) => {
    const addr = `${peer.lastAddr}:${linkStatus?.port || 47821}`;
    setPeekTarget({ name: peer.deviceName, addr });
    setSelectedRemoteArchive(null);
    setRemoteEntries([]);
    setRemoteLoading(true);
    try {
      const list = await api.listRemoteArchives(addr, "");
      setRemoteArchives(list);
    } catch (err) {
      onNotify(`Remote Peek failed: ${formatFriendlyError(err)}`, true);
      setRemoteArchives([]);
    } finally {
      setRemoteLoading(false);
    }
  };

  const handleInspectRemoteArchive = async (item: RemoteArchiveItem) => {
    if (!peekTarget) return;
    setSelectedRemoteArchive(item);
    setRemoteLoading(true);
    try {
      const list = await api.peekRemoteArchive(peekTarget.addr, item.path, null, "");
      setRemoteEntries(list);
    } catch (err) {
      onNotify(formatFriendlyError(err), true);
    } finally {
      setRemoteLoading(false);
    }
  };

  const handlePullRemoteEntry = async (entry: ArchiveEntry) => {
    if (!peekTarget || !selectedRemoteArchive) return;
    const dest = await pickFolder(`Download "${entry.name}" to...`);
    if (!dest) return;
    try {
      const saved = await api.pullRemoteEntry(
        peekTarget.addr,
        selectedRemoteArchive.path,
        entry.path,
        dest,
        null,
        ""
      );
      onNotify(`Pulled ${entry.name} to ${saved}`);
    } catch (err) {
      onNotify(formatFriendlyError(err), true);
    }
  };

  const trustedPeers = linkStatus?.trustedPeers ?? [];
  const transfers = linkStatus?.transfers ?? [];
  const p2pActive = Boolean(linkStatus?.running && pairing?.p2pEnabled && pairing?.p2pNodeId);
  const connectionSummary = config
    ? [
        `Built-in P2P ${config.allowP2p ? "ON" : "OFF"}`,
        `Auto-Accept ${config.autoAccept ? "ON" : "OFF"}`,
        `Full PC Browse ${config.allowFullBrowse ?? true ? "ON" : "OFF"}`,
        config.allowRemoteDelete ? "Remote Delete ON" : null,
        config.sharedArchiveDirs.length > 0
          ? `${config.sharedArchiveDirs.length} shared folder${config.sharedArchiveDirs.length === 1 ? "" : "s"}`
          : null,
      ]
        .filter(Boolean)
        .join(" · ")
    : "";

  return (
    <div className="space-y-4">
      {/* Remote Hub Master Switch & Apollo/Sunshine Controls */}
      <RemoteHubCard
        linkRunning={Boolean(linkStatus?.running)}
        p2pActive={p2pActive}
        phoneModePreset={phoneModePreset}
        onChangePhoneModePreset={onChangePhoneModePreset}
        onLinkStatusChanged={onRefreshStatus}
        onNotify={onNotify}
      />

      {/* Top Row: Pair Phone Card + Connected/Trusted Phones */}
      <div className="grid grid-cols-1 xl:grid-cols-12 gap-4">
        {/* Pair Phone Card (QR + 6-digit PIN + LAN/USB Addresses) */}
        <div className="xl:col-span-5 rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 flex flex-col justify-between gap-4">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <QrCode className="w-4 h-4 text-[var(--accent)]" />
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">Pair Phone</h3>
            </div>
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => void onRegenerateCreds()}
                title="Generate new PIN & secret"
                className="p-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#9CA3AF] hover:text-white cursor-pointer"
              >
                <RefreshCw className="w-3.5 h-3.5" />
              </button>
              <button
                type="button"
                onClick={() => void onToggleServer()}
                className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold flex items-center gap-1 cursor-pointer ${
                  linkStatus?.running
                    ? "bg-emerald-500/15 text-emerald-400 border border-emerald-500/25"
                    : "bg-[#151619] text-[#9CA3AF] border border-[#2A2D36]"
                }`}
              >
                {linkStatus?.running ? (
                  <>
                    <Square className="w-3 h-3" /> Running
                  </>
                ) : (
                  <>
                    <Play className="w-3 h-3" /> Start
                  </>
                )}
              </button>
            </div>
          </div>

          <div className="flex flex-col sm:flex-row items-center gap-4">
            <div className="p-2.5 rounded-xl bg-white shrink-0 shadow-sm">
              {qrDataUrl ? (
                <img src={qrDataUrl} alt="Pairing QR" className="w-36 h-36 block" />
              ) : (
                <div className="w-36 h-36 bg-neutral-200 flex items-center justify-center text-neutral-500 text-xs">
                  Server Off
                </div>
              )}
            </div>

            <div className="flex-1 min-w-0 space-y-3 w-full">
              <div>
                <div className="text-[11px] uppercase tracking-wider text-[#8B93A4] font-semibold">
                  6-Digit Pairing PIN
                </div>
                <div className="mt-1 flex items-center gap-2">
                  <span className="text-[26px] font-bold tracking-[0.22em] text-[#F1F3F5] font-mono tabular-nums">
                    {pairing?.pin || "------"}
                  </span>
                  {pairing?.pin && (
                    <button
                      type="button"
                      onClick={() => void copyText("pin", pairing.pin)}
                      className="p-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#9CA3AF] hover:text-white cursor-pointer"
                    >
                      {copiedKey === "pin" ? (
                        <Check className="w-3.5 h-3.5 text-emerald-400" />
                      ) : (
                        <Copy className="w-3.5 h-3.5" />
                      )}
                    </button>
                  )}
                </div>
              </div>

              <div className="space-y-1.5 text-[11px]">
                <div className="text-[#8B93A4] font-medium">Local LAN / USB Addresses</div>
                <div className="flex flex-wrap gap-1.5">
                  {(pairing?.lanAddrs ?? []).map((ip) => (
                    <button
                      key={ip}
                      type="button"
                      onClick={() => void copyText(ip, `${ip}:${pairing?.port ?? 47821}`)}
                      className="px-2 py-1 rounded-md bg-[#151619] border border-[#2A2D36] text-[#D1D5DB] font-mono flex items-center gap-1 cursor-pointer hover:border-[var(--accent)]/50"
                    >
                      <Wifi className="w-3 h-3 text-[var(--accent)]" />
                      {ip}:{pairing?.port ?? 47821}
                    </button>
                  ))}
                  {pairing?.tailscaleIp && (
                    <button
                      type="button"
                      onClick={() =>
                        void copyText(
                          "tailscale",
                          `${pairing.tailscaleIp}:${pairing?.port ?? 47821}`
                        )
                      }
                      title="Copy Tailscale address"
                      className="px-2 py-1 rounded-md bg-emerald-500/12 border border-emerald-500/30 text-emerald-300 font-mono flex items-center gap-1 cursor-pointer hover:border-emerald-400/60"
                    >
                      <Globe className="w-3 h-3 text-emerald-400" />
                      {pairing.tailscaleIp}:{pairing?.port ?? 47821}
                      {copiedKey === "tailscale" && <Check className="w-3 h-3" />}
                    </button>
                  )}
                  {pairing?.usbAddr && (
                    <span className="px-2 py-1 rounded-md bg-[#151619] border border-[#2A2D36] text-[#9CA3AF] font-mono flex items-center gap-1">
                      <Usb className="w-3 h-3 text-sky-400" />
                      {pairing.usbAddr}
                    </span>
                  )}
                </div>
              </div>
            </div>
          </div>

          <div className="flex items-center justify-between gap-2 pt-2 border-t border-[#2A2D36] text-[11px] text-[#8B93A4]">
            <span>Scan QR in RustyZip Android → PC Link</span>
            <button
              type="button"
              onClick={onOpenPairModal}
              className="text-[var(--accent)] font-medium hover:underline cursor-pointer flex items-center gap-1"
            >
              <Link2 className="w-3 h-3" />
              Pair Manually
            </button>
          </div>
        </div>

        {/* Connected / Trusted Phones (Drag & Drop Targets!) */}
        <div className="xl:col-span-7 rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 flex flex-col gap-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Smartphone className="w-4 h-4 text-emerald-400" />
              <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                Connected &amp; Trusted Phones
              </h3>
              <span className="text-[11px] px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] text-[#9CA3AF] tabular-nums">
                {trustedPeers.length}
              </span>
            </div>

            <button
              type="button"
              onClick={() => void onDiscoverPhones()}
              disabled={discovering}
              className="px-3 py-1.5 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
            >
              <Radio className={`w-3.5 h-3.5 text-[var(--accent)] ${discovering ? "animate-pulse" : ""}`} />
              {discovering ? "Scanning..." : "Discover Nearby"}
            </button>
          </div>

          {trustedPeers.length === 0 ? (
            <div className="flex-1 flex flex-col items-center justify-center p-6 rounded-xl border border-dashed border-[#2F3440] text-center">
              <Smartphone className="w-8 h-8 text-[#5E6676] mb-2" />
              <p className="text-[13px] text-[#D1D5DB] font-medium">No phones paired yet</p>
              <p className="text-[11px] text-[#7C8494] mt-1 max-w-sm">
                Scan the QR code from your Android phone, or click Discover Nearby to pair over Wi-Fi LAN or USB ADB.
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              {trustedPeers.map((peer) => {
                const isHover = dragHoverPeerId === peer.deviceId;
                return (
                  <div
                    key={peer.deviceId}
                    onClick={() => onSelectPeerForInspector(peer)}
                    onDragOver={(e) => {
                      if (e.dataTransfer.types.includes(RUSTYZIP_DRAG_MIME)) {
                        e.preventDefault();
                        setDragHoverPeerId(peer.deviceId);
                      }
                    }}
                    onDragLeave={() => setDragHoverPeerId(null)}
                    onDrop={(e) => handlePeerDrop(peer, e)}
                    className={`p-3.5 rounded-xl border transition-all cursor-pointer ${
                      isHover
                        ? "bg-[var(--accent-soft)] border-[var(--accent)] ring-2 ring-[var(--accent)]/40"
                        : "bg-[#151619]/70 border-[#2A2D36] hover:border-[#3B404E]"
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div className="flex items-center gap-2.5 min-w-0">
                        <div className="w-9 h-9 rounded-lg bg-emerald-500/12 border border-emerald-500/25 flex items-center justify-center shrink-0">
                          <Smartphone className="w-4 h-4 text-emerald-400" />
                        </div>
                        <div className="min-w-0">
                          <div className="text-[13px] font-semibold text-[#F1F3F5] truncate">
                            {peer.deviceName}
                          </div>
                          <div className="text-[11px] text-[#8B93A4] font-mono truncate">
                            {peer.lastAddr} · {peer.lastRoute.toUpperCase()}
                          </div>
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void api.forgetTrustedPeer(peer.deviceId).then(onRefreshStatus);
                        }}
                        title="Unpair device"
                        className="p-1 rounded text-[#7C8494] hover:text-red-400 cursor-pointer"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </div>

                    <div className="mt-3 flex flex-wrap items-center gap-1.5">
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handlePickAndSendToPeer(peer);
                        }}
                        className="px-2.5 py-1 rounded-lg bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 text-[var(--accent)] text-[11px] font-semibold flex items-center gap-1 cursor-pointer"
                      >
                        <Send className="w-3 h-3" />
                        Send Files
                      </button>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleOpenRemotePeek(peer);
                        }}
                        className="px-2.5 py-1 rounded-lg bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[#D1D5DB] text-[11px] flex items-center gap-1 cursor-pointer"
                      >
                        <Eye className="w-3 h-3" />
                        Remote Peek
                      </button>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handlePingPeer(peer);
                        }}
                        className="px-2.5 py-1 rounded-lg bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[#9CA3AF] text-[11px] cursor-pointer"
                      >
                        Ping
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          {/* Discovered Nearby Devices */}
          {discoveredDevices.length > 0 && (
            <div className="pt-2 border-t border-[#2A2D36]">
              <div className="text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-2">
                Nearby Devices ({discoveredDevices.length})
              </div>
              <div className="flex flex-wrap gap-2">
                {discoveredDevices.map((dev) => (
                  <button
                    key={`${dev.deviceId}-${dev.addr}`}
                    type="button"
                    onClick={() => {
                      setPairAddr(`${dev.addr}:${dev.port}`);
                      onOpenPairModal();
                    }}
                    className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#242730] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-2 cursor-pointer"
                  >
                    <Laptop className="w-3.5 h-3.5 text-[var(--accent)]" />
                    <span>{dev.deviceName}</span>
                    <span className="text-[11px] text-[#7C8494] font-mono">
                      {dev.addr}:{dev.port}
                    </span>
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Send files to people without RustyZip (Tailscale Funnel) */}
      <ShareLinkCard
        status={shareStatus}
        draft={shareDraft}
        onChangeDraft={onChangeShareDraft}
        onStatusChanged={onShareStatusChanged}
        onNotify={onNotify}
      />

      {/* Mirror & Remote Control (scrcpy + Auto-USB Direct) */}
      <MirrorPhoneCard
        defaultPeerIp={
          trustedPeers[0]?.lastAddr
            ? trustedPeers[0].lastAddr.split(":")[0]
            : ""
        }
        onNotify={onNotify}
      />

      {/* Multi-Device & Remote PC Add-ons (Deskflow, Apollo/Sunshine, RustDesk) */}
      <AddonsSection compact onNotify={onNotify} />

      {/* Collapsed Connection Options Accordion (Routes, Transfer Behavior & Shared Folders) */}
      {config && (
        <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden">
          <button
            type="button"
            onClick={() => setShowConnectionOptions((v) => !v)}
            className="w-full px-4 py-3 flex items-center justify-between gap-3 hover:bg-white/[0.02] cursor-pointer text-left"
          >
            <div className="flex items-center gap-2.5 min-w-0">
              <SlidersHorizontal className="w-4 h-4 text-[#8B93A4] shrink-0" />
              <span className="text-[13px] font-semibold text-[#F1F3F5] shrink-0">
                Connection Options
              </span>
              {connectionSummary && (
                <span className="text-[11px] text-[#8B93A4] truncate">
                  {connectionSummary}
                </span>
              )}
            </div>
            {showConnectionOptions ? (
              <ChevronUp className="w-4 h-4 text-[#8B93A4] shrink-0" />
            ) : (
              <ChevronDown className="w-4 h-4 text-[#8B93A4] shrink-0" />
            )}
          </button>

          {showConnectionOptions && (
            <div className="p-4 border-t border-[#2A2D36] bg-[#151619]/40 grid grid-cols-1 lg:grid-cols-12 gap-4">
              <div className="lg:col-span-6 rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 space-y-3">
                <h3 className="text-[13px] font-semibold text-[#F1F3F5]">
                  Link Routes &amp; Transfer Behavior
                </h3>

                <div className="grid grid-cols-2 gap-2">
                  {[
                    { key: "allowLan" as const, label: "Wi-Fi LAN", icon: Wifi },
                    { key: "allowUsb" as const, label: "USB Direct", icon: Usb },
                  ].map((route) => {
                    const Icon = route.icon;
                    const active = config[route.key];
                    return (
                      <button
                        key={route.key}
                        type="button"
                        onClick={() => void handleToggleConfigFlag(route.key)}
                        className={`p-2.5 rounded-xl border text-[12px] font-medium flex items-center justify-center gap-1.5 cursor-pointer transition-all ${
                          active
                            ? "bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]"
                            : "bg-[#151619] border-[#2A2D36] text-[#8B93A4]"
                        }`}
                      >
                        <Icon className="w-3.5 h-3.5" />
                        {route.label}
                      </button>
                    );
                  })}
                </div>

                <div
                  className={`p-2.5 rounded-xl border space-y-2 transition-all ${
                    config.allowP2p
                      ? "bg-[var(--accent-soft)]/60 border-[var(--accent)]/60"
                      : "bg-[#151619] border-[#2A2D36]"
                  }`}
                >
                  <label className="flex items-center justify-between gap-3 cursor-pointer">
                    <div className="flex items-center gap-2 min-w-0">
                      <Radio
                        className={`w-3.5 h-3.5 shrink-0 ${
                          config.allowP2p ? "text-[var(--accent)]" : "text-[#8B93A4]"
                        }`}
                      />
                      <span className="text-[12px] font-medium text-[#F1F3F5] truncate">
                        Built-in P2P (Mobile Data)
                      </span>
                    </div>
                    <input
                      type="checkbox"
                      checked={config.allowP2p}
                      onChange={() => void handleToggleConfigFlag("allowP2p")}
                      className="accent-[var(--accent)] w-4 h-4 shrink-0 cursor-pointer"
                    />
                  </label>
                  <div className="flex items-center justify-between gap-2 text-[10.5px]">
                    {config.allowP2p && linkStatus?.running && pairing?.p2pNodeId ? (
                      <>
                        <span
                          className="text-emerald-300 font-mono truncate"
                          title={
                            pairing.p2pRelayUrl
                              ? `Node ${pairing.p2pNodeId} · Relay ${pairing.p2pRelayUrl}`
                              : `Node ${pairing.p2pNodeId}`
                          }
                        >
                          Built-in P2P Ready · Node {pairing.p2pNodeId.slice(0, 10)}…
                        </span>
                        <button
                          type="button"
                          onClick={() => {
                            void copyText("p2pNodeId", pairing.p2pNodeId ?? "");
                            onNotify("Copied P2P Node ID");
                          }}
                          title="Copy P2P Node ID"
                          className="px-1.5 py-0.5 rounded bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#D1D5DB] flex items-center gap-1 cursor-pointer shrink-0 font-sans"
                        >
                          {copiedKey === "p2pNodeId" ? (
                            <Check className="w-3 h-3 text-emerald-400" />
                          ) : (
                            <Copy className="w-3 h-3" />
                          )}
                          Copy ID
                        </button>
                      </>
                    ) : config.allowP2p ? (
                      <span className="text-[#9CA3AF]">
                        Enabled — start Link Server to go online over encrypted P2P.
                      </span>
                    ) : (
                      <span className="text-[#8B93A4]">
                        Off — enable for direct encrypted access on mobile data without Tailscale.
                      </span>
                    )}
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-2 pt-1">
                  <label className="flex items-center justify-between p-2.5 rounded-xl bg-[#151619] border border-[#2A2D36] cursor-pointer">
                    <span className="text-[12px] text-[#D1D5DB]">Auto-Accept</span>
                    <input
                      type="checkbox"
                      checked={config.autoAccept}
                      onChange={() => void handleToggleConfigFlag("autoAccept")}
                      className="accent-[var(--accent)] w-4 h-4"
                    />
                  </label>

                  <label className="flex items-center justify-between p-2.5 rounded-xl bg-[#151619] border border-[#2A2D36] cursor-pointer">
                    <span className="text-[12px] text-[#D1D5DB]">Auto-Pack .rzx</span>
                    <input
                      type="checkbox"
                      checked={config.autoPackRzx}
                      onChange={() => void handleToggleConfigFlag("autoPackRzx")}
                      className="accent-[var(--accent)] w-4 h-4"
                    />
                  </label>
                </div>

                <div className="space-y-2 pt-1">
                  <label className="flex items-center justify-between gap-3 p-2.5 rounded-xl bg-[#151619] border border-[#2A2D36] cursor-pointer">
                    <div className="min-w-0">
                      <div className="text-[12px] font-medium text-[#D1D5DB]">
                        Allow Full PC Browse
                      </div>
                      <div className="text-[10.5px] text-[#8B93A4]">
                        Lets paired phones browse drives and folders beyond shared dirs.
                      </div>
                    </div>
                    <input
                      type="checkbox"
                      checked={config.allowFullBrowse ?? true}
                      onChange={() => void handleToggleConfigFlag("allowFullBrowse")}
                      className="accent-[var(--accent)] w-4 h-4 shrink-0"
                    />
                  </label>

                  <label
                    className={`flex items-center justify-between gap-3 p-2.5 rounded-xl border cursor-pointer transition-colors duration-150 ${
                      config.allowRemoteDelete
                        ? "bg-amber-500/10 border-amber-500/35"
                        : "bg-[#151619] border-[#2A2D36]"
                    }`}
                  >
                    <div className="min-w-0">
                      <div className="text-[12px] font-medium text-[#D1D5DB]">
                        Allow Remote Delete from Phone
                      </div>
                      <div className="text-[10.5px] text-amber-400">
                        Warning: lets paired phones permanently delete files on this PC.
                      </div>
                    </div>
                    <input
                      type="checkbox"
                      checked={config.allowRemoteDelete ?? false}
                      onChange={() => void handleToggleConfigFlag("allowRemoteDelete")}
                      className="accent-amber-500 w-4 h-4 shrink-0"
                    />
                  </label>
                </div>

                <div>
                  <div className="text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1.5">
                    Incoming Save Folder
                  </div>
                  <div className="flex items-center gap-2">
                    <div className="flex-1 bg-[#151619] border border-[#2A2D36] rounded-xl px-3 py-1.5 text-[12px] text-[#D1D5DB] truncate">
                      {config.saveDir}
                    </div>
                    <button
                      type="button"
                      onClick={() => void handlePickSaveFolder()}
                      className="px-3 py-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] cursor-pointer"
                    >
                      Change
                    </button>
                    <button
                      type="button"
                      onClick={() => void api.openInExplorer(config.saveDir)}
                      className="p-1.5 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[#9CA3AF] hover:text-white cursor-pointer"
                    >
                      <FolderOpen className="w-4 h-4" />
                    </button>
                  </div>
                </div>
              </div>

              <div className="lg:col-span-6 rounded-xl bg-[#1E2026] border border-[#2A2D36] p-4 flex flex-col gap-3">
                <div className="flex items-center justify-between">
                  <div>
                    <h3 className="text-[13px] font-semibold text-[#F1F3F5]">
                      Remote Peek Shared Folders
                    </h3>
                    <p className="text-[11px] text-[#7C8494]">
                      Paired phones can browse &amp; pull entries from archives inside these folders.
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleAddSharedFolder()}
                    className="px-3 py-1.5 rounded-xl bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 text-[var(--accent)] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                  >
                    <FolderPlus className="w-3.5 h-3.5" />
                    Add Folder
                  </button>
                </div>

                {config.sharedArchiveDirs.length === 0 ? (
                  <div className="flex-1 flex items-center justify-center p-5 rounded-xl border border-dashed border-[#2F3440] text-[12px] text-[#7C8494]">
                    No folders shared yet. Add a folder to let your phone peek inside PC archives.
                  </div>
                ) : (
                  <div className="space-y-1.5 max-h-40 overflow-y-auto">
                    {config.sharedArchiveDirs.map((dir) => (
                      <div
                        key={dir}
                        className="px-3 py-2 rounded-xl bg-[#151619] border border-[#2A2D36] flex items-center justify-between gap-2"
                      >
                        <span className="text-[12px] text-[#D1D5DB] truncate" title={dir}>
                          {dir}
                        </span>
                        <button
                          type="button"
                          onClick={() => void handleRemoveSharedFolder(dir)}
                          className="p-1 text-[#7C8494] hover:text-red-400 cursor-pointer"
                        >
                          <X className="w-3.5 h-3.5" />
                        </button>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </div>
          )}
        </div>
      )}

      {/* Bottom Row: Live Transfer Queue & History */}
      <div className="rounded-xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden">
        <div className="px-4 py-3 border-b border-[#2A2D36] flex items-center justify-between">
          <h3 className="text-[13px] font-semibold text-[#F1F3F5]">
            Live Transfer Queue &amp; History ({transfers.length})
          </h3>
          <span className="text-[11px] text-[#7C8494]">Encrypted XChaCha20-Poly1305 + BLAKE3</span>
        </div>

        {transfers.length === 0 ? (
          <div className="p-8 text-center text-[12px] text-[#7C8494]">
            No file transfers yet. Drag files onto a paired phone card or the Phone pill in the sidebar.
          </div>
        ) : (
          <div className="divide-y divide-[#2A2D36]">
            {transfers.map((tx) => {
              const isIn = tx.direction === "incoming";
              return (
                <div key={tx.id} className="px-4 py-3 flex items-center justify-between gap-3">
                  <div className="flex items-center gap-3 min-w-0">
                    <div
                      className={`w-8 h-8 rounded-lg flex items-center justify-center shrink-0 ${
                        isIn
                          ? "bg-emerald-500/12 text-emerald-400"
                          : "bg-[var(--accent-soft)] text-[var(--accent)]"
                      }`}
                    >
                      {isIn ? (
                        <ArrowDownLeft className="w-4 h-4" />
                      ) : (
                        <ArrowUpRight className="w-4 h-4" />
                      )}
                    </div>
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="text-[13px] font-medium text-[#F1F3F5] truncate">
                          {tx.fileName}
                        </span>
                        <span className="text-[10px] px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] text-[#9CA3AF] uppercase">
                          {tx.route}
                        </span>
                      </div>
                      <div className="text-[11px] text-[#8B93A4] tabular-nums">
                        {tx.peerName} ·{" "}
                        {tx.status === "in_progress" || tx.status === "resuming"
                          ? `${formatBytes(tx.transferredBytes)} / ${formatBytes(tx.totalBytes)}`
                          : formatBytes(tx.totalBytes)}{" "}
                        · {formatSpeed(tx.speedBytesPerSec)} · {formatTimeAgo(tx.timestampMs)}
                      </div>
                      {tx.error && (
                        <div className="text-[11px] text-red-400 mt-0.5">
                          {formatFriendlyError(tx.error)}
                        </div>
                      )}
                    </div>
                  </div>

                  <div className="flex items-center gap-2 shrink-0">
                    <span
                      className={`text-[11px] font-medium px-2 py-0.5 rounded-md tabular-nums ${
                        tx.status === "completed"
                          ? "bg-emerald-500/15 text-emerald-400"
                          : tx.status === "failed"
                          ? "bg-red-500/15 text-red-400"
                          : tx.status === "resuming"
                          ? "bg-sky-500/15 text-sky-400"
                          : "bg-amber-500/15 text-amber-400"
                      }`}
                    >
                      {tx.status === "resuming"
                        ? `Resuming${tx.totalBytes > 0 ? ` ${Math.min(100, Math.round((tx.transferredBytes / tx.totalBytes) * 100))}%` : "..."}`
                        : tx.status === "in_progress" && tx.totalBytes > 0
                        ? `${Math.min(100, Math.round((tx.transferredBytes / tx.totalBytes) * 100))}%`
                        : tx.status}
                    </span>
                    {tx.savedPath && onOpenInApp && (
                      <button
                        type="button"
                        onClick={() => onOpenInApp(tx.savedPath!)}
                        title={
                          isArchivePath(tx.savedPath)
                            ? "Open archive directly inside RustyZip"
                            : isDocumentPath(tx.savedPath)
                            ? "Read document inside RustyZip"
                            : "Open folder in RustyZip Files tab"
                        }
                        className="px-2.5 py-1 rounded-lg bg-[var(--accent-soft)] hover:bg-[var(--accent)]/25 border border-[var(--accent)]/40 text-[11px] text-[var(--accent)] font-medium flex items-center gap-1 cursor-pointer"
                      >
                        <Eye className="w-3 h-3" />
                        Open in App
                      </button>
                    )}
                    {tx.savedPath && (
                      <button
                        type="button"
                        onClick={() => void api.openInExplorer(tx.savedPath!)}
                        className="px-2.5 py-1 rounded-lg bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[11px] text-[#E5E7EB] flex items-center gap-1 cursor-pointer"
                      >
                        <FolderOpen className="w-3 h-3" />
                        Open Folder
                      </button>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Pair Outgoing Modal */}
      {showPairModal && (
        <div className="fixed inset-0 z-50 bg-black/65 flex items-center justify-center p-4">
          <form
            onSubmit={handleManualPair}
            className="w-full max-w-md bg-[#1B1D22] border border-[#2A2D36] rounded-2xl overflow-hidden"
          >
            <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Plus className="w-4 h-4 text-[var(--accent)]" />
                <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                  Pair Outgoing to Phone
                </h3>
              </div>
              <button
                type="button"
                onClick={onClosePairModal}
                className="p-1 text-[#8B93A4] hover:text-white cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="p-5 space-y-3">
              <div>
                <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                  Phone IP &amp; Port (or 127.0.0.1:47821 for USB)
                </label>
                <input
                  type="text"
                  value={pairAddr}
                  onChange={(e) => setPairAddr(e.target.value)}
                  placeholder="192.168.1.42:47821"
                  className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
                />
              </div>
              <div>
                <label className="block text-[11px] font-semibold uppercase tracking-wider text-[#8B93A4] mb-1">
                  Phone 6-Digit PIN
                </label>
                <input
                  type="text"
                  value={pairPin}
                  onChange={(e) => setPairPin(e.target.value)}
                  placeholder="123456"
                  className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] font-mono text-[#F1F3F5] outline-none"
                />
              </div>
            </div>
            <div className="px-5 py-3.5 bg-[#151619]/60 border-t border-[#2A2D36] flex justify-end gap-2">
              <button
                type="button"
                onClick={onClosePairModal}
                className="px-3.5 py-1.5 rounded-xl text-[12px] text-[#9CA3AF] hover:text-white cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={pairLoading}
                className="px-4 py-1.5 rounded-xl bg-[var(--accent)] text-[#151619] text-[12px] font-semibold cursor-pointer"
              >
                {pairLoading ? "Pairing..." : "Pair Phone"}
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Remote Peek Modal */}
      {peekTarget && (
        <div className="fixed inset-0 z-50 bg-black/65 flex items-center justify-center p-4">
          <div className="w-full max-w-2xl bg-[#1B1D22] border border-[#2A2D36] rounded-2xl overflow-hidden flex flex-col max-h-[82vh]">
            <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between">
              <div>
                <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                  Remote Peek · {peekTarget.name}
                </h3>
                <p className="text-[11px] text-[#8B93A4]">
                  {selectedRemoteArchive ? selectedRemoteArchive.name : "Shared archives on phone"}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setPeekTarget(null)}
                className="p-1 text-[#8B93A4] hover:text-white cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="flex-1 overflow-y-auto p-4">
              {remoteLoading ? (
                <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                  Loading from {peekTarget.name}...
                </div>
              ) : !selectedRemoteArchive ? (
                remoteArchives.length === 0 ? (
                  <div className="p-8 text-center text-[13px] text-[#8B93A4]">
                    No shared archives exposed on this phone.
                  </div>
                ) : (
                  <div className="divide-y divide-[#2A2D36]">
                    {remoteArchives.map((item) => (
                      <div
                        key={item.path}
                        onClick={() => void handleInspectRemoteArchive(item)}
                        className="py-2.5 px-3 hover:bg-white/[0.03] rounded-lg flex items-center justify-between cursor-pointer"
                      >
                        <div>
                          <div className="text-[13px] font-medium text-[#F1F3F5]">{item.name}</div>
                          <div className="text-[11px] text-[#7C8494]">
                            {item.format} · {formatBytes(item.sizeBytes)}
                          </div>
                        </div>
                        <span className="text-[12px] text-[var(--accent)]">Peek →</span>
                      </div>
                    ))}
                  </div>
                )
              ) : (
                <div className="space-y-2">
                  <button
                    type="button"
                    onClick={() => setSelectedRemoteArchive(null)}
                    className="text-[12px] text-[var(--accent)] hover:underline cursor-pointer mb-2"
                  >
                    ← Back to shared archives
                  </button>
                  <div className="divide-y divide-[#2A2D36]">
                    {remoteEntries.map((entry) => (
                      <div
                        key={entry.path}
                        className="py-2 px-2 flex items-center justify-between gap-2"
                      >
                        <span className="text-[12px] text-[#D1D5DB] truncate">{entry.path}</span>
                        {!entry.isDir && (
                          <button
                            type="button"
                            onClick={() => void handlePullRemoteEntry(entry)}
                            className="px-2.5 py-1 rounded-lg bg-[var(--accent-soft)] text-[var(--accent)] text-[11px] font-medium shrink-0 cursor-pointer"
                          >
                            Pull File
                          </button>
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
