package ai.antigem.data.agent.acp

// Desktop currently has no owned unsaved project buffers. Other editors
// remain external and the execution host checks disk identity on approval.
internal object AcpEditors:AcpEditorFiles {
    override fun get(path:String):AcpBuffer? = null
}
