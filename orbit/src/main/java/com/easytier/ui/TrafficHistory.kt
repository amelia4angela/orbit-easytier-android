package com.easytier.ui

/** Sampled on the main thread across poll jobs. Interleaved download/upload B/s. */
internal class TrafficHistory {
    private val rates = FloatArray(WINDOW * 2)
    private var previous = emptyMap<Int, Pair<Long, Long>>()
    private var lastMs = 0L

    fun sample(nowMs: Long, counters: Map<Int, Pair<Long, Long>>): FloatArray {
        val elapsed = nowMs - lastMs
        val baseline = previous
        previous = counters
        lastMs = nowMs
        var rx = 0L
        var tx = 0L
        var valid = false
        for ((id, current) in counters) {
            val old = baseline[id] ?: continue
            if (current.first < old.first || current.second < old.second) continue
            rx += current.first - old.first
            tx += current.second - old.second
            valid = true
        }
        if (!valid || elapsed !in 1L..5000L) {
            rates.fill(0f)
            return EMPTY
        }
        rates.copyInto(rates, endIndex = rates.size, startIndex = 2)
        rates[rates.size - 2] = rx * 1000f / elapsed
        rates[rates.size - 1] = tx * 1000f / elapsed
        return if (rates.any { it > 0f }) rates.copyOf() else EMPTY
    }

    companion object {
        const val WINDOW = 48
        val EMPTY = FloatArray(0)
    }
}

internal fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1_000_000_000 -> "%.2f GB".format(bytesPerSec / 1_000_000_000.0)
    bytesPerSec >= 1_000_000 -> "%.1f MB".format(bytesPerSec / 1_000_000.0)
    bytesPerSec >= 1_000 -> "%.1f KB".format(bytesPerSec / 1_000.0)
    bytesPerSec >= 0 -> "${bytesPerSec} B"
    else -> "?"
}
