package com.rustyzip.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

enum class LinkRouteMode(val id: String, val wireRoute: String) {
    AUTO("auto", "lan"),
    WIFI_LAN("lan", "lan"),
    USB("usb", "usb"),
    REMOTE_P2P("p2p", "p2p");

    companion object {
        fun fromId(id: String?): LinkRouteMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }
}

data class NetworkState(
    val hasInternet: Boolean = true,
    val onWifi: Boolean = true,
    val onCellular: Boolean = false,
    val hasVpn: Boolean = false
)

data class PairedPc(
    val deviceId: String,
    val deviceName: String,
    val lastAddr: String,
    val usbAddr: String = "127.0.0.1:47823",
    val lastRoute: String = "lan",
    val secretHex: String,
    val pairedAtMs: Long = System.currentTimeMillis(),
    val tailscaleAddr: String = "",
    val lanAddrs: List<String> = emptyList(),
    val p2pNodeId: String = "",
    val p2pRelayUrl: String = ""
)

data class RouteCandidate(
    val addr: String,
    val route: String,
    val timeoutMs: Int,
    val priority: Int
)

data class VerifiedRouteResult(
    val addr: String,
    val route: String,
    val ping: LinkPingResult,
    val rediscoveredLan: String? = null
)

data class DiscoveredPc(
    val deviceId: String,
    val deviceName: String,
    val addr: String,
    val port: Int,
    val route: String
)

data class PcLinkSettings(
    val routeMode: LinkRouteMode = LinkRouteMode.AUTO,
    val allowLan: Boolean = true,
    val allowUsb: Boolean = true,
    val allowP2p: Boolean = false,
    val autoPackRzx: Boolean = true,
    val autoAcceptFromPc: Boolean = true,
    val saveDir: String = "",
    val autoBackupDirs: List<String> = emptyList(),
    val receiveServerEnabled: Boolean = true
)

data class RemoteArchive(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val format: String,
    val modifiedMs: Long
)

data class LinkTransferItem(
    val id: String,
    val direction: String,
    val peerName: String,
    val fileName: String,
    val savedPath: String? = null,
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: String = "done",
    val route: String = "lan",
    val timestampMs: Long = 0L,
    val error: String? = null
)

data class PairingQrPayload(
    val version: Int = 1,
    val deviceId: String,
    val deviceName: String,
    val lanAddrs: List<String>,
    val usbAddr: String,
    val port: Int,
    val pin: String,
    val secretHex: String,
    val p2pEnabled: Boolean = false,
    val tailscaleIp: String = "",
    val p2pNodeId: String = "",
    val p2pRelayUrl: String = ""
)

data class LinkPairResult(
    val ok: Boolean,
    val peer: PairedPc? = null,
    val secretHex: String? = null,
    val error: String? = null
)

data class LinkPingResult(
    val ok: Boolean,
    val deviceName: String = "",
    val deviceId: String = "",
    val version: Int = 1,
    val sharedArchiveCount: Int = 0,
    val error: String? = null,
    val activeRoute: String = "",
    val activeAddr: String = "",
    val latencyMs: Long = -1L,
    val friendlyReason: String? = null
)

data class LinkSendResult(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val transfers: List<LinkTransferItem> = emptyList(),
    val error: String? = null
)

data class LinkRemoteArchivesResult(
    val ok: Boolean,
    val archives: List<RemoteArchive> = emptyList(),
    val error: String? = null
)

data class LinkPeekResult(
    val ok: Boolean,
    val entries: List<ArchiveEntry> = emptyList(),
    val error: String? = null
)

data class LinkPullResult(
    val ok: Boolean,
    val savedPath: String? = null,
    val error: String? = null
)

data class LinkServerStatusResult(
    val ok: Boolean,
    val running: Boolean = false,
    val port: Int = 47821,
    val pairingInfo: PairingQrPayload? = null,
    val trustedPeers: List<PairedPc> = emptyList(),
    val transfers: List<LinkTransferItem> = emptyList(),
    val error: String? = null
)

data class RemoteDriveItem(
    val name: String,
    val path: String,
    val kind: String // "drive" | "shortcut"
)

data class RemoteFsEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val isArchive: Boolean
)

data class LinkRemoteDrivesResult(
    val ok: Boolean,
    val drives: List<RemoteDriveItem> = emptyList(),
    val error: String? = null
)

data class LinkRemoteDirResult(
    val ok: Boolean,
    val entries: List<RemoteFsEntry> = emptyList(),
    val error: String? = null
)

data class LinkDownloadResult(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val savedPath: String? = null,
    val error: String? = null
)

data class LinkRemoteFsOpResult(
    val ok: Boolean,
    val resultPath: String? = null,
    val message: String? = null,
    val error: String? = null
)

object PcLinkManager {
    const val DEFAULT_PORT = 47821
    const val DEFAULT_USB_PORT = 47823
    const val DEFAULT_USB_ADDR = "127.0.0.1:$DEFAULT_USB_PORT"

    private const val PREFS_NAME = "rustyzip_pc_link_prefs"
    private const val KEY_PAIRED_PCS = "paired_pcs_json"
    private const val KEY_ACTIVE_PC_ID = "active_pc_id"
    private const val KEY_SETTINGS = "pc_link_settings_json"
    private const val KEY_DEVICE_ID = "phone_device_id"
    private const val KEY_TRANSFER_HISTORY = "transfer_history_json"
    private const val MAX_HISTORY = 50
    private const val MAX_LAN_ADDRS = 8
    private const val USB_PROBE_TIMEOUT_MS = 250
    private const val LAN_PROBE_TIMEOUT_MS = 450
    private const val TAILSCALE_PROBE_TIMEOUT_MS = 1200
    private const val LAN_REDISCOVER_TIMEOUT_MS = 600L

    private val EXECUTABLE_OR_SCRIPT_EXTENSIONS = setOf(
        "exe", "bat", "cmd", "ps1", "msi", "vbs", "scr", "com"
    )

    /**
     * Returns true when [path] points to a Windows executable or script extension so the UI can
     * show a quick confirmation dialog before launching it on the remote PC.
     */
    fun isExecutableOrScriptPath(path: String): Boolean {
        val base = path.trim().substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.lastIndex) return false
        val ext = base.substring(dot + 1).lowercase(java.util.Locale.ROOT)
        return ext in EXECUTABLE_OR_SCRIPT_EXTENSIONS
    }

    /**
     * Formats an `iroh` P2P peer address (`p2p://<nodeId>` or `p2p://<nodeId>?relay=<urlEncoded>`).
     * Returns `""` if [nodeId] is blank.
     */
    fun formatP2pAddr(nodeId: String, relayUrl: String = ""): String {
        val id = nodeId.trim()
        if (id.isEmpty()) return ""
        val relay = relayUrl.trim()
        return if (relay.isEmpty()) {
            "p2p://$id"
        } else {
            "p2p://$id?relay=${URLEncoder.encode(relay, "UTF-8")}"
        }
    }

    /**
     * Returns true if [addr] uses the built-in `p2p://` QUIC transport scheme.
     */
    fun isP2pAddr(addr: String): Boolean {
        return addr.trim().startsWith("p2p://", ignoreCase = true)
    }

    /**
     * Inspects Android's current network transports and internet capability so routing
     * skips irrelevant interfaces in 0ms and emits accurate offline diagnostics.
     */
    fun currentNetworkState(context: Context): NetworkState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkState(hasInternet = false, onWifi = false, onCellular = false, hasVpn = false)
        val activeNetwork = cm.activeNetwork
        val activeCaps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        var hasInternet = false
        var onWifi = false
        var onCellular = false
        var hasVpn = false

        val networksToCheck = buildList {
            if (activeNetwork != null) add(activeNetwork)
            runCatching {
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach { n ->
                    if (n != activeNetwork) add(n)
                }
            }
        }
        for (network in networksToCheck) {
            val caps = if (network == activeNetwork) activeCaps else cm.getNetworkCapabilities(network)
            if (caps == null) continue
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                hasInternet = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) {
                onWifi = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                onCellular = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                hasVpn = true
            }
        }
        return NetworkState(
            hasInternet = hasInternet,
            onWifi = onWifi,
            onCellular = onCellular,
            hasVpn = hasVpn
        )
    }

    /**
     * Pure-Kotlin JSON parser for QR Pairing payload from Windows Desktop (`PairingInfo`).
     * Works identically on Android runtime and JVM unit tests without Robolectric.
     */
    fun parsePairingQrJson(raw: String): PairingQrPayload? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val map = SimpleJsonParser(trimmed).parseObjectOrNull() ?: return null

        val deviceId = (map["deviceId"] as? String)?.trim().orEmpty()
        val deviceName = (map["deviceName"] as? String)?.trim().orEmpty()
        val port = (map["port"] as? Number)?.toInt() ?: DEFAULT_PORT
        val pin = (map["pin"] as? String)?.trim().orEmpty()
        val secretHex = (map["secretHex"] as? String)?.trim().orEmpty()
        val rawUsbAddr = (map["usbAddr"] as? String)?.trim().orEmpty()
        val usbAddr = normalizeUsbAddr(rawUsbAddr) ?: DEFAULT_USB_ADDR
        val p2pEnabled = (map["p2pEnabled"] as? Boolean) ?: false
        val version = (map["version"] as? Number)?.toInt() ?: 1
        val tailscaleIp = (map["tailscaleIp"] as? String)?.trim().orEmpty()
        val p2pNodeId = (map["p2pNodeId"] as? String)?.trim().orEmpty()
        val p2pRelayUrl = (map["p2pRelayUrl"] as? String)?.trim().orEmpty()

        val rawLanAddrs = map["lanAddrs"] as? List<*>
        val lanAddrs = rawLanAddrs
            ?.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
            ?: emptyList()

        if (deviceId.isEmpty() && deviceName.isEmpty()) return null
        if (pin.isEmpty() && secretHex.isEmpty()) return null
        if (port !in 1..65535) return null

        return PairingQrPayload(
            version = version,
            deviceId = deviceId.ifEmpty { deviceName },
            deviceName = deviceName.ifEmpty { deviceId },
            lanAddrs = lanAddrs,
            usbAddr = usbAddr,
            port = port,
            pin = pin,
            secretHex = secretHex,
            p2pEnabled = p2pEnabled,
            tailscaleIp = tailscaleIp,
            p2pNodeId = p2pNodeId,
            p2pRelayUrl = p2pRelayUrl
        )
    }

    /**
     * Returns true if [hostOrAddr] points at the local device loopback (`127.x.y.z`, `localhost`, `::1`).
     */
    fun isLoopbackAddr(hostOrAddr: String): Boolean {
        val trimmed = hostOrAddr.trim()
        if (trimmed.isEmpty() || isP2pAddr(trimmed)) return false
        val host = if (trimmed.startsWith("[")) {
            trimmed.substringAfter('[').substringBefore(']')
        } else {
            trimmed.substringBefore(':')
        }.trim().lowercase()
        return host.startsWith("127.") || host == "localhost" || host == "::1" || host == "0.0.0.0"
    }

    private fun portOfAddr(addr: String): Int? {
        val colonIdx = addr.lastIndexOf(':')
        if (colonIdx <= 0 || colonIdx == addr.length - 1) return null
        return addr.substring(colonIdx + 1).trim().toIntOrNull()?.takeIf { it in 1..65535 }
    }

    /**
     * Normalizes a USB ADB reverse address so legacy `127.0.0.1:47821` (which collides with the
     * phone's own receiver server!) is automatically upgraded to `127.0.0.1:47823`.
     * Returns `null` if the resulting loopback address still collides with a running local server.
     */
    fun normalizeUsbAddr(
        rawUsbAddr: String,
        localServerPort: Int = DEFAULT_PORT,
        localServerRunning: Boolean = false
    ): String? {
        val trimmed = rawUsbAddr.trim()
        var candidate = if (trimmed.isEmpty()) {
            DEFAULT_USB_ADDR
        } else {
            normalizeHostPort(trimmed, DEFAULT_USB_PORT)
        }
        if (isLoopbackAddr(candidate) && portOfAddr(candidate) == DEFAULT_PORT) {
            candidate = DEFAULT_USB_ADDR
        }
        if (localServerRunning && isLoopbackAddr(candidate) && portOfAddr(candidate) == localServerPort) {
            return null
        }
        return candidate
    }

    /**
     * Normalizes and deduplicates direct Wi-Fi LAN addresses (excludes blank, loopback, and Tailscale IPs).
     * When [rawLanAddrs] is empty and [fallbackLastAddr] is a valid LAN IP, populates `listOf(fallbackLastAddr)`
     * for seamless backwards-compatibility with legacy saved PCs.
     */
    fun normalizeLanAddrs(
        rawLanAddrs: List<String>,
        fallbackLastAddr: String = "",
        defaultPort: Int = DEFAULT_PORT
    ): List<String> {
        val normalized = rawLanAddrs
            .map { normalizeHostPort(it, defaultPort) }
            .filter { it.isNotBlank() && !isP2pAddr(it) && !isLoopbackAddr(it) && !isTailscaleIp(it) }
            .distinct()
        if (normalized.isNotEmpty()) return normalized.take(MAX_LAN_ADDRS)
        val fallback = normalizeHostPort(fallbackLastAddr, defaultPort)
        return if (fallback.isNotBlank() && !isP2pAddr(fallback) && !isLoopbackAddr(fallback) && !isTailscaleIp(fallback)) {
            listOf(fallback)
        } else {
            emptyList()
        }
    }

    /**
     * Returns all candidate direct LAN addresses for [pc] (`lanAddrs` plus `lastAddr` if LAN).
     */
    fun allCandidateLanAddrs(pc: PairedPc): List<String> {
        val merged = buildList {
            addAll(pc.lanAddrs)
            if (pc.lastAddr.isNotBlank()) add(pc.lastAddr)
        }
        return normalizeLanAddrs(merged, defaultPort = DEFAULT_PORT)
    }

    /**
     * Pure-Kotlin parser for persisted `PairedPc` JSON list (backwards-compatible with legacy records
     * missing `lanAddrs` or containing legacy `usbAddr = "127.0.0.1:47821"`).
     */
    fun parsePairedPcsJson(raw: String): List<PairedPc> {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
        val list = SimpleJsonParser(trimmed).parseArrayOrNull() ?: return emptyList()
        return list.mapNotNull { item ->
            val o = item as? Map<*, *> ?: return@mapNotNull null
            val id = (o["deviceId"] as? String)?.trim().orEmpty()
            val secret = (o["secretHex"] as? String)?.trim().orEmpty()
            if (id.isBlank() || secret.isBlank()) return@mapNotNull null
            val lastAddr = (o["lastAddr"] as? String)?.trim().orEmpty()
            val rawUsb = (o["usbAddr"] as? String)?.trim().orEmpty()
            val rawLan = (o["lanAddrs"] as? List<*>)
                ?.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            val normalizedLan = normalizeLanAddrs(rawLan, fallbackLastAddr = lastAddr, defaultPort = DEFAULT_PORT)
            PairedPc(
                deviceId = id,
                deviceName = (o["deviceName"] as? String)?.trim().orEmpty().ifBlank { id },
                lastAddr = lastAddr,
                usbAddr = normalizeUsbAddr(rawUsb) ?: DEFAULT_USB_ADDR,
                lastRoute = (o["lastRoute"] as? String)?.trim().orEmpty().ifBlank { "lan" },
                secretHex = secret,
                pairedAtMs = (o["pairedAtMs"] as? Number)?.toLong() ?: 0L,
                tailscaleAddr = (o["tailscaleAddr"] as? String)?.trim().orEmpty(),
                lanAddrs = normalizedLan,
                p2pNodeId = (o["p2pNodeId"] as? String)?.trim().orEmpty(),
                p2pRelayUrl = (o["p2pRelayUrl"] as? String)?.trim().orEmpty()
            )
        }
    }

    /**
     * Translates raw socket/Rust errors into crisp, human-friendly explanations.
     */
    fun friendlyConnectionError(rawError: String?, hasTailscale: Boolean): String {
        return when (friendlyConnectionErrorKind(rawError)) {
            "no_internet" -> "No internet — turn on Wi-Fi or Mobile Data"
            "p2p_needs_rescan" -> "Re-scan QR on PC once to enable Built-in P2P over Mobile Data"
            "p2p_pc_offline" -> "PC unreachable from outside — make sure PC is awake & Remote Hub / P2P is ON"
            "lan_pc_offline" -> "RustyZip Desktop on PC is off — open RustyZip on PC"
            "server_nonce" -> "Invalid response — re-scan QR on RustyZip Desktop"
            "refused" -> "PC Link Server is off or port is blocked — open RustyZip Desktop"
            "timeout" -> if (hasTailscale) {
                "PC didn't respond — check Wi-Fi or turn on Tailscale"
            } else {
                "PC didn't respond — make sure PC is awake on the same Wi-Fi"
            }
            "unreachable" -> if (hasTailscale) {
                "PC Link Server is off or not reachable on this Wi-Fi — enable Tailscale for remote access"
            } else {
                "PC not reachable — connect to the same Wi-Fi or set Tailscale IP"
            }
            "key_mismatch" -> "Pairing key mismatch — tap Scan QR to re-pair"
            "connect_failed" -> if (hasTailscale) {
                "Could not reach PC — check RustyZip Desktop or Tailscale"
            } else {
                "Could not reach PC — make sure RustyZip Desktop is open"
            }
            else -> if (hasTailscale) {
                "PC Link Server is off or not reachable on this Wi-Fi — enable Tailscale for remote access"
            } else {
                "PC Link Server is off or not reachable on this Wi-Fi"
            }
        }
    }

    /**
     * Resolves a localized string resource key category for UI display matching [friendlyConnectionError].
     */
    fun friendlyConnectionErrorKind(rawError: String?): String {
        val lower = rawError?.trim()?.lowercase().orEmpty()
        return when {
            lower == "no_internet" || lower.contains("no_internet") -> "no_internet"
            lower == "p2p_needs_rescan" || lower.contains("p2p_needs_rescan") -> "p2p_needs_rescan"
            lower == "p2p_pc_offline" || lower.contains("p2p_pc_offline") -> "p2p_pc_offline"
            lower == "lan_pc_offline" || lower.contains("lan_pc_offline") -> "lan_pc_offline"
            lower.contains("server_nonce") ||
                lower.contains("missing field") ||
                lower.contains("unexpected response") ||
                lower.contains("invalid json") ||
                lower.contains("handshake") -> "server_nonce"
            lower.contains("10061") ||
                lower.contains("actively refused") ||
                lower.contains("connection refused") ||
                lower.contains("econnrefused") -> "refused"
            lower.contains("timed out") || lower.contains("timeout") -> "timeout"
            lower.contains("unreachable") ||
                lower.contains("ehostunreach") ||
                lower.contains("enetunreach") ||
                lower.contains("no route") -> "unreachable"
            lower.contains("unauthorized") ||
                lower.contains("secret") ||
                lower.contains("mac") ||
                lower.contains("decrypt") ||
                lower.contains("pin") ||
                lower.contains("mismatch") -> "key_mismatch"
            lower.contains("failed to connect") ||
                lower.contains("connection reset") ||
                lower.contains("broken pipe") ||
                lower.contains("eof") -> "connect_failed"
            else -> "generic"
        }
    }

    /**
     * Returns true if [hostOrAddr] (either `ip` or `ip:port`) falls within Tailscale's CGNAT
     * IPv4 range `100.64.0.0/10` (`100.64.0.0` .. `100.127.255.255`).
     */
    fun isTailscaleIp(hostOrAddr: String): Boolean {
        val host = hostOrAddr.trim().substringBefore(':').trim()
        if (host.isEmpty()) return false
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return octets[0] == 100 && octets[1] in 64..127
    }

    /**
     * Normalizes an IP or `host:port` string to `host:port`, or returns `""` if blank.
     */
    fun normalizeHostPort(raw: String, defaultPort: Int = DEFAULT_PORT): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (isP2pAddr(trimmed)) return trimmed
        return if (trimmed.contains(':')) trimmed else "$trimmed:$defaultPort"
    }

    /**
     * Resolves the best (address, wireRoute) pair for a paired PC given the user's route settings.
     */
    fun resolveTargetAddress(pc: PairedPc, settings: PcLinkSettings): Pair<String, String> {
        val cleanUsb = normalizeUsbAddr(pc.usbAddr) ?: DEFAULT_USB_ADDR
        val lanCandidates = allCandidateLanAddrs(pc)
        val cleanLan = lanCandidates.firstOrNull()
            ?: pc.lastAddr.takeIf { it.isNotBlank() && !isP2pAddr(it) && !isLoopbackAddr(it) }
            ?: cleanUsb
        val cleanTs = pc.tailscaleAddr.ifBlank {
            if (isTailscaleIp(pc.lastAddr)) pc.lastAddr else ""
        }
        val cleanP2p = formatP2pAddr(pc.p2pNodeId, pc.p2pRelayUrl)
        return when (settings.routeMode) {
            LinkRouteMode.USB -> cleanUsb to "usb"
            LinkRouteMode.WIFI_LAN -> cleanLan to "lan"
            LinkRouteMode.REMOTE_P2P -> when {
                cleanTs.isNotBlank() -> cleanTs to "tailscale"
                cleanP2p.isNotBlank() -> cleanP2p to "p2p"
                else -> cleanLan to "p2p"
            }
            LinkRouteMode.AUTO -> {
                when {
                    pc.lastRoute.equals("usb", ignoreCase = true) && settings.allowUsb ->
                        cleanUsb to "usb"
                    pc.lastRoute.equals("tailscale", ignoreCase = true) && cleanTs.isNotBlank() ->
                        cleanTs to "tailscale"
                    pc.lastRoute.equals("p2p", ignoreCase = true) && cleanP2p.isNotBlank() ->
                        cleanP2p to "p2p"
                    settings.allowLan && lanCandidates.isNotEmpty() ->
                        lanCandidates.first() to "lan"
                    cleanTs.isNotBlank() ->
                        cleanTs to "tailscale"
                    cleanP2p.isNotBlank() ->
                        cleanP2p to "p2p"
                    settings.allowUsb ->
                        cleanUsb to "usb"
                    settings.allowP2p ->
                        cleanLan to "p2p"
                    else ->
                        cleanLan to "lan"
                }
            }
        }
    }

    /**
     * Builds the ordered, self-loopback-safe route candidate list gated by [networkState]:
     *   0. USB (`127.0.0.1:47823`, 250ms) — always checked, auto-upgrades legacy `47821`, skips local receiver port
     *   1. Every direct LAN IP in `pc.lanAddrs` (+ `lastAddr` if LAN, 450ms each) — ONLY when `networkState.onWifi`
     *   2. Tailscale (`pc.tailscaleAddr`, 1200ms) — ONLY when `networkState.hasVpn`
     *   3. Built-in P2P (`p2p://<nodeId>?relay=...`, QUIC direct verify) — ONLY when `pc.p2pNodeId` is set & `networkState.hasInternet`
     */
    fun buildRouteCandidates(
        pc: PairedPc,
        localServerPort: Int = DEFAULT_PORT,
        localServerRunning: Boolean = false,
        networkState: NetworkState = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = false)
    ): List<RouteCandidate> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<RouteCandidate>()

        val safeUsb = normalizeUsbAddr(
            rawUsbAddr = pc.usbAddr,
            localServerPort = localServerPort,
            localServerRunning = localServerRunning
        )
        if (!safeUsb.isNullOrBlank() && seen.add(safeUsb)) {
            result.add(RouteCandidate(safeUsb, "usb", USB_PROBE_TIMEOUT_MS, priority = 0))
        }

        if (networkState.onWifi) {
            allCandidateLanAddrs(pc).forEach { lan ->
                val hitsLocal = localServerRunning && isLoopbackAddr(lan) && portOfAddr(lan) == localServerPort
                if (!hitsLocal && seen.add(lan)) {
                    result.add(RouteCandidate(lan, "lan", LAN_PROBE_TIMEOUT_MS, priority = 1))
                }
            }
        }

        if (networkState.hasVpn) {
            val rawTs = pc.tailscaleAddr.ifBlank {
                if (isTailscaleIp(pc.lastAddr)) pc.lastAddr else ""
            }
            val tsAddr = normalizeHostPort(rawTs, DEFAULT_PORT)
            if (tsAddr.isNotBlank()) {
                val hitsLocal = localServerRunning && isLoopbackAddr(tsAddr) && portOfAddr(tsAddr) == localServerPort
                if (!hitsLocal && seen.add(tsAddr)) {
                    result.add(RouteCandidate(tsAddr, "tailscale", TAILSCALE_PROBE_TIMEOUT_MS, priority = 2))
                }
            }
        }

        if (networkState.hasInternet && pc.p2pNodeId.isNotBlank()) {
            val p2pAddr = formatP2pAddr(pc.p2pNodeId, pc.p2pRelayUrl)
            if (p2pAddr.isNotBlank() && seen.add(p2pAddr)) {
                result.add(RouteCandidate(p2pAddr, "p2p", timeoutMs = 0, priority = 3))
            }
        }

        return result
    }

    /**
     * Pure-Kotlin synchronous route prober for unit tests and simple fallback resolution.
     * Priority: USB (250ms) -> Wi-Fi LAN (450ms, Wi-Fi only) -> UDP rediscovery (Wi-Fi only)
     * -> Tailscale (1200ms, VPN only) -> Built-in P2P (QUIC, internet only).
     */
    inline fun probeCandidateRoutes(
        pc: PairedPc,
        settings: PcLinkSettings,
        tcpProbe: (addr: String, timeoutMs: Int) -> Boolean,
        lanRediscover: () -> String? = { null },
        localServerPort: Int = DEFAULT_PORT,
        localServerRunning: Boolean = false,
        networkState: NetworkState = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = false),
        p2pProbe: (addr: String) -> Boolean = { false }
    ): Pair<String, String> {
        if (settings.routeMode != LinkRouteMode.AUTO) {
            return resolveTargetAddress(pc, settings)
        }
        val candidates = buildRouteCandidates(pc, localServerPort, localServerRunning, networkState)
        val usb = candidates.firstOrNull { it.route == "usb" }
        if (settings.allowUsb && usb != null && tcpProbe(usb.addr, usb.timeoutMs)) {
            return usb.addr to "usb"
        }
        if (!networkState.hasInternet && !networkState.onWifi) {
            return resolveTargetAddress(pc, settings)
        }
        if (settings.allowLan && networkState.onWifi) {
            candidates.filter { it.route == "lan" }.forEach { lan ->
                if (tcpProbe(lan.addr, lan.timeoutMs)) {
                    return lan.addr to "lan"
                }
            }
            if (pc.deviceId.isNotBlank()) {
                val discovered = lanRediscover()?.trim().orEmpty()
                if (discovered.isNotBlank()) {
                    return discovered to "lan"
                }
            }
        }
        if (networkState.hasVpn) {
            val ts = candidates.firstOrNull { it.route == "tailscale" }
            if (ts != null && tcpProbe(ts.addr, ts.timeoutMs)) {
                return ts.addr to "tailscale"
            }
        }
        if (networkState.hasInternet) {
            val p2p = candidates.firstOrNull { it.route == "p2p" }
            if (p2p != null && p2pProbe(p2p.addr)) {
                return p2p.addr to "p2p"
            }
        }
        return resolveTargetAddress(pc, settings)
    }

    /**
     * Strict smart-priority route prober & verifier:
     *   0. USB Direct (250ms) — checked even if Airplane Mode / no internet is active.
     *      If USB misses AND `!hasInternet && !onWifi`, returns Offline `"no_internet"` immediately.
     *   1. Wi-Fi LAN (450ms each, parallel + 600ms UDP rediscovery) — ONLY when `networkState.onWifi`.
     *   2. Tailscale (1200ms) — ONLY when `networkState.hasVpn`.
     *   3. Built-in P2P (`iroh` QUIC, direct [verifyPing], NO TCP probe) — ONLY when `pc.p2pNodeId`
     *      is set AND `networkState.hasInternet`.
     */
    suspend fun probeAndVerifyRoutes(
        pc: PairedPc,
        localServerPort: Int = DEFAULT_PORT,
        localServerRunning: Boolean = false,
        networkState: NetworkState = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = false),
        tcpProbe: suspend (addr: String, timeoutMs: Int) -> Boolean,
        verifyPing: suspend (addr: String) -> LinkPingResult,
        lanRediscover: suspend () -> List<DiscoveredPc> = { emptyList() },
        lastProbeError: () -> String? = { null },
        onCancelProbes: () -> Unit = {},
        elapsedMsSince: (startNanos: Long) -> Long = { start ->
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
        }
    ): VerifiedRouteResult = coroutineScope {
        val candidates = buildRouteCandidates(pc, localServerPort, localServerRunning, networkState)
        val hasTailscale = candidates.any { it.route == "tailscale" }
        val hasP2p = pc.p2pNodeId.isNotBlank()
        val tcpCandidates = candidates.filterNot { it.route == "p2p" || isP2pAddr(it.addr) }
        val testedAddrs = HashSet<String>(candidates.map { it.addr })
        var lastError: String? = null

        fun matchesDevice(res: LinkPingResult): Boolean {
            return res.deviceId.isBlank() || pc.deviceId.isBlank() || res.deviceId == pc.deviceId
        }

        val deferreds = if (!networkState.hasInternet && !networkState.onWifi) {
            // Fast offline exit: only probe USB cable (works in Airplane Mode).
            tcpCandidates.filter { it.route == "usb" }.map { candidate ->
                candidate to async { tcpProbe(candidate.addr, candidate.timeoutMs) }
            }
        } else {
            tcpCandidates.map { candidate ->
                candidate to async { tcpProbe(candidate.addr, candidate.timeoutMs) }
            }
        }

        fun cancelRemaining() {
            runCatching { onCancelProbes() }
            deferreds.forEach { (_, d) -> if (d.isActive) d.cancel() }
        }

        suspend fun verifyCandidate(addr: String, route: String, rediscoveredLan: String? = null): VerifiedRouteResult? {
            val startNanos = System.nanoTime()
            val ping = verifyPing(addr)
            val latency = elapsedMsSince(startNanos)
            if (ping.ok && matchesDevice(ping)) {
                cancelRemaining()
                return VerifiedRouteResult(
                    addr = addr,
                    route = route,
                    ping = ping.copy(
                        activeRoute = route,
                        activeAddr = addr,
                        latencyMs = latency,
                        friendlyReason = null
                    ),
                    rediscoveredLan = rediscoveredLan
                )
            }
            lastError = if (ping.ok && !matchesDevice(ping)) {
                "device_id mismatch (server_nonce)"
            } else {
                ping.error?.takeIf { it.isNotBlank() } ?: lastError
            }
            return null
        }

        // 0. Check USB Direct (priority 0 — always tried, even with no internet)
        for ((candidate, deferred) in deferreds.filter { it.first.route == "usb" }) {
            if (deferred.await()) {
                verifyCandidate(candidate.addr, "usb")?.let { return@coroutineScope it }
            }
        }

        // Fast no-internet exit if USB wasn't reachable and neither internet nor Wi-Fi is active
        if (!networkState.hasInternet && !networkState.onWifi) {
            cancelRemaining()
            val fallback = resolveTargetAddress(pc, PcLinkSettings(routeMode = LinkRouteMode.AUTO))
            return@coroutineScope VerifiedRouteResult(
                addr = fallback.first,
                route = fallback.second,
                ping = LinkPingResult(
                    ok = false,
                    error = "no_internet",
                    activeRoute = fallback.second,
                    activeAddr = fallback.first,
                    latencyMs = -1L,
                    friendlyReason = friendlyConnectionError("no_internet", hasTailscale)
                )
            )
        }

        // 1. Check all direct Wi-Fi LAN candidates (priority 1 — ONLY when on Wi-Fi)
        if (networkState.onWifi) {
            for ((candidate, deferred) in deferreds.filter { it.first.route == "lan" }) {
                if (deferred.await()) {
                    verifyCandidate(candidate.addr, "lan")?.let { return@coroutineScope it }
                }
            }

            // 1b. Fast 600ms UDP LAN rediscovery when direct LAN IPs didn't succeed
            if (pc.deviceId.isNotBlank()) {
                val found = runCatching { lanRediscover() }.getOrDefault(emptyList())
                for (d in found) {
                    if (d.deviceId != pc.deviceId) continue
                    val full = normalizeHostPort(
                        raw = if (d.addr.contains(':')) d.addr else "${d.addr}:${d.port}",
                        defaultPort = DEFAULT_PORT
                    )
                    val hitsLocal = localServerRunning && isLoopbackAddr(full) && portOfAddr(full) == localServerPort
                    if (full.isBlank() || hitsLocal || !testedAddrs.add(full)) continue
                    verifyCandidate(full, "lan", rediscoveredLan = full)?.let { return@coroutineScope it }
                }
            }
        }

        // 2. Check Tailscale (priority 2 — ONLY when VPN is active)
        if (networkState.hasVpn) {
            for ((candidate, deferred) in deferreds.filter { it.first.route == "tailscale" }) {
                if (deferred.await()) {
                    verifyCandidate(candidate.addr, "tailscale")?.let { return@coroutineScope it }
                }
            }
        }

        // 3. Check Built-in P2P (priority 3 — QUIC/UDP, verify directly without TCP probe)
        if (networkState.hasInternet && hasP2p) {
            for (candidate in candidates.filter { it.route == "p2p" }) {
                verifyCandidate(candidate.addr, "p2p")?.let { return@coroutineScope it }
            }
        }

        cancelRemaining()
        val fallback = resolveTargetAddress(pc, PcLinkSettings(routeMode = LinkRouteMode.AUTO))
        val rawError = lastError ?: lastProbeError()
        val rawKind = friendlyConnectionErrorKind(rawError)
        val onCellularOutside = !networkState.onWifi && networkState.hasInternet
        val effectiveError = when {
            onCellularOutside && !networkState.hasVpn && !hasP2p -> "p2p_needs_rescan"
            onCellularOutside && hasP2p -> {
                if (rawKind == "key_mismatch" || rawKind == "server_nonce") rawError else "p2p_pc_offline"
            }
            networkState.onWifi -> {
                if (rawKind == "key_mismatch" || rawKind == "server_nonce" || rawKind == "refused" || rawKind == "timeout") {
                    rawError
                } else {
                    "lan_pc_offline"
                }
            }
            else -> rawError
        }
        VerifiedRouteResult(
            addr = fallback.first,
            route = fallback.second,
            ping = LinkPingResult(
                ok = false,
                error = effectiveError,
                activeRoute = fallback.second,
                activeAddr = fallback.first,
                latencyMs = -1L,
                friendlyReason = friendlyConnectionError(effectiveError, hasTailscale)
            )
        )
    }

    private fun tcpSocketProbe(
        addr: String,
        timeoutMs: Int,
        activeSockets: ConcurrentHashMap<String, Socket>? = null,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val colonIdx = addr.lastIndexOf(':')
        if (colonIdx <= 0 || colonIdx == addr.length - 1) return false
        val host = addr.substring(0, colonIdx).trim()
        val port = addr.substring(colonIdx + 1).trim().toIntOrNull() ?: return false
        if (host.isEmpty() || port !in 1..65535) return false
        val socket = Socket()
        activeSockets?.put(addr, socket)
        return try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            true
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() }
            if (msg != null && !msg.contains("socket closed", ignoreCase = true)) {
                onError?.invoke(msg)
            }
            false
        } finally {
            activeSockets?.remove(addr, socket)
            runCatching { socket.close() }
        }
    }

    private suspend fun probeAndPingInternal(
        context: Context?,
        pc: PairedPc
    ): VerifiedRouteResult = withContext(Dispatchers.IO) {
        val serverStatus = runCatching { NativeEngine.linkServerStatus() }.getOrNull()
        val localRunning = serverStatus?.running == true
        val localPort = serverStatus?.port?.takeIf { it in 1..65535 } ?: DEFAULT_PORT
        val networkState = context?.let { currentNetworkState(it) }
            ?: NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = true)
        val lastSocketErr = AtomicReference<String?>(null)
        val activeSockets = ConcurrentHashMap<String, Socket>()
        val verified = probeAndVerifyRoutes(
            pc = pc,
            localServerPort = localPort,
            localServerRunning = localRunning,
            networkState = networkState,
            tcpProbe = { addr, timeoutMs ->
                withContext(Dispatchers.IO) {
                    tcpSocketProbe(addr, timeoutMs, activeSockets) { err ->
                        lastSocketErr.compareAndSet(null, err)
                    }
                }
            },
            verifyPing = { addr -> NativeEngine.linkPing(addr, pc.secretHex) },
            lanRediscover = { NativeEngine.linkDiscover(LAN_REDISCOVER_TIMEOUT_MS) },
            lastProbeError = { lastSocketErr.get() },
            onCancelProbes = {
                activeSockets.values.toList().forEach { sock ->
                    runCatching { sock.close() }
                }
            }
        )
        if (context != null && verified.ping.ok) {
            val newLan = verified.rediscoveredLan
            when {
                !newLan.isNullOrBlank() ->
                    updatePcRouteAndLanAddr(context, pc.deviceId, newLan, verified.route)
                verified.route == "lan" && verified.addr != pc.lastAddr ->
                    updatePcRouteAndLanAddr(context, pc.deviceId, verified.addr, verified.route)
                verified.route != pc.lastRoute && (
                    verified.route == "usb" ||
                        verified.route == "lan" ||
                        verified.route == "tailscale" ||
                        verified.route == "p2p"
                    ) ->
                    updatePcRouteAndLanAddr(context, pc.deviceId, null, verified.route)
            }
        }
        verified
    }

    /**
     * Probes USB (250ms), all LAN IPs (450ms each), and Tailscale (1500ms) in parallel, verifies
     * the winning route with `linkPing` (and `deviceId`), falls back to 600ms UDP discovery on LAN
     * miss, and persists any newly discovered LAN IP or active route.
     */
    suspend fun resolveBestActiveRoute(
        context: Context,
        pc: PairedPc,
        @Suppress("UNUSED_PARAMETER") settings: PcLinkSettings = PcLinkSettings()
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val verified = probeAndPingInternal(context, pc)
        verified.addr to verified.route
    }

    private suspend fun resolveRouteForOperation(
        context: Context?,
        pc: PairedPc,
        @Suppress("UNUSED_PARAMETER") settings: PcLinkSettings
    ): Pair<String, String> {
        val verified = probeAndPingInternal(context, pc)
        return verified.addr to verified.route
    }

    /**
     * Resolves the preferred (address, wireRoute) to use when pairing from a QR payload.
     */
    fun resolvePairingAddress(payload: PairingQrPayload, routeMode: LinkRouteMode): Pair<String, String> {
        val firstLan = payload.lanAddrs.firstOrNull()?.let { addr ->
            normalizeHostPort(addr, payload.port)
        }
        val tsAddr = payload.tailscaleIp.takeIf { it.isNotBlank() }?.let { ip ->
            normalizeHostPort(ip, payload.port)
        }
        val p2pAddr = formatP2pAddr(payload.p2pNodeId, payload.p2pRelayUrl).takeIf { it.isNotBlank() }
        val usb = normalizeUsbAddr(payload.usbAddr) ?: DEFAULT_USB_ADDR
        return when (routeMode) {
            LinkRouteMode.USB -> usb to "usb"
            LinkRouteMode.WIFI_LAN -> (firstLan ?: usb) to "lan"
            LinkRouteMode.REMOTE_P2P -> when {
                tsAddr != null -> tsAddr to "tailscale"
                p2pAddr != null -> p2pAddr to "p2p"
                else -> (firstLan ?: usb) to "p2p"
            }
            LinkRouteMode.AUTO -> when {
                firstLan != null -> firstLan to "lan"
                tsAddr != null -> tsAddr to "tailscale"
                p2pAddr != null -> p2pAddr to "p2p"
                else -> usb to "usb"
            }
        }
    }

    fun defaultReceiveDir(): File {
        val dir = File(StorageModule.storageRoot, "Download/RustyZip/FromPC")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getPhoneDeviceName(): String {
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            model.isEmpty() -> "Android Phone"
            manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "${manufacturer.replaceFirstChar { it.uppercaseChar() }} $model"
        }
    }

    fun getOrCreatePhoneDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "android-${UUID.randomUUID().toString().take(12)}"
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun getPairedPcs(context: Context): List<PairedPc> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PAIRED_PCS, null) ?: return emptyList()
        return parsePairedPcsJson(raw)
    }

    fun savePairedPcs(context: Context, pcs: List<PairedPc>) {
        val arr = JSONArray()
        pcs.forEach { pc ->
            val lanArr = JSONArray().apply {
                allCandidateLanAddrs(pc).forEach { put(it) }
            }
            arr.put(
                JSONObject().apply {
                    put("deviceId", pc.deviceId)
                    put("deviceName", pc.deviceName)
                    put("lastAddr", pc.lastAddr)
                    put("usbAddr", normalizeUsbAddr(pc.usbAddr) ?: DEFAULT_USB_ADDR)
                    put("lastRoute", pc.lastRoute)
                    put("secretHex", pc.secretHex)
                    put("pairedAtMs", pc.pairedAtMs)
                    put("tailscaleAddr", pc.tailscaleAddr)
                    put("lanAddrs", lanArr)
                    put("p2pNodeId", pc.p2pNodeId)
                    put("p2pRelayUrl", pc.p2pRelayUrl)
                }
            )
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_PAIRED_PCS, arr.toString()).apply()
    }

    fun upsertPairedPc(context: Context, pc: PairedPc): List<PairedPc> {
        val existing = getPairedPcs(context).filterNot { it.deviceId == pc.deviceId }
        val updated = listOf(pc) + existing
        savePairedPcs(context, updated)
        setActivePcId(context, pc.deviceId)
        return updated
    }

    fun removePairedPc(context: Context, deviceId: String): List<PairedPc> {
        val updated = getPairedPcs(context).filterNot { it.deviceId == deviceId }
        savePairedPcs(context, updated)
        if (getActivePcId(context) == deviceId) {
            setActivePcId(context, updated.firstOrNull()?.deviceId)
        }
        return updated
    }

    fun updatePcTailscaleAddr(
        context: Context,
        deviceId: String,
        tailscaleIpOrAddr: String
    ): List<PairedPc> {
        val normalized = normalizeHostPort(tailscaleIpOrAddr, DEFAULT_PORT)
        val updated = getPairedPcs(context).map { pc ->
            if (pc.deviceId == deviceId) pc.copy(tailscaleAddr = normalized) else pc
        }
        savePairedPcs(context, updated)
        return updated
    }

    private fun updatePcRouteAndLanAddr(
        context: Context,
        deviceId: String,
        newLanAddr: String?,
        newRoute: String
    ) {
        val pcs = getPairedPcs(context)
        var changed = false
        val updated = pcs.map { pc ->
            if (pc.deviceId == deviceId) {
                val targetLan = newLanAddr?.takeIf { it.isNotBlank() && !isP2pAddr(it) } ?: pc.lastAddr
                val nextLanAddrs = if (!newLanAddr.isNullOrBlank() && !isP2pAddr(newLanAddr) && !isLoopbackAddr(newLanAddr) && !isTailscaleIp(newLanAddr)) {
                    normalizeLanAddrs(listOf(newLanAddr) + pc.lanAddrs, defaultPort = DEFAULT_PORT)
                } else {
                    pc.lanAddrs
                }
                if (targetLan != pc.lastAddr || newRoute != pc.lastRoute || nextLanAddrs != pc.lanAddrs) {
                    changed = true
                    pc.copy(lastAddr = targetLan, lastRoute = newRoute, lanAddrs = nextLanAddrs)
                } else {
                    pc
                }
            } else {
                pc
            }
        }
        if (changed) {
            savePairedPcs(context, updated)
        }
    }

    fun getActivePcId(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ACTIVE_PC_ID, null)?.takeIf { it.isNotBlank() }
    }

    fun setActivePcId(context: Context, deviceId: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ACTIVE_PC_ID, deviceId.orEmpty()).apply()
    }

    fun getActivePc(context: Context): PairedPc? {
        val pcs = getPairedPcs(context)
        if (pcs.isEmpty()) return null
        val activeId = getActivePcId(context)
        return pcs.firstOrNull { it.deviceId == activeId } ?: pcs.first()
    }

    fun getSettings(context: Context): PcLinkSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SETTINGS, null)
        val defaultSave = defaultReceiveDir().absolutePath
        if (raw.isNullOrBlank()) {
            return PcLinkSettings(saveDir = defaultSave)
        }
        return runCatching {
            val o = JSONObject(raw)
            val backupArr = o.optJSONArray("autoBackupDirs")
            val backupDirs = buildList {
                if (backupArr != null) {
                    for (i in 0 until backupArr.length()) {
                        backupArr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
            PcLinkSettings(
                routeMode = LinkRouteMode.AUTO,
                allowLan = true,
                allowUsb = true,
                allowP2p = o.optBoolean("allowP2p", false),
                autoPackRzx = o.optBoolean("autoPackRzx", true),
                autoAcceptFromPc = o.optBoolean("autoAcceptFromPc", true),
                saveDir = o.optString("saveDir", "").ifBlank { defaultSave },
                autoBackupDirs = backupDirs,
                receiveServerEnabled = o.optBoolean("receiveServerEnabled", true)
            )
        }.getOrElse { PcLinkSettings(saveDir = defaultSave) }
    }

    fun saveSettings(context: Context, settings: PcLinkSettings) {
        val obj = JSONObject().apply {
            put("routeMode", settings.routeMode.id)
            put("allowLan", settings.allowLan)
            put("allowUsb", settings.allowUsb)
            put("allowP2p", settings.allowP2p)
            put("autoPackRzx", settings.autoPackRzx)
            put("autoAcceptFromPc", settings.autoAcceptFromPc)
            put("saveDir", settings.saveDir)
            put("autoBackupDirs", JSONArray().apply { settings.autoBackupDirs.forEach { put(it) } })
            put("receiveServerEnabled", settings.receiveServerEnabled)
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SETTINGS, obj.toString()).apply()
    }

    suspend fun ensurePhoneReceiverAutoStarted(context: Context): LinkServerStatusResult {
        val pcs = getPairedPcs(context)
        val cfg = getSettings(context)
        if (pcs.isEmpty() || !cfg.receiveServerEnabled) {
            return getPhoneReceiverStatus()
        }
        val current = getPhoneReceiverStatus()
        if (current.running) return current
        return startOrStopPhoneReceiver(context, true, cfg)
    }

    fun getTransferHistory(context: Context): List<LinkTransferItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TRANSFER_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        LinkTransferItem(
                            id = o.optString("id", ""),
                            direction = o.optString("direction", "send"),
                            peerName = o.optString("peerName", ""),
                            fileName = o.optString("fileName", ""),
                            savedPath = o.optString("savedPath", "").ifEmpty { null },
                            totalBytes = o.optLong("totalBytes", 0L),
                            transferredBytes = o.optLong("transferredBytes", 0L),
                            speedBytesPerSec = o.optLong("speedBytesPerSec", 0L),
                            status = o.optString("status", "done"),
                            route = o.optString("route", "lan"),
                            timestampMs = o.optLong("timestampMs", 0L),
                            error = o.optString("error", "").ifEmpty { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun appendTransferHistory(context: Context, newItems: List<LinkTransferItem>): List<LinkTransferItem> {
        if (newItems.isEmpty()) return getTransferHistory(context)
        val existing = getTransferHistory(context)
        val seen = newItems.map { it.id }.toSet()
        val merged = (newItems + existing.filterNot { it.id in seen }).take(MAX_HISTORY)
        val arr = JSONArray()
        merged.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("direction", t.direction)
                    put("peerName", t.peerName)
                    put("fileName", t.fileName)
                    if (t.savedPath != null) put("savedPath", t.savedPath)
                    put("totalBytes", t.totalBytes)
                    put("transferredBytes", t.transferredBytes)
                    put("speedBytesPerSec", t.speedBytesPerSec)
                    put("status", t.status)
                    put("route", t.route)
                    put("timestampMs", t.timestampMs)
                    if (t.error != null) put("error", t.error)
                }
            )
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_TRANSFER_HISTORY, arr.toString()).apply()
        return merged
    }

    // ---- High-level suspend helpers calling NativeEngine on Dispatchers.IO ----

    suspend fun discoverPcs(timeoutMs: Long = 1500L): List<DiscoveredPc> =
        withContext(Dispatchers.IO) {
            NativeEngine.linkDiscover(timeoutMs)
        }

    suspend fun pairPc(
        context: Context,
        addr: String,
        pin: String,
        secretHex: String = "",
        preferredRoute: String = "lan",
        usbAddr: String = DEFAULT_USB_ADDR,
        tailscaleAddr: String = "",
        lanAddrOverride: String = "",
        lanAddrs: List<String> = emptyList(),
        p2pNodeId: String = "",
        p2pRelayUrl: String = ""
    ): LinkPairResult = withContext(Dispatchers.IO) {
        val myId = getOrCreatePhoneDeviceId(context)
        val myName = getPhoneDeviceName()
        val normalizedAddr = normalizeHostPort(addr, DEFAULT_PORT)
        val normalizedTs = when {
            tailscaleAddr.isNotBlank() -> normalizeHostPort(tailscaleAddr, DEFAULT_PORT)
            !isP2pAddr(normalizedAddr) && isTailscaleIp(normalizedAddr) -> normalizedAddr
            else -> ""
        }
        val safeUsb = normalizeUsbAddr(usbAddr) ?: DEFAULT_USB_ADDR
        val normalizedLans = normalizeLanAddrs(
            rawLanAddrs = buildList {
                addAll(lanAddrs)
                if (lanAddrOverride.isNotBlank()) add(lanAddrOverride)
                if (normalizedAddr.isNotBlank() && !isP2pAddr(normalizedAddr)) add(normalizedAddr)
            },
            defaultPort = DEFAULT_PORT
        )
        val effectiveRoute = when {
            isP2pAddr(normalizedAddr) -> "p2p"
            isTailscaleIp(normalizedAddr) && preferredRoute.equals("lan", ignoreCase = true) -> "tailscale"
            else -> preferredRoute
        }
        val res = NativeEngine.linkPair(
            addr = normalizedAddr,
            pin = pin.trim(),
            secretHex = secretHex.trim(),
            myDeviceId = myId,
            myDeviceName = myName
        )
        if (res.ok && res.peer != null) {
            val savedPeer = res.peer.copy(
                lastAddr = lanAddrOverride.ifBlank { normalizedAddr },
                usbAddr = safeUsb,
                lastRoute = effectiveRoute.ifBlank { res.peer.lastRoute },
                secretHex = res.secretHex?.ifBlank { res.peer.secretHex } ?: res.peer.secretHex,
                tailscaleAddr = normalizedTs,
                lanAddrs = normalizedLans,
                p2pNodeId = p2pNodeId.trim().ifBlank { res.peer.p2pNodeId },
                p2pRelayUrl = p2pRelayUrl.trim().ifBlank { res.peer.p2pRelayUrl }
            )
            upsertPairedPc(context, savedPeer)
            res.copy(peer = savedPeer)
        } else {
            res
        }
    }

    /**
     * Builds the ordered pairing attempts for a QR scan respecting the current [networkState]:
     *   - LAN addrs (when on Wi-Fi or unknown)
     *   - Tailscale addr (when VPN is active)
     *   - Built-in P2P addr (when `p2pNodeId` is present and internet is available)
     *   - USB addr (when reachable or no other attempt exists)
     */
    fun buildPairingAttempts(
        payload: PairingQrPayload,
        networkState: NetworkState = NetworkState(hasInternet = true, onWifi = true, onCellular = false, hasVpn = false),
        usbSafeForProbe: String? = normalizeUsbAddr(payload.usbAddr),
        usbReachable: Boolean = false
    ): List<Pair<String, String>> {
        val allLanAddrs = normalizeLanAddrs(payload.lanAddrs, defaultPort = payload.port)
        val tsAddr = payload.tailscaleIp.takeIf { it.isNotBlank() }?.let { normalizeHostPort(it, payload.port) }.orEmpty()
        val p2pAddr = formatP2pAddr(payload.p2pNodeId, payload.p2pRelayUrl)
        return buildList {
            if (networkState.onWifi) {
                allLanAddrs.forEach { add(it to "lan") }
            }
            if (tsAddr.isNotBlank() && networkState.hasVpn) {
                add(tsAddr to "tailscale")
            }
            if (p2pAddr.isNotBlank() && networkState.hasInternet) {
                add(p2pAddr to "p2p")
            }
            if (usbSafeForProbe != null && usbReachable) {
                add(usbSafeForProbe to "usb")
            }
        }
    }

    suspend fun pairFromQr(
        context: Context,
        payload: PairingQrPayload,
        @Suppress("UNUSED_PARAMETER") settings: PcLinkSettings = getSettings(context)
    ): LinkPairResult = withContext(Dispatchers.IO) {
        val allLanAddrs = normalizeLanAddrs(payload.lanAddrs, defaultPort = payload.port)
        val firstLan = allLanAddrs.firstOrNull().orEmpty()
        val tsAddr = payload.tailscaleIp.takeIf { it.isNotBlank() }?.let { normalizeHostPort(it, payload.port) }.orEmpty()
        val safeUsb = normalizeUsbAddr(payload.usbAddr) ?: DEFAULT_USB_ADDR
        val serverStatus = runCatching { NativeEngine.linkServerStatus() }.getOrNull()
        val localRunning = serverStatus?.running == true
        val localPort = serverStatus?.port?.takeIf { it in 1..65535 } ?: DEFAULT_PORT
        val usbSafeForProbe = normalizeUsbAddr(payload.usbAddr, localPort, localRunning)
        val networkState = currentNetworkState(context)
        val usbReachable = usbSafeForProbe != null && tcpSocketProbe(usbSafeForProbe, USB_PROBE_TIMEOUT_MS)

        val attempts = buildPairingAttempts(
            payload = payload,
            networkState = networkState,
            usbSafeForProbe = usbSafeForProbe,
            usbReachable = usbReachable
        )
        if (attempts.isEmpty()) {
            val reason = when {
                !networkState.hasInternet && !networkState.onWifi -> "no_internet"
                !networkState.onWifi && networkState.hasInternet && !networkState.hasVpn && payload.p2pNodeId.isBlank() -> "p2p_needs_rescan"
                else -> "no reachable address"
            }
            return@withContext LinkPairResult(
                ok = false,
                error = reason
            )
        }

        var lastResult: LinkPairResult? = null
        for ((addr, route) in attempts) {
            val res = pairPc(
                context = context,
                addr = addr,
                pin = payload.pin,
                secretHex = payload.secretHex,
                preferredRoute = route,
                usbAddr = safeUsb,
                tailscaleAddr = tsAddr,
                lanAddrOverride = if (route == "lan") addr else firstLan,
                lanAddrs = allLanAddrs,
                p2pNodeId = payload.p2pNodeId,
                p2pRelayUrl = payload.p2pRelayUrl
            )
            if (res.ok) return@withContext res
            lastResult = res
        }
        lastResult ?: LinkPairResult(
            ok = false,
            error = friendlyConnectionError(null, tsAddr.isNotBlank())
        )
    }

    suspend fun pingPc(
        pc: PairedPc,
        @Suppress("UNUSED_PARAMETER") settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkPingResult = withContext(Dispatchers.IO) {
        probeAndPingInternal(context, pc).ping
    }

    suspend fun sendFilesToPc(
        context: Context,
        pc: PairedPc,
        inputPaths: List<String>,
        autoPackRzx: Boolean? = null,
        settings: PcLinkSettings = getSettings(context),
        destDir: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): LinkSendResult = withContext(Dispatchers.IO) {
        val (addr, route) = resolveRouteForOperation(context, pc, settings)
        val packRzx = autoPackRzx ?: settings.autoPackRzx
        val res = NativeEngine.linkSendFiles(
            addr = addr,
            secretHex = pc.secretHex,
            myDeviceName = getPhoneDeviceName(),
            inputPaths = inputPaths,
            autoPackRzx = packRzx,
            route = route,
            destDir = destDir,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
        if (res.transfers.isNotEmpty()) {
            appendTransferHistory(context, res.transfers)
        }
        res
    }

    suspend fun listRemoteArchives(
        pc: PairedPc,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteArchivesResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkListRemoteArchives(addr, pc.secretHex)
    }

    suspend fun peekRemoteArchive(
        pc: PairedPc,
        archivePath: String,
        password: String? = null,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkPeekResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkPeekRemoteArchive(addr, pc.secretHex, archivePath, password)
    }

    suspend fun pullRemoteEntry(
        pc: PairedPc,
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String? = null,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkPullResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkPullRemoteEntry(addr, pc.secretHex, archivePath, entryPath, destDir, password)
    }

    suspend fun startOrStopPhoneReceiver(
        context: Context,
        enable: Boolean,
        settings: PcLinkSettings = getSettings(context)
    ): LinkServerStatusResult = withContext(Dispatchers.IO) {
        if (!enable) {
            NativeEngine.linkStopServer()
        } else {
            val saveDir = settings.saveDir.ifBlank { defaultReceiveDir().absolutePath }
            File(saveDir).mkdirs()
            val sharedDirs = listOf(
                File(StorageModule.storageRoot, "Download").absolutePath,
                File(StorageModule.storageRoot, "Documents").absolutePath
            ).filter { File(it).exists() }
            val activeSecret = getActivePc(context)?.secretHex.orEmpty()
            NativeEngine.linkStartServer(
                deviceName = getPhoneDeviceName(),
                saveDir = saveDir,
                sharedArchiveDirs = sharedDirs,
                autoAccept = settings.autoAcceptFromPc,
                autoPackRzx = settings.autoPackRzx,
                allowLan = settings.allowLan,
                allowUsb = settings.allowUsb,
                allowP2p = settings.allowP2p,
                secretHex = activeSecret,
                port = DEFAULT_PORT
            )
        }
    }

    suspend fun getPhoneReceiverStatus(): LinkServerStatusResult = withContext(Dispatchers.IO) {
        NativeEngine.linkServerStatus()
    }

    suspend fun listRemoteDrives(
        pc: PairedPc,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteDrivesResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkListRemoteDrives(addr, pc.secretHex)
    }

    suspend fun listRemoteDir(
        pc: PairedPc,
        path: String,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteDirResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkListRemoteDir(addr, pc.secretHex, path)
    }

    suspend fun downloadRemoteFile(
        context: Context,
        pc: PairedPc,
        remotePath: String,
        destDir: String = getSettings(context).saveDir.ifBlank { defaultReceiveDir().absolutePath },
        settings: PcLinkSettings = getSettings(context),
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): LinkDownloadResult = withContext(Dispatchers.IO) {
        File(destDir).mkdirs()
        val (addr, route) = resolveRouteForOperation(context, pc, settings)
        val startMs = System.currentTimeMillis()
        val res = NativeEngine.linkDownloadRemoteFile(
            addr = addr,
            secretHex = pc.secretHex,
            remotePath = remotePath,
            destDir = destDir,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
        if (res.ok && !res.savedPath.isNullOrBlank()) {
            val savedFile = File(res.savedPath)
            val size = if (savedFile.exists()) savedFile.length() else 0L
            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(100L)) / 1000.0
            val speed = if (size > 0L) (size / elapsedSec).toLong() else 0L
            appendTransferHistory(
                context,
                listOf(
                    LinkTransferItem(
                        id = "dl-${UUID.randomUUID().toString().take(10)}",
                        direction = "recv",
                        peerName = pc.deviceName,
                        fileName = savedFile.name,
                        savedPath = savedFile.absolutePath,
                        totalBytes = size,
                        transferredBytes = size,
                        speedBytesPerSec = speed,
                        status = "done",
                        route = route,
                        timestampMs = System.currentTimeMillis()
                    )
                )
            )
        }
        res
    }

    suspend fun remoteFsMkdir(
        pc: PairedPc,
        parentDir: String,
        name: String,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteFsOpResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkRemoteFsOp(
            addr = addr,
            secretHex = pc.secretHex,
            op = "mkdir",
            parentDir = parentDir,
            name = name
        )
    }

    suspend fun remoteFsRename(
        pc: PairedPc,
        path: String,
        newName: String,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteFsOpResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkRemoteFsOp(
            addr = addr,
            secretHex = pc.secretHex,
            op = "rename",
            path = path,
            newName = newName
        )
    }

    suspend fun remoteFsDelete(
        pc: PairedPc,
        path: String,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteFsOpResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkRemoteFsOp(
            addr = addr,
            secretHex = pc.secretHex,
            op = "delete",
            path = path
        )
    }

    suspend fun remoteFsCompress(
        pc: PairedPc,
        paths: List<String>,
        outputPath: String,
        format: String,
        mode: Int = CompressionMode.FAST_SMART.code,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteFsOpResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkRemoteFsOp(
            addr = addr,
            secretHex = pc.secretHex,
            op = "compress",
            paths = paths,
            outputPath = outputPath,
            format = format,
            mode = mode
        )
    }

    /** Publishes files on the PC as a link; `resultPath` is the URL. */
    suspend fun createShareLink(
        pc: PairedPc,
        paths: List<String>,
        expiresInSecs: Long,
        password: String?,
        settings: PcLinkSettings = PcLinkSettings(),
        context: Context? = null
    ): LinkRemoteFsOpResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkRemoteFsOp(
            addr = addr,
            secretHex = pc.secretHex,
            op = "share",
            paths = paths,
            expiresInSecs = expiresInSecs,
            password = password
        )
    }

    suspend fun getRemoteDisplayMode(
        context: Context,
        pc: PairedPc,
        settings: PcLinkSettings = getSettings(context)
    ): LinkDisplayModeResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkGetDisplayMode(addr, pc.secretHex)
    }

    suspend fun setRemotePhoneDisplayMode(
        context: Context,
        pc: PairedPc,
        enabled: Boolean,
        width: Int = 1280,
        height: Int = 720,
        settings: PcLinkSettings = getSettings(context)
    ): LinkDisplayModeResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkSetPhoneDisplayMode(
            addr, pc.secretHex, enabled, width, height,
            device = if (enabled) localTouchDevice(context) else null
        )
    }

    /** Full physical screen size of this device, and whether it is tablet-sized (sw ≥ 600dp). */
    fun localTouchDevice(context: Context): TouchDeviceInfo {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        val (w, h) = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
        return TouchDeviceInfo(
            width = w,
            height = h,
            tablet = context.resources.configuration.smallestScreenWidthDp >= 600
        )
    }

    suspend fun openRemoteFileOnPc(
        context: Context,
        pc: PairedPc,
        remotePath: String,
        settings: PcLinkSettings = getSettings(context)
    ): LinkOpenFileResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkOpenFileOnPc(addr, pc.secretHex, remotePath)
    }

    suspend fun triggerRemotePowerAction(
        context: Context,
        pc: PairedPc,
        action: String,
        settings: PcLinkSettings = getSettings(context)
    ): LinkPowerActionResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveRouteForOperation(context, pc, settings)
        NativeEngine.linkPowerAction(addr, pc.secretHex, action)
    }
}

/**
 * Minimal pure-Kotlin RFC-8259 JSON parser for objects, arrays, strings, numbers, booleans, and null.
 * Avoids Android's stubbed `org.json` in local JVM unit tests.
 */
internal class SimpleJsonParser(private val input: String) {
    private var pos = 0

    fun parseObjectOrNull(): Map<String, Any?>? {
        return try {
            skipWhitespace()
            val obj = parseObject()
            skipWhitespace()
            if (pos != input.length) null else obj
        } catch (_: Exception) {
            null
        }
    }

    fun parseArrayOrNull(): List<Any?>? {
        return try {
            skipWhitespace()
            val arr = parseArray()
            skipWhitespace()
            if (pos != input.length) null else arr
        } catch (_: Exception) {
            null
        }
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= input.length) throw IllegalArgumentException("Unexpected EOF")
        return when (val c = input[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> {
                expectLiteral("true")
                true
            }
            'f' -> {
                expectLiteral("false")
                false
            }
            'n' -> {
                expectLiteral("null")
                null
            }
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected char: $c")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        expectChar('{')
        skipWhitespace()
        val result = LinkedHashMap<String, Any?>()
        if (peek() == '}') {
            pos++
            return result
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expectChar(':')
            val value = parseValue()
            result[key] = value
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return result
                }
                else -> throw IllegalArgumentException("Expected ',' or '}'")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expectChar('[')
        skipWhitespace()
        val result = ArrayList<Any?>()
        if (peek() == ']') {
            pos++
            return result
        }
        while (true) {
            result.add(parseValue())
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return result
                }
                else -> throw IllegalArgumentException("Expected ',' or ']'")
            }
        }
    }

    private fun parseString(): String {
        expectChar('"')
        val sb = StringBuilder()
        while (pos < input.length) {
            val c = input[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= input.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = input[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > input.length) throw IllegalArgumentException("Bad unicode escape")
                            val hex = input.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Invalid escape: \\$esc")
                    }
                }
                else -> sb.append(c)
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun parseNumber(): Number {
        val start = pos
        if (peek() == '-') pos++
        while (pos < input.length && input[pos] in '0'..'9') pos++
        var isFloat = false
        if (peek() == '.') {
            isFloat = true
            pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        if (peek() == 'e' || peek() == 'E') {
            isFloat = true
            pos++
            if (peek() == '+' || peek() == '-') pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        val numStr = input.substring(start, pos)
        return if (isFloat) numStr.toDouble() else numStr.toLong()
    }

    private fun expectChar(expected: Char) {
        if (pos >= input.length || input[pos] != expected) {
            throw IllegalArgumentException("Expected '$expected'")
        }
        pos++
    }

    private fun expectLiteral(lit: String) {
        if (!input.startsWith(lit, pos)) {
            throw IllegalArgumentException("Expected '$lit'")
        }
        pos += lit.length
    }

    private fun peek(): Char? = if (pos < input.length) input[pos] else null

    private fun skipWhitespace() {
        while (pos < input.length && input[pos].isWhitespace()) pos++
    }
}
