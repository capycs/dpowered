package dev.ivtracker.core

/**
 * What could be read off a Pokémon detail screen. Any field can be null when
 * OCR missed it; the UI lets the user fill gaps in by hand.
 */
data class ScreenReading(
    val cp: Int?,
    val hp: Int?,
    val stardust: Int?,
    /** Species matched from the name line or the "<NAME> CANDY" line, best first. */
    val speciesCandidates: List<Species>,
    val lines: List<String>,
)

/**
 * Turns OCR text lines (top to bottom) from a Pokémon GO detail screen into
 * CP / HP / stardust / species. English client only.
 */
class ScreenTextParser(private val pokedex: Pokedex) {

    private val cpRegex = Regex("""(?i)\bC\s*P\s*([0-9OoIl|SB]{2,5})\b""")
    private val hpSlashRegex = Regex("""([0-9OoIl|]{1,4})\s*/\s*([0-9OoIl|]{1,4})\s*HP""", RegexOption.IGNORE_CASE)
    private val hpPrefixRegex = Regex("""HP\s*([0-9OoIl|]{1,4})\s*/\s*([0-9OoIl|]{1,4})""", RegexOption.IGNORE_CASE)
    private val numberRegex = Regex("""(?<![\d.,])\d{1,3}(?:[,.\s]\d{3})*(?![\d.])|(?<![\d.,])\d+(?![\d.])""")
    private val candyRegex = Regex("""(?i)^\s*(.+?)\s+CANDY\s*(XL)?\s*$""")

    fun parse(rawLines: List<String>): ScreenReading {
        val lines = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        val cp = lines.firstNotNullOfOrNull { line -> cpRegex.find(line)?.groupValues?.get(1)?.let(::ocrInt) }
            ?.takeIf { it in 10..10000 }
        val hp = lines.firstNotNullOfOrNull { line ->
            (hpSlashRegex.find(line) ?: hpPrefixRegex.find(line))?.groupValues?.get(2)?.let(::ocrInt)
        }?.takeIf { it in 10..1000 }
        return ScreenReading(cp, hp, findStardust(lines), findSpecies(lines), lines)
    }

    private fun findStardust(lines: List<String>): Int? {
        val costs = GameData.allStardustCosts
        val candidates = lines
            .filterNot { l -> l.contains("CP", ignoreCase = true) || l.contains("HP", ignoreCase = true) }
            .filterNot { l -> Regex("""\d\s*(kg|m)\b""", RegexOption.IGNORE_CASE).containsMatchIn(l) }
            .flatMap { l -> numberRegex.findAll(l).map { it.value.filter(Char::isDigit) } }
            .mapNotNull { it.toIntOrNull() }
            .filter { it in costs }
            .distinct()
        // The stardust *total* in the corner can also be a valid cost by accident;
        // when that happens we can't tell which is which, so ask the user.
        return candidates.singleOrNull()
    }

    private fun findSpecies(lines: List<String>): List<Species> {
        val out = LinkedHashSet<Species>()
        for (line in lines) {
            if (line.contains("CP", ignoreCase = false) || line.any(Char::isDigit)) continue
            out += pokedex.fuzzyByName(line)
        }
        // Nicknamed? The candy line still names the family (base species).
        for (line in lines) {
            val family = candyRegex.find(line)?.groupValues?.get(1) ?: continue
            val base = pokedex.fuzzyByName(family)
            out += base
        }
        return out.toList()
    }

    companion object {
        /** Parse digits that OCR may have read as letters (O→0, l/I/|→1, S→5, B→8). */
        fun ocrInt(s: String): Int? = s.map {
            when (it) {
                'O', 'o' -> '0'
                'I', 'l', '|' -> '1'
                'S' -> '5'
                'B' -> '8'
                else -> it
            }
        }.joinToString("").toIntOrNull()
    }
}
