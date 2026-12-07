package ai.antigem.ui.dot

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ai.antigem.data.dot.DotCore
import ai.antigem.data.dot.DotMode
import ai.antigem.data.dot.DotProfile
import ai.antigem.data.dot.DotResponsibility
import ai.antigem.data.teams.TeamCore
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.components.AgentPicker
import ai.antigem.ui.components.label
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Dot's own page: profile, responsibilities, activity. A top-level native screen like Teams. */
@Composable
fun DotScreen(vm: ChatViewModel, onClose: () -> Unit, onShowChat: () -> Unit) {
    val version by TeamCore.version.collectAsState()
    val profile by DotCore.profile.collectAsState()
    val responsibilities by DotCore.responsibilities.collectAsState()
    LaunchedEffect(version) { DotCore.reload() }

    var tab by rememberSaveable { mutableStateOf(0) }
    val pager = rememberPagerState(initialPage = tab) { 3 }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage) { tab = pager.currentPage }
    val wantedTab by DotNav.tab.collectAsState()
    LaunchedEffect(wantedTab) {
        val t = wantedTab ?: return@LaunchedEffect
        if (t in 0..2) scope.launch { pager.animateScrollToPage(t) }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            DotTopBar(title = profile.name, onBack = onClose)
            TabRow(selectedTabIndex = pager.currentPage) {
                listOf("Profile", "Responsibilities", "Activity").forEachIndexed { i, label ->
                    Tab(selected = pager.currentPage == i, onClick = { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(label) })
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
                when (page) {
                    0 -> DotProfileEditor(vm, profile, version)
                    1 -> DotResponsibilitiesList(responsibilities, version)
                    2 -> DotActivityFeed(version)
                }
            }
        }
    }
}

@Composable
private fun DotTopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DotProfileEditor(vm: ChatViewModel, profile: DotProfile, version: Long) {
    val enabled by vm.enabledAgents.collectAsState()
    var name by remember(profile.id, version) { mutableStateOf(profile.name) }
    var personality by remember(profile.id, version) { mutableStateOf(profile.personality) }
    var instructions by remember(profile.id, version) { mutableStateOf(profile.instructions) }
    var goals by remember(profile.id, version) { mutableStateOf(profile.goals) }
    var communicationStyle by remember(profile.id, version) { mutableStateOf(profile.communicationStyle) }
    var memoryPreferences by remember(profile.id, version) { mutableStateOf(profile.memoryPreferences) }
    var operatingMode by remember(profile.id, version) { mutableStateOf(profile.operatingMode) }
    var defaultAgent by remember(profile.id, version) { mutableStateOf(profile.defaultAgent) }
    var model by remember(profile.id, version) { mutableStateOf(profile.model) }
    var savedMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding()) {
        Text("Identity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = personality, onValueChange = { personality = it }, label = { Text("Personality") }, modifier = Modifier.fillMaxWidth().height(80.dp))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = instructions, onValueChange = { instructions = it }, label = { Text("System instructions") }, modifier = Modifier.fillMaxWidth().height(120.dp))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = goals, onValueChange = { goals = it }, label = { Text("Goals") }, modifier = Modifier.fillMaxWidth().height(80.dp))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = communicationStyle, onValueChange = { communicationStyle = it }, label = { Text("Communication style") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = memoryPreferences, onValueChange = { memoryPreferences = it }, label = { Text("Memory preferences") }, modifier = Modifier.fillMaxWidth().height(80.dp))
        Spacer(Modifier.height(16.dp))

        Text("Agent", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text("Which agent Dot runs on. Changes persist and take effect on the next task.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        AgentPicker(selected = defaultAgent, onSelect = { defaultAgent = it }, agents = enabled)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model (blank = agent default)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))

        Text("Autonomy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        DotModeSelector(selected = operatingMode) { operatingMode = it }
        Spacer(Modifier.height(8.dp))
        Text(when (operatingMode) {
            DotMode.OBSERVER -> "Observer: Dot watches and reports, but cannot start or schedule work."
            DotMode.AUTONOMOUS -> "Autonomous: Dot can start and schedule work within its access ceiling, asking for approval on sensitive actions."
            else -> "Assistant: Dot can start work you approve, but won't schedule responsibilities on its own."
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = {
                scope.launch {
                    val draft = DotProfile(
                        name = name, personality = personality, instructions = instructions, goals = goals,
                        communicationStyle = communicationStyle, memoryPreferences = memoryPreferences,
                        operatingMode = operatingMode, defaultAgent = defaultAgent, model = model
                    )
                    val result = DotCore.saveProfile(draft)
                    result.fold(onSuccess = { savedMsg = "Saved" }, onFailure = { savedMsg = it.message ?: "Error" })
                }
            }) { Text("Save") }
            savedMsg?.let { msg ->
                Spacer(Modifier.width(8.dp))
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DotModeSelector(selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DotMode.all.forEach { mode ->
            val label = when (mode) {
                DotMode.OBSERVER -> "Observer"
                DotMode.AUTONOMOUS -> "Autonomous"
                else -> "Assistant"
            }
            val isSelected = mode == selected
            Text(
                text = label,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(mode) }
                    .padding(vertical = 12.dp, horizontal = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DotResponsibilitiesList(responsibilities: List<DotResponsibility>, version: Long) {
    var showAdd by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        if (responsibilities.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No responsibilities yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("Give Dot an ongoing job: monitor a project, research a topic, track a goal, or run recurring work.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { showAdd = true }) { Text("Add a responsibility") }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp)) {
                items(responsibilities, key = { it.id }) { r ->
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(r.instructions, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                r.schedule?.let { Text("Schedule: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            IconButton(onClick = { DotCore.removeResponsibility(r.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Remove responsibility", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        androidx.compose.material3.ExtendedFloatingActionButton(
            onClick = { showAdd = true },
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            text = { Text("New") },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)
        )
    }
    if (showAdd) DotResponsibilityDialog(onDismiss = { showAdd = false }, onCreate = { draft ->
        DotCore.saveResponsibility(draft)
        showAdd = false
    })
}

@Composable
private fun DotResponsibilityDialog(onDismiss: () -> Unit, onCreate: (DotResponsibility) -> Unit) {
    val profile by DotCore.profile.collectAsState()
    var title by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    var schedule by remember { mutableStateOf("") }
    AlertDialog(
        onDismiss = onDismiss,
        title = { Text("New responsibility") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = instructions, onValueChange = { instructions = it }, label = { Text("Instructions") }, modifier = Modifier.fillMaxWidth().height(120.dp))
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = schedule, onValueChange = { schedule = it }, label = { Text("Schedule (e.g. daily 09:00, weekdays 09:00, every 3h) — blank = no schedule") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("Agent: ${profile.defaultAgent.label()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = profile
                val draft = DotResponsibility(
                    id = "", title = title, instructions = instructions, schedule = schedule.trim().ifBlank { null },
                    permissionMode = p.operatingMode, agent = p.defaultAgent
                )
                onCreate(draft)
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DotActivityFeed(version: Long) {
    val activity = remember(version) { if (TeamCore.attached) TeamCore.activity(300) else emptyList() }
    LazyColumn(Modifier.fillMaxSize()) {
        items(activity) { (at, text) ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(at)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun AlertDialog(
    onDismiss: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit
) {
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss, title = title, text = text, confirmButton = confirmButton, dismissButton = dismissButton)
}
