package ai.antigem.data.local

import ai.antigem.data.agent.acp.*
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Android-only files for the local ARM64 Termux profile pack. */
internal object TermuxAcpSetup {
    // These files are app-owned, outside the user's package and project directories.
    // Copying setup files does not install or start a third-party program.
    fun refresh(context: Context) {
        val root = context.filesDir.canonicalFile
        val assets = context.assets
        fun copy(path: String) {
            val dest = File(root, path)
            check(dest.canonicalFile == dest)
            val children = assets.list(path).orEmpty()
            if (children.isNotEmpty()) {
                check(dest.isDirectory || dest.mkdir())
                children.forEach { copy("$path/$it") }
                return
            }
            val tmp = File.createTempFile("acp-", ".tmp", dest.parentFile)
            try {
                assets.open(path).use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
                check(tmp.renameTo(dest))
            } finally {
                tmp.delete()
            }
        }
        copy("acp-termux")
    }

    private val host = AcpHostFacts("termux", "aarch64")

    data class Package(
        val id: String, val version: String, val runner: String, val format: String, val entry: String,
        val digest: String, val source: String,
    ) {
        val folder get() = "$id-$version"
        val local get() = source == "local"
        val locked get() = id == "nova" || id == "dirac" || id == "command-code"
    }

    data class Plan(
        val id: String, val pkg: Package?, val missing: List<String>,
        val prepared: Boolean, val termux: Boolean, val conflict: Boolean,
    ) {
        val installPackage get() = pkg != null && !prepared
        val needsSetup get() = installPackage || missing.isNotEmpty()
    }

    private fun details(context: Context, id: String): Package {
        val fields = context.assets.open("acp-termux/packages.tsv").bufferedReader().useLines { lines ->
            lines.map { it.split('\t') }.single { it.size == 7 && it.first() == id }
        }
        return Package(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5], fields[6])
    }

    private fun folder(context: Context, pkg: Package): File =
        File(LocalEnvironmentManager.getHomeDir(context).canonicalFile, ".antigem-acp-termux/${pkg.folder}")

    private fun prepared(context: Context, pkg: Package): Boolean {
        val base = folder(context, pkg)
        val entry = File(base, pkg.entry)
        if (!entry.isFile || entry.canonicalFile != entry) return false
        if (pkg.id == "qoder" && !File(base, "qoder-acp").canExecute()) return false
        if (pkg.runner == "extra" && !File(base.parentFile, "lib-1").isDirectory) return false
        return true
    }

    // Only fixed names from the signed app are inspected on the selected listing.
    // There is no process invocation or network access while browsing.
    fun inspect(context: Context, listing: AcpListing): Plan {
        val bin = LocalEnvironmentManager.getBinDir(context)
        val pkg = listing.preparedTermux(host)?.let { details(context, it) }
        val id = pkg?.id ?: listing.termuxCommand(host) ?: listing.id
        require(pkg != null || listing.termuxSeed(host) != null)
        val route = listing.suggestedRoute(host)
        val runner = pkg?.runner ?: route?.target
        val commands = buildList {
            if (id == "opencode") add("opencode")
            if (runner == "termux-node" || runner == "node" || route?.kind == "npx" || pkg?.locked == true)
                add("node")
            if (route?.kind == "npx" || pkg?.locked == true) add("npm")
            if (runner == "termux-bun" || runner == "bun") add("bun")
            // The Termux openssl package provides libraries. Its command belongs to
            // openssl-tool, which Codex does not require.
            if (id == "codex-acp") add("codex")
            if (id == "grok-build") add("brotli")
            if (id == "dirac") add("rg")
        }
        val missing = buildList {
            for (tool in commands) {
                if (File(bin, tool).canExecute()) continue
                if (tool == "codex") add("openssl")
                add(when (tool) { "node" -> "nodejs-lts"; "rg" -> "ripgrep"; else -> tool })
            }
        }
        val installed = pkg != null && prepared(context, pkg)
        return Plan(id, pkg, missing, installed, LocalEnvironmentManager.isTermuxInstalled(context),
            pkg != null && !installed && folder(context, pkg).exists())
    }

    // User-managed files remain separate from the bridge-managed version store.
    suspend fun prepare(
        context: Context, listing: AcpListing, before: Plan, archive: String,
        current: () -> Boolean, progress: suspend (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        if (inspect(context, listing) != before || !before.termux) return@withContext "changed"
        if (before.conflict) return@withContext "conflict"
        if (!before.needsSetup) return@withContext "ready"
        val local = before.installPackage && before.pkg?.local == true
        if (local && (!File(archive).isAbsolute || !File(archive).isFile)) return@withContext "program_missing"
        val inputs = listOf(if (before.installPackage) before.id else "tools", if (local) archive else "") + before.missing
        val result = AcpSetupProcess.run(context, AcpSetupProcess.Helper.TERMUX, inputs, current, progress)
        if (result == "ready" && inspect(context, listing).needsSetup) "setup_failed" else result
    }

    fun template(context: Context, id: String): String? {
        require(id.matches(Regex("[a-z0-9-]+")))
        if (id == "opencode") {
            val entry = File(LocalEnvironmentManager.getBinDir(context), "opencode")
            if (!entry.isFile || !entry.canExecute()) return null
        } else if (!prepared(context, details(context, id))) return null
        return context.assets.open("acp-termux/profiles/$id.json").bufferedReader().use { it.readText() }
    }
}
