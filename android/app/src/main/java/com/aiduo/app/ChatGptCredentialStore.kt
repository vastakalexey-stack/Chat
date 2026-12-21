package com.aiduo.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ChatGptCredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("chatgpt_secure_store", Context.MODE_PRIVATE)
    private val alias = "aiduo.chatgpt.oauth.aes.v1"

    fun getOrCreateHostId(): String {
        val current = prefs.getString("host_id", null)
        if (!current.isNullOrBlank()) return current
        val created = "urn:uuid:" + java.util.UUID.randomUUID()
        check(prefs.edit().putString("host_id", created).commit()) { "Could not persist device host ID." }
        return created
    }

    fun read(): ChatGptCredentials? {
        val encoded = prefs.getString("credentials", null) ?: return null
        return try {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.isNotEmpty()) { "Encrypted credential record is empty." }
            val ivSize = packed[0].toInt()
            require(ivSize in 12..16 && packed.size > 1 + ivSize) { "Encrypted credential record is malformed." }
            val iv = packed.copyOfRange(1, 1 + ivSize)
            val ciphertext = packed.copyOfRange(1 + ivSize, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            fromJson(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        } catch (error: Exception) {
            throw IllegalStateException("Saved ChatGPT credentials could not be decrypted. Sign out and reconnect.", error)
        }
    }

    fun save(credentials: ChatGptCredentials) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(toJson(credentials).toByteArray(Charsets.UTF_8))
        val packed = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + encrypted
        val encoded = Base64.encodeToString(packed, Base64.NO_WRAP)
        check(prefs.edit().putString("credentials", encoded).commit()) { "Could not securely save ChatGPT credentials." }
    }

    fun clear() {
        check(prefs.edit().remove("credentials").commit()) { "Could not clear ChatGPT credentials." }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun toJson(c: ChatGptCredentials) = JSONObject()
        .put("client_id", c.clientId)
        .put("subject", c.subject)
        .put("email", c.email)
        .put("id_token", c.idToken)
        .put("access_token", c.accessToken)
        .put("refresh_token", c.refreshToken)
        .put("expires_at", c.expiresAtEpochSeconds)
        .put("scopes", JSONArray(c.scopes.toList()))
        .put("host_id", c.hostId)
        .toString()

    private fun fromJson(raw: String): ChatGptCredentials {
        val json = JSONObject(raw)
        val scopesJson = json.optJSONArray("scopes") ?: JSONArray()
        val scopes = (0 until scopesJson.length()).mapNotNull { scopesJson.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
        return ChatGptCredentials(
            clientId = json.getString("client_id"),
            subject = json.getString("subject"),
            email = json.optString("email"),
            idToken = json.getString("id_token"),
            accessToken = json.getString("access_token"),
            refreshToken = json.getString("refresh_token"),
            expiresAtEpochSeconds = json.getLong("expires_at"),
            scopes = scopes,
            hostId = json.getString("host_id")
        )
    }
}

data class ChatGptCredentials(
    val clientId: String,
    val subject: String,
    val email: String,
    val idToken: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSeconds: Long,
    val scopes: Set<String>,
    val hostId: String
)
