package io.github.memes4phil.oeffispotti.ui.art

import kotlin.random.Random

/** One piece in one style. */
data class ArtChoice(val subject: ArtSubject, val style: ArtStyle) {
    /** Asset file name, as `tools/build-art.mjs` writes it. */
    val file: String get() = "${style.token}-${subject.token}.json"
}

/** The art style setting of the More screen. */
enum class ArtStyleSetting { RANDOM, BLOCKS, LINES }

/** Random choices of art. Pure: the random source comes in. */
object ArtPicker {
    /** What the header of the start screen may show: the logo or one of the four vehicles. */
    val HEADER: List<ArtSubject> = listOf(ArtSubject.LOGO, ArtSubject.BIM, ArtSubject.UBAHN, ArtSubject.SBAHN, ArtSubject.BADNER)

    fun style(setting: ArtStyleSetting, random: Random): ArtStyle = when (setting) {
        ArtStyleSetting.BLOCKS -> ArtStyle.BLOCKS
        ArtStyleSetting.LINES -> ArtStyle.LINES
        ArtStyleSetting.RANDOM -> ArtStyle.entries[random.nextInt(ArtStyle.entries.size)]
    }

    /**
     * A random subject of [subjects] in a style from [setting]. When [avoid] is given and another choice is
     * possible, the result differs from it, so that a tap always shows something new.
     */
    fun pick(subjects: List<ArtSubject>, setting: ArtStyleSetting, random: Random, avoid: ArtChoice? = null): ArtChoice {
        val options = subjects.flatMap { s ->
            when (setting) {
                ArtStyleSetting.RANDOM -> ArtStyle.entries.map { ArtChoice(s, it) }
                ArtStyleSetting.BLOCKS -> listOf(ArtChoice(s, ArtStyle.BLOCKS))
                ArtStyleSetting.LINES -> listOf(ArtChoice(s, ArtStyle.LINES))
            }
        }
        val pool = options.filter { it != avoid }.ifEmpty { options }
        return pool[random.nextInt(pool.size)]
    }
}
