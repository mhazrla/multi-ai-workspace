package id.workspace.multiai.core

import android.content.Context
import android.content.Intent
import id.workspace.multiai.slot.SlotPool1Activity
import id.workspace.multiai.slot.SlotPool2Activity
import id.workspace.multiai.slot.SlotPool3Activity
import id.workspace.multiai.slot.SlotPool4Activity
import id.workspace.multiai.slot.SlotPool5Activity
import id.workspace.multiai.slot.SlotPool6Activity

object PoolManager {
    const val MAX_POOL_SIZE = 6
    const val ACTION_CLOSE_POOL = "id.workspace.multiai.ACTION_CLOSE_POOL"
    const val EXTRA_POOL_INDEX = "pool_index"
    const val EXTRA_SLOT_ID = "slot_id"
    const val EXTRA_PROVIDER_ID = "provider_id"
    const val EXTRA_SLOT_NAME = "slot_name"
    const val EXTRA_DESKTOP_MODE = "desktop_mode"
    const val EXTRA_RESET_DATA = "reset_data"
    const val EXTRA_THEME_ID = "theme_id"
    const val EXTRA_LANG = "lang"

    const val EXTRA_PROXY_ENABLED = "proxy_enabled"
    const val EXTRA_PROXY_PROTOCOL = "proxy_protocol"
    const val EXTRA_PROXY_HOST = "proxy_host"
    const val EXTRA_PROXY_PORT = "proxy_port"
    const val EXTRA_PROXY_USER = "proxy_user"
    const val EXTRA_PROXY_PASS = "proxy_pass"
    const val EXTRA_IP_CHECK_URL = "ip_check_url"
    const val EXTRA_BROADCAST_JOB_ID = "broadcast_job_id"
    const val EXTRA_BROADCAST_PROMPT = "broadcast_prompt"

    private val poolActivities = listOf(
        SlotPool1Activity::class.java,
        SlotPool2Activity::class.java,
        SlotPool3Activity::class.java,
        SlotPool4Activity::class.java,
        SlotPool5Activity::class.java,
        SlotPool6Activity::class.java
    )

    fun openSlot(
        context: Context,
        slot: SlotItem,
        settings: AppSettings,
        resetData: Boolean = false,
        forceRestart: Boolean = false,
        broadcastJobId: String? = null,
        broadcastPrompt: String? = null
    ): Int {
        val leases = WorkspaceStore.readAllPoolLeases(context)
        val existing = leases.firstOrNull { it.slotId == slot.slotId }
        val poolIndex = if (existing != null) {
            if (forceRestart) {
                closePoolProcess(context, existing.poolIndex)
            }
            existing.poolIndex
        } else {
            val usedPools = leases.map { it.poolIndex }.toSet()
            val freePool = (1..MAX_POOL_SIZE).firstOrNull { it !in usedPools }
            if (freePool != null) {
                freePool
            } else {
                // Evict least-recently-active pool process so we stay within 6 live processes
                val lru = leases.minByOrNull { it.lastActiveAt }?.poolIndex ?: 1
                closePoolProcess(context, lru)
                lru
            }
        }

        val effectiveProxy = NetworkUtils.resolveEffectiveProxy(slot, settings)
        val plainPassword = if (effectiveProxy != null && effectiveProxy.encryptedPassword.isNotBlank()) {
            SecureVault.decrypt(effectiveProxy.encryptedPassword)
        } else {
            ""
        }

        val now = System.currentTimeMillis()
        WorkspaceStore.writePoolLease(
            context,
            PoolLease(
                poolIndex = poolIndex,
                slotId = slot.slotId,
                providerId = slot.providerId,
                slotName = slot.name,
                startedAt = if (forceRestart) now else (existing?.startedAt ?: now),
                lastActiveAt = now
            )
        )

        val intent = Intent(context, poolActivities[poolIndex - 1]).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (resetData || forceRestart) {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            putExtra(EXTRA_POOL_INDEX, poolIndex)
            putExtra(EXTRA_SLOT_ID, slot.slotId)
            putExtra(EXTRA_PROVIDER_ID, slot.providerId)
            putExtra(EXTRA_SLOT_NAME, slot.name)
            putExtra(EXTRA_DESKTOP_MODE, slot.desktopMode)
            putExtra(EXTRA_RESET_DATA, resetData)
            putExtra(EXTRA_THEME_ID, settings.themeId.name)
            putExtra(EXTRA_LANG, settings.language.name)

            putExtra(EXTRA_PROXY_ENABLED, effectiveProxy != null)
            putExtra(EXTRA_PROXY_PROTOCOL, effectiveProxy?.protocol?.name ?: ProxyProtocol.HTTP.name)
            putExtra(EXTRA_PROXY_HOST, effectiveProxy?.host ?: "")
            putExtra(EXTRA_PROXY_PORT, effectiveProxy?.port ?: 8080)
            putExtra(EXTRA_PROXY_USER, effectiveProxy?.username ?: "")
            putExtra(EXTRA_PROXY_PASS, plainPassword)
            putExtra(EXTRA_IP_CHECK_URL, settings.ipCheckUrl)
            if (!broadcastJobId.isNullOrBlank() && !broadcastPrompt.isNullOrBlank()) {
                putExtra(EXTRA_BROADCAST_JOB_ID, broadcastJobId)
                putExtra(EXTRA_BROADCAST_PROMPT, broadcastPrompt)
            }
        }
        context.startActivity(intent)
        return poolIndex
    }

    fun closePoolProcess(context: Context, poolIndex: Int) {
        WorkspaceStore.clearPoolLease(context, poolIndex)
        val intent = Intent(ACTION_CLOSE_POOL).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_POOL_INDEX, poolIndex)
        }
        context.sendBroadcast(intent)
    }

    fun closeAllPoolProcesses(context: Context) {
        for (i in 1..MAX_POOL_SIZE) {
            closePoolProcess(context, i)
        }
    }
}
