package ai.antigem.data.local

import android.content.Context
import android.system.Os
import android.system.OsConstants
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * The Termux package mirror picked during first setup. It is remembered for the next install and, when the Termux
 * environment already exists, written into it right away.
 */
object TermuxMirrorManager {
    private const val PREFS = "termux_mirror"
    private const val KEY_MIRROR = "mirror_id"
    private const val MIRROR_DIR = "etc/termux/mirrors/antigem"

    private val probeClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    fun selected(context: Context): TermuxMirror? {
        val id = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MIRROR, null)
        return TermuxMirrors.byId(id)
    }

    /** The mirror in use: the saved pick, or the official repository when nothing was picked. */
    fun current(context: Context): TermuxMirror = selected(context) ?: TermuxMirrors.official

    /**
     * Saves [mirror] and, when Termux is already installed, switches its package sources now.
     * Returns true when the environment was changed now, false when the choice is only saved for the next install.
     */
    fun apply(context: Context, mirror: TermuxMirror): Boolean {
        val app = context.applicationContext
        val known = TermuxMirrors.byId(mirror.id) ?: throw IllegalArgumentException("Unknown Termux mirror")
        val installed = LocalEnvironmentManager.isTermuxInstalled(app)
        if (installed) applyToPrefix(LocalEnvironmentManager.getPrefixDir(app), known)
        check(
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_MIRROR, known.id).commit()
        )
        return installed
    }

    /** Applies the saved mirror while a bootstrap is configured; returns it when one was saved. */
    fun applySelected(context: Context, prefix: File): TermuxMirror? {
        val mirror = selected(context) ?: return null
        applyToPrefix(prefix, mirror)
        return mirror
    }

    /** Checks that the mirror serves its `dists/stable/Release` metadata. */
    fun isReachable(mirror: TermuxMirror): Boolean = runCatching {
        val base = mirror.main.trimEnd('/')
        val request = Request.Builder()
            .url("$base/dists/stable/Release")
            .head()
            .header("User-Agent", "AntiGem")
            .build()
        probeClient.newCall(request).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /**
     * Switches the package sources under [prefix] to [mirror]. Both the apt source files and termux-tools' chosen
     * mirror are updated, so older and newer Termux versions keep using the picked mirror. Cached apt lists are
     * dropped because they belong to the previous repository.
     */
    fun applyToPrefix(prefix: File, mirror: TermuxMirror) {
        val apt = File(prefix, "etc/apt")
        val sourcesDir = File(apt, "sources.list.d")
        val mainSources = File(sourcesDir, "main.sources")
        val hasMainSources = mainSources.isFile
        if (hasMainSources) {
            writeText(mainSources, TermuxMirrorSources.replaceDeb822Uri(mainSources.readText(), mirror.main))
        }

        val sourcesList = File(apt, "sources.list")
        if (sourcesList.isFile) {
            writeText(
                sourcesList,
                TermuxMirrorSources.replaceDebList(sourcesList.readText(), mirror, appendMain = !hasMainSources)
            )
        } else if (!hasMainSources) {
            writeText(sourcesList, "deb ${mirror.main} stable main\n")
        }

        for ((name, url) in listOf("root.sources" to mirror.root, "x11.sources" to mirror.x11)) {
            val file = File(sourcesDir, name)
            if (file.isFile) writeText(file, TermuxMirrorSources.replaceDeb822Uri(file.readText(), url))
        }
        for (name in listOf("root.list", "x11.list")) {
            val file = File(sourcesDir, name)
            if (file.isFile) {
                writeText(file, TermuxMirrorSources.replaceDebList(file.readText(), mirror, appendMain = false))
            }
        }

        val termux = File(prefix, "etc/termux")
        val mirrorDir = File(prefix, MIRROR_DIR)
        if (!mirrorDir.exists() && !mirrorDir.mkdirs()) {
            throw IllegalStateException("Could not create $MIRROR_DIR")
        }
        val mirrorFile = File(mirrorDir, mirror.id.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        val mirrorText = TermuxMirrorSources.mirrorFileText(mirror)
        writeText(mirrorFile, mirrorText)

        // Replace chosen_mirrors atomically: a symlink to our mirror file, or a regular copy if symlinks fail.
        val chosen = File(termux, "chosen_mirrors")
        val tmpChosen = File(termux, ".chosen_mirrors.tmp")
        deleteEntry(tmpChosen)
        try {
            Os.symlink(mirrorFile.absolutePath, tmpChosen.absolutePath)
        } catch (_: Exception) {
            writeText(tmpChosen, mirrorText)
        }
        if (chosen.isDirectory && !isSymlink(chosen)) {
            if (!chosen.deleteRecursively()) throw IllegalStateException("Could not replace ${chosen.absolutePath}")
        }
        try {
            Os.rename(tmpChosen.absolutePath, chosen.absolutePath)
        } catch (e: Exception) {
            runCatching { deleteEntry(tmpChosen) }
            throw e
        }

        clearAptLists(prefix)
    }

    /** Deletes repository-specific apt metadata so package commands fetch fresh lists for the new mirror. */
    private fun clearAptLists(prefix: File) {
        val lists = File(prefix, "var/lib/apt/lists")
        lists.listFiles()?.forEach { entry ->
            if (entry.name !in setOf("lock", "partial", "auxfiles")) {
                runCatching { entry.deleteRecursively() }
            }
        }
        val cache = File(prefix, "var/cache/apt")
        for (name in listOf("pkgcache.bin", "srcpkgcache.bin")) {
            runCatching { File(cache, name).delete() }
        }
    }

    /** Writes through a temporary file and an atomic rename, so a killed process never leaves half a source file. */
    private fun writeText(file: File, text: String) {
        val parent = file.parentFile
            ?: throw IllegalStateException("No parent directory for ${file.absolutePath}")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("Could not create ${parent.absolutePath}")
        }
        val tmp = File(parent, ".${file.name}.tmp")
        deleteEntry(tmp)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            runCatching { Os.chmod(tmp.absolutePath, 420) }
            Os.rename(tmp.absolutePath, file.absolutePath)
        } catch (e: Exception) {
            runCatching { deleteEntry(tmp) }
            throw e
        }
    }

    private fun isSymlink(file: File): Boolean =
        runCatching { OsConstants.S_ISLNK(Os.lstat(file.absolutePath).st_mode) }.getOrDefault(false)

    private fun deleteEntry(file: File) {
        val link = isSymlink(file)
        if (link || file.isFile) {
            if (!file.delete()) throw IllegalStateException("Could not replace ${file.absolutePath}")
        } else if (file.isDirectory && !file.deleteRecursively()) {
            throw IllegalStateException("Could not replace ${file.absolutePath}")
        }
    }
}
