package dev.ivtracker.core

/** One species/form with distinct base stats. */
data class Species(
    val dex: Int,
    val id: String,
    val name: String,
    val form: String,
    val baseAttack: Int,
    val baseDefense: Int,
    val baseStamina: Int,
) {
    val displayName: String get() = if (form.isEmpty()) name else "$name ($form)"

    /** Stable key for saving, e.g. "RAICHU" or "RAICHU:Alola". */
    val key: String get() = if (form.isEmpty()) id else "$id:$form"
}

class Pokedex(val all: List<Species>) {
    private val byKey = all.associateBy { it.key }
    private val byNormalizedName: Map<String, List<Species>> = all.groupBy { normalize(it.name) }

    fun byKey(key: String): Species? = byKey[key]

    /** Exact (case/punctuation-insensitive) name match; all forms of that species. */
    fun byName(name: String): List<Species> = byNormalizedName[normalize(name)].orEmpty()

    /**
     * Species whose name matches [text] exactly or with up to one OCR error
     * (two for long names). Returns every form of each matching species.
     */
    fun fuzzyByName(text: String): List<Species> {
        val n = normalize(text)
        if (n.length < 3) return emptyList()
        byNormalizedName[n]?.let { return it }
        val maxDist = if (n.length >= 8) 2 else 1
        if (n.length < 5) return emptyList()
        return byNormalizedName.entries
            .filter { (k, _) -> kotlin.math.abs(k.length - n.length) <= maxDist && levenshtein(k, n) <= maxDist }
            .sortedBy { levenshtein(it.key, n) }
            .flatMap { it.value }
    }

    /** Prefix search over display names, for the species picker. */
    fun search(query: String, limit: Int = 20): List<Species> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        return all.filter { normalize(it.displayName).startsWith(q) || normalize(it.name).startsWith(q) }.take(limit)
    }

    companion object {
        fun loadDefault(): Pokedex {
            val stream = Pokedex::class.java.getResourceAsStream("/pokedex.csv")
                ?: throw IllegalStateException("Missing pokedex.csv; run tools/gen_data.py")
            val species = stream.bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
                    val p = line.split(',')
                    Species(p[0].toInt(), p[1], p[2], p[3], p[4].toInt(), p[5].toInt(), p[6].toInt())
                }.toList()
            }
            return Pokedex(species)
        }

        fun normalize(s: String): String =
            s.lowercase().replace("♀", "f").replace("♂", "m").replace("é", "e").filter { it in 'a'..'z' || it in '0'..'9' }

        internal fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1)
                cur[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                }
                prev = cur
            }
            return prev[b.length]
        }
    }
}
