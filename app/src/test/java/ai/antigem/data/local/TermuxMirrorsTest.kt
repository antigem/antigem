package ai.antigem.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxMirrorsTest {
    private val mirror = TermuxMirrors.official

    @Test
    fun catalogHasUniqueIdsAndOfficialDefaults() {
        assertEquals(TermuxMirrors.all.size, TermuxMirrors.all.map { it.id }.toSet().size)
        assertSame(mirror, TermuxMirrors.byId("packages.termux.dev"))
        assertNull(TermuxMirrors.byId(null))
        assertNull(TermuxMirrors.byId("not-a-mirror"))
        assertEquals("packages.termux.dev", mirror.id)
        assertEquals(TermuxMirrorRegion.DEFAULT, mirror.region)
        assertTrue(TermuxMirrors.byRegion.getValue(TermuxMirrorRegion.DEFAULT).contains(mirror))
        assertTrue(TermuxMirrors.all.none { it.id == "packages.termux.dev" && it.region == TermuxMirrorRegion.EUROPE })
    }

    @Test
    fun rewriteDeb822ReplacesUriOrAddsIt() {
        val source = """
            Types: deb
            URIs: https://old.example/termux-main
            Suites: stable
            Components: main
        """.trimIndent() + "\n"
        assertEquals(
            "Types: deb\nURIs: ${mirror.main}\nSuites: stable\nComponents: main\n",
            TermuxMirrorSources.replaceDeb822Uri(source, mirror.main)
        )
        assertEquals(
            "Types: deb\nSuites: stable\nURIs: ${mirror.main}\n",
            TermuxMirrorSources.replaceDeb822Uri("Types: deb\nSuites: stable\n", mirror.main)
        )
    }

    @Test
    fun rewriteDebListKeepsCommentsAndOtherLines() {
        val source = """
            # old mirror
            deb https://old.example/termux-main stable main
            deb https://old.example/termux-root root stable
            deb https://old.example/termux-x11 x11 main
            deb https://other.example/repo stable main
            # trailing note
        """.trimIndent() + "\n"
        assertEquals(
            "# old mirror\n" +
                "deb ${mirror.main} stable main\n" +
                "deb ${mirror.root} root stable\n" +
                "deb ${mirror.x11} x11 main\n" +
                "deb https://other.example/repo stable main\n" +
                "# trailing note\n",
            TermuxMirrorSources.replaceDebList(source, mirror, appendMain = true)
        )
    }

    @Test
    fun rewriteDebListAppendsMainOnlyWhenRequested() {
        val extra = """
            # x11 only
            deb https://old.example/termux-x11 x11 main
        """.trimIndent() + "\n"
        assertEquals(
            "# x11 only\ndeb ${mirror.x11} x11 main\ndeb ${mirror.main} stable main\n",
            TermuxMirrorSources.replaceDebList(extra, mirror, appendMain = true)
        )
        assertEquals(
            "# x11 only\ndeb ${mirror.x11} x11 main\n",
            TermuxMirrorSources.replaceDebList(extra, mirror, appendMain = false)
        )
    }

    @Test
    fun mirrorFileDefinesAllThreeRepositories() {
        val text = TermuxMirrorSources.mirrorFileText(mirror)
        assertTrue(text.contains("WEIGHT=1"))
        assertTrue(text.contains("MAIN=\"${mirror.main}\""))
        assertTrue(text.contains("ROOT=\"${mirror.root}\""))
        assertTrue(text.contains("X11=\"${mirror.x11}\""))
    }
}
