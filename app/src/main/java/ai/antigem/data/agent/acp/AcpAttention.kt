package ai.antigem.data.agent.acp

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

/** Only the root chat, opaque changes and times leave the chat service.
 * Resolve the current panel again on tap. A notification is never authority. */
internal data class AcpNotice(val chat: String, val key: String, val since: Long)

internal fun AcpInbox.notices(root: String) = pending.map {
    AcpNotice(root, listOf(chat, generation, it.ticket).joinToString("\u0000").encodeToByteArray().acpHash(), it.created)
}

private typealias Notices = Flow<List<AcpNotice>>

private fun mergeNotices(flows: Collection<Notices>): Notices =
    if (flows.isEmpty()) flowOf(emptyList()) else combine(flows) { it.flatMap { rows -> rows } }

private fun AcpChatBackend.pending(root: String): Notices =
    alerts.map { inbox -> inbox?.notices(root).orEmpty() }

@OptIn(ExperimentalCoroutinesApi::class)
private fun AcpAssignments.workerNotices(root: String): Notices = workers.flatMapLatest { running ->
    mergeNotices(running.values.map { it.pending(root) })
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun AcpChatBackend.attention(): Notices = currentConversation.map { it?.id }
    .distinctUntilChanged().flatMapLatest { root ->
        if (root == null) return@flatMapLatest flowOf(emptyList())
        val specialists = thread.flatMapLatest { it?.people ?: flowOf(emptyMap()) }
            .flatMapLatest { people -> mergeNotices(people.filterKeys { it != root }.values.map { it.pending(root) }) }
        val delegated = assignments.flatMapLatest { work ->
            if (work == null) flowOf(emptyList()) else mergeNotices(listOf(
                work.workerNotices(root),
                work.rows.map { rows -> rows.filter { it.ready }.map {
                    AcpNotice(root, ("report/"+it.id).encodeToByteArray().acpHash(), it.finished)
                } }
            ))
        }
        val requests = integrations.active.flatMapLatest { calls ->
            mergeNotices(calls.flatMap { call -> listOf(
                call.work.workerNotices(root),
                call.stage.map { stage ->
                    if (stage in setOf(AcpCallStage.REVIEW, AcpCallStage.SELECTING, AcpCallStage.REPORT))
                        listOf(AcpNotice(root, ("call/"+call.input.id).encodeToByteArray().acpHash(), call.created))
                    else emptyList()
                }
            ) })
        }
        mergeNotices(listOf(pending(root), specialists, delegated, requests))
    }.distinctUntilChanged()
