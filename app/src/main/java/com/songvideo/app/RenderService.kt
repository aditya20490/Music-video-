package com.songvideo.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps a render alive when the person leaves the app (home button, another app, screen off, even swiping the app away).
 *
 * It does NOT render anything itself. The renderers keep running on their own threads exactly as before. This service only
 * (1) makes Android treat the app as "doing visible work" (foreground service, with a progress notification), so the process is
 * not frozen or killed, and (2) holds a CPU wake lock so the processor does not sleep with the screen off (that would slow the render).
 *
 * Use from an activity (always with applicationContext, the activity may be gone by the end):
 *   RenderService.begin(ctx, "Making your video")      // before starting the render thread
 *   RenderService.progress(ctx, stage, pct)             // from the progress callback (any thread)
 *   RenderService.end(ctx, ok, text, uriOrNull)         // when the render is over (success or failure)
 * `RenderService.busy` tells a new screen that a render is still running.
 */
class RenderService : Service() {

    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        // Must be called within a few seconds of startForegroundService, so it comes first.
        startForeground(ID_PROGRESS, build(this, title, lastStage, lastPct), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (wake == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "songvideo:render").apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)   // safety limit: 12 hours
            }
        }
        if (!busy) {   // the render already ended before this service got going
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { wake?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
        wake = null
        super.onDestroy()
    }

    companion object {
        private const val CH_PROGRESS = "render_progress"
        private const val CH_DONE = "render_done"
        private const val ID_PROGRESS = 4711
        private const val ID_DONE = 4712

        @Volatile var busy = false
            private set
        @Volatile private var title = "Making your video"
        @Volatile private var lastStage = "Starting"
        @Volatile private var lastPct = 0
        @Volatile private var lastNotifyMs = 0L

        fun begin(ctx: Context, title: String) {
            this.title = title
            lastStage = "Starting"
            lastPct = 0
            lastNotifyMs = 0L
            busy = true
            ensureChannels(ctx)
            try {
                nm(ctx).cancel(ID_DONE)
                ctx.startForegroundService(Intent(ctx, RenderService::class.java))
            } catch (_: Throwable) {
                // If Android refuses (should not happen: we start from a visible screen), the render still runs, just not protected.
            }
        }

        fun progress(ctx: Context, stage: String, pct: Int) {
            if (!busy) return
            val now = System.currentTimeMillis()
            val changed = stage != lastStage || pct != lastPct
            lastStage = stage
            lastPct = pct
            if (!changed || (now - lastNotifyMs < 700 && pct < 100)) return   // Android dislikes too many updates
            lastNotifyMs = now
            try { nm(ctx).notify(ID_PROGRESS, build(ctx, title, stage, pct)) } catch (_: Throwable) {}
        }

        fun end(ctx: Context, ok: Boolean, text: String, uri: Uri?) {
            busy = false
            try { ctx.stopService(Intent(ctx, RenderService::class.java)) } catch (_: Throwable) {}
            try {
                val n = nm(ctx)
                n.cancel(ID_PROGRESS)
                val open: PendingIntent = if (ok && uri != null) {
                    val v = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    PendingIntent.getActivity(ctx, 1, v, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                } else openApp(ctx)
                val b = Notification.Builder(ctx, CH_DONE)
                    .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
                    .setContentTitle(if (ok) "Your video is ready" else "Video could not be made")
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(open)
                n.notify(ID_DONE, b.build())
            } catch (_: Throwable) {}
        }

        private fun nm(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private fun ensureChannels(ctx: Context) {
            val n = nm(ctx)
            if (n.getNotificationChannel(CH_PROGRESS) == null) {
                n.createNotificationChannel(
                    NotificationChannel(CH_PROGRESS, "Video rendering progress", NotificationManager.IMPORTANCE_LOW)
                )
            }
            if (n.getNotificationChannel(CH_DONE) == null) {
                n.createNotificationChannel(
                    NotificationChannel(CH_DONE, "Video finished", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
        }

        private fun openApp(ctx: Context): PendingIntent {
            val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: Intent()
            return PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun build(ctx: Context, title: String, stage: String, pct: Int): Notification {
            val b = Notification.Builder(ctx, CH_PROGRESS)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle(title)
                .setContentText("$stage $pct%")
                .setProgress(100, pct.coerceIn(0, 100), false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(openApp(ctx))
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            return b.build()
        }
    }
}
