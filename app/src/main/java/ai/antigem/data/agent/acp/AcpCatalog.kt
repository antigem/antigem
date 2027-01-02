package ai.antigem.data.agent.acp

import ai.antigem.build.StrictJson
import java.security.MessageDigest
import java.util.Locale

internal fun ByteArray.acpHash(): String = MessageDigest.getInstance("SHA-256").digest(this).toHexString()

internal const val ACP_PUBLIC = "https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json"
internal const val ACP_SEED_HASH = "c90e924e265a25f65bfe0ca8585973fee223d91ffc8cea5598e6a6d00a3a7563"
internal const val ACP_INDEX_LIMIT = 8 * 1024 * 1024
internal const val ACP_DIRECTORY = "https://agentclientprotocol.com/get-started/agents"
internal const val ACP_MANUAL = "manual"

internal data class AcpSource(val origin: String, val preview: Boolean = false) {
    val key = (if (preview) "preview:" else "stable:") + origin
    val disk = key.encodeToByteArray().acpHash()
}

internal data class AcpDistribution(
    val kind: String,
    val target: String? = null,
    val archive: String? = null,
    val sha256: String? = null,
    val command: String? = null,
    val spec: String? = null,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
) {
    val runtime get() = when (kind) {
        "npx" -> "Node.js"
        "uvx" -> "uv / Python"
        "binary" -> when (target) {
            "termux-bun" -> "Bun"
            "termux-node" -> "Node.js"
            else -> "binary"
        }
        else -> null
    }
}

internal enum class AcpMatch { CHECK_INSTALL, NO_DIGEST, RUNTIME, UNKNOWN_HOST, WRONG_HOST, UNSUPPORTED, MANUAL }

internal data class AcpHostFacts(
    val os: String, val arch: String, val libc: String? = null,
    val runtimes: Set<String> = emptySet(),
) {
    val target: String? get() {
        if (arch !in setOf("x86_64", "aarch64")) return null
        return when (os) {
            "darwin", "windows" -> "$os-$arch"
            "linux" -> when (libc) {
                "musl" -> "linux-$arch-musl"
                "glibc" -> "linux-$arch"
                else -> null
            }
            else -> null
        }
    }

    fun match(d: AcpDistribution): AcpMatch = when (d.kind) {
        "npx", "uvx" -> if (d.kind in runtimes) AcpMatch.CHECK_INSTALL else AcpMatch.RUNTIME
        "binary" -> when {
            os == "android" || os == "termux" -> AcpMatch.WRONG_HOST
            target == null -> AcpMatch.UNKNOWN_HOST
            d.target != target -> AcpMatch.WRONG_HOST
            d.sha256 == null -> AcpMatch.NO_DIGEST
            else -> AcpMatch.CHECK_INSTALL
        }
        else -> AcpMatch.UNSUPPORTED
    }

    companion object {
        fun forTarget(target: String?): AcpHostFacts? {
            if (target.isNullOrEmpty()) return null
            val pieces = target.split('-')
            if (pieces.size !in 2..3) return null
            val libc = if (pieces.first() == "linux") pieces.getOrNull(2) ?: "glibc" else null
            return AcpHostFacts(pieces.first(), pieces[1], libc).takeIf { it.target == target }
        }

        fun local(): AcpHostFacts {
            val vm = System.getProperty("java.vm.name").orEmpty()
            val os = System.getProperty("os.name").orEmpty().lowercase()
            val cpu = System.getProperty("os.arch").orEmpty().lowercase()
            return AcpHostFacts(when {
                vm == "Dalvik" -> "android"
                os.contains("mac") || os == "darwin" -> "darwin"
                os.startsWith("windows") -> "windows"
                else -> os
            }, when (cpu) {
                "amd64" -> "x86_64"
                "arm64" -> "aarch64"
                else -> cpu
            })
        }
    }
}

/** Discovery facts have no ability to start processes, read files, or select a native backend. */
internal data class AcpListing(
    val source: AcpSource,
    val id: String,
    val name: String,
    val version: String? = null,
    val description: String? = null,
    val authors: List<String> = emptyList(),
    val license: String? = null,
    val terms: String? = null,
    val repository: String? = null,
    val website: String? = null,
    val icon: String? = null,
    val routes: List<AcpDistribution> = emptyList(),
    val aliases: List<String> = emptyList(),
    val adapter: String? = null,
    val features: List<String> = emptyList(),
    val status: String? = null,
) {
    val key = source.disk + "/" + id
    private val words = (listOfNotNull(id, name, adapter, license, description) + authors + aliases + features +
        routes.mapNotNull { it.spec } + routes.map { it.kind }).joinToString(" ").lowercase(Locale.ROOT)

    fun score(q: String): Int = when {
        q.isEmpty() -> 3
        id.equals(q, true) -> 0
        name.equals(q, true) || aliases.any { it.equals(q, true) } -> 1
        name.startsWith(q, true) || id.startsWith(q, true) -> 2
        q in words -> 3
        else -> -1
    }

    fun match(host: AcpHostFacts): AcpMatch {
        if (host.os == "termux") {
            if (termuxCommand(host) != null || preparedTermux(host) != null) return AcpMatch.MANUAL
            if (termuxArchive(host) != null || routes.any { termuxSetup(host, it) != null }) return AcpMatch.CHECK_INSTALL
            if (termuxRestriction(host) != null) return AcpMatch.UNSUPPORTED
        }
        return routes.minOfOrNull { host.match(it) } ?: AcpMatch.MANUAL
    }
}

/** A device preset applies to a particular bundled release and exact launch vector.
 * Custom sources, changed payloads and catalog platform filters do not inherit one. */
internal enum class AcpTermuxSetup { GEMINI, QWEN, NODE, GLIBC, CODEX, BUN, DIRECT }

internal fun AcpListing.termuxSeed(host: AcpHostFacts): AcpListing? {
    if (source != AcpSource(ACP_PUBLIC) || host.os != "termux" || host.arch != "aarch64" ||
        !status.isNullOrEmpty() && status != "active") return null
    return AcpCatalog.seed.agents.firstOrNull { it.id == id && it.version == version && it.routes == routes }
}

internal enum class TermuxRestriction { PLATFORM, PYTHON, CLIENT }

internal fun AcpListing.termuxRestriction(host: AcpHostFacts): TermuxRestriction? {
    termuxSeed(host) ?: return null
    return when (id) {
        "fast-agent", "minion-code" -> TermuxRestriction.PYTHON
        "github-copilot-cli", "dimcode", "cortex-code", "junie" -> TermuxRestriction.PLATFORM
        "kilo", "poolside" -> TermuxRestriction.CLIENT
        else -> null
    }
}

internal fun AcpListing.termuxCommand(host: AcpHostFacts): String? {
    termuxSeed(host) ?: return null
    // opencode-v2 is a legacy registry ID, not a request to change the wire dialect.
    return when (id) {
        "opencode", "opencode-v2" -> "opencode"
        else -> null
    }
}

/** Shortlist setup methods, not sign-in or readiness. The full catalog stays
 * available for the legacy ID, manual directory, custom sources and updates. */
internal fun AcpListing.hasTermuxSetup(host: AcpHostFacts): Boolean {
    // A prepared Kilo profile has opened sessions, but fresh starts also failed.
    if (id == "kilo") return false
    if (preparedTermux(host) != null) return true
    termuxSeed(host) ?: return false
    if (id == "opencode-v2") return false
    if (termuxCommand(host) != null) return true
    val route = suggestedRoute(host) ?: return false
    return termuxSetup(host, route) != null || (route.kind == "npx" &&
        id in setOf("claude-acp", "pi-acp", "glm-acp-agent", "codebuddy-code", "deepagents"))
}

/** Existing-program layouts prepared by scripts/acp/termux. These have
 * additional prerequisites and are never acquired by the managed store. */
internal fun AcpListing.preparedTermux(host: AcpHostFacts): String? {
    // Directory pages have no executable contract. These two optional, locally
    // prepared programs use their own signed APK templates and version pins.
    if (source == AcpSource(ACP_DIRECTORY) && host.os == "termux" && host.arch == "aarch64" &&
        this in AcpCatalog.directory.agents) {
        return when (website) {
            "https://commandcode.ai/docs/acp" -> "command-code"
            "https://docs.docker.com/ai/docker-agent/features/acp/" -> "docker-agent"
            else -> null
        }
    }
    val seed = termuxSeed(host) ?: return null
    val release = when (id) {
        "auggie" -> "1.3.1"
        "muse-code" -> "1.5.5"
        "kilo" -> "7.8.32"
        "crow-cli" -> "0.1.56"
        "cursor" -> "2026.12.23"
        "devin" -> "3000.18.13"
        "dirac" -> "0.6.9"
        "nova" -> "1.1.71"
        "goose" -> "1.64.0"
        "grok-build" -> "1.0.122"
        "qoder" -> "1.2.6"
        "harn" -> "0.10.205"
        "kimchi" -> "1.70.1"
        "kimi" -> "1.52.0"
        "kiro" -> "3.14.0"
        "mistral-vibe" -> "3.2.8"
        "sigit" -> "1.7.13"
        else -> return null
    }
    if (version != release) return null
    val npm = id in setOf("grok-build", "qoder", "dirac", "nova", "auggie")
    return id.takeIf {
        routes.any { route -> route in seed.routes && (if (npm) route.kind == "npx" else route.target == "linux-aarch64") }
    }
}

// Keep the tested packages separate from the catalog's cross-platform launcher.
internal fun AcpListing.termuxArchive(host: AcpHostFacts): AcpDistribution? {
    val seed = termuxSeed(host) ?: return null
    if (id == "stakpak" && version == "0.3.88") {
        val binary = routes.singleOrNull { it.target == "linux-aarch64" && it in seed.routes } ?: return null
        // Published by the release API for this tag, absent in the catalog.
        return binary.copy(sha256 = "8312b611b5a635ea7411555f082b0fb3b6d644f99007d2c6a1f30fc6c13e725d")
    }
    val launcher = routes.singleOrNull { it.kind == "npx" } ?: return null
    if (launcher !in seed.routes) return null
    return when (launcher.spec) {
        "@ibm/bob@2.2.0" -> AcpDistribution(
            kind = "binary", target = "termux-node",
            archive = "https://registry.npmjs.org/@ibm/bob/-/bob-2.2.0.tgz",
            sha256 = "b56573d7b4eda940d32ddc066c0fbf24825eb04e211193cf2c2be9d54f40e60e",
            command = "./package/dist/bob.js", args = launcher.args, env = launcher.env
        )
        "@google/gemini-cli@0.74.1" -> AcpDistribution(
            kind = "binary", target = "termux-node",
            archive = "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.74.1.tgz",
            sha256 = "12d15ca4ec5e94022ef7a82ea18328beb3c785d3cdb5fc1c42504f84bf2ae412",
            command = "./package/bundle/gemini.js", args = launcher.args, env = launcher.env
        )
        "@qwen-code/qwen-code@0.33.1" -> AcpDistribution(
            kind = "binary", target = "termux-node",
            archive = "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.33.1.tgz",
            sha256 = "9aafa5a72267e8006c3934b85ecbddeb7094388029dfa89f13b9b6737e92c96f",
            command = "./package/cli-entry.js", args = launcher.args, env = launcher.env
        )
        "droid@1.42.0" -> AcpDistribution(
            kind = "binary", target = "linux-aarch64",
            archive = "https://registry.npmjs.org/@factory/cli-linux-arm64/-/cli-linux-arm64-1.42.0.tgz",
            sha256 = "7eff0dead35dbe27f01e64f40f83ae2b2fa911c8b22cc1b522c774737e5f3cec",
            command = "./package/bin/droid", args = launcher.args, env = launcher.env
        )
        "cline@3.0.77" -> AcpDistribution(
            kind = "binary", target = "linux-aarch64",
            archive = "https://registry.npmjs.org/@cline/cli-linux-arm64/-/cli-linux-arm64-3.0.77.tgz",
            sha256 = "70e6827997453dcf71dcdc4c6e6ca2f60fc486ef41d5046a1b8f5e41f96ec604",
            command = "./package/bin/cline", args = launcher.args, env = launcher.env
        )
        "@agentclientprotocol/codex-acp@2.18.0" -> AcpDistribution(
            kind = "binary", target = "termux-bun",
            archive = "https://registry.npmjs.org/@agentclientprotocol/codex-acp/-/codex-acp-2.18.0.tgz",
            sha256 = "f48fb195c509ddff3e9f881470bb96398f9decf449a87cb02f92567110aceb13",
            command = "./package/dist/index.js", args = launcher.args, env = launcher.env
        )
        "@minimax-ai/code-acp@0.9.2" -> AcpDistribution(
            kind = "binary", target = "termux-bun",
            archive = "https://registry.npmjs.org/@minimax-ai/code/-/code-0.9.2.tgz",
            sha256 = "b24d7dfbda32233cd0f0a65be82bd5ae1ed42bceb8e61832c817f441934dbd37",
            command = "./package/cli.js", args = launcher.args, env = launcher.env
        )
        "@moonshot-ai/kimi-code@2.11.1" -> AcpDistribution(
            kind = "binary", target = "termux-bun",
            archive = "https://registry.npmjs.org/@moonshot-ai/kimi-code/-/kimi-code-2.11.1.tgz",
            sha256 = "7ca2bb7e694a01565705215dbc473837dd879780d4d78899f2d61f5e59045465",
            command = "./package/dist/main.mjs", args = launcher.args, env = launcher.env
        )
        else -> null
    }
}

internal fun AcpListing.termuxSetup(host: AcpHostFacts, route: AcpDistribution?): AcpTermuxSetup? {
    if (route == null) return null
    val seed = termuxSeed(host) ?: return null
    if (route == termuxArchive(host)) return when (id) {
        "stakpak" -> AcpTermuxSetup.DIRECT
        "bob" -> AcpTermuxSetup.NODE
        "gemini" -> AcpTermuxSetup.GEMINI
        "qwen-code" -> AcpTermuxSetup.QWEN
        "codex-acp" -> AcpTermuxSetup.CODEX
        "kimi-code", "minimax-code" -> AcpTermuxSetup.BUN
        "cline", "factory-droid" -> AcpTermuxSetup.GLIBC
        else -> null
    }
    if (route !in routes || route !in seed.routes || route.kind != "binary" || route.target != "linux-aarch64") return null
    val pinned = when (id) {
        "antigravity-acp" -> "1.6.2"
        "amp-acp" -> "0.14.0"
        "autohand" -> "0.9.16"
        "gitlab-duo" -> "10.11.0"
        else -> return null
    }
    return AcpTermuxSetup.GLIBC.takeIf { version == pinned }
}

/** Only suggest a package for the actual host. A platform filter is never a launch target. */
internal fun AcpListing.suggestedRoute(host: AcpHostFacts): AcpDistribution? {
    if (!status.isNullOrEmpty() && status != "active") return null
    if (termuxCommand(host) != null || preparedTermux(host) != null || termuxRestriction(host) != null) return null
    termuxArchive(host)?.let { return it }
    routes.firstOrNull { termuxSetup(host, it) != null }?.let { return it }
    return routes.filter { route ->
        when (host.match(route)) {
            AcpMatch.CHECK_INSTALL, AcpMatch.NO_DIGEST -> true
            AcpMatch.RUNTIME -> route.kind == "npx" || (route.kind == "uvx" && host.os !in setOf("android", "termux"))
            else -> false
        }
    }.minByOrNull { host.match(it) }
}

internal data class AcpIndex(
    val source: AcpSource, val format: String, val digest: String, val checked: Long,
    val agents: List<AcpListing>, val quarantine: List<String> = emptyList(),
    val removed: List<String> = emptyList(), val changed: List<String> = emptyList(),
)

internal enum class AcpSubset { ALL, READY, INSTALLED, SETUP, ELSEWHERE, SAVED, UPDATES, DIRECTORY, RECENT }
internal data class AcpObservation(
    val installed: String? = null, val ready: Boolean = false, val tested: Boolean = false,
    val account: String? = null, val project: String? = null, val protocol: Int? = null,
)
internal data class AcpFilters(
    val subset: AcpSubset = AcpSubset.ALL, val query: String = "", val origin: String? = null,
    val target: String? = null, val runtime: String? = null, val license: String? = null,
    val preview: Boolean? = null, val feature: String? = null, val tested: Boolean? = null,
) {
    // A blank filter requests unknown metadata. A null filter allows all values.
    fun search(
        catalogs: List<AcpIndex>, host: AcpHostFacts, saved: Set<String> = emptySet(),
        recent: List<String> = emptyList(), observations: Map<String, AcpObservation> = emptyMap(),
    ): List<AcpListing> {
        val q = query.trim().lowercase(Locale.ROOT)
        val byKey = recent.withIndex().associate { it.value to it.index }
        return catalogs.asSequence().filter { (origin == null || it.source.origin == origin) &&
            (preview == null || it.source.preview == preview) }.flatMap { it.agents.asSequence() }
            .filter { a ->
                val known = observations[a.key]
                (license == null || license == a.license.orEmpty()) &&
                    (tested == null || tested == (known?.tested == true)) &&
                    (runtime == null || if (runtime.isEmpty()) a.routes.none { it.runtime != null }
                        else a.routes.any { it.runtime == runtime }) &&
                    (target == null || if (target.isEmpty()) a.routes.none { it.target != null }
                        else a.routes.any { it.target == target }) &&
                    (feature == null || if (feature.isEmpty()) a.features.isEmpty() else feature in a.features) &&
                    when (subset) {
                        AcpSubset.ALL -> true
                        AcpSubset.READY -> known?.ready == true
                        AcpSubset.INSTALLED -> known?.installed != null
                        AcpSubset.SETUP -> known?.ready != true && a.match(host) != AcpMatch.WRONG_HOST
                        AcpSubset.ELSEWHERE -> known?.ready != true && a.match(host) == AcpMatch.WRONG_HOST
                        AcpSubset.SAVED -> a.key in saved
                        AcpSubset.UPDATES -> known?.installed != null && a.version != null &&
                            AcpCatalog.newer(a.version, known.installed)
                        AcpSubset.DIRECTORY -> a.source.origin == ACP_DIRECTORY
                        AcpSubset.RECENT -> a.key in byKey
                    }
            }
            .mapNotNull { a -> a.score(q).takeIf { it >= 0 }?.let { it to a } }
            .sortedWith(compareBy({ it.first }, { if (subset == AcpSubset.RECENT) byKey[it.second.key] else 0 },
                { it.second.name.lowercase() }, { it.second.id }, { it.second.key }))
            .map { it.second }.toList()
    }
}

internal object AcpCatalog {
    private val idPattern = Regex("""[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}""")
    private val numeric = "(0|[1-9][0-9]{0,8})"
    private val release = Regex("""$numeric\.$numeric\.$numeric(?:-preview\.([1-9][0-9]{0,8}))?""")
    private val digest = Regex("[a-fA-F0-9]{64}")
    private val envName = Regex("[A-Za-z_][A-Za-z_0-9]{0,127}")
    private val badText = Regex("""[\p{Cc}\u202a-\u202e\u2066-\u2069]""")
    private val adapters = mapOf("codex-acp" to "Codex CLI", "claude-acp" to "Claude Agent SDK",
        "amp-acp" to "Amp", "pi-acp" to "Pi")
    private val names = mapOf("antigravity-acp" to listOf("AGY", "Antigravity"),
        "opencode-v2" to listOf("OpenCode", "legacy"), "kimi" to listOf("Kimi CLI", "legacy"))

    fun newer(a: String, b: String): Boolean {
        fun parts(s: String) = release.matchEntire(s)?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: Int.MAX_VALUE }
        val x = parts(a) ?: return false
        val y = parts(b) ?: return false
        val i = x.indices.firstOrNull { x[it] != y[it] } ?: return false
        return x[i] > y[i]
    }

    fun manual(id: String, name: String, url: String?): AcpListing {
        require(idPattern.matches(id))
        return AcpListing(AcpSource(ACP_MANUAL), id, name.clean(128), website = url?.let { catalogUrl(it) })
    }

    private fun Any?.clean(max: Int = 2048, empty: Boolean = false): String {
        require(this is String && (empty || isNotBlank()) && length <= max && !badText.containsMatchIn(this))
        if (any { it.isSurrogate() }) require(Charsets.UTF_8.newEncoder().canEncode(this))
        return this
    }

    private fun Any?.fields(): Map<*, *> = this as? Map<*, *> ?: throw IllegalArgumentException()
    private fun Any?.strings(max: Int = 128, empty: Boolean = false): List<String> {
        if (this == null) return emptyList()
        require(this is List<*> && size <= max)
        return map { it.clean(empty = empty) }
    }

    private fun distributions(raw: Any?): List<AcpDistribution> = buildList {
        val all = raw.fields()
        require(all.size in 1..32)
        for ((key, value) in all) {
            val kind = key.clean(64)
            require(idPattern.matches(kind))
            if (kind !in setOf("npx", "uvx", "binary")) {
                add(AcpDistribution(kind))
                continue
            }
            val platforms = if (kind == "binary") value.fields() else mapOf(null to value)
            require(platforms.size in 1..128)
            for ((platform, route) in platforms) {
                val details = route.fields()
                val args = details["args"].strings(empty = true)
                val vars = details["env"]?.fields().orEmpty()
                require(vars.size <= 128)
                val env = vars.entries.associate { (k, v) ->
                    require(k is String && envName.matches(k))
                    k to v.clean(empty = true)
                }
                if (kind == "binary") {
                    val target = platform.clean(80)
                    require(idPattern.matches(target))
                    val hash = details["sha256"]?.clean(64)?.lowercase()
                    require(hash == null || digest.matches(hash))
                    val cmd = details["cmd"].clean(512)
                    val path = cmd.replace('\\', '/')
                    require(!path.startsWith("/") && ':' !in path && ".." !in path.split('/'))
                    add(AcpDistribution(kind, target, catalogUrl(details["archive"].clean(), fetch = true),
                        hash, cmd, args = args, env = env))
                } else {
                    val spec = details["package"].clean(512)
                    require(!spec.startsWith("-") && !spec.contains("://") && spec.none { it.isWhitespace() })
                    add(AcpDistribution(kind, spec = spec, args = args, env = env))
                }
            }
        }
    }

    private fun entry(source: AcpSource, m: Map<*, *>): AcpListing {
        val id = m["id"].clean(128)
        require(idPattern.matches(id))
        val version = m["version"].clean(64)
        require(release.matches(version) && (source.preview || '-' !in version))
        val official = source.origin == ACP_PUBLIC
        val terms = m["license_url"]?.let { catalogUrl(it.clean()) }
        require(terms != null || id == "dimcode")
        val authors = m["authors"].strings(64)
        require(authors.isNotEmpty())
        // An invalid optional icon must never make a usable entry disappear.
        val icon = (m["icon"] as? String)?.let { runCatching { catalogUrl(it.clean(), fetch = true) }.getOrNull() }
        return AcpListing(source, id, m["name"].clean(160), version, m["description"].clean(4096), authors,
            m["license"].clean(160), terms, m["repository"]?.let { catalogUrl(it.clean()) },
            m["website"]?.let { catalogUrl(it.clean()) }, icon, distributions(m["distribution"]),
            m["aliases"].strings(32) + if (official) names[id].orEmpty() else emptyList(),
            m["adapter"]?.clean(160) ?: if (official) adapters[id] else null,
            m["features"].strings(64), m["status"]?.clean(64))
    }

    fun decode(source: AcpSource, bytes: ByteArray, checked: Long): AcpIndex {
        require(bytes.size in 1..ACP_INDEX_LIMIT && source.origin !in setOf(ACP_MANUAL, ACP_DIRECTORY))
        val data = try { bytes.decodeToString(throwOnInvalidSequence = true) }
        catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("Invalid UTF-8") }
        val raw = StrictJson.parse(data, 24).fields()
        val format = raw["version"].clean(64)
        require(release.matches(format) && format.startsWith("1.") && '-' !in format)
        require(raw.keys.none { it in setOf("signature", "signatures", "signed", "preview") })
        val rows = raw["agents"]
        require(rows is List<*> && rows.size in 1..20_000)
        val seen = hashSetOf<String>()
        val agents = ArrayList<AcpListing>(rows.size)
        val errors = mutableListOf<String>()
        rows.forEachIndexed { i, rawRow ->
            val row = rawRow as? Map<*, *>
            val id = row?.get("id") as? String
            if (id != null) require(seen.add(id))
            try {
                agents.add(entry(source, row.fields()))
            } catch (_: IllegalArgumentException) {
                errors.add("#" + (i + 1) + (id?.takeIf(idPattern::matches)?.let { " · $it" } ?: ""))
            }
        }
        require(agents.isNotEmpty())
        return AcpIndex(source, format, bytes.acpHash(), checked, agents, errors)
    }

    fun bundled(file: String): ByteArray = requireNotNull(
        AcpCatalog::class.java.getResourceAsStream("/ai/antigem/acp/$file")
    ).use { it.readBytes() }

    val seed by lazy {
        decode(AcpSource(ACP_PUBLIC), bundled("registry.json"), 1798416000000L).also {
            check(it.digest == ACP_SEED_HASH && it.quarantine.isEmpty())
        }
    }

    val directory by lazy {
        val bytes = bundled("directory.tsv")
        val source = AcpSource(ACP_DIRECTORY)
        val agents = bytes.decodeToString().lineSequence().filter { it.isNotBlank() }.map {
            val (name, url) = it.split('\t')
            AcpListing(source, url.encodeToByteArray().acpHash().take(24), name, website = catalogUrl(url))
        }.toList()
        check(agents.map { it.key }.distinct().size == agents.size)
        AcpIndex(source, "", bytes.acpHash(), seed.checked, agents)
    }
}
