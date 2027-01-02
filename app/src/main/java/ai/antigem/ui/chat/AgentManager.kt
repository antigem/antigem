package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.data.local.*
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.domain.model.AgentKind
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

/** The credential is supplied only to the selected local MCP client. Android
 * keeps the fingerprint and the original endpoint, never the bearer itself. */
internal object AgentManagerAccess {
    const val NAME = "antigem_agent_manager"
    const val PATH = "/api/acp/agent-manager"
    val clients = setOf("codex", "claude", "agy", "opencode", "dsh")
    val changes = MutableStateFlow(0L)
    val acknowledged = MutableStateFlow<Set<String>>(emptySet())
    private fun store(context: Context) = context.getSharedPreferences("acp-manager-grants", Context.MODE_PRIVATE)
    fun endpoint(): String? {
        if (AuthPreferences.isRemoteEndpoint()) return null
        val base = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
        return if (Regex("http://127[.]0[.]0[.]1:[0-9]{1,5}").matches(base)) base + PATH else null
    }
    fun enabled(context: Context, client: String) = store(context).contains(client)
    fun grants(context: Context): Map<String, String> {
        val url = endpoint() ?: return emptyMap()
        val prefs = store(context)
        return clients.mapNotNull { id ->
            val saved = prefs.getString(id, null) ?: return@mapNotNull null
            if (saved.substringBefore('|') == url) id to saved.substringAfter('|') else null
        }.toMap()
    }
    fun enable(context: Context, client: String, url: String): Map<String, String> {
        require(client in clients && url == endpoint() && !ai.antigem.data.preferences.readChrootModeSync(context))
        val token = "agm1_" + ByteArray(32).also { SecureRandom().nextBytes(it) }.acpHash()
        val digest = token.encodeToByteArray().acpHash()
        store(context).edit().putString(client, "$url|$digest").apply()
        changes.update { it + 1 }
        return mapOf("Authorization" to "Bearer $token")
    }
    fun revoke(context: Context, client: String) {
        store(context).edit().remove(client).apply()
        changes.update { it + 1 }
    }
}

internal data class AgentProposal(
    val ticket: String, val caller: String, val grant: String, val api: AcpBridge,
    val action: String, val label: String, val project: String, val ubuntu: Boolean,
    val item: AcpListing? = null, val saved: AcpDraft? = null,
    val program: String = "", val args: List<String> = emptyList(),
    val native: TermuxAcpSetup.Plan? = null, val guest: UbuntuAcpSetup.Plan? = null,
    val expires: Long = SystemClock.elapsedRealtime() + 10 * 60_000L,
) {
    val needsArchive get() = native?.let { it.installPackage && it.pkg?.local == true } == true
}

internal data class AgentReview(
    val proposal: AgentProposal, val stage: String = "review", val busy: Boolean = false,
    val draft: AcpDraft? = null, val version: JsonObject? = null, val test: AcpTestReview? = null,
    val problem: String? = null, val protocol: Int? = null,
)

/** Android owns approval. The bridge may request a preview or poll a ticket,
 * but no inbound operation is capable of approving, executing or saving it. */
internal class AgentManager(
    private val app: Context, private val scope: CoroutineScope, private val backend: AcpChatBackend,
    private val picker: () -> AcpPicker, private val endpoint: () -> AcpBridge,
    private val enabled: StateFlow<Set<AgentKind>>,
) {
    private val host = AcpHostFacts("termux", "aarch64")
    private val profiles get() = backend.profiles
    private val review = MutableStateFlow<AgentReview?>(null)
    val current = review.asStateFlow()
    private val latest = mutableMapOf<String, JsonObject>()
    private var work: Job? = null
    private fun activeGrants() = AgentManagerAccess.grants(app).filterKeys { client ->
        enabled.value.any { it.name.lowercase() == client }
    }

    init {
        scope.launch {
            var registered = false
            combine(AgentManagerAccess.changes, enabled) { generation, agents -> generation to agents }
                .collectLatest {
                val active = review.value
                if (active != null && !valid(active.proposal)) abandon(active)
                latest.keys.retainAll(AgentManagerAccess.grants(app).values.toSet())
                if (AgentManagerAccess.clients.none { AgentManagerAccess.enabled(app, it) }) {
                    if (registered && backend.termuxArm64()) {
                        try { exchange(endpoint(), emptyMap()) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { /* Bridge grants also expire without a controller. */ }
                    }
                    registered = false
                    return@collectLatest
                }
                var api: AcpBridge? = null
                while (isActive) {
                    val pending = review.value
                    if (pending != null && !valid(pending.proposal)) abandon(pending)
                    val grants = activeGrants()
                    if (grants.isEmpty() || !backend.termuxArm64()) {
                        if (registered && backend.termuxArm64()) {
                            try { exchange(endpoint(), emptyMap()) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { }
                        }
                        registered = false
                        delay(5000)
                        continue
                    }
                    try {
                        val live = api?.takeIf { it.isCurrent() } ?: endpoint().also {
                            val response = exchange(it, grants, register = true)
                            if (response["registered"] != JsonPrimitive(true)) throw AcpFailure("offline")
                            AgentManagerAccess.acknowledged.value = grants.values.toSet()
                            api = it
                        }
                        registered = true
                        val call = exchange(live, grants)
                        if ("ticket" !in call) continue
                        val client = call.text("caller")
                        val grant = call.text("grant")
                        if (!authorized(live, client, grant)) continue
                        val result = try {
                            val args = call.obj("args")
                            when (call.text("tool")) {
                                "agent_manager_inspect" -> withContext(Dispatchers.IO) { inspect(args) }
                                "agent_manager_request" -> propose(live, client, grant, args)
                                "agent_manager_status" -> status(grant, args.field("ticket"))
                                else -> errorResult("unknown_tool")
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (e: AcpFailure) { errorResult(e.reason) }
                        catch (_: Exception) { errorResult("invalid_request") }
                        if (authorized(live, client, grant)) live.request("manager_exchange") {
                            put("trust", true)
                            putJsonObject("assistant") { put("ticket", call.text("ticket")); put("result", result) }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        api = null
                        delay(5000)
                    }
                }
            }
        }
    }

    private suspend fun exchange(api: AcpBridge, grants: Map<String, String>, register: Boolean = false) =
        api.request("manager_exchange") {
            put("trust", true)
            putJsonObject("assistant") {
                put("register", register)
                putJsonObject("grants") { grants.forEach { (k,v) -> put(k,v) } }
            }
        }.jsonObject

    private fun authorized(api: AcpBridge, caller: String, grant: String) =
        api.isCurrent() && backend.termuxArm64() && activeGrants()[caller] == grant

    private fun valid(p: AgentProposal) = authorized(p.api, p.caller, p.grant) &&
        (review.value?.busy == true || SystemClock.elapsedRealtime() < p.expires)

    private fun errorResult(reason: String) = buildJsonObject { put("error", reason) }

    private fun inspect(args: JsonObject): JsonObject {
        require(args.keys.all { it == "query" })
        val q = args.field("query").trim().lowercase()
        require(q.length <= 128)
        val ubuntu = UbuntuAcpSetup.inspect(app, null)
        return buildJsonObject {
            put("host", "android-arm64")
            put("termuxInstalled", ubuntu.termuxPresent)
            put("ubuntuPresent", ubuntu.ubuntuPresent)
            put("prootDistroPresent", ubuntu.distroPresent)
            putJsonArray("agents") {
                AcpCatalog.seed.agents.filter { it.id != "opencode-v2" && it.score(q) >= 0 }
                    .sortedBy { it.score(q) }.take(50).forEach { item ->
                        val native = if (item.hasTermuxSetup(host)) TermuxAcpSetup.inspect(app, item) else null
                        val guest = UbuntuAcpSetup.inspect(app, item)
                        add(buildJsonObject {
                            put("id", item.id); put("name", item.name); put("version", item.version.orEmpty())
                            put("termux", when {
                                native == null -> "unavailable"
                                native.conflict -> "incomplete_files"
                                native.prepared -> "prepared"
                                native.pkg?.local == true -> "archive_required"
                                else -> "installable"
                            })
                            putJsonArray("requiredTools") { native?.missing?.forEach { add(it) } }
                            put("ubuntu", when {
                                guest.agent == null -> "existing_command_only"
                                guest.installed -> "prepared"
                                else -> "package_available"
                            })
                        })
                    }
            }
            putJsonArray("profiles") {
                profiles.storage.list().entries.filter { it.label.contains(q, true) || it.id == q }
                    .take(40).forEach { draft ->
                        add(buildJsonObject {
                            put("id", draft.id); put("name", draft.label.take(128))
                            put("configured", draft.configured); put("shown", draft.id in picker().enabled.value)
                        })
                    }
            }
        }
    }

    private suspend fun propose(api: AcpBridge, client: String, grant: String, args: JsonObject): JsonObject {
        val pending = review.value
        if (pending != null && pending.stage !in setOf("done", "failed"))
            return if (pending.proposal.grant == grant) status(grant, "") else errorResult("busy")
        val action = args.text("action")
        val env = args.field("environment")
        val guest = env == "ubuntu"
        val profile = args.field("profile")
        val fields = when (action) {
            "install" -> setOf("agent", "environment")
            "connect" -> setOf("name", "program", "args", "environment")
            "repair" -> setOf("profile", "program", "args", "environment")
            "test", "show", "hide" -> setOf("profile")
            else -> return errorResult("unknown_action")
        }
        require(args.keys.all { it == "action" || it in fields })
        if ("environment" in fields) require(env in setOf("termux", "ubuntu"))
        val proposal = withContext(Dispatchers.IO) {
            val saved = if ("profile" in fields) profiles.storage.current(profile) ?: throw AcpFailure("missing_profile") else null
            val item = if (action == "install") AcpCatalog.seed.agents.singleOrNull { it.id == args.text("agent") }
                ?: throw AcpFailure("unknown_agent") else null
            val native = if (item != null && !guest) {
                if (!item.hasTermuxSetup(host)) throw AcpFailure("termux_unsupported")
                TermuxAcpSetup.inspect(app, item).also { if (it.conflict) throw AcpFailure("incomplete_files") }
            } else null
            val ubuntu = if (guest) UbuntuAcpSetup.inspect(app, item) else null
            if (guest && item != null && ubuntu?.agent == null) throw AcpFailure("existing_command_only")
            if (action == "repair" && (saved == null || saved.document.field("runtime") != "existing" || "source" in saved.document))
                throw AcpFailure("repair_requires_custom_profile")
            val label = saved?.label ?: item?.name ?: args.text("name")
            require(label.length in 1..100 && label.none(Char::isISOControl) && !AcpDocuments.sensitive("", label))
            val program = if ("program" in fields) args.text("program") else ""
            if (program.isNotEmpty()) require(UbuntuAcpSetup.validCommand(program))
            val vector = args["args"]?.jsonArray?.map {
                require(it.jsonPrimitive.isString)
                it.jsonPrimitive.content.also { value ->
                    require(value.length <= 512 && value.none(Char::isISOControl) && !AcpDocuments.sensitive("", value))
                }
            }.orEmpty()
            require(vector.size <= 24)
            if (program.isNotEmpty()) AcpDocuments.parse(AcpDocuments.template().putText("program", program)
                .putValue("args", JsonArray(vector.map { JsonPrimitive(it) })).toString())
            AgentProposal(UUID.randomUUID().toString(), client, grant, api, action, label,
                saved?.project ?: acpProjectSuggestion(), guest, item, saved, program, vector, native, ubuntu)
        }
        if (!authorized(api, client, grant) || review.value !== pending) return errorResult("changed")
        publish(AgentReview(proposal))
        return status(grant, "")
    }

    private fun status(grant: String, ticket: String): JsonObject =
        latest[grant]?.takeIf { ticket.isEmpty() || ticket == it.field("ticket") } ?: errorResult("no_request")

    private fun publish(state: AgentReview) {
        val p = state.proposal
        latest[p.grant] = buildJsonObject {
            put("ticket", p.ticket); put("action", p.action)
            put("state", state.stage); put("running", state.busy)
            state.problem?.let { put("error", it) }
            state.draft?.takeIf { it.revision > 0 }?.let { put("profile", it.id) }
            state.protocol?.let { put("initialized", true); put("protocolVersion", it) }
        }
        review.value = state
    }

    private fun abandon(state: AgentReview) {
        work?.cancel()
        publish(state.copy(stage = "cancelled", busy = false))
        review.value = null
    }

    fun dismiss(state: AgentReview) {
        if (review.value !== state) return
        if (state.stage in setOf("done", "failed")) review.value = null else abandon(state)
    }

    // Called only by the local owner from the visible review page. Android
    // resolves the project and any trusted archive, never the MCP client.
    fun approve(state: AgentReview, archive: Uri?) {
        val p = state.proposal
        if (state.busy || review.value !== state || !valid(p) || state.stage in setOf("done", "failed")) return
        val running = state.copy(busy = true)
        publish(running)
        work = UbuntuSetup.launchOnce(scope, {
            publish(state.copy(stage = "failed", problem = "busy"))
        }) {
            try {
                val next = advance(state, archive)
                if (review.value === running && authorized(p.api, p.caller, p.grant)) publish(next)
                else if (review.value === running) abandon(running)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (review.value === running) publish(state.copy(stage = "failed",
                    problem = (e as? AcpFailure)?.reason ?: "setup_failed"))
            }
        }
    }

    private suspend fun prepareTermux(
        item: AcpListing, plan: TermuxAcpSetup.Plan, archive: Uri?, current: () -> Boolean,
    ): String = withContext(Dispatchers.IO) {
        if (plan.pkg?.local != true || !plan.installPackage)
            return@withContext TermuxAcpSetup.prepare(app, item, plan, "", current) {}
        require(archive != null && archive.scheme == "content")
        val temp = File.createTempFile("acp-package-", ".tar.gz", app.cacheDir)
        try {
            requireNotNull(app.contentResolver.openInputStream(archive)).use { source ->
                temp.outputStream().use { dest ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 512L * 1024 * 1024) throw AcpFailure("installation_space")
                        dest.write(buffer, 0, count)
                    }
                }
            }
            TermuxAcpSetup.prepare(app, item, plan, temp.absolutePath, current) {}
        } finally { temp.delete() }
    }

    private suspend fun advance(state: AgentReview, archive: Uri?): AgentReview {
        val p = state.proposal
        fun current() = authorized(p.api, p.caller, p.grant) && review.value?.proposal === p
        fun guard() { if (!current()) throw AcpFailure("stale") }
        suspend fun save(draft: AcpDraft) = withContext(Dispatchers.IO) {
            guard()
            profiles.storage.save(draft)
        }
        suspend fun testReview(draft: AcpDraft, version: JsonObject? = null): AgentReview {
            guard()
            val check = profiles.preflight(draft)
            if (!check.passed) throw AcpFailure(check.report.list("issues").firstOrNull()
                ?.jsonObject?.field("code") ?: "preflight_failed")
            guard()
            return state.copy(stage = "test", draft = draft, version = version, test = profiles.reviewTest(check))
        }
        fun finish(draft: AcpDraft, protocol: Int?): AgentReview {
            guard()
            if (p.action in setOf("install", "connect", "repair")) picker().show(draft.id, true)
            return state.copy(stage = "done", draft = draft, protocol = protocol, test = null)
        }
        guard()
        val saved = p.saved
        if (saved != null && withContext(Dispatchers.IO) { profiles.storage.current(saved.id) } != saved)
            throw AcpFailure("stale")
        if (state.stage == "test") {
            val protocol = profiles.test(requireNotNull(state.test))
            guard()
            val draft = requireNotNull(state.draft)
            if (state.version != null) {
                val tested = profiles.installation(draft).state().list("versions").map { it.jsonObject }
                    .singleOrNull { it.field("build") == state.version.field("build") && it.field("state") == "tested" }
                    ?: throw AcpFailure("installation_stale")
                return state.copy(stage = "activate", protocol = protocol, version = tested, test = null)
            }
            return finish(if (draft.revision == 0L) save(draft) else draft, protocol)
        }
        if (state.stage == "activate") {
            val draft = requireNotNull(state.draft)
            val version = requireNotNull(state.version)
            val result = profiles.installation(draft).perform(AcpInstallStep.ACTIVATE, version)
            if (result.field("active") != version.text("build")) throw AcpFailure("installation_stale")
            return finish(draft, state.protocol)
        }
        if (state.stage in setOf("acquire", "stage")) {
            val draft = requireNotNull(state.draft)
            val version = requireNotNull(state.version)
            val api = profiles.installation(draft)
            val acquire = state.stage == "acquire"
            val result = api.perform(if (acquire) AcpInstallStep.ACQUIRE else AcpInstallStep.STAGE, version)
            val next = result.list("versions").map { it.jsonObject }.singleOrNull { it.field("build") == version.text("build") }
                ?: throw AcpFailure("installation_stale")
            if (acquire) {
                if (next.field("state") != "acquired") throw AcpFailure("installation_stale")
                return state.copy(stage = "stage", version = next)
            }
            return testReview(save(draft.copy(document = api.select(next))), next)
        }
        require(state.stage == "review")
        when (p.action) {
            "hide", "show" -> {
                requireNotNull(saved)
                if (!saved.configured && p.action == "show") throw AcpFailure("preflight_failed")
                guard()
                picker().show(saved.id, p.action == "show")
                return finish(saved, null)
            }
            "test" -> return testReview(requireNotNull(saved))
        }

        val project = p.project.ifBlank {
            withContext(Dispatchers.IO) {
                guard()
                val base = LocalEnvironmentManager.getProjectsDir(app)
                require(base.isDirectory && base.canonicalFile == base.absoluteFile)
                base.resolve("ACP-" + p.ticket.take(8)).also { require(it.mkdir()) }.absolutePath
            }
        }
        guard()
        val item = p.item
        val doc = when {
            p.guest != null -> {
                val result = UbuntuAcpSetup.prepare(app, item, p.guest, p.program.ifEmpty { null }, ::current) {}
                if (result != "ready") throw AcpFailure(result)
                UbuntuAcpSetup.document(item, p.guest.agent, p.program, p.args)
            }
            p.native != null && item != null -> {
                if (p.native.needsSetup) {
                    val result = prepareTermux(item, p.native, archive, ::current)
                    if (result != "ready") throw AcpFailure(result)
                }
                guard()
                val route = item.suggestedRoute(host)
                if (route != null) {
                    val document = AcpDocuments.newListingProfile(item, route, host)
                    val draft = save(AcpDraft(document = document, project = project))
                    guard()
                    val preview = profiles.installation(draft).preview(AcpInstallInputs())
                    val version = preview.matchingVersion(document.obj("source")) ?: throw AcpFailure("installation_stale")
                    return state.copy(stage = "acquire", draft = draft, version = version)
                }
                withContext(Dispatchers.IO) { AcpDocuments.preparedTermux(item, host, backend.termuxTemplate) }
            }
            else -> {
                val path = if (p.program.startsWith('/')) p.program else
                    p.api.request("install_locate") {
                        putJsonObject("installation") {
                            put("profile", p.ticket); put("project", project); put("program", p.program)
                        }
                    }.jsonObject.text("path")
                val doc = AcpDocuments.template().putText("program", path)
                    .putValue("args", JsonArray(p.args.map { JsonPrimitive(it.replace("$", "$$")) }))
                AcpDocuments.termuxDefaults(doc, AcpTermuxSetup.DIRECT)
            }
        }
        val name = when {
            p.action == "repair" -> p.label + " · " + ai.antigem.i18n.L.acp.copyProfile
            item == null && p.ubuntu -> p.label + " · Ubuntu"
            item == null -> p.label
            else -> doc.text("label")
        }
        return testReview(AcpDraft(document = doc.putText("label", name.take(128)), project = project))
    }
}
