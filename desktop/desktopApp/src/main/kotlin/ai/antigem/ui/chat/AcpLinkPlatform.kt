package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.AcpLinkOnly
import ai.antigem.data.devicelink.*
import ai.antigem.desktop.compatibleVersion
import ai.antigem.desktop.profile.DesktopRoots
import ai.antigem.desktop.profile.privateDirectory
import ai.antigem.i18n.L
import androidx.compose.runtime.*
import java.io.File

@Composable internal fun directAcpLink():AcpLinkOnly? {
    var program by remember{mutableStateOf("")}
    if(program.isNotBlank()) {
        androidx.compose.material3.Text(L.acp.jobWarning)
    }
    ProfileField(L.acp.program,program){program=it}
    val reviewed=program
    return AcpLinkOnly { binding,ip,port,name,vault,ready ->
        val file=File(reviewed)
        require(file.isAbsolute&&file.isFile&&file.canExecute()&&file.canonicalFile==file)
        val state=DesktopRoots.current().data.resolve("device-link")
        privateDirectory(state)
        LinkOwner.bind(binding,{true},{LinkLaunch(file,state.toFile(),port,ip).start(binding)}){
            withPairing(name,vault){ready(this,compatibleVersion())}
        }
    }
}
