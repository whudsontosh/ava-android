package io.github.whudsontosh.ava

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.serialization.json.JsonElement
import java.util.concurrent.TimeUnit

/**
 * Ava's notifications. Ava on the PC can't use Google's push service for an app anyone can install, so this app
 * collects them itself: at once while it's connected (on screen, or with "Stay connected" on), otherwise by
 * checking every 15 minutes or so.
 */
object Notify {
    const val CH_AVA = "ava"
    const val CH_LIVE = "live"

    private fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(ctx: Context, tab: String): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("tab", tab)
        return PendingIntent.getActivity(ctx, tab.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** One notice from the PC: {seq, title, body, tag, url}. Each is shown once. */
    fun show(ctx: Context, n: JsonElement) {
        val prefs = AvaApp.app.prefs
        val seq = n["seq"].long
        if (seq != 0L && seq <= prefs.noticeSeq) return
        if (seq > prefs.noticeSeq) prefs.noticeSeq = seq
        if (AvaApp.app.visible || !allowed(ctx)) return
        val tab = Regex("#(\\w+)").find(n["url"].str)?.groupValues?.get(1) ?: "home"
        val b = NotificationCompat.Builder(ctx, CH_AVA)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(n["title"].str.ifEmpty { "Ava" })
            .setContentText(n["body"].str)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n["body"].str))
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx, tab))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        try { NotificationManagerCompat.from(ctx).notify(n["tag"].str.ifEmpty { "n$seq" }, 1, b.build()) } catch (_: SecurityException) {}
    }

    /** Ava is asking "Allow …?" while the app is in the background. */
    fun confirm(ctx: Context, c: JsonElement) {
        if (!allowed(ctx)) return
        val b = NotificationCompat.Builder(ctx, CH_AVA)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(c["title"].str.ifEmpty { "Ava is asking" })
            .setContentText(c["detail"].str.ifEmpty { "Open Ava to answer." })
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx, "ask"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        try { NotificationManagerCompat.from(ctx).notify("confirm-${c["id"].str}", 1, b.build()) } catch (_: SecurityException) {}
    }

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("ava-check", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Catches up on notices missed while not connected. */
    suspend fun catchUp(ctx: Context) {
        val app = AvaApp.app
        if (!app.prefs.paired) return
        val r = app.pc.get("/api/notifications?since=${app.prefs.noticeSeq}")
        // The first check after pairing only learns where the list is: old notices aren't news.
        if (app.prefs.noticeSeq == 0L) { app.prefs.noticeSeq = r["seq"].long; return }
        for (n in r["items"].list) show(ctx, n)
    }
}

class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try { Notify.catchUp(applicationContext) } catch (_: Exception) {}
        try { AvaApp.app.notes.syncNow() } catch (_: Exception) {}
        try { io.github.whudsontosh.ava.study.Study.refresh(applicationContext) } catch (_: Exception) {}
        return Result.success()
    }
}

/** "Stay connected": keeps the event stream open with a quiet ongoing notification. */
class LiveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    private var holding = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n: Notification = NotificationCompat.Builder(this, Notify.CH_LIVE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Connected to your PC")
            .setContentText("Ava's notifications arrive at once. Turn this off in the app's Home tab.")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
        if (!holding) { holding = true; AvaApp.app.pc.want() }
        return START_STICKY
    }

    override fun onDestroy() { if (holding) { holding = false; AvaApp.app.pc.release() }; super.onDestroy() }

    companion object {
        fun start(ctx: Context) { try { ContextCompat.startForegroundService(ctx, Intent(ctx, LiveService::class.java)) } catch (_: Exception) {} }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LiveService::class.java)) }
    }
}
