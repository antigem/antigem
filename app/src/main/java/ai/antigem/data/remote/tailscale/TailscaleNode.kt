package ai.antigem.data.remote.tailscale

import ai.antigem.data.preferences.AuthPreferences
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import tsbridge.Tsbridge
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** One device in the user's tailnet. */
data class TailnetPeer(
    val name: String,
    /** MagicDNS name, `machine.tailnet.ts.net`. */
    val dnsName: String,
    val ip: String,
    val os: String,
    val online: Boolean,
    /** True once traffic goes straight to it; false while it goes through a Tailscale relay. */
    val direct: Boolean,
    /** The relay region (e.g. `fra`), when relayed. */
    val relay: String,
)

/** What the in-app Tailscale node is doing. */
data class TailscaleStatus(
    val state: State,
    /** The Tailscale login page for this device, while it needs one. */
    val authUrl: String = "",
    /** This device's MagicDNS name. */
    val self: String = "",
    val selfIp: String = "",
    /** The Tailscale account, e.g. an email. */
    val user: String = "",
    val tailnet: String = "",
    val peers: List<TailnetPeer> = emptyList(),
    val error: String? = null,
) {
    enum class State { Off, Starting, NeedsLogin, NeedsMachineAuth, Running, Stopped, Unavailable, Error }
}

/** The tunnel is up but this device is not signed in to Tailscale yet. */
class TailscaleLoginNeeded : IOException("Sign in to built-in Tailscale first, with the same account as your server.")

/**
 * Tailscale inside the app (`tsnet` through gomobile): the app joins the user's tailnet itself,
 * with no separate Tailscale app and without taking Android's VPN slot. HTTP, WebSocket, gRPC
 * (including h2c prior knowledge) and SSH reach tailnet hosts through the authenticated local
 * HTTP CONNECT proxy on `127.0.0.1` opened by Go.
 *
 * Opt-in via [AuthPreferences.currentBuiltInTailscale] (off by default so users who run the
 * separate Tailscale Android app are unaffected).
 */
object TailscaleNode {
    private const val TAG = "TailscaleNode"
    private const val PROXY_USER = "antigem"
    private const val RUNNING_POLL_MS = 10_000L
    private const val WAITING_POLL_MS = 1_500L
    private const val CONNECT_WAIT_MS = 25_000L
    private const val LOGIN_URL_TRIES = 30
    private const val MAX_CONNECT_HEADER_BYTES = 8192

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Calls into Go run on one thread at a time, so a slow status never overlaps a start or stop.
    private val goThread = Executors.newSingleThreadExecutor { r -> Thread(r, "tailscale") }
    private val lifecycle = Mutex()

    @Volatile private var appContext: Context? = null
    @Volatile private var proxyPort: Int = 0
    @Volatile private var secret: String = ""
    private var pollJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val _status = MutableStateFlow(TailscaleStatus(TailscaleStatus.State.Off))
    val status: StateFlow<TailscaleStatus> = _status.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        if (AuthPreferences.currentRemoteMode && AuthPreferences.currentBuiltInTailscale) {
            scope.launch {
                runCatching { start() }.onFailure { Log.w(TAG, "Auto-start failed: ${it.message}") }
            }
        }
    }

    /** True when built-in Tailscale is turned on and should carry [host]. */
    fun isEnabledFor(host: String?): Boolean =
        AuthPreferences.currentBuiltInTailscale && !host.isNullOrBlank() && isTailnetHost(host)

    /** True while the local CONNECT proxy is listening and ready. */
    fun isProxyReady(): Boolean = proxyPort > 0 && secret.isNotEmpty()

    /** Starts the node; does nothing when already running. Throws [IOException] when it cannot start. */
    suspend fun start(context: Context? = null) {
        context?.let { appContext = it.applicationContext }
        // Not cancellable: a start cut in half would leave the node running with nothing watching it.
        withContext(NonCancellable) { lifecycle.withLock { startLocked() } }
    }

    private suspend fun startLocked() {
        if (isProxyReady()) return
        val ctx = appContext ?: throw IOException("App context is not ready yet.")
        _status.value = TailscaleStatus(TailscaleStatus.State.Starting)
        try {
            onGo {
                val dir = File(ctx.filesDir, "tailscale")
                Tsbridge.start(dir.path, deviceName(), NetInfo)
                val port = Tsbridge.proxyAddress().substringAfterLast(':').toInt()
                val key = Tsbridge.proxySecret()
                if (port <= 0 || key.isEmpty()) throw IOException("Tailscale proxy did not start.")
                secret = key
                proxyPort = port
            }
        } catch (e: Throwable) {
            // UnsatisfiedLinkError lands here too (e.g. armeabi-v7a build without libgojni.so).
            Log.e(TAG, "Could not start", e)
            proxyPort = 0
            secret = ""
            _status.value = TailscaleStatus(TailscaleStatus.State.Unavailable, error = e.message ?: e.toString())
            throw IOException("Built-in Tailscale could not start on this device: ${e.message ?: e}", e)
        }
        val version = runCatching { onGo { Tsbridge.version() } }.getOrDefault("?")
        Log.i(TAG, "Started, tailscale $version (proxy 127.0.0.1:$proxyPort)")
        watchNetwork()
        pollJob = scope.launch {
            while (isActive) {
                val s = refresh()
                delay(if (s.state == TailscaleStatus.State.Running) RUNNING_POLL_MS else WAITING_POLL_MS)
            }
        }
    }

    /** Stops the node. Its login stays in `filesDir/tailscale` for the next start. */
    suspend fun stop() {
        lifecycle.withLock {
            if (!isProxyReady()) return
            pollJob?.cancel()
            pollJob = null
            unwatchNetwork()
            proxyPort = 0
            secret = ""
            runCatching { onGo { Tsbridge.stop() } }
            _status.value = TailscaleStatus(TailscaleStatus.State.Off)
        }
    }

    /** Reads the node's state now. */
    suspend fun refresh(): TailscaleStatus {
        if (!isProxyReady()) return _status.value
        val s = runCatching { parse(onGo { Tsbridge.status() }) }
            .getOrElse { TailscaleStatus(TailscaleStatus.State.Error, error = it.message) }
        _status.value = s
        return s
    }

    /** The Tailscale login page for this device, asking the control server for one if needed. */
    suspend fun loginUrl(context: Context? = null): String? {
        start(context)
        repeat(LOGIN_URL_TRIES) { attempt ->
            val s = refresh()
            if (s.state == TailscaleStatus.State.Running) return null
            if (s.authUrl.isNotEmpty()) return s.authUrl
            if (attempt == 0) runCatching { onGo { Tsbridge.login() } }
            delay(500)
        }
        return null
    }

    /** Removes this device from the tailnet. */
    suspend fun logout() {
        if (!isProxyReady()) return
        runCatching { onGo { Tsbridge.logout() } }.onFailure { Log.w(TAG, "Logout failed", it) }
        refresh()
    }

    /** Newest lines of the node's own log, for troubleshooting. */
    suspend fun logs(): String = runCatching { onGo { Tsbridge.logs() } }.getOrDefault("")

    /**
     * Brings the tunnel up when [host] is in the tailnet and built-in Tailscale is enabled.
     * Throws [IOException] with an actionable message if sign-in or approval is needed.
     */
    suspend fun ensureUp(host: String) {
        if (!isEnabledFor(host)) return
        if (isProxyReady() && _status.value.let { it.state == TailscaleStatus.State.Running && it.knows(host) }) return
        start()
        val s = withTimeoutOrNull(CONNECT_WAIT_MS) {
            var current = refresh()
            // "Running" arrives slightly before the peer list, so wait until the target is present.
            while (current.state == TailscaleStatus.State.Starting ||
                current.state == TailscaleStatus.State.Stopped ||
                (current.state == TailscaleStatus.State.Running && !current.knows(host))
            ) {
                delay(300)
                current = refresh()
            }
            current
        } ?: _status.value
        when (s.state) {
            TailscaleStatus.State.Running -> if (!s.knows(host)) {
                throw IOException("Can't find $host in your tailnet. Check that the server is online in Tailscale.")
            }
            TailscaleStatus.State.NeedsLogin -> throw TailscaleLoginNeeded()
            TailscaleStatus.State.NeedsMachineAuth ->
                throw IOException("Approve this device in the Tailscale admin console (Machines).")
            else -> throw IOException("Built-in Tailscale is not connected yet (${s.state}${s.error?.let { ": $it" }.orEmpty()}).")
        }
    }

    /** Blocking wrapper for background-thread callers (OkHttp DNS/SocketFactory, JSch). */
    fun ensureUpBlocking(host: String) {
        if (!isEnabledFor(host)) return
        if (isProxyReady() && _status.value.let { it.state == TailscaleStatus.State.Running && it.knows(host) }) return
        runBlocking { ensureUp(host) }
    }

    /** Resolves a `*.ts.net` name from the tailnet peer list (or returns a Tailscale IP as-is). */
    fun resolveTailnetIp(host: String): String {
        val h = host.trim().trimEnd('.').removePrefix("[").removeSuffix("]")
        if (!h.lowercase().endsWith(".ts.net")) return h
        val cached = findPeerIp(h)
        if (cached != null) return cached
        ensureUpBlocking(h)
        return findPeerIp(h)
            ?: throw IOException("Can't find $h in your tailnet. Check that the server is online in Tailscale.")
    }

    private fun findPeerIp(dnsName: String): String? =
        _status.value.peers.firstOrNull {
            it.dnsName.trimEnd('.').equals(dnsName, ignoreCase = true) && it.ip.isNotBlank()
        }?.ip

    /** Asks the tunnel to check its relay and look for a new direct path after a stalled link. */
    fun stalled(host: String) {
        if (!isProxyReady() || !isEnabledFor(host)) return
        Log.i(TAG, "Connection to $host stalled; rebinding")
        goThread.execute { runCatching { Tsbridge.rebind() } }
    }

    /**
     * Connects [socket] to the local `tsnet` HTTP CONNECT proxy and establishes a raw TCP tunnel
     * to [host]:[port]. Reads byte-by-byte until `\r\n\r\n` so no post-200 bytes (SSH banner,
     * TLS ServerHello, HTTP/2 preface) are ever swallowed by a buffer.
     */
    @Throws(IOException::class)
    internal fun establishConnectTunnel(socket: Socket, host: String, port: Int, connectTimeoutMs: Int) {
        ensureUpBlocking(host)
        val pPort = proxyPort
        val key = secret
        if (pPort <= 0 || key.isEmpty()) throw IOException("Built-in Tailscale proxy is not running.")
        val targetHost = if (host.lowercase().endsWith(".ts.net")) resolveTailnetIp(host) else host.removePrefix("[").removeSuffix("]")
        val formattedTarget = if (':' in targetHost) "[$targetHost]" else targetHost

        val prevSoTimeout = runCatching { socket.soTimeout }.getOrDefault(0)
        val timeout = if (connectTimeoutMs > 0) connectTimeoutMs else 15_000
        socket.connect(InetSocketAddress("127.0.0.1", pPort), timeout)
        socket.soTimeout = timeout

        val auth = Base64.getEncoder().encodeToString("$PROXY_USER:$key".toByteArray(Charsets.UTF_8))
        val request = buildString {
            append("CONNECT ").append(formattedTarget).append(':').append(port).append(" HTTP/1.1\r\n")
            append("Host: ").append(formattedTarget).append(':').append(port).append("\r\n")
            append("Proxy-Authorization: Basic ").append(auth).append("\r\n")
            append("\r\n")
        }
        val out = socket.getOutputStream()
        out.write(request.toByteArray(Charsets.ISO_8859_1))
        out.flush()

        val header = readHttpHeader(socket.getInputStream())
        val statusLine = header.lineSequence().firstOrNull().orEmpty()
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
        if (code != 200) {
            runCatching { socket.close() }
            throw IOException("Tailscale proxy refused $formattedTarget:$port ($statusLine)")
        }
        socket.soTimeout = prevSoTimeout
    }

    private fun readHttpHeader(input: InputStream): String {
        val bytes = ArrayList<Byte>(128)
        var matched = 0
        val endSeq = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (bytes.size < MAX_CONNECT_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) throw IOException("Tailscale proxy closed connection before replying.")
            bytes.add(b.toByte())
            matched = when {
                b.toByte() == endSeq[matched] -> matched + 1
                b.toByte() == endSeq[0] -> 1
                else -> 0
            }
            if (matched == endSeq.size) {
                return String(bytes.toByteArray(), Charsets.ISO_8859_1)
            }
        }
        throw IOException("Tailscale proxy reply header was too large.")
    }

    /** JSch [com.jcraft.jsch.SocketFactory] that tunnels SSH over the in-app `tsnet` node. */
    fun createJschSocketFactory(connectTimeoutMs: Int): com.jcraft.jsch.SocketFactory =
        object : com.jcraft.jsch.SocketFactory {
            override fun createSocket(host: String, port: Int): Socket {
                val socket = Socket()
                establishConnectTunnel(socket, host, port, connectTimeoutMs)
                return socket
            }

            override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
            override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
        }

    /** True when [host] is a Tailscale IP, or a MagicDNS name already present in this node's peer list. */
    private fun TailscaleStatus.knows(host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase()
        if (!h.endsWith(".ts.net")) return true
        return peers.any { it.dnsName.trimEnd('.').equals(h, ignoreCase = true) }
    }

    private suspend fun <T> onGo(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            goThread.submit(Callable { block() }).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun watchNetwork() {
        val ctx = appContext ?: return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                val iface = lp.interfaceName.orEmpty()
                // Avoid RouteInfo.hasGateway() (API 29+) so minSdk 24 stays safe.
                val gateway = lp.routes.firstOrNull {
                    it.isDefaultRoute && it.gateway != null && it.gateway?.isAnyLocalAddress == false
                }?.gateway?.hostAddress.orEmpty()
                goThread.execute { runCatching { Tsbridge.networkChanged(iface, gateway) } }
            }

            override fun onLost(network: Network) {
                goThread.execute { runCatching { Tsbridge.networkChanged("", "") } }
            }
        }
        // Android tells apps about network changes; without this, Tailscale's own check runs every 10 minutes.
        runCatching { cm.registerDefaultNetworkCallback(callback) }
            .onSuccess { networkCallback = callback }
            .onFailure { Log.w(TAG, "No network callback", it) }
    }

    private fun unwatchNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
        val ctx = appContext ?: return
        runCatching { ctx.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
    }

    private fun parse(json: String): TailscaleStatus {
        val o = JSONObject(json)
        val state = when (o.optString("state")) {
            "Off" -> TailscaleStatus.State.Off
            "Starting", "NoState" -> TailscaleStatus.State.Starting
            "NeedsLogin" -> TailscaleStatus.State.NeedsLogin
            "NeedsMachineAuth" -> TailscaleStatus.State.NeedsMachineAuth
            "Running" -> TailscaleStatus.State.Running
            "Stopped" -> TailscaleStatus.State.Stopped
            else -> TailscaleStatus.State.Error
        }
        val peers = o.optJSONArray("peers")?.let { arr ->
            (0 until arr.length()).map { i ->
                val p = arr.getJSONObject(i)
                TailnetPeer(
                    name = p.optString("name"),
                    dnsName = p.optString("dns"),
                    ip = p.optString("ip"),
                    os = p.optString("os"),
                    online = p.optBoolean("online"),
                    direct = p.optString("curAddr").isNotEmpty(),
                    relay = p.optString("relay"),
                )
            }
        }.orEmpty()
        return TailscaleStatus(
            state = state,
            authUrl = o.optString("authURL"),
            self = o.optString("self"),
            selfIp = o.optString("selfIP"),
            user = o.optString("user"),
            tailnet = o.optString("tailnet"),
            peers = peers,
            error = o.optString("error").ifEmpty { null },
        )
    }

    /** How this phone shows up in the Tailscale admin console: `antigem-<model>`. */
    private fun deviceName(): String {
        val model = Build.MODEL.orEmpty().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return if (model.isEmpty()) "antigem" else "antigem-$model".take(60)
    }
}
