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

class TileCommandTest {
    @Test fun rapidClicksInvertPendingIntent() {
        val start = nextTileAction(NetState.Idle, null)
        val cancel = nextTileAction(NetState.Idle, start)
        assertEquals(TileAction.START, start)
        assertEquals(TileAction.STOP, cancel)
        assertEquals(TileAction.START, nextTileAction(NetState.Stopping, cancel))
    }

    @Test fun permissionOverridesPendingStart() {
        assertEquals(TileAction.AUTHORIZE, nextTileAction(NetState.WaitingVpnPermission, TileAction.START))
    }

    @Test fun backgroundRestrictionOffersForegroundRetry() {
        val state = NetState.EstablishingTun
        assertEquals(TileAction.STOP, nextTileAction(state, null))
        assertEquals(TileAction.START, nextTileAction(state, null, true))
        assertTrue(state.tilePresentation(false, true).description.contains("Tap to open Orbit"))
        assertFalse(state.tilePresentation(true, true).connected)
    }

    @Test fun distinctVpnFailures() {
        val failures = listOf("VPN service start failed", "TUN establish failed (FOREGROUND_FAILED)",
            "TUN establish failed (SET_FD_FAILED)", "停止失败", "unknown")
        for (zh in listOf(true, false)) {
            assertEquals(5, failures.map { NetState.CoreFailed(it).tilePresentation(zh).status }.distinct().size)
            assertTrue(NetState.EstablishingTun.tilePresentation(zh, true).description.contains("Orbit"))
        }
    }
}
