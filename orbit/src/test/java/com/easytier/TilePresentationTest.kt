package com.easytier

import com.easytier.net.NetState
import org.junit.Assert.*
import org.junit.Test

class TilePresentationTest {
    @Test fun pendingStatesCancelWithoutLightingUp() {
        for (state in listOf(NetState.CheckingNetwork, NetState.CheckingVpn(true),
            NetState.StartingCore, NetState.Connecting, NetState.EstablishingTun,
            NetState.WaitingNetwork("offline"), NetState.Reconnecting(2, 500))) {
            val ui = state.tilePresentation(true)
            assertFalse(ui.connected)
            assertEquals(TileAction.STOP, ui.action)
            assertTrue(ui.description.contains("点按取消"))
        }
    }

    @Test fun retryAndIdleStatesAreInactive() {
        for (state in listOf(NetState.Idle, NetState.Stopping, NetState.Stopped,
            NetState.CoreFailed("error"), NetState.StartTimeout(1),
            NetState.NetworkUnavailable, NetState.VpnConflict)) {
            val ui = state.tilePresentation(false)
            assertFalse(ui.connected)
            assertEquals(TileAction.START, ui.action)
            assertTrue(ui.description.contains("Orbit, ${ui.status}, Tap"))
        }
    }

    @Test fun authorizationIsExplicit() {
        val ui = NetState.WaitingVpnPermission.tilePresentation(true)
        assertFalse(ui.connected)
        assertEquals("需要授权", ui.status)
        assertEquals(TileAction.AUTHORIZE, ui.action)
    }

    @Test fun connectedIsActiveWithDisconnectHint() {
        val state = NetState.Connected("10.0.0.1", 1)
        assertTrue(state.tilePresentation(true).connected)
        assertEquals("Orbit, Connected, Tap to disconnect", state.tilePresentation(false).description)
    }
}
