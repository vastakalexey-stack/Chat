package com.aiduo.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.Locale

internal data class StoredTurn(val role: String, val content: String)
internal data class SavedMemory(val id: Long, val category: String, val content: String, val updatedAt: Long)

internal class LocalMemoryStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    "aiduo_personal_memory.db",
    null,
    1
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE turns (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL(
            """CREATE TABLE memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_turns_created ON turns(created_at)")
        db.execSQL("CREATE INDEX idx_memories_updated ON memories(updated_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Migrations will be added before changing the schema version.
    }

    fun saveTurn(role: String, content: String) {
        if (content.isBlank()) return
        val values = ContentValues().apply {
            put("role", role.take(24))
            put("content", encrypt(content.take(12000)))
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insert("turns", null, values)
        writableDatabase.execSQL(
            "DELETE FROM turns WHERE id NOT IN (SELECT id FROM turns ORDER BY id DESC LIMIT 300)"
        )
    }

    fun saveExchange(userText: String, assistantText: String) {
        if (userText.isBlank() || assistantText.isBlank()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            insertTurn(db, "user", userText)
            insertTurn(db, "assistant", assistantText)
            db.execSQL(
                "DELETE FROM turns WHERE id NOT IN (SELECT id FROM turns ORDER BY id DESC LIMIT 300)"
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertTurn(db: SQLiteDatabase, role: String, content: String) {
        val values = ContentValues().apply {
            put("role", role)
            put("content", encrypt(content.take(12000)))
            put("created_at", System.currentTimeMillis())
        }
        db.insertOrThrow("turns", null, values)
    }

    fun recentTurns(limit: Int = 24): List<StoredTurn> {
        val result = mutableListOf<StoredTurn>()
        readableDatabase.rawQuery(
            "SELECT role, content FROM turns ORDER BY id DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 100).toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(StoredTurn(cursor.getString(0), decrypt(cursor.getString(1))))
            }
        }
        return result.asReversed()
    }

    // Remove malformed legacy turns left by earlier builds while preserving completed exchanges.
    fun repairHistory() {
        val db = writableDatabase
        val current = recentTurns(300)
        val repaired = normalizeConversationHistory(current, maxTurns = 300)
        if (current == repaired) return
        db.beginTransaction()
        try {
            db.delete("turns", null, null)
            repaired.forEach { turn -> insertTurn(db, turn.role, turn.content) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun remember(content: String, category: String = "Общее"): Long {
        val clean = content.trim().take(4000)
        require(clean.isNotBlank()) { "Нельзя сохранить пустую заметку." }
        require(!looksLikeSecret(clean)) {
            "Похоже на пароль, ключ или платёжные данные. Такие сведения я не сохраняю."
        }
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("category", category.trim().ifBlank { "Общее" }.take(40))
            put("content", encrypt(clean))
            put("created_at", now)
            put("updated_at", now)
        }
        return writableDatabase.insertOrThrow("memories", null, values)
    }

    fun allMemories(limit: Int = 100): List<SavedMemory> {
        val result = mutableListOf<SavedMemory>()
        readableDatabase.rawQuery(
            "SELECT id, category, content, updated_at FROM memories ORDER BY updated_at DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 300).toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    SavedMemory(
                        id = cursor.getLong(0),
                        category = cursor.getString(1),
                        content = decrypt(cursor.getString(2)),
                        updatedAt = cursor.getLong(3)
                    )
                )
            }
        }
        return result
    }

    fun deleteMemory(id: Long) {
        writableDatabase.delete("memories", "id = ?", arrayOf(id.toString()))
    }

    fun clearHistory() {
        writableDatabase.delete("turns", null, null)
    }

    fun relevantMemoryContext(query: String, limit: Int = 4): String {
        val queryWords = keywords(query)
        if (queryWords.isEmpty()) return ""
        val ranked = allMemories(200).map { memory ->
            val memoryWords = keywords(memory.content + " " + memory.category)
            val overlap = queryWords.intersect(memoryWords).size
            memory to overlap
        }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<SavedMemory, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(limit.coerceIn(1, 10))
        if (ranked.isEmpty()) return ""
        return ranked.joinToString("\n") { "- [${it.first.category}] ${it.first.content}" }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, memoryKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + encrypted
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val packed = Base64.decode(value, Base64.NO_WRAP)
        require(packed.isNotEmpty()) { "Пустая запись памяти." }
        val ivSize = packed[0].toInt()
        require(ivSize in 12..16 && packed.size > 1 + ivSize) { "Повреждённая запись памяти." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, memoryKey(), GCMParameterSpec(128, packed.copyOfRange(1, 1 + ivSize)))
        return String(cipher.doFinal(packed.copyOfRange(1 + ivSize, packed.size)), Charsets.UTF_8)
    }

    private fun memoryKey(): SecretKey {
        val alias = "aiduo.local.memory.aes.v1"
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    companion object {
        fun explicitMemoryRequest(text: String): String? {
            val match = Regex(
                "^(?:запомни(?:,?\\s*что)?|сохрани в память|помни,?\\s*что)\\s*[:—-]?\\s*(.+)$",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(text.trim()) ?: return null
            return match.groupValues[1].trim().takeIf { it.isNotBlank() }
        }

        private fun looksLikeSecret(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT)
            val secretTerms = listOf(
                "пароль", "password", "passphrase", "api_key", "api key",
                "access_token", "refresh_token", "секретный ключ", "cvv", "cvc"
            )
            if (secretTerms.any { it in lower }) return true
            return Regex("\\b(?:\\d[ -]*?){13,19}\\b").containsMatchIn(text)
        }

        private fun keywords(text: String): Set<String> {
            val stopWords = setOf(
                "это", "как", "что", "для", "или", "при", "мне", "мой", "моя",
                "мои", "твой", "твоя", "его", "её", "они", "она", "оно", "быть",
                "есть", "был", "была", "будет", "чтобы", "когда", "где", "зачем",
                "the", "and", "for", "with", "you", "that", "this"
            )
            return Regex("[\\p{L}\\p{N}]{3,}")
                .findAll(text.lowercase(Locale.ROOT))
                .map { it.value }
                .filterNot { it in stopWords }
                .toSet()
        }
    }
}
