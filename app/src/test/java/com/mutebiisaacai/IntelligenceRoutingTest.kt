package com.mutebi.isaacai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntelligenceRoutingTest {
    @Test fun classifiesQuotaErrorsSeparately() {
        assertEquals(
            ProviderFailureKind.QUOTA_OR_RATE_LIMIT,
            IntelligenceRouter.classifyProviderFailure("HTTP 429 daily token quota exceeded")
        )
    }

    @Test fun classifiesAuthenticationErrors() {
        assertEquals(
            ProviderFailureKind.AUTHENTICATION,
            IntelligenceRouter.classifyProviderFailure("401 invalid api key")
        )
    }

    @Test fun classifiesNetworkErrors() {
        assertEquals(
            ProviderFailureKind.NETWORK,
            IntelligenceRouter.classifyProviderFailure("Unable to resolve host")
        )
    }

    @Test fun continuesToConfiguredFallbackAfterQuotaFailure() = runBlocking {
        var fallbackUsed = false
        val first = object : IntelligenceProvider {
            override val name = "primary"
            override suspend fun complete(prompt: String): String =
                throw IllegalStateException("429 quota exceeded")
        }
        val second = object : IntelligenceProvider {
            override val name = "secondary"
            override suspend fun complete(prompt: String): String {
                fallbackUsed = true
                return "A reasoned answer"
            }
        }
        val result = IntelligenceRouter(listOf(first, second)).answer("What is physics?")
        assertTrue(fallbackUsed)
        assertEquals("secondary", result.provider)
        assertEquals("A reasoned answer", result.answer)
    }

    @Test fun doesNotRetryBadCredentialsAgainstAnotherProvider() = runBlocking {
        var fallbackUsed = false
        val first = object : IntelligenceProvider {
            override val name = "primary"
            override suspend fun complete(prompt: String): String =
                throw IllegalStateException("401 invalid api key")
        }
        val second = object : IntelligenceProvider {
            override val name = "secondary"
            override suspend fun complete(prompt: String): String {
                fallbackUsed = true
                return "unexpected"
            }
        }
        runCatching { IntelligenceRouter(listOf(first, second)).answer("Explain physics") }
        assertFalse(fallbackUsed)
    }
}
