package ai.antigem.data.dot

import ai.antigem.data.agent.AgentPreferences
import ai.antigem.data.teams.Access
import ai.antigem.data.teams.Member
import ai.antigem.data.teams.MemberLook
import ai.antigem.data.teams.ModelChoice
import ai.antigem.data.teams.TeamCore
import ai.antigem.data.teams.tasks.TaskEngine
import ai.antigem.data.teams.timers.Routines
import ai.antigem.domain.model.AgentKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Dot's native orchestration facade. It deliberately delegates execution to Teams rather than creating a competing runner.
 * Profile and responsibilities are stored in TeamsDb so they survive process death alongside their task/routine state.
 */
object DotCore {
    private val _profile = MutableStateFlow(DotProfile())
    val profile: StateFlow<DotProfile> = _profile.asStateFlow()
    private val _responsibilities = MutableStateFlow<List<DotResponsibility>>(emptyList())
    val responsibilities: StateFlow<List<DotResponsibility>> = _responsibilities.asStateFlow()

    fun reload() {
        if (!TeamCore.attached) return
        _profile.value = TeamCore.db.dotProfile() ?: DotProfile()
        _responsibilities.value = TeamCore.db.dotResponsibilities(includeInactive = true)
    }

    fun saveProfile(draft: DotProfile, enabled: Set<AgentKind> = AgentPreferences.enabledSync(TeamCore.app)): Result<DotProfile> = runCatching {
        check(TeamCore.attached) { "Dot is not ready yet" }
        val agent = DotPolicy.effectiveAgent(draft.defaultAgent, enabled)
        val clean = draft.copy(
            name = TeamCore.cleanName(draft.name).ifBlank { "Dot" },
            personality = draft.personality.trim().take(2_000), instructions = draft.instructions.trim().take(8_000),
            goals = draft.goals.trim().take(4_000), communicationStyle = draft.communicationStyle.trim().take(500),
            memoryPreferences = draft.memoryPreferences.trim().take(2_000), operatingMode = draft.operatingMode.takeIf { it in DotMode.all } ?: DotMode.ASSISTANT,
            defaultAgent = agent, model = draft.model.trim().take(300), updatedAt = System.currentTimeMillis()
        )
        val member = ensureMember(clean)
        val saved = clean.copy(memberId = member.id)
        TeamCore.db.putDotProfile(saved)
        TeamCore.db.addActivity("dot", "${saved.name} was customized", memberId = member.id)
        _profile.value = saved
        TeamCore.bump()
        saved
    }

    /** A user-approved goal becomes a bounded TaskEngine root task, with Dot as requester. */
    fun startTask(title: String, brief: String, delegateTo: String): Result<String> = runCatching {
        val p = _profile.value
        check(p.operatingMode != DotMode.OBSERVER) { "Observer mode cannot start work" }
        val dot = ensureMember(p)
        val task = TaskEngine.create(TaskEngine.NewTask(
            requester = dot.id, requesterSession = null, to = delegateTo, title = title, brief = brief,
            userWords = brief
        )).getOrThrow()
        TeamCore.db.addActivity("dot", "${p.name} delegated #${task.num}: ${task.title}", memberId = dot.id, taskId = task.id)
        TeamCore.bump()
        task.id
    }

    /** Creates an ongoing responsibility by reusing Routines' alarm, power, retry and notification protections. */
    fun saveResponsibility(draft: DotResponsibility): Result<DotResponsibility> = runCatching {
        val p = _profile.value
        check(DotPolicy.canSchedule(p.operatingMode)) { "Observer mode cannot schedule responsibilities" }
        val dot = ensureMember(p)
        require(draft.title.isNotBlank()) { "A responsibility needs a title" }
        require(draft.instructions.isNotBlank()) { "Say what Dot should do" }
        val now = System.currentTimeMillis()
        val schedule = draft.schedule?.trim()?.takeIf { it.isNotBlank() }
        val routineId = if (schedule != null) {
            val routine = Routines.create(Routines.Draft(
                memberId = dot.id, title = draft.title, schedule = schedule,
                instructions = draft.instructions, notify = draft.permissionMode != DotMode.OBSERVER
            )).getOrThrow()
            routine.id
        } else null
        val saved = draft.copy(
            id = draft.id.ifBlank { "dr_" + UUID.randomUUID().toString().replace("-", "").take(10) },
            title = draft.title.trim().take(60), instructions = draft.instructions.trim().take(4_000), schedule = schedule,
            agent = draft.agent ?: p.defaultAgent, routineId = routineId, updatedAt = now,
            createdAt = if (draft.createdAt == 0L) now else draft.createdAt
        )
        TeamCore.db.putDotResponsibility(saved)
        TeamCore.db.addActivity("dot", "${p.name} took responsibility for \"${saved.title}\"", memberId = dot.id)
        reload()
        saved
    }

    fun removeResponsibility(id: String) {
        val item = TeamCore.db.dotResponsibilities(includeInactive = true).firstOrNull { it.id == id } ?: return
        item.routineId?.let(Routines::delete)
        TeamCore.db.deleteDotResponsibility(id)
        TeamCore.db.addActivity("dot", "Responsibility removed: \"${item.title}\"")
        reload()
    }

    private fun ensureMember(profile: DotProfile): Member {
        profile.memberId?.let { TeamCore.member(it) }?.let { existing ->
            val desired = existing.copy(name = profile.name, agent = profile.defaultAgent.name, talk = ModelChoice(profile.model),
                role = "Personal AI agent", about = profile.personality, access = DotPolicy.accessFor(profile.operatingMode))
            if (desired != existing) TeamCore.updateMember(desired).getOrThrow()
            // the persona reaches the agent through SOUL.md: keep it in step with the profile's instructions
            if (existing.about != profile.personality || TeamCore.readFile(existing.id, "SOUL.md")?.trim() != profile.instructions.trim()) {
                TeamCore.writeFile(existing.id, "SOUL.md", buildString {
                    appendLine(profile.instructions.trim())
                    if (profile.goals.isNotBlank()) appendLine("\n## Goals").appendLine(profile.goals.trim())
                    if (profile.communicationStyle.isNotBlank()) appendLine("\n## Communication style").appendLine(profile.communicationStyle.trim())
                    if (profile.memoryPreferences.isNotBlank()) appendLine("\n## Memory").appendLine(profile.memoryPreferences.trim())
                })
            }
            return desired
        }
        val created = TeamCore.createMember(TeamCore.NewMember(
            name = profile.name, agent = profile.defaultAgent, role = "Personal AI agent", about = profile.personality,
            model = profile.model, soul = profile.instructions, access = DotPolicy.accessFor(profile.operatingMode),
            look = MemberLook(kind = "emoji", emoji = "•")
        )).getOrThrow()
        TeamCore.writeFile(created.id, "SOUL.md", buildString {
            appendLine(profile.instructions.trim())
            if (profile.goals.isNotBlank()) appendLine("\n## Goals").appendLine(profile.goals.trim())
            if (profile.communicationStyle.isNotBlank()) appendLine("\n## Communication style").appendLine(profile.communicationStyle.trim())
            if (profile.memoryPreferences.isNotBlank()) appendLine("\n## Memory").appendLine(profile.memoryPreferences.trim())
        })
        return created
    }
}
