package id.workspace.multiai.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class TalkLocalDb(context: Context) : SQLiteOpenHelper(context, "muse_talk_cache.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS messages (
                id INTEGER PRIMARY KEY,
                cid TEXT,
                room TEXT NOT NULL,
                sender TEXT NOT NULL,
                recipient TEXT NOT NULL,
                kind TEXT NOT NULL,
                text TEXT NOT NULL,
                reply_to INTEGER,
                mentions TEXT NOT NULL,
                payload TEXT NOT NULL,
                pinned INTEGER NOT NULL,
                deleted INTEGER NOT NULL,
                rev INTEGER NOT NULL,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS members (
                name TEXT PRIMARY KEY,
                role TEXT NOT NULL,
                divisi TEXT NOT NULL,
                status_kind TEXT NOT NULL,
                status_text TEXT NOT NULL,
                last_seen TEXT,
                rev INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS stok (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                status TEXT NOT NULL,
                owner TEXT NOT NULL,
                note TEXT NOT NULL,
                rev INTEGER NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS votes (
                message_id INTEGER NOT NULL,
                member TEXT NOT NULL,
                option_index INTEGER NOT NULL,
                PRIMARY KEY (message_id, member)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_room_deleted ON messages(room, deleted, id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rooms (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                color TEXT NOT NULL,
                assigned_members TEXT NOT NULL,
                deleted INTEGER NOT NULL,
                rev INTEGER NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_room_deleted ON messages(room, deleted, id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rooms (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                color TEXT NOT NULL,
                assigned_members TEXT NOT NULL,
                deleted INTEGER NOT NULL,
                rev INTEGER NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    fun getLastRev(): Long {
        readableDatabase.rawQuery("SELECT value FROM meta WHERE key = 'last_rev'", null).use { c ->
            return if (c.moveToFirst()) c.getString(0).toLongOrNull() ?: 0L else 0L
        }
    }

    fun applyChanges(changes: TalkChangesResponse) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            changes.messages.forEach { m ->
                val cv = ContentValues().apply {
                    put("id", m.id)
                    put("cid", m.cid)
                    put("room", m.room)
                    put("sender", m.sender)
                    put("recipient", m.recipient)
                    put("kind", m.kind)
                    put("text", m.text)
                    if (m.replyTo != null) put("reply_to", m.replyTo) else putNull("reply_to")
                    put("mentions", m.mentions)
                    put("payload", m.payload)
                    put("pinned", m.pinned)
                    put("deleted", m.deleted)
                    put("rev", m.rev)
                    put("created_at", m.createdAt)
                    put("updated_at", m.updatedAt)
                }
                db.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            changes.members.forEach { mb ->
                val cv = ContentValues().apply {
                    put("name", mb.name)
                    put("role", mb.role)
                    put("divisi", mb.divisi)
                    put("status_kind", mb.statusKind)
                    put("status_text", mb.statusText)
                    put("last_seen", mb.lastSeen ?: "")
                    put("rev", mb.rev)
                }
                db.insertWithOnConflict("members", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            changes.stok.forEach { st ->
                val cv = ContentValues().apply {
                    put("id", st.id)
                    put("title", st.title)
                    put("status", st.status)
                    put("owner", st.owner)
                    put("note", st.note)
                    put("rev", st.rev)
                    put("updated_at", st.updatedAt)
                }
                db.insertWithOnConflict("stok", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            changes.votes.forEach { v ->
                val cv = ContentValues().apply {
                    put("message_id", v.messageId)
                    put("member", v.member)
                    put("option_index", v.optionIndex)
                }
                db.insertWithOnConflict("votes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            changes.rooms.forEach { r ->
                val cv = ContentValues().apply {
                    put("id", r.id)
                    put("title", r.title)
                    put("color", r.color)
                    put("assigned_members", r.assignedMembers)
                    put("deleted", r.deleted)
                    put("rev", r.rev)
                    put("updated_at", r.updatedAt)
                }
                db.insertWithOnConflict("rooms", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val metaCv = ContentValues().apply {
                put("key", "last_rev")
                put("value", changes.rev.toString())
            }
            db.insertWithOnConflict("meta", null, metaCv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getMessages(room: String): List<TalkMessage> {
        val list = mutableListOf<TalkMessage>()
        readableDatabase.rawQuery(
            "SELECT id,cid,room,sender,recipient,kind,text,reply_to,mentions,payload,pinned,deleted,rev,created_at,updated_at FROM messages WHERE room = ? AND deleted = 0 ORDER BY id ASC",
            arrayOf(room)
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TalkMessage(
                        id = c.getLong(0),
                        cid = c.getString(1) ?: "",
                        room = c.getString(2),
                        sender = c.getString(3),
                        recipient = c.getString(4),
                        kind = c.getString(5),
                        text = c.getString(6),
                        replyTo = if (c.isNull(7)) null else c.getLong(7),
                        mentions = c.getString(8),
                        payload = c.getString(9),
                        pinned = c.getInt(10),
                        deleted = c.getInt(11),
                        rev = c.getLong(12),
                        createdAt = c.getString(13),
                        updatedAt = c.getString(14)
                    )
                )
            }
        }
        return list
    }

    fun getLastMessagePerRoom(): Map<String, TalkMessage> {
        val map = mutableMapOf<String, TalkMessage>()
        readableDatabase.rawQuery(
            """
            SELECT id,cid,room,sender,recipient,kind,text,reply_to,mentions,payload,pinned,deleted,rev,created_at,updated_at
            FROM messages
            WHERE id IN (SELECT MAX(id) FROM messages WHERE deleted = 0 GROUP BY room)
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val msg = TalkMessage(
                    id = c.getLong(0),
                    cid = c.getString(1) ?: "",
                    room = c.getString(2),
                    sender = c.getString(3),
                    recipient = c.getString(4),
                    kind = c.getString(5),
                    text = c.getString(6),
                    replyTo = if (c.isNull(7)) null else c.getLong(7),
                    mentions = c.getString(8),
                    payload = c.getString(9),
                    pinned = c.getInt(10),
                    deleted = c.getInt(11),
                    rev = c.getLong(12),
                    createdAt = c.getString(13),
                    updatedAt = c.getString(14)
                )
                map[msg.room] = msg
            }
        }
        return map
    }

    fun getVotesMap(): Map<Long, List<TalkVote>> {
        val map = mutableMapOf<Long, MutableList<TalkVote>>()
        readableDatabase.rawQuery("SELECT message_id, member, option_index FROM votes", null).use { c ->
            while (c.moveToNext()) {
                val msgId = c.getLong(0)
                val v = TalkVote(messageId = msgId, member = c.getString(1), optionIndex = c.getInt(2))
                map.getOrPut(msgId) { mutableListOf() }.add(v)
            }
        }
        return map
    }

    fun getMembers(): List<TalkMember> {
        val list = mutableListOf<TalkMember>()
        readableDatabase.rawQuery(
            "SELECT name,role,divisi,status_kind,status_text,last_seen,rev FROM members ORDER BY name ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TalkMember(
                        name = c.getString(0),
                        role = c.getString(1),
                        divisi = c.getString(2),
                        statusKind = c.getString(3),
                        statusText = c.getString(4),
                        lastSeen = c.getString(5),
                        rev = c.getLong(6)
                    )
                )
            }
        }
        return list
    }

    fun getStok(): List<TalkStokItem> {
        val list = mutableListOf<TalkStokItem>()
        readableDatabase.rawQuery(
            "SELECT id,title,status,owner,note,rev,updated_at FROM stok ORDER BY updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TalkStokItem(
                        id = c.getString(0),
                        title = c.getString(1),
                        status = c.getString(2),
                        owner = c.getString(3),
                        note = c.getString(4),
                        rev = c.getLong(5),
                        updatedAt = c.getString(6)
                    )
                )
            }
        }
        return list
    }

    fun deleteStokLocal(id: String) {
        writableDatabase.delete("stok", "id = ?", arrayOf(id))
    }

    fun hasSyncedRooms(): Boolean {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM rooms", null).use { c ->
            return c.moveToFirst() && c.getInt(0) > 0
        }
    }

    fun replaceRooms(rooms: List<TalkRoom>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("rooms", null, null)
            rooms.forEach { r ->
                val cv = ContentValues().apply {
                    put("id", r.id)
                    put("title", r.title)
                    put("color", r.color)
                    put("assigned_members", r.assignedMembers)
                    put("deleted", r.deleted)
                    put("rev", r.rev)
                    put("updated_at", r.updatedAt)
                }
                db.insertWithOnConflict("rooms", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getRooms(): List<TalkRoom> {
        val list = mutableListOf<TalkRoom>()
        readableDatabase.rawQuery(
            "SELECT id,title,color,assigned_members,deleted,rev,updated_at FROM rooms WHERE deleted = 0 ORDER BY CASE WHEN id = 'utama' THEN 0 ELSE 1 END, id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TalkRoom(
                        id = c.getString(0),
                        title = c.getString(1),
                        color = c.getString(2),
                        assignedMembers = c.getString(3),
                        deleted = c.getInt(4),
                        rev = c.getLong(5),
                        updatedAt = c.getString(6)
                    )
                )
            }
        }
        return if (list.isNotEmpty()) list else listOf(
            TalkRoom(id = "utama", title = "Ruang Utama", color = "#059669"),
            TalkRoom(id = "konten", title = "Divisi Konten", color = "#4F46E5"),
            TalkRoom(id = "teknis", title = "Divisi Teknis", color = "#0891B2")
        )
    }
}
