package ai.antigem.data.remote.tailscale

import ai.antigem.data.local.LocalServerManager
import ai.antigem.data.pc.PcConnect
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.RemoteServerManager
import ai.antigem.data.ssh.SshSessionFactory
import android.content.Context
import android.content.SharedPreferences
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SavedTailscaleServer(
    val id: String,
    val name: String,
    val dnsName: String,
    val bridgeUrl: String,
    val hubUrl: String,
    val sshHost: String,
    val sshPort: Int,
    val sshUser: String,
    val sshPass: String = "",
    val token: String,
    val privateKey: String,
    val hostKeyType: String = "",
    val hostKey: String = "",
    val bridgeBin: String = "",
    val agyBin: String = "",
    val claudeBin: String = "",
    val openCodeBin: String = "",
    val codexBin: String = "",
    val lastUsedAt: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("dnsName", dnsName)
        .put("bridgeUrl", bridgeUrl)
        .put("hubUrl", hubUrl)
        .put("sshHost", sshHost)
        .put("sshPort", sshPort)
        .put("sshUser", sshUser)
        .put("sshPass", sshPass)
        .put("token", token)
        .put("privateKey", privateKey)
        .put("hostKeyType", hostKeyType)
        .put("hostKey", hostKey)
        .put("bridgeBin", bridgeBin)
        .put("agyBin", agyBin)
        .put("claudeBin", claudeBin)
        .put("openCodeBin", openCodeBin)
        .put("codexBin", codexBin)
        .put("lastUsedAt", lastUsedAt)

    companion object {
        fun fromJson(o: JSONObject): SavedTailscaleServer? = runCatching {
            SavedTailscaleServer(
                id = o.getString("id"),
                name = o.optString("name").ifBlank { o.optString("dnsName").substringBefore('.') },
                dnsName = o.optString("dnsName"),
                bridgeUrl = o.getString("bridgeUrl"),
                hubUrl = o.getString("hubUrl"),
                sshHost = o.optString("sshHost").ifBlank { o.optString("dnsName") },
                sshPort = o.optInt("sshPort", 22),
                sshUser = o.optString("sshUser"),
                sshPass = o.optString("sshPass"),
                token = o.optString("token"),
                privateKey = o.optString("privateKey"),
                hostKeyType = o.optString("hostKeyType"),
                hostKey = o.optString("hostKey"),
                bridgeBin = o.optString("bridgeBin"),
                agyBin = o.optString("agyBin"),
                claudeBin = o.optString("claudeBin"),
                openCodeBin = o.optString("openCodeBin"),
                codexBin = o.optString("codexBin"),
                lastUsedAt = o.optLong("lastUsedAt", 0L),
            )
        }.getOrNull()
    }
}

sealed interface TailscalePairResult {
    data class Paired(val server: SavedTailscaleServer) : TailscalePairResult
    data object NotOwner : TailscalePairResult
    data object DoorClosed : TailscalePairResult
}

/**
 * Manages zero-config one-tap pairing over Tailscale Serve (`/antigem-tailscale-pair`),
 * the phone's ECDSA SSH keypair for Tailscale servers, and the list of saved Tailscale servers.
 */
object TailscaleServerManager {
    private const val PREFS = "antigem_tailscale_servers"
    private const val KEY_SERVERS = "servers_json"
    private const val KEY_CLIENT_PRIV = "ts_ssh_private_key"
    private const val KEY_CLIENT_PUB = "ts_ssh_public_key"
    private const val PAIR_PATH = "/antigem-tailscale-pair"
    private const val RETRY_MS = 2_500L
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    @Volatile private var appContext: Context? = null
    private val _servers = MutableStateFlow<List<SavedTailscaleServer>>(emptyList())
    val servers: StateFlow<List<SavedTailscaleServer>> = _servers.asStateFlow()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .tailnetProxy()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        reload()
    }

    private fun prefs(context: Context? = appContext): SharedPreferences? =
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun reload() {
        val raw = prefs()?.getString(KEY_SERVERS, "[]") ?: "[]"
        val list = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { SavedTailscaleServer.fromJson(arr.getJSONObject(it)) }
                .sortedByDescending { it.lastUsedAt }
        }.getOrDefault(emptyList())
        _servers.value = list
    }

    private fun persist(list: List<SavedTailscaleServer>) {
        val sorted = list.sortedByDescending { it.lastUsedAt }
        prefs()?.edit()?.putString(KEY_SERVERS, JSONArray(sorted.map { it.toJson() }).toString())?.commit()
        _servers.value = sorted
    }

    fun saveServer(server: SavedTailscaleServer) {
        val current = _servers.value.filterNot { it.id.equals(server.id, ignoreCase = true) }
        persist(listOf(server) + current)
    }

    fun rename(id: String, newName: String) {
        val clean = newName.trim().take(48).ifBlank { return }
        persist(_servers.value.map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun forget(id: String) {
        val target = _servers.value.firstOrNull { it.id == id }
        if (target != null) {
            SshSessionFactory.forgetHostKey(target.sshHost, target.sshPort)
        }
        persist(_servers.value.filterNot { it.id == id })
    }

    /** Generates or returns this phone's ECDSA P-256 SSH keypair for paired Tailscale servers. */
    @Synchronized
    private fun clientKeyPair(context: Context): Pair<String, String> {
        val p = prefs(context) ?: throw IllegalStateException("App not ready.")
        val savedPriv = p.getString(KEY_CLIENT_PRIV, null)
        val savedPub = p.getString(KEY_CLIENT_PUB, null)
        if (!savedPriv.isNullOrBlank() && !savedPub.isNullOrBlank()) return savedPriv to savedPub

        val kp = KeyPair.genKeyPair(JSch(), KeyPair.ECDSA, 256)
        try {
            val privOut = ByteArrayOutputStream().also { kp.writePrivateKey(it) }
            val pubOut = ByteArrayOutputStream().also { kp.writePublicKey(it, "antigem-tailscale:${PcConnect.phoneId()}") }
            val priv = privOut.toString(Charsets.UTF_8.name())
            val pub = pubOut.toString(Charsets.UTF_8.name()).trim()
            p.edit().putString(KEY_CLIENT_PRIV, priv).putString(KEY_CLIENT_PUB, pub).commit()
            return priv to pub
        } finally {
            kp.dispose()
        }
    }

    fun normalizeHost(raw: String): String {
        val s = raw.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore('?')
            .trimEnd('.')
        return if (s.startsWith("[")) s else s.substringBefore(':')
    }

    /**
     * Pairs with a Tailscale server running `server/setup.sh`.
     * - First reuses any saved credentials for [rawHostOrUrl] if `/api/server/info` still accepts them.
     * - Otherwise knocks on `https://<host>/antigem-tailscale-pair` (with retry while `setup.sh`
     *   or Tailscale Serve TLS certificate issuance may still be finishing).
     */
    suspend fun pairWithServer(
        context: Context,
        rawHostOrUrl: String,
        waitForDoorMs: Long = 45_000L,
    ): TailscalePairResult = withContext(Dispatchers.IO) {
        init(context)
        val host = normalizeHost(rawHostOrUrl)
        if (host.isBlank()) throw IOException("Enter or select your Tailscale server first.")
        val base9443 = "https://$host:9443"
        val base443 = "https://$host"

        val prevTs = AuthPreferences.currentBuiltInTailscale
        AuthPreferences.currentBuiltInTailscale = true
        try {
            TailscaleNode.start(context)
            TailscaleNode.ensureUp(host)

            // Reuse existing saved credentials when the bridge on :9443 already accepts our token.
            _servers.value.firstOrNull {
                (it.dnsName.equals(host, ignoreCase = true) || it.id.equals(base9443, ignoreCase = true) || it.id.equals(base443, ignoreCase = true)) &&
                    it.token.length == AuthPreferences.TOKEN_LENGTH
            }?.let { saved ->
                val candidateBridge = if (saved.bridgeUrl.contains(":9443")) saved.bridgeUrl else base9443
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("${candidateBridge.trimEnd('/')}/api/server/info")
                        .header(AuthPreferences.buildFramedHeader(saved.token), "true")
                        .get()
                        .build()
                    http.newCall(req).execute().use { it.code == 200 }
                }.getOrDefault(false)
                if (ok) {
                    val fixedHub = if (saved.hubUrl.startsWith("https://", ignoreCase = true)) {
                        "http://" + saved.hubUrl.substring(8)
                    } else {
                        saved.hubUrl.ifBlank { "http://$host:8443" }
                    }
                    val updated = saved.copy(
                        id = base9443,
                        bridgeUrl = candidateBridge,
                        hubUrl = fixedHub,
                        lastUsedAt = System.currentTimeMillis(),
                    )
                    saveServer(updated)
                    return@withContext TailscalePairResult.Paired(updated)
                }
            }

            val (privKey, pubKey) = clientKeyPair(context)
            val bodyJson = JSONObject()
                .put("publicKey", pubKey)
                .put("phoneName", PcConnect.phoneName())
                .toString()

            val deadline = System.currentTimeMillis() + waitForDoorMs
            var doorNotFoundCount = 0

            val pairBases = listOf(base9443, base443)
            var attemptIdx = 0
            while (true) {
                val targetBase = pairBases[attemptIdx % pairBases.size]
                attemptIdx++
                try {
                    val req = Request.Builder()
                        .url("$targetBase$PAIR_PATH")
                        .post(bodyJson.toRequestBody(JSON_TYPE))
                        .build()
                    http.newCall(req).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        when {
                            resp.code == 200 && json != null -> {
                                val dns = json.optString("dnsName").trimEnd('.').ifBlank { host }
                                val sshHost = json.optString("sshHost").ifBlank { dns }
                                val sshPort = json.optInt("sshPort", 22)
                                val sshUser = json.optString("sshUser").ifBlank {
                                    throw IOException("Server did not return an SSH user.")
                                }
                                val token = json.optString("token").ifBlank {
                                    throw IOException("Server did not return a bridge token.")
                                }
                                val bridgeUrl = json.optString("bridgeUrl").ifBlank { "https://$dns:9443" }
                                val hubUrl = json.optString("hubUrl").ifBlank { "http://$dns:8443" }
                                val chosenKey = chooseHostKey(json.optJSONArray("hostKeys"))
                                if (chosenKey != null) {
                                    SshSessionFactory.pinHostKey(sshHost, sshPort, chosenKey.second)
                                }
                                val server = SavedTailscaleServer(
                                    id = bridgeUrl.trimEnd('/'),
                                    name = json.optString("serverName").ifBlank { dns.substringBefore('.') },
                                    dnsName = dns,
                                    bridgeUrl = bridgeUrl,
                                    hubUrl = hubUrl,
                                    sshHost = sshHost,
                                    sshPort = sshPort,
                                    sshUser = sshUser,
                                    token = token,
                                    privateKey = privKey,
                                    hostKeyType = chosenKey?.first.orEmpty(),
                                    hostKey = chosenKey?.second.orEmpty(),
                                    bridgeBin = json.optString("bridgeBin"),
                                    agyBin = json.optString("agyBin"),
                                    claudeBin = json.optString("claudeBin"),
                                    openCodeBin = json.optString("openCodeBin"),
                                    codexBin = json.optString("codexBin"),
                                    lastUsedAt = System.currentTimeMillis(),
                                )
                                saveServer(server)
                                return@withContext TailscalePairResult.Paired(server)
                            }
                            resp.code == 403 && json?.optString("error") == "not_owner" -> {
                                return@withContext TailscalePairResult.NotOwner
                            }
                            else -> {
                                doorNotFoundCount++
                                if (waitForDoorMs <= 0L || doorNotFoundCount >= 3 || System.currentTimeMillis() >= deadline) {
                                    return@withContext TailscalePairResult.DoorClosed
                                }
                            }
                        }
                    }
                } catch (e: IOException) {
                    if (System.currentTimeMillis() >= deadline) {
                        throw IOException("Could not reach $host over Tailscale: ${e.message ?: "network error"}", e)
                    }
                }
                delay(RETRY_MS)
            }
        } finally {
            AuthPreferences.currentBuiltInTailscale = prevTs
        }
        @Suppress("UNREACHABLE_CODE")
        TailscalePairResult.DoorClosed
    }

    private fun chooseHostKey(arr: JSONArray?): Pair<String, String>? {
        if (arr == null) return null
        val entries = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val t = o.optString("type")
            val k = o.optString("key")
            if (t.isNotBlank() && k.isNotBlank()) t to k else null
        }
        return entries.firstOrNull { it.first == "ecdsa-sha2-nistp256" }
            ?: entries.firstOrNull { it.first == "ssh-rsa" }
            ?: entries.firstOrNull { it.first.startsWith("ecdsa-sha2-") }
            ?: entries.firstOrNull { it.first == "ssh-ed25519" }
    }

    /** Activates [server], writes all connection preferences synchronously, and reopens AntiGem. */
    suspend fun activateServerAndReopen(context: Context, server: SavedTailscaleServer) {
        val app = context.applicationContext
        init(app)
        if (!AuthPreferences.currentRemoteMode) {
            runCatching { LocalServerManager.stopServerCompletely() }
        } else {
            RemoteServerManager.disconnect()
        }
        if (PcConnect.active() != null) {
            PcConnect.setEnabled(false)
        }
        val prefs = AuthPreferences(app)
        prefs.applyTailscaleServer(
            hubUrl = server.hubUrl,
            bridgeUrl = server.bridgeUrl,
            token = server.token,
            sshHost = server.sshHost,
            sshPort = server.sshPort,
            sshUser = server.sshUser,
            sshPass = server.sshPass,
            privateKey = server.privateKey,
            bridgeBin = server.bridgeBin,
            agyBin = server.agyBin,
            claudeBin = server.claudeBin,
            openCodeBin = server.openCodeBin,
            codexBin = server.codexBin,
        )
        saveServer(server.copy(lastUsedAt = System.currentTimeMillis()))
        PcConnect.reopen(app)
    }

    /** Leaves Tailscale Server mode back to this phone's local runtime and reopens AntiGem. */
    suspend fun switchBackToPhoneAndReopen(context: Context) {
        val app = context.applicationContext
        RemoteServerManager.disconnect()
        TailscaleNode.stop()
        val prefs = AuthPreferences(app)
        prefs.saveRemoteModeSync(false)
        prefs.saveRemoteTunnelSync(false)
        prefs.saveBuiltInTailscaleSync(false)
        val chroot = prefs.isChrootModeSync()
        prefs.saveAgyHubUrl(AuthPreferences.defaultLocalHubUrl(chroot))
        prefs.saveAgyBridgeHttpUrl(AuthPreferences.defaultLocalBridgeUrl(chroot))
        PcConnect.reopen(app)
    }
}
