package ai.antigem.desktop.shell

import ai.antigem.desktop.session.DesktopAcp
import ai.antigem.domain.model.MessageRole
import ai.antigem.i18n.L
import ai.antigem.ui.chat.AcpTurnControls
import ai.antigem.ui.chat.ScreenFeed
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun AcpChatPane(owner: DesktopAcp) {
    val backend = owner.chat
    val current by backend.currentConversation.collectAsState()
    val messages by backend.messages.collectAsState()
    val label by backend.agentLabel.collectAsState()
    val controls by backend.controls.collectAsState()
    val example by backend.example.collectAsState()
    val busy by backend.isStreaming.collectAsState()
    val loading by backend.isLoadingConversation.collectAsState()
    val error by backend.conversationError.collectAsState()
    val queue by owner.queue.view.collectAsState()
    val chat = current ?: return
    val draft = remember(chat.id) { owner.composer(chat.id) }
    val feed = remember(chat.id, messages, loading) { ScreenFeed(chat.id, messages, loading) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { owner.visible.value = false }) { Text(L.acp.back) }
            TextButton(enabled = !busy, onClick = backend::browse) { Text(L.desktopCodex.newChat) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            DesktopChatFeed(chat.id, feed, false, busy, {}, {}, modifier = Modifier.fillMaxSize()) { row, _, _ ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(if (row.message.role == MessageRole.USER) L.voice.agyVoiceCallUi.you else label,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    for (tool in row.message.toolCalls) {
                        Text(tool.command + " · " + tool.status, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(row.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        AcpTurnControls(backend)
        queue?.let { view ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(view.queue.items.firstOrNull()?.text.orEmpty(), Modifier.weight(1f), maxLines = 1)
                TextButton(onClick = { owner.queue.pause(view.queue.key, view.queue.paused == null) }) {
                    Text(if (view.queue.paused == null) L.common.pause else L.queue.resume)
                }
            }
        }
        if (!chat.readOnly) {
            val matches = controls.complete(draft.field.text)
            if (matches.isNotEmpty()) ai.antigem.ui.chat.ProfileRow {
                matches.forEach { command ->
                    TextButton(onClick = {
                        val text = command.text("") + " "
                        owner.changed(chat.id,draft,androidx.compose.ui.text.input.TextFieldValue(
                            text,androidx.compose.ui.text.TextRange(text.length)))
                    }) { Text("/"+command.name+" · ACP") }
                }
            }
            controls.findCommand(draft.field.text)?.hint?.takeIf { it.isNotEmpty() }?.let {
                Text(it,style=MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.widthIn(max = 780.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft.field, { owner.changed(chat.id,draft,it) }, Modifier.weight(1f),
                    placeholder = { Text(if (example) L.acp.hint else L.acp.promptHint) }, maxLines = 6)
                if (busy) OutlinedButton(onClick = owner::stop) { Text(L.common.stop) }
                Button(enabled = error == null && draft.field.text.isNotBlank(), onClick = { owner.send(draft) }) {
                    Text(if (busy) L.acp.queue else L.common.send)
                }
            }
            draft.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
