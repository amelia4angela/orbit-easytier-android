package com.easytier

import com.easytier.net.NetState
import com.easytier.net.runningMarker
import com.easytier.net.shouldRecheckTun
import org.junit.Assert.*
import org.junit.Test

class TileLifecycleTest {
    private val connected = NetState.Connected("10.0.0.1", 1)

    @Test fun markerTracksConfirmedConnections() {
        assertEquals(true, connected.runningMarker())
        for (state in listOf(NetState.Idle, NetState.Connecting, NetState.WaitingVpnPermission,
            NetState.StartTimeout(20000), NetState.VpnConflict, NetState.CoreFailed("TUN"), NetState.Stopped)) {
            assertEquals(false, state.runningMarker())
        }
    }

    @Test fun uncertainStopsPreservePreviousValue() {
        assertNull(NetState.Stopping.runningMarker())
        assertNull(NetState.CoreFailed("停止失败：核心无响应").runningMarker())
    }

    @Test fun oldServiceCannotInvalidateNewConnection() {
        assertTrue(connected.shouldRecheckTun(false, false))
        assertFalse(connected.shouldRecheckTun(false, true))
        assertFalse(connected.shouldRecheckTun(true, false))
        assertFalse(NetState.Stopping.shouldRecheckTun(false, false))
        assertFalse(NetState.VpnConflict.shouldRecheckTun(false, false))
    }
}
