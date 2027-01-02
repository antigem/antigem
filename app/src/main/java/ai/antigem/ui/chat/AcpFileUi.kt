package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal fun fileIssue(e:Exception)=when((e as? AcpFailure)?.reason) {
    "file_scope"->L.acp.filePrivate
    "file_editor","file_revision","stale"->L.acp.fileChanged
    "file_uri"->L.acp.fileExternal
    "file_unsaved"->L.acp.fileUnsaved
    "file_conflict"->L.acp.fileConflict
    "file_open"->L.acp.fileRemoveOpen
    "file_draft_conflict"->L.acp.fileDraftConflict
    "file_format"->L.acp.fileUnsupported
    "file_locked"->L.acp.fileLocked
    "file_uncertain"->L.acp.fileUncertain
    "storage"->L.acp.fileNoSpace
    "capacity","limit"->L.acp.fileLimitHint
    else->L.acp.fileUnavailable
}

@Composable internal fun FileRequest(
    requests:AcpDecisions,d:AcpDecision,busy:Boolean,act:(suspend ()->Unit)->Unit,
) {
    val read=d.kind=="file_read"
    val service=requests.files
    var preview by remember(d.ticket){mutableStateOf<AcpFileReview?>(null)}
    var draft by remember(d.ticket){mutableStateOf(false)}
    Text(if(read)L.acp.fileRead else L.acp.fileWrite,style=MaterialTheme.typography.titleMedium)
    Text(if(read)L.acp.fileReadHint else L.acp.fileWriteHint)
    if(read){
        val first=d.start?:1L
        ProfileLabel(L.acp.fileRange,when(val count=d.limit) {
            null -> "$first "+L.acp.fileLast
            0L -> "∅"
            1L -> "$first"
            else -> "$first–"+(first+count-1)
        })
        val dirty=runCatching{AcpEditors.get(d.path)?.dirty==true}.getOrDefault(false)
        if(dirty||draft)FilterChip(draft,{preview=null;draft=!draft},enabled=!busy,label={Text(L.acp.fileIncludeDraft)})
    }
    OutlinedButton(enabled=!busy,onClick={act{preview=null;preview=service.preview(d,draft)}},
        modifier=Modifier.testTag("acpFileInspect")){Text(L.acp.filePreview)}
    preview?.let{review->
        FileReviewView(review,busy){extra->
            act{
                preview=null
                service.apply(review,extra)
            }
        }
    }
}

@Composable private fun ReviewPage(text:String) {
    val pages=remember(text){AcpFileDiff.pages(text)}
    var page by remember(text){mutableIntStateOf(0)}
    if(pages.isEmpty())Text(L.acp.fileNone)
    else{
        if(pages.size>1)ProfileRow {
            TextButton(onClick={page--},enabled=page>0){Text(L.acp.formPrevious)}
            Text(L.acp.filePage+" · "+(page+1)+"/"+pages.size)
            TextButton(onClick={page++},enabled=page<pages.lastIndex){Text(L.acp.formNext)}
        }
        Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceContainerHigh){
            SelectionContainer {
                Text(pages[page],fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall,
                    modifier=Modifier.fillMaxWidth().padding(10.dp).semantics{ liveRegion=LiveRegionMode.Polite })
            }
        }
    }
}

@Composable private fun FileReviewView(review:AcpFileReview,busy:Boolean,confirm:(Boolean)->Unit) {
    val v=review.view
    val read=review.decision?.kind=="file_read"
    var extra by remember(v.review){mutableStateOf(false)}
    var display by remember(v.review){mutableIntStateOf(0)}
    HorizontalDivider()
    ProfileLabel(L.acp.fileOwner,AcpFileDiff.visible(v.path))
    if(read)ProfileLabel(L.acp.fileSource,if(v.source=="editor")L.acp.fileEditor else L.acp.fileDisk)
    ProfileLabel(L.acp.fileEncoding,v.encoding+" · "+L.acp.fileEndings+" · "+v.endings)
    ProfileLabel(L.acp.fileRevision,v.revision)
    if(read)ReviewPage(remember(v){AcpFileDiff.visible(v.read)})
    else{
        Text(when{
            v.removal->L.acp.fileUndoCreate
            v.create->L.acp.fileCreate
            else->L.acp.fileReplace
        },style=MaterialTheme.typography.titleSmall)
        ProfileRow {
            listOf(L.acp.fileEffect,L.acp.fileBefore,L.acp.fileAfter).forEachIndexed { i,label ->
                FilterChip(display==i,{display=i},label={Text(label)})
            }
        }
        val data=remember(v,display){when(display){
            1->AcpFileDiff.visible(v.before)
            2->AcpFileDiff.visible(v.after)
            else->AcpFileDiff.hunk(v.before,v.after)
        }}
        if(display==0 && data.isEmpty() && !v.create)Text(L.acp.fileNoChanges) else ReviewPage(data)
    }
    if(v.sensitive){
        Text(L.acp.fileHighImpact,color=MaterialTheme.colorScheme.error)
        FilterChip(extra,{extra=!extra},enabled=!busy,label={Text(L.acp.confirmAction)})
    }
    Button(onClick={confirm(extra)},enabled=!busy&&(!v.sensitive||extra),modifier=Modifier.testTag("acpFileConfirm")){
        Text(when{
            read->L.acp.fileShare
            v.removal->L.acp.fileUndoCreate
            v.undo->L.acp.fileUndo
            else->L.acp.fileApply
        })
    }
}

@Composable internal fun FileAccessButton(requests:AcpDecisions){
    val box by requests.inbox.collectAsState()
    val model=box?:return
    var open by remember(requests){mutableStateOf(false)}
    val last by requests.files.status.collectAsState()
    if(model.filesRead||model.filesWrite)AcpLinkRow(Icons.Outlined.FolderOpen, L.acp.fileAccess) { open = true }
    last?.let{status->
        val label=when(status){
            "recovered"->L.acp.fileRecovered
            "applied"->L.acp.fileSaved
            "unchanged"->L.acp.fileNoChanges
            else->fileIssue(AcpFailure(status))
        }
        TextButton(onClick={requests.files.status.value=null;open=true}){
            Text(label,modifier=Modifier.widthIn(max=270.dp).semantics {liveRegion=LiveRegionMode.Polite})
        }
    }
    if(open)FileControls(requests,model){open=false}
}

@Composable private fun FileControls(requests:AcpDecisions,box:AcpInbox,close:()->Unit){
    val scope=rememberCoroutineScope()
    val files=requests.files
    var paths by remember{mutableStateOf(emptyList<String>())}
    var path by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var review by remember{mutableStateOf<AcpFileReview?>(null)}
    var result by remember{mutableStateOf<String?>(null)}
    var issue by remember{mutableStateOf<String?>(null)}
    fun act(job:suspend ()->Unit){
        if(busy)return
        busy=true;issue=null;result=null
        scope.launch{
            try{job()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=fileIssue(e)}
            finally{busy=false}
        }
    }
    LaunchedEffect(box.filesWrite){if(box.filesWrite)act{paths=files.changes()}}
    AlertDialog(onDismissRequest=close,title={Text(L.acp.fileAccess)},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            ProfileLabel(L.acp.target,box.host+" · "+AcpContent.visible(box.workspace))
            Text(L.acp.filePolicy)
            for(choice in listOf("read","write")){
                if(if(choice=="read")box.filesRead else box.filesWrite)
                    OutlinedButton(enabled=!busy,onClick={
                        act{files.withdraw(choice);review=null;result=L.acp.fileRevoked}
                    }){Text(L.acp.fileClose+" · "+if(choice=="read")L.acp.fileRead else L.acp.fileWrite)}
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            issue?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            result?.let{Text(it,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
            if(box.filesWrite){
                HorizontalDivider()
                Text(L.acp.fileCheckpoint,style=MaterialTheme.typography.titleMedium)
                Text(L.acp.fileRestoreHint)
                if(paths.isEmpty())Text(L.acp.fileCheckpointsEmpty)
                paths.take(32).forEach{item->TextButton(enabled=!busy,onClick={path=item;review=null}){
                    Text(AcpContent.visible(item))
                }}
                ProfileField(L.acp.fileOwner,path){if(!busy){path=it;review=null}}
                OutlinedButton(enabled=!busy&&path.isNotBlank(),onClick={
                    act{review=null;review=files.checkpoint(path)}
                }){Text(L.acp.fileRollback)}
                review?.let{item->FileReviewView(item,busy){extra->
                    act{
                        review=null
                        val done=files.apply(item,extra)
                        result=if(done.outcome=="recovered")L.acp.fileRecovered else L.acp.fileSaved
                        path="";paths=files.changes()
                    }
                }}
                Text(L.acp.fileUnmapped,style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={TextButton(onClick=close){Text(L.acp.close)}})
}
