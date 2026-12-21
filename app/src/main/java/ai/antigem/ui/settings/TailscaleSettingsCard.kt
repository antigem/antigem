package ai.antigem.ui.settings

import ai.antigem.data.clipboard.SafeClipboard
import ai.antigem.data.remote.tailscale.TailnetPeer
import ai.antigem.data.remote.tailscale.TailscaleNode
import ai.antigem.data.remote.tailscale.TailscaleOAuth
import ai.antigem.data.remote.tailscale.TailscaleStatus
import ai.antigem.i18n.L
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import ai.antigem.ui.settings.search.searchableSetting
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Built-in Tailscale (`tsnet`) configuration card shown in Settings > Servers when Server mode
 * is selected. Lets the user opt in, sign in to their tailnet, inspect status/logs, and pick a
 * server from the live peer list without installing the separate Tailscale Android app.
 */
@Composable
internal fun TailscaleSettingsCard(
    enabled: Boolean,
    cardBg: Color,
    cardBorder: BorderStroke,
    subtle: Color,
    onToggle: (Boolean) -> Unit,
    onSelectPeer: (TailnetPeer) -> Unit,
    onOpenTailscaleServer: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by TailscaleNode.status.collectAsState()
    val oauthSigningIn by TailscaleOAuth.signingIn.collectAsState()
    val oauthUrl by TailscaleOAuth.authUrl.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var logsText by remember { mutableStateOf("") }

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
            confirmButton = {
                TextButton(onClick = { showLogs = false }) { Text(L.common.close) }
            },
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    Card(
        modifier = Modifier
            .searchableSetting(
                SettingsSection.SERVERS,
                L.settings.serversSettings.builtInTailscale,
                hint = L.settings.serversSettings.builtInTailscaleHint,
                keywords = "tailscale tsnet vpn tailnet magicdns mesh"
            )
            .fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = cardBorder
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleRowSemantics(enabled, onToggle, Role.Switch)
            ) {
                Icon(Icons.Outlined.VpnLock, null, tint = QuotaGreen, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        L.settings.serversSettings.builtInTailscale,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        L.settings.serversSettings.builtInTailscaleHint,
                        fontSize = 11.5.sp,
                        color = subtle
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = { onToggle(it) },
                    modifier = Modifier.mergedIntoRow(),
                    colors = SwitchDefaults.colors(checkedTrackColor = QuotaGreen)
                )
            }

            if (enabled) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                Spacer(Modifier.height(10.dp))

                val dotColor = when (status.state) {
                    TailscaleStatus.State.Running -> QuotaGreen
                    TailscaleStatus.State.Starting,
                    TailscaleStatus.State.NeedsLogin,
                    TailscaleStatus.State.NeedsMachineAuth -> ClaudeTerracotta
                    TailscaleStatus.State.Unavailable,
                    TailscaleStatus.State.Error -> Color.Red
                    TailscaleStatus.State.Off,
                    TailscaleStatus.State.Stopped -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                }
                val stateLabel = when (status.state) {
                    TailscaleStatus.State.Running -> buildString {
                        append("Connected")
                        if (status.self.isNotBlank()) append(" · ").append(status.self)
                        else if (status.selfIp.isNotBlank()) append(" · ").append(status.selfIp)
                    }
                    TailscaleStatus.State.Starting -> "Starting…"
                    TailscaleStatus.State.NeedsLogin -> "Sign-in required"
                    TailscaleStatus.State.NeedsMachineAuth -> L.settings.serversSettings.tailscaleNeedsApproval
                    TailscaleStatus.State.Unavailable -> status.error ?: L.settings.serversSettings.tailscaleUnavailable
                    TailscaleStatus.State.Error -> status.error ?: "Error"
                    TailscaleStatus.State.Stopped -> "Stopped"
                    TailscaleStatus.State.Off -> "Off"
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stateLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (status.user.isNotBlank() || status.tailnet.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        listOf(status.user, status.tailnet).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 11.sp,
                        color = subtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(10.dp))
                if (onOpenTailscaleServer != null) {
                    OutlinedButton(
                        onClick = onOpenTailscaleServer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.VpnLock, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(L.settings.tailscaleServer.openFullSetup, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.state != TailscaleStatus.State.Running) {
                        Button(
                            onClick = { TailscaleOAuth.startSignIn(context) },
                            enabled = !oauthSigningIn && status.state != TailscaleStatus.State.Unavailable,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = QuotaGreen),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (oauthSigningIn) {
                                CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(6.dp))
                            } else {
                                Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(L.settings.serversSettings.tailscaleSignIn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        TailscaleNode.logout()
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(L.settings.serversSettings.tailscaleSignOut, fontSize = 12.sp)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    if (!TailscaleNode.isProxyReady()) TailscaleNode.start(context)
                                    else TailscaleNode.refresh()
                                }
                            }
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, L.settings.serversSettings.tailscaleRefresh, modifier = Modifier.size(16.dp))
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                logsText = TailscaleNode.logs()
                                showLogs = true
                            }
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Outlined.Terminal, L.settings.serversSettings.tailscaleLogs, modifier = Modifier.size(16.dp))
                    }
                }
                if (status.state != TailscaleStatus.State.Running && (oauthSigningIn || !oauthUrl.isNullOrBlank())) {
                    Spacer(Modifier.height(6.dp))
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
                            Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(L.settings.tailscaleServer.copyOauthLink, fontSize = 11.5.sp)
                        }
                    }
                }

                if (status.state == TailscaleStatus.State.Running) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        L.settings.serversSettings.tailscaleDevices,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        L.settings.serversSettings.tailscaleTapDeviceHint,
                        fontSize = 11.sp,
                        color = subtle
                    )
                    Spacer(Modifier.height(6.dp))
                    if (status.peers.isEmpty()) {
                        Text(L.settings.serversSettings.tailscaleNoDevices, fontSize = 11.5.sp, color = subtle)
                    } else {
                        status.peers.forEach { peer ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clickable { onSelectPeer(peer) },
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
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
                                            peer.name.ifBlank { peer.dnsName.ifBlank { peer.ip } },
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val detail = listOfNotNull(
                                            peer.dnsName.ifBlank { peer.ip }.takeIf { it.isNotBlank() },
                                            peer.os.takeIf { it.isNotBlank() },
                                            when {
                                                !peer.online -> "offline"
                                                peer.direct -> "direct"
                                                peer.relay.isNotBlank() -> "relay: ${peer.relay}"
                                                else -> "online"
                                            }
                                        ).joinToString(" · ")
                                        Text(detail, fontSize = 10.5.sp, color = subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
