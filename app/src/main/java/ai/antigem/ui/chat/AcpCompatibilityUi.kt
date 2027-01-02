package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun CompatibilityButton(backend:AcpChatBackend){
    val current by backend.currentConversation.collectAsState()
    val chat=current?.id ?: return
    var open by remember(chat){mutableStateOf(false)}
    AcpLinkRow(Icons.Outlined.Checklist, L.acp.compatibility, Modifier.testTag("acp-compatibility")) { open = true }
    if(open)key(chat){CompatibilitySheet(backend,chat){open=false}}
}

@Composable private fun CompatibilitySheet(backend:AcpChatBackend,chat:String,close:()->Unit){
    val scope=rememberCoroutineScope()
    var report by remember{mutableStateOf<AcpCompatibility?>(null)}
    var selected by remember{mutableStateOf<AcpDisplayRule?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    val owner=remember(chat){runCatching{backend.participant()}.getOrNull()}
    fun refresh(rule:AcpDisplayRule?=null){
        if(busy)return
        busy=true
        error=null
        selected=null
        scope.launch {
            try {report=backend.compatibility(chat,report,rule)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){report=null;error=L.acp.compatFailed}
            finally{busy=false}
        }
    }
    LaunchedEffect(chat){refresh()}
    // Never leave an expired scalar on screen. A fresh inspection is manual.
    LaunchedEffect(report){
        val snapshot=report?:return@LaunchedEffect
        val until=snapshot.mappings.filter{it.enabled}.minOfOrNull{it.expires}?:return@LaunchedEffect
        delay((until-System.currentTimeMillis()).coerceIn(0L,1800000L))
        if(report===snapshot){
            selected=null
            report=null
            error=L.acp.compatFailed
        }
    }
    HistorySheet(L.acp.compatibility,busy,error,close){
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            owner?.let{ProfileLabel(L.acp.target,AcpContent.visible(it.label+" · "+it.host+" · "+it.account+" · v"+it.dialect))}
            Text(L.acp.compatIntro)
            report?.let { data ->
                ProfileLabel(L.acp.compatNegotiated,data.capabilities.joinToString("\n"))
                ProfileLabel(L.acp.compatFlags,data.flags.joinToString(" ")+" · "+L.acp.compatWithheld+" "+data.unknownFlags)
                Text(L.acp.compatIgnored+" · "+data.ignored+" / "+data.rejected)
                Text(L.acp.compatUnknown+" · "+data.unknownUpdates+" / "+data.unknownOptions+" / "+data.missing)
                Text(L.acp.compatOpaque+" · "+data.opaque)
                Text(L.acp.compatUnsupported+" · "+data.unsupported)
                if(data.degraded.isNotEmpty())Text(data.degraded.joinToString("\n"),color=MaterialTheme.colorScheme.error)
                HorizontalDivider()
                Text(L.acp.compatDisplay,style=MaterialTheme.typography.titleMedium)
                Text(L.acp.compatLimit)
                if(data.mappings.isEmpty())Text(L.acp.compatNone)
                data.mappings.forEach { rule ->
                    ProfileLabel(rule.method,rule.field+" · v"+rule.version)
                    if(rule.enabled){
                        Text(rule.last.ifBlank{L.acp.compatWaiting})
                        TextButton(enabled=!busy,onClick={refresh(rule)}){Text(L.acp.compatDisable)}
                    }else OutlinedButton(enabled=!busy,onClick={selected=rule},modifier=Modifier.testTag("review-"+rule.method)){
                        Text(L.acp.compatReview)
                    }
                }
            }
        }
        TextButton(enabled=!busy,onClick={refresh()}){Text(L.acp.refresh)}
    }
    selected?.let{rule->
        AlertDialog(onDismissRequest={selected=null},title={Text(L.acp.compatReview)},
            text={Text(rule.method+" · "+rule.field+" · v"+rule.version+"\n"+L.acp.compatLimit)},
            confirmButton={TextButton(enabled=!busy,onClick={refresh(rule)}){Text(L.acp.compatEnable)}},
            dismissButton={TextButton(onClick={selected=null}){Text(L.common.cancel)}})
    }
}
