package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.preferences.AuthPreferences
import android.content.Context
import ai.antigem.data.local.LocalEnvironmentManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.jsonObject
import ai.antigem.i18n.L
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext

/** Showing a profile never starts it. Only an explicit pick may start the saved target. */
internal class AcpPicker(context: Context, store: AcpProfileStore, scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("acp-picker", Context.MODE_PRIVATE)
    private val selection = MutableStateFlow(prefs.getStringSet("profiles", null).orEmpty().toSet())
    val enabled = selection.asStateFlow()
    val profiles = store.changes.map {
        withContext(Dispatchers.IO) { runCatching { store.list().entries }.getOrDefault(emptyList()) }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun identity(review: AcpTestReview): String {
        val check = review.checked
        return listOf(check.host, check.report.text("fingerprint"), review.inspection.text("sha256"))
            .joinToString("\u0000").encodeToByteArray().acpHash()
    }

    fun checked(review: AcpTestReview) {
        prefs.edit().putString("launch/" + review.checked.draft.id, identity(review)).apply()
    }

    fun requireCurrent(review: AcpTestReview) {
        val id = review.checked.draft.id
        if (AuthPreferences.currentRemoteMode || id !in enabled.value || !review.checked.api.isCurrent())
            throw AcpFailure("stale")
        val previous = prefs.getString("launch/$id", null)
        if (previous != null && previous != identity(review)) throw AcpFailure("review_required")
    }

    fun show(id: String, value: Boolean) {
        val updated = if (value) enabled.value + id else enabled.value - id
        prefs.edit().putStringSet("profiles", updated).apply()
        selection.value = updated
    }
}

internal val AcpDraft.configured: Boolean get() = document.field("program").isNotBlank() &&
    (project.isNotBlank() || document.field("cwd").startsWith("/"))

internal fun List<AcpDraft>.pickerNames(nativeNames: Collection<String> = emptyList()): Map<String, String> {
    val reserved = nativeNames.mapTo(mutableSetOf()) { it.trim().lowercase() }
    val labels = associate { draft ->
        val name = draft.label.trim()
        draft.id to if (name.lowercase() in reserved) "$name (ACP)" else name
    }
    // A user may already have an agent named "Codex (ACP)". Disambiguate
    // after applying the native-name qualifier, without renaming the profile.
    val counts = labels.values.groupingBy { it.lowercase() }.eachCount()
    return associate { draft ->
        val label = labels.getValue(draft.id)
        draft.id to if (counts[label.lowercase()] == 1) label else "$label · " + draft.id.takeLast(6)
    }
}

internal fun acpProjectSuggestion(): String = if (AuthPreferences.currentRemoteMode) "" else
    IdeDaemonManager.activeProject.value?.path?.takeIf { it.startsWith("/") }.orEmpty()

/** A single user selection owns one launch. Rotation and recomposition never
 * dispatch a second launch. Changes to the saved target require a fresh test. */
internal class AcpSelectionRequest(val profile: AcpDraft, val signIn: Boolean = false) {
    var problem by mutableStateOf<String?>(null)
    var accountNeeded by mutableStateOf(false)
    var activeChat by mutableStateOf<String?>(null)
        private set
    private var pending: AcpLogin? = null

    fun cancel(backend: AcpChatBackend) {
        pending?.let(backend::dismissAccount)
        pending = null
    }

    suspend fun start(vm: ChatViewModel, current: () -> Boolean, open: (String) -> Unit, handoff: () -> Unit) {
        val backend = vm.acp
        var existing: String? = null
        try {
            if (!current() || AuthPreferences.currentRemoteMode || profile.id !in vm.acpPicker.enabled.value)
                throw AcpFailure("stale")
            val checked = backend.profiles.preflight(profile)
            if (!checked.passed) {
                problem = when (checked.report.list("issues").firstOrNull()?.jsonObject?.field("code")) {
                    "executable_unavailable" -> L.acp.programMissing
                    "workspace_unavailable" -> L.acp.folderHint
                    "release_held" -> L.acp.releaseHeld
                    else -> L.acp.preflightFail
                }
                return
            }
            val launch = backend.profiles.reviewTest(checked, chat = true)
            if (!current()) return
            vm.acpPicker.requireCurrent(launch)
            existing = backend.activeChatFor(launch)
            backend.startProfile(launch, open)
            // Old installations have no local test fingerprint. Pin their
            // explicitly selected launch so later changes cannot run silently.
            vm.acpPicker.checked(launch)
            val account = backend.login.value?.takeIf { it.opening?.check === checked }
            pending = account
            if (!current()) {
                cancel(backend)
                return
            }
            if (account != null && !signIn) {
                val status = account.view.value
                if (status.field("state") == "unauthenticated" || status.field("blocked") == "true") {
                    accountNeeded = true
                    return
                }
                try {
                    backend.continueAfterLogin(account, open)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: AcpFailure) {
                    if (failure.reason !in setOf("account_changed", "unavailable", "denied") ||
                        status.list("methods").isEmpty()) throw failure
                    cancel(backend)
                    accountNeeded = true
                    return
                }
            }
            pending = null
            handoff()
        } catch (cancelled: CancellationException) {
            cancel(backend)
            throw cancelled
        } catch (failure: Exception) {
            cancel(backend)
            problem = when ((failure as? AcpFailure)?.reason) {
                "offline" -> L.acp.bridgeUnavailable
                "release_held" -> L.acp.releaseHeld
                "session_in_use" -> {
                    activeChat = existing?.takeIf { backend.activeProfileId(it) == profile.id }
                    L.acp.launchConflict
                }
                "stale", "conflict", "review_required", "installation_stale" -> L.acp.reviewChanged
                "account_changed" -> L.acp.authChanged
                "settings" -> L.acp.unsupportedOptions
                "instructions" -> L.acp.unsupportedSystem
                else -> L.acp.testFailed
            }
        }
    }

    fun resumeSignIn(backend: AcpChatBackend): AcpSelectionRequest? {
        if (pending == null || pending !== backend.login.value) return AcpSelectionRequest(profile, signIn = true)
        // The explicit Sign in action transfers ownership to the account UI.
        pending = null
        return null
    }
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
