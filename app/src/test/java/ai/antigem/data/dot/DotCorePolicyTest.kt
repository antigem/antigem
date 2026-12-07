package ai.antigem.data.dot

import ai.antigem.domain.model.AgentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * DotCore's pure logic: the agent-routing fallback and autonomy-mode access mapping that every
 * saveProfile/startTask path goes through. (The DB and TeamCore paths need a device.)
 */
class DotCorePolicyTest {

    @Test fun observerModeCannotStartTasks() {
        // Observer mode maps to "read" access, which TaskEngine's guard rejects for self-delegation
        assertEquals("read", DotPolicy.accessFor(DotMode.OBSERVER))
        // A Dot in observer mode has no scheduling: responsibilities without schedule still work (manual run)
        assertEquals("read", DotPolicy.accessFor(DotMode.OBSERVER))
    }

    @Test fun autonomousModeGetsAutoAccess() {
        assertEquals("auto", DotPolicy.accessFor(DotMode.AUTONOMOUS))
    }

    @Test fun defaultAgentFallsBackToFirstEnabled() {
        // When the user's chosen agent is later disabled, Dot falls back instead of failing silently
        val result = DotPolicy.effectiveAgent(AgentKind.CLAUDE, setOf(AgentKind.OPENCODE, AgentKind.CODEX))
        assertEquals(AgentKind.OPENCODE, result)
        assertNotEquals(AgentKind.CLAUDE, result)
    }

    @Test fun emptyEnabledSetFallsBackToAgy() {
        assertEquals(AgentKind.AGY, DotPolicy.effectiveAgent(AgentKind.CLAUDE, emptySet()))
    }

    @Test fun requestedAgentStaysWhenStillEnabled() {
        assertEquals(AgentKind.DSH, DotPolicy.effectiveAgent(AgentKind.DSH, setOf(AgentKind.DSH, AgentKind.AGY)))
    }
}
