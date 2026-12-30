package id.workspace.multiai.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class IpCheckResult(
    val success: Boolean,
    val ip: String = "",
    val vpnActive: Boolean = false,
    val viaProxy: String = "",
    val errorMessage: String = ""
)

object NetworkUtils {
    private const val DEFAULT_IP_CHECK_URL = "https://api.ipify.org?format=json"

    fun resolveEffectiveProxy(slot: SlotItem, settings: AppSettings): ProxyConfig? {
        return when (slot.proxyMode) {
            SlotProxyMode.DIRECT -> null
            SlotProxyMode.CUSTOM -> if (slot.customProxy.isValid) slot.customProxy else null
            SlotProxyMode.INHERIT_GLOBAL -> if (settings.globalProxy.isValid) settings.globalProxy else null
        }
    }

    fun isVpnActive(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun buildOkHttpClient(
        proxy: ProxyConfig?,
        plainPassword: String,
        timeoutSeconds: Long = 20L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)

        if (proxy != null && proxy.isValid) {
            val type = when (proxy.protocol) {
                ProxyProtocol.HTTP -> Proxy.Type.HTTP
                ProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
            }
            builder.proxy(Proxy(type, InetSocketAddress(proxy.host, proxy.port)))
            if (proxy.protocol == ProxyProtocol.HTTP && proxy.username.isNotBlank()) {
                builder.proxyAuthenticator(Authenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) {
                        null
                    } else {
                        val cred = Credentials.basic(proxy.username, plainPassword)
                        response.request.newBuilder()
                            .header("Proxy-Authorization", cred)
                            .build()
                    }
                })
            }
        }
        return builder.build()
    }

    suspend fun checkExitIp(
        context: Context,
        proxy: ProxyConfig?,
        plainPassword: String,
        customIpCheckUrl: String
    ): IpCheckResult = withContext(Dispatchers.IO) {
        val vpn = isVpnActive(context)
        val url = customIpCheckUrl.trim().ifBlank { DEFAULT_IP_CHECK_URL }
        val viaLabel = proxy?.takeIf { it.isValid }?.shortLabel() ?: "Direct"

        runCatching {
            require(url.startsWith("https://")) { "IP check URL must start with https://" }
            val client = buildOkHttpClient(proxy, plainPassword, timeoutSeconds = 15L)
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}")
                }
                val body = resp.body?.string()?.trim().orEmpty()
                val parsedIp = parseIpFromResponse(body)
                if (parsedIp.isBlank()) error("Invalid IP response")
                IpCheckResult(
                    success = true,
                    ip = parsedIp,
                    vpnActive = vpn,
                    viaProxy = viaLabel
                )
            }
        }.getOrElse { err ->
            IpCheckResult(
                success = false,
                vpnActive = vpn,
                viaProxy = viaLabel,
                errorMessage = err.message ?: "Connection failed"
            )
        }
    }

    private fun parseIpFromResponse(body: String): String {
        if (body.startsWith("{")) {
            val obj = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            val ip = obj?.get("ip")?.jsonPrimitive?.content
            if (!ip.isNullOrBlank()) return ip.trim()
        }
        return body.lineSequence().firstOrNull()?.trim().orEmpty()
    }
}
