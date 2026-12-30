package id.workspace.multiai.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class AutoProxyResult(
    val success: Boolean,
    val proxy: ProxyConfig? = null,
    val exitIp: String = "",
    val latencyMs: Long = 0L,
    val testedCount: Int = 0,
    val errorMessage: String = ""
)

object ProxyFetcher {
    val SUPPORTED_COUNTRIES = listOf("SG", "US", "JP", "DE", "NL", "GB", "ID", "ALL")

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchAndSelectFastest(
        context: Context,
        countryCode: String,
        protocol: ProxyProtocol,
        customIpCheckUrl: String
    ): AutoProxyResult = withContext(Dispatchers.IO) {
        val candidates = fetchCandidates(countryCode, protocol).take(8)
        if (candidates.isEmpty()) {
            return@withContext AutoProxyResult(
                success = false,
                errorMessage = "No proxy candidates found for $countryCode (${protocol.name})"
            )
        }

        val tested = coroutineScope {
            candidates.map { candidate ->
                async {
                    val start = System.currentTimeMillis()
                    val ipRes = NetworkUtils.checkExitIp(
                        context = context,
                        proxy = candidate,
                        plainPassword = "",
                        customIpCheckUrl = customIpCheckUrl
                    )
                    val elapsed = System.currentTimeMillis() - start
                    Triple(candidate, ipRes, elapsed)
                }
            }.awaitAll()
        }

        val fastest = tested
            .filter { it.second.success }
            .minByOrNull { it.third }

        if (fastest != null) {
            AutoProxyResult(
                success = true,
                proxy = fastest.first,
                exitIp = fastest.second.ip,
                latencyMs = fastest.third,
                testedCount = tested.size
            )
        } else {
            AutoProxyResult(
                success = false,
                testedCount = tested.size,
                errorMessage = "All ${tested.size} tested proxies timed out or failed"
            )
        }
    }

    private fun fetchCandidates(countryCode: String, protocol: ProxyProtocol): List<ProxyConfig> {
        val protoParam = if (protocol == ProxyProtocol.SOCKS5) "socks5" else "http"
        val countryParam = if (countryCode == "ALL") "all" else countryCode

        // 1. ProxyScrape plain text list
        val proxyScrapeUrl =
            "https://api.proxyscrape.com/v2/?request=displayproxies&protocol=$protoParam&timeout=5000&country=$countryParam&ssl=all&anonymity=all"
        val list1 = runCatching {
            val req = Request.Builder().url(proxyScrapeUrl).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList()
                else resp.body?.string().orEmpty()
                    .lineSequence()
                    .mapNotNull { line -> parseHostPort(line.trim(), protocol) }
                    .toList()
            }
        }.getOrDefault(emptyList())

        if (list1.isNotEmpty()) return list1

        // 2. Fallback: GeoNode JSON API
        val countryFilter = if (countryCode == "ALL") "" else "&country=$countryCode"
        val geoUrl =
            "https://proxylist.geonode.com/api/proxy-list?limit=15&page=1&sort_by=lastChecked&sort_type=desc&protocols=$protoParam$countryFilter"
        return runCatching {
            val req = Request.Builder().url(geoUrl).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList()
                else {
                    val body = resp.body?.string().orEmpty()
                    val data = Json.parseToJsonElement(body).jsonObject["data"]?.jsonArray
                        ?: return@use emptyList()
                    data.mapNotNull { el ->
                        val obj = el.jsonObject
                        val ip = obj["ip"]?.jsonPrimitive?.content ?: return@mapNotNull null
                        val port = obj["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: return@mapNotNull null
                        ProxyConfig(
                            enabled = true,
                            protocol = protocol,
                            host = ip,
                            port = port
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseHostPort(line: String, protocol: ProxyProtocol): ProxyConfig? {
        val parts = line.split(':')
        if (parts.size != 2) return null
        val host = parts[0].trim()
        val port = parts[1].trim().toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null
        return ProxyConfig(enabled = true, protocol = protocol, host = host, port = port)
    }
}
