package ai.antigem.desktop.profile

import ai.antigem.data.agent.acp.*
import ai.antigem.desktop.session.queueKey
import ai.antigem.domain.model.AgentKind
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AcpOwnerTest {
    @Test fun ownerIsIndependentOfNativeAndLocalSessions() {
        val native = fixture()
        val host = native.host
        val target = AcpTarget(AcpHost(host.installation.value, host.environment.value, host.profile.value),
            AcpAccount(true), "a".repeat(64), 1)
        val b = AcpBinding("acp-" + UUID.randomUUID(), UUID.randomUUID().toString(), 1,
            target, "demo", "same", createdAt = 1L)
        val owner = host.acpOwner(b)
        assertEquals(b.queueKey, owner.queueKey(b.chat))
        assertEquals(Account.AcpNoLogin, owner.account)
        assertNotEquals(native.key, owner.key)
        assertNotEquals(native.copy(account = Account.AccountlessLocal, kind = AgentKind.LOCAL).key, owner.key)
        assertNotEquals(host.acpOwner(b.copy(revision = 2)).key, owner.key)
        assertThrows(IllegalArgumentException::class.java) {
            host.copy(environment = EnvironmentId("another")).acpOwner(b)
        }
    }
}
