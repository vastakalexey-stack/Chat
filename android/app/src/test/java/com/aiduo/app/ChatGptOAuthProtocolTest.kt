package com.aiduo.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class ChatGptOAuthProtocolTest {
    @Test fun pkceChallengeUsesS256() {
        val attempt = ChatGptOAuthProtocol.createAttempt(1455, "urn:uuid:00000000-0000-0000-0000-000000000001")
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(attempt.codeVerifier.toByteArray(Charsets.US_ASCII))
        )
        assertEquals(expected, attempt.codeChallenge)
    }

    @Test fun firstRegistrationRequestsDynamicClientAndPlanScopes() {
        val attempt = ChatGptOAuthProtocol.createAttempt(1455, "urn:uuid:00000000-0000-0000-0000-000000000001")
        val url = ChatGptOAuthProtocol.authorizationUrl(attempt, "AI Duo")
        assertTrue(url.contains("dynamic_agent_client"))
        assertTrue(url.contains("chatgpt.tokens.use.direct"))
        assertTrue(url.contains("127.0.0.1%3A1455"))
    }

    @Test fun validCallbackReturnsCodeAndIssuedClientId() {
        val result = ChatGptOAuthProtocol.parseCallback(
            "code=abc123&state=state123&client_id=oaiapp_123",
            "state123"
        )
        assertEquals(
            ChatGptOAuthProtocol.CallbackResult.AuthorizationCode("abc123", "oaiapp_123"),
            result
        )
    }

    @Test fun stateMismatchIsRejected() {
        val result = ChatGptOAuthProtocol.parseCallback("code=abc123&state=wrong", "expected")
        assertTrue(result is ChatGptOAuthProtocol.CallbackResult.Failure)
        assertEquals("invalid_state", (result as ChatGptOAuthProtocol.CallbackResult.Failure).error)
    }

    @Test fun duplicateStateIsRejected() {
        val result = ChatGptOAuthProtocol.parseCallback("code=abc123&state=a&state=a", "a")
        assertTrue(result is ChatGptOAuthProtocol.CallbackResult.Failure)
    }

    @Test fun accessDeniedIsReturnedOnlyAfterStateValidation() {
        val result = ChatGptOAuthProtocol.parseCallback("error=access_denied&state=s", "s")
        assertEquals(
            ChatGptOAuthProtocol.CallbackResult.Failure("access_denied", null),
            result
        )
    }
    @Test fun firstRegistrationIncludesStableHostId() {
        val hostId = "urn:uuid:00000000-0000-0000-0000-000000000001"
        val attempt = ChatGptOAuthProtocol.createAttempt(1455, hostId)
        val url = ChatGptOAuthProtocol.authorizationUrl(attempt, "AI Duo")
        assertTrue(url.contains("agent_name_hint=AI%20Duo"))
        assertTrue(url.contains("ext_agent_host_id=urn%3Auuid%3A00000000-0000-0000-0000-000000000001"))
    }

    @Test fun returningRegistrationReusesIssuedClientId() {
        val attempt = ChatGptOAuthProtocol.createAttempt(
            1455,
            "urn:uuid:00000000-0000-0000-0000-000000000001",
            "oaiapp_existing"
        )
        val url = ChatGptOAuthProtocol.authorizationUrl(attempt, "AI Duo")
        assertTrue(url.contains("client_id=oaiapp_existing"))
        assertTrue(!url.contains("dynamic_agent_client"))
        assertTrue(!url.contains("agent_name_hint"))
    }

    @Test fun missingStateIsRejected() {
        val result = ChatGptOAuthProtocol.parseCallback("code=abc123", "expected")
        assertTrue(result is ChatGptOAuthProtocol.CallbackResult.Failure)
    }

    @Test fun duplicateAuthorizationCodeIsRejected() {
        val result = ChatGptOAuthProtocol.parseCallback("code=one&code=two&state=s", "s")
        assertTrue(result is ChatGptOAuthProtocol.CallbackResult.Failure)
    }

}
