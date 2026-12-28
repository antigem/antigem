package ai.antigem.desktop.shell

import ai.antigem.data.agent.acp.withAcpBridge
import ai.antigem.desktop.profile.DesktopAppearancePrefs
import ai.antigem.desktop.session.DesktopAcp
import ai.antigem.desktop.theme.DesktopTheme
import ai.antigem.i18n.L
import ai.antigem.ui.chat.AcpLaunchDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class AcpChatPaneTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun approvedExampleStreamsIntoTheFeed() = showExample(false)
    @Test fun previewIsAnExplicitChoice() = showExample(true)

    private fun showExample(preview: Boolean) {
        withAcpBridge(temp.newFolder()) { api ->
            val home = temp.newFolder()
            var mounted by mutableStateOf(true)
            compose.setContent {
                if (mounted) DesktopTheme(DesktopAppearancePrefs()) {
                    val scope = rememberCoroutineScope()
                    val owner = remember { DesktopAcp(scope, home) { api } }
                    DisposableEffect(owner) { onDispose { owner.close() } }
                    LaunchedEffect(owner) { owner.chat.startNewChat() }
                    AcpLaunchDialog(owner.chat, owner::select)
                    if (owner.visible.collectAsState().value) Box(Modifier.size(640.dp, 580.dp)) {
                        AcpChatPane(owner)
                    }
                }
            }
            try {
                compose.waitUntil(10_000) { compose.onAllNodesWithText(L.acp.explanation).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithContentDescription("ACP v2 Preview").assertIsOff()
                if (preview) {
                    compose.onNodeWithContentDescription("ACP v2 Preview").performClick()
                    compose.waitUntil(10_000) {
                        compose.onAllNodes(isOn()).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithContentDescription("ACP v2 Preview").assertIsOn()
                }
                compose.onNodeWithText(L.acp.launch).assertIsEnabled().performClick()
                waitFor(L.common.send)
                compose.onNode(hasSetTextAction()).performTextInput("Try the local sample")
                compose.onNodeWithText(L.common.send).assertIsEnabled().performClick()
                waitFor(L.acp.allowOnce)
                compose.onNodeWithText(L.acp.allowOnce).performClick()
                waitFor(L.acp.finished)
                waitFor("The built-in sample is available. No project files were accessed.")
                compose.onNodeWithText("Try the local sample").assertIsDisplayed()
                compose.onNodeWithText(L.acp.deny).assertDoesNotExist()
            } finally {
                compose.runOnIdle { mounted = false }
                compose.waitForIdle()
            }
        }
    }
}
