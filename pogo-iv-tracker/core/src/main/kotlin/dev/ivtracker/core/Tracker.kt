package dev.ivtracker.core

import java.io.File

/** One saved scan. */
data class TrackedPokemon(
    val timestamp: Long,
    val speciesKey: String,
    val displayName: String,
    val cp: Int,
    val hp: Int,
    val stardust: Int?,
    val minPercent: Double,
    val maxPercent: Double,
    val levels: String,
    /** Best-first IV combos, e.g. "15/14/13@30;14/15/13@30". Capped at 20. */
    val combos: String,
    val note: String = "",
) {
    fun toLine(): String = listOf(
        timestamp, speciesKey, displayName, cp, hp, stardust ?: "", "%.2f".format(java.util.Locale.ROOT, minPercent),
        "%.2f".format(java.util.Locale.ROOT, maxPercent), levels, combos, note,
    ).joinToString("\t") { it.toString().replace('\t', ' ').replace('\n', ' ') }

    companion object {
        fun fromResult(result: IvResult, timestamp: Long, note: String = ""): TrackedPokemon {
            val q = result.query
            return TrackedPokemon(
                timestamp, q.species.key, q.species.displayName, q.cp, q.hp, q.stardust,
                result.minPercent, result.maxPercent,
                result.levels.joinToString("/") { IvResult.fmtLevel(it) },
                result.sorted.take(20).joinToString(";") { "${it.ivs}@${IvResult.fmtLevel(it.level)}" },
                note,
            )
        }

        fun fromLine(line: String): TrackedPokemon? {
            val p = line.split('\t')
            if (p.size < 10) return null
            return runCatching {
                TrackedPokemon(
                    p[0].toLong(), p[1], p[2], p[3].toInt(), p[4].toInt(), p[5].toIntOrNull(),
                    p[6].toDouble(), p[7].toDouble(), p[8], p[9], p.getOrElse(10) { "" },
                )
            }.getOrNull()
        }

        const val CSV_HEADER = "time,species,cp,hp,stardust,min_iv_pct,max_iv_pct,levels,ivs(atk/def/sta@level),note"
    }

    fun toCsvRow(): String = listOf(
        java.time.Instant.ofEpochMilli(timestamp).toString(), displayName, cp, hp, stardust ?: "",
        "%.1f".format(java.util.Locale.ROOT, minPercent), "%.1f".format(java.util.Locale.ROOT, maxPercent), levels, combos, note,
    ).joinToString(",") { v -> v.toString().let { if (it.contains(',') || it.contains('"')) "\"" + it.replace("\"", "\"\"") + "\"" else it } }
}

/** Append-only TSV store. Small and dependency-free; one line per scan. */
class TrackerStore(private val file: File) {
    @Synchronized
    fun add(p: TrackedPokemon) {
        file.parentFile?.mkdirs()
        file.appendText(p.toLine() + "\n")
    }

    @Synchronized
    fun all(): List<TrackedPokemon> =
        if (!file.exists()) emptyList() else file.readLines().mapNotNull(TrackedPokemon::fromLine).sortedByDescending { it.timestamp }

    @Synchronized
    fun delete(timestamp: Long) {
        val keep = all().filter { it.timestamp != timestamp }.sortedBy { it.timestamp }
        file.writeText(keep.joinToString("") { it.toLine() + "\n" })
    }

    fun exportCsv(): String = buildString {
        appendLine(TrackedPokemon.CSV_HEADER)
        all().forEach { appendLine(it.toCsvRow()) }
    }
}
