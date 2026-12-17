package io.github.memes4phil.oeffispotti.ui.model

/** The names of the stops that a Wiener Linien message lists only by number. */
class StopLabels private constructor(private val names: List<String>, private val indexById: Map<Int, Int>) {
    /**
     * The names for [ids], each once (the platforms of a stop share its name), in the order of the packed file.
     * Numbers without a name are counted in a last entry "+2". Empty when no number has a name.
     */
    fun all(ids: List<Int>): List<String> = list(ids, Int.MAX_VALUE)

    /** One line for a row of the board: the first names and how many more there are; null when no number has a name. */
    fun short(ids: List<Int>): String? = list(ids, SHORT).takeIf { it.isNotEmpty() }?.joinToString(" · ")

    private fun list(ids: List<Int>, limit: Int): List<String> {
        val distinct = ids.distinct()
        val known = distinct.mapNotNull { indexById[it] }.distinct().sorted()
        if (known.isEmpty()) return emptyList()
        val more = (known.size - limit).coerceAtLeast(0) + distinct.count { it !in indexById }
        return known.take(limit).map { names[it] } + if (more > 0) listOf("+$more") else emptyList()
    }

    companion object {
        const val SHORT = 3
        val NONE = StopLabels(emptyList(), emptyMap())

        /** Reads `assets/stop-names/names.txt` (see `tools/build-stop-names.mjs`): name;id,id. Damaged lines are left out. */
        fun parse(text: String): StopLabels {
            val names = ArrayList<String>()
            val ids = HashMap<Int, Int>()
            for (line in text.lineSequence()) {
                val name = line.substringBefore(';', "").trim()
                if (name.isEmpty()) continue
                for (id in line.substringAfter(';').split(',')) id.trim().toIntOrNull()?.let { ids[it] = names.size }
                names += name
            }
            return StopLabels(names, ids)
        }
    }
}
