package com.kvt.jarvis.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.kvt.jarvis.avatar.AvatarExpression

data class StoredMessage(
    val id: Long,
    val role: String,
    val text: String,
    val emotion: AvatarExpression,
    val timestampMs: Long
)

data class StoredFact(
    val id: Long,
    val content: String,
    val timestampMs: Long
)

/**
 * Local-only SQLite memory store for JARVIS conversation history and user facts.
 * Zero cloud upload; zero annotation-processor overhead.
 */
class MemoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "jarvis_memory.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                role TEXT NOT NULL,
                text TEXT NOT NULL,
                emotion TEXT NOT NULL,
                ts INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE facts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content TEXT NOT NULL,
                ts INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun addMessage(role: String, text: String, emotion: AvatarExpression): Long {
        val values = ContentValues().apply {
            put("role", role)
            put("text", text)
            put("emotion", emotion.name)
            put("ts", System.currentTimeMillis())
        }
        return writableDatabase.insert("messages", null, values)
    }

    fun getRecentMessages(limit: Int = 80): List<StoredMessage> {
        val out = mutableListOf<StoredMessage>()
        readableDatabase.rawQuery(
            "SELECT id, role, text, emotion, ts FROM messages ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val emo = runCatching { AvatarExpression.valueOf(c.getString(3)) }
                    .getOrDefault(AvatarExpression.NEUTRAL)
                out += StoredMessage(c.getLong(0), c.getString(1), c.getString(2), emo, c.getLong(4))
            }
        }
        return out.reversed()
    }

    fun clearMessages() {
        writableDatabase.delete("messages", null, null)
    }

    fun addFact(content: String): Long {
        val clean = content.trim()
        if (clean.isEmpty()) return -1L
        val values = ContentValues().apply {
            put("content", clean)
            put("ts", System.currentTimeMillis())
        }
        return writableDatabase.insert("facts", null, values)
    }

    fun getFacts(limit: Int = 50): List<StoredFact> {
        val out = mutableListOf<StoredFact>()
        readableDatabase.rawQuery(
            "SELECT id, content, ts FROM facts ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += StoredFact(c.getLong(0), c.getString(1), c.getLong(2))
            }
        }
        return out
    }

    fun deleteFact(id: Long) {
        writableDatabase.delete("facts", "id = ?", arrayOf(id.toString()))
    }
}
