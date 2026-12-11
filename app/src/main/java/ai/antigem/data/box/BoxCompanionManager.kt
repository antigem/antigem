package ai.antigem.data.box

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class BoxClonedApp(
    val spaceId: Int,
    val packageName: String,
    val name: String,
)

data class BoxCompanionStatus(
    val connected: Boolean = false,
    val bridgeAllowed: Boolean = true,
    val boxVersion: String = "",
    val lsplantActive: Boolean = false,
    val spacesCount: Int = 0,
    val toolsCount: Int = 0,
    val clonedApps: List<BoxClonedApp> = emptyList(),
    val lastError: String? = null,
)

/**
 * Manages the standalone Binder handshake and authenticated localhost HTTP MCP proxy
 * to `ai.antigem.box` (separate UID, zero `sharedUserId`), enforcing user-approved
 * cloned-app allowlisting before forwarding tool calls.
 */
object BoxCompanionManager {
    private const val TAG = "BoxCompanion"
    private const val ACTION_COMPANION_BRIDGE = "ai.antigem.box.action.COMPANION_BRIDGE"
    private const val INTERFACE_DESCRIPTOR = "ai.antigem.box.IBoxCompanion"
    private const val TX_PING = IBinder.FIRST_CALL_TRANSACTION + 1
    private const val TX_ENSURE_MCP = IBinder.FIRST_CALL_TRANSACTION + 2
    private const val TX_DISCONNECT = IBinder.FIRST_CALL_TRANSACTION + 3

    private const val PREFS = "antigem_box_prefs"
    private const val KEY_REQUIRE_ALLOWLIST = "require_allowlist"
    private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
    private const val KEY_ALLOW_MANAGEMENT = "allow_management_tools"
    private const val KEY_AUTO_START = "auto_start_box"

    private val APP_TARGET_TOOLS = setOf(
        "box_launch_app",
        "box_stop_app",
        "app_get_ui_tree",
        "app_screenshot",
        "app_tap",
        "app_type_text",
        "app_scroll",
        "app_press_key",
        "app_wait_for",
    )

    private val MANAGEMENT_TOOLS = setOf(
        "box_create_space",
        "box_delete_space",
        "box_clone_app",
        "box_install_apk",
        "box_uninstall_app",
        "box_set_xposed_config",
        "box_set_xposed_prefs",
        "box_device_profile",
        "box_push_media",
    )

    private data class CachedEndpoint(val port: Int, val token: String)

    private val _status = MutableStateFlow(BoxCompanionStatus())
    val status: StateFlow<BoxCompanionStatus> = _status.asStateFlow()

    private val bindMutex = Mutex()
    @Volatile private var boundContext: Context? = null
    @Volatile private var boundConnection: ServiceConnection? = null
    @Volatile private var remoteBinder: IBinder? = null
    @Volatile private var cachedEndpoint: CachedEndpoint? = null

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // ---- Policy Preferences ----

    object Prefs {
        private fun sp(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun requireAllowlist(c: Context): Boolean = sp(c).getBoolean(KEY_REQUIRE_ALLOWLIST, true)
        fun setRequireAllowlist(c: Context, value: Boolean) {
            sp(c).edit().putBoolean(KEY_REQUIRE_ALLOWLIST, value).apply()
        }

        fun allowedPackages(c: Context): Set<String> =
            sp(c).getStringSet(KEY_ALLOWED_PACKAGES, emptySet())?.toSet().orEmpty()

        fun setAllowedPackages(c: Context, pkgs: Set<String>) {
            sp(c).edit().putStringSet(KEY_ALLOWED_PACKAGES, pkgs.toSet()).apply()
        }

        fun setPackageAllowed(c: Context, pkg: String, allowed: Boolean): Set<String> {
            val next = allowedPackages(c).toMutableSet()
            if (allowed) next.add(pkg) else next.remove(pkg)
            setAllowedPackages(c, next)
            return next
        }

        fun allowManagementTools(c: Context): Boolean = sp(c).getBoolean(KEY_ALLOW_MANAGEMENT, false)
        fun setAllowManagementTools(c: Context, value: Boolean) {
            sp(c).edit().putBoolean(KEY_ALLOW_MANAGEMENT, value).apply()
        }

        fun autoStartBox(c: Context): Boolean = sp(c).getBoolean(KEY_AUTO_START, true)
        fun setAutoStartBox(c: Context, value: Boolean) {
            sp(c).edit().putBoolean(KEY_AUTO_START, value).apply()
        }
    }

    // ---- Binder Lifecycle ----

    private suspend fun ensureBinder(context: Context): IBinder? {
        val current = remoteBinder
        if (current != null && current.isBinderAlive) return current
        return bindMutex.withLock {
            val recheck = remoteBinder
            if (recheck != null && recheck.isBinderAlive) return@withLock recheck

            val appCtx = context.applicationContext
            unbindLocked()
            val deferred = CompletableDeferred<IBinder?>()
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    remoteBinder = service
                    if (!deferred.isCompleted) deferred.complete(service)
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    remoteBinder = null
                    cachedEndpoint = null
                    _status.value = _status.value.copy(connected = false)
                    if (!deferred.isCompleted) deferred.complete(null)
                }

                override fun onBindingDied(name: ComponentName?) {
                    remoteBinder = null
                    cachedEndpoint = null
                    _status.value = _status.value.copy(connected = false)
                    if (!deferred.isCompleted) deferred.complete(null)
                }

                override fun onNullBinding(name: ComponentName?) {
                    if (!deferred.isCompleted) deferred.complete(null)
                }
            }

            val intent = Intent(ACTION_COMPANION_BRIDGE).setPackage(BoxFeature.BOX_PACKAGE)
            val ok = runCatching {
                appCtx.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (!ok) {
                Log.w(TAG, "bindService to ${BoxFeature.BOX_PACKAGE} returned false")
                return@withLock null
            }
            boundContext = appCtx
            boundConnection = conn
            val binder = withTimeoutOrNull(5_000L) { deferred.await() }
            if (binder == null) {
                unbindLocked()
            }
            binder
        }
    }

    private fun unbindLocked() {
        val ctx = boundContext
        val conn = boundConnection
        remoteBinder = null
        cachedEndpoint = null
        boundContext = null
        boundConnection = null
        if (ctx != null && conn != null) {
            runCatching { ctx.unbindService(conn) }
        }
    }

    fun disconnect(context: Context) {
        val binder = remoteBinder
        if (binder != null && binder.isBinderAlive) {
            runCatching { transact(binder, TX_DISCONNECT) }
        }
        unbindLocked()
        _status.value = _status.value.copy(connected = false)
    }

    private fun transact(binder: IBinder, code: Int): JSONObject? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(INTERFACE_DESCRIPTOR)
            val ok = binder.transact(code, data, reply, 0)
            if (!ok) return null
            reply.readException()
            val str = reply.readString() ?: return null
            JSONObject(str)
        } catch (t: Throwable) {
            Log.w(TAG, "Companion binder tx=$code failed: ${t.message}")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // ---- Status & Handshake ----

    suspend fun ping(context: Context): BoxCompanionStatus = withContext(Dispatchers.IO) {
        BoxFeature.refresh(context)
        if (!BoxFeature.installed.value) {
            val st = BoxCompanionStatus(connected = false, lastError = "AntiGem Box is not installed")
            _status.value = st
            return@withContext st
        }
        val binder = ensureBinder(context)
        if (binder == null) {
            val st = _status.value.copy(
                connected = false,
                lastError = "Could not bind to AntiGem Box Companion Service. Update AntiGem Box if needed.",
            )
            _status.value = st
            return@withContext st
        }
        val res = transact(binder, TX_PING)
        if (res == null || !res.optBoolean("ok", false)) {
            val err = res?.optString("error")?.takeIf { it.isNotBlank() } ?: "Companion handshake failed"
            val st = _status.value.copy(connected = false, lastError = err)
            _status.value = st
            return@withContext st
        }
        val apps = parseClonedApps(res.optJSONArray("cloned_apps"))
        val st = BoxCompanionStatus(
            connected = true,
            bridgeAllowed = res.optBoolean("allowed", true),
            boxVersion = res.optString("version"),
            lsplantActive = res.optBoolean("lsplant_active", false),
            spacesCount = res.optInt("spaces_count", 0),
            toolsCount = res.optInt("tools_count", 0),
            clonedApps = apps,
            lastError = null,
        )
        _status.value = st
        st
    }

    private suspend fun ensureEndpoint(context: Context, forceRefresh: Boolean = false): Pair<CachedEndpoint?, String?> {
        if (!forceRefresh) {
            cachedEndpoint?.let { return it to null }
        }
        val binder = ensureBinder(context)
            ?: return null to "Could not connect to AntiGem Box Companion Service. Make sure AntiGem Box is installed and updated."
        if (!Prefs.autoStartBox(context)) {
            val pingRes = transact(binder, TX_PING)
            if (pingRes == null || !pingRes.optBoolean("server_running", false)) {
                return null to "AntiGem Box MCP server is stopped and auto-start is off (enable auto-start in Settings → AntiGem Box, or start the server in AntiGem Box)."
            }
        }
        val res = transact(binder, TX_ENSURE_MCP)
            ?: return null to "AntiGem Box companion handshake failed."
        if (!res.optBoolean("ok", false)) {
            val allowed = res.optBoolean("allowed", true)
            _status.value = _status.value.copy(bridgeAllowed = allowed, lastError = res.optString("error"))
            return null to (res.optString("error").takeIf { it.isNotBlank() } ?: "AntiGem Box rejected the companion handshake.")
        }
        val port = res.optInt("port", 0)
        val token = res.optString("token", "")
        if (port <= 0) return null to "AntiGem Box returned an invalid MCP port."
        val ep = CachedEndpoint(port = port, token = token)
        cachedEndpoint = ep
        _status.value = _status.value.copy(
            connected = true,
            bridgeAllowed = true,
            boxVersion = res.optString("version", _status.value.boxVersion),
            toolsCount = res.optInt("tools_count", _status.value.toolsCount),
            lastError = null,
        )
        return ep to null
    }

    // ---- MCP Proxy for AndroidLocalBridgeServer (/box) ----

    suspend fun proxyMcp(context: Context, method: String, body: String): Triple<Int, String, String> {
        if (method != "POST") {
            return Triple(
                405,
                "application/json",
                """{"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":"Use POST for MCP requests"}}""",
            )
        }
        if (!BoxFeature.isActive(context)) {
            BoxFeature.offMcpAnswer(body)?.let { return it }
        }

        val reqJson = runCatching { JSONObject(body) }.getOrNull()
        val id = reqJson?.opt("id")
        val rpcMethod = reqJson?.optString("method").orEmpty()

        val (endpoint, err) = ensureEndpoint(context)
        if (endpoint == null) {
            return Triple(200, "application/json", jsonRpcError(id, -32603, err ?: "AntiGem Box unavailable"))
        }

        // Enforce user-approved allowlist & management gate before forwarding tool calls
        if (rpcMethod == "tools/call" && reqJson != null) {
            val denial = checkToolPolicy(context, endpoint, reqJson)
            if (denial != null) {
                return Triple(200, "application/json", jsonRpcError(id, -32001, denial))
            }
        }

        val forwarded = forwardHttp(endpoint, body)
        val result = if (forwarded == null || forwarded.first == 401) {
            // Box may have restarted and rotated its ephemeral token: re-handshake once
            cachedEndpoint = null
            val (refreshed, retryErr) = ensureEndpoint(context, forceRefresh = true)
            if (refreshed == null) {
                return Triple(200, "application/json", jsonRpcError(id, -32603, retryErr ?: "AntiGem Box disconnected"))
            }
            forwardHttp(refreshed, body)
                ?: return Triple(200, "application/json", jsonRpcError(id, -32603, "AntiGem Box HTTP request failed"))
        } else {
            forwarded
        }

        // Annotate initialize instructions with the active allowlist policy so agents know what's approved
        if (rpcMethod == "initialize" && result.first == 200 && result.third.isNotBlank()) {
            val annotated = runCatching { annotateInitialize(context, result.third) }.getOrNull()
            if (annotated != null) {
                return Triple(200, "application/json", annotated)
            }
        }
        return result
    }

    private suspend fun checkToolPolicy(
        context: Context,
        endpoint: CachedEndpoint,
        reqJson: JSONObject,
    ): String? {
        val params = reqJson.optJSONObject("params") ?: return null
        val toolName = params.optString("name")
        val args = params.optJSONObject("arguments") ?: JSONObject()

        if (toolName in MANAGEMENT_TOOLS && !Prefs.allowManagementTools(context)) {
            return "Tool '$toolName' modifies AntiGem Box spaces, apps, media or Xposed settings, which is disabled. " +
                "Ask the user to enable 'Allow container & Xposed management' in AntiGem → Settings → AntiGem Box."
        }

        if (toolName in APP_TARGET_TOOLS && Prefs.requireAllowlist(context)) {
            val allowed = Prefs.allowedPackages(context)
            var targetPkg = args.optString("package").trim()
            if (targetPkg.isEmpty() && toolName.startsWith("app_")) {
                // Resolve which active cloned app Box would target so omitting `package` can't bypass allowlist
                val spaceFilter = if (args.has("space_id")) args.optInt("space_id", -1) else -1
                targetPkg = resolveActivePackage(endpoint, spaceFilter).orEmpty()
            }
            if (targetPkg.isEmpty()) {
                return "No approved cloned app is targeted or active. Pass an approved package name, " +
                    "or ask the user to approve apps in AntiGem → Settings → AntiGem Box."
            }
            if (targetPkg !in allowed) {
                return "App '$targetPkg' is not approved for AI automation in AntiGem Box. " +
                    "Ask the user to check '$targetPkg' under AntiGem → Settings → AntiGem Box → Approved Cloned Apps."
            }
        }
        return null
    }

    private suspend fun resolveActivePackage(endpoint: CachedEndpoint, spaceFilter: Int): String? {
        val probe = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", "allowlist-probe")
            .put("method", "tools/call")
            .put("params", JSONObject().put("name", "app_list_active").put("arguments", JSONObject()))
            .toString()
        val resp = forwardHttp(endpoint, probe) ?: return null
        if (resp.first != 200) return null
        return runCatching {
            val text = JSONObject(resp.third)
                .optJSONObject("result")
                ?.optJSONArray("content")
                ?.optJSONObject(0)
                ?.optString("text")
                ?: return null
            val active = JSONObject(text).optJSONArray("active_apps") ?: return null
            var bestPkg: String? = null
            var bestTs = Long.MIN_VALUE
            for (i in 0 until active.length()) {
                val item = active.optJSONObject(i) ?: continue
                if (spaceFilter >= 0 && item.optInt("space_id", -1) != spaceFilter) continue
                val ts = item.optLong("last_active_ms", 0L)
                if (ts >= bestTs) {
                    bestTs = ts
                    bestPkg = item.optString("package").takeIf { it.isNotBlank() }
                }
            }
            bestPkg
        }.getOrNull()
    }

    private fun annotateInitialize(context: Context, body: String): String {
        val json = JSONObject(body)
        val result = json.optJSONObject("result") ?: return body
        val policy = buildString {
            append("Connected to standalone AntiGem Box (isolated UID). ")
            if (Prefs.requireAllowlist(context)) {
                val allowed = Prefs.allowedPackages(context).sorted()
                if (allowed.isEmpty()) {
                    append("App allowlist is ON with no apps approved yet (user configures in AntiGem → Settings → AntiGem Box). ")
                } else {
                    append("Approved cloned apps: ${allowed.joinToString(", ")}. ")
                }
            } else {
                append("App allowlist is OFF (all cloned apps allowed). ")
            }
            if (!Prefs.allowManagementTools(context)) {
                append("Container/APK/Xposed management tools are currently locked by user settings.")
            }
        }
        val prev = result.optString("instructions")
        result.put("instructions", if (prev.isBlank()) policy else "$prev\n$policy")
        return json.toString()
    }

    private suspend fun forwardHttp(endpoint: CachedEndpoint, body: String): Triple<Int, String, String>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val builder = Request.Builder()
                    .url("http://127.0.0.1:${endpoint.port}/mcp")
                    .post(body.toRequestBody("application/json".toMediaType()))
                if (endpoint.token.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${endpoint.token}")
                }
                http.newCall(builder.build()).execute().use { r ->
                    Triple(
                        r.code,
                        r.header("Content-Type") ?: "application/json",
                        r.body?.string().orEmpty(),
                    )
                }
            }.getOrNull()
        }

    private fun parseClonedApps(arr: JSONArray?): List<BoxClonedApp> {
        if (arr == null) return emptyList()
        val list = ArrayList<BoxClonedApp>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val pkg = obj.optString("package")
            if (pkg.isBlank()) continue
            list.add(
                BoxClonedApp(
                    spaceId = obj.optInt("space_id", 0),
                    packageName = pkg,
                    name = obj.optString("name", pkg),
                ),
            )
        }
        return list.sortedWith(compareBy<BoxClonedApp> { it.spaceId }.thenBy { it.name.lowercase() })
    }

    private fun jsonRpcError(id: Any?, code: Int, message: String): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id ?: JSONObject.NULL)
            .put("error", JSONObject().put("code", code).put("message", message))
            .toString()
}
