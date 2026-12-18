package com.rustyzip.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.rustyzip.app.MainActivity
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android Foreground Service (`dataSync`) that keeps long-running archive compression/extraction
 * alive in the background with a PARTIAL_WAKE_LOCK, live % progress notification + Cancel action,
 * and a clickable completion notification when finished.
 */
class ArchiveForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld != true) {
            runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "RustyZip::ArchiveJobWakeLock"
                ).apply {
                    setReferenceCounted(false)
                    acquire(60L * 60L * 1000L) // 60-minute safety timeout
                }
            }
        }
        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    ?: return@runCatching
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "RustyZip::TransferWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
            wakeLock = null
        }
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
            wifiLock = null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_JOB -> {
                AppArchiveJobRunner.cancelCurrentJob()
                activeTransferCancelFlag?.set(true)
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_COMPLETE -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Selesai"
                val message = intent.getStringExtra(EXTRA_MESSAGE) ?: ""
                val openPath = intent.getStringExtra(EXTRA_OPEN_PATH)
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                postCompletionNotification(title, message, openPath)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                acquireWakeLock()
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Memproses Arsip..."
                val current = intent?.getLongExtra(EXTRA_CURRENT, 0L) ?: 0L
                val total = intent?.getLongExtra(EXTRA_TOTAL, 0L) ?: 0L
                val file = intent?.getStringExtra(EXTRA_FILE) ?: ""
                val notification = buildProgressNotification(title, current, total, file)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS_ID,
                "Proses Arsip RustyZip",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan progres live kompresi dan ekstraksi arsip"
            }
            val doneChannel = NotificationChannel(
                CHANNEL_DONE_ID,
                "Arsip Selesai",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifikasi saat kompresi atau ekstraksi selesai"
            }
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(doneChannel)
        }
    }

    private fun buildProgressNotification(
        title: String,
        current: Long,
        total: Long,
        file: String
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, ArchiveForegroundService::class.java).apply {
            action = ACTION_CANCEL_JOB
        }
        val cancelPendingIntent = PendingIntent.getService(
            this,
            0,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val percent = if (total > 0L) ((current * 100L) / total).coerceIn(0L, 100L).toInt() else -1
        val displayTitle = if (percent >= 0) "$title • $percent%" else title
        val progressText = if (total > 0L) {
            "$current / $total • ${file.ifEmpty { "Memproses..." }}"
        } else {
            file.ifEmpty { "Memproses..." }
        }

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(displayTitle)
            .setContentText(progressText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(
                if (percent >= 0) 100 else 0,
                if (percent >= 0) percent else 0,
                percent < 0
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Batal",
                cancelPendingIntent
            )
            .build()
    }

    private fun postCompletionNotification(title: String, message: String, openPath: String?) {
        runCatching {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!openPath.isNullOrBlank()) {
                    putExtra("open_archive_path", openPath)
                }
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                2,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_DONE_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(COMPLETION_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_PROGRESS_ID = "rpr_archive_jobs"
        private const val CHANNEL_DONE_ID = "rpr_archive_done"
        private const val NOTIFICATION_ID = 4201
        private const val COMPLETION_NOTIFICATION_ID = 4202

        const val ACTION_UPDATE = "com.rustyzip.app.ACTION_UPDATE_JOB"
        const val ACTION_COMPLETE = "com.rustyzip.app.ACTION_COMPLETE_JOB"
        const val ACTION_STOP = "com.rustyzip.app.ACTION_STOP_JOB"
        const val ACTION_CANCEL_JOB = "com.rustyzip.app.ACTION_CANCEL_JOB"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_CURRENT = "extra_current"
        private const val EXTRA_TOTAL = "extra_total"
        private const val EXTRA_FILE = "extra_file"
        private const val EXTRA_MESSAGE = "extra_message"
        private const val EXTRA_OPEN_PATH = "extra_open_path"

        @Volatile
        var activeTransferCancelFlag: AtomicBoolean? = null

        fun startOrUpdate(
            context: Context,
            title: String,
            current: Long,
            total: Long,
            file: String
        ) {
            runCatching {
                val intent = Intent(context, ArchiveForegroundService::class.java).apply {
                    action = ACTION_UPDATE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_CURRENT, current)
                    putExtra(EXTRA_TOTAL, total)
                    putExtra(EXTRA_FILE, file)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun notifyComplete(
            context: Context,
            title: String,
            message: String,
            openArchivePath: String? = null
        ) {
            runCatching {
                val intent = Intent(context, ArchiveForegroundService::class.java).apply {
                    action = ACTION_COMPLETE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_MESSAGE, message)
                    if (openArchivePath != null) putExtra(EXTRA_OPEN_PATH, openArchivePath)
                }
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, ArchiveForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}
