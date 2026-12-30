package id.workspace.multiai.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

class QuotaExceededException : Exception("Cloudflare Worker/D1 daily quota exceeded")

object TalkClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun cleanBase(url: String): String = url.trim().trimEnd('/')

    private fun executeJson(
        method: String,
        url: String,
        token: String? = null,
        bodyJson: String? = null
    ): String {
        require(url.startsWith("https://")) { "Worker URL must start with https://" }
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }
        when (method) {
            "GET" -> reqBuilder.get()
            "DELETE" -> reqBuilder.delete()
            "POST" -> reqBuilder.post((bodyJson ?: "{}").toRequestBody(jsonMedia))
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 429) throw QuotaExceededException()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $raw")
            return raw
        }
    }

    suspend fun testConnection(workerUrl: String, token: String): Result<TalkFingerprint> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = cleanBase(workerUrl)
                require(base.startsWith("https://")) { "Worker URL must start with https://" }
                val healthRaw = executeJson("GET", "$base/health")
                val health = json.decodeFromString<TalkHealthStatus>(healthRaw)
                require(health.ok) { "Worker /health returned ok=false" }

                val fpRaw = executeJson("GET", "$base/fingerprint", token)
                json.decodeFromString<TalkFingerprint>(fpRaw)
            }
        }

    suspend fun fingerprint(workerUrl: String, token: String): Result<TalkFingerprint> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = executeJson("GET", "${cleanBase(workerUrl)}/fingerprint", token)
                json.decodeFromString<TalkFingerprint>(raw)
            }
        }

    suspend fun fetchChanges(
        workerUrl: String,
        token: String,
        sinceRev: Long
    ): Result<TalkChangesResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = executeJson(
                "GET",
                "${cleanBase(workerUrl)}/changes?since_rev=$sinceRev&limit=100",
                token
            )
            json.decodeFromString<TalkChangesResponse>(raw)
        }
    }

    suspend fun sendMessage(
        workerUrl: String,
        token: String,
        sender: String,
        room: String,
        text: String,
        mentions: List<String> = emptyList(),
        kind: String = "text",
        extraPayload: JsonObject? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val obj = buildJsonObject {
                put("cid", "$sender-${UUID.randomUUID()}")
                put("from", sender)
                put("to", "semua")
                put("room", room)
                put("kind", kind)
                put("text", text)
                put("mentions", JsonArray(mentions.map { JsonPrimitive(it) }))
                extraPayload?.forEach { (k, v) -> put(k, v) }
            }
            executeJson("POST", "${cleanBase(workerUrl)}/messages", token, json.encodeToString(obj))
            Unit
        }
    }

    suspend fun votePoll(
        workerUrl: String,
        token: String,
        messageId: Long,
        optionIndex: Int
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = """{"optionIndex":$optionIndex}"""
            executeJson("POST", "${cleanBase(workerUrl)}/messages/$messageId/vote", token, body)
            Unit
        }
    }

    suspend fun decideApproval(
        workerUrl: String,
        token: String,
        messageId: Long,
        approved: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val decision = if (approved) "approved" else "rejected"
            val body = """{"decision":"$decision"}"""
            executeJson("POST", "${cleanBase(workerUrl)}/messages/$messageId/approve", token, body)
            Unit
        }
    }

    suspend fun toggleReaction(
        workerUrl: String,
        token: String,
        messageId: Long,
        emoji: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = buildJsonObject { put("emoji", emoji) }
            executeJson("POST", "${cleanBase(workerUrl)}/messages/$messageId/react", token, json.encodeToString(body))
            Unit
        }
    }

    suspend fun upsertStok(
        workerUrl: String,
        token: String,
        id: String?,
        title: String,
        status: String,
        owner: String,
        note: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val obj = buildJsonObject {
                if (!id.isNullOrBlank()) put("id", id)
                put("title", title)
                put("status", status)
                put("owner", owner)
                put("note", note)
            }
            executeJson("POST", "${cleanBase(workerUrl)}/stok", token, json.encodeToString(obj))
            Unit
        }
    }

    suspend fun deleteStok(workerUrl: String, token: String, id: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson("DELETE", "${cleanBase(workerUrl)}/stok/$id", token)
                Unit
            }
        }

    suspend fun registerDeviceToken(
        workerUrl: String,
        token: String,
        fcmToken: String,
        memberName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = buildJsonObject {
                put("token", fcmToken)
                put("member", memberName)
                put("platform", "android")
            }
            executeJson("POST", "${cleanBase(workerUrl)}/devices", token, json.encodeToString(body))
            Unit
        }
    }

    @Serializable
    private data class TalkRoomsResponse(
        val ok: Boolean = false,
        val rooms: List<TalkRoom> = emptyList()
    )

    suspend fun fetchRooms(workerUrl: String, token: String): Result<List<TalkRoom>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = executeJson("GET", "${cleanBase(workerUrl)}/rooms", token)
                json.decodeFromString<TalkRoomsResponse>(raw).rooms
            }
        }

    suspend fun upsertRoom(
        workerUrl: String,
        token: String,
        id: String?,
        title: String,
        color: String,
        assignedMembers: List<String>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val obj = buildJsonObject {
                if (!id.isNullOrBlank()) put("id", id)
                put("title", title)
                put("color", color)
                put("assigned_members", JsonArray(assignedMembers.map { JsonPrimitive(it) }))
            }
            executeJson("POST", "${cleanBase(workerUrl)}/rooms", token, json.encodeToString(obj))
            Unit
        }
    }

    suspend fun deleteRoom(workerUrl: String, token: String, id: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson("DELETE", "${cleanBase(workerUrl)}/rooms/$id", token)
                Unit
            }
        }

    suspend fun upsertMember(
        workerUrl: String,
        token: String,
        name: String,
        role: String,
        divisi: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val obj = buildJsonObject {
                put("name", name)
                put("role", role)
                put("divisi", divisi)
            }
            executeJson("POST", "${cleanBase(workerUrl)}/members", token, json.encodeToString(obj))
            Unit
        }
    }
}
