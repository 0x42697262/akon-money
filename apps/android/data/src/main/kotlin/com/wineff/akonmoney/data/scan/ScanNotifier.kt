package com.wineff.akonmoney.data.scan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.wineff.akonmoney.data.R
import com.wineff.akonmoney.domain.scan.ScanNotifications

class ScanNotifier(context: Context) : ScanNotifications {
    private val appContext = context.applicationContext
    private val manager: NotificationManager? = appContext.getSystemService(NotificationManager::class.java)

    override fun ready(rows: Int) {
        post(appContext.resources.getQuantityString(R.plurals.scan_notification_ready, rows, rows), REVIEW)
    }

    override fun failed() {
        post(appContext.getString(R.string.scan_notification_failed), HOME)
    }

    override fun clear() {
        manager?.cancel(NOTIFICATION_ID)
    }

    private fun post(text: String, target: String) {
        val manager = manager?.takeIf { allowed() } ?: return
        val launch = launchIntent(target) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.scan_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val pending =
            PendingIntent.getActivity(
                appContext,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            Notification.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(appContext.applicationInfo.icon)
                .setContentTitle(appContext.getString(R.string.scan_notification_title))
                .setContentText(text)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun launchIntent(target: String): Intent? =
        appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN, target)
        }

    private fun allowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val EXTRA_OPEN = "com.wineff.akonmoney.open"
        const val REVIEW = "scan-review"
        const val HOME = "home"
        private const val CHANNEL_ID = "scan"
        private const val NOTIFICATION_ID = 4101
    }
}
