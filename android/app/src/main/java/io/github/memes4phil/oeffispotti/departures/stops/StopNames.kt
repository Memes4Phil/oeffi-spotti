package io.github.memes4phil.oeffispotti.departures.stops

import java.text.Normalizer

/** How station names and typed texts are compared. */
internal object StopNames {
    private val MARKS = Regex("\\p{Mn}+")
    private val STREET = Regex("str\\.")
    private val LANE = Regex("([a-z]{3})g\\.")
    private val SQUARE = Regex("([a-z]{3})pl\\.")
    private val NOT_WORD = Regex("[^a-z0-9]+")
    private val UMLAUT_E = Regex("([aou])e")
    private val SHORT = mapOf("hbf" to "hauptbahnhof", "bhf" to "bahnhof")
    private const val STATION = "bahnhof "

    /** What people put in front of a name: "Wien Meidling", "Bahnhof Praterstern". */
    private val IN_FRONT = Regex("^(?:wien |bahnhof )+")

    /**
     * Lower-case words with one space between them. ü, ue and u become the same, ß becomes ss, and the abbreviations
     * of the source ("Triester Str.", "Gottschalkg.", "Bhf. Meidling") are written out. Text typed so far still
     * starts the key of the whole name: "schoe" and "schö" both start "schonbrunn".
     */
    fun key(text: String): String =
        Normalizer.normalize(text.lowercase().replace("ß", "ss"), Normalizer.Form.NFD)
            .replace(MARKS, "")
            .replace(STREET, "strasse")
            .replace(LANE, "$1gasse")
            .replace(SQUARE, "$1platz")
            .split(NOT_WORD)
            .filter { it.isNotEmpty() }
            .joinToString(" ") { SHORT[it] ?: it }
            .replace(UMLAUT_E, "$1")

    /** The keys a name is found by: "Bhf. Meidling" also starts with "Meidling". */
    fun keys(name: String): List<String> = key(name).let { listOf(it, it.removePrefix(STATION)) }.filter { it.isNotEmpty() }.distinct()

    /** A typed text, prepared once for the comparison with all names. */
    class Typed(text: String) {
        private val key = key(text)
        private val whole = Part(key)

        /** The text without [IN_FRONT]; null when that changes nothing. */
        private val name = key.replace(IN_FRONT, "").takeIf { it != key }?.let(::Part)

        val isBlank: Boolean get() = key.isEmpty()

        /** Lower is better, null is no match: [Part.rank], and at the same rank the whole text before its name alone. */
        fun rank(key: String): Int? {
            val asTyped = whole.rank(key)?.let { it * 2 }
            val asName = name?.rank(key)?.let { it * 2 + 1 }
            return if (asTyped != null && asName != null) minOf(asTyped, asName) else asTyped ?: asName
        }
    }

    private class Part(private val key: String) {
        private val atWord = " $key"
        private val words = key.split(' ')
        private val joined = key.replace(" ", "")

        /**
         * 0: the name starts with the text. 1: a later word starts with it. 2: the text is somewhere in the name, its
         * words in any order or the spaces left out. Null: no match. [name] is a [key].
         */
        fun rank(name: String): Int? = when {
            name.startsWith(key) -> 0
            atWord in name -> 1
            words.all { it in name } || joined in name.replace(" ", "") -> 2
            else -> null
        }
    }
}
