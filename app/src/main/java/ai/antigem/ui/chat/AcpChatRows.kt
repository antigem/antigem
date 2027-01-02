package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatMessage
import ai.antigem.i18n.L
import ai.antigem.ui.agents.ApprovalChoice
import ai.antigem.ui.agents.ApprovalItem
import ai.antigem.ui.components.accent
import ai.antigem.ui.models.ModelResults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

/** Use the same panel as every other agent. Rich requests keep their original
 * preview and option IDs. Only an exact one-use pair can be answered here. */
@Composable
internal fun acpApprovalItems(backend: AcpChatBackend): List<ApprovalItem> {
    val owner = backend.decisions.collectAsState().value ?: return emptyList()
    val inbox = owner.inbox.collectAsState().value ?: return emptyList()
    if (inbox.pending.isEmpty()) return emptyList()
    val scope = rememberCoroutineScope()
    val label by backend.agentLabel.collectAsState()
    val example by backend.example.collectAsState()
    return remember(owner, inbox, label, example) {
        inbox.pending.map { request ->
            val allow = request.options.singleOrNull { it.kind == "allow_once" }
            val deny = request.options.singleOrNull { it.kind == "reject_once" }
            fun details() {
                if (backend.decisions.value !== owner || request !in owner.inbox.value?.pending.orEmpty()) return
                owner.selected.value = request.ticket
                owner.open.value = true
            }
            val simple = request.kind == "permission" && request.options.size == 2 &&
                allow != null && deny != null && (request.session.isBlank() || request.session == inbox.root) &&
                (example || request.subject == null) && request.options.all { it.name.length <= 28 && '\n' !in it.name }
            fun answer(option: AcpDecisionChoice?) {
                if (backend.decisions.value !== owner || request !in owner.inbox.value?.pending.orEmpty()) return
                scope.launch {
                    try {
                        if (option == null) owner.answer(request, "cancel")
                        else owner.answer(request, "select", option)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { details() }
                }
            }
            ApprovalItem(
                key = request.ticket, agent = AgentKind.ACP, icon = Icons.Outlined.Security,
                title = AcpContent.visible(request.title), subtitle = AcpContent.visible(label),
                target = AcpContent.visible(request.path.ifBlank { inbox.workspace }),
                reason = AcpContent.visible(request.description).ifBlank { null },
                primary = if (simple) ApprovalChoice(L.acp.allowOnce) { answer(allow) }
                    else ApprovalChoice(L.acp.moreDetails) { details() },
                secondary = if (simple) listOf(ApprovalChoice(L.acp.moreDetails) { details() }) else emptyList(),
                denyLabel = if (deny != null) L.acp.deny else L.acp.cancelRequest,
                onDeny = { answer(deny) }
            )
        }
    }
}

/** Hydrate the app's saved ACP attachment references only while their native
 * message row is visible. Keep byte payloads out of the feed cache. */
@Composable
internal fun acpDisplayMessage(backend: AcpChatBackend, message: ChatMessage): ChatMessage {
    if (message.attachments.none { it.localUri?.startsWith("acp-inline:") == true }) return message
    val authors by backend.threadAuthors.collectAsState()
    val chat = authors[message.id]?.chat ?: message.conversationId
    val owner = backend.thread.value?.people?.value?.get(chat) ?: backend
    val files by produceState(message.attachments, owner, chat, message.attachments) {
        value = message.attachments
        value = withContext(Dispatchers.IO) {
            message.attachments.map { item ->
                if (item.localUri?.startsWith("acp-inline:") != true) item else try {
                    item.copy(localUri = null, base64 = Base64.encode(owner.inline(chat, item)))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { item.copy(localUri = null) }
            }
        }
    }
    return remember(message, files) { message.copy(attachments = files) }
}

internal fun AcpControlsState.modelOption() = options.firstOrNull { it.category == "model" && it.type == "select" }

@Composable
internal fun AcpModelPicker(backend: AcpChatBackend, dismiss: () -> Unit) {
    val controls by backend.controls.collectAsState()
    val label by backend.agentLabel.collectAsState()
    val busy by backend.settingsBusy.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    val scope = rememberCoroutineScope()
    val search = androidx.compose.foundation.text.input.rememberTextFieldState()
    val query = search.text.toString().trim()
    val option = controls.modelOption()
    val choices = option?.choices?.takeIf { it.isNotEmpty() }
        ?: listOf(AcpChoice("", controls.model?.ifBlank { label } ?: label))
    val shown = choices.filter {
        it.name.contains(query, true) || it.id.contains(query, true) || it.description.contains(query, true)
    }
    val selected = option?.value?.content.orEmpty()
    ai.antigem.ui.models.ModelPickerPanel(AgentKind.ACP, search, null, agentName = label) {
        ModelResults(shown.indexOfFirst { it.id == selected }, query, "", null) {
            if (shown.isEmpty()) item { ai.antigem.ui.models.NoModelMatches() }
            items(shown.size, key = { shown[it].id }) { index ->
                val choice = shown[index]
                val model = ai.antigem.domain.model.AiModel(choice.id, choice.name, description = choice.description)
                ai.antigem.ui.models.ModelChoiceRow(model, choice.id == selected, AgentKind.ACP.accent()) {
                    if (option == null || choice.id == selected) dismiss()
                    else if (!busy && !streaming) scope.launch {
                        try {
                            backend.changeSetting(controls.revision, option, kotlinx.serialization.json.JsonPrimitive(choice.id))
                            dismiss()
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) {
                            ai.antigem.ui.components.AppToastHelper.showToast(L.acp.controlsRejected,
                                ai.antigem.ui.components.ChatToastType.ERROR)
                        }
                    }
                }
            }
        }
    }
}
