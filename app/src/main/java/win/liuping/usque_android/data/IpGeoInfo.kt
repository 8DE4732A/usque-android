package win.liuping.usque_android.data

import android.net.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetAddress
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume

@Serializable
data class IpGeoInfo(
    val ip: String = "",
    val city: String = "",
    val region: String = "",
    val country: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val status: String = "success",
    val message: String = "",
) {
    val latitude: Double get() = lat
    val longitude: Double get() = lon
}

internal enum class IpGeoSource(val url: String) {
    IP_SB("https://api.ip.sb/geoip"),
    GEO_JS("https://get.geojs.io/v1/ip/geo.json"),
    // Numeric HTTPS endpoint avoids the original hard-coded HTTP/DNS failure
    // mode. Normal certificate and hostname verification still applies.
    CLOUDFLARE("https://1.1.1.1/cdn-cgi/trace"),
    IP_WHO("https://ipwho.is/"),
}

// Never resolve arbitrary strings from responses; accept numeric public addresses only.
internal fun isPublicIp(ip: String): Boolean {
    val v4 = ip.split('.')
    if (':' !in ip) {
        if (v4.size != 4 || v4.any { part ->
                part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' } ||
                    (part.toIntOrNull() ?: -1) !in 0..255
            }) return false
        val bytes = v4.map { it.toInt() }
        if (bytes[0] == 0 || bytes[0] == 10 || bytes[0] == 127 ||
            bytes[0] >= 224 ||
            (bytes[0] == 100 && bytes[1] in 64..127) ||
            (bytes[0] == 169 && bytes[1] == 254) ||
            (bytes[0] == 172 && bytes[1] in 16..31) ||
            (bytes[0] == 192 && bytes[1] == 168) ||
            (bytes[0] == 198 && bytes[1] in 18..19)) return false
    } else if (ip.any { it !in "0123456789abcdefABCDEF:." }) {
        return false
    }
    val address = runCatching { InetAddress.getByName(ip) }.getOrNull() ?: return false
    if (address.isAnyLocalAddress || address.isLoopbackAddress ||
        address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address
    if (bytes.size == 4) {
        // A Java IPv4-mapped IPv6 literal is normalized to IPv4.
        val canonical = bytes.joinToString(".") { (it.toInt() and 255).toString() }
        if (':' in ip) return isPublicIp(canonical)
    }
    if (bytes.size == 16 && (bytes[0].toInt() and 0xfe) == 0xfc) return false
    return true
}

internal fun parseIpGeo(source: IpGeoSource, body: String): IpGeoInfo? = runCatching {
    val info = if (source == IpGeoSource.CLOUDFLARE) {
        val fields = body.lineSequence().mapNotNull { line ->
            val at = line.indexOf('=')
            if (at <= 0) null else line.substring(0, at) to line.substring(at + 1).trim()
        }.toMap()
        if (fields["ip"].isNullOrBlank()) return null
        val country = fields["loc"].orEmpty()
        IpGeoInfo(
            ip = fields["ip"].orEmpty(),
            country = if (country.matches(Regex("[A-Z]{2}")) && country != "XX")
                Locale("", country).displayCountry else "",
        )
    } else {
        val fields = Json.parseToJsonElement(body) as? JsonObject ?: return null
        fun field(name: String) = fields[name]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        if (field("success").equals("false", ignoreCase = true) ||
            field("status").equals("fail", ignoreCase = true) ||
            field("error").equals("true", ignoreCase = true)) return null
        IpGeoInfo(
            ip = field("ip"),
            city = field("city"),
            region = field("region"),
            country = field("country"),
            lat = field("latitude").toDoubleOrNull() ?: 0.0,
            lon = field("longitude").toDoubleOrNull() ?: 0.0,
        )
    }
    info.takeIf { isPublicIp(it.ip) }
}.getOrNull()

// Start a second/third service only when an earlier one is slow or fails.
// Cancel losing requests, never retry indefinitely, and never return a
// malformed response as a success.
internal suspend fun firstUsableIp(
    sources: List<IpGeoSource> = IpGeoSource.entries,
    staggerMillis: Long = 700,
    timeoutMillis: Long = 9_000,
    request: suspend (IpGeoSource) -> IpGeoInfo?,
): IpGeoInfo? = withTimeoutOrNull(timeoutMillis) {
    coroutineScope {
        val results = Channel<IpGeoInfo?>(sources.size)
        val permits = Semaphore(3)
        val jobs = sources.mapIndexed { index, source ->
            launch {
                delay(index * staggerMillis)
                val result = permits.withPermit {
                    try {
                        request(source)?.takeIf { isPublicIp(it.ip) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                results.send(result)
            }
        }
        try {
            repeat(sources.size) {
                val result = results.receive()
                if (result != null) return@coroutineScope result
            }
            null
        } finally {
            jobs.forEach { it.cancel() }
            results.cancel()
        }
    }
}

// Use explicit Java interface implementations: Kotlin 2.0.21 K2 can hang
// while analyzing a SAM lambda that contains early returns.
private val httpWorkers = Executors.newFixedThreadPool(3, object : ThreadFactory {
    override fun newThread(runnable: Runnable): Thread =
        Thread(runnable, "usque-ip-lookup").apply { isDaemon = true }
})

private const val MAX_BODY = 16_384

// Bind each request to the captured default network. Never choose an underlying
// non-VPN network as a fallback for an exit lookup.
private suspend fun requestIp(network: Network, source: IpGeoSource): IpGeoInfo? =
    suspendCancellableCoroutine { continuation ->
        val connection = AtomicReference<HttpsURLConnection?>()
        val task = httpWorkers.submit(object : Runnable {
            override fun run() {
                var conn: HttpsURLConnection? = null
                try {
                    if (!continuation.isActive) return
                    conn = network.openConnection(URL(source.url)) as HttpsURLConnection
                    connection.set(conn)
                    if (!continuation.isActive) return
                    conn.connectTimeout = 3_500
                    conn.readTimeout = 3_500
                    conn.instanceFollowRedirects = false
                    conn.useCaches = false
                    conn.setRequestProperty("User-Agent", "UsqueAndroid")
                    conn.setRequestProperty("Accept", "application/json, text/plain")
                    val result = if (conn.responseCode == 200) {
                        conn.inputStream.use { input ->
                            val body = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(4096)
                            while (body.size() <= MAX_BODY && continuation.isActive) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                body.write(buffer, 0, count)
                            }
                            if (body.size() <= MAX_BODY) {
                                parseIpGeo(source, body.toString(Charsets.UTF_8.name()))
                            } else null
                        }
                    } else null
                    if (continuation.isActive) continuation.resume(result)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resume(null)
                } finally {
                    connection.set(null)
                    runCatching { conn?.disconnect() }
                }
            }
        })
        continuation.invokeOnCancellation {
            task.cancel(true)
            runCatching { connection.getAndSet(null)?.disconnect() }
        }
    }

suspend fun fetchIpGeo(network: Network): IpGeoInfo? =
    firstUsableIp { source -> requestIp(network, source) }
