package dev.ivtracker.core

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

data class Ivs(val attack: Int, val defense: Int, val stamina: Int) {
    val total: Int get() = attack + defense + stamina
    val percent: Double get() = total * 100.0 / 45.0
    override fun toString() = "$attack/$defense/$stamina"
}

data class IvMatch(val level: Double, val ivs: Ivs)

/**
 * In-game appraisal. Overall stars: 0★ 0–22, 1★ 23–29, 2★ 30–36, 3★ 37–45
 * (a 45 shows the red 3★ badge, use [perfect]). Each stat bar can be entered
 * as a range: the bar has dividers at 5 and 10 and is red when the stat is 15.
 */
data class Appraisal(
    val stars: Int? = null,
    val perfect: Boolean = false,
    val attack: IntRange = 0..15,
    val defense: IntRange = 0..15,
    val stamina: IntRange = 0..15,
) {
    fun allows(ivs: Ivs): Boolean {
        if (ivs.attack !in attack || ivs.defense !in defense || ivs.stamina !in stamina) return false
        if (perfect) return ivs.total == 45
        val s = stars ?: return true
        return ivs.total in starRange(s)
    }

    companion object {
        fun starRange(stars: Int): IntRange = when (stars) {
            0 -> 0..22
            1 -> 23..29
            2 -> 30..36
            3 -> 37..45
            else -> throw IllegalArgumentException("stars must be 0..3")
        }

        /** Bar segment a stat falls in: 0 = 0–4, 1 = 5–9, 2 = 10–14, 3 = 15 (red). */
        fun barRange(segment: Int): IntRange = when (segment) {
            0 -> 0..4
            1 -> 5..9
            2 -> 10..14
            3 -> 15..15
            else -> throw IllegalArgumentException("segment must be 0..3")
        }
    }
}

/** How the Pokémon was obtained. Sets the IV floor and the level it can have without powering up. */
enum class Origin(val ivFloor: Int) {
    UNKNOWN(0),
    WILD(0),
    WILD_WEATHER_BOOSTED(4),
    HATCHED(10),
    RAID_OR_RESEARCH(10),
    TRADED_GOOD(1),
    TRADED_GREAT(2),
    TRADED_ULTRA(3),
    TRADED_BEST(5),
}

data class IvQuery(
    val species: Species,
    val cp: Int,
    val hp: Int,
    /** Stardust on the power-up button. Narrows the level a lot; strongly recommended. */
    val stardust: Int? = null,
    val lucky: Boolean = false,
    val shadow: Boolean = false,
    val purified: Boolean = false,
    val bestBuddy: Boolean = false,
    val origin: Origin = Origin.UNKNOWN,
    val appraisal: Appraisal? = null,
    /** Trainer level; caps the Pokémon level at trainer level + 10 (max 50). */
    val trainerLevel: Int? = null,
    /** Skip half levels (true for anything never powered up: catches, hatches, raids). */
    val wholeLevelsOnly: Boolean = false,
)

data class IvResult(val query: IvQuery, val matches: List<IvMatch>) {
    val isEmpty: Boolean get() = matches.isEmpty()
    val isExact: Boolean get() = matches.map { it.ivs }.distinct().size == 1
    val levels: List<Double> get() = matches.map { it.level }.distinct().sorted()
    val minPercent: Double get() = matches.minOf { it.ivs.percent }
    val maxPercent: Double get() = matches.maxOf { it.ivs.percent }
    val avgPercent: Double get() = matches.map { it.ivs.percent }.average()

    /** Combos sorted best first. */
    val sorted: List<IvMatch> get() = matches.sortedWith(compareByDescending<IvMatch> { it.ivs.total }.thenByDescending { it.ivs.attack })

    fun summary(): String = when {
        isEmpty -> "No IV combination fits. Check species/form, CP, HP and stardust."
        isExact -> sorted.first().let { "${it.ivs} (${"%.1f".format(it.ivs.percent)}%) at level ${fmtLevel(it.level)}" }
        else -> "%.1f%%–%.1f%% (avg %.1f%%), %d combos, level %s".format(
            minPercent, maxPercent, avgPercent, matches.size, levels.joinToString("/") { fmtLevel(it) },
        )
    }

    companion object {
        fun fmtLevel(l: Double): String = if (l % 1.0 == 0.0) l.toInt().toString() else l.toString()
    }
}

object IvCalculator {
    fun cp(species: Species, ivs: Ivs, level: Double): Int = cpWithMultiplier(species, ivs, GameData.cpm(level))

    fun cpWithMultiplier(species: Species, ivs: Ivs, cpm: Double): Int {
        val a = species.baseAttack + ivs.attack
        val d = species.baseDefense + ivs.defense
        val s = species.baseStamina + ivs.stamina
        return max(10, floor(a * sqrt(d.toDouble()) * sqrt(s.toDouble()) * cpm * cpm / 10.0).toInt())
    }

    fun hp(species: Species, stamina: Int, level: Double): Int =
        max(10, floor((species.baseStamina + stamina) * GameData.cpm(level)).toInt())

    fun calculate(q: IvQuery): IvResult {
        // Lucky trades guarantee 12+; purification adds +2 to every IV.
        val floor = maxOf(q.origin.ivFloor, if (q.lucky) 12 else 0, if (q.purified) 2 else 0)
        val dustKind = StardustKind.of(q.lucky, q.shadow, q.purified)
        val matches = ArrayList<IvMatch>()
        for (level in candidateLevels(q)) {
            val realLevel = if (q.bestBuddy) level - 1.0 else level
            if (q.stardust != null) {
                val cost = GameData.stardustCost(realLevel, dustKind)
                // Allow ±1 for rounding differences in the multiplied costs.
                if (cost == null || kotlin.math.abs(cost - q.stardust) > 1) continue
            }
            val cpm = GameData.cpm(level)
            for (s in floor..15) {
                val hp = max(10, floor((q.species.baseStamina + s) * cpm).toInt())
                if (hp != q.hp) continue
                for (a in floor..15) for (d in floor..15) {
                    val ivs = Ivs(a, d, s)
                    if (cpWithMultiplier(q.species, ivs, cpm) != q.cp) continue
                    if (q.appraisal != null && !q.appraisal.allows(ivs)) continue
                    matches += IvMatch(level, ivs)
                }
            }
        }
        return IvResult(q, matches)
    }

    private fun candidateLevels(q: IvQuery): List<Double> {
        var max = GameData.MAX_POWER_UP_LEVEL
        q.trainerLevel?.let { max = minOf(max, (it + GameData.LEVELS_ABOVE_TRAINER).toDouble()) }
        var min = 1.0
        if (q.purified) min = 25.0
        val offset = if (q.bestBuddy) 1.0 else 0.0
        return GameData.levels(min + offset, max + offset).filter { !q.wholeLevelsOnly || it % 1.0 == 0.0 }
    }
}
