package com.mutebi.isaacai

enum class IntelligenceMode { CONVERSATION, RESEARCH, PHONE_TASK, MULTIMODAL }

enum class ProviderFailureKind {
    QUOTA_OR_RATE_LIMIT, AUTHENTICATION, NETWORK, SERVICE_UNAVAILABLE, INVALID_REQUEST, UNKNOWN
}

data class IntelligenceResult(val provider: String, val answer: String)

interface IntelligenceProvider {
    val name: String
    suspend fun complete(prompt: String): String
}

/**
 * Routes knowledge requests through configured providers. A provider is only
 * a real fallback when it is explicitly registered with working credentials.
 */
class IntelligenceRouter(private val providers: List<IntelligenceProvider>) {
    suspend fun answer(prompt: String): IntelligenceResult {
        require(prompt.isNotBlank()) { "The question cannot be blank." }
        if (providers.isEmpty()) {
            throw IllegalStateException("No cloud AI provider is configured.")
        }

        var lastError: Exception? = null
        for ((index, provider) in providers.withIndex()) {
            try {
                val answer = provider.complete(prompt).trim()
                if (answer.isNotBlank()) return IntelligenceResult(provider.name, answer)
                lastError = IllegalStateException("${provider.name} returned an empty answer.")
            } catch (error: Exception) {
                lastError = error
                val kind = classifyProviderFailure(error.message.orEmpty())
                // Bad credentials and invalid requests will not improve by
                // sending the same request to another compatible endpoint.
                if (kind == ProviderFailureKind.AUTHENTICATION ||
                    kind == ProviderFailureKind.INVALID_REQUEST) throw error
                if (index == providers.lastIndex) throw error
            }
        }
        throw lastError ?: IllegalStateException("No configured AI provider returned an answer.")
    }

    companion object {
        fun classifyProviderFailure(message: String): ProviderFailureKind {
            val value = message.lowercase()
            return when {
                listOf("429", "rate_limit", "rate limit", "quota", "usage limit", "daily", "per day", "tokens per").any { value.contains(it) } ->
                    ProviderFailureKind.QUOTA_OR_RATE_LIMIT
                listOf("401", "403", "api key", "authentication", "unauthorized").any { value.contains(it) } ->
                    ProviderFailureKind.AUTHENTICATION
                listOf("unable to resolve host", "network", "connection", "no address").any { value.contains(it) } ->
                    ProviderFailureKind.NETWORK
                listOf("500", "502", "503", "504", "temporarily unavailable").any { value.contains(it) } ->
                    ProviderFailureKind.SERVICE_UNAVAILABLE
                listOf("400", "invalid request", "model_not_found", "model_decommissioned").any { value.contains(it) } ->
                    ProviderFailureKind.INVALID_REQUEST
                else -> ProviderFailureKind.UNKNOWN
            }
        }
    }
}
