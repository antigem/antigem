package ai.antigem.ui.settings

import ai.antigem.data.clipboard.SafeClipboard
import ai.antigem.data.daemon.ProjectItem
import ai.antigem.data.gitlab.GitLabApi
import ai.antigem.data.gitlab.GitLabManager
import ai.antigem.data.gitlab.GitLabManager.Login
import ai.antigem.i18n.L
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.components.bouncyVerticalScroll
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private const val PROJECT_PAGE = 30

/**
 * Settings → GitLab: signs in with a gitlab.com personal access token, gives git that login, and lists the account's
 * projects (clone one to open it as a project). In server mode the token is installed on the server's git, while the
 * API is called by the phone.
 */
@Composable
fun GitLabScreen(cardBg: Color, cardBorder: BorderStroke, onOpenProject: (ProjectItem) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        GitLabManager.init(context)
        GitLabManager.refresh()
    }
    val state by GitLabManager.state.collectAsState()
    var cloneUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.signedIn) {
        if (state.signedIn && !state.reposLoaded && !state.reposLoading) GitLabManager.loadRepos()
    }

    Column(
        Modifier.fillMaxSize().bouncyVerticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GitLabStatusCard(state, cardBg, cardBorder)

        state.message?.let { msg ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = (if (state.isError) MaterialTheme.colorScheme.error else QuotaGreen).copy(alpha = 0.1f)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        msg, fontSize = 12.5.sp,
                        color = if (state.isError) MaterialTheme.colorScheme.error else QuotaGreen,
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    IconButton(onClick = GitLabManager::clearMessage) { Icon(Icons.Default.Close, L.common.dismiss, Modifier.size(18.dp)) }
                }
            }
        }

        when {
            state.gitInstalled == null -> Hint(
                if (GitLabManager.remote) L.settings.gitLab.checkingTheServerForGit
                else L.settings.gitLab.checkingTheTerminalForGit
            )
            else -> {
                if (state.gitInstalled == false) GitMissingCard(cardBg, cardBorder)
                if (!state.signedIn) {
                    SignInCard(state, cardBg, cardBorder)
                } else {
                    AccountCard(state, cardBg, cardBorder)
                    GitSetupCard(state, cardBg, cardBorder)
                    ReposCard(state, cardBg, cardBorder, onClone = { cloneUrl = it })
                }
            }
        }
    }

    cloneUrl?.let { url ->
        ai.antigem.ui.components.GitCloneDialog(
            initialUrl = url,
            onCloned = { project ->
                cloneUrl = null
                onOpenProject(project)
            },
            onDismiss = { cloneUrl = null }
        )
    }
}

@Composable
private fun GitLabStatusCard(state: GitLabManager.State, cardBg: Color, cardBorder: BorderStroke) {
    val account = state.account
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (account?.avatarUrl != null) {
                AsyncImage(
                    model = account.avatarUrl, contentDescription = L.settings.gitLab.loginSAvatar(account.login),
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                )
            } else {
                val tint = if (state.signedIn) QuotaGreen else dim
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (state.signedIn) Icons.Outlined.AccountCircle else Icons.AutoMirrored.Outlined.AltRoute,
                        null, tint = tint, modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                val title = when {
                    account != null -> account.name ?: account.login
                    state.signedIn -> L.common.signedIn
                    else -> SettingsSection.GITLAB.title
                }
                Text(
                    title, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() }
                )
                val subtitle = when {
                    account != null -> "@${account.login}"
                    state.signedIn -> state.accountError ?: L.settings.gitLab.loadingAccount
                    state.gitInstalled == false -> L.settings.gitLab.gitIsntInstalled
                    else -> L.settings.gitLab.notSignedIn
                }
                Text(subtitle, fontSize = 12.sp, color = dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (GitLabManager.remote) {
                    Row(Modifier.padding(top = 4.dp)) { Pill(L.common.server.uppercase(), MaterialTheme.colorScheme.primary) }
                }
            }
            if (state.refreshing) {
                CircularProgressIndicator(
                    Modifier.padding(12.dp).size(24.dp).semantics { contentDescription = L.common.loading },
                    strokeWidth = 2.dp
                )
            } else {
                IconButton(onClick = { GitLabManager.refresh() }) { Icon(Icons.Outlined.Refresh, L.common.refresh) }
            }
        }
    }
}

@Composable
private fun GitMissingCard(cardBg: Color, cardBorder: BorderStroke) {
    SearchableSetting(SettingsSection.GITLAB, L.settings.gitLab.gitIsntInstalled, keywords = "git install package") {
        StepCard(1, L.settings.gitLab.gitIsntInstalled, null, cardBg, cardBorder) {
            Hint(L.settings.gitLab.installGitHint)
            OutlinedButton(onClick = { GitLabManager.refresh() }) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.common.refresh)
            }
        }
    }
}

@Composable
private fun SignInCard(state: GitLabManager.State, cardBg: Color, cardBorder: BorderStroke) {
    val context = LocalContext.current
    var token by remember { mutableStateOf("") }
    var confirmForget by remember { mutableStateOf(false) }
    SearchableSetting(
        SettingsSection.GITLAB, L.settings.gitLab.signInToGitlab,
        hint = L.settings.gitLab.signInWithATokenHint, keywords = "login token account pat sign in"
    ) {
        StepCard(1, L.settings.gitLab.signInToGitlab, null, cardBg, cardBorder) {
            Hint(L.settings.gitLab.signInWithATokenHint)
            state.authProblem?.let {
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            TextButton(onClick = { openUrl(context, GitLabApi.TOKEN_URL) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text(L.settings.gitLab.createATokenOnGitlab, fontSize = 12.5.sp)
            }
            when (val login = state.login) {
                Login.Idle, is Login.Failed -> {
                    if (login is Login.Failed) {
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f)) {
                            Text(
                                login.message, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = token, onValueChange = { token = it.trim() }, label = { Text(L.settings.gitLab.token) },
                        singleLine = true, placeholder = { Text(L.settings.gitLab.tokenPlaceholder) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(enabled = token.isNotEmpty(), onClick = { GitLabManager.loginWithToken(token); token = "" }) {
                        Icon(Icons.AutoMirrored.Outlined.Login, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(L.settings.gitLab.signInWithToken)
                    }
                    if (state.hasToken) {
                        TextButton(onClick = { confirmForget = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text(L.settings.gitLab.forgetSavedToken, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                Login.Finishing -> Busy(L.settings.gitLab.checkingTokenAndSettingUpGit, onCancel = null)
            }
        }
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text(L.settings.gitLab.forgetSavedTokenTitle) },
            text = { Text(L.settings.gitLab.forgetSavedTokenText) },
            confirmButton = {
                TextButton(onClick = { confirmForget = false; GitLabManager.logout() }) {
                    Text(L.settings.gitLab.forget, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text(L.common.cancel) } }
        )
    }
}

@Composable
private fun AccountCard(state: GitLabManager.State, cardBg: Color, cardBorder: BorderStroke) {
    val context = LocalContext.current
    val account = state.account
    var confirmLogout by remember { mutableStateOf(false) }
    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
        Column(
            Modifier.searchableSetting(SettingsSection.GITLAB, L.common.account, keywords = "sign out logout profile")
                .fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.common.account, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                Pill(L.common.signedIn.uppercase(), QuotaGreen)
            }
            if (account == null) {
                Hint(state.accountError ?: state.authProblem ?: L.settings.gitLab.loadingAccountDetails)
            } else {
                account.bio?.let { Text(it, fontSize = 12.5.sp) }
                DetailRow(L.settings.gitLab.username, account.login, mono = true)
                DetailRow(L.common.name, account.name)
                DetailRow(L.settings.gitLab.email, account.email ?: account.commitEmail ?: L.common.private)
                DetailRow(L.settings.gitLab.company, account.company)
                DetailRow(L.common.location, account.location)
                DetailRow(L.settings.gitLab.website, account.website)
                DetailRow(L.settings.gitLab.memberSince, account.createdAt?.take(10))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            DetailRow(L.settings.gitLab.runsOn, if (GitLabManager.remote) L.common.server else L.common.thisPhone)
            DetailRow(L.settings.gitLab.git, state.gitVersion)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                account?.let { OutlinedButton(onClick = { openUrl(context, it.htmlUrl) }) { Text(L.settings.gitLab.openProfile) } }
                OutlinedButton(
                    enabled = state.busy == null,
                    onClick = { confirmLogout = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(L.common.signOut) }
            }
            state.busy?.let { Busy(it, onCancel = null) }
        }
    }
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(L.settings.gitLab.signOutOfGitlab) },
            text = {
                Text(L.settings.gitLab.signOutExplanation(if (GitLabManager.remote) L.common.server else L.common.thisPhone))
            },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; GitLabManager.logout() }) {
                    Text(L.common.signOut, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(L.common.cancel) } }
        )
    }
}

@Composable
private fun GitSetupCard(state: GitLabManager.State, cardBg: Color, cardBorder: BorderStroke) {
    val account = state.account
    var name by remember(state.gitUserName, account) {
        mutableStateOf(state.gitUserName ?: account?.name ?: account?.login.orEmpty())
    }
    var email by remember(state.gitUserEmail, account) {
        mutableStateOf(state.gitUserEmail ?: account?.commitEmail ?: account?.email ?: account?.noreplyEmail.orEmpty())
    }
    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
        Column(
            Modifier.searchableSetting(
                SettingsSection.GITLAB, L.settings.gitLab.git,
                hint = L.settings.gitLab.gitHelperNotSet, keywords = "credential helper https login"
            ).fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(L.settings.gitLab.git, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            if (state.gitInstalled != true) {
                Text(
                    L.settings.gitLab.gitIsntInstalled + ". " + L.settings.gitLab.installGitHint,
                    fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error
                )
                return@Column
            }
            CheckRow(L.settings.gitLab.gitUsesYourGitlabLogin, state.gitCredentialHelper)
            if (state.gitCredentialHelper) {
                Hint(L.settings.gitLab.gitHelperReady)
            } else {
                Hint(L.settings.gitLab.gitHelperNotSet)
                Button(enabled = state.busy == null, onClick = { GitLabManager.setupGit() }) { Text(L.settings.gitLab.setUpGit) }
            }
            state.gitSetupError?.let {
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Text(
                L.settings.gitLab.commitIdentity, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.searchableSetting(
                    SettingsSection.GITLAB, L.settings.gitLab.commitIdentity, keywords = "user name email author"
                ).semantics { heading() }
            )
            Hint(
                if (state.gitUserName == null || state.gitUserEmail == null) L.settings.gitLab.notSetYetGitWontCommit
                else L.settings.gitLab.newCommitsAreSignedAs(state.gitUserName, state.gitUserEmail)
            )
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("user.name") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = email, onValueChange = { email = it.trim() }, label = { Text("user.email") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
            )
            val commitEmail = account?.commitEmail ?: account?.email ?: account?.noreplyEmail
            if (account != null && commitEmail != account.email) {
                Hint(L.settings.gitLab.commitEmailsUse(commitEmail.orEmpty()))
            }
            val changed = name.trim() != state.gitUserName.orEmpty() || email.trim() != state.gitUserEmail.orEmpty()
            Button(
                enabled = changed && name.isNotBlank() && email.contains('@') && state.busy == null,
                onClick = { GitLabManager.setGitIdentity(name, email) }
            ) { Text(L.common.save) }
        }
    }
}

@Composable
private fun ReposCard(state: GitLabManager.State, cardBg: Color, cardBorder: BorderStroke, onClone: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var shown by remember { mutableIntStateOf(PROJECT_PAGE) }
    val q = query.trim()
    val filtered = remember(state.repos, q) {
        if (q.isEmpty()) state.repos
        else state.repos.filter {
            it.fullName.contains(q, true) || it.description?.contains(q, true) == true
        }
    }
    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
        Column(
            Modifier.searchableSetting(SettingsSection.GITLAB, L.settings.gitLab.projects, keywords = "repositories clone")
                .fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.reposLoaded) L.settings.gitLab.projectsCount(state.repos.size) else L.settings.gitLab.projects,
                    fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
                if (state.reposLoading) {
                    CircularProgressIndicator(
                        Modifier.padding(8.dp).size(18.dp).semantics { contentDescription = L.common.loading },
                        strokeWidth = 2.dp
                    )
                } else {
                    IconButton(onClick = GitLabManager::loadRepos) {
                        Icon(Icons.Outlined.Refresh, L.settings.gitLab.reloadProjects, Modifier.size(20.dp))
                    }
                }
            }
            state.reposError?.let {
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (state.repos.isNotEmpty()) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it; shown = PROJECT_PAGE }, singleLine = true,
                    placeholder = { Text(L.settings.gitLab.searchProjects) }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (state.reposLoaded && !state.reposLoading) {
                Hint(L.settings.gitLab.noProjectsYet)
            } else if (state.reposLoading) {
                Hint(L.settings.gitLab.loadingYourProjects)
            }
            filtered.take(shown).forEachIndexed { i, repo ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                RepoRow(repo, ownLogin = state.account?.login, onClone = { onClone(repo.cloneUrl) })
            }
            if (filtered.size > shown) {
                TextButton(onClick = { shown += PROJECT_PAGE }) { Text(L.settings.gitLab.showMoreValue(filtered.size - shown)) }
            } else if (q.isNotEmpty() && filtered.isEmpty()) {
                Hint(L.settings.gitLab.noProjectMatchesQ(q))
            }
        }
    }
}

@Composable
private fun RepoRow(repo: GitLabApi.Repo, ownLogin: String?, onClone: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    Box {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { menu = true }.padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (repo.isPrivate) Icons.Outlined.Lock else Icons.Outlined.Book, null, tint = dim, modifier = Modifier.size(15.dp))
                Text(
                    if (repo.owner.equals(ownLogin, true)) repo.name else repo.fullName,
                    fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                )
                when {
                    repo.visibility == "private" -> Pill(L.common.private, Amber)
                    repo.visibility == "internal" -> Pill(L.settings.gitLab.internalVisibility, MaterialTheme.colorScheme.primary)
                }
                if (repo.isFork) Pill(L.settings.gitLab.fork, MaterialTheme.colorScheme.primary)
                if (repo.isArchived) Pill(L.settings.gitLab.archived, dim)
            }
            repo.description?.let {
                Text(
                    it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            val meta = listOfNotNull(
                if (repo.stars > 0) "★ ${repo.stars}" else null,
                repo.pushedAt?.take(10)?.let { L.settings.gitLab.updatedValue(it) }
            )
            if (meta.isNotEmpty()) Text(meta.joinToString("  ·  "), fontSize = 11.sp, color = dim)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(L.settings.gitLab.cloneAndOpen) },
                leadingIcon = { Icon(Icons.Outlined.CloudDownload, null) },
                onClick = { menu = false; onClone() }
            )
            DropdownMenuItem(
                text = { Text(L.settings.gitLab.openOnGitlab) },
                leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, null) },
                onClick = { menu = false; openUrl(context, repo.htmlUrl) }
            )
            DropdownMenuItem(
                text = { Text(L.settings.gitLab.copyCloneUrl) },
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                onClick = { menu = false; SafeClipboard.copy(context, L.settings.gitLab.copyCloneUrl, repo.cloneUrl) }
            )
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String?, mono: Boolean = false) {
    if (value.isNullOrBlank()) return
    Row(Modifier.semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), modifier = Modifier.width(110.dp))
        Text(value, fontSize = 12.5.sp, fontFamily = if (mono) FontFamily.Monospace else null, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Busy(text: String, onCancel: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp).clearAndSetSemantics { }, strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
        )
        if (onCancel != null) TextButton(onClick = onCancel) { Text(L.common.cancel) }
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
