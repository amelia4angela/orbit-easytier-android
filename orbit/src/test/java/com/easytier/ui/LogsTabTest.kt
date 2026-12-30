package com.easytier.ui

import com.easytier.ui.logs.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class LogsTabTest {
    private fun logs(range: IntRange) =
        LogEntry.parse(range.joinToString("\n") { "I/Test: entry $it" })

    @Test
    fun unreadCountSurvivesBufferRotation() {
        val tail = logs(1..5).last().stableKey
        assertEquals(0, pendingLogCount(logs(1..5), tail))
        assertEquals(2, pendingLogCount(logs(1..7), tail))
        assertEquals(2, pendingLogCount(logs(3..7), tail))
        assertEquals(5, pendingLogCount(logs(6..10), tail))
    }

    @Test
    fun initialAndClearedListsHaveNoUnreadEntries() {
        assertEquals(0, pendingLogCount(logs(1..5), null))
        assertEquals(0, pendingLogCount(emptyList(), logs(1..5).last().stableKey))
    }
}
