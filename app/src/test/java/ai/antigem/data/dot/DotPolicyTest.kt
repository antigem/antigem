package ai.antigem.data.dot

import ai.antigem.domain.model.AgentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DotPolicyTest {
    @Test fun removedDefaultFallsBackToAnEnabledAgent() {
        assertEquals(AgentKind.CODEX, DotPolicy.effectiveAgent(AgentKind.CLAUDE, setOf(AgentKind.CODEX)))
    }

    @Test fun operatingModesMapToBoundedTeamAccess() {
        assertEquals("read", DotPolicy.accessFor(DotMode.OBSERVER))
        assertEquals("edit", DotPolicy.accessFor(DotMode.ASSISTANT))
        assertEquals("auto", DotPolicy.accessFor(DotMode.AUTONOMOUS))
        assertFalse(DotPolicy.canSchedule(DotMode.OBSERVER))
        assertTrue(DotPolicy.canSchedule(DotMode.AUTONOMOUS))
    }
}
