package ai.antigem.ui.chat

import ai.antigem.BuildConfig
import ai.antigem.data.agent.acp.AcpLinkOnly
import ai.antigem.data.devicelink.*
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow

@Composable internal fun directAcpLink():AcpLinkOnly? {
    val context=LocalContext.current
    return remember(context){
        val activity=generateSequence<Context>(context){(it as? ContextWrapper)?.baseContext}.filterIsInstance<ComponentActivity>().firstOrNull()
        if(activity==null)null else AcpLinkOnly { binding,ip,port,name,vault,ready ->
            val selected=MutableStateFlow<LinkBinding?>(binding)
            activity.withDeviceLink(selected,port,ip){
                withPairing(name,vault){ready(this,BuildConfig.VERSION_NAME)}
            }
        }
    }
}
