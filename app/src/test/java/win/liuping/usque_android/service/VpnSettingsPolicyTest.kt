package win.liuping.usque_android.service

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import win.liuping.usque_android.data.Settings

class VpnSettingsPolicyTest {
    @Test fun defaultsUseDirectTunAndPreserveDns() {
        val p = buildVpnPlan(Settings())
        assertTrue(p.direct)
        assertEquals("127.0.0.1:1080", p.firstHop)
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), p.dns)
        assertEquals(1280, p.mtu)
    }

    @Test fun directIsDefaultAndNeverUsedForDoubleHop() {
        assertTrue(buildVpnPlan(Settings()).direct)
        assertFalse(buildVpnPlan(Settings(directTunEnabled = false)).direct)
        val p = buildVpnPlan(Settings(directTunEnabled = true, upstreamSocks5 = "example.org:1080"))
        assertFalse(p.direct)
        assertEquals("example.org:1080", p.upstream)
        assertEquals("[fd00::1]:1080", buildVpnPlan(Settings(upstreamSocks5 = "[fd00::1]:1080")).upstream)
    }

    @Test fun normalizesAndValidatesSettings() {
        val p = buildVpnPlan(Settings(directTunEnabled = false, listenAddr = "localhost:1081", dnsAddrs = "8.8.8.8, 2606:4700:4700::1111"))
        assertEquals("127.0.0.1:1081", p.firstHop)
        assertEquals(2, p.dns.size)
        for (bad in listOf(Settings(directTunEnabled = false, listenAddr = "0.0.0.0:1080"),
            Settings(directTunEnabled = false, listenAddr = "127.0.0.1:0"), Settings(mtu = 1000),
            Settings(dnsAddrs = "example.org"), Settings(upstreamSocks5 = "example.org:0"))) {
            assertTrue(runCatching { buildVpnPlan(bad) }.isFailure)
        }
    }

    @Test fun existingSettingsWithoutDirectFlagDefaultToDirect() {
        val legacy = Json.decodeFromString(Settings.serializer(), """{"mtu":1280}""")
        assertTrue(buildVpnPlan(legacy).direct)
        val explicitOff = Json.decodeFromString(Settings.serializer(), """{"directTunEnabled":false}""")
        assertFalse(buildVpnPlan(explicitOff).direct)
        val upstream = Json.decodeFromString(Settings.serializer(), """{"upstreamSocks5":"example.org:1080"}""")
        assertFalse(buildVpnPlan(upstream).direct)
    }

    @Test fun ruleModeUsesSocksWithoutChangingDefault() {
        val normal = buildVpnPlan(Settings())
        assertTrue(normal.direct)
        assertFalse(normal.rulesEnabled)
        val rule = buildVpnPlan(Settings(ruleRoutingEnabled = true,
            routingRules = "DOMAIN-SUFFIX,example.com,DIRECT\nMATCH,WARP",
            directDnsAddrs = "223.5.5.5, 1.1.1.1"))
        assertFalse(rule.direct)
        assertTrue(rule.rulesEnabled)
        assertEquals(listOf("223.5.5.5", "1.1.1.1"), rule.directDns)
        val doubleHop = buildVpnPlan(Settings(ruleRoutingEnabled = true, upstreamSocks5 = "example.org:1080"))
        assertFalse(doubleHop.direct)
        assertEquals("example.org:1080", doubleHop.upstream)
        assertTrue(runCatching { buildVpnPlan(Settings(ruleRoutingEnabled = true, directDnsAddrs = "bad.host")) }.isFailure)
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
