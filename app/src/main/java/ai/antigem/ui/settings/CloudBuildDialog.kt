package ai.antigem.ui.settings

import ai.antigem.data.androiddev.AndroidDevManager
import ai.antigem.data.github.CloudBuildManager
import ai.antigem.data.github.CloudBuildManager.Kind
import ai.antigem.data.github.CloudBuildManager.Status
import ai.antigem.data.github.GitHubManager
import ai.antigem.i18n.L
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.icons.LucideIcons
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Settings → GitHub → Cloud build: pick a project folder, let AntiGem detect its type, and build it on GitHub Actions.
 * The build keeps running (and is shown again) when the dialog is closed and opened later.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudBuildDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        CloudBuildManager.init(context)
        AndroidDevManager.init(context)
    }
    val st by CloudBuildManager.state.collectAsState()
    var projects by remember { mutableStateOf<List<String>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var detected by remember { mutableStateOf<CloudBuildManager.Detected?>(null) }
    var kind by remember { mutableStateOf<Kind?>(null) }
    var repoName by remember { mutableStateOf("") }
    var privateRepo by remember { mutableStateOf(true) }
    var replaceWorkflow by remember { mutableStateOf(false) }
    var inspectError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { projects = CloudBuildManager.listProjects() }
    LaunchedEffect(selected) {
        val dir = selected ?: return@LaunchedEffect
        detected = null; inspectError = null
        CloudBuildManager.inspect(dir)
            .onSuccess {
                detected = it
                kind = it.kind
                replaceWorkflow = false
                repoName = dir.substringAfterLast('/').lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-').ifBlank { "project" }
            }
            .onFailure { inspectError = it.message }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.92f),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(LucideIcons.Cloud, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(L.settings.cloudBuild.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(L.settings.cloudBuild.subtitle, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                    IconButton(onClick = onDismiss) { Icon(LucideIcons.X, L.common.dismiss) }
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (st.running || st.finished) {
                        ProgressContent(st, onNewBuild = { CloudBuildManager.reset() })
                    } else {
                        Text(L.settings.cloudBuild.projectFolder, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        val list = projects
                        when {
                            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            list.isEmpty() -> Text(L.settings.cloudBuild.noProjects, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                            else -> Column {
                                list.forEach { path ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { selected = path }.padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(selected = selected == path, onClick = { selected = path })
                                        Column(Modifier.weight(1f)) {
                                            Text(path.substringAfterLast('/'), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        inspectError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.5.sp) }
                        val det = detected
                        if (selected != null && det == null && inspectError == null) {
                            Text(L.settings.cloudBuild.loading, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                        if (det != null) {
                            HorizontalDivider()
                            Text(L.settings.cloudBuild.projectType, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            if (det.kind == null) Text(L.settings.cloudBuild.typeNotDetected, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Kind.entries.forEach { k ->
                                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                                }
                            }
                            Text(L.settings.cloudBuild.repository, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            if (det.origin == null) {
                                Text(L.settings.cloudBuild.repoCreated, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                                OutlinedTextField(
                                    value = repoName, onValueChange = { repoName = it.filter { c -> c.isLetterOrDigit() || c in "._-" } },
                                    label = { Text(L.settings.cloudBuild.newRepoName) }, singleLine = true, modifier = Modifier.fillMaxWidth()
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(L.settings.cloudBuild.privateRepo, Modifier.weight(1f), fontSize = 14.sp)
                                    Switch(checked = privateRepo, onCheckedChange = { privateRepo = it })
                                }
                            } else {
                                Text(L.settings.cloudBuild.repoUsed(det.origin), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                            }
                            if (det.hasWorkflow) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(L.settings.cloudBuild.replaceWorkflow, Modifier.weight(1f), fontSize = 14.sp)
                                    Switch(checked = replaceWorkflow, onCheckedChange = { replaceWorkflow = it })
                                }
                            }
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.error.copy(alpha = 0.08f)) {
                                Text(L.settings.cloudBuild.uploadWarning, Modifier.padding(12.dp), fontSize = 12.5.sp)
                            }
                            Button(
                                onClick = { CloudBuildManager.start(selected!!, kind!!, det, repoName, privateRepo, replaceWorkflow) },
                                enabled = kind != null && (det.origin != null || repoName.isNotBlank()),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(LucideIcons.Rocket, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.cloudBuild.startBuild)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgressContent(st: CloudBuildManager.State, onNewBuild: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)

    st.dir?.let { Text(it, fontSize = 11.5.sp, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis) }

    // the app's own steps
    st.steps.forEach { step ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusIcon(step.status)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(step.title, fontSize = 14.sp, fontWeight = if (step.status == Status.RUNNING) FontWeight.SemiBold else FontWeight.Normal)
                step.detail?.let { Text(it, fontSize = 11.5.sp, color = dim, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            }
        }
    }

    // GitHub's own jobs and steps
    if (st.jobs.isNotEmpty()) {
        HorizontalDivider()
        st.jobs.forEach { job ->
            Text(job.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            job.steps.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                    StatusIcon(remoteStatus(s.status, s.conclusion), small = true)
                    Spacer(Modifier.width(10.dp))
                    Text(s.name, fontSize = 12.5.sp, color = if (s.conclusion == "skipped") dim else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    if (st.running) {
        OutlinedButton(onClick = { CloudBuildManager.cancel() }, modifier = Modifier.fillMaxWidth()) { Text(L.settings.cloudBuild.cancelBuild) }
    }

    if (st.finished) {
        HorizontalDivider()
        val ok = st.conclusion == "success"
        val cancelled = st.conclusion == "cancelled"
        Text(
            when { ok -> L.settings.cloudBuild.buildSucceeded; cancelled -> L.settings.cloudBuild.buildCancelled; else -> L.settings.cloudBuild.buildFailed },
            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (ok) QuotaGreen else MaterialTheme.colorScheme.error
        )
        st.error?.let { Text(it, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error) }

        if (ok) {
            st.outputDir?.let { Text(L.settings.cloudBuild.savedIn(it), fontSize = 11.5.sp, color = dim) }
            if (GitHubManager.remote) Text(L.settings.cloudBuild.onTheServer, fontSize = 11.5.sp, color = dim)
            Text(L.settings.cloudBuild.outputFiles, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (st.outputs.isEmpty()) Text(L.settings.cloudBuild.noOutputFiles, fontSize = 12.5.sp, color = dim)
            st.outputs.forEach { path ->
                val rel = st.outputDir?.let { path.removePrefix("$it/") } ?: path
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rel, Modifier.weight(1f), fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (path.endsWith(".apk") && !GitHubManager.remote) {
                        Button(onClick = { AndroidDevManager.installApk(path) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                            Icon(LucideIcons.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(L.settings.cloudBuild.install, fontSize = 13.sp)
                        }
                    } else {
                        IconButton(onClick = { clipboard.setText(AnnotatedString(path)) }) { Icon(LucideIcons.Copy, L.settings.cloudBuild.copyPath, Modifier.size(18.dp)) }
                    }
                }
            }
        } else if (st.failedLog.isNotEmpty()) {
            Text(L.settings.cloudBuild.failedLog, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)) {
                Box(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(st.failedLog.joinToString("\n"), fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp)
                }
            }
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(st.failedLog.joinToString("\n"))) }) {
                Icon(LucideIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.cloudBuild.copyLog)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            st.runUrl?.let { url ->
                OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                    Icon(LucideIcons.ExternalLink, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.cloudBuild.openOnGithub)
                }
            }
            Button(onClick = onNewBuild) { Text(L.settings.cloudBuild.newBuild) }
        }
    } else {
        st.runUrl?.let { url ->
            OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                Icon(LucideIcons.ExternalLink, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.cloudBuild.openOnGithub)
            }
        }
    }
}

private fun remoteStatus(status: String, conclusion: String?): Status = when {
    status == "completed" && conclusion == "success" -> Status.DONE
    status == "completed" && (conclusion == "failure" || conclusion == "cancelled" || conclusion == "timed_out") -> Status.FAILED
    status == "in_progress" -> Status.RUNNING
    else -> Status.PENDING
}

@Composable
private fun StatusIcon(status: Status, small: Boolean = false) {
    val size = if (small) 16.dp else 20.dp
    when (status) {
        Status.DONE -> Icon(LucideIcons.CircleCheck, null, tint = QuotaGreen, modifier = Modifier.size(size))
        Status.FAILED -> Icon(LucideIcons.CircleAlert, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(size))
        Status.RUNNING -> CircularProgressIndicator(Modifier.size(size - 2.dp), strokeWidth = 2.dp)
        Status.PENDING -> Icon(LucideIcons.Circle, null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), modifier = Modifier.size(size))
    }
}
