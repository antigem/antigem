package ai.antigem.ui.chat

import ai.antigem.i18n.L
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A command advertised by the peer can share a spelling with a local guide,
 * plugin, or custom command. The original draft stays in place on dismissal. */
@Composable
internal fun AcpDestinationDialog(
    text: String, dismiss: () -> Unit, send: (String) -> Unit,
) {
    var literal by remember(text) { mutableStateOf(false) }
    val preview = if (literal) " " + text else text
    AlertDialog(
        onDismissRequest=dismiss,
        title={Text(L.acp.commandPreview)},
        text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(L.acp.appCollision)
                Spacer(Modifier.height(8.dp))
                FilterChip(literal,{ literal=!literal },label={Text(L.acp.literalText)})
                ProfileLabel(L.acp.agentDestination,preview)
            }
        },
        confirmButton={Button(onClick={send(preview)}){Text(L.acp.agentDestination)}},
        dismissButton={TextButton(onClick=dismiss){Text(L.common.cancel)}},
    )
}
