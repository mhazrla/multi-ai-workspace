package id.workspace.multiai.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TalkHealthStatus(
    val ok: Boolean = false,
    val version: Int = 0,
    val service: String = ""
)

@Serializable
data class TalkFingerprint(
    val ok: Boolean = false,
    val rev: Long = 0L,
    val seq: Long = 0L,
    val messages: Int = 0,
    val members: Int = 0,
    val stok: Int = 0,
    val actor: String = "",
    val role: String = "member"
)

@Serializable
data class TalkMessage(
    val id: Long = 0L,
    val cid: String = "",
    val room: String = "utama",
    val sender: String = "",
    val recipient: String = "semua",
    val kind: String = "text", // text | poll | approval
    val text: String = "",
    @SerialName("reply_to") val replyTo: Long? = null,
    val mentions: String = "[]",
    val payload: String = "{}",
    val pinned: Int = 0,
    val deleted: Int = 0,
    val rev: Long = 0L,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class TalkMember(
    val name: String = "",
    val role: String = "member",
    val divisi: String = "",
    @SerialName("status_kind") val statusKind: String = "",
    @SerialName("status_text") val statusText: String = "",
    @SerialName("last_seen") val lastSeen: String? = null,
    val rev: Long = 0L
)

@Serializable
data class TalkStokItem(
    val id: String = "",
    val title: String = "",
    val status: String = "",
    val owner: String = "",
    val note: String = "",
    val rev: Long = 0L,
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class TalkReaction(
    @SerialName("message_id") val messageId: Long = 0L,
    val member: String = "",
    val emoji: String = "",
    val rev: Long = 0L
)

@Serializable
data class TalkVote(
    @SerialName("message_id") val messageId: Long = 0L,
    val member: String = "",
    @SerialName("option_index") val optionIndex: Int = 0,
    val rev: Long = 0L
)

@Serializable
data class TalkRoom(
    val id: String = "",
    val title: String = "",
    val color: String = "#059669",
    @SerialName("assigned_members") val assignedMembers: String = "[]",
    val deleted: Int = 0,
    val rev: Long = 0L,
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class TalkChangesResponse(
    val ok: Boolean = false,
    val rev: Long = 0L,
    val messages: List<TalkMessage> = emptyList(),
    val members: List<TalkMember> = emptyList(),
    val stok: List<TalkStokItem> = emptyList(),
    val reactions: List<TalkReaction> = emptyList(),
    val votes: List<TalkVote> = emptyList(),
    val rooms: List<TalkRoom> = emptyList()
)
