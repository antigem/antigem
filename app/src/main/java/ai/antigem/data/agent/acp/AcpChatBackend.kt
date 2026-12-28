package ai.antigem.data.agent.acp

import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.queue.*
import ai.antigem.domain.model.*
import ai.antigem.i18n.L
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

internal data class AcpReview(val program: String, val folder: String, val fingerprint: String, val chat: String, val dialect: Int)
internal data class AcpQuestion(val ticket: String, val title: String)

/** Single active process for the selected profile. The UI dispatcher serializes
 * publication. A viewer can leave a chat without transferring work elsewhere. */
internal class AcpChatBackend(
    private val scope: CoroutineScope,
    private val store: ChatSessionStore,
    private val directory: File,
    private val endpoint: () -> AcpBridge,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : AgentChatBackend {
    override val kind = AgentKind.ACP
    override val conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val currentConversation = MutableStateFlow<Conversation?>(null)
    override val messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val isStreaming = MutableStateFlow(false)
    override val queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val isLoadingConversation = MutableStateFlow(false)
    override val conversationError = MutableStateFlow<String?>(null)
    val login = MutableStateFlow<AcpLogin?>(null)
    val agentLabel = MutableStateFlow(L.acp.example)
    val example = MutableStateFlow(true)
    val profiles by lazy { AcpProfileActions(AcpProfileStore(directory), endpoint) }
    val catalog by lazy { AcpCatalogStore(directory) }
    val browsing = MutableStateFlow(false)
    val review = MutableStateFlow<AcpReview?>(null)
    val question = MutableStateFlow<AcpQuestion?>(null)
    val connecting = MutableStateFlow(false)
    val launchError = MutableStateFlow<String?>(null)
    val outcome = MutableStateFlow<String?>(null)

    private class Proposal(val api: AcpBridge, val data: JsonObject, val scope: AcpAccess, val target: AcpTarget)
    private class Session(val api: AcpBridge, var viewer: JsonObject, val binding: AcpBinding, val access: AcpAccess) {
        val preview = if (binding.target.protocol == 2) AcpTimeline(requireNotNull(binding.peer), binding.chat) else null
        var seq = 0L
        var pendingStop = false
        var submitted = false
    }

    private var proposal: Proposal? = null
    private var live: Session? = null
    private var watcher: Job? = null
    private var epoch = 0L
    private val history = AcpHistory(directory)
    private var index: AcpIdentityStore? = null
    private var disposed = false

    @Synchronized private fun db(): AcpIdentityStore {
        check(!disposed)
        return index ?: AcpIdentityStore.open(directory).also { index = it }
    }

    private fun errorText(error: Exception): String = when ((error as? AcpFailure)?.reason) {
        "stale", "conflict", "review_required", "snapshot_required" -> L.acp.unconfirmed
        "account_changed" -> L.acp.authChanged
        "storage", "limit" -> L.acp.storage
        else -> L.acp.unavailable
    }

    override fun startNewChat(draft: Conversation?) = reviewExample(1)

    fun reviewExample(dialect: Int) {
        require(dialect == 1 || dialect == 2)
        if (connecting.value || isStreaming.value) return
        val token = ++epoch
        connecting.value = true
        launchError.value = null
        proposal = null
        review.value = null
        scope.launch {
            try {
                val api = endpoint()
                // Older local transcripts stay available during a bridge outage.
                val existing = withContext(io) {
                    val records = db()
                    val labels = records.profiles().associate { it.id to it.label }
                    records.bindings().filter { it.peer != null && it.target.host.connection == api.connection }
                        .sortedByDescending { it.createdAt }.map { it to (labels[it.profile] ?: "ACP") }
                }
                if (token != epoch) return@launch
                val prior = conversations.value.associateBy { it.id }
                conversations.value = existing.map { (record,label) ->
                    prior[record.chat]
                        ?: record.conversation(label, AcpAvailability.MISSING_PROFILE)
                }
                val chat = "acp-" + UUID.randomUUID()
                val data = api.request("review") { put("chat", chat); put("dialect", dialect) }.jsonObject
                require(data.getValue("dialect").jsonPrimitive.int == dialect)
                require(data.text("chat") == chat && data.text("profile") == "fixture")
                val host = AcpHost(data.text("host"), data.text("platform"), api.connection)
                val account = AcpAccount(true)
                val access = AcpAccess(true, host, setOf(dialect), data.text("workspaceId"), account, true)
                val target = AcpTarget(host, account, data.text("sha256"), dialect)
                if (token != epoch) return@launch
                proposal = Proposal(api, data, access, target)
                review.value = AcpReview(data.text("program"), data.text("workspace"), target.fingerprint, chat, dialect)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == token) launchError.value = errorText(e)
            } finally {
                if (epoch == token) connecting.value = false
            }
        }
    }

    fun browse() {
        if (!disposed && !connecting.value) browsing.value = true
    }

    fun dismiss() {
        browsing.value = false
        epoch++
        connecting.value = false
        launchError.value = null
        review.value = null
        proposal = null
    }

    fun approveLaunch(open: (String) -> Unit) {
        val p = proposal ?: return
        val prompt = review.value ?: return
        if (connecting.value || isStreaming.value) return
        val token = ++epoch
        connecting.value = true
        proposal = null
        review.value = null
        scope.launch {
            var issued: JsonObject? = null
            try {
                val draft = withContext(io) {
                    val db = db()
                    val profile = db.profiles().firstOrNull { it.target == p.target && it.enabled }
                        ?: db.edit(db.create(L.acp.example, p.target), enabled = true)
                    db.reserve(profile, p.scope, prompt.chat)
                }
                val result = p.api.request("start") {
                    put("review", p.data.text("id"))
                    put("trust", true)
                }.jsonObject
                val viewer = result.getValue("viewer").jsonObject
                issued = viewer
                require(viewer.text("chat") == draft.chat && result.getValue("version").jsonPrimitive.int == p.target.protocol)
                val b = withContext(io) { db().bind(draft, result.text("session")) }
                if (token != epoch || disposed) return@launch
                release()
                val session = Session(p.api, viewer, b, p.scope)
                live = session
                issued = null
                agentLabel.value = L.acp.example
                example.value = true
                val c = b.conversation(L.acp.example, AcpAvailability.READY)
                conversations.value = listOf(c) + conversations.value.map { it.copy(readOnly = true) }
                currentConversation.value = c
                messages.value = emptyList()
                outcome.value = null
                conversationError.value = null
                open(c.id)
                watch(session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == epoch) launchError.value = errorText(e)
            } finally {
                if (token == epoch) connecting.value = false
                issued?.let { stopProcess(p.api, it) }
            }
        }
    }

    suspend fun startProfile(approval: AcpTestReview, open: (String) -> Unit) {
        check(approval.chat && !disposed && !connecting.value && !isStreaming.value)
        val token = ++epoch
        val checked = approval.checked
        val data = approval.inspection
        val account = checked.draft.account.let { if (it == "no-login") AcpAccount(true) else AcpAccount(false,it) }
        val host = AcpHost(checked.host, data.text("platform"), checked.api.connection)
        val allowed = checked.report.obj("protocol").list("allowed").map { it.jsonPrimitive.int }.toSet()
        val access = AcpAccess(true, host, allowed, data.text("workspaceId"), account, true)
        val fingerprint = (data.text("sha256") + checked.report.text("fingerprint")).encodeToByteArray().acpHash()
        val target = AcpTarget(host, account, fingerprint, data.getValue("dialect").jsonPrimitive.int)
        var issued: JsonObject? = null
        connecting.value = true
        try {
            profiles.current(checked)
            val draft = withContext(io) { db().reserveProfile(checked.draft, target, access, data.text("chat")) }
            val response = profiles.start(approval)
            val viewer = response.getValue("viewer").jsonObject
            issued = viewer
            val dialect = response.getValue("version").jsonPrimitive.int
            require(dialect in allowed && viewer.text("chat") == draft.chat)
            if (token != epoch || disposed) throw AcpFailure("stale")
            val opening = AcpOpening(checked,draft,access,dialect,token,data.text("sha256"))
            if ("account" in response) {
                login.value = AcpLogin(checked.api,viewer,checked.draft.label,opening,response.obj("account"))
                browsing.value = false
            } else {
                finishOpening(opening, viewer, response.text("session"), open)
            }
            issued = null
        } finally {
            if (token == epoch) connecting.value = false
            issued?.let { stopProcess(checked.api, it) }
        }
    }

    private suspend fun finishOpening(state: AcpOpening, viewer: JsonObject, peer: String, open: (String) -> Unit) {
        val confirmed = if (login.value?.opening === state && state.draft.target.account.accountless)
            AcpAccount(false, "profile-" + state.draft.profile) else state.draft.target.account
        val binding = withContext(io) { db().bind(state.draft,peer,state.dialect,confirmed) }
        if (state.token != epoch || disposed) throw AcpFailure("stale")
        release()
        val session = Session(state.check.api, viewer, binding, state.access.copy(account = confirmed))
        profiles.sessionReady(state.check,state.dialect)
        val conversation = binding.conversation(state.check.draft.label, AcpAvailability.READY)
        live = session
        agentLabel.value = state.check.draft.label
        example.value = false
        conversations.value = listOf(conversation) + conversations.value
        currentConversation.value = conversation
        messages.value = emptyList()
        conversationError.value = null
        outcome.value = null
        browsing.value = false
        open(binding.chat)
        watch(session)
    }

    fun manageAccount() {
        val s = live ?: return
        if (example.value || login.value != null) return
        login.value = AcpLogin(s.api,s.viewer,agentLabel.value)
    }

    suspend fun continueAfterLogin(dialog: AcpLogin, open: (String) -> Unit) {
        val state = requireNotNull(dialog.opening)
        require(login.value === dialog && !disposed && state.token == epoch)
        if (withContext(io) { profiles.storage.current(state.check.draft.id) } != state.check.draft) throw AcpFailure("stale")
        val peer = dialog.openSession()
        if (login.value !== dialog) throw AcpFailure("stale")
        try { finishOpening(state,dialog.viewer,peer,open) }
        catch (e: Exception) { stopProcess(dialog.api,dialog.viewer); throw e }
        finally { dialog.clear(); if (login.value === dialog) login.value = null }
    }

    suspend fun reconnectAfterTerminal(dialog: AcpLogin, open: (String) -> Unit) {
        val old = requireNotNull(dialog.opening)
        require(login.value === dialog && !disposed && old.token == epoch && dialog.view.value.obj("terminal").field("exit") == "0")
        val target = profiles.preflight(old.check.draft,old.check.input.obj("once").toString(),old.check.input.obj("inputs").toString())
        if (!target.passed || target.host != old.check.host || target.report["fingerprint"] != old.check.report["fingerprint"]) {
            throw AcpFailure("stale")
        }
        val approval = profiles.reviewTest(target,chat=true)
        if (approval.inspection.text("sha256") != old.digest || login.value !== dialog) throw AcpFailure("stale")
        dialog.api.request("stop",dialog.viewer)
        dialog.clear()
        login.value = null
        try { startProfile(approval,open) } catch (e: Exception) {
            launchError.value = errorText(e)
            throw e
        }
    }

    fun dismissAccount(dialog: AcpLogin) {
        if (login.value !== dialog) return
        login.value = null
        dialog.clear()
        if (dialog.opening != null) stopProcess(dialog.api, dialog.viewer)
    }

    override fun selectConversation(id: String) {
        val c = conversations.value.find { it.id == id } ?: return
        if (live?.binding?.chat == id) {
            currentConversation.value = c
            store.currentConversation.value = c
            return
        }
        if (isStreaming.value) return
        dismiss()
        release()
        val token = epoch
        val archived = c.copy(readOnly = true, isRunning = false)
        agentLabel.value = c.title
        example.value = false
        currentConversation.value = archived
        store.currentConversation.value = archived
        messages.value = emptyList()
        conversationError.value = null
        outcome.value = null
        isLoadingConversation.value = true
        scope.launch {
            try {
                val restored = withContext(io) { history.load(id) }
                if (epoch == token) messages.value = restored.map {
                    if (it.isStreaming) it.copy(isStreaming = false, content = it.content.ifEmpty { L.acp.unconfirmed }) else it
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (epoch == token) conversationError.value = L.acp.storage }
            finally { if (epoch == token) isLoadingConversation.value = false }
        }
    }

    fun key(id: String) = live?.binding?.takeIf { it.chat == id }?.queueKey
    fun available(id: String) = key(id) != null && conversationError.value == null && !connecting.value

    private fun running(value: Boolean) {
        isStreaming.value = value
        val old = currentConversation.value ?: return
        val c = old.copy(isRunning = value, updatedAt = System.currentTimeMillis(),
            title = if (messages.value.isEmpty()) old.title else messages.value.first().content.take(60))
        currentConversation.value = c
        if (store.currentConversation.value?.id == c.id) store.currentConversation.value = c
        conversations.value = conversations.value.map { if (it.id == c.id) c else it }
    }

    fun submit(content: String, delivery: QueueDelivery? = null): Boolean {
        val s = live
        if (s == null || !available(s.binding.chat) || isStreaming.value || content.isBlank() ||
            content.length > 64000 || messages.value.size >= 510 || delivery?.message?.attachments?.isNotEmpty() == true) {
            delivery?.defer()
            return false
        }
        val id = delivery?.message?.id ?: UUID.randomUUID().toString()
        val chat = s.binding.chat
        val user = ChatMessage(id = id, conversationId = chat, role = MessageRole.USER, content = content)
        val agent = ChatMessage(conversationId = chat, role = MessageRole.ASSISTANT, content = "", isStreaming = true)
        messages.value += listOf(user, agent)
        outcome.value = null
        s.pendingStop = false
        s.submitted = false
        queueTurn.value = QueueTurn(chat, id)
        running(true)
        scope.launch {
            try {
                withContext(io) {
                    require(db().resolve(s.binding.queueKey, s.access) == s.binding)
                    history.save(chat, messages.value)
                }
                if (live !== s) { delivery?.defer(); return@launch }
                s.api.request("prompt", s.viewer) { put("nonce", id); put("text", content) }
                delivery?.accepted()
                if (live === s && queueTurn.value?.id == id) {
                    s.submitted = true
                    if (s.pendingStop) cancel(s, id)
                }
            } catch (e: CancellationException) { delivery?.rejected(); throw e }
            catch (e: Exception) {
                delivery?.rejected()
                if (live === s && queueTurn.value?.id == id) fail(s, L.acp.unconfirmed)
            }
        }
        return true
    }

    override fun sendMessage(content: String, delivery: QueueDelivery?) { submit(content, delivery) }

    fun answer(ticket: String, allow: Boolean) {
        val s = live ?: return
        if (ticket != question.value?.ticket) return
        question.value = null
        scope.launch {
            try {
                s.api.request("decide", s.viewer) {
                    put("ticket", ticket)
                    put("choice", if (allow) "allow_once" else "reject_once")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (live === s && isStreaming.value) conversationError.value = errorText(e) }
        }
    }

    private suspend fun cancel(s: Session, id: String) {
        try { s.api.request("cancel", s.viewer) { put("nonce", id) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (live === s && queueTurn.value?.id == id) fail(s, L.acp.unconfirmed) }
    }
    override fun stopStreaming() {
        val s = live ?: return
        val id = queueTurn.value?.id ?: return
        if (s.pendingStop) return
        s.pendingStop = true
        if (s.submitted) scope.launch { cancel(s, id) }
    }
    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean = false

    private fun watch(s: Session) {
        watcher?.cancel()
        watcher = scope.launch {
            try {
                while (isActive && live === s) {
                    val events = s.api.request("events", s.viewer) {
                        put("after", buildJsonObject {
                            put("generation", s.viewer.text("generation"))
                            put("seq", s.seq)
                        })
                    }.jsonArray
                    for (raw in events) {
                        if (live !== s) return@launch
                        val e = raw.jsonObject
                        val seq = e.getValue("seq").jsonPrimitive.long
                        require(e.text("generation") == s.viewer.text("generation") && seq == s.seq + 1)
                        applyEvent(s, e)
                        s.seq = seq
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (live === s) fail(s, if (isStreaming.value) L.acp.unconfirmed else errorText(e))
            }
        }
    }

    private suspend fun applyEvent(s: Session, e: JsonObject) {
        val params = e["params"]?.jsonObject
        if (e.field("method") == "auth/status_update" && params?.get("blocked") == JsonPrimitive(true)) {
            question.value = null
            profiles.observations.value = emptyMap()
            fail(s, L.acp.authChanged)
            withContext(io) { history.save(s.binding.chat, messages.value) }
            return
        }
        when (e.text("kind")) {
            "inserted" -> {
                val nonce = queueTurn.value?.id ?: return
                val preview = s.preview ?: error("Unexpected preview acknowledgment")
                messages.value = preview.inserted(requireNotNull(params).text("messageId"), nonce, messages.value)
            }
            "request" -> if (e.text("method") == "session/request_permission" && params != null) {
                val origin = params.text("sessionId")
                val title = if (s.preview == null) params.getValue("toolCall").jsonObject["title"]?.jsonPrimitive?.content
                    else params.text("title")
                if (origin != s.binding.peer) {
                    require(s.preview?.children?.containsKey(origin) == true)
                    s.api.request("decide", s.viewer) { put("ticket", e.text("ticket")); put("choice", "cancel") }
                    return
                }
                question.value = AcpQuestion(e.text("ticket"), title ?: agentLabel.value)
            }
            "notification" -> if (e.text("method") == "session/update" && params != null) {
                val update = params.getValue("update").jsonObject
                if (s.preview != null) {
                    val wasActive = s.preview.state in setOf("running", "requires_action")
                    messages.value = s.preview.apply(params.text("sessionId"), update, messages.value)
                    if (queueTurn.value == null && params.text("sessionId") == s.binding.peer && update.text("sessionUpdate") == "state_update") {
                        if (s.preview.state in setOf("running", "requires_action") && !wasActive) running(true)
                        if (s.preview.state == "idle" && isStreaming.value) {
                            messages.value = messages.value.map { it.copy(isStreaming = false) }
                            withContext(io) { history.save(s.binding.chat, messages.value) }
                            if (live === s) running(false)
                        }
                    }
                    return
                }
                require(params.text("sessionId") == s.binding.peer)
                val before = messages.value
                val last = before.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT && it.isStreaming } ?: return
                val row = when (update.text("sessionUpdate")) {
                    "agent_message_chunk" -> {
                        val block = update.getValue("content").jsonObject
                        if (block.text("type") != "text") return
                        val content = block.getValue("text").jsonPrimitive.content
                        require(last.content.length + content.length <= 256000)
                        last.copy(content = last.content + content)
                    }
                    "tool_call" -> {
                        val call = ToolCall(id = update.text("toolCallId"), name = "ACP",
                            toolType = ToolType.UNKNOWN, command = update.text("title"), status = "RUNNING")
                        last.copy(toolCalls = last.toolCalls + call)
                    }
                    "tool_call_update" -> last.copy(toolCalls = last.toolCalls.map {
                        if (it.id == update.text("toolCallId")) it.copy(status = when (update["status"]?.jsonPrimitive?.content) {
                            "completed" -> "SUCCESS"
                            "failed" -> "FAILED"
                            else -> it.status
                        }) else it
                    })
                    else -> return
                }
                messages.value = before.dropLast(1) + row
            }
            "answered", "cancelled" -> if (question.value?.ticket == e.text("ticket")) question.value = null
            "turn_end" -> {
                requireNotNull(params)
                if (params.text("nonce") != queueTurn.value?.id) return
                val reason = params.text("stopReason")
                finish(s, reason)
            }
            "closed" -> throw AcpFailure("offline")
        }
    }

    private suspend fun finish(s: Session, reason: String) {
        val before = messages.value
        val last = before.lastOrNull() ?: return
        val finished = before.dropLast(1) + last.copy(isStreaming = false,
            toolCalls = last.toolCalls.map { if (it.status == "RUNNING") it.copy(status = "TERMINATED") else it },
            content = last.content.ifBlank { if (reason == "cancelled") L.acp.stopped else L.acp.unconfirmed })
        withContext(io) { history.save(s.binding.chat, finished) }
        if (live !== s) return
        messages.value = finished
        outcome.value = reason
        if (reason == "unconfirmed") conversationError.value = L.acp.unconfirmed
        question.value = null
        queueTurn.value = null
        running(s.preview?.state in setOf("running", "requires_action"))
        store.onTurnEnded(kind, s.binding.chat, reason !in listOf("end_turn", "cancelled"), reason == "cancelled")
    }

    private fun fail(s: Session, message: String) {
        conversationError.value = message
        if (isStreaming.value) outcome.value = "unconfirmed"
        if (isStreaming.value) {
            val original = messages.value
            val item = original.lastOrNull()
            if (item?.isStreaming == true) messages.value = original.dropLast(1) +
                item.copy(isStreaming = false, content = item.content.ifEmpty { message })
            queueTurn.value = null
            question.value = null
            running(false)
            store.onTurnEnded(kind, s.binding.chat, true, false)
        }
    }

    override fun retryConnections() {
        val s = live ?: return
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            try {
                val viewer = s.api.request("attach", s.viewer).jsonObject
                if (live !== s) return@launch
                check(viewer.text("chat") == s.binding.chat &&
                    viewer.text("generation") == s.viewer.text("generation"))
                s.viewer = viewer
                if (outcome.value != "unconfirmed") conversationError.value = null
                watcher = null
                watch(s)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (live === s) fail(s, L.acp.unconfirmed) }
        }
    }
    override fun onAppForegrounded() { if (watcher?.isActive == false) retryConnections() }
    override fun deleteConversation(id: String) = Unit
    override fun forkConversation(id: String) = Unit

    private fun stopProcess(api: AcpBridge, viewer: JsonObject) {
        scope.launch(io + NonCancellable) {
            try { api.request("stop", viewer) } catch (_: Exception) {
                // The host expires an abandoned fixture. Never retry a stop on a new owner.
            }
        }
    }

    private fun release() {
        watcher?.cancel()
        watcher = null
        live?.let { previous ->
            stopProcess(previous.api, previous.viewer)
            conversations.value = conversations.value.map { if (it.id == previous.binding.chat) it.copy(readOnly = true) else it }
        }
        live = null
        question.value = null
    }

    @Synchronized fun close() {
        disposed = true
        login.value?.let(::dismissAccount)
        dismiss()
        release()
        index?.close()
        index = null
    }
}
