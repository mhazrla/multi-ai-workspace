package id.workspace.multiai.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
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
            it.sender != cfg.displayName && it.deleted == 0
        }
        if (incoming.isNotEmpty()) {
            postNotification(incoming.last().sender, incoming.last().text)
        }
        return Result.success()
    }

    private fun postNotification(sender: String, body: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Muse Talk Messages",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        nm.createNotificationChannel(channel)

        val openIntent = Intent(applicationContext, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            applicationContext,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Slotra Talk · $sender")
            .setContentText(body.ifBlank { "Pesan baru di Muse Talk" })
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(NOTIF_ID, notif)
    }

    companion object {
        private const val WORK_NAME = "muse_talk_periodic_sync"
        private const val CHANNEL_ID = "talk_messages"
        private const val NOTIF_ID = 4201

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
