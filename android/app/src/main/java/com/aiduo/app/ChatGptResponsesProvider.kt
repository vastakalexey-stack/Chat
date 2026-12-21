package com.aiduo.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class ChatGptResponsesProvider(context: Context) : AiProvider {
    override val id: String = "chatgpt-plan"
    override val displayName: String = "ChatGPT"
    private val appContext = context.applicationContext
    private val tokens = ChatGptTokenManager(appContext)
    private val http = OkHttpClient.Builder().callTimeout(120, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()

    override suspend fun availability(): ProviderAvailability = withContext(Dispatchers.IO) {
        try {
            val credentials = ChatGptCredentialStore(appContext).read()
                ?: return@withContext ProviderAvailability.NeedsSignIn
            if ("chatgpt.tokens.use.direct" !in credentials.scopes) {
                return@withContext ProviderAvailability.Unavailable("Разрешение на использование плана ChatGPT не выдано.")
            }
            ProviderAvailability.Ready
        } catch (error: Exception) {
            ProviderAvailability.Unavailable(error.message ?: "Не удалось прочитать подключение ChatGPT.")
        }
    }

    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val credentials = tokens.validCredentials()
        val request = Request.Builder().url("https://api.openai.com/v1/models")
            .header("Authorization", "Bearer " + credentials.accessToken)
            .header("Accept", "application/json").get().build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(raw, response.code)
            val data = JSONObject(raw).optJSONArray("data") ?: JSONArray()
            (0 until data.length()).mapNotNull { index ->
                data.optJSONObject(index)?.optString("id")?.takeIf { it.isNotBlank() }
            }.distinct().sorted()
        }
    }

    override suspend fun generate(request: AiRequest): AiResult = withContext(Dispatchers.IO) {
        val credentials = tokens.validCredentials()
        val modelsRequest = Request.Builder().url("https://api.openai.com/v1/models")
            .header("Authorization", "Bearer " + credentials.accessToken).get().build()
        val model = http.newCall(modelsRequest).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(raw, response.code)
            val data = JSONObject(raw).optJSONArray("data") ?: JSONArray()
            if (data.length() == 0) throw IllegalStateException("Для этого аккаунта не найдено доступных моделей.")
            data.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("OpenAI вернул некорректный список моделей.")
        }

        val input = JSONArray()
        request.systemInstructions?.takeIf { it.isNotBlank() }?.let {
            input.put(JSONObject().put("role", "developer").put("content", it))
        }
        request.conversation.forEach { message ->
            val role = when (message.role) {
                AiMessage.Role.SYSTEM -> "developer"
                AiMessage.Role.USER -> "user"
                AiMessage.Role.ASSISTANT -> "assistant"
            }
            input.put(JSONObject().put("role", role).put("content", message.content))
        }
        input.put(JSONObject().put("role", "user").put("content", request.prompt))
        val payload = JSONObject().put("model", model).put("input", input).put("store", false).put("stream", true)
        val httpRequest = Request.Builder().url("https://api.openai.com/v1/responses")
            .header("Authorization", "Bearer " + credentials.accessToken)
            .header("Content-Type", "application/json").header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()

        http.newCall(httpRequest).execute().use { response ->
            if (!response.isSuccessful) throw apiError(response.body?.string().orEmpty(), response.code)
            val body = response.body ?: throw IllegalStateException("OpenAI вернул пустой поток.")
            val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
            val text = StringBuilder()
            var completed = false
            var failure: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.substringAfter("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val event = runCatching { JSONObject(data) }.getOrNull() ?: continue
                when (event.optString("type")) {
                    "response.output_text.delta" -> text.append(event.optString("delta"))
                    "response.completed" -> completed = true
                    "response.failed" -> {
                        val responseError = event.optJSONObject("response")?.optJSONObject("error")
                        failure = responseError?.optString("message")?.takeIf { it.isNotBlank() }
                            ?: "Ответ ChatGPT завершился ошибкой."
                    }
                    "response.incomplete" -> failure = "Ответ ChatGPT был прерван до завершения."
                    "error" -> failure = event.optString("message").ifBlank { "Ошибка потока ChatGPT." }
                }
                if (failure != null) break
            }
            if (failure != null) throw IllegalStateException(failure)
            if (!completed) throw IllegalStateException("Поток оборвался до response.completed. Частичный ответ не показан.")
            val resultText = text.toString().trim()
            if (resultText.isBlank()) throw IllegalStateException("ChatGPT завершил ответ без текстового содержимого.")
            AiResult(resultText, id, model)
        }
    }

    private fun apiError(raw: String, status: Int): Exception {
        val detail = runCatching {
            val json = JSONObject(raw)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()
        return IllegalStateException(detail ?: "Ошибка OpenAI API (" + status + ").")
    }
}
