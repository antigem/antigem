package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.preferences.AuthPreferences
import android.content.Context
import ai.antigem.data.local.LocalEnvironmentManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext

/** A checkmark is local picker membership only. It cannot approve or launch a profile. */
internal class AcpPicker(context: Context, store: AcpProfileStore, scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("acp-picker", Context.MODE_PRIVATE)
    private val selection = MutableStateFlow(prefs.getStringSet("profiles", null).orEmpty().toSet())
    val enabled = selection.asStateFlow()
    val profiles = store.changes.map {
        withContext(Dispatchers.IO) { runCatching { store.list().entries }.getOrDefault(emptyList()) }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun show(id: String, value: Boolean) {
        val updated = if (value) enabled.value + id else enabled.value - id
        prefs.edit().putStringSet("profiles", updated).apply()
        selection.value = updated
    }
}

internal val AcpDraft.configured: Boolean get() = document.field("program").isNotBlank() &&
    (project.isNotBlank() || document.field("cwd").startsWith("/"))

internal fun List<AcpDraft>.pickerNames(): Map<String, String> {
    val counts = groupingBy { it.label }.eachCount()
    return associate { it.id to (if (counts[it.label] == 1) it.label else it.label + " · " + it.id.takeLast(6)) }
}

internal fun acpProjectSuggestion(): String = if (AuthPreferences.currentRemoteMode) "" else
    IdeDaemonManager.activeProject.value?.path?.takeIf { it.startsWith("/") }.orEmpty()

@Composable
internal fun AcpQuickLaunch(vm: ChatViewModel, profile: AcpDraft, dismiss: () -> Unit) {
    val editor = remember(profile) { AcpEditor(vm.acp.profiles).apply { open(profile) } }
    AcpProfileDialog(editor, !AuthPreferences.currentRemoteMode, { review ->
        if (AuthPreferences.currentRemoteMode || profile.id !in vm.acpPicker.enabled.value) throw AcpFailure("stale")
        vm.acp.startProfile(review) { id -> vm.selectConversation(id, ai.antigem.domain.model.AgentKind.ACP) }
        dismiss()
    }, quick = true, close = dismiss)
}


@Composable
internal fun rememberAcpFolder(vm: ChatViewModel, local: Boolean): (suspend () -> String)? {
    val context = LocalContext.current.applicationContext
    val createFolder: (suspend () -> String)? = remember(vm, local) {
        if (!local || vm.authPreferences.isChrootModeSync() || !LocalEnvironmentManager.isInstalled(context)) null
        else suspend {
            withContext(Dispatchers.IO) {
                check(!AuthPreferences.currentRemoteMode && !vm.authPreferences.isChrootModeSync())
                val parent = LocalEnvironmentManager.getProjectsDir(context)
                check(parent.isDirectory && parent.canonicalFile == parent.absoluteFile)
                val folder = parent.resolve("ACP-" + java.util.UUID.randomUUID().toString().take(8))
                if (!folder.mkdir()) throw java.io.IOException()
                folder.absolutePath
            }
        }
    }
    return createFolder
}
