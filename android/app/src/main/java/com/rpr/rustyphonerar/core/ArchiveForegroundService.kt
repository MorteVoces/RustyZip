package com.rpr.rustyphonerar.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Android Foreground Service (`dataSync`) that keeps long-running archive compression/extraction
 * alive in the background with a real-time progress notification and a Cancel ("Batal") action.
 */
class ArchiveForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_JOB -> {
                AppArchiveJobRunner.cancelCurrentJob()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Memproses Arsip..."
                val current = intent?.getLongExtra(EXTRA_CURRENT, 0L) ?: 0L
                val total = intent?.getLongExtra(EXTRA_TOTAL, 0L) ?: 0L
                val file = intent?.getStringExtra(EXTRA_FILE) ?: ""
                val notification = buildNotification(title, current, total, file)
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

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Proses Arsip RustyPhoneRar",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan progres kompresi dan ekstraksi arsip"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        title: String,
        current: Long,
        total: Long,
        file: String
    ): Notification {
        val cancelIntent = Intent(this, ArchiveForegroundService::class.java).apply {
            action = ACTION_CANCEL_JOB
        }
        val cancelPendingIntent = PendingIntent.getService(
            this,
            0,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val progressText = if (total > 0) "$current / $total • $file" else file.ifEmpty { "Memproses..." }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(progressText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(
                total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                current.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                total <= 0L
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Batal",
                cancelPendingIntent
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "rpr_archive_jobs"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_UPDATE = "com.rpr.rustyphonerar.ACTION_UPDATE_JOB"
        const val ACTION_STOP = "com.rpr.rustyphonerar.ACTION_STOP_JOB"
        const val ACTION_CANCEL_JOB = "com.rpr.rustyphonerar.ACTION_CANCEL_JOB"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_CURRENT = "extra_current"
        private const val EXTRA_TOTAL = "extra_total"
        private const val EXTRA_FILE = "extra_file"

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
