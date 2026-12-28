package ai.antigem.data.agent.acp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal data class AcpInstallInputs(
    val manager: String = "", val runtime: String = "", val entry: String = "",
    val local: String = "", val digest: String = "",
)
internal enum class AcpInstallStep(val op: String) {
    ACQUIRE("acquire"), STAGE("stage"), ACTIVATE("activate"), ROLLBACK("rollback"),
    VERIFY("verify"), DISABLE("disable"), REMOVE("remove"), CANCEL("cancel")
}

/** An installer retains the connection that supplied its preview. The editor
 * cannot redirect an operation to the next selected workspace. */
internal class AcpInstallSession(
    private val bridge: AcpBridge, private val storage: AcpProfileStore, val draft: AcpDraft,
    private val observed: (JsonObject) -> Unit = {},
) {
    private suspend fun request(
        action: String, consent: Boolean = false, extra: JsonObjectBuilder.() -> Unit = {},
    ): JsonObject {
        if (draft.revision <= 0 || withContext(Dispatchers.IO) { storage.current(draft.id) } != draft) throw AcpFailure("stale")
        return bridge.request("install_$action") {
            put("trust",consent)
            putJsonObject("installation") {
                put("profile",draft.id)
                put("project",draft.project)
                extra()
            }
        }.jsonObject.also { if ("versions" in it) observed(it) }
    }

    suspend fun state() = request("state")
    suspend fun locate(program: String) = request("locate") { put("program",program) }
    suspend fun preview(options: AcpInstallInputs): JsonObject {
        val source = draft.document.obj("source")
        val kind = source.field("kind")
        require(kind in setOf("binary","npx","uvx") && kind == draft.document.field("runtime"))
        val published = source.field("sha256")
        val digest = options.digest.trim()
        require(digest.isEmpty() || published.isBlank() || published.equals(digest,true))
        return request("preview") {
            put("source",if (kind == "binary" && published.isEmpty()) source.putText("sha256",digest) else source)
            if (kind == "binary") put("local",options.local)
            else {
                put("manager",options.manager)
                put("runtime",options.runtime)
                put("entry",options.entry)
            }
        }
    }

    suspend fun perform(step: AcpInstallStep, version: JsonObject): JsonObject =
        request(step.op, consent = true) { put("build",version.text("build")) }

    fun select(version: JsonObject): JsonObject {
        require(version.text("profile") == draft.id && version.text("state") in setOf("staged","tested"))
        val source = version.obj("source")
        return draft.document.putText("program",version.text("program"))
            .putText("managed",version.text("build")).putValue("source",source)
            .putText("runtime",source.text("kind"))
    }
}

internal fun AcpDraft.updateFrom(listing: AcpListing): JsonObject? {
    val source = document.obj("source")
    if (source.field("key") != listing.key || listing.version == null ||
        !AcpCatalog.newer(listing.version,source.field("version"))) return null
    val route = listing.routes.singleOrNull { it.kind == source.field("kind") && it.target.orEmpty() == source.field("target") }
        ?: return null
    if (route.runtime == null) return null
    val next = AcpDocuments.fromCatalog(listing,route)
    // Show the new catalog vector and environment in the revision diff.
    // Never silently overwrite a personalized value.
    return document.putValue("source",next["source"]).putValue("managed",null)
        .putText("program","").putValue("args",next["args"]).putValue("environment",next["environment"])
}
