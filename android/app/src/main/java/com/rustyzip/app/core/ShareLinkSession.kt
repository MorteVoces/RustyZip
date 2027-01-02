package com.rustyzip.app.core

import android.content.Context
import com.rustyzip.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Files to publish as a link. The PC always hosts it, so phone files are copied there first. */
data class ShareLinkRequest(
    val pc: PairedPc,
    val settings: PcLinkSettings,
    val names: List<String>,
    /** Files on this phone that still have to be sent to the PC. */
    val phonePaths: List<String> = emptyList(),
    /** Files that are already on the PC. */
    val pcPaths: List<String> = emptyList()
)

sealed interface ShareLinkState {
    data class Options(val error: String? = null) : ShareLinkState
    data class Uploading(val current: Long = 0L, val total: Long = 0L) : ShareLinkState
    data object Creating : ShareLinkState
    data class Ready(val url: String) : ShareLinkState
}

data class ShareLinkFlow(
    val request: ShareLinkRequest,
    val state: ShareLinkState = ShareLinkState.Options(),
    val hidden: Boolean = false
)

/** Lives outside the activity so that a long upload still ends in a link after a rotation. */
object ShareLinkSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelFlag = AtomicBoolean(false)
    private val _flow = MutableStateFlow<ShareLinkFlow?>(null)
    val flow: StateFlow<ShareLinkFlow?> = _flow.asStateFlow()

    val isBusy: Boolean
        get() = when (_flow.value?.state) {
            is ShareLinkState.Uploading, ShareLinkState.Creating -> true
            else -> false
        }

    /** Opens the dialog, or brings back the one whose link is still being made. */
    fun open(request: ShareLinkRequest) {
        val current = _flow.value
        _flow.value = if (current != null && isBusy) {
            current.copy(hidden = false)
        } else {
            ShareLinkFlow(request)
        }
    }

    fun hide() {
        _flow.value = _flow.value?.copy(hidden = true)
    }

    fun close() {
        if (!isBusy) _flow.value = null
    }

    fun cancelUpload() = cancelFlag.set(true)

    fun create(context: Context, expiresInSecs: Long, password: String?) {
        val request = _flow.value?.request ?: return
        if (isBusy) return
        val appCtx = context.applicationContext
        val uploads = request.phonePaths.isNotEmpty()
        if (uploads && ArchiveForegroundService.activeTransferCancelFlag != null) {
            fail(request, appCtx.getString(R.string.share_link_transfer_busy))
            return
        }
        cancelFlag.set(false)
        set(request, if (uploads) ShareLinkState.Uploading() else ShareLinkState.Creating)

        scope.launch {
            // Once the files are on the PC, a retry must not send them again.
            var ready = request
            val result = runCatching {
                if (uploads) ready = upload(appCtx, request)
                set(ready, ShareLinkState.Creating)
                val res = PcLinkManager.createShareLink(
                    pc = ready.pc,
                    paths = ready.pcPaths,
                    expiresInSecs = expiresInSecs,
                    password = password,
                    settings = ready.settings,
                    context = appCtx
                )
                res.resultPath?.takeIf { res.ok } ?: error(res.error ?: "Error")
            }
            val url = result.getOrNull()
            if (url != null) {
                _flow.value = ShareLinkFlow(ready, ShareLinkState.Ready(url))
                if (uploads) {
                    ArchiveForegroundService.notifyComplete(
                        appCtx,
                        appCtx.getString(R.string.share_link_ready),
                        ready.names.joinToString()
                    )
                }
            } else {
                fail(ready, result.exceptionOrNull()?.message)
                if (uploads) ArchiveForegroundService.stop(appCtx)
            }
        }
    }

    private suspend fun upload(context: Context, request: ShareLinkRequest): ShareLinkRequest {
        val title = context.getString(R.string.share_link_uploading, request.pc.deviceName)
        ArchiveForegroundService.activeTransferCancelFlag = cancelFlag
        ArchiveForegroundService.startOrUpdate(context, title, 0L, 1L, request.names.first())
        var lastUpdateMs = 0L
        val res = try {
            PcLinkManager.sendFilesToPc(
                context = context,
                pc = request.pc,
                inputPaths = request.phonePaths,
                autoPackRzx = false,
                settings = request.settings,
                isCancelled = { cancelFlag.get() },
                onProgress = { current, total, name ->
                    val now = System.currentTimeMillis()
                    if (now - lastUpdateMs >= 400L) {
                        lastUpdateMs = now
                        set(request, ShareLinkState.Uploading(current, total))
                        ArchiveForegroundService.startOrUpdate(context, title, current, total, name)
                    }
                }
            )
        } finally {
            ArchiveForegroundService.activeTransferCancelFlag = null
        }
        if (res.cancelled) error(context.getString(R.string.pc_transfer_cancelled))
        if (!res.ok) error(res.error ?: "Error")
        val saved = res.transfers.mapNotNull { it.savedPath }
        check(saved.size == request.phonePaths.size) {
            context.getString(R.string.share_link_upload_incomplete)
        }
        return request.copy(phonePaths = emptyList(), pcPaths = saved)
    }

    /** Keeps the dialog hidden if the user hid it. */
    private fun set(request: ShareLinkRequest, state: ShareLinkState) {
        _flow.value = ShareLinkFlow(request, state, hidden = _flow.value?.hidden == true)
    }

    private fun fail(request: ShareLinkRequest, message: String?) {
        _flow.value = ShareLinkFlow(request, ShareLinkState.Options(message ?: "Error"))
    }
}

/** Only regular files can be shared; folders have to be compressed first. */
fun canShareAsLink(files: List<File>): Boolean = files.isNotEmpty() && files.all { it.isFile }
