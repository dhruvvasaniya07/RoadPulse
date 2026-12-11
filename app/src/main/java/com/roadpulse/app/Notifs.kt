package com.roadpulse.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo

object Notifs {
    const val CH_REC = "recording"
    const val CH_UP = "uploads"
    const val CH_RESULT = "results"
    const val ID_REC = 1001
    const val ID_UPLOAD = 1002

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REC, "Recording", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "Shown while RoadPulse is recording a trip" })
        nm.createNotificationChannel(NotificationChannel(CH_UP, "Uploads", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "Progress of video uploads" })
        nm.createNotificationChannel(NotificationChannel(CH_RESULT, "Trip results", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Tells you when a trip has been analysed" })
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun recording(ctx: Context, text: String): Notification {
        val stop = PendingIntent.getService(ctx, 1, Intent(ctx, RecordingService::class.java).setAction(RecordingService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(ctx, CH_REC)
            .setSmallIcon(R.drawable.ic_videocam).setContentTitle("RoadPulse is recording").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp(ctx))
            .addAction(R.drawable.ic_stop_circle, "Stop", stop).setCategory(NotificationCompat.CATEGORY_SERVICE).build()
    }

    fun uploadInfo(ctx: Context, text: String): ForegroundInfo {
        val n = NotificationCompat.Builder(ctx, CH_UP)
            .setSmallIcon(R.drawable.ic_cloud_upload).setContentTitle("RoadPulse upload").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp(ctx)).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID_UPLOAD, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(ID_UPLOAD, n)
    }

    /** A normal notification (not the ongoing one). Silently skipped if the user has not allowed notifications. */
    fun result(ctx: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val n = NotificationCompat.Builder(ctx, CH_RESULT).setSmallIcon(R.drawable.ic_verified).setContentTitle(title)
            .setContentText(text).setAutoCancel(true).setContentIntent(openApp(ctx)).build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) { /* permission revoked */ }
    }
}
