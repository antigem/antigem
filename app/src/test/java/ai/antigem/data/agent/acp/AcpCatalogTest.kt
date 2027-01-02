package ai.antigem.data.agent.acp

import java.io.IOException
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpCatalogTest {
    @get:Rule val temp = TemporaryFolder()
    private val src = AcpSource("https://catalog.example/index")
    private val linux = AcpHostFacts("linux", "x86_64", "glibc")
    private fun row(id: String, version: String = "1.0.0", dist: String = """"npx":{"package":"example@1.0.0"}""") =
        """{"id":"$id","name":"Example $id","version":"$version","authors":["Studio"],"description":"Test","license":"MIT","license_url":"https://example.org/license","distribution":{$dist}}"""
    private fun data(vararg rows: String, version: String = "1.0.0") =
        """{"version":"$version","agents":[${rows.joinToString(",")}]}""".encodeToByteArray()
    private fun decode(bytes: ByteArray) = AcpCatalog.decode(src, bytes, 0)
    private fun rejected(block: () -> Unit) {
        try { block(); fail("Should refuse unsafe input") } catch (_: IllegalArgumentException) { }
    }

    @Test fun termuxDefaultsAreLocalAndBoundToExactCatalogInputs() {
        val phone = AcpHostFacts("termux", "aarch64")
        val binary = AcpCatalog.seed.agents.single { it.id == "antigravity-acp" }
        val route = checkNotNull(binary.suggestedRoute(phone))
        assertEquals("linux-aarch64", route.target)
        assertEquals(AcpTermuxSetup.GLIBC, binary.termuxSetup(phone, route))
        assertNull(binary.copy(source = src).suggestedRoute(phone))
        assertNull(binary.copy(source = binary.source.copy(preview = true)).suggestedRoute(phone))
        assertNull(binary.copy(version = "9.9.9").suggestedRoute(phone))
        assertNull(binary.copy(routes = listOf(route.copy(args = listOf("--other")))).suggestedRoute(phone))
        assertNull(binary.suggestedRoute(phone.copy(arch = "x86_64")))
        assertNull(binary.suggestedRoute(phone.copy(os = "android")))
        for ((id, flag) in listOf("gemini" to "GEMINI_CLI_NO_RELAUNCH", "qwen-code" to "QWEN_CODE_NO_RELAUNCH")) {
            val entry = AcpCatalog.seed.agents.single { it.id == id }
            val packageRoute = checkNotNull(entry.suggestedRoute(phone))
            assertNotNull(entry.termuxSetup(phone, packageRoute))
            val draft = AcpDocuments.newListingProfile(entry, packageRoute, phone)
            val env = draft.obj("environment")
            assertEquals(listOf("PREFIX"), env.list("inherit").map { it.toString().trim('"') })
            assertEquals("\${agent.data}", env.obj("set").field("HOME"))
            assertEquals("true", env.obj("set").field(flag))
            assertEquals(packageRoute.args, draft.list("args").map { it.toString().trim('"') })
            assertEquals(packageRoute.sha256, draft.obj("source").field("sha256"))
            assertEquals("termux-node", draft.obj("source").field("target"))
            rejected { AcpDocuments.newListingProfile(entry, packageRoute, linux) }
            assertEquals(draft, AcpDocuments.parse(draft.toString()))
            assertNull(entry.termuxSetup(linux, packageRoute))
        }
    }

    @Test fun reviewedSnapshotIsCompleteAndDirectoryIsSeparate() {
        val seed = AcpCatalog.seed
        assertEquals(ACP_SEED_HASH, seed.digest)
        assertEquals(46, seed.agents.size)
        assertEquals("1.0.0", seed.format)
        assertTrue(seed.quarantine.isEmpty())
        val bins = seed.agents.flatMap { it.routes }.filter { it.kind == "binary" }
        assertEquals(150, bins.size)
        assertEquals(37, bins.count { it.sha256 == null })
        assertEquals(listOf(25, 22, 2), listOf("binary", "npx", "uvx").map { k ->
            seed.agents.count { a -> a.routes.any { it.kind == k } }
        })
        val agy = seed.agents.single { it.id == "antigravity-acp" }
        assertTrue(agy.routes.all { it.args == listOf("acp", "--process-per-session") })
        assertEquals(61, AcpCatalog.directory.agents.size)
        assertTrue(AcpCatalog.directory.agents.all { it.routes.isEmpty() && it.website != null })
        assertEquals(0, agy.score("antigravity-acp"))
        assertTrue(agy.score("agy") > 0)
    }

    @Test fun phoneSetupsDoNotPromoteUnreviewedRoutesOrDuplicateOpenCode() {
        val phone = AcpHostFacts("termux", "aarch64")
        val entries = AcpCatalog.seed.agents
        val phoneEntries = entries.filter { it.hasTermuxSetup(phone) }
        val openCode = entries.single { it.id == "opencode" }
        val legacy = entries.single { it.id == "opencode-v2" }
        assertTrue(openCode in phoneEntries)
        assertFalse(legacy in phoneEntries)
        assertEquals("opencode", legacy.termuxCommand(phone))
        val extras = AcpCatalog.directory.agents.mapNotNull { it.preparedTermux(phone) }
        assertEquals(setOf("command-code", "docker-agent"), extras.toSet())
        assertFalse(entries.any { it.hasTermuxSetup(linux) })
        phoneEntries.forEach { entry ->
            assertFalse(entry.copy(source = src).hasTermuxSetup(phone))
            assertFalse(entry.copy(version = "0.0.0").hasTermuxSetup(phone))
            assertFalse(entry.copy(routes = emptyList()).hasTermuxSetup(phone))
            assertFalse(entry.hasTermuxSetup(phone.copy(arch = "x86_64")))
        }
        val codex = entries.single { it.id == "codex-acp" }
        val route = checkNotNull(codex.suggestedRoute(phone))
        assertEquals("termux-bun", route.target)
        val doc = AcpDocuments.newListingProfile(codex, route, phone)
        assertEquals("\${env.PREFIX}/bin/codex", doc.obj("environment").obj("set").field("CODEX_PATH"))
        val goose = entries.single { it.id == "goose" }
        assertTrue(goose in phoneEntries)
        assertNull(goose.suggestedRoute(phone))
        rejected { AcpDocuments.preparedTermux(goose, linux) { error("Must not read the pack") } }
        val prepared = AcpDocuments.preparedTermux(goose, phone) { key ->
            assertEquals("goose", key)
            AcpDocuments.template(name = goose.name).putText("program", "/tmp/goose").toString()
        }
        assertEquals("existing", prepared.field("runtime"))
        assertEquals(goose.key, prepared.obj("source").field("key"))
        assertFalse("managed" in prepared)
    }

    @Test fun tenThousandOfflineRowsAndUnknownDistribution() {
        val bytes = data(*Array(10000) { row("future-$it", dist = """"new-format":{"exec":"ignored"}""") })
        val index = decode(bytes)
        assertEquals(10000, index.agents.size)
        assertEquals(AcpMatch.UNSUPPORTED, index.agents.last().match(linux))
        val result = AcpFilters(query = "future-98").search(listOf(index), linux)
        assertEquals(111, result.size)
        assertEquals("future-98", result.first().id)
        assertEquals(10000, AcpFilters(target = "", tested = false).search(listOf(index), linux).size)
    }

    @Test fun malformedInputsAndAmbiguityAreBounded() {
        val ok = row("a")
        listOf(data(ok, ok), data(ok, version = "2.0.0"), data(ok.replace("\"id\"", "\"id\":\"b\",\"\\u0069d\"")),
            data(ok, version = "1.0.0-preview.1"), byteArrayOf(0xC0.toByte(), 0xAF.toByte()),
            ByteArray(ACP_INDEX_LIMIT + 1), ("[".repeat(25) + "]".repeat(25)).encodeToByteArray(),
            data(row("a", dist = """"binary":{"darwin-aarch64":{"archive":"https://example.org/bin","cmd":"../a"}}""")),
            data(row("a", "1.0.1-preview.1"))).forEach { rejected { decode(it) } }
        val rows = decode(data(ok, row("bad/id"), row("bad", "1.0"), row("bad-url").replace("https://", "file://")))
        assertEquals(1, rows.agents.size)
        assertEquals(3, rows.quarantine.size)
        assertTrue(AcpCatalog.newer("1.1.0-preview.10", "1.1.0-preview.2"))
        assertTrue(AcpCatalog.newer("1.1.0", "1.1.0-preview.10"))
    }

    @Test fun onlyExactTargetsAndRuntimesMatch() {
        val binary = AcpDistribution("binary", target = "linux-x86_64", sha256 = "0".repeat(64))
        assertEquals(AcpMatch.CHECK_INSTALL, linux.match(binary))
        assertEquals(AcpMatch.NO_DIGEST, linux.match(binary.copy(sha256 = null)))
        assertEquals(AcpMatch.UNKNOWN_HOST, linux.copy(libc = null).match(binary))
        for (host in listOf(linux.copy(arch = "aarch64"), linux.copy(libc = "musl"), linux.copy(os = "windows"),
            linux.copy(os = "android"), linux.copy(os = "termux"), linux.copy(os = "darwin"))) {
            assertEquals(AcpMatch.WRONG_HOST, host.match(binary))
        }
        assertEquals(AcpMatch.RUNTIME, linux.match(AcpDistribution("uvx")))
        val hosts = listOf("darwin", "linux", "windows").flatMap { os ->
            listOf("x86_64", "aarch64").map { AcpHostFacts(os, it, "glibc") }
        } + listOf(linux.copy(libc = "musl"), linux.copy(arch = "aarch64", libc = "musl"))
        assertNull(AcpHostFacts.forTarget("linux-x86_64-unknown"))
        assertNull(AcpHostFacts.forTarget("android-aarch64"))
        assertEquals(listOf(24, 25, 25, 23, 23, 13, 9, 8), hosts.map { host ->
            assertEquals(host.target, AcpHostFacts.forTarget(host.target)?.target)
            AcpCatalog.seed.agents.count { a -> a.routes.any { it.target == host.target } }
        })
    }

    @Test fun discoveryDoesNotProbeAndIdsNeverMerge() {
        val folder = temp.newFolder()
        val net = AcpCatalogTransport { _, _, _, _ -> error("Unexpected fetch") }
        val store = AcpCatalogStore(folder, net)
        assertEquals(107, store.library().entries.size)
        assertTrue(folder.listFiles()!!.isEmpty())
        store.manual("codex-acp", "My tool", null)
        store.paste("Team", data(row("codex-acp")))
        rejected { store.manual("codex-acp", "Duplicate", null) }
        val all = store.library().catalogs
        val found = AcpFilters(query = "codex-acp").search(all, linux).filter { it.id == "codex-acp" }
        assertEquals(3, found.map { it.key }.distinct().size)
        val key = found.first { it.source.origin == ACP_PUBLIC }.key
        store.favorite(key)
        store.recent(key)
        val reopen = AcpCatalogStore(folder, net).library()
        assertEquals(listOf(key), reopen.recent)
        assertEquals(key, AcpFilters(AcpSubset.SAVED).search(all, linux, reopen.saved).single().key)
        assertTrue(AcpFilters(query = "opencode").search(all, linux).map { it.id }.containsAll(listOf("opencode", "opencode-v2")))
        assertEquals("kimi", AcpFilters(query = "kimi").search(all, linux).first().id)
        val known = mapOf(key to AcpObservation("1.0.0", ready = true, tested = true))
        for (part in listOf(AcpSubset.READY, AcpSubset.INSTALLED, AcpSubset.UPDATES)) {
            assertEquals(key, AcpFilters(part, tested = true).search(all, linux, observations = known).single().key)
        }
        store.removeManual("codex-acp")
        assertEquals(108, store.library().entries.size)
    }

    @Test fun conditionalRefreshRollbackAndOfflineRecovery() {
        val folder = temp.newFolder()
        var clock = 100L
        var step = 0
        val store = AcpCatalogStore(folder, { url, tag, bearer, icon ->
            assertEquals(src.origin, url)
            assertFalse(icon)
            when (step++) {
                0 -> {
                    assertEquals("TEST_CANARY", bearer)
                    AcpDownload(data(row("x"), row("y")), "v1")
                }
                1 -> { assertEquals("v1", tag); AcpDownload(null, tag) }
                2 -> throw IOException("offline")
                3 -> AcpDownload(data(row("x", "2.0.0")), "v2")
                4 -> AcpDownload(data(row("x")), "downgrade")
                else -> AcpDownload(data(row("x"), row("x")), "duplicates")
            }
        }) { clock }
        fun feed() = store.library().feeds.single { it.source == src }
        store.refresh(src.origin, bearer = "TEST_CANARY")
        clock += 1000
        store.refresh(src.origin)
        assertEquals(clock, feed().index!!.checked)
        try { store.refresh(src.origin); fail() } catch (_: IOException) { }
        rejected { store.refresh(src.origin) }
        assertEquals(2, feed().index!!.agents.size)
        clock += 10000
        store.refresh(src.origin)
        assertEquals(listOf("y"), feed().index!!.removed)
        assertEquals(listOf("x"), feed().index!!.changed)
        rejected { store.refresh(src.origin) }
        clock += 10000
        rejected { store.refresh(src.origin) }
        assertEquals("2.0.0", feed().index!!.agents.single().version)
        store.enable(src, false)
        assertFalse(store.library().catalogs.any { it.source == src })
        store.restore(src)
        store.enable(src, true)
        assertEquals(2, feed().index!!.agents.size)
        assertTrue(folder.walk().filter { it.isFile }.none { it.readText().contains("TEST_CANARY") })
    }

    @Test fun sameLocationHasSeparatePreviewChannel() {
        val store = AcpCatalogStore(temp.newFolder())
        store.paste("release", data(row("x")))
        store.paste("release", data(row("x", "1.1.0-preview.1")), preview = true)
        val all = store.library().catalogs
        assertEquals("1.1.0-preview.1", AcpFilters(preview = true).search(all, linux).single().version)
        assertEquals("1.0.0", AcpFilters(origin = "local/release", preview = false).search(all, linux).single().version)
    }

    @Test fun untrustedHostsNeverReceiveCredentialsOrRequests() {
        val store = AcpCatalogStore(temp.newFolder(), { _, _, _, _ -> error("network") })
        listOf("file:///tmp/x", "http://example.com", "https://127.0.0.1", "https://[::1]", "https://0x7f000001",
            "https://example.com@other.example", "https://example.org?token=test", "https://example.org#pass",
            "https://x.local", "https://example.org:8443", ACP_PUBLIC).forEach {
            rejected { store.refresh(it, bearer = "synthetic") }
        }
        listOf("0.0.0.0", "10.0.0.2", "172.17.0.3", "169.254.169.254", "100.80.0.1", "192.168.1.1",
            "127.0.0.1", "::1", "fe80::1", "fc00::1", "2001:db8::1").forEach {
            assertFalse(catalogAddress(InetAddress.getByName(it)))
        }
        assertTrue(catalogAddress(InetAddress.getByName("1.1.1.1")))
        rejected { ByteArray(33).inputStream().acpBounded(32) }
    }

    @Test fun damagedSnapshotsDoNotEraseOtherListsOrOverwritePrivateState() {
        val folder = temp.newFolder()
        val store = AcpCatalogStore(folder)
        store.paste("Test", data(row("one")))
        store.paste("Test", data(row("two")))
        val source = AcpSource("local/Test")
        val index = store.library().catalogs.single { it.source == source }
        val dir = folder.resolve("acp/catalog")
        dir.resolve(source.disk).resolve(index.digest + ".json").writeText("partial")
        assertEquals(107, store.library().entries.size)
        store.restore(source)
        assertEquals("one", store.library().catalogs.single { it.source == source }.agents.single().id)
        val pointer = dir.resolve("sources.json")
        pointer.writeText("partial")
        assertTrue(store.library().unreadable)
        assertEquals(107, store.library().entries.size)
        rejected { store.favorite("unavailable") }
        assertEquals("partial", pointer.readText())
    }

    @Test fun iconsAreLazyBoundedAndInert() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16"><path d="M1 1 L4 5 Z"/></svg>"""
        var hits = 0
        val store = AcpCatalogStore(temp.newFolder(), { _, etag, auth, icon ->
            assertTrue(icon); assertNull(auth); assertNull(etag)
            hits++
            AcpDownload(svg.encodeToByteArray(), null)
        })
        val row = store.library().catalogs.first().agents.first()
        assertEquals(0, hits)
        repeat(2) { assertEquals(listOf("M1 1 L4 5 Z"), store.icon(row).paths) }
        assertEquals(1, hits)
        listOf("<script/>", "<image href='x'/>", "<!DOCTYPE x>", "<use/>", "<style/>").forEach {
            rejected { AcpIcon.decode(svg.replace("<path", "$it<path").encodeToByteArray()) }
        }
        rejected { AcpIcon.decode(svg.replace("16 16", "9000 9000").encodeToByteArray()) }
        rejected { AcpIcon.decode(ByteArray(65537)) }
    }
}
