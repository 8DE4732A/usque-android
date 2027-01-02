package win.liuping.usque_android.data

import android.content.Context
import android.net.Uri
import mobile.Mobile
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Databases remain private to the app; updates never change a live router. */
object GeoDataStore {
    enum class Kind(val fileName: String, val wireName: String, val download: String) {
        SITE("geosite.dat", "geosite", "https://github.com/v2fly/domain-list-community/releases/latest/download/dlc.dat"),
        IP("geoip.dat", "geoip", "https://github.com/v2fly/geoip/releases/latest/download/geoip.dat"),
    }

    private const val MAX_BYTES = 64L * 1024 * 1024
    private val lock = Any()

    private fun directory(context: Context) = File(context.filesDir, "geodata").apply {
        check(isDirectory || mkdirs() || isDirectory) { "Cannot create geodata directory" }
    }
    fun file(context: Context, kind: Kind) = File(directory(context), kind.fileName)

    // Files are replaced atomically: stat them without blocking on native validation.
    fun summary(context: Context, kind: Kind): String {
        val f = file(context, kind)
        return if (!f.isFile) "Not installed" else
            "${"%.1f".format(f.length() / 1048576.0)} MiB · ${java.text.DateFormat.getDateInstance().format(java.util.Date(f.lastModified()))}"
    }

    // Hold the lock only during native compilation or atomic replacement.
    fun <T> withPaths(context: Context, action: (String, String) -> T): T = synchronized(lock) {
        action(path(context, Kind.SITE), path(context, Kind.IP))
    }
    private fun path(context: Context, kind: Kind) =
        file(context, kind).takeIf { it.isFile }?.absolutePath.orEmpty()

    fun groups(context: Context, kind: Kind): String = synchronized(lock) {
        check(file(context, kind).isFile) { "Download or import ${kind.fileName} first" }
        Mobile.inspectGeoData(file(context, kind).absolutePath, kind.wireName)
    }

    fun download(context: Context, kind: Kind, existingRules: () -> String) {
        val staged = File.createTempFile("geo-", ".tmp", directory(context))
        try {
            val checksum = https(kind.download + ".sha256sum") { input ->
                val bytes = input.readLimited(4096)
                String(bytes, Charsets.US_ASCII).trim().split(Regex("\\s+")).first()
            }
            require(checksum.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid upstream checksum" }
            val digest = MessageDigest.getInstance("SHA-256")
            https(kind.download) { input ->
                staged.outputStream().use { output ->
                    transfer(input, MAX_BYTES) { buffer, count ->
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(actual.equals(checksum, ignoreCase = true)) { "Checksum mismatch; retry download" }
            install(context, kind, staged, existingRules)
        } finally {
            staged.delete()
        }
    }

    fun importFile(context: Context, kind: Kind, uri: Uri, existingRules: () -> String) {
        val staged = File.createTempFile("geo-", ".tmp", directory(context))
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open selected file" }.use { input ->
                staged.outputStream().use { output ->
                    transfer(input, MAX_BYTES) { buffer, count -> output.write(buffer, 0, count) }
                }
            }
            install(context, kind, staged, existingRules)
        } finally {
            staged.delete()
        }
    }

    private fun install(context: Context, kind: Kind, staged: File, existingRules: () -> String) {
        // Verify the full container shape before installing.
        Mobile.inspectGeoData(staged.absolutePath, kind.wireName)
        synchronized(lock) {
            val site = if (kind == Kind.SITE) staged.absolutePath else path(context, Kind.SITE)
            val ip = if (kind == Kind.IP) staged.absolutePath else path(context, Kind.IP)
            // Updates must not break a previously valid saved rule set. When
            // recovering missing databases, let the user install each one.
            val rules = existingRules()
            val currentValid = try {
                Mobile.validateRoutingRulesWithGeo(rules, path(context, Kind.SITE), path(context, Kind.IP))
                true
            } catch (_: Exception) {
                false
            }
            if (currentValid) Mobile.validateRoutingRulesWithGeo(rules, site, ip)
            check(staged.renameTo(file(context, kind))) { "Cannot replace ${kind.fileName}" }
        }
    }

    private fun <T> https(address: String, action: (InputStream) -> T): T {
        var url = URL(address)
        repeat(6) {
            require(url.protocol == "https" && url.userInfo == null) { "Unsafe geodata download redirect" }
            val conn = url.openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("Accept-Encoding", "identity")
                val status = conn.responseCode
                if (status in 300..399) {
                    url = URL(url, requireNotNull(conn.getHeaderField("Location")) { "Invalid download redirect" })
                } else {
                    check(status == 200) { "Geodata download returned HTTP $status" }
                    check(conn.contentLengthLong <= MAX_BYTES) { "Geodata file exceeds 64 MiB" }
                    return conn.inputStream.use(action)
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Too many geodata download redirects")
    }

    private fun InputStream.readLimited(max: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        transfer(this, max) { buffer, count -> out.write(buffer, 0, count) }
        return out.toByteArray()
    }

    private inline fun transfer(input: InputStream, max: Long, write: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(65536)
        var total = 0L
        val deadline = android.os.SystemClock.elapsedRealtime() + 180_000
        while (true) {
            check(!Thread.currentThread().isInterrupted && android.os.SystemClock.elapsedRealtime() < deadline) { "Geodata transfer timed out or cancelled" }
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            check(total <= max) { "Geodata file exceeds size limit" }
            if (n > 0) write(buffer, n)
        }
        check(total > 0) { "Empty geodata file" }
    }
}
