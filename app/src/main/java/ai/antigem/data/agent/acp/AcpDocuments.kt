package ai.antigem.data.agent.acp

import ai.antigem.build.StrictJson
import kotlinx.serialization.json.*

internal fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.list(key: String) = get(key) as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.putValue(key: String, value: JsonElement?) =
    JsonObject(if (value == null) this - key else this + (key to value))
internal fun JsonObject.putText(key: String, value: String) = putValue(key, JsonPrimitive(value))
internal fun JsonElement.pretty() = AcpDocuments.pretty.encodeToString(JsonElement.serializer(), this)

internal class AcpFieldError(val field: String, val reason: String = "invalid") : IllegalArgumentException()
internal data class AcpDelta(val path: String, val previous: String?, val next: String?, val requiresReview: Boolean)
internal data class AcpMerge(val result: JsonObject, val conflicts: List<String>)
internal data class AcpEnvImport(val data: Map<String, String>, val conflicts: Set<String>, val secrets: Set<String>)

/** The structured editor patches the original tree, never a lossy decode into
 * just the controls known by this version. Unknown keys stay inert. */
internal object AcpDocuments {
    const val MAX = 256 * 1024
    val pretty = Json { prettyPrint = true }
    val runtimeTypes = listOf("existing", "adapter", "binary", "npx", "uvx")
    val timeouts = linkedMapOf("startup" to 120, "initialize" to 120, "login" to 1800,
        "callback" to 1800, "firstOutput" to 600, "inactivity" to 7200, "total" to 86400,
        "reconnect" to 300, "cancel" to 60, "idle" to 86400)
    val policies = listOf("filesRead", "filesWrite", "terminal", "mcp", "questions", "children",
        "delegate", "persistentGrants", "diagnostics", "includeFileContent")
    val tokens = listOf("workspace.path", "workspace.name", "runtime.home", "host.os", "host.cpu",
        "path.separator", "file.separator", "agent.data", "account.alias", "var.name", "env.NAME", "input.name")
    private val envName = Regex("[A-Za-z_][A-Za-z_0-9]{0,127}")
    private val reference = Regex("[A-Za-z0-9][A-Za-z_0-9./-]{0,127}")
    private val credential = Regex("(?i)access[_-]?key|api[_-]?key|secret|token|password|passwd|private[_-]?key|credential|authorization|bearer|auth[_-]?key|cookie")
    private val secret = Regex("""(?i)bearer\s+\S+|(?:https?|wss?)://[^/\s]*@|(?:sk-|ghp_|xox[baprs]-)[A-Za-z0-9_-]{10,}|-----BEGIN .*PRIVATE KEY|(?:api[_-]?key|token|password|secret|authorization)\s*[=:]""")
    fun sensitive(key: String, value: String) = credential.containsMatchIn(key) || secret.containsMatchIn(value)

    fun raw(text: String, limit: Int = MAX): JsonObject {
        require(text.length <= limit && text.encodeToByteArray(throwOnInvalidSequence = true).size <= limit)
        try { StrictJson.parse(text, 24) } catch (e: IllegalArgumentException) {
            // A parser message can contain untrusted input. Only retain coordinates.
            throw AcpFieldError(Regex("line [0-9]+, column [0-9]+").find(e.message.orEmpty())?.value ?: "JSON")
        }
        return Json.parseToJsonElement(text).jsonObject
    }

    fun template(kind: String = "existing", name: String = "ACP"): JsonObject = buildJsonObject {
        require(kind in runtimeTypes)
        put("formatVersion", 1); put("enabled", false); put("label", name); put("runtime", kind)
        put("program", ""); put("cwd", "\${workspace.path}"); putJsonArray("args") {}
        putJsonObject("protocol") { put("preferred", 1); putJsonArray("allowed") { add(1) } }
    }

    /** Only the real local target may offer an additional pinned distribution. */
    fun newListingProfile(entry: AcpListing, route: AcpDistribution?, host: AcpHostFacts): JsonObject {
        val setup = entry.termuxSetup(host, route)
        val source = if (setup != null && route != null && route == entry.termuxArchive(host))
            entry.copy(routes = entry.routes + route) else entry
        val document = fromCatalog(source, route)
        return if (setup != null) termuxDefaults(document, setup) else document
    }

    fun fromCatalog(entry: AcpListing, route: AcpDistribution?): JsonObject {
        require(route == null || route in entry.routes && route.runtime != null)
        return template(route?.kind ?: "existing", entry.name.take(128))
            .putValue("source", buildJsonObject {
                put("key", entry.key)
                put("origin", entry.source.origin)
                put("preview", entry.source.preview)
                put("id", entry.id)
                entry.version?.let { put("version", it) }
                entry.adapter?.let { put("adapter", it) }
                entry.terms?.let { put("terms", it) }
                entry.license?.let { put("license", it) }
                entry.status?.let { put("status", it) }
                if (entry.authors.isNotEmpty()) put("publisher", entry.authors.joinToString())
                route?.let { d ->
                    put("kind", d.kind)
                    d.spec?.let { put("package", it) }
                    d.target?.let { put("target", it) }
                    d.archive?.let { put("archive", it) }
                    d.sha256?.let { put("sha256", it) }
                    d.command?.let { put("command", it) }
                }
            })
            .putValue("args", JsonArray(route?.args.orEmpty().map { JsonPrimitive(it.replace("$", "$$")) }))
            .putValue("environment", buildJsonObject {
                putJsonObject("set") {
                    route?.env?.forEach { (k, v) -> if (!sensitive(k, v)) put(k, v.replace("$", "$$")) }
                }
            })
    }

    /** Populate ordinary editable fields on a new profile. Keep the agent's home
     * private to its profile and do not import the user's shell environment. */
    fun termuxDefaults(doc: JsonObject, setup: AcpTermuxSetup): JsonObject {
        val environment = doc.obj("environment")
        val values = buildJsonObject {
            put("HOME", "\${agent.data}")
            put("PATH", "\${env.PREFIX}/bin:/system/bin")
            put("TMPDIR", "\${env.PREFIX}/tmp")
            put("SHELL", "\${env.PREFIX}/bin/bash")
            put("LANG", "en_US.UTF-8")
            put("TERM", "dumb")
            put("TERMUX_VERSION", "0.118.0")
            when (setup) {
                AcpTermuxSetup.GEMINI -> put("GEMINI_CLI_NO_RELAUNCH", "true")
                AcpTermuxSetup.QWEN -> put("QWEN_CODE_NO_RELAUNCH", "true")
                AcpTermuxSetup.DIRECT -> put("SSL_CERT_FILE", "\${env.PREFIX}/etc/tls/cert.pem")
                AcpTermuxSetup.CODEX -> put("CODEX_PATH", "\${env.PREFIX}/bin/codex")
                AcpTermuxSetup.GLIBC, AcpTermuxSetup.BUN, AcpTermuxSetup.NODE -> Unit
            }
        }
        return doc.putValue("environment", environment
            .putValue("inherit", buildJsonArray { add("PREFIX") })
            .putValue("set", JsonObject(values + environment.obj("set"))))
    }

    /** Reuse the same reviewed JSON as the downloadable pack. The template is
     * read only from the installed APK, never from the writable Termux copy. */
    fun preparedTermux(entry: AcpListing, host: AcpHostFacts, load: (String) -> String): JsonObject {
        val installed = entry.termuxCommand(host)
        val id = requireNotNull(installed ?: entry.preparedTermux(host))
        val doc = parse(load(id))
        require(doc.field("runtime") == "existing" && "managed" !in doc)
        val source = fromCatalog(entry, null).obj("source")
        // OpenCode is managed by pkg. Its version is independent of the registry.
        return doc.putValue("source", if (installed == null) source else source.putValue("version", null))
    }

    private fun elementString(value: JsonElement, key: String): String {
        if (value !is JsonPrimitive || !value.isString || value.content.length > 65536 ||
            '\u0000' in value.content || (value.content.any { it.isSurrogate() } && !Charsets.UTF_8.newEncoder().canEncode(value.content))) {
            throw AcpFieldError(key)
        }
        if (secret.containsMatchIn(value.content)) throw AcpFieldError(key, "sensitive")
        return value.content
    }

    // Ignore unknown structure for execution. Reject obvious credential material
    // before a raw document can enter private history or become a template.
    private fun checkTree(node: JsonElement, parent: String = "") {
        when (node) {
            is JsonObject -> node.forEach { (k, v) ->
                if (k.length > 2048 || k.any(Char::isISOControl) || secret.containsMatchIn(k)) throw AcpFieldError("key")
                if (parent != "secretRefs" && k != "secretRefs" && credential.containsMatchIn(k) &&
                    (v !is JsonPrimitive || v.isString)) throw AcpFieldError("credential", "sensitive")
                checkTree(v, k)
            }
            is JsonArray -> node.forEach { checkTree(it, parent) }
            is JsonPrimitive -> if (node.isString) elementString(node, parent)
        }
    }

    fun validateLayer(doc: JsonObject) {
        for(source in listOf(doc,doc.obj("protocol")))source["requiredExtensions"]?.let { value ->
            require(value.jsonArray.size<=32)
            value.jsonArray.forEach { require(Regex("[A-Za-z0-9_][A-Za-z0-9_./-]{0,126}").matches(elementString(it,"requiredExtensions"))) }
        }
        doc["transport"]?.let{require(reference.matches(elementString(it,"transport")))}
        listOf("program","cwd","runtime","configFile","model").forEach { k -> doc[k]?.let { elementString(it, k) } }
        doc["runtime"]?.let { require(it.jsonPrimitive.content in runtimeTypes) }
        doc["literal"]?.let { require(!it.jsonPrimitive.isString && it.jsonPrimitive.booleanOrNull != null) }
        listOf("args", "prependArgs", "appendArgs", "roots").forEach { key ->
            doc[key]?.jsonArray?.let { values ->
                require(values.size <= 256)
                values.forEachIndexed { i, v ->
                    val s = elementString(v, "$key.$i")
                    if (s.startsWith('-') && credential.containsMatchIn(s.substringBefore('='))) throw AcpFieldError("$key.$i", "sensitive")
                }
            }
        }
        doc["replaceArgs"]?.jsonObject?.forEach { (i, v) ->
            require(i.toInt() in 0..255)
            val s = elementString(v, "replaceArgs")
            if (s.startsWith('-') && credential.containsMatchIn(s.substringBefore('='))) throw AcpFieldError("replaceArgs", "sensitive")
        }
        doc["variables"]?.jsonObject?.forEach { (k, v) ->
            require(envName.matches(k))
            elementString(v, "variables.$k")
        }
        doc["environment"]?.jsonObject?.let { env ->
            val keys = mutableSetOf<String>()
            fun add(k: String) {
                if (!envName.matches(k) || !keys.add(k)) throw AcpFieldError("environment.$k")
            }
            listOf("inherit", "unset").forEach { mode -> env[mode]?.jsonArray?.forEach {
                val k = elementString(it, mode)
                add(k)
                if (mode == "inherit" && credential.containsMatchIn(k)) throw AcpFieldError("inherit", "sensitive")
            } }
            listOf("set", "secretRefs").forEach { mode -> env[mode]?.jsonObject?.forEach { (k, v) ->
                add(k)
                val value = elementString(v, "environment.$k")
                if (mode == "secretRefs") require(reference.matches(value))
            } }
            env["paths"]?.jsonObject?.forEach { (k, v) -> add(k); v.jsonArray.forEach { elementString(it, "paths.$k") } }
            require(keys.size <= 256)
        }
        doc["policies"]?.jsonObject?.forEach { (k, v) ->
            require(envName.matches(k) && !v.jsonPrimitive.isString && v.jsonPrimitive.booleanOrNull != null)
        }
        doc["timeouts"]?.jsonObject?.forEach { (k, v) ->
            require(!v.jsonPrimitive.isString && v.jsonPrimitive.int in 1..requireNotNull(timeouts[k]))
        }
        doc["protocol"]?.jsonObject?.let { p ->
            val choices = p.getValue("allowed").jsonArray.map { require(!it.jsonPrimitive.isString); it.jsonPrimitive.int }
            require(choices.size in 1..2 && choices.distinct() == choices && choices.all { it in 1..2 })
            require(!p.getValue("preferred").jsonPrimitive.isString && p.getValue("preferred").jsonPrimitive.int in choices)
        }
        doc["systemPrompt"]?.jsonObject?.let { system ->
            require(system.field("mode") in listOf("append","override"))
            val blocks = system.getValue("blocks").jsonArray
            require(blocks.size in 1..32)
            blocks.forEach { require(elementString(it,"systemPrompt").isNotBlank()) }
        }
        doc["context"]?.jsonArray?.let { blocks ->
            require(blocks.size <= 16)
            blocks.forEach { value ->
                val block = value.jsonObject
                require(elementString(block.getValue("name"),"context").isNotBlank())
                require(elementString(block.getValue("text"),"context").isNotBlank())
            }
        }
        val options = mutableSetOf<String>()
        doc["options"]?.jsonArray?.forEach { row ->
            val item = row.jsonObject
            val id = elementString(item.getValue("configId"), "options")
            require(id.isNotBlank() && options.add(id) && !credential.containsMatchIn(id))
            require(("choice" in item) xor ("value" in item))
            item["choice"]?.let { require(elementString(it, id).isNotEmpty()) }
            listOf("value", "required").forEach { k -> item[k]?.let { require(!it.jsonPrimitive.isString && it.jsonPrimitive.booleanOrNull != null) } }
        }
    }

    fun parse(text: String): JsonObject {
        val doc = raw(text)
        require(doc["formatVersion"] == JsonPrimitive(1))
        require(elementString(doc.getValue("label"), "label").let { it.isNotBlank() && it.length <= 128 && it.none(Char::isISOControl) })
        doc["account"]?.let { require(reference.matches(elementString(it, "account"))) }
        checkTree(doc)
        validateLayer(doc)
        listOf("template", "registry", "session").forEach { key -> doc[key]?.let { validateLayer(it.jsonObject) } }
        doc["presets"]?.jsonObject?.let { entries ->
            require(entries.size <= 64)
            entries.forEach { (key, layer) -> require(key.isNotBlank()); validateLayer(layer.jsonObject) }
        }
        return doc.putValue("enabled", JsonPrimitive(false))
    }

    fun oneUse(text: String): JsonObject = raw(text.ifBlank { "{}" }, 64 * 1024).also {
        checkTree(it)
        validateLayer(it)
    }

    fun inputs(text: String): JsonObject = raw(text.ifBlank { "{}" }, 64 * 1024).also { doc ->
        checkTree(doc)
        doc.forEach { (k, v) -> require(envName.matches(k)); elementString(v, "inputs.$k") }
    }

    fun import(text: String, commandMap: Boolean): JsonObject {
        if (!commandMap) return parse(text)
        val source = raw(text)
        require(source.keys.all { it in setOf("name", "command", "args", "env", "cwd") })
        val command = elementString(source.getValue("command"), "command")
        // A path can contain spaces. A command line in a single field is
        // never split, evaluated or converted to an interpreter invocation.
        require(command.isNotBlank() && !Regex("""[\r\n|;&`]|\s+-\S""").containsMatchIn(command))
        var doc = template(name = source.field("name").ifBlank { "ACP" }).putText("program", command)
            .putValue("literal", JsonPrimitive(true)).putValue("cwd", source["cwd"])
        source["args"]?.let { doc = doc.putValue("args", it) }
        source["env"]?.let { doc = doc.putValue("environment", buildJsonObject { put("set", it) }) }
        return parse(doc.toString())
    }

    /** Portable output has no direct machine paths, grants, account, labels,
     * selected host env, custom data or literal positional values. */
    fun portable(document: JsonObject): JsonObject {
        val d = parse(document.toString())
        val args = d.list("args").mapIndexed { index, v ->
            val a = v.jsonPrimitive.content
            JsonPrimitive(if (a.isEmpty() || a.matches(Regex("--?[A-Za-z0-9_-]{1,40}"))) a else "\${input.arg$index}")
        }
        return template(d.field("runtime").ifBlank { "existing" })
            .putText("program", "\${input.program}")
            .putValue("protocol", d["protocol"])
            .putValue("requiredExtensions",d["requiredExtensions"])
            .putValue("transport",d["transport"])
            .putValue("args", JsonArray(args))
            .putValue("timeouts", d["timeouts"])
            .putValue("variables", buildJsonObject {
                d.obj("variables").keys.forEach { k -> put(k, "\${input.$k}") }
            })
            .putValue("environment", buildJsonObject {
                putJsonObject("set") { d.obj("environment").obj("set").keys.forEach { k -> put(k, "\${input.$k}") } }
                putJsonObject("secretRefs") { d.obj("environment").obj("secretRefs").keys.forEachIndexed { i, k -> put(k, "slot-$i") } }
            })
    }

    fun dotenv(text: String, existing: Set<String>): AcpEnvImport {
        require(text.length <= 65536)
        val data = linkedMapOf<String,String>()
        val secrets = linkedSetOf<String>()
        val seen = mutableSetOf<String>()
        text.lineSequence().forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) return@forEachIndexed
            fun bad(): Nothing = throw AcpFieldError((i + 1).toString())
            val k = line.substringBefore("=").trim()
            if ('=' !in line || !envName.matches(k) || !seen.add(k)) bad()
            val rhs = line.substringAfter('=').trim()
            val quote = rhs.firstOrNull()?.takeIf { it == '"' || it == '\'' }
            val value = if (quote != null) {
                val end = rhs.indexOf(quote, 1)
                if (end < 0 || !rhs.substring(end + 1).trim().let { it.isEmpty() || it.startsWith("#") }) bad()
                rhs.substring(1, end)
            } else rhs.substringBefore(" #").trimEnd()
            if ('\u0000' in value || '`' in value || '$' in value || (quote == null && ('"' in value || '\'' in value))) bad()
            if (sensitive(k, value)) secrets.add(k) else data[k] = value
        }
        require(seen.size <= 256)
        return AcpEnvImport(data, existing.intersect(seen), secrets)
    }

    fun changes(old: JsonObject, new: JsonObject): List<AcpDelta> {
        val changes = mutableListOf<AcpDelta>()
        fun visit(path: String, a: JsonElement?, b: JsonElement?) {
            if (a == b) return
            if ((a == null || a is JsonObject) && (b == null || b is JsonObject)) {
                val l = a
                val r = b
                (l?.keys.orEmpty() + r?.keys.orEmpty()).sorted().forEach { k ->
                    visit(if (path.isEmpty()) k else "$path.$k", l?.get(k), r?.get(k))
                }
            } else {
                fun show(v: JsonElement?) = v?.let {
                    if (path in setOf("runtime", "program", "cwd", "label", "model", "args", "roots", "configFile") ||
                        path.startsWith("protocol.") || path.startsWith("timeouts.") || path.startsWith("policies.")) it.toString().take(2048)
                    else "•••"
                }
                changes += AcpDelta(path, show(a), show(b), path !in setOf("label", "notes", "favorite"))
            }
        }
        visit("", old, new)
        return changes
    }

    /** Arrays are ordered values. Simultaneous edits require a deliberate
     * selection instead of changing argument indices on another writer. */
    fun merge(base: JsonObject, edited: JsonObject, latest: JsonObject, mine: Set<String> = emptySet()): AcpMerge {
        val conflicts = mutableListOf<String>()
        fun combine(path: String, b: JsonElement?, e: JsonElement?, l: JsonElement?): JsonElement? = when {
            b == e -> l
            b == l || e == l -> e
            (b == null || b is JsonObject) && e is JsonObject && l is JsonObject -> buildJsonObject {
                val prior = b
                (prior?.keys.orEmpty() + e.keys + l.keys).sorted().forEach { k ->
                    val key = k.replace("~", "~0").replace("/", "~1")
                    combine("$path/$key", prior?.get(k), e[k], l[k])?.let { put(k, it) }
                }
            }
            else -> {
                conflicts.add(path)
                if (path in mine) e else l
            }
        }
        return AcpMerge(requireNotNull(combine("", base, edited, latest)).jsonObject, conflicts)
    }
}
