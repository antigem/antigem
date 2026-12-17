package ai.antigem.data.gitlab

import ai.antigem.data.git.GitShell
import ai.antigem.data.local.LocalCommandResult
import ai.antigem.i18n.L
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * GitLab through its REST API and the terminal's git (or the server's, in server mode). The phone talks to gitlab.com
 * itself (no extra CLI to install), and a small credential helper in the environment lets git clone, pull and push
 * private projects.
 *
 * Sign-in is a personal access token. Browser sign-in would need an OAuth application registered for AntiGem, so it is
 * not offered yet.
 */
object GitLabManager {
    private const val TAG = "GitLabManager"
    private const val PREFS = "gitlab_prefs"
    private const val TOKEN_KEY = "token"
    private const val HELPER_NAME = "antigem-gitlab-credential"
    private const val HELPER_COMMAND = "!\$HOME/.local/bin/$HELPER_NAME"
    /** 20 pages of 100: enough for a personal account, and no unbounded loop if a server keeps answering. */
    private const val MAX_PAGES = 20

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    sealed interface Login {
        data object Idle : Login
        /** Checking the token and setting git up. */
        data object Finishing : Login
        data class Failed(val message: String) : Login
    }

    data class State(
        val gitInstalled: Boolean? = null,
        val gitVersion: String? = null,
        val refreshing: Boolean = false,
        /** A token is saved (also when GitLab rejects it, see [authProblem]). */
        val hasToken: Boolean = false,
        val signedIn: Boolean = false,
        /** Why the saved token doesn't work (expired, revoked, missing scopes…), from GitLab. */
        val authProblem: String? = null,
        val account: GitLabApi.Account? = null,
        val accountError: String? = null,
        val gitCredentialHelper: Boolean = false,
        val tokenFilePresent: Boolean = false,
        /** Why writing the token or the helper failed, shown in the git card. */
        val gitSetupError: String? = null,
        val gitUserName: String? = null,
        val gitUserEmail: String? = null,
        val login: Login = Login.Idle,
        val repos: List<GitLabApi.Repo> = emptyList(),
        val reposLoading: Boolean = false,
        val reposLoaded: Boolean = false,
        val reposError: String? = null,
        val busy: String? = null,
        val message: String? = null,
        val isError: Boolean = false
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private lateinit var appContext: Context
    private var loginJob: Job? = null
    private var reposJob: Job? = null
    /** Server mode or not when [state] was last filled: switching modes makes it stale. */
    private var stateRemote: Boolean? = null

    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val shellEnv = mapOf(
        "NO_COLOR" to "1",
        "GIT_TERMINAL_PROMPT" to "0",
        "DEBIAN_FRONTEND" to "noninteractive"
    )

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
    }

    /** In server mode GitLab means the SERVER's git and git credentials; the API is still called by the phone. */
    val remote: Boolean get() = GitShell.remote

    fun clearMessage() = _state.update { it.copy(message = null, isError = false) }

    private fun report(message: String, isError: Boolean = false) =
        _state.update { it.copy(message = message, isError = isError) }

    private suspend fun shell(
        command: String,
        timeoutSeconds: Long = 30,
        stdin: String? = null,
        onLine: ((String) -> Unit)? = null
    ): LocalCommandResult = GitShell.run(appContext, command, timeoutSeconds, stdin, shellEnv, onLine)

    private fun q(value: String) = GitShell.q(value)

    private fun savedToken(): String = prefs.getString(TOKEN_KEY, null)?.trim().orEmpty()

    // ---------------- status ----------------

    /** [quiet] skips the spinner, for background re-checks. */
    fun refresh(quiet: Boolean = false) = scope.launch {
        if (!quiet) _state.update { it.copy(refreshing = true) }
        try { refreshNow() } finally { _state.update { it.copy(refreshing = false) } }
    }

    /** Refreshes once, or again after switching between this phone and server mode. */
    fun refreshIfStale() {
        if (_state.value.gitInstalled == null || stateRemote != remote) refresh(quiet = true)
    }

    private suspend fun refreshNow(): List<String> {
        val mode = remote
        if (stateRemote != null && stateRemote != mode) {
            // another machine: drop what was known about the old one
            _state.update { State(login = it.login) }
        }
        stateRemote = mode
        val script = """
            if command -v git >/dev/null 2>&1; then echo "@@GIT 1"; else echo "@@GIT 0"; fi
            echo "@@GITVER ${'$'}(git --version 2>/dev/null | head -1)"
            echo "@@GITNAME ${'$'}(git config --global user.name 2>/dev/null)"
            echo "@@GITEMAIL ${'$'}(git config --global user.email 2>/dev/null)"
            echo "@@HELPER ${'$'}(git config --global --get-all credential.https://gitlab.com.helper 2>/dev/null | tr '\n' ' ')"
            echo "@@TOKENFILE ${'$'}(test -s "${'$'}HOME/.config/antigem/gitlab-token" && echo 1 || echo 0)"
        """.trimIndent()
        val out = shell(script, 30).output
        fun value(tag: String): String? = out.lineSequence().firstOrNull { it == "@@$tag" || it.startsWith("@@$tag ") }
            ?.removePrefix("@@$tag")?.trim()
        if (out.lineSequence().none { it.startsWith("@@GIT") }) {
            // the shell itself didn't run (no SSH, no terminal environment…)
            _state.update { it.copy(gitInstalled = false, gitVersion = null, signedIn = false, account = null) }
            report(out.ifBlank { L.gitlab.manager.couldntRunCommands }.take(400), true)
            return emptyList()
        }
        val token = savedToken()
        _state.update {
            it.copy(
                gitInstalled = value("GIT") == "1",
                gitVersion = value("GITVER")?.takeIf { v -> v.isNotBlank() },
                gitUserName = value("GITNAME")?.takeIf { v -> v.isNotBlank() },
                gitUserEmail = value("GITEMAIL")?.takeIf { v -> v.isNotBlank() },
                gitCredentialHelper = value("HELPER")?.contains(HELPER_NAME) == true,
                tokenFilePresent = value("TOKENFILE") == "1",
                hasToken = token.isNotEmpty(),
                signedIn = token.isNotEmpty(),
                account = if (token.isNotEmpty()) it.account else null,
                repos = if (token.isNotEmpty()) it.repos else emptyList(),
                reposLoaded = token.isNotEmpty() && it.reposLoaded
            )
        }
        if (token.isEmpty()) return emptyList()
        val res = apiGet(token, "user")
        when (res.code) {
            200 -> {
                val account = GitLabApi.parseAccount(res.body)
                if (account == null) {
                    _state.update { it.copy(accountError = L.gitlab.manager.couldntReadTheAccount) }
                } else {
                    _state.update { it.copy(account = account, accountError = null, authProblem = null) }
                }
                return ensureGitReady().notes
            }
            401, 403 -> {
                _state.update {
                    it.copy(
                        signedIn = false,
                        authProblem = L.gitlab.manager.theSavedTokenNoLongerWorks,
                        account = null,
                        accountError = null
                    )
                }
            }
            else -> {
                _state.update { it.copy(accountError = apiError(res)) }
            }
        }
        return emptyList()
    }

    // ---------------- sign in ----------------

    /** Validates [raw] with GitLab, then saves it and gives git a credential helper for gitlab.com. */
    fun loginWithToken(raw: String) {
        val token = raw.trim()
        if (token.isEmpty() || loginJob?.isActive == true) return
        _state.update { it.copy(login = Login.Finishing, message = null) }
        loginJob = scope.launch {
            val res = apiGet(token, "user")
            if (res.code != 200) {
                _state.update { it.copy(login = Login.Failed(authError(res))) }
                return@launch
            }
            val account = GitLabApi.parseAccount(res.body)
            if (account == null) {
                _state.update { it.copy(login = Login.Failed(L.gitlab.manager.couldntReadTheAccount)) }
                return@launch
            }
            prefs.edit().putString(TOKEN_KEY, token).apply()
            reposJob?.cancel()
            reposJob = null
            _state.update {
                it.copy(
                    login = Login.Finishing,
                    hasToken = true,
                    signedIn = true,
                    authProblem = null,
                    account = account,
                    accountError = null,
                    gitSetupError = null,
                    repos = emptyList(),
                    reposLoading = false,
                    reposLoaded = false,
                    reposError = null
                )
            }
            val setup = ensureGitReady(force = true)
            _state.update { it.copy(login = Login.Idle) }
            if (setup.error != null) {
                report(setup.error, true)
            } else {
                val notes = setup.notes.joinToString("") { "; $it" }
                report(L.gitlab.manager.signedInAsLogin(account.login, notes))
            }
            loadRepos()
        }
    }

    fun dismissLoginError() = _state.update { if (it.login is Login.Failed) it.copy(login = Login.Idle) else it }

    fun logout() {
        scope.launch {
            reposJob?.cancel()
            reposJob = null
            _state.update { it.copy(busy = L.gitlab.manager.signingOut) }
            val r = shell(
                "rm -f \"\$HOME/.config/antigem/gitlab-token\" \"\$HOME/.local/bin/$HELPER_NAME\"; " +
                    "git config --global --fixed-value --unset-all credential.https://gitlab.com.helper ${q(HELPER_COMMAND)} >/dev/null 2>&1; " +
                    "rmdir \"\$HOME/.config/antigem\" 2>/dev/null; true",
                30
            )
            prefs.edit().remove(TOKEN_KEY).apply()
            _state.update {
                it.copy(
                    busy = null,
                    hasToken = false,
                    signedIn = false,
                    authProblem = null,
                    account = null,
                    accountError = null,
                    gitCredentialHelper = false,
                    tokenFilePresent = false,
                    gitSetupError = null,
                    repos = emptyList(),
                    reposLoading = false,
                    reposLoaded = false,
                    reposError = null,
                    login = Login.Idle
                )
            }
            refreshNow()
            if (r.exitCode != 0) report(L.gitlab.manager.signedOutButCouldntRemove, true)
            else report(L.gitlab.manager.signedOutOfGitlab)
        }
    }

    // ---------------- git ----------------

    private data class GitSetup(val notes: List<String>, val error: String?)

    /**
     * Makes git use the saved token for https://gitlab.com, and gives git a commit identity from the profile when it
     * has none, so clone, commit and push all just work. [force] rewrites the token file even when it exists.
     */
    private suspend fun ensureGitReady(force: Boolean = false): GitSetup {
        val s = _state.value
        val token = savedToken()
        if (!s.signedIn || token.isEmpty() || s.gitInstalled != true) return GitSetup(emptyList(), null)
        val notes = mutableListOf<String>()
        var error: String? = null
        if (force || !s.gitCredentialHelper || !s.tokenFilePresent) {
            val written = writeGitCredentials(token)
            if (written == null) {
                notes += L.gitlab.manager.gitNowUsesYourGitlabLogin
                _state.update {
                    it.copy(
                        gitCredentialHelper = true,
                        tokenFilePresent = true,
                        gitSetupError = null
                    )
                }
            } else {
                error = L.gitlab.manager.gitSetupFailed(written)
                _state.update { it.copy(gitSetupError = error) }
            }
        }
        val account = s.account
        val state = _state.value
        if (account != null && (state.gitUserName == null || state.gitUserEmail == null)) {
            val name = state.gitUserName ?: account.name ?: account.login
            // GitLab's commit_email is already the private/no-reply address when the user chose one, so prefer it.
            val email = state.gitUserEmail ?: account.commitEmail ?: account.email ?: account.noreplyEmail
            if (setGitIdentityNow(name, email)) {
                _state.update { it.copy(gitUserName = name, gitUserEmail = email) }
                notes += L.gitlab.manager.commitsAreSignedAsNameEmail(name, email)
            }
        }
        return GitSetup(notes, error)
    }

    /**
     * Writes the mode-600 token file and the credential helper, and adds the helper to git's config when it isn't there.
     * The token goes in on stdin, never on a command line. Returns null on success, or the end of the output as the error.
     */
    private suspend fun writeGitCredentials(token: String): String? {
        val script = """
            umask 077
            mkdir -p "${'$'}HOME/.config/antigem" "${'$'}HOME/.local/bin" || exit 1
            chmod 700 "${'$'}HOME/.config/antigem" 2>/dev/null
            cat > "${'$'}HOME/.config/antigem/gitlab-token" || exit 1
            chmod 600 "${'$'}HOME/.config/antigem/gitlab-token" || exit 1
            cat > "${'$'}HOME/.local/bin/$HELPER_NAME" <<'SH'
            #!/bin/sh
            # AntiGem's git credential helper for gitlab.com. The token is in ~/.config/antigem/gitlab-token (mode 600).
            case "${'$'}1" in
              get)
                token_file="${'$'}HOME/.config/antigem/gitlab-token"
                [ -r "${'$'}token_file" ] || exit 0
                printf 'username=oauth2\npassword=%s\n' "${'$'}(cat "${'$'}token_file")"
                ;;
              store|erase) exit 0 ;;
            esac
            SH
            chmod 700 "${'$'}HOME/.local/bin/$HELPER_NAME" || exit 1
            test -s "${'$'}HOME/.config/antigem/gitlab-token"
        """.trimIndent()
        val written = shell(script, 30, stdin = token)
        if (written.exitCode != 0) return written.output.takeLast(300).ifBlank { "exit ${written.exitCode}" }
        if (!_state.value.gitCredentialHelper) {
            val added = shell(
                "git config --global --add credential.https://gitlab.com.helper ${q(HELPER_COMMAND)}",
                20
            )
            if (added.exitCode != 0) return added.output.takeLast(300).ifBlank { "git config failed (exit ${added.exitCode})" }
        }
        return null
    }

    /** Makes git use the saved GitLab token for https remotes (clone, pull, push). */
    fun setupGit() = scope.launch {
        _state.update { it.copy(busy = L.gitlab.manager.settingUpGit) }
        val setup = ensureGitReady(force = true)
        _state.update { it.copy(busy = null) }
        if (setup.error != null) report(setup.error, true)
        else report(L.gitlab.manager.gitNowUsesYourGitlabLogin)
    }

    fun setGitIdentity(name: String, email: String) = scope.launch {
        _state.update { it.copy(busy = L.gitlab.manager.savingGitIdentity) }
        val ok = setGitIdentityNow(name.trim(), email.trim())
        _state.update { it.copy(busy = null) }
        if (ok) {
            _state.update { it.copy(gitUserName = name.trim(), gitUserEmail = email.trim()) }
            report(L.gitlab.manager.savedNewCommitsUseNameEmail(name.trim(), email.trim()))
        } else {
            report(L.gitlab.manager.couldntSaveTheGitIdentity, true)
        }
        refreshGitIdentity()
    }

    private suspend fun setGitIdentityNow(name: String, email: String): Boolean {
        if (name.isBlank() || email.isBlank()) return false
        return shell("git config --global user.name ${q(name)} && git config --global user.email ${q(email)}", 15).exitCode == 0
    }

    private suspend fun refreshGitIdentity() {
        val out = shell(
            "echo @@NAME ${'$'}(git config --global user.name 2>/dev/null); echo @@EMAIL ${'$'}(git config --global user.email 2>/dev/null)",
            15
        ).output
        fun value(tag: String) = out.lineSequence().firstOrNull { it.startsWith("@@$tag") }?.removePrefix("@@$tag")?.trim()
        _state.update {
            it.copy(
                gitUserName = value("NAME")?.takeIf { v -> v.isNotBlank() },
                gitUserEmail = value("EMAIL")?.takeIf { v -> v.isNotBlank() }
            )
        }
    }

    // ---------------- projects ----------------

    /** Every project the account is a member of, newest activity first. */
    fun loadRepos() {
        if (reposJob?.isActive == true) return
        reposJob = scope.launch {
            val token = savedToken()
            if (token.isEmpty()) return@launch
            _state.update { it.copy(reposLoading = true, reposError = null) }
            val repos = mutableListOf<GitLabApi.Repo>()
            var error: String? = null
            var page = 1
            while (page <= MAX_PAGES) {
                val res = apiGet(
                    token,
                    "projects?membership=true&simple=true&order_by=last_activity_at&sort=desc&per_page=100&page=$page"
                )
                if (res.code != 200) {
                    if (res.code == 401 || res.code == 403) {
                        _state.update {
                            it.copy(
                                reposLoading = false,
                                signedIn = false,
                                authProblem = L.gitlab.manager.theSavedTokenNoLongerWorks
                            )
                        }
                        return@launch
                    }
                    error = apiError(res)
                    break
                }
                val list = GitLabApi.parseRepos(res.body)
                repos += list
                val next = res.nextPage
                page = when {
                    next != null && next > page -> next
                    next == null && list.size < 100 -> break
                    else -> page + 1
                }
            }
            _state.update {
                it.copy(
                    repos = repos.distinctBy { repo -> repo.fullName },
                    reposLoading = false,
                    reposLoaded = true,
                    reposError = error
                )
            }
        }
    }

    // ---------------- API ----------------

    private data class ApiResponse(val code: Int, val body: String, val nextPage: Int?)

    private suspend fun apiGet(token: String, path: String): ApiResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${GitLabApi.API_URL}/$path")
            .header("PRIVATE-TOKEN", token)
            .header("Accept", "application/json")
            .header("User-Agent", "AntiGem")
            .get()
            .build()
        try {
            http.newCall(request).execute().use { response ->
                ApiResponse(
                    code = response.code,
                    body = response.body?.string().orEmpty(),
                    nextPage = response.header("X-Next-Page")?.toIntOrNull()
                )
            }
        } catch (e: IOException) {
            ApiResponse(0, e.message ?: "network error", null)
        } catch (e: Exception) {
            Log.w(TAG, "GitLab request failed: ${e.javaClass.simpleName}")
            ApiResponse(0, e.message ?: "network error", null)
        }
    }

    private fun authError(res: ApiResponse): String = when (res.code) {
        401, 403 -> L.gitlab.manager.theTokenWasRejected
        0 -> L.gitlab.manager.couldntReachGitlab(res.body.take(200))
        else -> apiError(res)
    }

    private fun apiError(res: ApiResponse): String = when {
        res.code == 0 -> L.gitlab.manager.couldntReachGitlab(res.body.take(200))
        else -> GitLabApi.errorMessage(res.body)?.let { L.gitlab.manager.gitlabSaid(it) }
            ?: L.gitlab.manager.gitlabAnsweredCode(res.code)
    }
}
