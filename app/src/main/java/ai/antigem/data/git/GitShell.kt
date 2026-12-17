package ai.antigem.data.git

import ai.antigem.data.local.LocalCommandResult
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.RemoteServerManager
import android.content.Context
import com.jcraft.jsch.ChannelExec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs the git hosting CLIs and git itself where the environment is: this phone's terminal, or the server in server
 * mode (over the app's SSH connection). Shared by the GitHub and GitLab pages, which set up their host the same way.
 */
object GitShell {
    val remote: Boolean get() = AuthPreferences.currentRemoteMode

    /**
     * Runs [command] in the environment. [stdin] is fed to it through a private temp file locally (it never appears on
     * a command line) or through the SSH channel on a server. Lines go to [onLine] as they arrive.
     */
    suspend fun run(
        context: Context,
        command: String,
        timeoutSeconds: Long = 30,
        stdin: String? = null,
        env: Map<String, String> = emptyMap(),
        onLine: ((String) -> Unit)? = null
    ): LocalCommandResult {
        if (remote) return serverShell(command, timeoutSeconds, stdin, env, onLine)
        var stdinFile: File? = null
        val redirect = if (stdin != null) {
            stdinFile = File(LocalEnvironmentManager.getTmpDir(context), "antigem-git-${System.nanoTime()}.in").apply {
                writeText(stdin)
                setReadable(false, false); setReadable(true, true)
            }
            "'${stdinFile.absolutePath}'"
        } else "/dev/null"
        return try {
            LocalEnvironmentManager.executeCommand(
                "( $command ) < $redirect", context, timeoutSeconds = timeoutSeconds,
                customEnv = env, onOutputLine = onLine
            )
        } finally {
            stdinFile?.delete()
        }
    }

    /** Like [RemoteServerManager.exec], but streams lines as they come (a login code is printed long before it exits). */
    private suspend fun serverShell(
        command: String,
        timeoutSeconds: Long,
        stdin: String?,
        env: Map<String, String>,
        onLine: ((String) -> Unit)?
    ): LocalCommandResult = withContext(Dispatchers.IO) {
        val session = RemoteServerManager.controlSession()
            ?: return@withContext LocalCommandResult(255, "SSH to the server is not connected. Check Settings > Servers.", 0)
        val started = System.currentTimeMillis()
        val exports = env.entries.joinToString(" ") { "${it.key}=${RemoteServerManager.q(it.value)}" }
        // a non-login shell may not have the tools' usual install folders on PATH
        val path = "PATH=\"\$HOME/.local/bin:\$HOME/bin:/usr/local/bin:/home/linuxbrew/.linuxbrew/bin:\$PATH\""
        val script = (if (exports.isBlank()) "export $path; " else "export $exports $path; ") + command
        val output = StringBuilder()
        val pending = StringBuilder()
        fun emit(text: String) {
            output.append(text)
            pending.append(text)
            while (true) {
                val nl = pending.indexOf("\n")
                if (nl < 0) break
                onLine?.invoke(pending.substring(0, nl).trimEnd('\r'))
                pending.delete(0, nl + 1)
            }
        }
        val channel = runCatching { session.openChannel("exec") as ChannelExec }
            .getOrElse { return@withContext LocalCommandResult(255, it.message ?: "SSH error", 0) }
        try {
            channel.setCommand("sh -c ${RemoteServerManager.q(script)} 2>&1")
            val input = channel.inputStream
            val stdinStream = channel.outputStream
            channel.connect(10_000)
            runCatching {
                if (stdin != null) stdinStream.write(stdin.toByteArray())
                stdinStream.close()
            }
            val buf = ByteArray(4096)
            val deadline = started + timeoutSeconds * 1000
            while (isActive) {
                while (input.available() > 0) {
                    val n = input.read(buf)
                    if (n < 0) break
                    emit(String(buf, 0, n, Charsets.UTF_8))
                }
                if (channel.isClosed) {
                    while (input.available() > 0) {
                        val n = input.read(buf)
                        if (n < 0) break
                        emit(String(buf, 0, n, Charsets.UTF_8))
                    }
                    break
                }
                if (System.currentTimeMillis() > deadline) {
                    if (pending.isNotEmpty()) onLine?.invoke(pending.toString())
                    return@withContext LocalCommandResult(124, (output.toString() + "\n[timed out]").trim(), System.currentTimeMillis() - started)
                }
                Thread.sleep(40)
            }
            if (pending.isNotEmpty()) onLine?.invoke(pending.toString())
            LocalCommandResult(channel.exitStatus, output.toString().trim(), System.currentTimeMillis() - started)
        } catch (e: Exception) {
            LocalCommandResult(255, e.message ?: "SSH error", System.currentTimeMillis() - started)
        } finally {
            channel.disconnect()
        }
    }

    /** A single-quoted shell argument, safe with spaces and quotes. */
    fun q(value: String) = "'" + value.replace("'", "'\\''") + "'"
}
