package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable internal fun AcpAccountDialog(backend: AcpChatBackend, login: AcpLogin, select: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    val state by login.view.collectAsState()
    var failure by remember(login) { mutableStateOf<String?>(null) }
    var working by remember(login) { mutableStateOf(false) }
    var review by remember(login) { mutableStateOf<JsonObject?>(null) }
    var logout by remember(login) { mutableStateOf(false) }
    val screen = state.obj("terminal")
    val request = state.obj("browser")
    val busy = state["busy"] == JsonPrimitive(true)
    val blocked = state["blocked"] == JsonPrimitive(true)
    val pending = login.opening != null
    fun dismiss() { backend.dismissAccount(login) }
    fun perform(parallel: Boolean = false, action: suspend () -> Unit) {
        if (working && !parallel) return
        if (!parallel) working = true
        failure = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: AcpFailure) {
                failure = when (e.reason) {
                    "session_in_use" -> L.acp.launchConflict
                    "stale","account_changed" -> L.acp.authRefreshNeeded
                    "browser" -> L.acp.authBrowserFailed
                    "release_held" -> L.acp.releaseHeld
                    else -> L.acp.authError
                }
            } catch (_: Exception) { failure = L.acp.authError }
            finally { if (!parallel) working = false }
        }
    }
    LaunchedEffect(login) {
        while (isActive) {
            try { login.refresh() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = L.acp.authError; break }
            delay(if (login.view.value["busy"] == JsonPrimitive(true) || working) 350L else 3000L)
        }
    }

    Dialog(onDismissRequest = ::dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(16.dp).imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(L.acp.authTitle + " · " + login.label, style = MaterialTheme.typography.titleLarge)
                if (working || state.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(when (state.field("state")) {
                    "authenticated" -> L.acp.authReady
                    "unauthenticated" -> L.acp.authNeeded
                    "not_required" -> L.acp.authNone
                    else -> L.acp.authUnknown
                },style = MaterialTheme.typography.titleMedium)
                for (value in state.list("accounts")) {
                    val account = value.jsonObject
                    Text(if (account["active"] == JsonPrimitive(true)) L.acp.authActive else L.acp.authNotActive,
                        style = MaterialTheme.typography.labelMedium)
                    Text(listOf("label","description","name","email","organization").map { account.field(it) }
                        .filter { it.isNotBlank() }.distinct().joinToString(" · "))
                }
                if (request.isNotEmpty()) {
                    HorizontalDivider()
                    Text(L.acp.authWebNotice)
                    Text(request.text("message"))
                    Text(request.text("host"),style = MaterialTheme.typography.titleMedium)
                    // Plain text only. No unfurling, embedded web view or clickable Markdown.
                    Text(request.text("url"),style = MaterialTheme.typography.bodySmall)
                    ProfileRow {
                        Button(onClick = { perform(true) { login.browser(request.text("ticket"),"accept",browser::openUri) } }) {
                            Text(L.acp.authWebsite)
                        }
                        TextButton(onClick = { perform(true) { login.browser(request.text("ticket"),"decline") } }) { Text(L.acp.deny) }
                        TextButton(onClick = { perform(true) { login.browser(request.text("ticket"),"cancel") } }) { Text(L.common.cancel) }
                    }
                }
                AcpInboxButton(login.decisions,login.label)
                val terminal = review
                when {
                    logout -> {
                        Text(L.acp.authSignOutWarning)
                        ProfileRow {
                            Button(onClick = { logout = false; perform { login.refresh("logout") } }) { Text(L.acp.authSignOut) }
                            TextButton(onClick = { logout = false }) { Text(L.common.cancel) }
                        }
                    }
                    terminal != null -> {
                        Text(L.acp.authTerminalNotice)
                        ProfileLabel(L.acp.program,terminal.text("program"))
                        ProfileLabel("SHA-256",terminal.text("digest"))
                        ProfileLabel(L.acp.cwd,terminal.text("directory"))
                        ProfileLabel(L.acp.argumentList,terminal.list("args").pretty())
                        ProfileLabel(L.acp.environment,terminal.list("added").pretty())
                        ProfileLabel(L.acp.edited,terminal.list("changed").pretty())
                        ProfileRow {
                            Button(onClick = { review=null;perform { login.startTerminal(terminal) } }) { Text(L.acp.authTerminal) }
                            TextButton(onClick = { review=null }) { Text(L.common.cancel) }
                        }
                    }
                    screen.isNotEmpty() && screen["exit"] == null -> {
                        Text(screen.field("output").takeLast(12000), fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                        val value = remember(login) { TextFieldState() }
                        OutlinedSecureTextField(value, modifier = Modifier.fillMaxWidth(), label = { Text(L.acp.authInput) },
                            textObfuscationMode = TextObfuscationMode.Hidden)
                        ProfileRow {
                            FilledTonalButton(onClick = {
                                val text = value.text.toString()
                                value.clearText()
                                perform(true) { login.write(text + "\n") }
                            }) { Text(L.acp.authTerminalSend) }
                            TextButton(onClick = { perform(true) { login.refresh("cancel") } }) { Text(L.acp.authStop) }
                        }
                    }
                    screen.field("exit") == "0" && screen["cancelled"] != JsonPrimitive(true) -> {
                        Text(L.acp.authTerminalReady)
                        Button(enabled = !working, onClick = { perform { backend.reconnectAfterTerminal(login, select) } }) {
                            Text(L.acp.authReviewAgain)
                        }
                    }
                    busy || working -> {
                        Text(L.acp.authPending)
                        TextButton(onClick = { perform(true) { login.refresh("cancel") } }) { Text(L.acp.authCancel) }
                    }
                    blocked -> {
                        Text(L.acp.authChanged, color = MaterialTheme.colorScheme.error)
                        Text(L.acp.authNoReplay)
                    }
                    else -> {
                        if ("exit" in screen) Text(L.acp.authTerminalFailed + " · " + L.acp.authExit + " " + screen.field("exit"))
                        if (pending) {
                            val unconfirmed = state.field("state") !in setOf("authenticated", "not_required")
                            Text(if (unconfirmed && state.list("methods").isNotEmpty()) L.acp.authChoice else L.acp.authSelect,
                                style = MaterialTheme.typography.bodyMedium)
                            if (!unconfirmed) {
                                Button(onClick = { perform { backend.continueAfterLogin(login,select) } },
                                    modifier = Modifier.fillMaxWidth()) { Text(L.acp.authContinue) }
                            }
                            if (state.list("methods").isNotEmpty()) Text(L.acp.authExternalWarning,style=MaterialTheme.typography.bodySmall)
                            for (value in state.list("methods")) {
                                val method = value.jsonObject
                                val type = method.field("type")
                                val usable = type=="agent" || type=="terminal"
                                OutlinedButton(enabled = usable, modifier = Modifier.fillMaxWidth(), onClick = {
                                    perform {
                                        if (type=="terminal") review = login.reviewTerminal(method.text("id"))
                                        else login.refresh("login",method.text("id"))
                                    }
                                }) { Text(method.text("name")) }
                                if (!usable) Text(L.acp.authUnsupported,style=MaterialTheme.typography.bodySmall)
                                if (method.field("description").isNotBlank()) Text(method.field("description"),style=MaterialTheme.typography.bodySmall)
                            }
                            if (unconfirmed && state.field("state") !in setOf("", "unauthenticated")) {
                                TextButton(onClick = { perform { backend.continueAfterLogin(login,select) } }) {
                                    Text(L.acp.authTryExisting)
                                }
                            }
                        }
                        Text(L.acp.authExternal,style=MaterialTheme.typography.bodySmall)
                        ProfileRow {
                            if (state["canStatus"] == JsonPrimitive(true)) {
                                TextButton(onClick = { perform { login.refresh("status") } }) { Text(L.acp.authReload) }
                            }
                            if (state["canLogout"] == JsonPrimitive(true)) {
                                TextButton(onClick = { logout=true }) { Text(L.acp.authSignOut) }
                            }
                        }
                    }
                }
                TextButton(onClick = ::dismiss) { Text(if (pending) L.acp.authAbort else L.acp.close) }
            }
        }
    }
}
