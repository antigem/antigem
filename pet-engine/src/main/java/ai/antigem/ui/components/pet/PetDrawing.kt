package ai.antigem.ui.components.pet

import ai.antigem.i18n.L

/** Arenita's pets: only Arenita herself, plus picture pets the user imports. [id] is what Settings saves. */
enum class PetKind(val id: String, val emoji: String, val treatEmoji: String, val specialEmoji: String) {
    ARENITA("arenita", "🏖️", "🌽", "🌀"),
    /** A picture pet from a pet pack (its saved pack ID); its name, treat and move come from the pack. */
    PACK("pack", "🐾", "🍪", "✨");

    val displayName: String get() = when (this) {
        ARENITA -> L.pets.arenita.name
        PACK -> L.pets.packs.kindName
    }

    /** A few words under the name in the pet grid. */
    val tag: String get() = when (this) {
        ARENITA -> L.pets.arenita.tag
        PACK -> L.pets.packs.kindTag
    }

    /** What it is and does (the pet's own settings page). */
    val about: String get() = when (this) {
        ARENITA -> L.pets.arenita.about
        PACK -> L.pets.packs.kindAbout
    }

    /** The color sets (palette index = position); each pet's art has the same count. */
    val lookNames: List<String> get() = when (this) {
        ARENITA -> listOf(L.pets.arenita.lookArena, L.pets.arenita.lookLago, L.pets.arenita.lookVolcan, L.pets.arenita.lookNoche)
        PACK -> emptyList()
    }

    /** The pet's one extra choice, or null. */
    val optionLabel: String? get() = null

    val optionValues: List<String> get() = emptyList()

    val defaultOption: Int get() = 0

    /** The signature move's name on the long-press menu and in Settings. */
    fun specialLabel(look: PetLook): String = when (this) {
        ARENITA -> L.pets.arenita.special
        PACK -> L.pets.packs.special
    }

    companion object {
        fun of(id: String?): PetKind = entries.firstOrNull { it.id == id } ?: ARENITA
        /** The code-drawn pets (the gallery's first part): only Arenita. */
        val drawn: List<PetKind> get() = listOf(ARENITA)
    }
}

/** One pet's look: color set, its extra option (-1 = the pet's default) and a nickname ("" = its own name). */
data class PetLook(val palette: Int = 0, val option: Int = -1, val nickname: String = "") {
    fun option(kind: PetKind): Int = if (option in kind.optionValues.indices) option else kind.defaultOption
    fun name(kind: PetKind): String = nickname.trim().ifEmpty { kind.displayName }
}

/** Ready-made battery / smoothness settings: still after [restAfter] s (0 = never), hover and moving frame rates. */
enum class PetPower(val restAfter: Int, val idleFps: Int, val moveFps: Int) {
    SAVER(2, 20, 30),
    BALANCED(5, 30, 0),
    LIVELY(15, 30, 0),
    ALWAYS(0, 30, 0)
}

/** Builds the art for [kind] in [look] at [d] px per dp (already times the user's size). */
fun createPetArt(kind: PetKind, look: PetLook, d: Float): PetArt {
    val p = look.palette.coerceIn(0, 3)
    return ArenitaArt(d, p) // PACK needs its id: see createArtFor; Arenita shows meanwhile
}

/** What a pet says. Shared lines for everyone, plus each pet's own hello, taps, signature move and treat. */
class PetLines(
    private val kind: PetKind,
    private val petName: String,
    private val axe: Boolean = true, // kept for callers; Arenita has no axe
    /** A picture pet's own lines by kind (hello, tap, work, done...): used first. */
    private val custom: Map<String, List<String>> = emptyMap(),
    private val emoji: String = kind.emoji,
    private val special: String = ""
) {
    private fun c(key: String): String? = custom[key]?.randomOrNull()?.replace("{name}", petName)

    fun name(): String = c("name") ?: L.pets.common.imName(petName, emoji)

    fun hello(): String = c("hello") ?: listOf("¡Hola! 👋", L.pets.arenita.hello, L.components.floatingMascot.helloFriend).random()
    fun tap(): String = c("tap") ?: (listOf(
        L.pets.arenita.tap1, L.pets.arenita.tap2, L.pets.arenita.tap3, L.pets.arenita.tap4, L.pets.arenita.tap5,
        L.components.floatingMascot.heheThatTickles, L.components.floatingMascot.youreDoingGreat
    ) + name()).random()
    fun special(): String = c("special") ?: if (kind == PetKind.PACK) special.ifEmpty { "✨" } else L.pets.arenita.specialLine
    fun special2(): String = special()
    fun eat(): String = c("eat") ?: listOf(L.pets.common.yum, L.pets.arenita.eat).random()
    fun work(): String = c("work") ?: listOf(L.components.floatingMascot.onIt, L.pets.arenita.work).random()
    fun grab(): String = c("grab") ?: listOf("Woah! 😲", L.components.floatingMascot.whereAreWeGoing, L.components.floatingMascot.upWeGo, L.components.floatingMascot.carefulWithMe).random()
    fun fling(): String = c("fling") ?: listOf("Wheeee! 🚀", "Yaaay! 🎢", L.components.floatingMascot.woohoo).random()
    fun ouch(): String = c("ouch") ?: listOf("Ouch! 💫", L.components.floatingMascot.oof, "Bonk! 🤕").random()
    fun dizzy(): String = c("dizzy") ?: listOf(L.components.floatingMascot.woahDizzy, L.components.floatingMascot.theRoomIsSpinning).random()
    fun angry(): String = c("angry") ?: listOf(L.components.floatingMascot.heyStopPoking, L.components.floatingMascot.grrThatsEnough).random()
    fun wake(): String = c("wake") ?: listOf(L.components.floatingMascot.huhImAwake, L.components.floatingMascot.fiveMoreMinutes, L.components.floatingMascot.whaOhHi).random()
    fun done(): String = c("done") ?: listOf("Done! ✨", L.components.floatingMascot.taDa, L.components.floatingMascot.allFinished).random()
    fun dance(): String = c("dance") ?: L.components.floatingMascot.letsDance
    fun nap(): String = c("nap") ?: L.components.floatingMascot.napTime
    fun bye(): String = c("bye") ?: L.components.floatingMascot.byeBye
    /** A chat waits for the user ([appLine] is the app's own "X needs you"). */
    fun waiting(chatTitle: String, appLine: String): String = c("waiting")?.replace("{chat}", chatTitle) ?: appLine
    fun failed(line: String): String = c("error") ?: line

    companion object {
        val EMPTY get() = PetLines(PetKind.ARENITA, "Arenita")
    }
}
