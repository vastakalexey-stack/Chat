package com.aiduo.app

import android.app.Activity
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jose.jwk.source.RemoteJWKSet
import com.nimbusds.jwt.SignedJWT
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class ChatGptSignInManager(private val activity: Activity) {
    private val http = OkHttpClient.Builder()
        .callTimeout(45, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun signIn(): ChatGptSignInResult = withContext(Dispatchers.IO) {
        val store = ChatGptCredentialStore(activity)
        val previous = store.read()
        val hostId = store.getOrCreateHostId()

        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 180_000
            val attempt = ChatGptOAuthProtocol.createAttempt(server.localPort, hostId, previous?.clientId)
            var authorizationUrl = ChatGptOAuthProtocol.authorizationUrl(attempt, "AI Duo")
            if (previous != null) {
                val builder = Uri.parse(authorizationUrl).buildUpon()
                    .appendQueryParameter("id_token_hint", previous.idToken)
                if (previous.email.isNotBlank()) builder.appendQueryParameter("login_hint", previous.email)
                authorizationUrl = builder.build().toString()
            }
            withContext(Dispatchers.Main) {
                CustomTabsIntent.Builder().build().launchUrl(activity, Uri.parse(authorizationUrl))
            }

            val callback = server.accept().use { socket ->
                socket.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                val requestLine = reader.readLine().orEmpty()
                var headerCount = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    headerCount++
                    if (headerCount > 40) throw IllegalArgumentException("Too many callback headers")
                }
                val parts = requestLine.split(" ")
                if (parts.size < 2 || parts[0] != "GET") {
                    writeHttp(socket.getOutputStream(), 405, "Only GET is allowed")
                    throw IllegalArgumentException("Invalid callback request")
                }
                val target = parts[1]
                if (!target.startsWith("/auth/callback?") && target != "/auth/callback") {
                    writeHttp(socket.getOutputStream(), 404, "Callback path not found")
                    throw IllegalArgumentException("Unexpected callback path")
                }
                val query = Uri.parse("http://127.0.0.1" + target).encodedQuery.orEmpty()
                when (val parsed = ChatGptOAuthProtocol.parseCallback(query, attempt.state)) {
                    is ChatGptOAuthProtocol.CallbackResult.Failure -> {
                        writeHttp(socket.getOutputStream(), 400, "Sign-in was not completed. Return to AI Duo.")
                        throw IllegalStateException(parsed.description ?: parsed.error)
                    }
                    is ChatGptOAuthProtocol.CallbackResult.AuthorizationCode -> {
                        writeHttp(socket.getOutputStream(), 200, "Sign-in received. Return to AI Duo.")
                        parsed
                    }
                }
            }

            val clientId = when {
                previous == null -> callback.clientId?.takeIf { it.startsWith("oaiapp_") }
                    ?: throw IllegalStateException("OpenAI did not return the newly issued client ID.")
                callback.clientId == null -> previous.clientId
                callback.clientId == previous.clientId -> previous.clientId
                else -> throw IllegalStateException("OpenAI returned a different client registration.")
            }

            val token = exchangeCode(clientId, callback.code, attempt.codeVerifier, attempt.redirectUri)
            val idToken = token.optString("id_token")
            if (idToken.isBlank()) throw IllegalStateException("OpenAI did not return an ID token.")
            val identity = verifyIdentity(idToken, clientId, attempt.nonce)
            if (previous != null && previous.subject != identity.subject) {
                throw IllegalStateException("The selected ChatGPT account changed. Existing credentials were kept.")
            }
            val scopes = token.optString("scope").split(" ").filter { it.isNotBlank() }.toSet()
            val profile = ChatGptCredentials(
                clientId = clientId,
                subject = identity.subject,
                email = identity.email,
                idToken = idToken,
                accessToken = token.optString("access_token"),
                refreshToken = token.optString("refresh_token"),
                expiresAtEpochSeconds = System.currentTimeMillis() / 1000L + token.optLong("expires_in", 3600L),
                scopes = scopes,
                hostId = hostId
            )
            if (profile.accessToken.isBlank() || profile.refreshToken.isBlank()) {
                throw IllegalStateException("OpenAI did not return the required access and refresh tokens.")
            }
            store.save(profile)
            ChatGptSignInResult.Connected(profile.email, "chatgpt.tokens.use.direct" in scopes)
        }
    }

    private fun exchangeCode(clientId: String, code: String, verifier: String, redirectUri: String): JSONObject {
        val body = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("redirect_uri", redirectUri)
            .add("resource", "https://api.openai.com/v1")
            .build()
        val request = Request.Builder()
            .url("https://auth.openai.com/api/accounts/oauth/token")
            .post(body)
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val error = runCatching {
                    JSONObject(raw).optString("error_description").ifBlank { JSONObject(raw).optString("error") }
                }.getOrNull()
                throw IllegalStateException(error?.ifBlank { null } ?: ("OpenAI token exchange failed (" + response.code + ")."))
            }
            return JSONObject(raw)
        }
    }

    private fun verifyIdentity(idToken: String, clientId: String, expectedNonce: String): VerifiedIdentity {
        val signed = SignedJWT.parse(idToken)
        val algorithm = signed.header.algorithm
        if (algorithm != JWSAlgorithm.RS256 && algorithm != JWSAlgorithm.ES256) {
            throw IllegalStateException("Unsupported ID-token signing algorithm.")
        }
        val discoveryRequest = Request.Builder()
            .url("https://auth.openai.com/.well-known/openid-configuration")
            .get().build()
        val discovery = http.newCall(discoveryRequest).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("Could not load OpenAI identity keys.")
            JSONObject(raw)
        }
        if (discovery.optString("issuer") != "https://auth.openai.com") {
            throw IllegalStateException("Unexpected OpenAI identity issuer.")
        }
        val jwksUri = discovery.optString("jwks_uri")
        if (!jwksUri.startsWith("https://auth.openai.com/")) {
            throw IllegalStateException("Unexpected identity key endpoint.")
        }
        val processor = DefaultJWTProcessor<SecurityContext>()
        val jwkSource = RemoteJWKSet<SecurityContext>(URL(jwksUri))
        processor.jwsKeySelector = JWSVerificationKeySelector(algorithm, jwkSource)
        val claims = processor.process(signed, null)
        val now = System.currentTimeMillis() / 1000L
        if (claims.issuer != "https://auth.openai.com") throw IllegalStateException("Invalid ID-token issuer.")
        if (clientId !in claims.audience) throw IllegalStateException("Invalid ID-token audience.")
        if (claims.expirationTime == null || claims.expirationTime.time / 1000L <= now) {
            throw IllegalStateException("ID token has expired.")
        }
        val notBefore = claims.notBeforeTime
        if (notBefore != null && notBefore.time / 1000L > now) {
            throw IllegalStateException("ID token is not valid yet.")
        }
        if (claims.audience.size > 1 && claims.getStringClaim("azp") != clientId) {
            throw IllegalStateException("Invalid ID-token authorized party.")
        }
        if (claims.getStringClaim("nonce") != expectedNonce) throw IllegalStateException("Invalid ID-token nonce.")
        val subject = claims.subject?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("ID token has no subject.")
        val email = runCatching { claims.getStringClaim("email").orEmpty() }.getOrDefault("")
        return VerifiedIdentity(subject, email)
    }

    private fun writeHttp(output: OutputStream, status: Int, message: String) {
        val reason = when (status) { 200 -> "OK"; 405 -> "Method Not Allowed"; else -> "Bad Request" }
        val body = ("<!doctype html><meta charset=utf-8><title>AI Duo</title><p>" + message +
            "</p><p><a href=\"intent://oauth-finished#Intent;scheme=aiduo;package=com.aiduo.app;end\">Return to AI Duo</a></p>")
            .toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 " + status + " " + reason + "\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: " + body.size + "\r\nConnection: close\r\n\r\n"
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private data class VerifiedIdentity(val subject: String, val email: String)
}

sealed interface ChatGptSignInResult {
    data class Connected(val email: String, val planUsageEnabled: Boolean) : ChatGptSignInResult
}

