package com.example.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object NotificationHelper {
    const val CHANNEL_PROGRESS_ID = "vidisave_download_progress"
    const val CHANNEL_COMPLETE_ID = "vidisave_download_complete"
    const val FOREGROUND_NOTIFICATION_ID = 1001
    const val EXTRA_OPEN_MEDIA_ID = "extra_open_media_id"
    const val EXTRA_OPEN_HISTORY = "extra_open_history"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS_ID,
                context.getString(R.string.notif_channel_progress_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notif_channel_progress_desc)
                setShowBadge(false)
            }

            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE_ID,
                context.getString(R.string.notif_channel_complete_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_complete_desc)
                setShowBadge(true)
            }

            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(completeChannel)
        }
    }

    fun buildProgressNotification(
        context: Context,
        mediaId: Long,
        title: String,
        progress: Int,
        downloadedBytes: Long,
        totalBytes: Long,
        indeterminate: Boolean
    ): Notification {
        ensureChannels(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            mediaId.toInt(),
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(context, VideoDownloadService::class.java).apply {
            action = VideoDownloadService.ACTION_CANCEL_DOWNLOAD
            putExtra(VideoDownloadService.EXTRA_MEDIA_ID, mediaId)
        }
        val cancelPending = PendingIntent.getService(
            context,
            (mediaId + 5000).toInt(),
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = when {
            indeterminate -> context.getString(R.string.status_extracting)
            totalBytes > 0L -> "$progress% • ${MediaStorageHelper.formatFileSize(downloadedBytes)} / ${MediaStorageHelper.formatFileSize(totalBytes)}"
            else -> "${MediaStorageHelper.formatFileSize(downloadedBytes)} baixados"
        }

        return NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { context.getString(R.string.notif_downloading_title) })
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel),
                cancelPending
            )
            .build()
    }

    fun showCompletedNotification(
        context: Context,
        mediaId: Long,
        title: String,
        savedToGallery: Boolean
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val openPlayerIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_MEDIA_ID, mediaId)
        }
        val openPending = PendingIntent.getActivity(
            context,
            (2000 + mediaId).toInt(),
            openPlayerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (savedToGallery) {
            "Salvo na galeria e disponível offline. Toque para assistir."
        } else {
            context.getString(R.string.notif_completed_body)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.notif_completed_title) + ": " + title)
            .setContentText(bodyText)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        NotificationManagerCompat.from(context).notify((2000 + mediaId).toInt(), notification)
    }

    fun showFailedNotification(context: Context, mediaId: Long, errorMessage: String) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val openHistoryIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_HISTORY, true)
        }
        val openPending = PendingIntent.getActivity(
            context,
            (3000 + mediaId).toInt(),
            openHistoryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(R.string.notif_failed_title))
            .setContentText(errorMessage)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        NotificationManagerCompat.from(context).notify((3000 + mediaId).toInt(), notification)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
