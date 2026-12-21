package ai.antigem.ui.settings

import ai.antigem.BuildConfig
import ai.antigem.data.agent.claude.ClaudeStatus
import ai.antigem.data.clipboard.SafeClipboard
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyHubClient
import ai.antigem.data.remote.RemoteServerManager
import ai.antigem.data.remote.tailscale.SavedTailscaleServer
import ai.antigem.data.remote.tailscale.TailnetPeer
import ai.antigem.data.remote.tailscale.TailscaleNode
import ai.antigem.data.remote.tailscale.TailscaleOAuth
import ai.antigem.data.remote.tailscale.TailscalePairResult
import ai.antigem.data.remote.tailscale.TailscaleServerManager
import ai.antigem.data.remote.tailscale.TailscaleStatus
import ai.antigem.data.remote.tailscale.tailnetProxy
import ai.antigem.data.ssh.SshSessionFactory
import ai.antigem.i18n.L
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.agents.AgentStatusEntry
import ai.antigem.ui.claude.ClaudeLoginDialog
import ai.antigem.ui.claude.ClaudeSettingsDeps
import ai.antigem.ui.components.bouncyVerticalScroll
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.rememberFilePickerLauncher
import ai.antigem.ui.components.toggleRowSemantics
import ai.antigem.ui.settings.search.searchableSetting
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val SERVER_SETUP_CMD =
    "curl -fsSL https://raw.githubusercontent.com/traveler3022/antigem/feat/embedded-tailscale/server/setup.sh | sudo bash"

private val RELAY_CITIES = mapOf(
    "nyc" to "New York", "sfo" to "San Francisco", "sin" to "Singapore", "fra" to "Frankfurt",
    "syd" to "Sydney", "blr" to "Bangalore", "tok" to "Tokyo", "sao" to "São Paulo",
    "lhr" to "London", "dfw" to "Dallas", "sea" to "Seattle", "tor" to "Toronto",
    "hnl" to "Honolulu", "nai" to "Nairobi", "mad" to "Madrid", "ord" to "Chicago",
    "lax" to "Los Angeles", "par" to "Paris", "mia" to "Miami", "waw" to "Warsaw",
    "dbi" to "Dubai", "jnb" to "Johannesburg", "hkg" to "Hong Kong", "den" to "Denver",
    "ams" to "Amsterdam", "nue" to "Nuremberg", "hel" to "Helsinki", "ash" to "Ashburn",
)

private suspend fun probeUrlOverTailnet(url: String, token: String? = null): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    val client = OkHttpClient.Builder().tailnetProxy()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    try {
        val req = Request.Builder().url(url).apply {
            if (!token.isNullOrBlank()) header(AuthPreferences.buildFramedHeader(token), "true")
            else if (url.startsWith("http://", ignoreCase = true)) header("Host", "127.0.0.1")
        }.get().build()
        client.newCall(req).execute().use { resp ->
            when {
                resp.code in 200..399 -> true to "HTTP ${resp.code}"
                resp.code == 401 -> false to "HTTP 401 (check token)"
                resp.code in 502..504 -> false to "HTTP ${resp.code} (backend not running)"
                else -> (resp.code < 500) to "HTTP ${resp.code}"
            }
        }
    } catch (e: Exception) {
        false to (e.message?.take(100) ?: e.javaClass.simpleName)
    }
}

/**
 * First-class Tailscale Server screen (`Settings → Tailscale Server`), matching the
 * Hermes-Pocket UX: Tailscale OAuth sign-in via Custom Tabs, live tailnet device picker,
 * one-tap auto-pairing (`server/setup.sh` + `pair.py`), saved servers, expandable manual
 * SSH fallback, and Agent OAuth controls (Antigravity, Claude Code, Codex, OpenCode).
 */
@Composable
internal fun TailscaleServerScreen(
    cardBg: Color,
    cardBorder: BorderStroke,
    agyStatus: AgentStatusEntry? = null,
    agyAuth: AgyHubClient.AgyAuthInfo = AgyHubClient.AgyAuthInfo(),
    isBridgeOnline: Boolean = false,
    isHubOnline: Boolean = false,
    claude: ClaudeSettingsDeps? = null,
    onOpenSection: (SettingsSection) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authPrefs = remember(context) { AuthPreferences(context) }

    LaunchedEffect(Unit) {
        TailscaleServerManager.init(context)
        runCatching { TailscaleNode.start(context) }
    }

    val status by TailscaleNode.status.collectAsState()
    val oauthSigningIn by TailscaleOAuth.signingIn.collectAsState()
    val oauthUrl by TailscaleOAuth.authUrl.collectAsState()
    val oauthError by TailscaleOAuth.error.collectAsState()
    val savedServers by TailscaleServerManager.servers.collectAsState()

    val activeMode = AuthPreferences.currentRemoteMode && AuthPreferences.currentBuiltInTailscale
    val activeBridge = AuthPreferences.currentBridgeHttpUrl
    val subtle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)

    var enabled by remember { mutableStateOf(true) }
    var serverAddress by remember { mutableStateOf(AuthPreferences.hostOf(activeBridge).takeIf { it.endsWith(".ts.net", true) }.orEmpty()) }
    var pairJob by remember { mutableStateOf<Job?>(null) }
    var pairing by remember { mutableStateOf(false) }
    var connectMessage by remember { mutableStateOf<String?>(null) }
    var connectError by remember { mutableStateOf(false) }

    var pendingActivate by remember { mutableStateOf<SavedTailscaleServer?>(null) }
    var confirmSwitchBack by remember { mutableStateOf(false) }
    var activating by remember { mutableStateOf(false) }

    var renameTarget by remember { mutableStateOf<SavedTailscaleServer?>(null) }
    var deleteTarget by remember { mutableStateOf<SavedTailscaleServer?>(null) }

    var showLogs by remember { mutableStateOf(false) }
    var logsText by remember { mutableStateOf("") }
    var showGuide by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }
    var showClaudeLogin by remember { mutableStateOf(false) }

    // Manual fallback fields
    var manualBridgeUrl by remember { mutableStateOf(if (serverAddress.isNotBlank()) "https://$serverAddress:9443" else "") }
    var manualHubUrl by remember { mutableStateOf(if (serverAddress.isNotBlank()) "http://$serverAddress:8443" else "") }
    var manualSshUser by remember { mutableStateOf("ubuntu") }
    var manualSshPort by remember { mutableStateOf("22") }
    var manualSshPass by remember { mutableStateOf("") }
    var manualSshKey by remember { mutableStateOf(AuthPreferences.currentSshPrivateKey) }
    var manualToken by remember { mutableStateOf(authPrefs.getSecurityTokenSync()) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val keyPicker = rememberFilePickerLauncher(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull().orEmpty()
            if (SshSessionFactory.looksLikePrivateKey(text)) {
                manualSshKey = text.trim()
                testStatus = null
            } else {
                Toast.makeText(context, L.settings.serversSettings.thatFileIsNotAPrivate, Toast.LENGTH_LONG).show()
            }
        }
    }

    if (showClaudeLogin && claude != null) {
        ClaudeLoginDialog(claude.account) { showClaudeLogin = false }
    }

    if (showLogs) {
        AlertDialog(
            onDismissRequest = { showLogs = false },
            title = { Text(L.settings.serversSettings.tailscaleLogs, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Text(
                        text = logsText.ifBlank { "(no logs yet)" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showLogs = false }) { Text(L.common.close) } },
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    pendingActivate?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!activating) pendingActivate = null },
            icon = { Icon(Icons.Outlined.VpnLock, null, tint = QuotaGreen) },
            title = { Text(L.settings.tailscaleServer.connectConfirmTitle(target.name), fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = { Text(L.settings.tailscaleServer.connectConfirmBody(target.name), fontSize = 13.5.sp, lineHeight = 19.sp) },
            confirmButton = {
                Button(
                    enabled = !activating,
                    colors = ButtonDefaults.buttonColors(containerColor = QuotaGreen),
                    onClick = {
                        activating = true
                        scope.launch {
                            TailscaleServerManager.activateServerAndReopen(context, target)
                        }
                    }
                ) {
                    Text(if (activating) L.pc.connectPc.reopening else L.pc.connectPc.reopenNow, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(enabled = !activating, onClick = { pendingActivate = null }) { Text(L.common.cancel) }
            },
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    if (confirmSwitchBack) {
        AlertDialog(
            onDismissRequest = { if (!activating) confirmSwitchBack = false },
            icon = { Icon(Icons.Outlined.PhoneAndroid, null, tint = ClaudeTerracotta) },
            title = { Text(L.settings.tailscaleServer.useThisPhone, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = { Text(L.settings.tailscaleServer.useThisPhoneBody, fontSize = 13.5.sp, lineHeight = 19.sp) },
            confirmButton = {
                Button(
                    enabled = !activating,
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeTerracotta),
                    onClick = {
                        activating = true
                        scope.launch { TailscaleServerManager.switchBackToPhoneAndReopen(context) }
                    }
                ) { Text(L.pc.connectPc.reopenNow, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !activating, onClick = { confirmSwitchBack = false }) { Text(L.common.cancel) }
            },
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    renameTarget?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(L.settings.tailscaleServer.renameServer, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    TailscaleServerManager.rename(target.id, name)
                    renameTarget = null
                }) { Text(L.common.save) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(L.common.cancel) } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(L.settings.tailscaleServer.removeServer, fontWeight = FontWeight.Bold) },
            text = { Text(L.settings.tailscaleServer.removeServerBody(target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    TailscaleServerManager.forget(target.id)
                    deleteTarget = null
                }) { Text(L.common.remove, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(L.common.cancel) } }
        )
    }

    fun selectPeer(peer: TailnetPeer) {
        val dns = peer.dnsName.trimEnd('.').ifBlank { peer.ip }
        if (dns.isBlank()) return
        serverAddress = dns
        if (peer.dnsName.isNotBlank()) {
            manualBridgeUrl = "https://$dns:9443"
            manualHubUrl = "http://$dns:8443"
        } else {
            manualBridgeUrl = "http://$dns:${BuildConfig.BRIDGE_PORT}"
            manualHubUrl = "http://$dns:${BuildConfig.HUB_PORT}"
        }
        connectMessage = null
        testStatus = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .bouncyVerticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ---- Card 1: Mode Header & Switch ----
        Card(
            modifier = Modifier
                .searchableSetting(
                    SettingsSection.TAILSCALE_SERVER,
                    L.settings.dialog.tailscaleServer,
                    hint = L.settings.dialog.tailscaleServerSubtitle,
                    keywords = "tailscale tsnet vpn tailnet magicdns server oauth"
                )
                .fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val onToggle: (Boolean) -> Unit = { on ->
                    enabled = on
                    scope.launch {
                        if (on) runCatching { TailscaleNode.start(context) }
                        else if (!activeMode) TailscaleNode.stop()
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleRowSemantics(enabled, onToggle, Role.Switch)
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(QuotaGreen.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.VpnLock, null, tint = QuotaGreen, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            L.settings.dialog.tailscaleServer,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            if (activeMode) {
                                val h = AuthPreferences.hostOf(activeBridge).ifBlank { activeBridge }
                                "${L.settings.tailscaleServer.activeMode} · $h"
                            } else {
                                L.settings.dialog.tailscaleServerSubtitle
                            },
                            fontSize = 11.5.sp,
                            color = if (activeMode) QuotaGreen else subtle,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggle,
                        modifier = Modifier.mergedIntoRow(),
                        colors = SwitchDefaults.colors(checkedTrackColor = QuotaGreen)
                    )
                }
                if (activeMode) {
                    OutlinedButton(
                        onClick = { confirmSwitchBack = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(L.settings.tailscaleServer.useThisPhone, fontSize = 12.5.sp)
                    }
                }
            }
        }

        // ---- Card 2: Saved Tailscale Servers ----
        if (savedServers.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = cardBg),
                border = cardBorder
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        L.settings.tailscaleServer.savedServers,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    savedServers.forEach { server ->
                        val isActive = activeMode && activeBridge.trimEnd('/').equals(server.bridgeUrl.trimEnd('/'), ignoreCase = true)
                        Surface(
                            onClick = { if (!isActive && !activating) pendingActivate = server },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isActive) QuotaGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                if (isActive) 1.dp else 0.6.dp,
                                if (isActive) QuotaGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        server.name + if (isActive) "  ✓" else "",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${server.sshUser}@${server.dnsName.ifBlank { server.sshHost }}",
                                        fontSize = 11.sp,
                                        color = subtle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { renameTarget = server }) {
                                    Icon(Icons.Outlined.Edit, L.settings.tailscaleServer.renameServer, tint = subtle, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { deleteTarget = server }) {
                                    Icon(Icons.Outlined.DeleteOutline, L.common.remove, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- Card 3: Tailscale Account & OAuth ----
        Card(
            modifier = Modifier
                .searchableSetting(
                    SettingsSection.TAILSCALE_SERVER,
                    L.settings.tailscaleServer.tailscaleAccountOauth,
                    hint = L.settings.tailscaleServer.signInOnceHint,
                    keywords = "oauth login sign in tailscale browser account"
                )
                .fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        L.settings.tailscaleServer.tailscaleAccountOauth,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        scope.launch {
                            runCatching {
                                if (!TailscaleNode.isProxyReady()) TailscaleNode.start(context)
                                else TailscaleNode.refresh()
                            }
                        }
                    }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Refresh, L.settings.serversSettings.tailscaleRefresh, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = {
                        scope.launch {
                            logsText = TailscaleNode.logs()
                            showLogs = true
                        }
                    }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Terminal, L.settings.serversSettings.tailscaleLogs, modifier = Modifier.size(18.dp))
                    }
                }

                when (status.state) {
                    TailscaleStatus.State.Off, TailscaleStatus.State.Starting -> {
                        Text(L.settings.tailscaleServer.startingNode, fontSize = 12.5.sp, color = subtle)
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = QuotaGreen)
                    }
                    TailscaleStatus.State.NeedsLogin -> {
                        Text(L.settings.tailscaleServer.signInOnceHint, fontSize = 12.5.sp, color = subtle)
                        Button(
                            onClick = { TailscaleOAuth.startSignIn(context) },
                            enabled = !oauthSigningIn,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = QuotaGreen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (oauthSigningIn) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Outlined.OpenInBrowser, null, Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(L.settings.tailscaleServer.signInOauth, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        if (oauthSigningIn || !oauthUrl.isNullOrBlank()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { TailscaleOAuth.reopenAuthPage(context) },
                                    enabled = !oauthUrl.isNullOrBlank(),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text(L.settings.tailscaleServer.reopenOauth, fontSize = 11.5.sp) }
                                OutlinedButton(
                                    onClick = {
                                        oauthUrl?.let { url ->
                                            if (SafeClipboard.copy(context, "Tailscale OAuth", url, sensitive = true)) {
                                                Toast.makeText(context, L.settings.tailscaleServer.oauthCopied, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    enabled = !oauthUrl.isNullOrBlank(),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(L.settings.tailscaleServer.copyOauthLink, fontSize = 11.5.sp)
                                }
                            }
                            if (oauthSigningIn) {
                                TextButton(onClick = { TailscaleOAuth.cancelSignIn() }) {
                                    Text(L.common.cancel, fontSize = 12.sp)
                                }
                            }
                        }
                        oauthError?.let {
                            Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TailscaleStatus.State.NeedsMachineAuth -> {
                        Text(L.settings.serversSettings.tailscaleNeedsApproval, fontSize = 12.5.sp, color = ClaudeTerracotta)
                    }
                    TailscaleStatus.State.Unavailable, TailscaleStatus.State.Error -> {
                        Text(
                            status.error ?: L.settings.serversSettings.tailscaleUnavailable,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                        OutlinedButton(
                            onClick = { scope.launch { runCatching { TailscaleNode.start(context) } } },
                            shape = RoundedCornerShape(8.dp)
                        ) { Text(L.common.tryAgain, fontSize = 12.sp) }
                    }
                    TailscaleStatus.State.Running -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(QuotaGreen))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                buildString {
                                    append(status.user.ifBlank { "Connected" })
                                    val dev = status.self.substringBefore('.').ifBlank { status.selfIp }
                                    if (dev.isNotBlank()) append(" · ").append(dev)
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = { scope.launch { TailscaleNode.logout() } }) {
                                Text(L.settings.serversSettings.tailscaleSignOut, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        Text(
                            L.settings.serversSettings.tailscaleDevices,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            L.settings.tailscaleServer.tapToSelectServer,
                            fontSize = 11.sp,
                            color = subtle
                        )
                        if (status.peers.isEmpty()) {
                            Text(L.settings.serversSettings.tailscaleNoDevices, fontSize = 12.sp, color = subtle)
                        } else {
                            status.peers.forEach { peer ->
                                val dns = peer.dnsName.trimEnd('.').ifBlank { peer.ip }
                                val selected = serverAddress.equals(dns, ignoreCase = true)
                                Surface(
                                    onClick = { selectPeer(peer) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) QuotaGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    border = BorderStroke(
                                        if (selected) 1.dp else 0.6.dp,
                                        if (selected) QuotaGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Box(
                                            Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(if (peer.online) QuotaGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f))
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Icon(Icons.Outlined.Dns, null, tint = subtle, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                (peer.name.ifBlank { dns }) + if (selected) "  ✓" else "",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val relayText = when {
                                                !peer.online -> "offline"
                                                peer.direct -> "direct"
                                                peer.relay.isNotBlank() -> "relay: ${RELAY_CITIES[peer.relay.lowercase()] ?: peer.relay}"
                                                else -> "online"
                                            }
                                            Text(
                                                listOfNotNull(peer.os.takeIf { it.isNotBlank() }, relayText, dns.takeIf { it.isNotBlank() }).joinToString(" · "),
                                                fontSize = 10.5.sp,
                                                color = subtle,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    TailscaleStatus.State.Stopped -> {
                        OutlinedButton(
                            onClick = { scope.launch { runCatching { TailscaleNode.start(context) } } },
                            shape = RoundedCornerShape(8.dp)
                        ) { Text(L.common.tryAgain, fontSize = 12.sp) }
                    }
                }
            }
        }

        // ---- Card 4: One-Tap Connect & Expandable Manual SSH ----
        Card(
            modifier = Modifier
                .searchableSetting(
                    SettingsSection.TAILSCALE_SERVER,
                    L.settings.tailscaleServer.connectToServer,
                    hint = L.settings.tailscaleServer.pairHint,
                    keywords = "pair connect ssh token bridge hub"
                )
                .fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    L.settings.tailscaleServer.connectToServer,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = serverAddress,
                    onValueChange = {
                        serverAddress = it
                        val host = TailscaleServerManager.normalizeHost(it)
                        if (host.endsWith(".ts.net", true)) {
                            manualBridgeUrl = "https://$host:9443"
                            manualHubUrl = "http://$host:8443"
                        }
                        connectMessage = null
                    },
                    label = { Text(L.settings.tailscaleServer.serverAddressLabel) },
                    placeholder = { Text("my-server.tail1234.ts.net") },
                    singleLine = true,
                    enabled = !pairing,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                )
                Text(L.settings.tailscaleServer.pairHint, fontSize = 11.5.sp, color = subtle)
                if (pairing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = QuotaGreen)
                    OutlinedButton(
                        onClick = {
                            pairJob?.cancel()
                            pairJob = null
                            pairing = false
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(L.common.cancel) }
                } else {
                    Button(
                        onClick = {
                            val addr = serverAddress.trim()
                            if (addr.isBlank()) {
                                connectMessage = L.settings.tailscaleServer.tapToSelectServer
                                connectError = true
                                return@Button
                            }
                            connectMessage = null
                            connectError = false
                            pairing = true
                            pairJob = scope.launch {
                                try {
                                    when (val res = TailscaleServerManager.pairWithServer(context, addr)) {
                                        is TailscalePairResult.Paired -> {
                                            pendingActivate = res.server
                                            connectMessage = "✓ Paired with ${res.server.name}"
                                            connectError = false
                                        }
                                        TailscalePairResult.NotOwner -> {
                                            connectMessage = L.settings.tailscaleServer.notOwnerError
                                            connectError = true
                                        }
                                        TailscalePairResult.DoorClosed -> {
                                            connectMessage = L.settings.tailscaleServer.doorClosedError
                                            connectError = true
                                            showManual = true
                                        }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    connectMessage = "✗ ${e.message ?: "Pairing failed"}"
                                    connectError = true
                                } finally {
                                    pairing = false
                                }
                            }
                        },
                        enabled = serverAddress.isNotBlank() && status.state == TailscaleStatus.State.Running,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = QuotaGreen),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(L.settings.tailscaleServer.connectToServer, fontWeight = FontWeight.Bold)
                    }
                }
                connectMessage?.let {
                    Text(it, fontSize = 12.sp, color = if (connectError) MaterialTheme.colorScheme.error else QuotaGreen)
                }

                HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                TextButton(onClick = { showManual = !showManual }, modifier = Modifier.fillMaxWidth()) {
                    Text(L.settings.tailscaleServer.manualSetupToggle, fontSize = 12.5.sp)
                    Spacer(Modifier.width(4.dp))
                    Icon(if (showManual) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                }
                if (showManual) {
                    OutlinedTextField(
                        value = manualBridgeUrl,
                        onValueChange = { manualBridgeUrl = it; testStatus = null },
                        label = { Text(L.settings.serversSettings.ideBridgeAddress) },
                        placeholder = { Text("https://my-server.tail1234.ts.net:9443") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                    OutlinedTextField(
                        value = manualHubUrl,
                        onValueChange = { manualHubUrl = it; testStatus = null },
                        label = { Text(L.settings.serversSettings.agyHubAddress) },
                        placeholder = { Text("http://my-server.tail1234.ts.net:8443") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = manualSshUser,
                            onValueChange = { manualSshUser = it },
                            label = { Text("SSH User") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        )
                        OutlinedTextField(
                            value = manualSshPort,
                            onValueChange = { manualSshPort = it.filter(Char::isDigit) },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.width(90.dp),
                            shape = RoundedCornerShape(10.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                    OutlinedTextField(
                        value = manualSshPass,
                        onValueChange = { manualSshPass = it },
                        label = { Text("SSH Password (optional with key)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    OutlinedButton(onClick = { keyPicker.launch(arrayOf("*/*")) }, shape = RoundedCornerShape(8.dp)) {
                        Icon(Icons.Outlined.Key, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (SshSessionFactory.looksLikePrivateKey(manualSshKey)) "SSH Private Key loaded ✓" else "Import SSH Private Key",
                            fontSize = 12.sp
                        )
                    }
                    OutlinedTextField(
                        value = manualToken,
                        onValueChange = { manualToken = it.trim() },
                        label = { Text("Security Token (12 chars)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    testStatus?.let {
                        Text(it, fontSize = 11.5.sp, color = if (it.startsWith("✓")) QuotaGreen else MaterialTheme.colorScheme.error)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val bUrl = manualBridgeUrl.trim()
                                val hUrl = manualHubUrl.trim()
                                val sshHost = TailscaleServerManager.normalizeHost(serverAddress.ifBlank { bUrl })
                                if (bUrl.isBlank() || hUrl.isBlank() || sshHost.isBlank()) {
                                    testStatus = "✗ Fill Bridge, Hub, and server host first."
                                    return@OutlinedButton
                                }
                                testing = true
                                testStatus = "Testing over Tailscale…"
                                scope.launch {
                                    val prevTs = AuthPreferences.currentBuiltInTailscale
                                    val prevKey = AuthPreferences.currentSshPrivateKey
                                    AuthPreferences.currentBuiltInTailscale = true
                                    AuthPreferences.currentSshPrivateKey = manualSshKey.trim()
                                    try {
                                        val (bOk, bMsg) = probeUrlOverTailnet("${bUrl.trimEnd('/')}/api/server/info", manualToken)
                                        val (hOk, hMsg) = probeUrlOverTailnet(hUrl)
                                        val sshRes = RemoteServerManager.testSsh(
                                            sshHost, manualSshPort.toIntOrNull() ?: 22, manualSshUser.trim(), manualSshPass
                                        )
                                        val sOk = sshRes.isSuccess
                                        testStatus = (if (bOk && hOk && sOk) "✓ " else "✗ ") +
                                            "Bridge: $bMsg · Hub: $hMsg · SSH: ${if (sOk) "OK" else sshRes.exceptionOrNull()?.message}"
                                    } finally {
                                        AuthPreferences.currentBuiltInTailscale = prevTs
                                        AuthPreferences.currentSshPrivateKey = prevKey
                                        testing = false
                                    }
                                }
                            },
                            enabled = !testing,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (testing) {
                                CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("Test all", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val dns = TailscaleServerManager.normalizeHost(serverAddress.ifBlank { manualBridgeUrl })
                                val bUrl = manualBridgeUrl.trim()
                                val hUrl = manualHubUrl.trim()
                                if (dns.isBlank() || bUrl.isBlank() || hUrl.isBlank() || manualSshUser.isBlank()) {
                                    testStatus = "✗ Fill server, Bridge, Hub, and SSH user first."
                                    return@Button
                                }
                                if (manualSshPass.isBlank() && !SshSessionFactory.looksLikePrivateKey(manualSshKey)) {
                                    testStatus = "✗ Enter an SSH password or import a private key."
                                    return@Button
                                }
                                val server = SavedTailscaleServer(
                                    id = bUrl.trimEnd('/'),
                                    name = dns.substringBefore('.'),
                                    dnsName = dns,
                                    bridgeUrl = bUrl.trimEnd('/'),
                                    hubUrl = hUrl.trimEnd('/'),
                                    sshHost = dns,
                                    sshPort = manualSshPort.toIntOrNull() ?: 22,
                                    sshUser = manualSshUser.trim(),
                                    sshPass = manualSshPass,
                                    token = manualToken.trim(),
                                    privateKey = manualSshKey.trim(),
                                    lastUsedAt = System.currentTimeMillis(),
                                )
                                TailscaleServerManager.saveServer(server)
                                pendingActivate = server
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ClaudeTerracotta),
                            modifier = Modifier.weight(1f)
                        ) { Text(L.settings.tailscaleServer.saveAndConnect, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

        // ---- Card 5: Agent Accounts & OAuth on Server ----
        Card(
            modifier = Modifier
                .searchableSetting(
                    SettingsSection.TAILSCALE_SERVER,
                    L.settings.tailscaleServer.agentOauthTitle,
                    hint = L.settings.tailscaleServer.agentOauthHint,
                    keywords = "oauth antigravity google claude codex opencode login account"
                )
                .fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Security, null, tint = ClaudeTerracotta, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        L.settings.tailscaleServer.agentOauthTitle,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(L.settings.tailscaleServer.agentOauthHint, fontSize = 11.5.sp, color = subtle)

                // Antigravity Google OAuth
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(L.common.antigravity, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            val label = when {
                                agyAuth.isLoggedIn -> agyAuth.email.ifBlank { agyAuth.displayName.ifBlank { L.common.signedIn } }
                                agyStatus != null -> agyStatus.label
                                isHubOnline -> "Ready to sign in"
                                else -> "Offline"
                            }
                            Text(
                                label,
                                fontSize = 11.sp,
                                color = if (agyAuth.isLoggedIn) QuotaGreen else subtle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isHubOnline && agyStatus?.isSignedOut == true && agyStatus.action != null) {
                            Button(
                                onClick = { agyStatus.action.onClick() },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = QuotaGreen)
                            ) {
                                Text(L.agents.bridgeUi.signInWithGoogle, fontSize = 11.5.sp)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onOpenSection(SettingsSection.AGY_CLI) },
                                shape = RoundedCornerShape(8.dp)
                            ) { Text(L.common.account, fontSize = 11.5.sp) }
                        }
                    }
                }

                // Claude Code OAuth
                if (claude != null) {
                    val claudeStatus by claude.account.status.collectAsState()
                    val claudeState by claude.account.state.collectAsState()
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(L.common.claudeCode, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                val label = when {
                                    claudeState == ClaudeStatus.READY ->
                                        claudeStatus?.auth?.email?.takeIf { it.isNotBlank() } ?: L.common.signedIn
                                    else -> claudeState.label
                                }
                                Text(
                                    label,
                                    fontSize = 11.sp,
                                    color = if (claudeState == ClaudeStatus.READY) QuotaGreen else subtle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isBridgeOnline && claudeState.needsSignIn) {
                                Button(
                                    onClick = { showClaudeLogin = true },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeTerracotta)
                                ) { Text("OAuth", fontSize = 11.5.sp) }
                            } else {
                                OutlinedButton(
                                    onClick = { onOpenSection(SettingsSection.CLAUDE) },
                                    shape = RoundedCornerShape(8.dp)
                                ) { Text(L.common.account, fontSize = 11.5.sp) }
                            }
                        }
                    }
                }

                // Codex & OpenCode quick buttons
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onOpenSection(SettingsSection.CODEX) },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text(L.common.codex, fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = { onOpenSection(SettingsSection.OPENCODE) },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("OpenCode", fontSize = 12.sp) }
                }
            }
        }

        // ---- Card 6: One-Command Server Setup Guide ----
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showGuide = !showGuide }, modifier = Modifier.fillMaxWidth()) {
                    Text(L.settings.tailscaleServer.setupGuideTitle, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(4.dp))
                    Icon(if (showGuide) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                }
                if (showGuide) {
                    Text(L.settings.tailscaleServer.setupGuideStep1, fontSize = 12.sp)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(10.dp)
                        ) {
                            SelectionContainer(Modifier.weight(1f)) {
                                Text(SERVER_SETUP_CMD, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, lineHeight = 15.sp)
                            }
                            IconButton(onClick = {
                                if (SafeClipboard.copy(context, "Setup command", SERVER_SETUP_CMD, sensitive = false)) {
                                    Toast.makeText(context, L.common.copied, Toast.LENGTH_SHORT).show()
                                }
                            }) {
                                Icon(Icons.Outlined.ContentCopy, L.common.copy, Modifier.size(17.dp))
                            }
                        }
                    }
                    Text(L.settings.tailscaleServer.setupGuideStep2, fontSize = 12.sp, color = subtle)
                    Text(L.settings.tailscaleServer.setupGuideStep3, fontSize = 12.sp, color = subtle)
                }
            }
        }
    }
}
