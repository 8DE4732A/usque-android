package win.liuping.usque_android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IpGeoInfoTest {
    @Test fun parsesGeoSourcesAndTrace() {
        val body = """{"ip":"8.8.8.8","city":"Mountain View","country":"United States","latitude":37.4,"longitude":-122.1}"""
        for (source in listOf(IpGeoSource.IP_SB, IpGeoSource.GEO_JS, IpGeoSource.IP_WHO)) {
            val result = parseIpGeo(source, body)!!
            assertEquals("8.8.8.8", result.ip)
            assertEquals("Mountain View", result.city)
            assertEquals("United States", result.country)
        }
        assertEquals("2606:4700:4700::1111",
            parseIpGeo(IpGeoSource.CLOUDFLARE, "ip=2606:4700:4700::1111\nloc=US\n")?.ip)
        assertNull(parseIpGeo(IpGeoSource.IP_WHO, """{"success":false,"ip":"8.8.8.8"}"""))
        assertNull(parseIpGeo(IpGeoSource.IP_SB, "<html>rate limited</html>"))
        assertNull(parseIpGeo(IpGeoSource.GEO_JS, """{"ip":"192.168.0.1"}"""))
        assertNull(parseIpGeo(IpGeoSource.CLOUDFLARE, "ip=100.64.1.5\n"))
    }

    @Test fun rejectsNonPublicOrMalformedAddresses() {
        for (bad in listOf("", "localhost", "1.2.3", "999.1.2.3", "127.0.0.1",
            "10.0.0.1", "172.16.3.4", "100.64.0.1", "169.254.1.1", "::1",
            "fe80::1", "fd00::1", "::ffff:192.168.1.2")) {
            assertFalse(bad, isPublicIp(bad))
        }
        assertTrue(isPublicIp("8.8.8.8"))
        assertTrue(isPublicIp("2606:4700:4700::1111"))
    }

    @Test fun fallbackCancelsSlowProvider() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val value = firstUsableIp(listOf(IpGeoSource.IP_SB, IpGeoSource.GEO_JS),
            staggerMillis = 1, timeoutMillis = 1_000) { source ->
            if (source == IpGeoSource.IP_SB) {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            } else {
                started.await()
                IpGeoInfo(ip = "8.8.4.4")
            }
        }
        assertEquals("8.8.4.4", value?.ip)
        assertTrue(cancelled.isCompleted)
    }

    @Test fun totalFailureAndTimeoutAreBounded() = runBlocking {
        assertNull(firstUsableIp(staggerMillis = 0, timeoutMillis = 1_000) { null })
        assertNull(firstUsableIp(staggerMillis = 0, timeoutMillis = 30) { awaitCancellation() })
    }
}
