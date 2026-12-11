package ai.antigem.data.box

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * On/off switch and install state for the standalone AntiGem Box companion app (`ai.antigem.box`).
 *
 * Security & isolation:
 * - `ai.antigem.box` runs in its own separate package and Linux UID (zero `sharedUserId`) so cloned
 *   third-party apps and Xposed modules can never access AntiGem's files or Private Space vault.
 * - Off by default: MCP presets (`box_mcp` → `/box`) only appear once the user turns this switch on
 *   AND `ai.antigem.box` is installed.
 */
object BoxFeature {
    const val BOX_PACKAGE = "ai.antigem.box"
    const val RELEASES_URL = "https://github.com/antigem/antigem-box/releases"

    private const val PREFS = "antigem_box_prefs"
    private const val KEY_ON = "feature_on"

    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _installed = MutableStateFlow(false)
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    private val _installedVersion = MutableStateFlow<String?>(null)
    val installedVersion: StateFlow<String?> = _installedVersion.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    @Volatile private var app: Context? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (app != null) return
        val a = context.applicationContext
        app = a
        _on.value = prefs(a).getBoolean(KEY_ON, false)
        refresh(a)
    }

    fun isOn(context: Context): Boolean {
        init(context)
        return _on.value
    }

    fun isActive(context: Context): Boolean {
        init(context)
        refresh(context)
        return _active.value
    }

    fun refresh(context: Context) {
        val a = context.applicationContext
        val version = queryInstalledVersion(a)
        _installedVersion.value = version
        _installed.value = version != null
        _active.value = _on.value && version != null
    }

    fun setOn(context: Context, value: Boolean) {
        init(context)
        val a = context.applicationContext
        prefs(a).edit().putBoolean(KEY_ON, value).apply()
        _on.value = value
        if (!value) {
            BoxCompanionManager.disconnect(a)
        }
        refresh(a)
    }

    @Suppress("DEPRECATION")
    private fun queryInstalledVersion(context: Context): String? = runCatching {
        val info = context.packageManager.getPackageInfo(BOX_PACKAGE, 0)
        info.versionName ?: info.longVersionCode.toString()
    }.getOrNull()

    /** Empty-tools MCP response while AntiGem Box integration is off or not installed. */
    fun offMcpAnswer(body: String): Triple<Int, String, String>? {
        val req = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val id = req.opt("id")
        val method = req.optString("method")
        if (id == null || id == JSONObject.NULL) return Triple(202, "application/json", "")
        val out = JSONObject().put("jsonrpc", "2.0").put("id", id)
        val reason = if (!_installed.value) {
            "The standalone AntiGem Box companion app (ai.antigem.box) is not installed."
        } else {
            "AntiGem Box integration is turned off in AntiGem (Settings → AntiGem Box)."
        }
        when (method) {
            "initialize" -> out.put(
                "result",
                JSONObject()
                    .put(
                        "protocolVersion",
                        req.optJSONObject("params")?.optString("protocolVersion")?.takeIf { it.isNotEmpty() } ?: "2025-03-26",
                    )
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put("serverInfo", JSONObject().put("name", "box_mcp").put("version", "off"))
                    .put("instructions", reason),
            )
            "tools/list" -> out.put("result", JSONObject().put("tools", JSONArray()))
            "ping" -> out.put("result", JSONObject())
            else -> out.put("error", JSONObject().put("code", -32601).put("message", reason))
        }
        return Triple(200, "application/json", out.toString())
    }
}
