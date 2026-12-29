package ai.antigem.data.agent.acp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** A mapping only describes an inert scalar in this connection's inspector.
 * Nothing in the document, conversation or saved state grants consent. */
@Serializable internal data class AcpDisplayRule(
    val method:String, val field:String, val version:Int,
    val enabled:Boolean, val expires:Long, val last:String="",
) {
    init {
        require(method.matches(Regex("_[a-z][a-z0-9-]{0,30}/[a-z][a-z0-9_-]{0,38}")))
        require(field in setOf("percent","active") && version==1)
        require(last.isEmpty() || enabled && when(field){
            "active" -> last=="true" || last=="false"
            else -> last.matches(Regex("(100|[0-9]{1,2})%"))
        })
    }
    fun declaration()=buildJsonObject {
        put("method",method)
        put("field",field)
        put("version",version)
    }
}

@Serializable internal data class AcpCompatibility(
    val dialect:Int, val capabilities:List<String>, val flags:List<String>, val unknownFlags:Int,
    val ignored:Long, val rejected:Long, val opaque:Long, val unknownUpdates:Long,
    val unknownOptions:Int, val missing:Int, val unsupported:Long, val mappings:List<AcpDisplayRule>,
    val review:String="", val degraded:List<String> = emptyList(),
){
    init {
        require(dialect in 1..2 && capabilities.size<=32 && flags.size<=32 && degraded.size<=32)
        require((capabilities+flags+degraded).all { it.length<=96 && it.none(Char::isISOControl) })
        require(mappings.size<=8 && mappings.distinctBy{it.method}.size==mappings.size)
        require(mappings.isEmpty() || review.length in 1..128)
    }
}

// Apply the mandatory feature gate on the client too, including when an
// older host understands the profile but ignores the new requirements.
internal fun JsonObject.compatibilityIssues():JsonArray = buildJsonArray {
    val doc=obj("document")
    val layers=listOf("registry" to doc.obj("registry"),"template" to doc.obj("template"),
        "profile" to doc,"project" to doc.obj("presets").obj(field("project")),
        "session" to doc.obj("session"),"once" to obj("once"))
    for((name,layer) in layers){
        if(layer.list("requiredExtensions").isNotEmpty() || layer.obj("protocol").list("requiredExtensions").isNotEmpty())
            addJsonObject { put("field","$name.requiredExtensions");put("code","extension_required") }
        if(layer.field("transport") !in listOf("","stdio"))
            addJsonObject { put("field","$name.transport");put("code","transport_unsupported") }
    }
}
