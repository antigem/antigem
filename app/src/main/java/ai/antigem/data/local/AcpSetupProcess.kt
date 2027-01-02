package ai.antigem.data.local

import ai.antigem.data.preferences.AuthPreferences
import android.content.Context
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

/** Both phone setup flows run a specific APK asset with literal arguments, in
 * a temporary app directory. No workspace files or shell startup scripts. */
internal object AcpSetupProcess {
    enum class Helper(val script: String) {
        UBUNTU("ubuntu.sh"), TERMUX("phone.sh");

        fun assets(args: List<String>): List<String> = when (this) {
            UBUNTU -> listOf(script, "ubuntu.tsv")
            TERMUX -> buildList {
                add(script)
                val id = args.first()
                if (id != "tools") {
                    require(id.matches(Regex("[a-z0-9-]+")))
                    add("prepare.sh")
                    add("packages.tsv")
                    add("libraries.sha256")
                    add("profiles/$id.json")
                    if (id in setOf("command-code", "dirac", "nova")) add("locks/$id.json")
                }
            }
        }
    }

    suspend fun run(
        context: Context, helper: Helper, inputs: List<String>, current: () -> Boolean,
        progress: suspend (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        fun checkLocal() {
            check(current() && !AuthPreferences.currentRemoteMode && LocalEnvironmentManager.isTermuxInstalled(context))
            UbuntuSetup.checkTarget(null)
        }
        checkLocal()
        if (TermuxSystemUpdate.state.value.running || TermuxMirrors.applying || TermuxApiInstall.state.value.running)
            return@withContext "busy"
        if (helper == Helper.TERMUX && inputs.size > 2 || helper == Helper.UBUNTU &&
            !File(LocalEnvironmentManager.getBinDir(context), "proot-distro").canExecute()) {
            TermuxPackages.preparePackageManager(context)
        }
        val temp = File(context.cacheDir, "acp-setup-" + UUID.randomUUID())
        check(temp.mkdir())
        try {
            helper.assets(inputs).forEach { name ->
                context.assets.open("acp-termux/$name").use { input ->
                    val target = File(temp, name)
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out -> input.copyTo(out) }
                }
            }
            val paths = LocalEnvironmentManager.termuxShellPaths(context, includeApplets = false)
            val bin = paths.getValue("PREFIX") + "/bin"
            val command = listOf("$bin/timeout", "-k", "8", "1200", "$bin/bash",
                File(temp, helper.script).absolutePath) + inputs
            val builder = ProcessBuilder(command).directory(temp)
            builder.environment().apply {
                clear()
                putAll(paths)
                put("PATH", "$bin:/system/bin")
                put("LANG", "en_US.UTF-8")
                put("DEBIAN_FRONTEND", "noninteractive")
                put("TERMUX_VERSION", "0.118.0")
                put("ANTIGEM_ACP_SETUP_UI", "1")
            }
            builder.redirectErrorStream(true)
            checkLocal()
            val process = builder.start()
            try {
                process.outputStream.close()
                var status = ""
                process.inputStream.bufferedReader().use { stream ->
                    fun update(line: String) {
                        if (line.startsWith("ACP_SETUP ")) status = line.removePrefix("ACP_SETUP ").take(32)
                    }
                    while (process.isAliveCompat) {
                        currentCoroutineContext().ensureActive()
                        checkLocal()
                        val previous = status
                        while (stream.ready()) update(stream.readLine() ?: break)
                        if (status != previous) progress(status)
                        delay(200)
                    }
                    stream.forEachLine { update(it) }
                }
                checkLocal()
                if (process.exitValue() == 0 && status == "ready") "ready"
                else if (status.endsWith("_failed") || status in setOf("conflict", "legacy", "integrity", "program_missing", "missing_tools")) status
                else "setup_failed"
            } finally {
                if (process.isAliveCompat) {
                    process.destroy()
                    if (!process.waitForCompat(10, TimeUnit.SECONDS)) process.destroyForciblyCompat()
                }
            }
        } finally {
            temp.deleteRecursively()
        }
    }
}
