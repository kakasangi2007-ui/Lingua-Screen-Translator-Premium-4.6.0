package com.screentranslator.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRouterPolicyTest {
    @Test fun offlineModeNeverUsesRemoteProvider() {
        assertFalse(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.OFFLINE, "https://example.org/translate", true))
    }
    @Test fun smartModeRequiresConfiguredHttpsEndpointAndNetwork() {
        assertTrue(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.AUTO, "https://example.org/translate", true))
        assertFalse(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.AUTO, "", true))
        assertFalse(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.AUTO, "http://example.org/translate", true))
        assertFalse(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.AUTO, "https://example.org/translate", false))
    }
    @Test fun onlineModeDoesNotSilentlySwitchToOffline() {
        assertTrue(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.ONLINE, "", false))
    }
    @Test fun myMemoryIsARecognizedFixedProviderWithoutCustomEndpoint() {
        assertTrue(TranslationRoutingPolicy.isValidProvider("mymemory", ""))
        assertTrue(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.AUTO, "", true, "mymemory"))
        assertFalse(TranslationRoutingPolicy.shouldAttemptOnline(TranslationRoutingPolicy.Mode.AUTO, "", false, "mymemory"))
    }
    @Test fun endpointRejectsCredentialsRedirectPathsAndFragments() {
        assertTrue(TranslationRoutingPolicy.isValidHttpsEndpoint("https://example.org/translate"))
        assertFalse(TranslationRoutingPolicy.isValidHttpsEndpoint("http://example.org/translate"))
        assertFalse(TranslationRoutingPolicy.isValidHttpsEndpoint("https://user:pass@example.org/translate"))
        assertFalse(TranslationRoutingPolicy.isValidHttpsEndpoint("https://example.org/translate/other"))
        assertFalse(TranslationRoutingPolicy.isValidHttpsEndpoint("https://example.org/translate#fragment"))
    }
    @Test fun myMemoryChunkingPrefersSentenceBoundariesAndPreservesText() {
        val input = "First sentence ends here. Second sentence is longer and should remain intact! Final part."
        val chunks = MyMemoryChunker.split(input, 42)
        assertTrue(chunks.all { it.length <= 42 })
        assertTrue(chunks.joinToString("") == input)
        assertTrue(chunks.first().endsWith("."))
    }

}

class TranslationProviderScorerTest {
    @org.junit.Test fun prefersProviderWithBetterObservedReliabilityAndLatency() {
        TranslationProviderScorer.clearForTests()
        repeat(5) { TranslationProviderScorer.record("mymemory", true, 250L) }
        repeat(5) { TranslationProviderScorer.record("libretranslate", false, 1_500L) }
        org.junit.Assert.assertEquals("mymemory", TranslationProviderScorer.choose("libretranslate", listOf("libretranslate", "mymemory")))
    }

    @org.junit.Test fun preferredProviderWinsWhenThereIsNoHistory() {
        TranslationProviderScorer.clearForTests()
        org.junit.Assert.assertEquals("libretranslate", TranslationProviderScorer.choose("libretranslate", listOf("mymemory", "libretranslate")))
    }
}
