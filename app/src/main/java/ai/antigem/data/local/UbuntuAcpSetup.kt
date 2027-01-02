package ai.antigem.data.local

import ai.antigem.data.agent.acp.*
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.rea.ReaManager
import android.content.Context
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** A local Ubuntu program is an existing stdio process from the bridge's point of view.
 * Only the stable APK snapshot may supply an automatic package installation. */
internal object UbuntuAcpSetup {
    private const val GUEST = "/opt/antigem-acp"
    private const val PREFIX = "\${env.PREFIX}"
    private const val PROJECT = "\${workspace.path}"
    private const val HOME = "\${agent.data}"
    private const val RUNTIME_HOME = "\${runtime.home}"
    private const val GUEST_PATH = "$GUEST/node/bin:$GUEST/app/node_modules/.bin:$GUEST/venv/bin:/usr/local/bin:/usr/bin:/bin"
    private val host = AcpHostFacts("termux", "aarch64")
    private val command = Regex("""(?:/[A-Za-z0-9_.+-]+)+|[A-Za-z0-9_][A-Za-z0-9_.+-]*""")

    data class Package(
        val id: String, val version: String, val type: String, val origin: String,
        val digest: String, val entry: String, val route: AcpDistribution,
    ) {
        val folder get() = "$id-$version"
        val program get() = "$GUEST/$entry"
    }
    data class Plan(
        val agent: Package?, val installed: Boolean, val ubuntuPresent: Boolean, val distroPresent: Boolean,
        val termuxPresent: Boolean,
    )

    fun validCommand(value: String) = value.length in 1..512 && command.matches(value) && ".." !in value

    private fun packaged(context: Context, item: AcpListing?): Package? {
        val listing = item?.termuxSeed(host) ?: return null
        val fields = context.assets.open("acp-termux/ubuntu.tsv").bufferedReader().useLines { lines ->
            lines.map { it.split('\t') }.singleOrNull {
                it.size == 6 && it[0] == listing.id && it[1] == listing.version
            }
        } ?: return null
        val route = listing.routes.singleOrNull { it.kind == "binary" && it.target == "linux-aarch64" }
            ?: listing.routes.singleOrNull { it.kind == "npx" || it.kind == "uvx" }
            ?: return null
        require(validCommand("$GUEST/${fields[5]}"))
        return Package(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5], route)
    }

    fun inspect(context: Context, item: AcpListing?): Plan {
        val prefix = LocalEnvironmentManager.getPrefixDir(context)
        val root = File(prefix, "var/lib/proot-distro/containers/${ReaManager.CONTAINER}/rootfs")
        val agent = packaged(context, item)
        val placed = agent != null && File(LocalEnvironmentManager.getHomeDir(context),
            ".antigem-acp-ubuntu/${agent.folder}/.ready").isFile
        return Plan(agent, placed, root.isDirectory, File(prefix, "bin/proot-distro").canExecute(),
            LocalEnvironmentManager.isTermuxInstalled(context))
    }

    /** No installation, test, shell evaluation or network access here. Only the explicitly
     * approved chat launch binds this profile's home and the chosen workspace. */
    fun document(item: AcpListing?, pkg: Package?, program: String, arguments: List<String>): JsonObject {
        if (pkg != null) require(item?.termuxSeed(host)?.let { it.id == pkg.id && it.version == pkg.version } == true)
        else require(validCommand(program))
        val label = (item?.name ?: program.substringAfterLast('/')).take(108) + " · Ubuntu"
        val doc = if (item != null) AcpDocuments.fromCatalog(item, null) else AcpDocuments.template()
        val vector = buildJsonArray {
            add("login"); add("--isolated"); add("--user"); add("1000:1000")
            add("--bind"); add(PROJECT)
            add("--bind"); add("$HOME:/home/ubuntu")
            add("--work-dir"); add(PROJECT)
            add("--env"); add("HOME=/home/ubuntu")
            if (pkg != null) {
                add("--bind"); add("$RUNTIME_HOME/.antigem-acp-ubuntu/${pkg.folder}:$GUEST")
                add("--env"); add("PATH=$GUEST_PATH")
                add("--env"); add("SSL_CERT_FILE=$GUEST/ca.pem")
                pkg.route.env.forEach { (name, value) ->
                    require(!AcpDocuments.sensitive(name, value))
                    add("--env"); add("$name=$value".replace("$", "$$"))
                }
            }
            add(ReaManager.CONTAINER); add("--"); add(pkg?.program ?: program)
            (pkg?.route?.args ?: arguments).forEach { add(it.replace("$", "$$")) }
        }
        val env = buildJsonObject {
            putJsonArray("inherit") { add("PREFIX") }
            putJsonObject("set") {
                put("HOME", HOME)
                put("PATH", "$PREFIX/bin:/system/bin")
                put("TMPDIR", "$PREFIX/tmp")
                put("SHELL", "$PREFIX/bin/bash")
                put("TERMUX_VERSION", "0.118.0")
                put("LANG", "en_US.UTF-8")
                put("TERM", "dumb")
                put("PYTHONNOUSERSITE", "1")
                put("PYTHONSAFEPATH", "1")
            }
        }
        val result = doc.putText("label", label).putText("program", "$PREFIX/bin/proot-distro")
            .putValue("args", vector).putValue("environment", env)
            .putValue("timeouts", buildJsonObject { put("startup", 120); put("initialize", 120) })
        return AcpDocuments.parse(result.toString())
    }

    /** Caller holds UbuntuSetup's gate. Run the approved APK asset, never a shell
     * command from the registry. Nothing runs in the project during setup. */
    suspend fun prepare(
        context: Context, item: AcpListing?, before: Plan, existing: String?,
        current: () -> Boolean, progress: suspend (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        fun checkLocal() {
            check(current() && !AuthPreferences.currentRemoteMode && LocalEnvironmentManager.isTermuxInstalled(context))
            UbuntuSetup.checkTarget(null)
        }
        checkLocal()
        if (inspect(context, item) != before) return@withContext "changed"
        val agent = before.agent
        val inputs = if (existing != null) {
            require(validCommand(existing))
            listOf("existing", existing)
        } else {
            requireNotNull(agent)
            listOf(agent.id, agent.version)
        }
        AcpSetupProcess.run(context, AcpSetupProcess.Helper.UBUNTU, inputs, current, progress)
    }
}
