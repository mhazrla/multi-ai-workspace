package id.workspace.multiai.service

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
import id.workspace.multiai.MainActivity
import id.workspace.multiai.R
import id.workspace.multiai.core.QuotaExceededException
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkLocalDb
import id.workspace.multiai.core.WorkspaceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class KeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
        startTalkPollingIfNeeded()
        return START_STICKY
    }

    override fun onDestroy() {
        pollJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTalkPollingIfNeeded() {
        val hasFcm = runCatching {
            com.google.firebase.FirebaseApp.getApps(applicationContext).isNotEmpty()
        }.getOrDefault(false)
        if (hasFcm) return

        if (pollJob?.isActive == true) return
        pollJob = serviceScope.launch {
            val db = TalkLocalDb(applicationContext)
            while (isActive) {
                runCatching {
                    val settings = WorkspaceStore.getSettings(applicationContext)
                    val cfg = settings.talkConfig
                    if (cfg.workerUrl.isNotBlank() && cfg.encryptedToken.isNotBlank()) {
                        val token = SecureVault.decrypt(cfg.encryptedToken)
                        if (token.isNotBlank()) {
                            val lastRev = db.getLastRev()
                            val fp = TalkClient.fingerprint(cfg.workerUrl, token).getOrNull()
                            if (fp != null && fp.rev > lastRev) {
                                val chRes = TalkClient.fetchChanges(cfg.workerUrl, token, lastRev)
                                chRes.onSuccess { changes ->
                                    db.applyChanges(changes)
                                    val incoming = changes.messages.filter {
                                        !it.sender.equals(cfg.displayName, ignoreCase = true) && it.deleted == 0
                                    }
                                    if (incoming.isNotEmpty()) {
                                        TalkSyncWorker.postNotification(
                                            applicationContext,
                                            incoming.last().sender,
                                            incoming.last().text
                                        )
                                    }
                                }.onFailure { err ->
                                    if (err is QuotaExceededException) return@launch
                                }
                            }
                        }
                    }
                }
                delay(20_000L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Workspace Keep-Alive",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps active AI workspace sessions warm in background"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Slotra")
            .setContentText("Keep-Alive aktif untuk menjaga sesi slot")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "workspace_keep_alive"
        private const val NOTIFICATION_ID = 4101

        fun start(context: Context) {
            val intent = Intent(context, KeepAliveService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }
    }
}
