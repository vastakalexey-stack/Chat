package com.aiduo.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class ChatGptTokenManager(context: Context) {
    private val store = ChatGptCredentialStore(context.applicationContext)
    private val http = OkHttpClient.Builder().callTimeout(35, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS).build()

    suspend fun validCredentials(): ChatGptCredentials = withContext(Dispatchers.IO) {
        val current = store.read() ?: throw IllegalStateException("Сначала войдите через ChatGPT.")
        if ("chatgpt.tokens.use.direct" !in current.scopes) {
            throw IllegalStateException("Для использования плана ChatGPT нужно отдельно разрешить доступ.")
        }
        val now = System.currentTimeMillis() / 1000L
        if (current.expiresAtEpochSeconds > now + 120) return@withContext current
        refresh(current)
    }

    private fun refresh(current: ChatGptCredentials): ChatGptCredentials {
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", current.clientId)
            .add("refresh_token", current.refreshToken)
            .add("resource", "https://api.openai.com/v1")
            .build()
        val request = Request.Builder().url("https://auth.openai.com/api/accounts/oauth/token")
            .post(body).header("Accept", "application/json").build()
        val json = http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching {
                    JSONObject(raw).optString("error_description").ifBlank { JSONObject(raw).optString("error") }
                }.getOrNull()
                throw IllegalStateException(detail?.ifBlank { null } ?: ("Не удалось обновить разрешение ChatGPT (" + response.code + ")."))
            }
            JSONObject(raw)
        }
        val access = json.optString("access_token")
        val rotatedRefresh = json.optString("refresh_token")
        if (access.isBlank() || rotatedRefresh.isBlank()) {
            throw IllegalStateException("OpenAI не вернул новые токены. Требуется повторный вход.")
        }
        val newScopes = json.optString("scope").takeIf { it.isNotBlank() }?.split(" ")?.filter { it.isNotBlank() }?.toSet()
            ?: current.scopes
        if ("chatgpt.tokens.use.direct" !in newScopes) {
            throw IllegalStateException("Разрешение на использование плана ChatGPT больше не действует.")
        }
        val updated = current.copy(
            accessToken = access,
            refreshToken = rotatedRefresh,
            expiresAtEpochSeconds = System.currentTimeMillis() / 1000L + json.optLong("expires_in", 3600L),
            scopes = newScopes,
            idToken = json.optString("id_token").ifBlank { current.idToken }
        )
        store.save(updated)
        updated
    }
}
