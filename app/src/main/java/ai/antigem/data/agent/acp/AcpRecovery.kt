package ai.antigem.data.agent.acp

import ai.antigem.i18n.L
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Only trusted, local language keys. Never use an agent error as advice. */
internal enum class AcpRepair(val problem:()->String,val fix:()->String) {
    R01({L.acp.problem01},{L.acp.repair01}),
    R02({L.acp.problem02},{L.acp.repair02}),
    R03({L.acp.problem03},{L.acp.repair03}),
    R04({L.acp.problem04},{L.acp.repair04}),
    R05({L.acp.problem05},{L.acp.repair05}),
    R06({L.acp.problem06},{L.acp.repair06}),
    R07({L.acp.problem07},{L.acp.repair07}),
    R08({L.acp.problem08},{L.acp.repair08}),
    R09({L.acp.problem09},{L.acp.repair09}),
    R10({L.acp.problem10},{L.acp.repair10}),
    R11({L.acp.problem11},{L.acp.repair11}),
    R12({L.acp.problem12},{L.acp.repair12}),
    R13({L.acp.problem13},{L.acp.repair13}),
    R14({L.acp.problem14},{L.acp.repair14}),
    R15({L.acp.problem15},{L.acp.repair15}),
    R16({L.acp.problem16},{L.acp.repair16}),
    R17({L.acp.problem17},{L.acp.repair17}),
    R18({L.acp.problem18},{L.acp.repair18}),
    R19({L.acp.problem19},{L.acp.repair19}),
    R20({L.acp.problem20},{L.acp.repair20}),
    R21({L.acp.problem21},{L.acp.repair21}),
    R22({L.acp.problem22},{L.acp.repair22}),
    R23({L.acp.problem23},{L.acp.repair23}),
    R24({L.acp.problem24},{L.acp.repair24}),
    R25({L.acp.problem25},{L.acp.repair25}),
    R26({L.acp.problem26},{L.acp.repair26}),
    R27({L.acp.problem27},{L.acp.repair27}),
    R28({L.acp.problem28},{L.acp.repair28}),
    R29({L.acp.problem29},{L.acp.repair29}),
    R30({L.acp.problem30},{L.acp.repair30}),
    R31({L.acp.problem31},{L.acp.repair31}),
    R32({L.acp.problem32},{L.acp.repair32}),
    R33({L.acp.problem33},{L.acp.repair33}),
    R34({L.acp.problem34},{L.acp.repair34}),
    R35({L.acp.problem35},{L.acp.repair35}),
    R36({L.acp.problem36},{L.acp.repair36}),
    R37({L.acp.problem37},{L.acp.repair37}),
    R38({L.acp.problem38},{L.acp.repair38}),
    R39({L.acp.problem39},{L.acp.repair39}),
    R40({L.acp.problem40},{L.acp.repair40}),
    R41({L.acp.problem41},{L.acp.repair41}),
    R42({L.acp.problem42},{L.acp.repair42}),
    R43({L.acp.problem43},{L.acp.repair43}),
    R44({L.acp.problem44},{L.acp.repair44}),
    R45({L.acp.problem45},{L.acp.repair45}),
    R46({L.acp.problem46},{L.acp.repair46}),
    R47({L.acp.problem47},{L.acp.repair47}),
    R48({L.acp.problem48},{L.acp.repair48}),
    R49({L.acp.problem49},{L.acp.repair49}),
    R50({L.acp.problem50},{L.acp.repair50});

    val category get()=when(ordinal+1){
        in 1..10->L.acp.recoveryPhase1
        in 11..22->L.acp.recoveryPhase2
        in 23..34->L.acp.recoveryPhase3
        in 35..45->L.acp.recoveryPhase4
        else->L.acp.recoveryPhase5
    }
    fun matches(query:String) = listOf(name,category,problem(),fix()).any{it.contains(query.trim(),true)}

    companion object {
        fun forCode(code:String,field:String=""):AcpRepair = when(code){
            "catalog_offline" -> R01
            "catalog_invalid" -> R02
            "source_changed" -> R03
            "unsupported_target" -> R04
            "installation_runtime" -> R05
            "installation_fetch","installation_space" -> R06
            "installation_integrity" -> R07
            "installation_policy" -> R08
            "installation_stale" -> R09
            "installation_busy" -> R10
            "executable_unavailable" -> R11
            "invalid_index","invalid_text","invalid_request" -> R12
            "missing","cycle","invalid_name","missing_environment","bad_reference","duplicate",
            "use_secret_reference","invalid_alias","secret_interpolation","expansion_limit" -> R13
            "workspace_unavailable","root_unavailable" -> R14
            "launch","timeout" -> R15
            "invalid_result","protocol","empty" -> R16
            "version","extension_required","preview_disabled","transport_unsupported" -> R17
            "unsupported","method_not_found" -> R18
            "auth_required" -> R19
            "login_terminal" -> R20
            "login_url" -> R21
            "account_changed" -> R22
            "settings" -> R23
            "content","instructions" -> R24
            "stale","target_gone" -> R25
            "cursor","missing_session","replay_incomplete" -> R26
            "unconfirmed","review_required" -> R27
            "working" -> R28
            "stop_pending" -> R29
            "boundary","conflict","session_in_use" -> R30
            "withdrawn","expired" -> R31
            "invalid_form" -> R32
            "exhausted","quota_exceeded","insufficient_quota" -> R33
            "limit","truncated" -> R34
            "file_scope","file_editor","file_revision","file_format","file_locked" -> R35
            "file_uncertain" -> R36
            "terminal_invalid","terminal_program","terminal_host","terminal_gone","item_gone" -> R37
            "mcp_changed" -> R38
            "link_denied","peer_offline" -> R39
            "offline","snapshot_required","unavailable" -> R40
            "reviewer_changed" -> R41
            "unavailable_session" -> R42
            "assignment_busy","assignment_workspace" -> R43
            "assignment_ready","assignment_waiting" -> R44
            "refusal" -> R45
            "storage" -> R46
            "release_changed","release_held" -> R47
            "sensitive","untrusted_source" -> R48
            "stale_link" -> R49
            else -> when(field.substringBefore('.')){
                "args","program" -> R12
                "variables","environment" -> R13
                "cwd","roots" -> R14
                "protocol" -> R17
                "options" -> R23
                else -> R50
            }
        }
    }
}

internal enum class AcpStage(val label:()->String){
    IDLE({L.acp.recoveryIdle}), SETUP({L.acp.recoveryLaunch}), LOCAL({L.acp.recoveryLocal}),
    LIVE({L.acp.recoveryLive}), WORKING({L.acp.recoveryBusy}), DECISION({L.acp.recoveryWaiting}),
    HELD({L.acp.recoveryHeld}),
}
internal enum class AcpSubmission(val label:()->String){
    NONE({L.acp.recoveryNone}), ACKNOWLEDGED({L.acp.recoverySent}),
    SETTLED({L.acp.recoveryComplete}), UNKNOWN({L.acp.recoveryUncertain})
}

internal data class AcpStageChange(val ms:Long,val stage:AcpStage)

/** Bounded opt-in memory only. No per-token strings or identifiers. */
internal class AcpTrace(private val scope:CoroutineScope,private val nanos:()->Long=System::nanoTime){
    val changes=MutableStateFlow<List<AcpStageChange>>(emptyList())
    private var expiry:Job?=null
    private var start=0L
    @Synchronized fun begin(stage:AcpStage){
        clear()
        start=nanos()
        changes.value=listOf(AcpStageChange(0,stage))
        expiry=scope.launch { delay(300000); synchronized(this@AcpTrace){ if(isActive)clear() } }
    }
    @Synchronized fun add(stage:AcpStage){
        val prior=changes.value.lastOrNull()?:return
        val elapsed=(nanos()-start)/1000000L
        if(elapsed !in 0L until 300000L){clear();return}
        if(prior.stage!=stage)changes.value=(changes.value+AcpStageChange(elapsed,stage)).takeLast(32)
    }
    @Synchronized fun clear(){
        expiry?.cancel()
        expiry=null
        changes.value=emptyList()
    }
}

private val versionShape=Regex("[0-9]{1,4}([.][0-9]{1,4}){1,3}(-(?:alpha|beta|rc)[.-]?[0-9]{1,4})?")
internal fun safeAcpRelease(value:String)=value.takeIf{versionShape.matches(it)}?:"?"

/** Safe by construction. Never serialize a Session, event, throwable, path
 * or an agent-provided label. Only explicit fields enter the preview. */
internal data class AcpHealth(
    val stage:AcpStage,val delivery:AcpSubmission,val issue:AcpRepair?=null,
    val dialect:Int?=null,val cursor:Long?=null,val pending:Int=0,val background:Int=0,
    val app:String="?",val bridge:String="?",val platform:String=AcpHostFacts.local().os,
) {
    fun summary(repair:AcpRepair?,versions:Boolean,counts:Boolean,changes:List<AcpStageChange>)=buildString{
        appendLine("AntiGem ACP / 1")
        appendLine("stage=${stage.name}")
        appendLine("delivery=${delivery.name}")
        appendLine("observed=${issue?.name?:"-"}")
        if(repair!=null && repair!=issue)appendLine("selected=${repair.name}")
        appendLine("dialect=${dialect?.takeIf{it in 1..2}?:"?"}")
        if(versions){
            appendLine("client=${platform.takeIf{it in setOf("android","darwin","windows","linux")}?:"?"}")
            appendLine("app=${safeAcpRelease(app)}")
            appendLine("bridge=${safeAcpRelease(bridge)}")
        }
        if(counts){
            appendLine("cursor=${cursor?.takeIf{it>=0}?:"?"}")
            appendLine("pending=${pending.coerceAtLeast(0)}")
            appendLine("background=${background.coerceAtLeast(0)}")
        }
        changes.takeLast(32).forEach{appendLine("+${it.ms.coerceIn(0,300000)}ms ${it.stage.name}")}
        append("omitted=content,identity,paths,credentials,permissions,commands,raw-events")
    }
}

internal data class AcpSpace(val bytes:Long,val partial:Boolean)

/** Count only this owner's ACP directory. Do not follow symbolic links or
 * enumerate an unbounded external tree. */
internal fun acpSpace(directory:File):AcpSpace{
    val root=directory.canonicalFile.resolve("acp")
    var remaining=8192
    var bytes=0L
    var partial=false
    fun visit(file:File,depth:Int){
        if(depth>8 || --remaining<0 || file.canonicalFile!=file){partial=true;return}
        if(file.isFile){bytes+=file.length();return}
        if(!file.isDirectory){partial=true;return}
        val children=file.listFiles()?:run{partial=true;return}
        for(child in children){
            if(remaining<=0){partial=true;break}
            visit(child,depth+1)
        }
    }
    if(root.exists())visit(root,0)
    return AcpSpace(bytes,partial)
}
