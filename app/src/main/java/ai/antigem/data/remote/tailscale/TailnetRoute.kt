package ai.antigem.data.remote.tailscale

/** A `…ts.net` MagicDNS name or a Tailscale address (100.64.0.0/10, fd7a:115c:a1e0::/48). */
fun isTailnetHost(host: String): Boolean {
    val h = host.trim().trimEnd('.').lowercase().removePrefix("[").removeSuffix("]")
    if (h.endsWith(".ts.net")) return true
    val v4 = h.split('.')
    if (v4.size == 4 && v4.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) }) {
        val a = v4[0].toInt()
        val b = v4[1].toInt()
        return a == 100 && b in 64..127
    }
    return h.startsWith("fd7a:115c:a1e0:")
}
