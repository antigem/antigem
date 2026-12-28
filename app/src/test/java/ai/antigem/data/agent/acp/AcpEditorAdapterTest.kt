package ai.antigem.data.agent.acp

import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.daemon.OpenTab
import ai.antigem.data.preferences.AuthPreferences
import org.junit.Assert.*
import org.junit.Test

class AcpEditorAdapterTest {
    @Test fun mapsOnlyTheReviewedHostAndNeverReplacesUnsavedEdits() {
        val initial=IdeDaemonManager.openTabs.value
        val original=AuthPreferences.storedRemoteMode
        val path="/work/draft.txt"
        val first=OpenTab("file://$path","draft.txt","one","one")
        try {
            AuthPreferences.currentRemoteMode=false
            IdeDaemonManager.setOpenTabs(listOf(first))
            assertFalse(requireNotNull(AcpEditors.get(path)).dirty)
            val result=AcpFileView(path,"disk","UTF-8","LF","one","two\n","","sha","ticket",false,false)
            AcpEditors.update(result)
            assertEquals("two\n",AcpEditors.get(path)?.text)
            IdeDaemonManager.updateTabContent(first.path,"draft")
            assertTrue(requireNotNull(AcpEditors.get(path)).dirty)
            assertTrue(runCatching { AcpEditors.update(result.copy(after="third")) }.isFailure)
            assertEquals("draft",AcpEditors.get(path)?.text)
            assertTrue(requireNotNull(AcpEditors.get(path)).conflict)
            AuthPreferences.currentRemoteMode=true
            assertTrue(runCatching{AcpEditors.get(path)}.isFailure)
        } finally {
            AuthPreferences.currentRemoteMode=original
            IdeDaemonManager.setOpenTabs(initial)
        }
    }
}
