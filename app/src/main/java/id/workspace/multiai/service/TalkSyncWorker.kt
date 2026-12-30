package id.workspace.multiai.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import id.workspace.multiai.MainActivity
import id.workspace.multiai.R
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkLocalDb
import id.workspace.multiai.core.WorkspaceStore
import java.util.concurrent.TimeUnit

class TalkSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = WorkspaceStore.getSettings(applicationContext)
        val cfg = settings.talkConfig
        if (cfg.workerUrl.isBlank() || cfg.encryptedToken.isBlank()) {
            return Result.success()
        }
        val token = SecureVault.decrypt(cfg.encryptedToken)
        if (token.isBlank()) return Result.success()

        val db = TalkLocalDb(applicationContext)
        val lastRev = db.getLastRev()
        val fp = TalkClient.fingerprint(cfg.workerUrl, token).getOrNull() ?: return Result.retry()
        if (fp.rev <= lastRev) return Result.success()

        val changes = TalkClient.fetchChanges(cfg.workerUrl, token, lastRev).getOrNull()
            ?: return Result.retry()
        db.applyChanges(changes)

        val incoming = changes.messages.filter {
            !it.sender.equals(cfg.displayName, ignoreCase = true) && it.deleted == 0
        }
        if (incoming.isNotEmpty()) {
            postNotification(applicationContext, incoming.last().sender, incoming.last().text)
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "muse_talk_periodic_sync"
        private const val CHANNEL_ID = "talk_messages_v2"
        private const val NOTIF_ID = 4201

        fun postNotification(context: Context, sender: String, body: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return
                }
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Slotra Talk Messages",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)

            val openIntent = Intent(context, MainActivity::class.java)
            val pi = PendingIntent.getActivity(
                context,
                10,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_fg)
                .setContentTitle("Slotra Talk · $sender")
                .setContentText(body.ifBlank { "Pesan baru di Slotra Talk" })
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(NOTIF_ID, notif)
        }

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<TalkSyncWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
