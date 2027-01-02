package ai.antigem.data.agent.acp

import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

/** In-memory only. Neither an approval nor a one-use override can be restored
 * from a profile, saved state, pasted JSON or an earlier bridge connection. */
internal class AcpPreflight(
    val api: AcpBridge,
    val draft: AcpDraft,
    val input: JsonObject,
    val report: JsonObject,
) {
    val passed get() = report.field("fingerprint").length == 64 && report.list("issues").isEmpty()
    val host get() = report.field("host")
}
internal class AcpTestReview(val checked: AcpPreflight, val inspection: JsonObject, val chat: Boolean, val history: Boolean = false, val options: Boolean = false) {
    var excerpt: String? = null
    var media: AcpPending? = null
}

internal class AcpProfileActions(
    val storage: AcpProfileStore, private val bridge: () -> AcpBridge,
) {
    var onConnectionTested: ((AcpTestReview) -> Unit)? = null
    val observations = MutableStateFlow<Map<String,AcpObservation>>(emptyMap())

    private var observer: AcpBridge? = null
    fun observationsCurrent() = observer?.isCurrent() == true

    private fun observe(api: AcpBridge, draft: AcpDraft, release: String?, ready: Boolean, tested: Boolean, dialect: Int?) {
        val key = draft.document.obj("source").field("key")
        if (key.isBlank()) return
        if (!api.isCurrent()) return
        if (!observationsCurrent() || observer?.connection != api.connection) observations.value = emptyMap()
        observer = api
        observations.update { it + (key to AcpObservation(release, ready, tested, draft.account, draft.project, dialect)) }
    }

    private val checked = mutableMapOf<String, AcpPreflight>()
    private val pending = mutableMapOf<String, AcpTestReview>()

    private fun forget(id: String) = synchronized(checked) { pending.remove(id); checked.remove(id) }

    suspend fun invalidate(id: String) {
        val old = forget(id) ?: return
        try {
            old.api.request("profile_invalidate") { putJsonObject("input") { put("id", id) } }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* A dropped host is fenced by its connection generation and review TTL. */ }
    }

    suspend fun preflight(draft: AcpDraft, once: String = "", inputs: String = ""): AcpPreflight {
        invalidate(draft.id)
        val api = bridge()
        val input = withContext(Dispatchers.Default) {
            draft.input(AcpDocuments.oneUse(once), AcpDocuments.inputs(inputs))
        }
        val data = api.request("profile_preflight") { put("input", input) }.jsonObject
        require(data.text("host").isNotBlank() && data.getValue("revision").jsonPrimitive.long == draft.revision.coerceAtLeast(1))
        val issues=input.compatibilityIssues().filterNot { local ->
            data.list("issues").any { it.jsonObject.field("code")==local.jsonObject.field("code") &&
                it.jsonObject.field("field")==local.jsonObject.field("field") }
        }
        val safe=if(issues.isEmpty())data else data.putValue("fingerprint",null)
            .putValue("issues",JsonArray(data.list("issues")+issues))
        return AcpPreflight(api, draft, input, safe).also {
            synchronized(checked) { checked[draft.id] = it }
        }
    }

    suspend fun bind(draft: AcpDraft, alias: String, value: String?, target: AcpPreflight) {
        require(target.draft == draft && synchronized(checked) { checked[draft.id] === target })
        require(alias.isNotBlank() && (value == null || value.isNotEmpty()))
        forget(draft.id)
        target.api.request("profile_secret") {
            put("trust", true)
            putJsonObject("secret") {
                put("profile", draft.id); put("account", draft.account); put("alias", alias)
                if (value == null) put("remove", true) else put("value", value)
            }
        }
    }

    suspend fun current(target: AcpPreflight) {
        val draft = target.draft
        if (draft.revision > 0L && withContext(Dispatchers.IO) { storage.current(draft.id) } != draft) {
            invalidate(draft.id)
            throw AcpFailure("stale")
        }
        if (!target.passed || synchronized(checked) { checked[draft.id] !== target }) throw AcpFailure("stale")
    }

    fun installation(draft: AcpDraft): AcpInstallSession {
        val api = bridge()
        return AcpInstallSession(api, storage, draft) { data ->
            val active = data.field("active")
            val item = data.list("versions").map { it.jsonObject }.firstOrNull { it.field("build") == active }
            val release = item?.obj("source")?.field("version")
            val same = item?.obj("source")?.field("key") == draft.document.obj("source").field("key")
            observe(api, draft, release?.takeIf { same }, same && active == draft.document.field("managed"),
                same && item.field("state") == "tested", null)
        }
    }

    suspend fun reviewTest(target: AcpPreflight, chat: Boolean = false, history: Boolean = false, options: Boolean = false): AcpTestReview {
        require((!history || chat) && !(chat && options))
        current(target)
        val claim = (if (chat) "acp-" else "probe-") + UUID.randomUUID()
        val report = target.api.request(if (options) "profile_options_review" else if (history) "profile_history_review" else if (chat) "profile_chat_review" else "profile_review") {
            put("input", target.input)
            put("fingerprint", target.report.text("fingerprint"))
            put("chat", claim)
        }.jsonObject
        require(report.text("host") == target.host && report.text("chat") == claim &&
            report.text("profile") == target.draft.id && report.text("program") == target.report.text("program") &&
            report.text("workspace") == target.report.text("cwd") && report["args"] == target.report["args"])
        return AcpTestReview(target, report, chat, history, options).also { synchronized(checked) { pending[target.draft.id] = it } }
    }

    suspend fun inspectOptions(review: AcpTestReview): List<AcpSetting> {
        require(review.options)
        return AcpControlsState.decode(dispatch(review)).options
    }

    suspend fun test(review: AcpTestReview): Int {
        require(!review.chat && !review.options)
        val response = dispatch(review)
        require(response["initialized"] == JsonPrimitive(true))
        return response.getValue("version").jsonPrimitive.int.also {
            require(it in 1..2)
            onConnectionTested?.invoke(review)
            val item = review.checked.draft
            observe(review.checked.api, item, item.document.obj("source").field("version").ifBlank { null },
                "managed" !in item.document, true, it)
        }
    }

    suspend fun start(review: AcpTestReview): JsonObject {
        require(review.chat)
        return dispatch(review).also {
            val d = review.checked.draft
            observe(review.checked.api, d, d.document.obj("source").field("version").ifBlank { null }, "account" !in it, true,
                it.getValue("version").jsonPrimitive.int)
        }
    }

    fun sessionReady(check: AcpPreflight, dialect: Int) {
        val d = check.draft
        observe(check.api,d,d.document.obj("source").field("version").ifBlank { null }, true, true, dialect)
    }

    private suspend fun dispatch(review: AcpTestReview): JsonObject {
        val check = review.checked
        current(check)
        val id = check.draft.id
        if (synchronized(checked) { pending.remove(id) !== review || checked.remove(id) !== check }) throw AcpFailure("stale")
        return check.api.request(if (review.options) "profile_options" else if (review.history) "profile_history" else if (review.chat) "profile_start" else "profile_test") {
            put("input", check.input); put("fingerprint", check.report.text("fingerprint"))
            put("review", review.inspection.text("id")); put("trust", true)
        }.jsonObject
    }
}
