package com.easytier.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficHistoryTest {
    private val history = TrafficHistory()

    private fun sample(ms: Long, rx: Long, tx: Long) =
        history.sample(ms, mapOf(1 to (rx to tx)))

    @Test fun preservesRealElapsedRatesAndKeepsSnapshotsImmutable() {
        assertTrue(sample(0, 100, 500).isEmpty())
        val first = sample(1000, 500, 600)
        val second = sample(3000, 700, 1400)
        assertEquals(96, first.size)
        assertEquals(400f, first[first.lastIndex - 1], 0f)
        assertEquals(100f, first.last(), 0f)
        assertEquals(100f, second[second.lastIndex - 1], 0f)
        assertEquals(400f, second.last(), 0f)
        assertEquals(100f, second[second.lastIndex - 2], 0f)
    }

    @Test fun ignoresNewPeersAndRebasesAfterResetOrGap() {
        sample(0, 0, 0)
        val next = history.sample(1000, mapOf(1 to (4L to 1L), 2 to (0L to 9999L)))
        assertEquals(1f, next.last(), 0f)
        assertTrue(sample(2000, 0, 0).isEmpty())
        assertTrue(sample(9000, 100, 100).isEmpty())
        assertTrue(history.sample(10000, emptyMap()).isEmpty())
        assertTrue(sample(11000, 1000, 1000).isEmpty())
    }

    @Test fun formatsDecimalRatesWithExistingPrecision() {
        assertEquals("0 B", formatSpeed(0))
        assertEquals("%.1f KB".format(300.0), formatSpeed(300_000))
        assertEquals("%.1f MB".format(1.2), formatSpeed(1_200_000))
        assertEquals("%.2f GB".format(1.25), formatSpeed(1_250_000_000))
    }

    @Test fun expiresOldTraffic() {
        sample(0, 0, 0)
        sample(1000, 1, 0)
        repeat(TrafficHistory.WINDOW - 1) { sample(2000L + it * 1000L, 1, 0) }
        val idle = FloatArray(TrafficHistory.WINDOW * 2)
        assertTrue(sample(49000, 1, 0).contentEquals(idle))
        assertTrue(sample(50000, 1, 0).contentEquals(idle))
    }
}
