package com.aiduo.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class LocalModelStore(private val context: Context) {
    private val modelDirectory = File(context.filesDir, "local-model").apply { mkdirs() }
    val modelFile: File get() = File(modelDirectory, "assistant.litertlm")
    fun isInstalled(): Boolean = modelFile.exists() && modelFile.length() > 100_000_000L

    suspend fun importModel(uri: Uri): File = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        require(displayName?.endsWith(".litertlm", ignoreCase = true) == true) {
            "Выбери файл модели с расширением .litertlm."
        }
        val temporary = File(modelDirectory, "assistant.litertlm.part")
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Не удалось открыть выбранный файл." }
                FileOutputStream(temporary).use { output -> input.copyTo(output) }
            }
            require(temporary.length() > 100_000_000L) { "Файл слишком маленький и не похож на языковую модель." }
            if (modelFile.exists()) modelFile.delete()
            check(temporary.renameTo(modelFile)) { "Не удалось сохранить модель во внутреннюю память." }
            modelFile
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }
}

internal fun normalizeConversationHistory(history: List<StoredTurn>, maxTurns: Int = 16): List<StoredTurn> {
    val normalized = mutableListOf<StoredTurn>()
    for (turn in history) {
        val role = turn.role.lowercase()
        if (role != "user" && role != "assistant") continue
        val clean = turn.content.trim()
        if (clean.isBlank()) continue
        if (normalized.isEmpty() && role != "user") continue
        if (normalized.lastOrNull()?.role == role) {
            // A retry after a failed request can leave two user turns in storage.
            // Keep the newest one rather than passing an invalid role sequence to LiteRT-LM.
            normalized[normalized.lastIndex] = StoredTurn(role, clean)
        } else {
            normalized.add(StoredTurn(role, clean))
        }
    }
    // Only completed exchanges belong in the native conversation history.
    if (normalized.lastOrNull()?.role == "user") normalized.removeAt(normalized.lastIndex)
    val bounded = normalized.takeLast(maxTurns.coerceAtLeast(2))
    val firstUser = bounded.indexOfFirst { it.role == "user" }
    return if (firstUser < 0) emptyList() else bounded.drop(firstUser)
        .let { turns -> if (turns.lastOrNull()?.role == "user") turns.dropLast(1) else turns }
}

internal class LocalLlmEngine(private val context: Context) {
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    suspend fun load(modelFile: File, history: List<StoredTurn> = emptyList()) = mutex.withLock {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            closeInternal()
            require(modelFile.exists() && modelFile.length() > 100_000_000L) {
                "Файл локальной модели не найден или повреждён."
            }
            val candidate = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = context.cacheDir.absolutePath
                )
            )
            try {
                candidate.initialize()
                val initial = normalizeConversationHistory(history).mapNotNull { turn ->
                    when (turn.role) {
                        "user" -> Message.user(turn.content)
                        "assistant" -> Message.model(turn.content)
                        else -> null
                    }
                }
                val chat = candidate.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(
                            "Ты — самостоятельный локальный ИИ-помощник на телефоне. " +
                                "Работаешь полностью на устройстве, отвечай по-русски, ясно и честно. " +
                                "Не утверждай, что имеешь доступ к интернету или функциям телефона, если его нет. " +
                                "Если не знаешь — прямо скажи."
                        ),
                        initialMessages = initial,
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.7)
                    )
                )
                engine = candidate
                conversation = chat
            } catch (error: Exception) {
                runCatching { candidate.close() }
                throw error
            }
        }
    }

    fun stream(prompt: String): Flow<String> = flow {
        mutex.withLock {
            val active = conversation ?: error("Сначала загрузи локальную модель.")
            active.sendMessageAsync(prompt).collect { message ->
                val chunk = message.contents.contents
                    .filterIsInstance<Content.Text>()
                    .joinToString(separator = "") { it.text }
                if (chunk.isNotEmpty()) emit(chunk)
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun close() = mutex.withLock {
        kotlinx.coroutines.withContext(Dispatchers.IO) { closeInternal() }
    }

    private fun closeInternal() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
    }
}
