package ai.antigem.data.agent.acp

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Text-only links can have anchors. Downloadable artifacts can use non-secret
 * query parameters. Index and icon requests never use parameters. */
internal fun catalogUrl(raw: String, fetch: Boolean = false, strict: Boolean = false): String {
    require(raw.length in 9..2048 && raw.startsWith("https://") && '\\' !in raw &&
        raw.none { it.isWhitespace() || it.isISOControl() })
    val url = raw.toHttpUrl()
    val name = url.host.trimEnd('.')
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        '@' !in raw.removePrefix("https://").substringBefore('/') && url.port == 443)
    require('.' in name && ':' !in name && !name.last().isDigit() &&
        name.substringAfterLast('.') !in setOf("localhost", "local", "internal", "lan", "home", "arpa"))
    require(!fetch || url.fragment == null)
    require(!strict || (url.query == null && url.fragment == null))
    require(url.queryParameterNames.none {
        it.lowercase().contains(Regex("auth|token|password|signature|secret|credential|key"))
    })
    return url.toString()
}

internal fun catalogAddress(ip: InetAddress): Boolean {
    if (ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isAnyLocalAddress ||
        ip.isSiteLocalAddress || ip.isMulticastAddress) return false
    val b = ip.address.map { it.toInt() and 255 }
    if (b.size == 16) {
        // Global unicast only, excluding transition and documentation space.
        return b[0] in 32..63 && !(b[0] == 32 && (b[1] == 2 ||
            b[1] == 1 && (b[2] <= 1 || b[2] == 13 && b[3] == 184)))
    }
    return b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127 ||
        b[0] == 192 && b[1] == 0 || b[0] == 198 && b[1] in 18..19 ||
        b[0] == 198 && b[1] == 51 && b[2] == 100 || b[0] == 203 && b[1] == 0 && b[2] == 113)
}

internal fun InputStream.acpBounded(limit: Int): ByteArray = use {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (true) {
        val size = read(buf)
        if (size < 0) break
        require(size > 0 && out.size() + size <= limit)
        out.write(buf, 0, size)
    }
    out.toByteArray()
}

internal data class AcpDownload(val bytes: ByteArray?, val etag: String?)
internal fun interface AcpCatalogTransport {
    fun fetch(url: String, etag: String?, bearer: String?, icon: Boolean): AcpDownload
}

internal object AcpCatalogHttp : AcpCatalogTransport {
    private val http by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).also { if (it.any { ip -> !catalogAddress(ip) }) throw UnknownHostException() }
            }).build()
    }

    override fun fetch(url: String, etag: String?, bearer: String?, icon: Boolean): AcpDownload {
        require(bearer == null || !icon && url != ACP_PUBLIC && bearer.length in 1..2048 &&
            bearer.all { it.code in 33..126 })
        val request = Request.Builder().url(catalogUrl(url, strict = true))
            .header("Accept", if (icon) "image/svg+xml" else "application/json")
        if (etag != null) request.header("If-None-Match", etag)
        if (bearer != null) request.header("Authorization", "Bearer $bearer")
        return http.newCall(request.build()).execute().use { r ->
            if (r.code == 304 && etag != null) return@use AcpDownload(null, etag)
            require(r.code == 200)
            val body = requireNotNull(r.body)
            val max = if (icon) 64 * 1024 else ACP_INDEX_LIMIT
            require(body.contentLength() <= max)
            val type = body.contentType()?.let { it.type + "/" + it.subtype }
            require(if (icon) type == "image/svg+xml" else type == "application/json" || type == "text/plain")
            AcpDownload(body.byteStream().acpBounded(max), r.header("ETag")?.takeIf { it.length <= 256 })
        }
    }
}

/** Extract plain numeric paths only. The input never reaches an XML, HTML or
 * SVG renderer. No external references, script, entities, style or animation. */
internal data class AcpIcon(val width: Float, val height: Float, val paths: List<String>) {
    companion object {
        private val wrapper = Regex("""<svg\s+([^<>]{1,512})>([\s\S]+)</svg>""")
        private val viewBox = Regex("""\bviewBox=["']0[ ,]+0[ ,]+([0-9.]+)[ ,]+([0-9.]+)["']""")
        private val node = Regex("""<path\s+([^<>]{1,16384}?)(?:/>|>\s*</path>)""")
        private val coordinates = Regex("""(?:^|\s)d=["']([MmZzLlHhVvCcSsQqTtAa0-9.,+\s-]{1,16384})["']""")
        private val unsafe = Regex("""(?i)\bon\w+\s*=|href|style|url\s*\(|&|<!|<\?""")
        private val number = Regex("""[+-]?(?:[0-9]*\.)?[0-9]+""")
        fun decode(bytes: ByteArray): AcpIcon {
            require(bytes.size in 1..65536)
            val text = bytes.decodeToString(throwOnInvalidSequence = true).trim()
            require(!unsafe.containsMatchIn(text))
            val (attrs, body) = requireNotNull(wrapper.matchEntire(text)).destructured
            val (w, h) = requireNotNull(viewBox.find(attrs)).destructured
            val width = w.toFloat()
            val height = h.toFloat()
            require(width in 1f..1024f && height in 1f..1024f)
            val paths = node.findAll(body).map { match ->
                val path = requireNotNull(coordinates.find(match.groupValues[1])).groupValues[1]
                require(path.first() in "Mm" && number.findAll(path).all { it.value.toFloat() in -4096f..4096f })
                path
            }.take(33).toList()
            require(paths.size in 1..32 && node.replace(body, "").isBlank() && paths.sumOf { it.length } <= 16384)
            return AcpIcon(width, height, paths)
        }
    }
}
