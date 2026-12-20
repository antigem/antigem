package ai.antigem.data.remote.tailscale

import ai.antigem.data.remote.core.LocalDirectProxySelector
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * Resolves `*.ts.net` names from the in-app Tailscale node's peer list (zero OS DNS lookup) and
 * turns literal Tailscale IPs into `InetAddress` without DNS. Everything else uses [Dns.SYSTEM].
 */
object TailnetDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (!TailscaleNode.isEnabledFor(hostname)) return Dns.SYSTEM.lookup(hostname)
        val ip = TailscaleNode.resolveTailnetIp(hostname)
        val bytes = InetAddress.getByName(ip).address
        return listOf(InetAddress.getByAddress(hostname, bytes))
    }
}

/**
 * Routes TCP connections for tailnet hosts (`*.ts.net`, `100.64.0.0/10`, `fd7a:115c:a1e0::/48`)
 * through the in-app `tsnet` HTTP CONNECT proxy when built-in Tailscale is enabled.
 *
 * Unlike an HTTP proxy in OkHttp, tunneling at the socket layer works identically for `http://`,
 * `https://` (TLS SNI preserved), `ws://`, `wss://`, and `H2_PRIOR_KNOWLEDGE` gRPC to `agy --hub`.
 */
object TailnetSocketFactory : SocketFactory() {
    private val defaultFactory = getDefault()

    override fun createSocket(): Socket = TailnetSocket()

    override fun createSocket(host: String, port: Int): Socket =
        if (TailscaleNode.isEnabledFor(host)) {
            TailnetSocket().apply { connect(InetSocketAddress.createUnresolved(host, port)) }
        } else {
            defaultFactory.createSocket(host, port)
        }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        if (TailscaleNode.isEnabledFor(host)) {
            TailnetSocket().apply {
                bind(InetSocketAddress(localHost, localPort))
                connect(InetSocketAddress.createUnresolved(host, port))
            }
        } else {
            defaultFactory.createSocket(host, port, localHost, localPort)
        }

    override fun createSocket(host: InetAddress, port: Int): Socket {
        val target = host.hostAddress ?: host.hostName
        return if (TailscaleNode.isEnabledFor(target) || TailscaleNode.isEnabledFor(host.hostName)) {
            TailnetSocket().apply { connect(InetSocketAddress(host, port)) }
        } else {
            defaultFactory.createSocket(host, port)
        }
    }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket {
        val target = address.hostAddress ?: address.hostName
        return if (TailscaleNode.isEnabledFor(target) || TailscaleNode.isEnabledFor(address.hostName)) {
            TailnetSocket().apply {
                bind(InetSocketAddress(localAddress, localPort))
                connect(InetSocketAddress(address, port))
            }
        } else {
            defaultFactory.createSocket(address, port, localAddress, localPort)
        }
    }

    private class TailnetSocket : Socket() {
        override fun connect(endpoint: SocketAddress) {
            connect(endpoint, 0)
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val inet = endpoint as? InetSocketAddress
            val addr = if (inet != null && !inet.isUnresolved) inet.address else null
            val rawHost = addr?.hostName?.takeIf { it.isNotBlank() } ?: inet?.hostString
            val rawIp = addr?.hostAddress?.takeIf { it.isNotBlank() }
            val isTailnet = TailscaleNode.isEnabledFor(rawHost) || TailscaleNode.isEnabledFor(rawIp)
            if (inet != null && isTailnet) {
                val target = if (rawIp != null && isTailnetHost(rawIp)) rawIp else rawHost.orEmpty()
                TailscaleNode.establishConnectTunnel(this, target, inet.port, timeout)
            } else {
                super.connect(endpoint, timeout)
            }
        }
    }
}

/** Shared helper for all OkHttp clients that talk to the bridge or AGY hub. */
fun OkHttpClient.Builder.tailnetProxy(): OkHttpClient.Builder =
    proxySelector(LocalDirectProxySelector)
        .dns(TailnetDns)
        .socketFactory(TailnetSocketFactory)
