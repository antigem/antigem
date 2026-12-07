package ai.antigem.data.dot

import ai.antigem.data.teams.store.TeamsDb
import ai.antigem.domain.model.AgentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The v7 migration adds Dot's two tables to teams.db without touching the v1–v6 schema. Android's
 * SQLiteOpenHelper needs a device (no Robolectric here), so this pins the parts testable on the JVM:
 * the exact migration statements TeamsDb runs for 6 → 7, the version bump, and the pure policy rules.
 */
class DotDbTest {

    @Test fun v7MigrationCreatesBothDotTables() {
        val sql = TeamsDb.DOT_V7_SCHEMA
        assertEquals(3, sql.size) // two tables + one index
        assertTrue(sql.any { it.contains("CREATE TABLE dot_profile") && it.contains("defaultAgent") })
        assertTrue(sql.any { it.contains("CREATE TABLE dot_responsibilities") && it.contains("routineId") })
        assertTrue(sql.any { it.contains("CREATE INDEX dot_responsibilities_status") })
    }

    @Test fun migrationDoesNotTouchExistingTables() {
        TeamsDb.DOT_V7_SCHEMA.forEach { s ->
            assertFalse(s, s.contains("tasks") || s.contains("chats") || s.contains("sessions"))
        }
    }

    @Test fun versionIsSeven() {
        assertEquals(7, TeamsDb.VERSION)
    }

    @Test fun effectiveAgentNeverPicksADisabledBackend() {
        assertEquals(AgentKind.CLAUDE, DotPolicy.effectiveAgent(AgentKind.CLAUDE, setOf(AgentKind.CLAUDE, AgentKind.CODEX)))
        assertEquals(AgentKind.CODEX, DotPolicy.effectiveAgent(AgentKind.CLAUDE, setOf(AgentKind.CODEX)))
        assertEquals(AgentKind.AGY, DotPolicy.effectiveAgent(AgentKind.OPENCODE, emptySet()))
    }

    @Test fun observerModeBlocksScheduling() {
        assertFalse(DotPolicy.canSchedule(DotMode.OBSERVER))
        assertTrue(DotPolicy.canSchedule(DotMode.ASSISTANT))
        assertTrue(DotPolicy.canSchedule(DotMode.AUTONOMOUS))
    }
}
