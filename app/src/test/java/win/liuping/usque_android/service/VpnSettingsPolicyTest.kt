package win.liuping.usque_android.service

import org.junit.Assert.*
import org.junit.Test
import win.liuping.usque_android.data.Settings

class VpnSettingsPolicyTest {
    @Test fun defaultsPreserveSocksAndDns() {
        val p = buildVpnPlan(Settings())
        assertFalse(p.direct)
        assertEquals("127.0.0.1:1080", p.firstHop)
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), p.dns)
        assertEquals(1280, p.mtu)
    }

    @Test fun directIsOptInAndNeverUsedForDoubleHop() {
        assertTrue(buildVpnPlan(Settings(directTunEnabled = true)).direct)
        val p = buildVpnPlan(Settings(directTunEnabled = true, upstreamSocks5 = "example.org:1080"))
        assertFalse(p.direct)
        assertEquals("example.org:1080", p.upstream)
        assertEquals("[fd00::1]:1080", buildVpnPlan(Settings(upstreamSocks5 = "[fd00::1]:1080")).upstream)
    }

    @Test fun normalizesAndValidatesSettings() {
        val p = buildVpnPlan(Settings(listenAddr = "localhost:1081", dnsAddrs = "8.8.8.8, 2606:4700:4700::1111"))
        assertEquals("127.0.0.1:1081", p.firstHop)
        assertEquals(2, p.dns.size)
        for (bad in listOf(Settings(listenAddr = "0.0.0.0:1080"),
            Settings(listenAddr = "127.0.0.1:0"), Settings(mtu = 1000),
            Settings(dnsAddrs = "example.org"), Settings(upstreamSocks5 = "example.org:0"))) {
            assertTrue(runCatching { buildVpnPlan(bad) }.isFailure)
        }
    }

    @Test fun lifecycleFenceRejectsLateAndOverlappingSessions() {
        val first = TunnelState.begin()!!
        try {
            assertNull(TunnelState.begin())
            TunnelState.update(first, "connected")
            TunnelState.update(first, "stopping")
            TunnelState.update(first, "connected")
            assertEquals("stopping", TunnelState.status.value)
            TunnelState.finish(first, "failed")
            assertEquals("error:failed", TunnelState.status.value)
            val next = TunnelState.begin()!!
            try {
                TunnelState.update(first, "idle")
                TunnelState.finish(first, null)
                assertEquals("connecting", TunnelState.status.value)
            } finally {
                TunnelState.finish(next, null)
            }
        } finally {
            TunnelState.finish(first, null)
        }
    }
}
