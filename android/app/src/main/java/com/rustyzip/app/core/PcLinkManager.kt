package com.rustyzip.app.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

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

data class PairedPc(
    val deviceId: String,
    val deviceName: String,
    val lastAddr: String,
    val usbAddr: String = "127.0.0.1:47821",
    val lastRoute: String = "lan",
    val secretHex: String,
    val pairedAtMs: Long = System.currentTimeMillis()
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
    val p2pEnabled: Boolean = false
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
    val error: String? = null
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

object PcLinkManager {
    const val DEFAULT_PORT = 47821
    const val DEFAULT_USB_ADDR = "127.0.0.1:$DEFAULT_PORT"

    private const val PREFS_NAME = "rustyzip_pc_link_prefs"
    private const val KEY_PAIRED_PCS = "paired_pcs_json"
    private const val KEY_ACTIVE_PC_ID = "active_pc_id"
    private const val KEY_SETTINGS = "pc_link_settings_json"
    private const val KEY_DEVICE_ID = "phone_device_id"
    private const val KEY_TRANSFER_HISTORY = "transfer_history_json"
    private const val MAX_HISTORY = 50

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
        val usbAddr = (map["usbAddr"] as? String)?.trim().orEmpty().ifBlank { "127.0.0.1:$port" }
        val p2pEnabled = (map["p2pEnabled"] as? Boolean) ?: false
        val version = (map["version"] as? Number)?.toInt() ?: 1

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
            p2pEnabled = p2pEnabled
        )
    }

    /**
     * Resolves the best (address, wireRoute) pair for a paired PC given the user's route settings.
     */
    fun resolveTargetAddress(pc: PairedPc, settings: PcLinkSettings): Pair<String, String> {
        val cleanUsb = pc.usbAddr.ifBlank { DEFAULT_USB_ADDR }
        val cleanLan = pc.lastAddr.ifBlank { cleanUsb }
        return when (settings.routeMode) {
            LinkRouteMode.USB -> cleanUsb to "usb"
            LinkRouteMode.WIFI_LAN -> cleanLan to "lan"
            LinkRouteMode.REMOTE_P2P -> cleanLan to "p2p"
            LinkRouteMode.AUTO -> {
                when {
                    pc.lastRoute.equals("usb", ignoreCase = true) && settings.allowUsb ->
                        cleanUsb to "usb"
                    settings.allowLan && pc.lastAddr.isNotBlank() && !pc.lastAddr.startsWith("127.") ->
                        pc.lastAddr to "lan"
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
     * Resolves the preferred (address, wireRoute) to use when pairing from a QR payload.
     */
    fun resolvePairingAddress(payload: PairingQrPayload, routeMode: LinkRouteMode): Pair<String, String> {
        val firstLan = payload.lanAddrs.firstOrNull()?.let { addr ->
            if (addr.contains(':')) addr else "$addr:${payload.port}"
        }
        val usb = payload.usbAddr.ifBlank { "127.0.0.1:${payload.port}" }.let { addr ->
            if (addr.contains(':')) addr else "$addr:${payload.port}"
        }
        return when (routeMode) {
            LinkRouteMode.USB -> usb to "usb"
            LinkRouteMode.WIFI_LAN -> (firstLan ?: usb) to "lan"
            LinkRouteMode.REMOTE_P2P -> (firstLan ?: usb) to "p2p"
            LinkRouteMode.AUTO -> if (firstLan != null) firstLan to "lan" else usb to "usb"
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
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("deviceId", "")
                    val secret = o.optString("secretHex", "")
                    if (id.isNotBlank() && secret.isNotBlank()) {
                        add(
                            PairedPc(
                                deviceId = id,
                                deviceName = o.optString("deviceName", id),
                                lastAddr = o.optString("lastAddr", ""),
                                usbAddr = o.optString("usbAddr", DEFAULT_USB_ADDR),
                                lastRoute = o.optString("lastRoute", "lan"),
                                secretHex = secret,
                                pairedAtMs = o.optLong("pairedAtMs", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePairedPcs(context: Context, pcs: List<PairedPc>) {
        val arr = JSONArray()
        pcs.forEach { pc ->
            arr.put(
                JSONObject().apply {
                    put("deviceId", pc.deviceId)
                    put("deviceName", pc.deviceName)
                    put("lastAddr", pc.lastAddr)
                    put("usbAddr", pc.usbAddr)
                    put("lastRoute", pc.lastRoute)
                    put("secretHex", pc.secretHex)
                    put("pairedAtMs", pc.pairedAtMs)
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
                routeMode = LinkRouteMode.fromId(o.optString("routeMode", LinkRouteMode.AUTO.id)),
                allowLan = o.optBoolean("allowLan", true),
                allowUsb = o.optBoolean("allowUsb", true),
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
        usbAddr: String = DEFAULT_USB_ADDR
    ): LinkPairResult = withContext(Dispatchers.IO) {
        val myId = getOrCreatePhoneDeviceId(context)
        val myName = getPhoneDeviceName()
        val normalizedAddr = if (addr.contains(':')) addr.trim() else "${addr.trim()}:$DEFAULT_PORT"
        val res = NativeEngine.linkPair(
            addr = normalizedAddr,
            pin = pin.trim(),
            secretHex = secretHex.trim(),
            myDeviceId = myId,
            myDeviceName = myName
        )
        if (res.ok && res.peer != null) {
            val savedPeer = res.peer.copy(
                lastAddr = normalizedAddr,
                usbAddr = usbAddr.ifBlank { DEFAULT_USB_ADDR },
                lastRoute = preferredRoute.ifBlank { res.peer.lastRoute },
                secretHex = res.secretHex?.ifBlank { res.peer.secretHex } ?: res.peer.secretHex
            )
            upsertPairedPc(context, savedPeer)
            res.copy(peer = savedPeer)
        } else {
            res
        }
    }

    suspend fun pairFromQr(
        context: Context,
        payload: PairingQrPayload,
        settings: PcLinkSettings = getSettings(context)
    ): LinkPairResult = withContext(Dispatchers.IO) {
        val (addr, route) = resolvePairingAddress(payload, settings.routeMode)
        pairPc(
            context = context,
            addr = addr,
            pin = payload.pin,
            secretHex = payload.secretHex,
            preferredRoute = route,
            usbAddr = payload.usbAddr
        )
    }

    suspend fun pingPc(
        pc: PairedPc,
        settings: PcLinkSettings = PcLinkSettings()
    ): LinkPingResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveTargetAddress(pc, settings)
        NativeEngine.linkPing(addr, pc.secretHex)
    }

    suspend fun sendFilesToPc(
        context: Context,
        pc: PairedPc,
        inputPaths: List<String>,
        autoPackRzx: Boolean? = null,
        settings: PcLinkSettings = getSettings(context),
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long, Long, String) -> Unit)? = null
    ): LinkSendResult = withContext(Dispatchers.IO) {
        val (addr, route) = resolveTargetAddress(pc, settings)
        val packRzx = autoPackRzx ?: settings.autoPackRzx
        val res = NativeEngine.linkSendFiles(
            addr = addr,
            secretHex = pc.secretHex,
            myDeviceName = getPhoneDeviceName(),
            inputPaths = inputPaths,
            autoPackRzx = packRzx,
            route = route,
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
        settings: PcLinkSettings = PcLinkSettings()
    ): LinkRemoteArchivesResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveTargetAddress(pc, settings)
        NativeEngine.linkListRemoteArchives(addr, pc.secretHex)
    }

    suspend fun peekRemoteArchive(
        pc: PairedPc,
        archivePath: String,
        password: String? = null,
        settings: PcLinkSettings = PcLinkSettings()
    ): LinkPeekResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveTargetAddress(pc, settings)
        NativeEngine.linkPeekRemoteArchive(addr, pc.secretHex, archivePath, password)
    }

    suspend fun pullRemoteEntry(
        pc: PairedPc,
        archivePath: String,
        entryPath: String,
        destDir: String,
        password: String? = null,
        settings: PcLinkSettings = PcLinkSettings()
    ): LinkPullResult = withContext(Dispatchers.IO) {
        val (addr, _) = resolveTargetAddress(pc, settings)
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
}

/**
 * Minimal pure-Kotlin RFC-8259 JSON parser for objects, arrays, strings, numbers, booleans, and null.
 * Avoids Android's stubbed `org.json` in local JVM unit tests.
 */
private class SimpleJsonParser(private val input: String) {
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
