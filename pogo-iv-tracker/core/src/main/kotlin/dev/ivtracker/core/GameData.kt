package dev.ivtracker.core

import kotlin.math.roundToInt

/**
 * Game constants extracted from the public game master (see tools/gen_data.py).
 *
 * Levels are stored as "half steps": level 1.0 -> 2, 1.5 -> 3, ..., 51.0 -> 102.
 * That keeps level math in integers.
 */
object GameData {
    /** Highest level a Pokémon can be powered up to with stardust. */
    const val MAX_POWER_UP_LEVEL = 50.0

    /** Best Buddy adds one level on top of the real level. */
    const val MAX_LEVEL_WITH_BUDDY = 51.0

    /** A Pokémon can be powered up to trainer level + this (capped at 50). */
    const val LEVELS_ABOVE_TRAINER = 10

    private val cpmByHalfStep: Map<Int, Double> by lazy {
        readCsv("cpm.csv").associate { (lvl, cpm) -> toHalfSteps(lvl.toDouble()) to cpm.toDouble() }
    }

    private val dustByFullLevel: Map<Int, Int> by lazy {
        readCsv("stardust.csv").associate { (lvl, cost) -> lvl.toInt() to cost.toInt() }
    }

    fun cpm(level: Double): Double =
        cpmByHalfStep[toHalfSteps(level)] ?: throw IllegalArgumentException("No CP multiplier for level $level")

    /** All levels in [from, to] in 0.5 steps. */
    fun levels(from: Double = 1.0, to: Double = MAX_LEVEL_WITH_BUDDY): List<Double> =
        (toHalfSteps(from)..toHalfSteps(to)).map { it / 2.0 }

    /**
     * Stardust shown on the power-up button at [level], or null at max level.
     * Lucky halves it, shadow is x1.2, purified is x0.9 (multipliers stack).
     */
    fun stardustCost(level: Double, kind: StardustKind = StardustKind.NORMAL): Int? {
        val base = dustByFullLevel[level.toInt()] ?: return null
        if (level >= MAX_POWER_UP_LEVEL) return null
        return (base * kind.multiplier).roundToInt()
    }

    /** Every cost the power-up button can show, for any kind. Used to pick dust out of OCR noise. */
    val allStardustCosts: Set<Int> by lazy {
        StardustKind.entries.flatMap { kind -> levels(1.0, 49.5).mapNotNull { stardustCost(it, kind) } }.toSet()
    }

    fun toHalfSteps(level: Double): Int = (level * 2).roundToInt()

    private fun readCsv(name: String): List<List<String>> {
        val stream = GameData::class.java.getResourceAsStream("/$name")
            ?: throw IllegalStateException("Missing resource $name; run tools/gen_data.py")
        return stream.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(',') }.toList()
        }
    }
}

/** What the stardust cost is multiplied by. Lucky, shadow and purified combine. */
enum class StardustKind(val multiplier: Double) {
    NORMAL(1.0),
    LUCKY(0.5),
    SHADOW(1.2),
    PURIFIED(0.9),
    LUCKY_PURIFIED(0.45),
    ;

    companion object {
        fun of(lucky: Boolean, shadow: Boolean, purified: Boolean): StardustKind = when {
            shadow -> SHADOW // shadows can't be traded, so never lucky
            lucky && purified -> LUCKY_PURIFIED
            lucky -> LUCKY
            purified -> PURIFIED
            else -> NORMAL
        }
    }
}
