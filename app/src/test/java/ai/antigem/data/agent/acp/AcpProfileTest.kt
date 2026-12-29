package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AcpProfileTest {
    @get:Rule val temp = TemporaryFolder()

    private val example = """
        {
          "formatVersion": 1, "label":"Reviewer", "enabled":false,
          "protocol":{"preferred":2, "allowed":[2,1]},
          "program":"RUNTIME/tools/example-agent", "cwd":"WORKSPACE",
          "variables":{"style":"normal"},
          "args":["acp","--style","STYLE","--label","Review A","--tag","ui","--tag","api"],
          "environment":{
            "inherit":["LANG"], "set":{"PROJECT_ROOT":"WORKSPACE","OPTIONAL_NOTE":""},
            "secretRefs":{"EXAMPLE_TOKEN":"review-account"}, "unset":["DEBUG"]
          },
          "mcpServers":[], "options":[{"configId":"example-effort","choice":"high","required":true}],
          "future":{"field":42}
        }
    """.trimIndent().replace("RUNTIME","\${runtime.home}").replace("WORKSPACE","\${workspace.path}").replace("STYLE","\${var.style}")

    @Test fun mandatoryRequirementsSurviveCopiesAndBlockLegacyHosts(){
        val doc=AcpDocuments.parse(example).putValue("requiredExtensions",buildJsonArray { add("_lab/legacy") })
        val next=AcpDraft(document=doc,project="/work").copyAsNew()
        assertEquals("extension_required",next.input().compatibilityIssues().single().jsonObject.field("code"))
        assertEquals(doc["requiredExtensions"],AcpDocuments.portable(doc)["requiredExtensions"])
        assertTrue(runCatching { next.copy(document=doc.putValue("requiredExtensions",JsonPrimitive(true))).input() }.isFailure)
        assertTrue(runCatching { AcpDisplayRule("session/prompt","percent",1,false,0) }.isFailure)
        assertTrue(runCatching { AcpDisplayRule("_vendor/event","shell",1,false,0) }.isFailure)
        kotlinx.coroutines.runBlocking {
            val legacy=object:AcpBridge{
                override val connection="test"
                override suspend fun post(action:String,body:JsonObject):JsonElement {
                    require(action=="profile_preflight")
                    return buildJsonObject { put("revision",1);put("host","test");put("fingerprint","a".repeat(64)) }
                }
            }
            val actions=AcpProfileActions(AcpProfileStore(temp.newFolder())){legacy}
            val check=actions.preflight(next)
            assertFalse(check.passed)
            assertTrue(runCatching{actions.reviewTest(check,true)}.isFailure)
        }
    }

    @Test fun reviewedDisplaysAreIndependentAndNeverSend(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()){endpoint->
            val api=AcpSendCounts(endpoint)
            val home=temp.newFolder()
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            try{
                for(v in 1..2){
                    val draft=workDraft(requireNotNull(peer),temp.newFolder(),v,"compat")
                    val mandatory=draft.copy(document=draft.document.putValue("requiredExtensions",buildJsonArray{add("session/rewind")}))
                    assertFalse(backend.profiles.preflight(mandatory).passed)
                    openWork(backend,draft)
                    val owner=backend.participant().chat
                    val before=backend.compatibility(owner)
                    assertEquals(v,before.dialect)
                    assertEquals(2,before.mappings.size)
                    assertTrue(before.mappings.none{it.enabled})
                    val enabled=backend.compatibility(owner,before,before.mappings.first())
                    assertTrue(runCatching{backend.compatibility(owner,before,before.mappings.first())}.isFailure)
                    assertTrue(runCatching{backend.compatibility("wrong",enabled,enabled.mappings.first())}.isFailure)
                    assertTrue(enabled.mappings.first().enabled)
                    assertFalse(enabled.mappings.last().enabled)
                    assertEquals(v-1,api.prompts.size)
                    assertTrue(backend.submit("public check"))
                    backend.isStreaming.first{!it}
                    val observed=backend.compatibility(owner)
                    assertEquals("42%",observed.mappings.first().last)
                    assertEquals("",observed.mappings.last().last)
                    assertTrue(observed.opaque>0)
                    assertFalse(observed.toString().contains("canary"))
                    val off=backend.compatibility(owner,observed,observed.mappings.first())
                    assertTrue(off.mappings.none{it.enabled||it.last.isNotEmpty()})
                    assertEquals(v,api.prompts.size)
                    assertEquals(owner,backend.participant().chat)
                }
            }finally{backend.close()}
        }
    }

    @Test fun versionedExamplePreservesExtensionsAndStripsPortableSecrets() {
        val doc = AcpDocuments.parse(example)
        assertEquals(doc, AcpDocuments.parse(doc.pretty()))
        assertEquals("42", doc.obj("future").field("field"))
        assertEquals(2, doc.list("args").count { it == JsonPrimitive("--tag") })
        val portable = AcpDocuments.portable(doc.putText("account","private-account").putText("program","/private/bin"))
        assertEquals(portable, AcpDocuments.parse(portable.pretty()))
        for (term in listOf("/private", "private-account", "review-account", "Review A", "Reviewer", "future", "LANG")) {
            assertFalse(term, portable.toString().contains(term))
        }
        val imported = AcpDocuments.import(example.replace("false", "true"), false)
        assertEquals(JsonPrimitive(false), imported["enabled"])
        val mapped = AcpDocuments.import("""{"command":"/My tools/agent","args":["","--","a b"],"env":{"A":"1"}}""", true)
        assertEquals("", mapped.list("args").first().jsonPrimitive.content)
        assertEquals("1", mapped.obj("environment").obj("set").field("A"))
        assertTrue(runCatching { AcpDocuments.import("""{"command":"node --run scripts"}""", true) }.isFailure)
    }

    @Test fun duplicateKeysAndUnsafeCredentialSinksAreRejected() {
        for (data in listOf(example.replace("\"label\"", "\"label\":\"b\",\"l\\u0061bel\""),
            example.replace("\"style\":\"normal\"", "\"style\":\"Bearer CANARY_1122\""),
            example.replace("OPTIONAL_NOTE","PASSWORD"), example.replace("--style","--api-key"),
            example.replace("[\"DEBUG\"]","[\"LANG\"]"), example.replace("\"preferred\":2","\"preferred\":3"),
            example.replace("normal", "\\u0000"), example.replace("normal", "\\uD800"),
            example.replace("\"field\":42", "\"token\":\"CANARY_1122\""))) {
            val failure = runCatching { AcpDocuments.parse(data) }.exceptionOrNull()
            assertNotNull(failure)
            assertFalse(failure.toString().contains("CANARY_1122"))
        }
        assertTrue(runCatching { AcpDocuments.raw("[".repeat(25) + "]".repeat(25)) }.isFailure)
        assertTrue(runCatching { AcpDocuments.oneUse("""{"args":"shell string"}""") }.isFailure)
    }

    @Test fun dotenvImportSupportsExplicitEmptyAndReportsConflictsWithoutSensitiveContent() {
        val data = AcpDocuments.dotenv("# ignored\nA=1=2 # trailing\nB=' hi # there '\nC=\nAPI_KEY=ENV_CANARY", setOf("A"))
        assertEquals(mapOf("A" to "1=2", "B" to " hi # there ", "C" to ""), data.data)
        assertEquals(setOf("A"), data.conflicts)
        assertEquals(setOf("API_KEY"), data.secrets)
        assertFalse(data.toString().contains("ENV_CANARY"))
        for (line in listOf("A=first\nA=last", "export KEY=hi", "P=$(touch nowhere)", "X=\${env.X}", "X='unfinished")) {
            assertTrue(runCatching { AcpDocuments.dotenv(line, emptySet()) }.isFailure)
        }
    }

    @Test fun everyReviewedDistributionCanSeedAnInactiveDraft() {
        var count = 0
        for (entry in AcpCatalog.seed.agents) {
            for (dist in entry.routes) {
                val doc = AcpDocuments.parse(AcpDocuments.fromCatalog(entry, dist).toString())
                assertEquals(entry.key, doc.obj("source").field("key"))
                assertEquals(JsonPrimitive(false), doc["enabled"])
                assertEquals(dist.args, doc.list("args").map { it.jsonPrimitive.content })
                count++
            }
        }
        assertEquals(174, count)
    }

    @Test fun stableRevisionConflictAndThreeWayMerge() {
        val dir = temp.newFolder()
        val one = AcpProfileStore(dir)
        val two = AcpProfileStore(dir)
        val initial = one.save(AcpDraft(document = AcpDocuments.parse(example)))
        val mine = initial.copy(document = initial.document.putText("cwd", "/local").putText("label","Mine"))
        val theirs = two.save(initial.copy(document = initial.document.putText("model","x").putText("label","Theirs")))
        assertEquals(theirs, assertThrows(AcpConflict::class.java) { one.save(mine) }.latest)
        val diff = AcpDocuments.merge(initial.document, mine.document, theirs.document)
        assertEquals(listOf("/label"), diff.conflicts)
        val resolved = AcpDocuments.merge(initial.document, mine.document, theirs.document, diff.conflicts.toSet())
        val saved = one.save(theirs.copy(document = resolved.result))
        assertEquals(3L, saved.revision)
        assertEquals("x", saved.document.field("model"))
        assertEquals("Mine", saved.label)
        assertEquals("/local", saved.document.field("cwd"))
        val changes = AcpDocuments.changes(initial.document, saved.document)
        assertTrue(changes.single { it.path == "cwd" }.requiresReview)
        assertFalse(changes.single { it.path == "label" }.requiresReview)
        assertNotEquals(saved.id, saved.copyAsNew().id)
        assertEquals(0L, saved.copyAsNew().revision)
        assertEquals(initial.document, two.save(initial.copy(revision = saved.revision)).document)
    }

    @Test fun rollbackCannotRepairOverAnIncompatibleProfile(){
        for(mode in listOf("envelope","document","futureField")){
            val root=temp.newFolder()
            val store=AcpProfileStore(root)
            val old=store.save(AcpDraft(document=AcpDocuments.parse(example)))
            val latest=store.save(old.copy(document=old.document.putText("label","New")))
            val path=root.resolve("acp/profiles/"+old.id+".json")
            val original=Json.parseToJsonElement(path.readText()).jsonObject
            val incompatible=when(mode){
                "envelope"->original.putValue("version",JsonPrimitive(2))
                "futureField"->original.putText("newEnvelope","unknown")
                else->original.putValue("revisions",JsonArray(original.list("revisions").map{
                    it.jsonObject.putValue("document",it.jsonObject.obj("document").putValue("formatVersion",JsonPrimitive(2)))
                }))
            }
            path.writeText(incompatible.toString())
            val saved=path.readBytes()
            assertEquals(listOf(old.id),store.list().incompatible)
            assertTrue(store.list().corrupt.isEmpty())
            assertTrue(runCatching{store.recover(old.id)}.isFailure)
            assertTrue(runCatching{store.save(latest)}.isFailure)
            assertArrayEquals(saved,path.readBytes())
            val rollback=temp.newFolder()
            root.resolve("acp/profiles/"+old.id+".previous").copyTo(rollback.resolve("acp/profiles/"+old.id+".json"))
            assertEquals(old,AcpProfileStore(rollback).current(old.id))
            assertArrayEquals(saved,path.readBytes())
        }
    }

    @Test fun damagedProfileIsIsolatedAndRecoversPriorRevision() {
        val dir = temp.newFolder()
        val store = AcpProfileStore(dir)
        val first = store.save(AcpDraft(document = AcpDocuments.parse(example)))
        val other = store.save(first.copyAsNew())
        val head = store.save(first)
        repeat(15) { store.save(requireNotNull(store.current(other.id))) }
        assertEquals(10, store.revisions(other.id).size)
        dir.resolve("acp/profiles/" + head.id + ".json").writeText("{")
        assertEquals(listOf(first.id), store.list().corrupt)
        assertEquals(other.id, store.list().entries.single().id)
        assertEquals(first, store.recover(head.id))
        assertEquals(2, store.list().entries.size)
        assertTrue(runCatching { store.current("../invalid") }.isFailure)
    }

    @Test fun realHostPreflightSessionsRevokeStaleReviewsAndClearSecrets() {
        val storage = AcpProfileStore(temp.newFolder())
        org.junit.Assume.assumeTrue(!System.getenv("ANTIGEM_ACP_TEST_BRIDGE").isNullOrBlank())
        val program = File(requireNotNull(System.getenv("ANTIGEM_ACP_TEST_BRIDGE"))).canonicalPath
        val cwd = temp.newFolder("Review A").canonicalPath
        val document = AcpDocuments.template().putText("program",program)
            .putValue("args",JsonArray(listOf(JsonPrimitive("--acp-fixture"))))
            .putValue("environment", buildJsonObject { putJsonObject("secretRefs") { put("EXAMPLE_TOKEN","slot") } })
        val draft = storage.save(AcpDraft(document = document, project = cwd))
        val canary = "SYNTHETIC_77"
        withAcpBridge(temp.newFolder()) { api ->
            val actions = AcpProfileActions(storage) { api }
            val missing = actions.preflight(draft)
            assertFalse(missing.passed)
            actions.bind(draft,"slot",canary,missing)
            val checked = actions.preflight(draft)
            assertTrue(checked.report.toString(),checked.passed)
            assertFalse(checked.report.toString().contains(canary))
            val review = actions.reviewTest(checked)
            assertFalse(review.inspection.toString().contains(canary))
            assertEquals(1,actions.test(review))
            assertTrue(runCatching { actions.test(review) }.isFailure)
            val other = actions.preflight(draft, """{"variables":{"label":"only this test"}}""")
            assertNotEquals(other.report.field("fingerprint"), checked.report.field("fingerprint"))
            val stale = actions.reviewTest(other)
            storage.save(draft.copy(document = draft.document.putText("label","edited")))
            assertTrue(runCatching { actions.test(stale) }.isFailure)
            assertFalse(storage.current(draft.id)!!.document.toString().contains("only this test"))
            assertFalse(storage.current(draft.id)!!.document.toString().contains(canary))
        }
        withAcpBridge(temp.newFolder()) { api ->
            val reopened = AcpProfileActions(storage) { api }
            assertFalse(reopened.preflight(storage.current(draft.id)!!).passed)
        }
    }
}
