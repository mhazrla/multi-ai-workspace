package id.workspace.multiai.service

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkLocalDb
import id.workspace.multiai.core.WorkspaceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

object TalkSyncBus {
    @Volatile
    var isChatScreenActive: Boolean = false
    val incomingEvents = MutableSharedFlow<Long>(extraBufferCapacity = 16)

    fun notifyIncoming() {
        incomingEvents.tryEmit(System.currentTimeMillis())
    }
}

class SlotraFcmService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        serviceScope.launch {
            val settings = WorkspaceStore.getSettings(applicationContext)
            val cfg = settings.talkConfig
            val roomToken = SecureVault.decrypt(cfg.encryptedToken)
            if (cfg.workerUrl.isNotBlank() && roomToken.isNotBlank()) {
                TalkClient.registerDeviceToken(cfg.workerUrl, roomToken, token, cfg.displayName)
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(4_000L) {
                val settings = WorkspaceStore.getSettings(applicationContext)
                val cfg = settings.talkConfig
                val roomToken = SecureVault.decrypt(cfg.encryptedToken)
                if (cfg.workerUrl.isNotBlank() && roomToken.isNotBlank()) {
                    val db = TalkLocalDb(applicationContext)
                    val lastRev = db.getLastRev()
                    TalkClient.fetchChanges(cfg.workerUrl, roomToken, lastRev).onSuccess { delta ->
                        db.applyChanges(delta)
                    }
                }
            }
        }
        TalkSyncBus.notifyIncoming()
        if (!TalkSyncBus.isChatScreenActive) {
            val sender = message.data["sender"]
                ?: message.notification?.title?.removePrefix("Slotra Talk · ")
                ?: "Slotra Talk"
            val body = message.data["text"]
                ?: message.notification?.body
                ?: ""
            TalkSyncWorker.postNotification(applicationContext, sender, body)
        }
    }

    companion object {
        fun syncTokenIfConfigured(context: Context) {
            val hasFirebase = runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
            if (!hasFirebase) return

            runCatching {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
                    if (fcmToken.isNullOrBlank()) return@addOnSuccessListener
                    CoroutineScope(Dispatchers.IO).launch {
                        val settings = WorkspaceStore.getSettings(context.applicationContext)
                        val cfg = settings.talkConfig
                        val roomToken = SecureVault.decrypt(cfg.encryptedToken)
                        if (cfg.workerUrl.isNotBlank() && roomToken.isNotBlank()) {
                            TalkClient.registerDeviceToken(cfg.workerUrl, roomToken, fcmToken, cfg.displayName)
                        }
                    }
                }
            }
        }
    }
}
