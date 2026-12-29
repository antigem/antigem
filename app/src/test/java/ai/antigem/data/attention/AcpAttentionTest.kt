package ai.antigem.data.attention

import ai.antigem.data.agent.acp.AcpDecision
import ai.antigem.data.agent.acp.AcpInbox
import ai.antigem.data.agent.acp.notices
import ai.antigem.domain.model.AgentKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AcpAttentionTest {
    @Test fun notificationIsOpenOnlyAndNeverCarriesPrivateContent()=runBlocking {
        val chat="acp-"+UUID.randomUUID()
        val req=AcpDecision("private-ticket","private-proof","url","private-instructions",101,201,
            description="private-details",url="https://private.example/path")
        val inbox=AcpInbox(chat,"generation","native","profile","private-alias","/private","host",true,listOf(req))
        try{
            AttentionHub.acpNotices(inbox.notices(chat))
            val state=AttentionHub.chats.value.getValue(chat)
            assertEquals(AgentKind.ACP,state.agent)
            assertTrue(state.isWaiting)
            assertFalse(state.toString().contains("private"))
            assertFalse(AttentionHub.canAnswerOutside(state,state.waiting.single()))
            assertFalse(AttentionHub.canAnswerOutside(state,state.waiting.single().copy(kind=AttentionHub.APPROVAL)))
            assertTrue(AttentionHub.answer(chat,"any","approve").isFailure)
            assertEquals(ChatAlertDelivery(false,true),chatAlertDelivery(false,true,true,true,true,true))
        }finally{
            AttentionHub.acpNotices(emptyList())
        }
        assertNull(AttentionHub.chats.value[chat])
    }
}
