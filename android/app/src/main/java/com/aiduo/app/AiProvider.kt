package com.aiduo.app

/**
 * Common contract for AI backends.
 *
 * The UI should depend on this interface rather than a provider-specific URL
 * or credential format. Implementations must keep provider credentials out
 * of Compose state and return only completed responses.
 */
interface AiProvider {
    val id: String
    val displayName: String

    suspend fun availability(): ProviderAvailability

    suspend fun generate(request: AiRequest): AiResult
}

data class AiRequest(
    val prompt: String,
    val conversation: List<AiMessage> = emptyList(),
    val systemInstructions: String? = null
)

data class AiMessage(
    val role: Role,
    val content: String
) {
    enum class Role {
        SYSTEM,
        USER,
        ASSISTANT
    }
}

data class AiResult(
    val text: String,
    val providerId: String,
    val model: String? = null
)

sealed interface ProviderAvailability {
    data object Ready : ProviderAvailability
    data object NeedsSignIn : ProviderAvailability
    data object NeedsPermission : ProviderAvailability
    data object Offline : ProviderAvailability
    data class Unavailable(val reason: String) : ProviderAvailability
}
