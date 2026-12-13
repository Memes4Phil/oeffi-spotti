package io.github.memes4phil.oeffispotti.ui.model

import java.util.Locale

/**
 * A piece of user-interface text that is not resolved yet: a string or plural resource with its arguments, or
 * text that is shown as it is (source texts, times). Pure, so that the label functions can be unit-tested against
 * both string files; the screens resolve it with the phone's resources.
 */
sealed interface UiText {
    /** A string resource. Arguments may themselves be [UiText]. */
    data class Res(val id: Int, val args: List<Any> = emptyList()) : UiText

    /** A plural resource, chosen by [count]; [count] is also the first argument unless [args] are given. */
    data class Plural(val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText

    /** Shown as it is. */
    data class Raw(val text: String) : UiText

    /** Several parts with a separator, for example " · ". */
    data class Joined(val parts: List<UiText>, val separator: String) : UiText

    /**
     * Resolves the text. [string] returns the pattern of a string resource, [plural] the pattern of a plural
     * resource for a count. Arguments are formatted like Android's getString(id, args).
     */
    fun resolve(string: (Int) -> String, plural: (Int, Int) -> String): String = when (this) {
        is Raw -> text
        is Res -> format(string(id), args, string, plural)
        is Plural -> format(plural(id, count), args, string, plural)
        is Joined -> parts.joinToString(separator) { it.resolve(string, plural) }
    }

    companion object {
        fun res(id: Int, vararg args: Any): UiText = Res(id, args.toList())

        fun raw(text: String): UiText = Raw(text)

        /** Non-empty parts joined with " · ". */
        fun dots(vararg parts: UiText?): UiText = Joined(parts.filterNotNull(), " · ")

        internal fun format(pattern: String, args: List<Any>, string: (Int) -> String, plural: (Int, Int) -> String): String {
            if (args.isEmpty()) return pattern
            val values = args.map { if (it is UiText) it.resolve(string, plural) else it }.toTypedArray()
            return String.format(Locale.ROOT, pattern, *values)
        }
    }
}
