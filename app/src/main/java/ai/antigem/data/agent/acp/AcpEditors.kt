package ai.antigem.data.agent.acp

import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.daemon.TabDiskUpdateResult
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.HostFileUri

/** The Android editor belongs only to the active local host. A linked or
 * changed host cannot inherit its tabs or receive an unsaved buffer. */
internal object AcpEditors:AcpEditorFiles {
    override fun get(path:String):AcpBuffer? {
        val matches=IdeDaemonManager.openTabs.value.filter{
            !it.isDiff && HostFileUri.sameFolder(it.path,path)
        }
        if(matches.isEmpty())return null
        if(matches.size!=1 || AuthPreferences.currentRemoteMode || AuthPreferences.pcOverride!=null)
            throw AcpFailure("file_conflict")
        val tab=matches.single()
        return AcpBuffer(tab.path,tab.originalContent,tab.content,tab.isModified||tab.content!=tab.originalContent,
            tab.diskConflict,tab.isReadOnly,tab.isExternal || tab.path.startsWith("content:"))
    }

    override fun update(view:AcpFileView) {
        val tab=get(view.path)?:return
        if(tab.external || tab.readOnly || tab.conflict ||
            IdeDaemonManager.updateTabFromDisk(tab.path,view.replacement)==TabDiskUpdateResult.CONFLICT_DETECTED)
            throw AcpFailure("file_draft_conflict")
    }
}
