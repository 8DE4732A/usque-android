package win.liuping.usque_android.service

import org.junit.Assert.assertEquals
import org.junit.Test

class TunnelTelemetryParserTest {
    @Test fun readsDisjointFailureCategoriesAndBridgeStats() {
        val stats = parseTunnelTelemetry(
            """{"txBytes":10,"rxBytes":20,"reconnects":1,"handshakeMs":1690,"directFlows":56,"warpFlows":223,"failedFlows":191,"failedDNS":3,"failedConnect":8,"unsupportedUDP":180,"dnsQueries":155,"fakePoolExhausted":2}""",
            """{"udpFlows":38,"droppedPackets":0}""",
            "Rule · Two-hop SOCKS", "HTTP/3",
        )
        assertEquals(191L, stats.failedFlows)
        assertEquals(stats.failedFlows, stats.failedDns + stats.failedConnect + stats.unsupportedUdp)
        assertEquals(3L, stats.failedDns)
        assertEquals(8L, stats.failedConnect)
        assertEquals(180L, stats.unsupportedUdp)
        assertEquals(2L, stats.fakePoolExhausted)
        assertEquals(155L, stats.dnsQueries)
        assertEquals(38L, stats.udpFlows)
        assertEquals(0L, stats.droppedPackets)
        assertEquals(1690L, stats.handshakeMs)
        assertEquals(223L, stats.warpFlows)
    }

    @Test fun olderStatsWithoutRuleFieldsRemainReadable() {
        val stats = parseTunnelTelemetry("""{"txBytes":4,"rxBytes":5}""", "{}", "Direct TUN", "HTTP/3")
        assertEquals(4L, stats.txBytes)
        assertEquals(0L, stats.failedFlows)
        assertEquals(0L, stats.unsupportedUdp)
        assertEquals(0L, stats.failedDns)
        assertEquals(0L, stats.failedConnect)
    }
}
