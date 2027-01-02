package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import ai.antigem.ui.foundation.LocalUiSelectionHost
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable internal fun AcpRecoveryButton(backend:AcpChatBackend?, issue:AcpRepair?=null, menu: Boolean = false){
    var open by remember(backend,issue){mutableStateOf(false)}
    if (menu) AcpLinkRow(Icons.Outlined.Info, L.acp.recoveryTitle, Modifier.testTag("acp-recovery")) { open = true }
    else TextButton(onClick={open=true},modifier=Modifier.testTag("acp-recovery")){
        Text(L.acp.recoveryTitle)
    }
    if(open)AcpRecoverySheet(backend,issue){open=false}
}

@Composable private fun Include(label:String,checked:Boolean,set:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(checked,role=Role.Checkbox,onValueChange=set),
        verticalAlignment=Alignment.CenterVertically){
        Checkbox(checked,onCheckedChange=null)
        Text(label,Modifier.padding(start=8.dp))
    }
}

@Composable internal fun AcpRecoverySheet(backend:AcpChatBackend?,issue:AcpRepair?=null,close:()->Unit){
    val current=backend?.currentConversation?.collectAsState()?.value
    key(backend,current?.id,issue){
        fun snapshot()=backend?.health()?:AcpHealth(if(issue==null)AcpStage.IDLE else AcpStage.SETUP,AcpSubmission.NONE,issue)
        var health by remember{mutableStateOf(snapshot())}
        var selected by remember{mutableStateOf(issue)}
        var query by remember{mutableStateOf("")}
        var preview by remember{mutableStateOf(false)}
        var browsing by remember{mutableStateOf(false)}
        val trace=backend?.trace
        val changes=trace?.changes?.collectAsState()?.value.orEmpty()
        fun back(){
            when{
                preview->preview=false
                browsing->browsing=false
                selected!=null && issue==null->selected=null
                else->close()
            }
        }
        HistorySheet(if(preview)L.acp.recoveryDiagnostic else L.acp.recoveryTitle,false,null,::back){
            val keys=Modifier.onPreviewKeyEvent { event->
                if(event.type==KeyEventType.KeyDown && event.key==Key.Escape){back();true}else false
            }
            when{
                preview->{
                    val clipboard=LocalUiSelectionHost.current
                    var versions by remember{mutableStateOf(false)}
                    var counts by remember{mutableStateOf(false)}
                    var stages by remember{mutableStateOf(false)}
                    var copied by remember{mutableStateOf(false)}
                    val summary=health.summary(selected,versions,counts,if(stages)changes else emptyList())
                    Column(keys.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(L.acp.recoveryExplanation)
                        Include(L.acp.recoveryVersions,versions){versions=it;copied=false}
                        Include(L.acp.recoveryCounts,counts){counts=it;copied=false}
                        if(changes.isNotEmpty())Include(L.acp.recoveryInclude,stages){stages=it;copied=false}
                        SelectionContainer{Text(summary,Modifier.testTag("acp-safe-preview"))}
                        if(copied)Text(L.acp.recoveryCopied,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                    }
                    ProfileRow{
                        TextButton(onClick=::back){Text(L.acp.backToList)}
                        Button(onClick={copied=clipboard.copyText(L.acp.recoveryDiagnostic,summary,sensitive=true)}){
                            Text(L.acp.recoveryCopy)
                        }
                    }
                }
                browsing->{
                    ProfileField(L.acp.recoverySearch,query,"acp-repair-search",limit=128){query=it}
                    val visible=AcpRepair.entries.filter{it.matches(query)}
                    key(query){
                        LazyColumn(keys.weight(1f).fillMaxWidth()){
                            if(visible.isEmpty())item{Text(L.acp.noResults)}
                            items(visible,key={it.name}){repair->
                                TextButton(modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("repair-"+repair.name),
                                    onClick={selected=repair;browsing=false}){
                                    Text(repair.name+" · "+repair.problem(),Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                    TextButton(onClick=::back){Text(L.acp.backToList)}
                }
                else->{
                    val problem=selected?:health.issue
                    Column(keys.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(10.dp)){
                        Text(L.acp.recoveryPassive,style=MaterialTheme.typography.bodySmall)
                        if(backend!=null){
                            val target=runCatching{backend.participant()}.getOrNull()
                            if(target!=null)ProfileLabel(L.acp.target,AcpContent.visible(target.label+" · "+target.host+" · "+target.workspace))
                        }
                        Text(L.acp.recoveryStage+" · "+health.stage.label(),Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                        Text(L.acp.recoveryDelivery+" · "+health.delivery.label())
                        ProfileLabel(L.acp.recoveryVersion,health.app+" / "+health.bridge)
                        if(problem!=null){
                            Text(problem.category+" · "+problem.name,style=MaterialTheme.typography.labelLarge)
                            Text(problem.problem(),Modifier.semantics{heading()},style=MaterialTheme.typography.titleMedium)
                            SelectionContainer{Text(problem.fix())}
                        }else{
                            Text(L.acp.recoveryUnknown,style=MaterialTheme.typography.titleMedium)
                            Text(L.acp.recoveryIntro)
                        }
                        ProfileRow{
                            OutlinedButton(onClick={browsing=true}){Text(L.acp.recoveryMore)}
                            if(backend!=null)TextButton(onClick={selected=null;health=snapshot()}){Text(L.acp.refresh)}
                        }
                        if(trace!=null && current?.readOnly==false){
                            HorizontalDivider()
                            Text(L.acp.recoveryTraceInfo,style=MaterialTheme.typography.bodySmall)
                            if(changes.isEmpty())TextButton(onClick={trace.begin(snapshot().stage)}){Text(L.acp.recoveryTrace)}
                            else{
                                Text(L.acp.recoveryTraceOn,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                                changes.forEach{Text("+${it.ms} ms · "+it.stage.label(),style=MaterialTheme.typography.bodySmall)}
                                TextButton(onClick=trace::clear){Text(L.acp.recoveryErase)}
                            }
                        }
                    }
                    TextButton(onClick={health=snapshot();preview=true},modifier=Modifier.testTag("acp-support")){
                        Text(L.acp.recoveryDiagnostic)
                    }
                }
            }
        }
    }
}

/** An explicit local storage visit. It offers no launch, reattach or
 * receipt check, including when invoked from a remote Settings visit. */
@Composable internal fun AcpStorageSheet(backend:AcpChatBackend,close:()->Unit){
    AcpLocalHistory(backend,{}, {_,_,_->},manageOnly=true,exit=close)
}
