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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val parentBackend:AcpChatBackend?=null,
) : AgentChatBackend {
    // The Android owner distinguishes its local Termux process from chroot and linked viewers.
    var termuxArm64: () -> Boolean = parentBackend?.termuxArm64 ?: { false }
    var termuxTemplate: (String) -> String = parentBackend?.termuxTemplate ?: { throw AcpFailure("unsupported") }
    override val kind = AgentKind.ACP
    override val conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val currentConversation = MutableStateFlow<Conversation?>(null)
    override val messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val isStreaming = MutableStateFlow(false)
    override val queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val isLoadingConversation = MutableStateFlow(false)
    override val conversationError = MutableStateFlow<String?>(null)
    val drafts = AcpDraftCache(directory, scope, io) { launchError.value = L.acp.storage }
    val localIndex:AcpLocalIndex = parentBackend?.localIndex ?: AcpLocalIndex(directory)
    val assignments=MutableStateFlow<AcpAssignments?>(null)
    val integrations=AcpIntegrations(scope,directory)
    val quotaBlocked=MutableStateFlow(false)
    val link=AcpDeviceLink(directory,endpoint){live?.takeIf{parentBackend==null && !it.assigned && !example.value && currentConversation.value?.readOnly==false}?.viewer}
    val localItems = MutableStateFlow<List<AcpLocalItem>>(emptyList())
    val agentSessions = MutableStateFlow<AcpAgentSessions?>(null)
    val canCloseSession = MutableStateFlow(false)
    val linkedWriter=MutableStateFlow(false)
    val thread=MutableStateFlow<AcpThread?>(null)
    val acceptedDraft=MutableStateFlow<String?>(null)
    val threadAuthors=MutableStateFlow<Map<String,AcpParticipant>>(emptyMap())
    private val overlay=MutableStateFlow<List<ChatMessage>?>(null)
    private val presentation=CoroutineScope(scope.coroutineContext+SupervisorJob(scope.coroutineContext.job))
    val screenMessages:StateFlow<List<ChatMessage>> by lazy {
        combine(messages,overlay){original,merged->merged?:original}
            .stateIn(presentation,SharingStarted.WhileSubscribed(3000),messages.value)
    }
    private val threads=AcpThreadStore(directory)
    var queueHeld:()->Boolean={false}
    val requestedProject=MutableStateFlow<String?>(null)
    val controls = MutableStateFlow(AcpControlsState())
    val settingsOpen = MutableStateFlow(false)
    val settingsBusy = MutableStateFlow(false)
    val login = MutableStateFlow<AcpLogin?>(null)
    val mcpSetup = MutableStateFlow<AcpMcpSetup?>(null)
    val activity=MutableStateFlow(AcpActivity())
    val promptCaps=MutableStateFlow(AcpPromptCaps())
    val pendingMedia=MutableStateFlow(AcpPending())
    val mediaBusy=MutableStateFlow(false)
    val mediaError=MutableStateFlow<String?>(null)
    val showThoughts=MutableStateFlow(false)
    val showTools=MutableStateFlow(true)
    val showActivity=MutableStateFlow(true)
    val inspector=MutableStateFlow(false)
    private val mediaLock=Mutex()
    val agentLabel = MutableStateFlow(L.acp.example)
    val example = MutableStateFlow(true)
    val profiles by lazy { AcpProfileActions(AcpProfileStore(directory), endpoint) }
    val catalog by lazy { AcpCatalogStore(directory) }
    val browsing = MutableStateFlow(false)
    val review = MutableStateFlow<AcpReview?>(null)
    val decisions=MutableStateFlow<AcpDecisions?>(null)
    val alerts=MutableStateFlow<AcpInbox?>(null)
    val question = MutableStateFlow<AcpQuestion?>(null)
    val connecting = MutableStateFlow(false)
    val launchError = MutableStateFlow<String?>(null)
    val outcome = MutableStateFlow<String?>(null)
    val trace=AcpTrace(scope)
    var appVersion:String=parentBackend?.appVersion?:"?"
    private var bridgeVersion="?"
    private var lastIssue:AcpRepair?=null

    /** Read existing state only. Opening diagnostics cannot contact a host. */
    fun health():AcpHealth {
        val session=live
        val chat=currentConversation.value
        val saved=localItems.value.firstOrNull{it.binding.chat==chat?.id}
        val stage=when {
            connecting.value || login.value!=null || mcpSetup.value!=null -> AcpStage.SETUP
            conversationError.value!=null || controls.value.held || quotaBlocked.value -> AcpStage.HELD
            alerts.value!=null -> AcpStage.DECISION
            isStreaming.value -> AcpStage.WORKING
            session!=null -> AcpStage.LIVE
            chat!=null -> AcpStage.LOCAL
            else -> AcpStage.IDLE
        }
        val delivery=when {
            outcome.value=="unconfirmed" || session==null && saved?.interrupted==true -> AcpSubmission.UNKNOWN
            isStreaming.value -> if(session?.submitted==true)AcpSubmission.ACKNOWLEDGED else AcpSubmission.UNKNOWN
            outcome.value in setOf("end_turn","cancelled","refusal","max_tokens","max_turn_requests") -> AcpSubmission.SETTLED
            else -> AcpSubmission.NONE
        }
        val issue=when {
            quotaBlocked.value -> AcpRepair.R33
            session?.pendingStop==true && isStreaming.value -> AcpRepair.R29
            delivery==AcpSubmission.UNKNOWN && !isStreaming.value -> AcpRepair.R27
            conversationError.value!=null -> lastIssue?:AcpRepair.R50
            launchError.value!=null -> lastIssue?:AcpRepair.R15
            controls.value.held -> AcpRepair.R23
            linkedWriter.value || queueHeld() -> AcpRepair.R30
            mediaError.value!=null -> AcpRepair.R24
            outcome.value=="refusal" -> AcpRepair.R45
            activity.value.truncated -> AcpRepair.R34
            assignments.value?.rows?.value?.any{it.ready}==true -> AcpRepair.R44
            isStreaming.value -> AcpRepair.R28
            else -> null
        }
        return AcpHealth(stage,delivery,issue,session?.binding?.target?.protocol?:saved?.binding?.target?.protocol,
            session?.seq,alerts.value?.pending?.size?:0,activity.value.background.size,safeAcpRelease(appVersion),bridgeVersion)
    }

    suspend fun localSpace()=withContext(io){acpSpace(directory)}


    private class Proposal(val api: AcpBridge, val data: JsonObject, val scope: AcpAccess, val target: AcpTarget)
    private class Session(val api: AcpBridge, var viewer: JsonObject, val binding: AcpBinding, val access: AcpAccess) {
        val preview = if (binding.target.protocol == 2) AcpTimeline(requireNotNull(binding.peer), binding.chat) else null
        val projection=AcpReplay(requireNotNull(binding.peer),binding.chat,preview)
        var savedRevision = binding.revision
        var seq = 0L
        var mcp = false
        var assigned = false
        var workspace=""
        var delegate = false
        var children = false
        var knownChildren=0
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
    private val parked=mutableMapOf<String,AcpChatBackend>()
    internal fun park(id:String,worker:AcpChatBackend){parked[id]=worker}
    internal fun recoverWorker(report:AcpReport):AcpChatBackend?{
        val worker=parked[report.id]?:return null
        if(worker.currentConversation.value?.id!=report.worker)return null
        return parked.remove(report.id)
    }

    @Synchronized private fun db(): AcpIdentityStore {
        check(!disposed)
        parentBackend?.let{return it.db()}
        return index ?: AcpIdentityStore.open(directory).also { index = it }
    }

    private fun errorText(error: Exception): String {
        val reason=(error as? AcpFailure)?.reason
        lastIssue=AcpRepair.forCode(reason.orEmpty())
        return when (reason) {
        "stale", "conflict", "review_required", "snapshot_required" -> L.acp.unconfirmed
        "account_changed" -> L.acp.authChanged
        "session_in_use" -> L.acp.launchConflict
        "release_held" -> L.acp.releaseHeld
        "storage", "limit" -> L.acp.storage
        else -> L.acp.unavailable
        }
    }

    override fun startNewChat(draft: Conversation?) = reviewExample(1)

    fun reviewExample(dialect: Int) {
        require(dialect == 1 || dialect == 2)
        if (connecting.value || replacingBusyChat()) return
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
                    localIndex.list(db()).filter { !it.hidden && it.binding.target.host.connection == api.connection }
                        .map { it.binding to it.title }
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
        link.excerpt.value=null
        requestedProject.value=null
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
        if (connecting.value || replacingBusyChat()) return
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
                if (token != epoch || disposed || replacingBusyChat()) return@launch
                release()
                val session = Session(p.api, viewer, b, p.scope)
                live = session
                bindDecisions(session)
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
        check(approval.chat && !disposed && !connecting.value && !replacingBusyChat())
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
            val opening = AcpOpening(checked,draft,access,dialect,token,data.text("sha256"),approval.history,approval.excerpt,approval.media)
            if ("account" in response) {
                login.value = AcpLogin(checked.api,viewer,checked.draft.label,opening,response.obj("account"))
                browsing.value = false
            } else if (response["mcp"]==JsonPrimitive(true)){
                mcpSetup.value=AcpMcpSetup(opening,viewer,false)
                browsing.value=false
            } else if (opening.history) {
                require(response["directory"] == JsonPrimitive(true))
                showSessions(opening,viewer,false)
            } else {
                finishOpening(opening, viewer, response.text("session"), open)
            }
            issued = null
        } finally {
            if (token == epoch) connecting.value = false
            issued?.let { stopProcess(checked.api, it) }
        }
    }

    private suspend fun finishOpening(
        state: AcpOpening, viewer: JsonObject, peer: String, open: (String) -> Unit,
        restored: JsonObject? = null, authenticated: Boolean = login.value?.opening === state,
    ) {
        val setup = restored ?: state.check.api.request("session_initial",viewer).jsonObject
        val cursor = setup.obj("cursor")
        require(cursor.text("generation") == viewer.text("generation") && setup.text("session") == peer)
        val confirmed = if (authenticated && state.draft.target.account.accountless)
            AcpAccount(false, "profile-" + state.draft.profile) else state.draft.target.account
        val binding = withContext(io) { db().bind(state.draft,peer,state.dialect,confirmed) }
        val session = Session(state.check.api, viewer, binding, state.access.copy(account = confirmed))
        val initial = withContext(io) {
            val rows = session.projection.restore(setup)
            val compact=history.save(binding.chat, rows)
            db().children(binding,session.projection.activity.snapshot.branches)
            session.knownChildren=session.projection.activity.snapshot.branches.nodes.size
            history.media.activity(binding.chat,session.projection.activity.snapshot)
            compact
        }
        session.seq = cursor.getValue("seq").jsonPrimitive.long
        val confirmedSettings = AcpControlsState.decode(setup.obj("controls"))
        if (state.token != epoch || disposed || replacingBusyChat()) throw AcpFailure("stale")
        val warning = setup["warning"] == JsonPrimitive(true)
        release()
        activity.value=session.projection.activity.snapshot
        promptCaps.value=Json.decodeFromJsonElement<AcpPromptCaps>(setup.obj("prompt"))
        controls.value = confirmedSettings
        canCloseSession.value = setup.obj("capabilities")["close"] == JsonPrimitive(true) && !warning
        profiles.sessionReady(state.check,state.dialect)
        val conversation = binding.conversation(state.check.draft.label, AcpAvailability.READY).copy(readOnly = warning)
        bridgeVersion=safeAcpRelease(state.check.report.field("bridgeVersion"))
        session.workspace=state.check.report.text("cwd")
        session.children=state.dialect==2||state.check.report.obj("policies")["children"]==JsonPrimitive(true)
        session.delegate=parentBackend==null && state.check.report.obj("policies")["delegate"]==JsonPrimitive(true)
        session.mcp=state.check.report.obj("policies")["mcp"]==JsonPrimitive(true)
        live = session
        if (!warning) {
            bindDecisions(session)
            if(session.delegate){
                assignments.value=AcpAssignments(scope,session.api,{
                    if(live!==session||disposed)throw AcpFailure("stale")
                    session.viewer
                },this){AcpChatBackend(scope,ChatSessionStore(),directory,endpoint,io,this)}
                assignments.value?.changed()
            }
            val policies=state.check.report.obj("policies")
            if (state.dialect==2 || session.mcp || listOf("filesRead","filesWrite","terminal").any{ policies[it]==JsonPrimitive(true) }) {
                val owner=decisions.value
                scope.launch {
                    try {owner?.refresh()}catch(e:CancellationException){throw e}catch(_:Exception){}
                }
            }
        }
        agentLabel.value = state.check.draft.label
        example.value = false
        conversations.value = listOf(conversation) + conversations.value
        currentConversation.value = conversation
        messages.value = initial
        if(parentBackend==null&&!warning){
            val primary=participant()
            thread.value=AcpThread(scope,this,threads,AcpThreadIndex(binding.chat,listOf(primary)),::newParticipant)
            assignments.value?.let{work->integrations.bind(AcpRoute.of(primary),work){
                live===session && session.api.isCurrent() && !disposed && !quotaBlocked.value && conversationError.value==null
            }}
        }
        conversationError.value = if (warning) L.acp.replayWarning else null
        outcome.value = null
        browsing.value = false
        if (!state.history) {
            state.excerpt?.let { drafts.change(binding.chat,AcpTextDraft(it)) }
            state.media?.let { selected ->
                try { editMedia(binding.chat) { selected } }
                catch (e:CancellationException) { throw e }
                catch (e:Exception){ mediaError.value=(e as? AcpMediaError)?.hint ?: L.acp.attachmentFailed }
            }
        }
        open(binding.chat)
        if (!warning) {
            if (session.preview?.state in setOf("running","requires_action")) running(true)
            watch(session)
        }
    }

    fun showControls() {
        if (live!=null && currentConversation.value?.readOnly!=true && !example.value) settingsOpen.value=true
    }

    private fun publishControls(s: Session, snapshot: JsonObject) {
        if (live!==s) return
        val incoming=AcpControlsState.decode(snapshot)
        if (incoming.revision>=controls.value.revision) controls.value=incoming
    }

    private suspend fun settingsSnapshot(s: Session) {
        if (live!==s || example.value) return
        val next=s.api.request("session_controls",s.viewer).jsonObject
        publishControls(s,next)
    }

    suspend fun changeSetting(revision: Long, setting: AcpSetting? = null, value: JsonPrimitive? = null) {
        val s=live ?: throw AcpFailure("stale")
        if (settingsBusy.value || isStreaming.value || revision!=controls.value.revision ||
            setting!=null && (setting !in controls.value.options || value==null || !setting.allows(value))) {
            throw AcpFailure("settings")
        }
        settingsBusy.value=true
        try {
            val next=s.api.request(if (setting==null) "session_accept" else "session_config",s.viewer) {
                put("trust",true)
                put("nonce",UUID.randomUUID().toString())
                putJsonObject("control") {
                    put("revision",revision)
                    if (setting!=null) {put("id",setting.id);put("value",requireNotNull(value))}
                }
            }.jsonObject
            publishControls(s,next)
        } catch (e: AcpFailure) {
            if (live===s) settingsSnapshot(s)
            throw e
        } finally { if (live===s) settingsBusy.value=false }
    }

    suspend fun saveSetting(revision:Long, option:AcpSetting, value:JsonPrimitive, required:Boolean) {
        val s=live ?: throw AcpFailure("stale")
        if (settingsBusy.value||controls.value.revision!=revision||option !in controls.value.options||option.legacy)
            throw AcpFailure("settings")
        settingsBusy.value=true
        try {
            val next=withContext(io){
                val item = profiles.storage.current(s.binding.profile) ?: throw AcpFailure("stale")
                if (item.revision!=s.savedRevision) throw AcpFailure("stale")
                profiles.storage.save(item.copy(document=item.document.withAcpDefault(option,value,required)))
            }
            s.savedRevision=next.revision
        } finally { if (live===s) settingsBusy.value=false }
    }

    fun runCommand(command:AcpCommand, arguments:String, revision:Long, literal:Boolean=false):Boolean {
        if (revision!=controls.value.revision||command !in controls.value.commands) return false
        val text = command.text(arguments)
        return submit(if (literal) " "+text else text, files=emptyList())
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
        try {
            if(dialog.awaitingMcp) mcpSetup.value=AcpMcpSetup(state,dialog.viewer,true)
            else if (state.history) showSessions(state,dialog.viewer,true)
            else finishOpening(state,dialog.viewer,peer,open)
        }
        catch (e: Exception) { stopProcess(dialog.api,dialog.viewer); throw e }
        finally { dialog.clear(); if (login.value === dialog) login.value = null }
    }

    fun dismissMcp(dialog:AcpMcpSetup) {
        if(mcpSetup.value!==dialog)return
        mcpSetup.value=null
        dialog.clear()
        stopProcess(dialog.api,dialog.viewer)
    }
    suspend fun continueAfterMcp(dialog:AcpMcpSetup,approval:AcpMcpMenu,open:(String)->Unit) {
        val state=dialog.opening
        require(mcpSetup.value===dialog && !disposed && state.token==epoch)
        val current=withContext(io) { profiles.storage.current(state.check.draft.id) }
        if(current!=state.check.draft)throw AcpFailure("stale")
        try {
            val result=dialog.submit(approval)
            if(mcpSetup.value!==dialog||state.token!=epoch)throw AcpFailure("stale")
            if(state.history){
                require(result["directory"]==JsonPrimitive(true))
                showSessions(state,dialog.viewer,dialog.authenticated)
            }else finishOpening(state,dialog.viewer,result.text("session"),open,authenticated=dialog.authenticated)
            mcpSetup.value=null
            dialog.clear()
        }catch(e:AcpFailure){
            if(e.reason !in setOf("stale","mcp_changed")) {
                launchError.value=errorText(e)
                dismissMcp(dialog)
            }
            throw e
        }
    }

    suspend fun reconnectAfterTerminal(dialog: AcpLogin, open: (String) -> Unit) {
        val old = requireNotNull(dialog.opening)
        require(login.value === dialog && !disposed && old.token == epoch && dialog.view.value.obj("terminal").field("exit") == "0")
        val target = profiles.preflight(old.check.draft,old.check.input.obj("once").toString(),old.check.input.obj("inputs").toString())
        if (!target.passed || target.host != old.check.host || target.report["fingerprint"] != old.check.report["fingerprint"]) {
            throw AcpFailure("stale")
        }
        val approval = profiles.reviewTest(target,chat=true,history=old.history)
        approval.excerpt=old.excerpt
        approval.media=old.media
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

    suspend fun freshContext(item: AcpLocalItem): Pair<AcpDraft,String> = withContext(io) {
        require(db().binding(item.binding.chat) == item.binding)
        val profile = profiles.storage.current(item.binding.profile) ?: throw AcpFailure("stale")
        val unsent = drafts.read(item.binding.chat)?.text.orEmpty()
        val excerpt = if (unsent.isNotBlank()) unsent else history.load(item.binding.chat)
            .filterNot { it.isStreaming }.takeLast(4).joinToString("\n\n") { it.content }.takeLast(12000)
        profile to excerpt
    }

    suspend fun savedTranscript(chat: String): List<ChatMessage> = withContext(io) {
        if (db().binding(chat)?.peer == null) emptyList() else history.load(chat)
    }

    suspend fun editMedia(chat: String, change: (AcpPending)->AcpPending) = mediaLock.withLock {
        val owner=live?.takeIf { it.binding.chat==chat } ?: throw AcpFailure("stale")
        if (example.value) throw AcpMediaError(L.acp.textOnly)
        val next=change(pendingMedia.value)
        val flags=promptCaps.value
        withContext(io){
            AcpContent.blocks(next.items, flags, next.annotations)
            history.media.savePending(chat,next)
        }
        if(live!==owner) throw AcpFailure("stale")
        pendingMedia.value=next
        mediaError.value=null
    }

    fun importFiles(chat:String, read: suspend ()->List<ChatAttachment>) {
        if (mediaBusy.value) return
        mediaBusy.value=true
        scope.launch {
            try {
                val attachments=withContext(io){read()}
                editMedia(chat) { it.copy(items=it.items+attachments) }
            } catch (e:CancellationException){throw e}
            catch(e:Exception) {
                if (live?.binding?.chat==chat) mediaError.value=(e as? AcpMediaError)?.hint ?: L.acp.attachmentFailed
            } finally { mediaBusy.value=false }
        }
    }

    fun removeMedia(ids:Set<String>,queued:Boolean=false) {
        val chat=live?.binding?.chat ?: return
        scope.launch {
            try { editMedia(chat){it.remove(ids,queued)} }
            catch(e:CancellationException){throw e}
            catch(_:Exception){if (live?.binding?.chat==chat) mediaError.value=L.acp.storage}
        }
    }

    suspend fun savedMedia(chat:String) = withContext(io) { history.media.pending(chat) }
    suspend fun inline(chat:String,item:ChatAttachment)=withContext(io){history.media.inline(chat,item)}

    private suspend fun persist(s:Session,rows:List<ChatMessage>) {
        val detail=s.projection.activity.snapshot
        val stored=withContext(io){
            db().children(s.binding,detail.branches)
            history.media.activity(s.binding.chat,detail)
            history.save(s.binding.chat,rows)
        }
        if (live===s && messages.value===rows) messages.value=stored
    }

    suspend fun refreshLocal() {
        val rows = withContext(io) { localIndex.list(db()) }
        if (disposed) return
        localItems.value = rows
        val display = rows.filterNot { it.hidden }.map {
            if (live?.binding?.chat == it.binding.chat) currentConversation.value ?: it.binding.conversation(it.title,AcpAvailability.NO_SERVICE)
            else it.binding.conversation(it.title,AcpAvailability.MISSING_PROFILE)
        }
        conversations.value = display
    }

    private fun activeParticipant(chat:String):Boolean {
        if(live?.binding?.chat==chat || thread.value?.people?.value?.containsKey(chat)==true)return true
        if(parked.values.any{it.currentConversation.value?.id==chat})return true
        val groups=listOfNotNull(assignments.value)+integrations.active.value.map{it.work}
        return groups.any{work->work.workers.value.values.any{it.currentConversation.value?.id==chat}}
    }

    suspend fun clearLocal(item: AcpLocalItem) {
        val chat = item.binding.chat
        require(!activeParticipant(chat) && item.binding.parent == null)
        withContext(io) {
            require(db().binding(chat)==item.binding)
            // A local transcript is independent of unsent text, queued
            // attachments and a potentially committed submission.
            if(localIndex.nonce(chat)!=null)throw AcpFailure("unconfirmed")
            history.clear(chat)
            threads.clear(chat)
            localIndex.hidden(chat,true)
        }
        val displayed=thread.value
        if(displayed?.readOnly==true && displayed.index.value.people.any{it.chat==chat}){
            displayed.close()
            thread.value=null
            threadAuthors.value=emptyMap()
            overlay.value=null
        }
        if (currentConversation.value?.id == chat) {
            messages.value=emptyList()
            activity.value=AcpActivity()
        }
        refreshLocal()
    }

    suspend fun editLocal(item: AcpLocalItem, name: String? = null, hidden: Boolean? = null) {
        val chat = item.binding.chat
        require(hidden == null || !activeParticipant(chat))
        withContext(io) {
            require(db().binding(chat) == item.binding)
            name?.let { localIndex.title(chat,it) }
            hidden?.let { localIndex.hidden(chat,it) }
        }
        if (name!=null && currentConversation.value?.id==chat) {
            currentConversation.value=currentConversation.value?.copy(title=name)
            if (store.currentConversation.value?.id==chat) store.currentConversation.value=currentConversation.value
        }
        refreshLocal()
    }

    suspend fun receipt(item: AcpLocalItem): String {
        val s = live ?: return L.acp.outcomeUnknown
        if (s.binding != item.binding) return L.acp.outcomeUnknown
        val nonce = withContext(io) { localIndex.nonce(item.binding.chat) } ?: return L.acp.noChanges
        val response = s.api.request("receipt",s.viewer) { put("nonce",nonce) }.jsonObject
        return response.field("state").ifBlank { L.acp.outcomeUnknown }
    }

    private suspend fun showSessions(opening: AcpOpening, viewer: JsonObject, authenticated: Boolean) {
        val draft = opening.draft
        val scope = if (authenticated && draft.target.account.accountless)
            AcpAccount(false,"profile-"+draft.profile) else draft.target.account
        val known = withContext(io) { localIndex.list(db()) }.filter {
            val b = it.binding
            b.profile == draft.profile && b.revision==draft.revision && b.target.host==draft.target.host &&
                b.workspace==draft.workspace && b.target.account==scope && b.target.protocol==opening.dialect &&
                b.target.fingerprint==draft.target.fingerprint
        }
        require(!disposed && epoch==opening.token)
        agentSessions.value=AcpAgentSessions(opening,viewer,authenticated,known)
        browsing.value=false
    }

    fun dismissSessions(dialog: AcpAgentSessions) {
        if (agentSessions.value !== dialog) return
        agentSessions.value=null
        stopProcess(dialog.api,dialog.viewer)
    }

    suspend fun restoreSession(dialog: AcpAgentSessions, id: String, replay: Boolean, open: (String) -> Unit) {
        require(agentSessions.value === dialog && dialog.opening.token==epoch && !disposed)
        val saved = dialog.opening.check.draft
        if (withContext(io) { profiles.storage.current(saved.id) } != saved) throw AcpFailure("stale")
        val result = dialog.restore(id,replay)
        require(result.text("session")==id && agentSessions.value===dialog)
        finishOpening(dialog.opening,dialog.viewer,id,open,result,dialog.authenticated)
        agentSessions.value=null
    }

    suspend fun closeSession() {
        val s = live ?: return
        require(!replacingBusyChat() && canCloseSession.value)
        val chat=s.binding.chat
        connecting.value=true
        try {
            s.api.request("session_close",s.viewer) {
                put("trust",true)
                put("nonce",UUID.randomUUID().toString())
                putJsonObject("session") { put("id",requireNotNull(s.binding.peer)) }
            }
            if (s !== live) return
            release()
            val archived = currentConversation.value?.copy(readOnly=true,isRunning=false)
            currentConversation.value=archived
            if (store.currentConversation.value?.id==chat) store.currentConversation.value=archived
            outcome.value="closed"
        } finally { connecting.value=false }
    }

    private fun replacingBusyChat() = isStreaming.value || thread.value?.busy()==true ||
        integrations.active.value.any { it.stage.value !in setOf(AcpCallStage.COMPLETE,AcpCallStage.STOPPED) }

    fun canSelect(id:String) = conversations.value.any { it.id==id } &&
        (live?.binding?.chat==id || !replacingBusyChat())

    override fun selectConversation(id: String) {
        val c = conversations.value.find { it.id == id } ?: return
        if (live?.binding?.chat == id) {
            currentConversation.value = c
            store.currentConversation.value = c
            return
        }
        if (replacingBusyChat()) return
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
                val details = withContext(io) { runCatching {history.media.activity(id)}.getOrDefault(AcpActivity(truncated=true)) }
                if (epoch == token) activity.value=details
                if (epoch == token && restored.any { it.isStreaming }) conversationError.value=L.acp.interrupted
                if (epoch == token) messages.value = restored.map {
                    if (it.isStreaming) it.copy(isStreaming = false, content = it.content.ifEmpty { L.acp.unconfirmed }) else it
                }
                // A damaged thread index must not blank the independent
                // read-only root transcript or attach an unverified peer.
                if(epoch!=token || parentBackend!=null)return@launch
                val saved=withContext(io){threads.read(id,db())?.let{index->
                    val rows=index.people.associate{person->person.chat to if(person.chat==id)restored else history.load(person.chat)}
                    index to rows
                }}
                if(epoch==token&&saved!=null){
                    thread.value=AcpThread(scope,this@AcpChatBackend,threads,saved.first,::newParticipant,saved.second)
                    thread.value?.publish()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (epoch == token) {lastIssue=AcpRepair.R46;conversationError.value = L.acp.storage} }
            finally { if (epoch == token) isLoadingConversation.value = false }
        }
    }

    internal suspend fun compatibility(chat:String, prior:AcpCompatibility?=null, rule:AcpDisplayRule?=null):AcpCompatibility {
        val session=live?:throw AcpFailure("stale")
        val binding=session.binding
        val viewer=session.viewer
        if(binding.chat!=chat || !session.api.isCurrent() || currentConversation.value?.readOnly!=false ||
            linkedWriter.value)throw AcpFailure("stale")
        val op=when{
            rule==null -> "compatibility"
            rule.enabled -> "display_disable"
            else -> "display_enable"
        }
        val data=session.api.request(op,viewer){
            if(rule!=null){
                require(prior!=null && prior.dialect==binding.target.protocol && prior.mappings.any{it===rule})
                put("trust",true)
                put("dialect",prior.dialect)
                put("review",prior.review)
                put("display",rule.declaration())
            }
        }
        if(live!==session || session.viewer!=viewer || !session.api.isCurrent())throw AcpFailure("stale")
        return Json.decodeFromJsonElement<AcpCompatibility>(data).also { require(it.dialect==binding.target.protocol) }
    }

    internal fun newParticipant()=AcpChatBackend(scope,ChatSessionStore(),directory,endpoint,io,this)
    internal fun participant():AcpParticipant{
        val session=live?:throw AcpFailure("target_gone")
        val b=session.binding
        return AcpParticipant(b.chat,agentLabel.value,b.profile,b.revision,b.target.host.installation,
            b.target.account.id?:"no-login",session.workspace,controls.value.model.orEmpty(),b.target.protocol)
    }
    internal fun transferBoundary(expected:AcpParticipant, departing:Boolean=false){
        val session=live?:throw AcpFailure("target_gone")
        if(!session.api.isCurrent()||session.binding.chat!=expected.chat||session.binding.profile!=expected.profile||
            session.binding.target.protocol!=expected.dialect||(session.binding.target.account.id?:"no-login")!=expected.account||
            session.binding.revision!=expected.revision||session.binding.target.host.installation!=expected.host||
            session.workspace!=expected.workspace||currentConversation.value?.readOnly!=false||conversationError.value!=null)throw AcpFailure("target_gone")
        if(!departing && quotaBlocked.value)throw AcpFailure("exhausted")
        val detail=activity.value
        if(!available(expected.chat)||isStreaming.value||alerts.value!=null||queueHeld()||queueTurn.value!=null||
            mediaBusy.value||pendingMedia.value.items.isNotEmpty()||detail.background.isNotEmpty()||
            detail.branches.nodes.values.any{it.phase!="idle"&&!it.historical})throw AcpFailure("boundary")
    }
    internal fun updateThread(source:AcpThread){
        if(thread.value!==source)return
        val index=source.index.value
        if(index.people.size<=1)return
        val authors=mutableMapOf<String,AcpParticipant>()
        val combined=source.lines.value.map{line->
            val original=line.message
            val id=if(line.actor.chat==index.root)original.id else line.actor.chat+"/"+original.id
            authors[id]=line.actor
            original.copy(id=id,conversationId=index.root,isStreaming=!source.readOnly&&original.isStreaming)
        }
        threadAuthors.value=authors
        overlay.value=combined
    }
    fun redirectDraft(text:String):Boolean {
        val session=thread.value?:return false
        if(session.primary.value==session.index.value.root)return false
        if(pendingMedia.value.items.isNotEmpty()||text.isBlank()){session.open.value=true;return true}
        return session.intercept(text)
    }
    fun browseProject(path:String){
        if(disposed||connecting.value||replacingBusyChat()||!File(path).isAbsolute||path.any(Char::isISOControl)||path.contains("://"))return
        requestedProject.value=path
        browse()
    }
    suspend fun outside(id:String):Boolean{
        if(!AcpBinding.isAppId(id))return false
        if(live?.binding?.chat!=id){
            if(replacingBusyChat())return false
            refreshLocal()
            if(localItems.value.none{it.binding.chat==id&&!it.hidden&&it.binding.parent==null})return false
        }
        return conversations.value.any{it.id==id}
    }

    internal fun workerViewer():JsonObject {
        val s=live?:throw AcpFailure("stale")
        if(parentBackend==null||s.assigned||isStreaming.value||messages.value.isNotEmpty()||
            conversationError.value!=null||controls.value.held||!s.api.isCurrent())throw AcpFailure("assignment_busy")
        return s.viewer
    }
    internal suspend fun startWorker(plan:AcpAssignmentPlan,start:suspend ()->AcpReport):AcpReport{
        val handle=workerViewer()
        val s=requireNotNull(live)
        val chat=s.binding.chat
        if(handle.text("chat")!=plan.worker)throw AcpFailure("stale")
        val user=ChatMessage(id=plan.id,conversationId=chat,role=MessageRole.USER,content=plan.prompt)
        val placeholder=ChatMessage(conversationId=chat,role=MessageRole.ASSISTANT,content="",isStreaming=true)
        s.assigned=true
        queueTurn.value=QueueTurn(chat,plan.id)
        messages.value=listOf(user,placeholder)
        running(true)
        try{
            withContext(io){
                history.save(chat,messages.value)
                localIndex.pending(chat,plan.id,plan.prompt)
            }
            if(live!==s)throw AcpFailure("stale")
            val report=start()
            if(report.id!=plan.id||report.worker!=chat)throw AcpFailure("stale")
            s.submitted=true
            return report
        }catch(e:Exception){
            if(live===s)fail(s,L.acp.assignUnknown)
            throw e
        }
    }

    fun activeProfileId(id: String): String? = live?.binding?.takeIf { it.chat == id }?.profile

    /** A conflict never grants access to another window or a different profile.
     * Offer only our own still-live chat for this exact saved launch. */
    fun activeChatFor(review: AcpTestReview): String? {
        val session = live ?: return null
        val binding = session.binding
        val check = review.checked
        if (session.assigned || !session.api.isCurrent() || !check.api.isCurrent() ||
            binding.profile != check.draft.id || binding.revision != check.draft.revision ||
            binding.target.host.installation != check.host || binding.target.host.connection != check.api.connection ||
            binding.workspace != review.inspection.field("workspaceId") ||
            binding.target.fingerprint != (review.inspection.text("sha256") + check.report.text("fingerprint")).encodeToByteArray().acpHash()
        ) return null
        return binding.chat.takeIf { canSelect(it) }
    }

    fun projectName(id: String): String? = live?.takeIf { it.binding.chat == id }?.workspace
        ?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
        ?.takeIf { it.isNotBlank() }?.let(AcpContent::visible)

    fun key(id: String) = live?.takeIf{!it.assigned}?.binding?.takeIf { it.chat == id }?.queueKey
    fun available(id: String) = !linkedWriter.value && key(id) != null && conversationError.value == null && !connecting.value &&
        !controls.value.held && !settingsBusy.value

    private fun running(value: Boolean) {
        isStreaming.value = value
        trace.add(if(value)AcpStage.WORKING else AcpStage.LIVE)
        val old = currentConversation.value ?: return
        val c = old.copy(isRunning = value, updatedAt = System.currentTimeMillis(),
            title = if (messages.value.isEmpty()) old.title else messages.value.first().content.take(60))
        currentConversation.value = c
        if (store.currentConversation.value?.id == c.id) store.currentConversation.value = c
        conversations.value = conversations.value.map { if (it.id == c.id) c else it }
    }

    fun submit(content: String, delivery: QueueDelivery? = null, files:List<ChatAttachment> = delivery?.message?.attachments ?: pendingMedia.value.items): Boolean {
        val s = live
        if (s == null || !available(s.binding.chat) || isStreaming.value || mediaBusy.value || (content.isBlank() && files.isEmpty()) ||
            content.length > 64000 || messages.value.size >= 510 || files.size>AcpContent.MAX_ITEMS) {
            delivery?.defer()
            return false
        }
        val id = delivery?.message?.id ?: UUID.randomUUID().toString()
        val chat = s.binding.chat
        val flags=promptCaps.value
        val pending=pendingMedia.value
        val user = ChatMessage(id = id, conversationId = chat, role = MessageRole.USER, content = content, attachments=files)
        val agent = ChatMessage(conversationId = chat, role = MessageRole.ASSISTANT, content = "", isStreaming = true)
        messages.value += listOf(user, agent)
        outcome.value = null
        s.pendingStop = false
        s.submitted = false
        queueTurn.value = QueueTurn(chat, id)
        running(true)
        scope.launch {
            try {
                val blocks=withContext(io) {
                    require(db().resolve(s.binding.queueKey, s.access) == s.binding)
                    val selected=AcpContent.blocks(files,flags,pending.annotations)
                    history.save(chat, messages.value)
                    localIndex.pending(chat,id,content)
                    selected
                }
                if (live !== s) { delivery?.defer(); return@launch }
                s.api.request("prompt", s.viewer) {
                    put("nonce", id)
                    put("text", content)
                    if (blocks.isNotEmpty()) put("blocks",blocks)
                }
                delivery?.accepted()
                if(files.isNotEmpty() && live===s) removeMedia(files.map{it.id}.toSet())
                if (live === s && queueTurn.value?.id == id) {
                    s.submitted = true
                    if (s.pendingStop) cancel(s, id)
                }
            } catch (e: CancellationException) { delivery?.rejected(); throw e }
            catch (e: Exception) {
                delivery?.rejected()
                if (live === s && queueTurn.value?.id == id) {
                    if(e is AcpMediaError || (e as? AcpFailure)?.reason=="content") {
                        mediaError.value=(e as? AcpMediaError)?.hint ?: L.acp.invalidInput
                        outcome.value="error"
                        messages.value=messages.value.dropLast(2)
                        queueTurn.value=null
                        running(false)
                        withContext(io) { history.save(chat,messages.value); localIndex.settle(chat,id) }
                        drafts.change(chat,AcpTextDraft(content))
                        store.onTurnEnded(kind,chat,true,false)
                    } else fail(s, L.acp.unconfirmed)
                }
            }
        }
        return true
    }

    override fun sendMessage(content: String, delivery: QueueDelivery?) { submit(content, delivery) }

    private fun bindDecisions(s: Session) {
        decisions.value=AcpDecisions(s.api,{s.viewer}) { inbox ->
            if (live===s) {
                alerts.value=inbox.takeIf { it.pending.isNotEmpty() }
                trace.add(when{alerts.value!=null->AcpStage.DECISION;isStreaming.value->AcpStage.WORKING;else->AcpStage.LIVE})
                question.value=inbox.pending.firstOrNull()?.let { AcpQuestion(it.ticket,it.title) }
            }
        }
        decisions.value?.jobs?.preview=s.preview!=null
        decisions.value?.mcp?.enabled=s.mcp
        decisions.value?.children?.enabled=s.children
    }

    fun openDecisions(id: String) {
        if (live?.binding?.chat != id || currentConversation.value?.id != id) return
        if (alerts.value?.chat == id) {
            decisions.value?.open?.value=true
            return
        }
        val session=thread.value
        session?.people?.value?.entries?.firstOrNull { (key, child) ->
            key!=id && child.alerts.value?.chat==key
        }?.let { (key, child) ->
            session.compose(key)
            child.decisions.value?.open?.value=true
            return
        }
        val work=assignments.value
        work?.workers?.value?.entries?.firstOrNull { it.value.alerts.value!=null }?.let { (key, worker) ->
            work.selected.value=key
            work.open.value=true
            worker.decisions.value?.open?.value=true
            return
        }
        val calls=integrations.active.value
        val call=calls.firstOrNull { it.work.workers.value.values.any { w -> w.alerts.value!=null } }
            ?:calls.firstOrNull { it.stage.value in setOf(AcpCallStage.REVIEW,AcpCallStage.SELECTING,AcpCallStage.REPORT) }
        if(call!=null){
            integrations.selected.value=call
            integrations.panel.value=true
            call.work.workers.value.values.firstOrNull { it.alerts.value!=null }?.decisions?.value?.open?.value=true
            return
        }
        work?.rows?.value?.firstOrNull { it.ready }?.let {
            work.selected.value=it.id
            work.open.value=true
        }
    }

    /** The bundled example's shortcut maps only a unique, advertised
     * one-use option. All other options go through the full review UI. */
    fun answer(ticket: String, allow: Boolean) {
        val agent=decisions.value ?: return
        val d=agent.inbox.value?.pending?.singleOrNull { it.ticket==ticket } ?: return
        val kind=if (allow)"allow_once" else "reject_once"
        val choice=d.options.singleOrNull { it.kind==kind } ?: return
        scope.launch {
            try { agent.answer(d,"select",choice) }
            catch(e:CancellationException){throw e}
            catch(_:Exception){ if(decisions.value===agent)agent.open.value=true }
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
                    val cursor = buildJsonObject {
                        put("generation", s.viewer.text("generation"))
                        put("seq", s.seq)
                    }
                    val events = try {
                        s.api.request("events",s.viewer) { put("after",cursor) }.jsonArray
                    } catch (e: AcpFailure) {
                        if (e.reason != "snapshot_required") throw e
                        s.api.request("session_recover",s.viewer) { put("after",cursor) }.jsonArray
                    }
                    applyPage(s,events)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (live === s) fail(s, if (isStreaming.value) L.acp.unconfirmed else errorText(e))
            }
        }
    }

    /** Conflate consecutive display updates on a worker. Protocol and account
     * boundaries drain the batch before the corresponding side effect. */
    private suspend fun applyPage(s: Session,events:JsonArray) {
        var sequence=s.seq
        val batch=ArrayList<JsonObject>()
        suspend fun publish(){
            if(batch.isEmpty()||live!==s)return
            val prior=messages.value
            val next=withContext(Dispatchers.Default){
                var rows=prior
                for(event in batch) {
                    val params=event.obj("params")
                    val update=params.obj("update")
                    val owner=params.text("sessionId")
                    val position=event.getValue("seq").jsonPrimitive.long
                    rows=s.projection.project(owner,update,position,rows)
                    require(rows.size<=512)
                }
                rows
            }
            if(live!==s)return
            val now=messages.value
            messages.value=if(now===prior) next else next+now.drop(prior.size)
            activity.value=s.projection.activity.snapshot
            s.seq=batch.last().getValue("seq").jsonPrimitive.long
            batch.clear()
        }
        for(raw in events){
            if(live!==s)return
            val e=raw.jsonObject
            val seq=e.getValue("seq").jsonPrimitive.long
            require(e.text("generation")==s.viewer.text("generation") && seq==sequence+1)
            sequence=seq
            val update=e.obj("params").obj("update").field("sessionUpdate")
            if(e.field("kind")=="notification"&&e.field("method")=="session/update" &&
                update !in setOf("state_update","current_mode_update","available_commands_update","config_option_update")) {
                batch.add(e)
            } else {
                publish()
                if(live!==s)return
                applyEvent(s,e)
                s.seq=seq
            }
        }
        publish()
        val branches=s.projection.activity.snapshot.branches
        if(live===s&&branches.nodes.size>s.knownChildren){
            withContext(io){db().children(s.binding,branches)}
            s.knownChildren=branches.nodes.size
        }
        if(live===s && branches.visible && !isStreaming.value && events.isNotEmpty()){
            persist(s,messages.value)
        }
    }

    private suspend fun applyEvent(s: Session, e: JsonObject) {
        val params = e["params"]?.jsonObject
        if (e.field("method") == "session/update" && params!=null && params.field("sessionId")==s.binding.peer &&
            params.obj("update").field("sessionUpdate") in setOf("current_mode_update","available_commands_update","config_option_update")) {
            settingsSnapshot(s)
            return
        }
        if (e.field("method") == "auth/status_update" && params?.get("blocked") == JsonPrimitive(true)) {
            decisions.value?.clear(); decisions.value=null; alerts.value=null
            question.value = null
            controls.value = AcpControlsState()
            settingsOpen.value=false
            profiles.observations.value = emptyMap()
            trace.clear()
            lastIssue=AcpRepair.R22
            fail(s, L.acp.authChanged)
            persist(s,messages.value)
            return
        }
        when (e.text("kind")) {
            "link_writer" -> linkedWriter.value=params?.field("held")=="true"
            "linked_prompt" -> {
                val input=requireNotNull(params)
                val id=input.text("nonce")
                if(messages.value.none{it.id==id}){
                    val chat=s.binding.chat
                    val text=input.text("text")
                    val user=ChatMessage(id=id,conversationId=chat,role=MessageRole.USER,content=text)
                    messages.value+=listOf(user,ChatMessage(conversationId=chat,role=MessageRole.ASSISTANT,content="",isStreaming=true))
                    queueTurn.value=QueueTurn(chat,id)
                    outcome.value=null
                    s.submitted=true
                    running(true)
                    withContext(io){localIndex.pending(chat,id,text)}
                }
            }
            "assignment_ready","assignment_waiting" -> assignments.value?.changed()
            "branch_changed" -> decisions.value?.children?.fetch()
            "unavailable_session" -> {
                s.projection.activity.unknownBranch()
                activity.value=s.projection.activity.snapshot
            }
            "inserted" -> {
                val nonce = queueTurn.value?.id ?: return
                val preview = s.preview ?: error("Unexpected preview acknowledgment")
                messages.value = preview.inserted(requireNotNull(params).text("messageId"), nonce, messages.value)
            }
            "request" -> if (e.field("method") in setOf("session/request_permission","elicitation/create","fs/read_text_file","fs/write_text_file","terminal/create","mcp/tool")) {
                decisions.value?.refresh()
            }
            "notification" -> if (e.text("method") == "session/update" && params != null) {
                val update = params.getValue("update").jsonObject
                if(params.field("sessionId")==s.binding.peer && update.field("sessionUpdate")=="state_update"){
                    val fault=update.obj("error")
                    if(fault.obj("data").field("type") in setOf("quota_exceeded","insufficient_quota"))quotaBlocked.value=true
                    if(update.field("state")=="running")quotaBlocked.value=false
                }
                s.projection.activity.observe(params.text("sessionId"),requireNotNull(s.binding.peer),update,e.getValue("seq").jsonPrimitive.long)
                activity.value=s.projection.activity.snapshot
                if (s.preview != null) {
                    val wasActive = s.preview.state in setOf("running", "requires_action")
                    messages.value = s.preview.apply(params.text("sessionId"), update, messages.value)
                    if (queueTurn.value == null && params.text("sessionId") == s.binding.peer && update.text("sessionUpdate") == "state_update") {
                        if (s.preview.state in setOf("running", "requires_action") && !wasActive) running(true)
                        if (s.preview.state == "idle" && isStreaming.value) {
                            messages.value = messages.value.map { it.copy(isStreaming = false) }
                            persist(s,messages.value)
                            if (live === s) running(false)
                        }
                    }
                    return
                }
                if(params.text("sessionId")==s.binding.peer)messages.value=s.projection.v1(messages.value,update,live=true)
            }
            "answered","cancelled" -> if (e.field("method") in setOf("session/request_permission","elicitation/create","fs/read_text_file","fs/write_text_file","terminal/create","mcp/tool") &&
                alerts.value?.pending?.any { it.ticket==e.field("ticket") } == true) decisions.value?.refresh()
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
        val finished = before.dropLast(1).map { if(it.isStreaming)it.copy(isStreaming=false) else it } + last.copy(isStreaming = false,
            toolCalls = last.toolCalls.map { if (s.preview==null && it.status == "RUNNING") it.copy(status = "TERMINATED") else it },
            content = last.content.ifBlank {
                when {
                    reason == "cancelled" -> L.acp.stopped
                    reason == "end_turn" && (last.toolCalls.isNotEmpty() || last.attachments.isNotEmpty()) -> ""
                    else -> L.acp.unconfirmed
                }
            })
        val nonce = queueTurn.value?.id
        val compact=withContext(io) {
            val stored=history.save(s.binding.chat, finished)
            history.media.activity(s.binding.chat,s.projection.activity.snapshot)
            if (reason != "unconfirmed" && nonce != null) localIndex.settle(s.binding.chat, nonce)
            stored
        }
        if (live !== s) return
        messages.value = compact
        outcome.value = reason
        if (reason == "unconfirmed") conversationError.value = L.acp.unconfirmed
        question.value = alerts.value?.pending?.firstOrNull()?.let { AcpQuestion(it.ticket,it.title) }
        queueTurn.value = null
        running(s.preview?.state in setOf("running", "requires_action"))
        store.onTurnEnded(kind, s.binding.chat, reason !in listOf("end_turn", "cancelled"), reason == "cancelled")
    }

    private fun fail(s: Session, message: String) {
        if(activity.value.branches.visible)activity.value=activity.value.copy(branches=activity.value.branches.copy(stale=true))
        decisions.value?.clear()
        decisions.value=null
        alerts.value=null
        question.value=null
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
        trace.add(AcpStage.HELD)
    }

    override fun retryConnections() {
        val s = live ?: return
        if (watcher?.isActive == true || currentConversation.value?.readOnly == true) return
        watcher = scope.launch {
            try {
                val viewer = s.api.request("attach", s.viewer).jsonObject
                if (live !== s) return@launch
                check(viewer.text("chat") == s.binding.chat &&
                    viewer.text("generation") == s.viewer.text("generation"))
                s.viewer = viewer
                activity.value=s.projection.activity.snapshot
                bindDecisions(s)
                assignments.value?.changed()
                decisions.value?.refresh()
                settingsSnapshot(s)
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
        trace.clear()
        lastIssue=null
        bridgeVersion="?"
        link.open.value=false
        thread.value?.close();thread.value=null;threadAuthors.value=emptyMap();overlay.value=null;acceptedDraft.value=null
        watcher?.cancel()
        watcher = null
        integrations.clear()
        quotaBlocked.value=false
        assignments.value?.close(keepRunning=!disposed);assignments.value=null
        live?.let { previous ->
            stopProcess(previous.api, previous.viewer)
            conversations.value = conversations.value.map { if (it.id == previous.binding.chat) it.copy(readOnly = true) else it }
        }
        live = null
        decisions.value?.clear()
        decisions.value=null
        alerts.value=null
        canCloseSession.value = false
        linkedWriter.value=false
        controls.value = AcpControlsState()
        promptCaps.value=AcpPromptCaps()
        pendingMedia.value=AcpPending()
        activity.value=AcpActivity()
        inspector.value=false
        mediaError.value=null
        settingsOpen.value = false
        settingsBusy.value = false
        question.value = null
    }

    @Synchronized fun close() {
        disposed = true
        presentation.cancel()
        parked.values.forEach{it.close()};parked.clear()
        drafts.close()
        mcpSetup.value?.let(::dismissMcp)
        agentSessions.value?.let(::dismissSessions)
        login.value?.let(::dismissAccount)
        dismiss()
        release()
        index?.close()
        index = null
    }
}
