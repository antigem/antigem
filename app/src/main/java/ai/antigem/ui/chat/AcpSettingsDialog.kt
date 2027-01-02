package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable internal fun AcpOptionEditor(
    option:AcpSetting, enabled:Boolean, provisional:Boolean=false,
    change: (JsonPrimitive)->Unit = {}, save:(JsonPrimitive,Boolean)->Unit,
) {
    var choice by remember(option) { mutableStateOf(option.value) }
    var required by remember(option) { mutableStateOf(false) }
    var expanded by remember(option) { mutableStateOf(false) }
    var query by remember(option) { mutableStateOf("") }
    var limit by remember(option) { mutableIntStateOf(32) }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (option.legacy) L.acp.legacyMode else option.name,style=MaterialTheme.typography.titleMedium)
                Text(listOf(option.category,option.id).filter { it.isNotEmpty() }.joinToString(" · "),
                    style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
            }
            when(option.type){
                "boolean" -> Switch(checked=choice?.booleanOrNull==true,onCheckedChange={
                    choice=JsonPrimitive(it); expanded=true
                },enabled=enabled)
                "select" -> TextButton(enabled=enabled,onClick={expanded=!expanded}){Text(option.current.take(48))}
            }
        }
        if(option.description.isNotBlank())Text(option.description,style=MaterialTheme.typography.bodySmall)
        if (!option.writable) Text(L.acp.unknownControl)
        else {
            if (option.type=="boolean"&&!option.legacy) TextButton(enabled=enabled,onClick={expanded=!expanded}) {
                Text(L.acp.optionCurrent + " · " + option.current)
            }
            if (expanded) {
                if(option.choices.size>10) ProfileField(L.acp.settingsSearch,query,limit=256) {query=it;limit=32}
                val matches=remember(option,query){
                    option.choices.filter{ c -> listOf(c.name,c.id,c.groupName,c.description).any { it.contains(query,true) } }
                }
                matches.take(limit).forEachIndexed { i,v ->
                    if (v.group.isNotBlank() && matches.getOrNull(i-1)?.group!=v.group) {
                        Text(v.groupName,style=MaterialTheme.typography.titleSmall)
                    }
                    FilterChip(choice?.content==v.id,{choice=JsonPrimitive(v.id)},label={Text(v.name)},enabled=enabled)
                    if(v.description.isNotBlank())Text(v.description,style=MaterialTheme.typography.bodySmall)
                }
                if (limit<matches.size)TextButton(onClick={limit+=32}) {Text(L.acp.more)}
                val value=choice
                if (value!=null&&option.allows(value)) {
                    Column(Modifier.fillMaxWidth()) {
                        if (!provisional) Button(enabled=enabled&&value!=option.value,onClick={change(value)}) {
                            Text(L.acp.sessionOnly)
                        }
                        if(!option.legacy) {
                            FilterChip(required,{required=!required},label={Text(L.acp.required)},enabled=enabled)
                            TextButton(enabled=enabled,onClick={save(value,required)}) {
                                Text(if (provisional) L.acp.apply else L.acp.profileDefaults)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun AcpSettingsDialog(backend:AcpChatBackend) {
    val scope=rememberCoroutineScope()
    val state by backend.controls.collectAsState()
    val changing by backend.settingsBusy.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    var commands by remember { mutableStateOf(state.options.isEmpty() && state.commands.isNotEmpty()) }
    var query by remember(commands) { mutableStateOf("") }
    var info by remember { mutableStateOf<String?>(null) }
    val revision=state.revision
    fun close(){backend.settingsOpen.value=false}
    fun request(success:String?=null,job:suspend ()->Unit){
        info=null
        scope.launch {
            try {job();info=success}
            catch(e:CancellationException){throw e}
            catch(e:AcpFailure){info=if(e.reason=="settings"||e.reason=="stale") L.acp.controlsChanged else L.acp.controlsRejected}
            catch(_:Exception){info=L.acp.controlsRejected}
        }
    }
    if (state.options.isEmpty() && state.commands.isEmpty() && state.missing.isEmpty() &&
        state.ignored.isEmpty() && !state.held && !changing && info == null) {
        AlertDialog(onDismissRequest = ::close,
            title = { Text(L.acp.controls) },
            text = { Text(L.acp.noSessionControls) },
            confirmButton = { TextButton(onClick = ::close) { Text(L.common.done) } })
        return
    }
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.padding(12.dp).widthIn(max=680.dp).fillMaxWidth().heightIn(max=760.dp).fillMaxHeight().imePadding(),
            shape=MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                AcpHeading(L.acp.controls, true, ::close)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!commands, { commands = false }, modifier = Modifier.weight(1f),
                        label = { Text(L.acp.options + " · " + state.options.size) })
                    FilterChip(commands, { commands = true }, modifier = Modifier.weight(1f),
                        label = { Text(L.acp.commands + " · " + state.commands.size) })
                }
                if (changing) LinearProgressIndicator(Modifier.fillMaxWidth())
                info?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                if (query.isNotEmpty() || (if (commands) state.commands.isNotEmpty() else state.options.isNotEmpty()))
                    ProfileField(if (commands) L.acp.commandSearch else L.acp.settingsSearch, query, limit = 256) { query = it }
                val settings=remember(state,query){state.options.filter{it.matches(query)}}
                val actions=remember(state,query){state.commands.filter{it.name.contains(query.removePrefix("/"),true)||it.description.contains(query,true)}}
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if (state.missing.isNotEmpty()) item {
                        Text(L.acp.controlsMissing+" · "+state.missing.joinToString())
                    }
                    if(state.ignored.isNotEmpty()) item {
                        Text(if(state.held)L.acp.controlsRequired else L.acp.controlsIgnored,
                            color=if(state.held)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        state.ignored.forEach { pref ->
                            val id=pref.field("configId")
                            val actual=state.options.firstOrNull{it.id==id}?.current?:L.acp.notOffered
                            Text(id+" · "+(pref["value"]?:pref["choice"])+" → "+actual)
                        }
                        if(state.held) TextButton(enabled=!streaming&&!changing,onClick={
                            request { backend.changeSetting(revision) }
                        }){Text(L.acp.acceptSettings)}
                    }
                    if (!commands) {
                        if (settings.isEmpty())item {Text(if (state.options.isEmpty()) L.acp.noControls else L.acp.noMatches)}
                        items(settings,key={it.id}){option ->
                            AcpGroup {
                                Box(Modifier.padding(16.dp)) {
                                    AcpOptionEditor(option,!streaming&&!changing,
                                        change={value -> request {backend.changeSetting(revision,option,value)}},
                                        save={value,required -> request(L.acp.optionsSaved) {backend.saveSetting(revision,option,value,required)}})
                                }
                            }
                        }
                    }else{
                        if(actions.isEmpty())item {Text(if(state.commands.isEmpty())L.acp.noCommands else L.acp.noMatches)}
                        items(actions,key={"command/"+it.name}){cmd ->
                            AcpGroup {
                                Box(Modifier.padding(16.dp)) {
                                    CommandEditor(cmd,!streaming&&!changing&&!state.held){args,literal ->
                                        if(backend.runCommand(cmd,args,revision,literal)) close() else info=L.acp.commandChanged
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun CommandEditor(command:AcpCommand,enabled:Boolean,send:(String,Boolean)->Unit) {
    var open by remember(command) { mutableStateOf(false) }
    var literal by remember(command) { mutableStateOf(false) }
    var input by remember(command) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        TextButton(onClick={open=!open}){Text("/"+command.name)}
        Text(command.description,style=MaterialTheme.typography.bodySmall)
        if(open) {
            Text(L.acp.commandNotice)
            if (command.argument) ProfileField(command.hint.ifBlank {L.acp.commandInput},input,lines=6,limit=63000){input=it}
            FilterChip(literal,{literal=!literal},label={Text(L.acp.literalText)})
            ProfileLabel(L.acp.commandPreview,(if(literal)" " else "")+command.text(input))
            Button(enabled=enabled,onClick={send(input,literal)}){Text(L.acp.agentDestination)}
        }
    }
}
