package com.screentranslator.app

/** Small in-memory provider health scorer. It never claims semantic quality; it ranks only
 * providers that are configured, by observed success ratio and response latency. */
internal object TranslationProviderScorer {
    data class Stats(val successes: Int = 0, val failures: Int = 0, val averageLatencyMs: Long = 0L)
    private val stats = mutableMapOf<String, Stats>()

    @Synchronized fun record(provider: String, succeeded: Boolean, latencyMs: Long) {
        val key = provider.lowercase()
        val old = stats[key] ?: Stats()
        val count = old.successes + old.failures
        val nextAverage = if (count == 0) latencyMs.coerceAtLeast(1L)
            else ((old.averageLatencyMs * count) + latencyMs.coerceAtLeast(1L)) / (count + 1)
        stats[key] = Stats(old.successes + if (succeeded) 1 else 0,
            old.failures + if (succeeded) 0 else 1, nextAverage)
    }

    @Synchronized fun choose(preferred: String, candidates: List<String>): String {
        if (candidates.isEmpty()) return preferred
        return candidates.distinctBy { it.lowercase() }.maxByOrNull { candidate ->
            val s = stats[candidate.lowercase()]
            if (s == null) return@maxByOrNull if (candidate.equals(preferred, true)) 1.0 else 0.95
            val total = s.successes + s.failures
            val reliability = (s.successes + 1.0) / (total + 2.0) // smoothed success rate
            val latencyScore = 1.0 / (1.0 + s.averageLatencyMs / 2_000.0)
            reliability * 0.75 + latencyScore * 0.25
        } ?: preferred
    }

    @Synchronized fun snapshot(): Map<String, Stats> = stats.toMap()
    @Synchronized fun clearForTests() = stats.clear()
}
