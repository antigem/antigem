package ai.antigem.data.local

/** Pure source-file rewriting for Termux mirrors; kept apart from file and network I/O so it can be unit tested. */
internal object TermuxMirrorSources {
    /** The mirror definition termux-tools reads from `etc/termux/chosen_mirrors`. */
    fun mirrorFileText(mirror: TermuxMirror): String = buildString {
        appendLine("# AntiGem: ${mirror.name}")
        appendLine("WEIGHT=1")
        appendLine("MAIN=\"${mirror.main}\"")
        appendLine("ROOT=\"${mirror.root}\"")
        appendLine("X11=\"${mirror.x11}\"")
    }

    /** Replaces the `URIs:` line of a deb822 source file, or adds one when the file has none. */
    fun replaceDeb822Uri(text: String, url: String): String {
        val uriLine = Regex("""(?m)^(\s*URIs:\s*).*$""")
        return if (uriLine.containsMatchIn(text)) {
            uriLine.replace(text) { match -> match.groupValues[1] + url }
        } else {
            text.trimEnd() + "\nURIs: $url\n"
        }
    }

    /** Replaces the package URLs of any main/root/X11 `deb` lines and keeps comments and other lines. */
    fun replaceDebList(text: String, mirror: TermuxMirror, appendMain: Boolean): String {
        val main = Regex("""^(\s*deb\s+)\S+(\s+stable\s+main\s*)$""")
        val root = Regex("""^(\s*deb\s+)\S+(\s+root\s+stable\s*)$""")
        val x11 = Regex("""^(\s*deb\s+)\S+(\s+x11\s+main\s*)$""")
        var mainFound = false
        val lines = text.lines().map { line ->
            when {
                main.matches(line) -> {
                    mainFound = true
                    main.replace(line) { m -> m.groupValues[1] + mirror.main + m.groupValues[2] }
                }
                root.matches(line) -> root.replace(line) { m -> m.groupValues[1] + mirror.root + m.groupValues[2] }
                x11.matches(line) -> x11.replace(line) { m -> m.groupValues[1] + mirror.x11 + m.groupValues[2] }
                else -> line
            }
        }.toMutableList()
        if (appendMain && !mainFound) lines.add("deb ${mirror.main} stable main")
        return lines.joinToString("\n").trimEnd('\n') + "\n"
    }
}
