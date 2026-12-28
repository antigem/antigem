package ai.antigem.data.agent.acp

import java.net.URI
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

internal class AcpOpening(
    val check: AcpPreflight, val draft: AcpBinding, val access: AcpAccess, val dialect: Int, val token: Long,
    val digest: String, val history: Boolean = false, val excerpt: String? = null, val media:AcpPending? = null,
)

/** Viewer-scoped, ephemeral login state. No savedState, transcript, telemetry,
 * implicit URL navigation or shared terminal buffers. */
internal class AcpLogin(
    val api: AcpBridge, val viewer: JsonObject, val label: String, val opening: AcpOpening? = null,
    initial: JsonObject = JsonObject(emptyMap()),
) {
    val decisions=AcpDecisions(api,{viewer})
    val view = MutableStateFlow(initial)
    var awaitingMcp=false
        private set
    private var closed = false
    private fun checkLive() { if (closed || !api.isCurrent()) throw AcpFailure("stale") }
    fun clear() {
        closed = true
        decisions.clear()
        view.value = JsonObject(emptyMap())
    }

    private suspend fun call(
        op: String, trust: Boolean = false, fields: JsonObjectBuilder.() -> Unit = {},
    ): JsonObject {
        checkLive()
        val revision = view.value.field("epoch").toLongOrNull() ?: 0L
        val result = api.request("account_$op",viewer) {
            put("trust",trust)
            put("accountEpoch",revision)
            fields()
        }.jsonObject
        checkLive()
        return result
    }

    suspend fun refresh(action: String = "inspect", id: String = "") {
        require(action in listOf("inspect","status","login","logout","cancel"))
        val next = call(action, action !in listOf("inspect","status")) {
            if (action == "login") put("methodId",id)
        }
        val revision = next.getValue("epoch").jsonPrimitive.long
        val sequence=next.field("snapshot").toLongOrNull()?:0
        view.update { before ->
            val prior=before.field("epoch").toLongOrNull()?:0
            val shown=before.field("snapshot").toLongOrNull()?:0
            if(!closed&&(revision>prior||revision==prior&&sequence>=shown))next else before
        }
        if(view.value!==next)return
        if (opening!=null && (next.field("busy")=="true" || decisions.inbox.value?.pending?.isNotEmpty()==true)) decisions.refresh()
    }

    suspend fun reviewTerminal(id: String) = call("terminal_review") { put("methodId",id) }
    suspend fun startTerminal(review: JsonObject) {
        require(review.text("digest") == opening?.digest)
        call("terminal_start", true) { put("review",review.text("id")) }
        refresh()
    }
    suspend fun write(input: String) {
        require(input.isNotEmpty() && input.encodeToByteArray().size <= 4096)
        call("terminal_write",true) { put("text",input) }
    }

    suspend fun browser(ticket: String, choice: String, opener: (String) -> Unit = {}) {
        require(choice in listOf("accept","decline","cancel"))
        suspend fun respond(action: String) = call("url",true) { put("ticket",ticket); put("choice",action) }
        if (choice == "accept") {
            val expected = view.value.obj("browser")
            require(expected.text("ticket") == ticket)
            val target = respond("open").text("url")
            try {
                val uri = URI(target)
                require(target == expected.text("url") && uri.scheme == "https" && uri.rawUserInfo == null &&
                    uri.rawAuthority == expected.text("host") && !uri.host.isNullOrBlank() && uri.rawFragment == null)
                opener(target)
            } catch (e: Exception) {
                withContext(NonCancellable) { try { respond("cancel") } catch (_: Exception) { } }
                throw AcpFailure("browser")
            }
        }
        respond(choice)
        refresh()
    }

    suspend fun openSession(): String {
        require(opening != null)
        val s = view.value
        if (s.field("state") == "unauthenticated" || s["blocked"] == JsonPrimitive(true) || s["busy"] == JsonPrimitive(true))
            throw AcpFailure("account_changed")
        val result = call("continue",true)
        if(result["mcp"]==JsonPrimitive(true)){awaitingMcp=true;return ""}
        if (opening.history) { require(result["directory"] == JsonPrimitive(true)); return "" }
        return result.text("session")
    }
}
