package com.aiduo.app

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Pure protocol primitives for the OpenAI open-source/local-app sign-in flow.
 *
 * This class deliberately does not exchange or persist tokens. Token use must
 * remain blocked until ID-token signature/claims and granted scopes are verified.
 */
internal object ChatGptOAuthProtocol {
    private const val AUTHORIZE_ENDPOINT = "https://auth.openai.com/api/accounts/authorize"
    private const val RESOURCE = "https://api.openai.com/v1"
    private const val CALLBACK_PATH = "/auth/callback"
    private val random = SecureRandom()

    data class Attempt(
        val redirectUri: String,
        val state: String,
        val nonce: String,
        val codeVerifier: String,
        val codeChallenge: String,
        val hostId: String,
        val issuedClientId: String?
    )

    sealed interface CallbackResult {
        data class AuthorizationCode(val code: String, val clientId: String?) : CallbackResult
        data class Failure(val error: String, val description: String?) : CallbackResult
    }

    fun createAttempt(port: Int, hostId: String, issuedClientId: String? = null): Attempt {
        require(port in 1..65535) { "Invalid callback port" }
        require(hostId.startsWith("urn:uuid:")) { "Host ID must be a stable urn:uuid value" }
        val verifier = randomUrlSafe(64)
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
        return Attempt(
            redirectUri = "http://127.0.0.1:$port$CALLBACK_PATH",
            state = randomUrlSafe(32),
            nonce = randomUrlSafe(32),
            codeVerifier = verifier,
            codeChallenge = challenge,
            hostId = hostId,
            issuedClientId = issuedClientId
        )
    }

    fun authorizationUrl(attempt: Attempt, appName: String): String {
        require(appName.isNotBlank())
        val params = linkedMapOf(
            "client_id" to (attempt.issuedClientId ?: "dynamic_agent_client"),
            "redirect_uri" to attempt.redirectUri,
            "response_type" to "code",
            "scope" to "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct",
            "resource" to RESOURCE,
            "state" to attempt.state,
            "nonce" to attempt.nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to attempt.codeChallenge
        )
        if (attempt.issuedClientId == null) {
            params["agent_name_hint"] = appName
            params["ext_agent_host_id"] = attempt.hostId
        }
        val query = params.entries.joinToString("&") {
            encode(it.key) + "=" + encode(it.value)
        }
        return "$AUTHORIZE_ENDPOINT?$query"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
    /**
     * Parses a raw HTTP query string. Duplicate security-sensitive parameters
     * are rejected, and state is compared in constant time.
     */
    fun parseCallback(rawQuery: String, expectedState: String): CallbackResult {
        val values = linkedMapOf<String, MutableList<String>>()
        rawQuery.split('&').filter { it.isNotEmpty() }.forEach { pair ->
            val separator = pair.indexOf('=')
            val key = decode(if (separator >= 0) pair.substring(0, separator) else pair)
            val value = decode(if (separator >= 0) pair.substring(separator + 1) else "")
            values.getOrPut(key) { mutableListOf() }.add(value)
        }
        val protectedKeys = setOf("state", "code", "error", "client_id", "error_description")
        if (protectedKeys.any { (values[it]?.size ?: 0) > 1 }) {
            return CallbackResult.Failure("invalid_callback", "Duplicate callback parameters")
        }
        val returnedState = values["state"]?.singleOrNull()
            ?: return CallbackResult.Failure("invalid_callback", "Missing state")
        if (!MessageDigest.isEqual(
                returnedState.toByteArray(StandardCharsets.UTF_8),
                expectedState.toByteArray(StandardCharsets.UTF_8)
            )
        ) {
            return CallbackResult.Failure("invalid_state", "State did not match this sign-in attempt")
        }
        values["error"]?.singleOrNull()?.let { error ->
            return CallbackResult.Failure(error, values["error_description"]?.singleOrNull())
        }
        val code = values["code"]?.singleOrNull()?.takeIf { it.isNotBlank() }
            ?: return CallbackResult.Failure("invalid_callback", "Missing authorization code")
        return CallbackResult.AuthorizationCode(code, values["client_id"]?.singleOrNull())
    }

    private fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
}
