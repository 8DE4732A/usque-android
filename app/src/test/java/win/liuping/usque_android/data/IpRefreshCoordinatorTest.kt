package win.liuping.usque_android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class IpRefreshCoordinatorTest {
    private val direct = IpRoute(IpKind.LOCAL, 1)
    private val exit = IpRoute(IpKind.EXIT, 2)

    @Test fun neverSelectsWrongRoute() {
        assertEquals(IpKind.LOCAL, selectIpKind(false, true, false))
        assertEquals(IpKind.EXIT, selectIpKind(true, false, true))
        assertNull(selectIpKind(true, false, false))
        assertNull(selectIpKind(false, true, true))
        assertNull(selectIpKind(false, false, true))
    }

    @Test fun pageSwitchDoesNotFetchAndTtlRefreshesOnce() = runBlocking {
        var now = 0L
        var calls = 0
        val cache = IpRefreshCoordinator(this, { now }, {
            calls++
            IpGeoInfo(ip = "8.8.8.8")
        }, ttlMs = 100)
        cache.setTarget(direct, true)
        assertEquals(0, calls)
        cache.setVisible(true)
        yield()
        assertEquals(1, calls)
        repeat(5) {
            cache.setVisible(false)
            cache.setVisible(true)
            cache.setTarget(direct, true)
        }
        yield()
        assertEquals(1, calls)
        now += 101
        cache.setVisible(false)
        cache.setVisible(true)
        cache.setTarget(direct, true)
        yield()
        assertEquals(2, calls)
        assertEquals("8.8.8.8", cache.state.value.local.geo?.ip)
    }

    @Test fun pendingLocalCannotBecomeExitAndDisconnectClearsExit() = runBlocking {
        val gate = CompletableDeferred<IpGeoInfo>()
        var localCalls = 0
        val cache = IpRefreshCoordinator(this, { 0L }, { route ->
            if (route == direct && ++localCalls == 1) gate.await()
            else if (route.kind == IpKind.EXIT) IpGeoInfo(ip = "1.1.1.1")
            else IpGeoInfo(ip = "8.8.4.4")
        })
        cache.setVisible(true)
        cache.setTarget(direct, true)
        yield()
        assertTrue(cache.state.value.local.loading)
        cache.setTarget(null, false)
        cache.setTarget(exit, false)
        yield()
        gate.complete(IpGeoInfo(ip = "8.8.8.8"))
        yield()
        assertNull(cache.state.value.local.geo)
        assertEquals("1.1.1.1", cache.state.value.exit.geo?.ip)
        cache.setTarget(null, true)
        assertNull(cache.state.value.exit.geo)
        cache.setTarget(direct, true)
        yield()
        assertEquals("8.8.4.4", cache.state.value.local.geo?.ip)
    }

    @Test fun retryKeepsLastKnownAndManualRefreshBypassesCooldown() = runBlocking {
        var calls = 0
        val cache = IpRefreshCoordinator(this, { 0L }, {
            calls++
            if (calls == 1) IpGeoInfo(ip = "8.8.8.8") else null
        })
        cache.setVisible(true)
        cache.setTarget(direct, true)
        yield()
        cache.refresh(force = true)
        yield()
        assertEquals(2, calls)
        assertTrue(cache.state.value.local.failed)
        assertTrue(cache.state.value.local.stale)
        assertEquals("8.8.8.8", cache.state.value.local.geo?.ip)
        cache.setVisible(false)
        cache.setVisible(true)
        yield()
        assertEquals(2, calls)
        cache.refresh(force = true)
        yield()
        assertEquals(3, calls)
    }
}
