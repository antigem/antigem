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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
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

    @Test fun openingLinkReviewLeavesVaultAndNetworkInactive(){
        val home=temp.newFolder()
        val calls=java.util.concurrent.atomic.AtomicInteger()
        var mounted by mutableStateOf(true)
        compose.setContent {
            if(mounted)DesktopTheme(DesktopAppearancePrefs()){
                val scope=rememberCoroutineScope()
                val owner=remember{DesktopAcp(scope,home){calls.incrementAndGet();error("passive session reached a bridge")}.also{
                    it.chat.link.vault=ai.antigem.data.devicelink.IdentityVault{calls.incrementAndGet();error("passive session opened a key")}
                }}
                DisposableEffect(owner){onDispose{owner.close()}}
                LaunchedEffect(owner){owner.chat.browse()}
                AcpLaunchDialog(owner.chat,select=owner::select)
            }
        }
        try{
            waitFor(L.acp.link)
            compose.onNodeWithText(L.acp.link).performScrollTo().performClick()
            waitFor(L.acp.linkName)
            compose.onNodeWithTag("linkStart").assertIsNotEnabled()
            compose.onNodeWithTag("linkName").performTextInput("Test viewer")
            compose.onNodeWithText(L.acp.linkDirect).performScrollTo().performClick()
            waitFor(L.acp.linkLinkOnly)
            compose.onNodeWithText(L.acp.close).performClick()
            waitFor(L.acp.catalogHint)
            check(calls.get()==0)
        }finally{
            compose.runOnIdle{mounted=false}
            compose.waitForIdle()
        }
    }

    @Test fun browsingSavesAFavoriteWithoutContactingTheBridge() {
        val home = temp.newFolder()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        var mounted by mutableStateOf(true)
        compose.setContent {
            if (mounted) DesktopTheme(DesktopAppearancePrefs()) {
                val scope = rememberCoroutineScope()
                val owner = remember { DesktopAcp(scope, home) {
                    calls.incrementAndGet()
                    error("Browsing must not probe a bridge")
                } }
                DisposableEffect(owner) { onDispose { owner.close() } }
                LaunchedEffect(owner) { owner.chat.browse() }
                AcpLaunchDialog(owner.chat, select = owner::select)
            }
        }
        try {
            waitFor(L.acp.catalogHint)
            compose.onNodeWithTag("acp-search").performTextInput("codex-acp")
            val key = ai.antigem.data.agent.acp.AcpCatalog.seed.source.disk + "/codex-acp"
            val row = "acp-entry-" + key
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(row).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(row).performClick()
            waitFor(L.acp.favorite)
            compose.onNodeWithText(L.acp.favorite).performClick()
            waitFor(L.acp.unfavorite)
            compose.onNodeWithText(L.acp.backToList).performClick()
            compose.onNodeWithText(L.acp.savedAgents).performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(row).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(row).assertIsDisplayed()
            compose.onNodeWithText(L.acp.close).performClick()
            compose.waitForIdle()
            org.junit.Assert.assertEquals(0, calls.get())
            org.junit.Assert.assertTrue(ai.antigem.data.agent.acp.AcpCatalogStore(home).library().saved.contains(key))
        } finally {
            compose.runOnIdle { mounted = false }
            compose.waitForIdle()
        }
    }

    @Test fun createCheckAndApproveAnExistingInstallation() {
        withAcpBridge(temp.newFolder()) { api ->
            val home = temp.newFolder()
            val project = temp.newFolder("Review A")
            val executable = requireNotNull(System.getenv("ANTIGEM_ACP_TEST_BRIDGE"))
            var mounted by mutableStateOf(true)
            compose.setContent {
                if (mounted) DesktopTheme(DesktopAppearancePrefs()) {
                    val scope = rememberCoroutineScope()
                    val owner = remember { DesktopAcp(scope, home) { api } }
                    DisposableEffect(owner) { onDispose { owner.close() } }
                    LaunchedEffect(owner) { owner.chat.browse() }
                    AcpLaunchDialog(owner.chat, select = owner::select)
                }
            }
            fun click(label: String) {
                waitFor(label)
                compose.waitUntil(10_000) { compose.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                val node = compose.onNodeWithText(label)
                if (!node.isDisplayed()) node.performScrollTo()
                node.assertIsDisplayed().performClick()
            }
            try {
                click(L.acp.profiles)
                click(L.acp.profileNew)
                waitFor(L.acp.configHelp)
                compose.onNodeWithTag("acp-program").performTextInput(executable)
                compose.onNodeWithTag("acp-project").performTextInput(project.canonicalPath)
                click(L.acp.arguments)
                click(L.acp.addArgument)
                compose.onNodeWithText(L.acp.arguments + " [0]").performTextInput("--acp-fixture")
                click(L.acp.saveDraft)
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText(L.acp.profileDraft, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                click(L.acp.preflight)
                waitFor(L.acp.preflightPass)
                compose.onNodeWithText(L.acp.testApprove).assertDoesNotExist()
                click(L.acp.testConnection)
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasText(L.acp.testWarning) or hasText(L.acp.reviewChanged) or
                        hasText(L.acp.testFailed) or hasText(L.acp.badConfig)).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(L.acp.testWarning).assertExists()
                click(L.acp.testApprove)
                waitFor(L.acp.testPassed + " · ACP v1")
                compose.onNodeWithText(L.common.send).assertDoesNotExist()
                val drafts = ai.antigem.data.agent.acp.AcpProfileStore(home).list().entries
                org.junit.Assert.assertEquals(project.canonicalPath, drafts.single().project)
            } finally {
                compose.runOnIdle { mounted = false }
                compose.waitForIdle()
            }
        }
    }

    @Test fun accountConfirmationBeforeOpeningAChat() {
        val peer = System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val project = temp.newFolder()
        val home = temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if (mounted) DesktopTheme(DesktopAppearancePrefs()) {
                    val scope = rememberCoroutineScope()
                    val owner = remember { DesktopAcp(scope,home) { api } }
                    DisposableEffect(owner) { onDispose { owner.close() } }
                    LaunchedEffect(owner) {
                        val actions = owner.chat.profiles
                        val item = actions.storage.save(ai.antigem.data.agent.acp.authDraft(requireNotNull(peer),project,1))
                        owner.chat.startProfile(actions.reviewTest(actions.preflight(item),chat=true),owner::select)
                    }
                    AcpLaunchDialog(owner.chat, select = owner::select)
                    if (owner.visible.collectAsState().value) Box(Modifier.size(700.dp,600.dp)) { AcpChatPane(owner) }
                }
            }
            fun choose(label: String) {
                waitFor(label)
                val node = compose.onNodeWithText(label)
                if (!node.isDisplayed()) node.performScrollTo()
                node.assertIsEnabled().performClick()
            }
            try {
                waitFor(L.acp.authNeeded)
                compose.onNodeWithText(L.common.send).assertDoesNotExist()
                compose.onNodeWithText("For a future client").assertIsNotEnabled()
                choose("Example login")
                waitFor(L.acp.authReady)
                choose(L.acp.authContinue)
                waitFor(L.common.send)
                choose(L.acp.authManage)
                waitFor(L.acp.authReady)
                choose(L.acp.authSignOut)
                waitFor(L.acp.authSignOutWarning)
                choose(L.common.cancel)
                waitFor(L.acp.authReady)
            } finally {
                compose.runOnIdle { mounted=false }
                compose.waitForIdle()
            }
        }
    }

    @Test fun restoreFromSecondPageAndCloseWithoutDeleting() {
        val peer = System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val project=temp.newFolder()
        val home=temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if (mounted) DesktopTheme(DesktopAppearancePrefs()) {
                    val scope=rememberCoroutineScope()
                    val owner=remember { DesktopAcp(scope,home) { api } }
                    DisposableEffect(owner) { onDispose { owner.close() } }
                    LaunchedEffect(owner) {
                        val actions=owner.chat.profiles
                        val seed=ai.antigem.data.agent.acp.authDraft(requireNotNull(peer),project,2)
                        val doc=ai.antigem.data.agent.acp.AcpDocuments.parse(
                            seed.document.toString().replace("--acp-auth-peer","--acp-history-peer"))
                        val item=actions.storage.save(seed.copy(document=doc))
                        owner.chat.startProfile(actions.reviewTest(actions.preflight(item),chat=true,history=true),owner::select)
                    }
                    AcpLaunchDialog(owner.chat,select=owner::select)
                    if (owner.visible.collectAsState().value) Box(Modifier.size(680.dp,610.dp)) { AcpChatPane(owner) }
                }
            }
            fun choose(label:String) {
                waitFor(label)
                val node=compose.onAllNodesWithText(label).onFirst()
                if (!node.isDisplayed()) node.performScrollTo()
                node.assertIsEnabled().performClick()
            }
            try {
                choose(L.acp.moreHistory)
                waitFor("Last change")
                choose(L.acp.restoreChat)
                choose(L.acp.confirmAction)
                waitFor("history only")
                compose.onAllNodesWithText("history only").assertCountEquals(1)
                compose.onNodeWithText(L.acp.allowOnce).assertDoesNotExist()
                choose(L.acp.endSession)
                waitFor(L.acp.closeImpact)
                choose(L.acp.confirmAction)
                waitFor(L.acp.saved)
                compose.onNodeWithText("history only").assertExists()
            } finally {
                compose.runOnIdle { mounted=false }
                compose.waitForIdle()
            }
        }
    }

    @Test fun chooseLiveModelAndResolveRequiredSetting() {
        val peer = System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if (mounted) DesktopTheme(DesktopAppearancePrefs()) {
                    val scope=rememberCoroutineScope()
                    val owner=remember { DesktopAcp(scope,home) { api } }
                    DisposableEffect(owner) { onDispose { owner.close() } }
                    LaunchedEffect(owner) {
                        val actions=owner.chat.profiles
                        val draft=actions.storage.save(ai.antigem.data.agent.acp.optionsDraft(requireNotNull(peer),project,2))
                        val check=actions.preflight(draft)
                        owner.chat.startProfile(actions.reviewTest(check,chat=true),owner::select)
                    }
                    AcpLaunchDialog(owner.chat,select=owner::select)
                    if (owner.visible.collectAsState().value) Box(Modifier.size(720.dp,640.dp)) { AcpChatPane(owner) }
                }
            }
            fun choose(text:String) {
                waitFor(text)
                val node=compose.onAllNodesWithText(text).onFirst()
                if (!node.isDisplayed()) node.performScrollTo()
                node.assertIsEnabled().performClick()
            }
            try {
                waitFor(L.acp.controlsRequired)
                choose(L.acp.controls)
                choose("Standard")
                waitFor("Local models")
                choose("Fastest")
                choose(L.acp.sessionOnly)
                waitFor(L.acp.controlsMissing+" · intensity")
                compose.onNodeWithText(L.acp.acceptSettings).assertDoesNotExist()
                choose(L.acp.close)
                compose.onNodeWithText(L.acp.controlsRequired).assertDoesNotExist()
                compose.onNodeWithText(L.common.send).assertExists()
            } finally {
                compose.runOnIdle { mounted=false }
                compose.waitForIdle()
            }
        }
    }

    @Test fun richOutputWhileReadingOlderMessagesKeepsTheWindow() {
        val home=temp.newFolder()
        val id="acp-"+java.util.UUID.randomUUID()
        val rows=(0..99).map{
            ai.antigem.domain.model.ChatMessage("id_$it",id,ai.antigem.domain.model.MessageRole.ASSISTANT,
                "Message $it",isStreaming=it==99)
        }
        var feed by mutableStateOf(ai.antigem.ui.chat.ScreenFeed(id,rows,false))
        var mounted by mutableStateOf(true)
        val owner=Any()
        compose.setContent {
            if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                val scope=rememberCoroutineScope()
                val chat=remember { DesktopAcp(scope,home){error("rendering contacted a bridge")} }
                DisposableEffect(chat) { onDispose { chat.close() } }
                Box(Modifier.size(540.dp,410.dp)){
                    DesktopChatFeed(owner,feed,false,true,{},{}){row,_,_->
                        ai.antigem.ui.chat.AcpMessageRow(chat.chat,row.message)
                    }
                }
            }
        }
        try {
            waitFor("Message 99")
            compose.onNodeWithTag("chat-feed").performScrollToIndex(1)
            compose.waitForIdle()
            compose.onNodeWithText("Message 99").assertDoesNotExist()
            repeat(12){i->
                compose.runOnIdle {
                    feed=ai.antigem.ui.chat.ScreenFeed(id,rows.dropLast(1)+rows.last().copy(content="live $i"),false)
                }
            }
            compose.waitForIdle()
            compose.onNodeWithText("live 11").assertDoesNotExist()
            compose.onNodeWithTag("chat-feed").assertIsDisplayed()
        } finally {
            compose.runOnIdle {mounted=false}
            compose.waitForIdle()
        }
    }

    @Test fun nestedChildUsesItsOwnStopControl() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember{DesktopAcp(scope,home){api}}
                    DisposableEffect(owner){onDispose{owner.close()}}
                    LaunchedEffect(owner){
                        val profiles=owner.chat.profiles
                        val item=profiles.storage.save(ai.antigem.data.agent.acp.workDraft(requireNotNull(peer),project,2,"primary"))
                        owner.chat.startProfile(profiles.reviewTest(profiles.preflight(item),chat=true),owner::select)
                        check(owner.chat.submit("branches"))
                    }
                    if(owner.visible.collectAsState().value) Box(Modifier.size(690.dp,650.dp)){AcpChatPane(owner)}
                }
            }
            try{
                val button=L.acp.branches+" · 2"
                waitFor(button)
                compose.onNodeWithText(button).performScrollTo().performClick()
                waitFor("Check")
                compose.onNodeWithTag("branch-nested").performScrollTo().performClick()
                waitFor(L.acp.branchStop)
                compose.onNodeWithText(L.acp.branchStop).performScrollTo().performClick()
                waitFor(L.acp.confirmAction)
                compose.onNodeWithText(L.acp.confirmAction).performClick()
                waitFor("cancelled")
                compose.onNodeWithTag("branch-research").assert(hasText("Research") and hasText(L.acp.branchRunning,substring=true))
            }finally{
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun narrowRecoverySupportsKeyboardSearchAndExplicitRedactedCopy(){
        var copy:String?=null
        val clipboard=object:ai.antigem.ui.foundation.UiSelectionHost{
            override fun copyText(label:String,text:String,sensitive:Boolean):Boolean {
                copy=text
                return sensitive.also{if(it)check(label==L.acp.recoveryDiagnostic)}
            }
        }
        var open by mutableStateOf(true)
        compose.setContent{
            DesktopTheme(DesktopAppearancePrefs()){
                CompositionLocalProvider(
                    ai.antigem.ui.foundation.LocalUiSelectionHost provides clipboard,
                    androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f,1.45f)
                ){
                    Box(Modifier.size(340.dp,560.dp)){
                        if(open)ai.antigem.ui.chat.AcpRecoverySheet(null){open=false}
                    }
                }
            }
        }
        try{
            waitFor(L.acp.recoveryMore)
            compose.onNodeWithText(L.acp.recoveryMore).performScrollTo().performClick()
            compose.onNodeWithTag("acp-repair-search").performTextInput("R27")
            val row=compose.onNodeWithTag("repair-R27")
            row.assertHasClickAction().assertIsDisplayed()
            row.performSemanticsAction(SemanticsActions.RequestFocus)
            row.performKeyInput{pressKey(Key.Enter)}
            waitFor(L.acp.problem27)
            compose.onNodeWithText(L.acp.repair27).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("acp-support").performClick()
            waitFor(L.acp.recoveryCopy)
            check(copy==null)
            compose.onNodeWithTag("acp-safe-preview").performScrollTo().assertTextContains("selected=R27",substring=true)
            compose.onNodeWithText(L.acp.recoveryCopy).performClick()
            waitFor(L.acp.recoveryCopied)
            check(copy!!.contains("selected=R27") && !copy!!.contains("cursor="))
            compose.onNodeWithText(L.acp.backToList).performClick()
            waitFor(L.acp.problem27)
        }finally{
            compose.runOnIdle{open=false}
            compose.waitForIdle()
        }
    }

    @Test fun compatibilityRequiresExplicitDisplayApproval(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()){endpoint->
            val api=ai.antigem.data.agent.acp.AcpSendCounts(endpoint)
            var mounted by mutableStateOf(true)
            compose.setContent{
                if(mounted)DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember{DesktopAcp(scope,home){api}}
                    DisposableEffect(owner){onDispose{owner.close()}}
                    LaunchedEffect(owner){
                        ai.antigem.data.agent.acp.openWork(owner.chat,ai.antigem.data.agent.acp.workDraft(requireNotNull(peer),project,2,"compat"))
                        owner.visible.value=true
                    }
                    if(owner.visible.collectAsState().value)Box(Modifier.size(780.dp,710.dp)){AcpChatPane(owner)}
                }
            }
            try{
                compose.waitUntil(10000){compose.onAllNodesWithTag("acp-compatibility").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("acp-compatibility").performClick()
                waitFor("_lab/progress")
                val review=compose.onNodeWithTag("review-_lab/progress")
                review.performScrollTo().performClick()
                waitFor(L.acp.compatEnable)
                compose.onNodeWithText(L.common.cancel).performClick()
                compose.onNodeWithText(L.acp.compatDisable).assertDoesNotExist()
                review.performScrollTo().performClick()
                compose.onNodeWithText(L.acp.compatEnable).performClick()
                waitFor(L.acp.compatDisable)
                compose.onNodeWithText(L.acp.compatDisable).performScrollTo().performClick()
                compose.waitUntil(10000){compose.onAllNodesWithText(L.acp.compatDisable).fetchSemanticsNodes().isEmpty()}
                review.assertExists()
                check(api.prompts.isEmpty() && api.starts.isEmpty())
            }finally{
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun pickerAndTransferReviewSendOnlyToChosenSpecialist(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()){endpoint->
            val api=ai.antigem.data.agent.acp.AcpSendCounts(endpoint)
            var mounted by mutableStateOf(true)
            lateinit var owner:DesktopAcp
            compose.setContent {
                if(mounted)DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    owner=remember{DesktopAcp(scope,home){api}}
                    DisposableEffect(owner){onDispose{owner.close()}}
                    LaunchedEffect(owner){
                        ai.antigem.data.agent.acp.openWork(owner.chat,ai.antigem.data.agent.acp.workDraft(requireNotNull(peer),project,2,"primary"))
                        val thread=owner.chat.thread.value!!
                        ai.antigem.data.agent.acp.openWork(thread.create(),ai.antigem.data.agent.acp.workDraft(peer,project,1,"expert"))
                        owner.visible.value=true
                    }
                    if(owner.visible.collectAsState().value)Box(Modifier.size(760.dp,690.dp)){AcpChatPane(owner)}
                }
            }
            fun click(label:String){
                waitFor(label)
                val node=compose.onNodeWithText(label)
                if(!node.isDisplayed())node.performScrollTo()
                node.assertIsDisplayed().performClick()
            }
            try {
                compose.waitUntil(10000){compose.onAllNodesWithTag("acp-thread").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("acp-thread").performClick()
                click(L.acp.threadPin)
                click(L.acp.backToList)
                waitFor("expert")
                compose.onAllNodesWithText(L.acp.threadDirect)[1].performScrollTo().performClick()
                waitFor(L.acp.threadQuestion)
                compose.onNodeWithTag("thread-question").performScrollTo().performTextInput("public direct")
                click(L.acp.threadUsePrimary)
                click(L.acp.threadReview)
                waitFor(L.acp.threadReviewData)
                val thread=owner.chat.thread.value!!
                val specialist=thread.index.value.people.last().chat
                check(thread.people.value.values.all{it.messages.value.isEmpty()})
                click(L.acp.threadSend)
                compose.waitUntil(10000){thread.primary.value==specialist && !thread.people.value.getValue(specialist).isStreaming.value}
                check(owner.chat.messages.value.isEmpty())
                check(api.prompts.toList()==listOf(specialist))
                check(api.starts.isEmpty())
                check(thread.index.value.transfers.single().accepted)
                check(thread.people.value.getValue(specialist).messages.value.last().content=="Public answer by expert")
            }finally{
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun assignmentReviewReturnsOnlyAfterConfirmation() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()) { endpoint ->
            val api=ai.antigem.data.agent.acp.AcpSendCounts(endpoint)
            var mounted by mutableStateOf(true)
            compose.setContent {
                if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember{DesktopAcp(scope,home){api}}
                    DisposableEffect(owner){onDispose{owner.close()}}
                    LaunchedEffect(owner){
                        val profiles=owner.chat.profiles
                        val item=profiles.storage.save(ai.antigem.data.agent.acp.workDraft(requireNotNull(peer),project,2,"primary"))
                        owner.chat.startProfile(profiles.reviewTest(profiles.preflight(item),chat=true),owner::select)
                        val hub=requireNotNull(owner.chat.assignments.value)
                        val worker=hub.newWorker()
                        ai.antigem.data.agent.acp.openWork(worker,ai.antigem.data.agent.acp.workDraft(peer,project,1,"worker"))
                        hub.open.value=true
                    }
                    if(owner.visible.collectAsState().value) Box(Modifier.size(690.dp,650.dp)){AcpChatPane(owner)}
                }
            }
            fun click(label:String){
                waitFor(label)
                compose.onNodeWithText(label).performScrollTo().performClick()
            }
            try{
                waitFor(L.acp.assignTask)
                compose.onNodeWithTag("assignTask").performScrollTo().performTextInput("inspect")
                click(L.acp.assignReview)
                click(L.acp.assignConfirm)
                waitFor(L.acp.assignReady)
                click(L.acp.assignShare)
                waitFor(L.acp.assignManual)
                compose.onNodeWithText(L.common.cancel).performClick()
                waitFor(L.acp.assignReady)
                compose.onNodeWithText(L.acp.assignDelivered).assertDoesNotExist()
                check(api.prompts.isEmpty())
                check(api.starts.size==1)
            } finally {
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun chooseOneServiceAndRevokeWithoutLaunchingAnother() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val project=temp.newFolder()
        val home=temp.newFolder()
        val state=temp.newFolder()
        val cfg=state.resolve(".gemini/config/mcp_config.json")
        requireNotNull(cfg.parentFile).mkdirs()
        cfg.writeText("""{"mcpServers":{"temporary":{"url":"http://127.0.0.1:1/tools","headers":{"Authorization":"stored-sample"}}}}""")
        withAcpBridge(state) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember{DesktopAcp(scope,home){api}}
                    DisposableEffect(owner){onDispose{owner.close()}}
                    LaunchedEffect(owner){
                        val profiles=owner.chat.profiles
                        val item=profiles.storage.save(ai.antigem.data.agent.acp.mcpDraft(requireNotNull(peer),project,2))
                        owner.chat.startProfile(profiles.reviewTest(profiles.preflight(item),chat=true),owner::select)
                    }
                    AcpLaunchDialog(owner.chat,select=owner::select)
                    if(owner.visible.collectAsState().value) Box(Modifier.size(640.dp,630.dp)){AcpChatPane(owner)}
                }
            }
            fun pick(tag:String){
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(tag))
                compose.onNodeWithTag(tag).performClick()
            }
            try {
                waitFor(L.acp.mcpDuration)
                compose.onNodeWithText(L.acp.mcpReview+" · 0").assertIsNotEnabled()
                pick("mcpPick-temporary")
                val key="mcpKey-temporary-Authorization"
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(key))
                compose.onNodeWithTag(key).performTextInput("disposable")
                pick("mcpPick-temporary")
                pick("mcpPick-temporary")
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(key))
                val cleared=compose.onNodeWithTag(key).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText]
                check(cleared.text.isEmpty())
                pick("mcpPick-temporary")
                pick("mcpPick-antigem-status")
                compose.onNodeWithText(L.acp.mcpReview+" · 1").performScrollTo().performClick()
                waitFor(L.acp.mcpStart)
                compose.onNodeWithText(L.acp.mcpStart).assertIsNotEnabled()
                pick("mcpAgree")
                compose.onNodeWithText(L.acp.mcpStart).assertIsEnabled().performScrollTo().performClick()
                waitFor(L.common.send)
                compose.onNodeWithText(L.acp.mcpTitle).performScrollTo().performClick()
                waitFor(L.acp.mcpSent)
                compose.onNodeWithText(L.acp.mcpUnverified).assertExists()
                compose.onNodeWithText(L.acp.mcpRevoke).performScrollTo().performClick()
                waitFor(L.acp.mcpRevokeHint)
                compose.onNode(hasText(L.acp.mcpRevoke) and hasAnyAncestor(isDialog()) and
                    hasAnyAncestor(hasAnyDescendant(hasText(L.acp.mcpRevokeHint)))).performClick()
                waitFor(L.acp.mcpRevoked)
            } finally {
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun commandRequiresTwoConfirmationsAndDisplaysReleasedOutput() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember { DesktopAcp(scope,home){api} }
                    DisposableEffect(owner){onDispose {owner.close()}}
                    LaunchedEffect(owner){
                        val actions=owner.chat.profiles
                        val draft=actions.storage.save(ai.antigem.data.agent.acp.jobDraft(requireNotNull(peer),project,1))
                        owner.chat.startProfile(actions.reviewTest(actions.preflight(draft),chat=true),owner::select)
                        check(owner.chat.submit("one"))
                    }
                    if(owner.visible.collectAsState().value) Box(Modifier.size(550.dp,680.dp)){AcpChatPane(owner)}
                }
            }
            val waiting=L.acp.waitingForYou+" · 1"
            try {
                waitFor(waiting)
                compose.onNodeWithText(waiting).performClick()
                waitFor(L.acp.jobReview)
                compose.onNodeWithText(L.acp.jobReview).performScrollTo().performClick()
                waitFor(L.acp.jobCreate)
                compose.onNodeWithTag("acpJobStart").assertIsNotEnabled()
                compose.onNodeWithTag("acpJobOS").performScrollTo().performClick()
                compose.onNodeWithTag("acpJobStart").assertIsNotEnabled()
                compose.onNodeWithTag("acpJobNetwork").performScrollTo().performClick()
                compose.onNodeWithTag("acpJobStart").assertIsEnabled().performScrollTo().performClick()
                waitFor(L.acp.finished)
                compose.onNodeWithText(L.acp.jobs).performScrollTo().performClick()
                waitFor(L.acp.jobTail)
                compose.onNodeWithText(L.acp.jobTail).performScrollTo().performClick()
                waitFor("😁done")
                compose.onNodeWithText(L.acp.jobKill).assertDoesNotExist()
            }finally{
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun fileAccessRequiresReviewBeforeEachEffect() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        val file=project.resolve("test.txt")
        file.writeText("one\ntwo\n")
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember { DesktopAcp(scope,home){api} }
                    DisposableEffect(owner){onDispose {owner.close()}}
                    LaunchedEffect(owner){
                        val actions=owner.chat.profiles
                        val draft=actions.storage.save(ai.antigem.data.agent.acp.fileDraft(requireNotNull(peer),project))
                        owner.chat.startProfile(actions.reviewTest(actions.preflight(draft),chat=true),owner::select)
                        check(owner.chat.submit("one"))
                    }
                    if(owner.visible.collectAsState().value) Box(Modifier.size(460.dp,610.dp)){AcpChatPane(owner)}
                }
            }
            fun press(label:String){
                waitFor(label)
                compose.onNodeWithText(label).performScrollTo().performClick()
            }
            val waiting=L.acp.waitingForYou+" · 1"
            try {
                waitFor(waiting)
                compose.onNodeWithText(waiting).performClick()
                compose.onNodeWithTag("acpFileConfirm").assertDoesNotExist()
                press(L.acp.filePreview)
                press(L.acp.fileShare)
                compose.waitUntil(10000){
                    compose.onAllNodesWithText(L.acp.fileRead).fetchSemanticsNodes().isEmpty() &&
                        (compose.onAllNodesWithText(waiting).fetchSemanticsNodes().isNotEmpty())
                }
                if(compose.onAllNodesWithText(L.acp.fileWrite).fetchSemanticsNodes().isEmpty())
                    compose.onNodeWithText(waiting).performClick()
                waitFor(L.acp.fileWrite)
                press(L.acp.filePreview)
                waitFor(L.acp.fileApply)
                check(file.readText()=="one\ntwo\n")
                press(L.acp.fileApply)
                waitFor(L.acp.finished)
                check(file.readText()=="updated\n")
            }finally{
                compose.runOnIdle{mounted=false}
                compose.waitForIdle()
            }
        }
    }

    @Test fun switchInboxRequestsWithKeyboardWithoutApproving() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            var mounted by mutableStateOf(true)
            compose.setContent {
                if(mounted) DesktopTheme(DesktopAppearancePrefs()){
                    val scope=rememberCoroutineScope()
                    val owner=remember { DesktopAcp(scope,home){api} }
                    DisposableEffect(owner){onDispose {owner.close()}}
                    LaunchedEffect(owner){
                        val actions=owner.chat.profiles
                        val draft=actions.storage.save(ai.antigem.data.agent.acp.decisionDraft(requireNotNull(peer),project,2))
                        owner.chat.startProfile(actions.reviewTest(actions.preflight(draft),chat=true),owner::select)
                        check(owner.chat.submit("one"))
                    }
                    if(owner.visible.collectAsState().value) Box(Modifier.size(720.dp,640.dp)){AcpChatPane(owner)}
                }
            }
            val waiting=L.acp.waitingForYou+" · 2"
            try {
                waitFor(waiting)
                compose.onNodeWithText(waiting).performClick()
                waitFor(L.acp.inbox+" · 1/2")
                compose.onNodeWithText(L.acp.close).performSemanticsAction(SemanticsActions.RequestFocus)
                compose.onNodeWithText(L.acp.close).performKeyInput {
                    keyDown(Key.AltLeft);pressKey(Key.DirectionRight);keyUp(Key.AltLeft)
                }
                waitFor(L.acp.inbox+" · 2/2")
                compose.onNodeWithText(L.acp.close).performClick()
                waitFor(waiting)
                compose.onNodeWithText(waiting).performClick()
                waitFor(L.acp.inbox+" · 2/2")
                compose.onNodeWithText(L.acp.cancelRequest).performClick()
                waitFor(L.acp.inbox+" · 1/1")
                compose.onNodeWithText(L.acp.decline).performClick()
                waitFor(L.acp.finished)
            } finally {
                compose.runOnIdle {mounted=false}
                compose.waitForIdle()
            }
        }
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
                    AcpLaunchDialog(owner.chat, select = owner::select)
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
