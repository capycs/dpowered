package dev.ivtracker.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IvCalculatorTest {
    private val dex = Pokedex.loadDefault()
    private val mewtwo = dex.byName("Mewtwo").first { it.form.isEmpty() }

    @Test
    fun knownHundoCp() {
        // Widely published values for a 15/15/15 Mewtwo.
        assertEquals(4178, IvCalculator.cp(mewtwo, Ivs(15, 15, 15), 40.0))
        assertEquals(4724, IvCalculator.cp(mewtwo, Ivs(15, 15, 15), 50.0))
        assertEquals(10, IvCalculator.cp(dex.byName("Magikarp").first(), Ivs(0, 0, 0), 1.0))
    }

    @Test
    fun stardustTable() {
        assertEquals(200, GameData.stardustCost(1.0))
        assertEquals(200, GameData.stardustCost(2.5))
        assertEquals(400, GameData.stardustCost(3.0))
        assertEquals(2500, GameData.stardustCost(20.0))
        assertEquals(5000, GameData.stardustCost(30.0))
        assertEquals(15000, GameData.stardustCost(49.5))
        assertNull(GameData.stardustCost(50.0))
        assertEquals(2500, GameData.stardustCost(30.0, StardustKind.LUCKY))
        assertEquals(6000, GameData.stardustCost(30.0, StardustKind.SHADOW))
    }

    @Test
    fun roundTripFindsTrueIvs() {
        val rnd = Random(42)
        repeat(300) {
            val sp = dex.all[rnd.nextInt(dex.all.size)]
            val level = GameData.levels(1.0, 50.0).random(rnd)
            val ivs = Ivs(rnd.nextInt(16), rnd.nextInt(16), rnd.nextInt(16))
            val q = IvQuery(
                species = sp,
                cp = IvCalculator.cp(sp, ivs, level),
                hp = IvCalculator.hp(sp, ivs.stamina, level),
                stardust = GameData.stardustCost(level),
            )
            val r = IvCalculator.calculate(q)
            assertTrue(IvMatch(level, ivs) in r.matches, "missed $ivs@$level for ${sp.displayName}")
        }
    }

    @Test
    fun appraisalNarrowsToOne() {
        val level = 30.0
        val ivs = Ivs(15, 14, 13)
        val base = IvQuery(mewtwo, IvCalculator.cp(mewtwo, ivs, level), IvCalculator.hp(mewtwo, 13, level), GameData.stardustCost(level))
        val loose = IvCalculator.calculate(base)
        val tight = IvCalculator.calculate(
            base.copy(appraisal = Appraisal(stars = 3, attack = 15..15, defense = 14..14, stamina = 13..13)),
        )
        assertTrue(loose.matches.size >= tight.matches.size)
        assertTrue(tight.isExact)
        assertEquals(ivs, tight.matches.single().ivs)
    }

    @Test
    fun bestBuddyAddsALevel() {
        val ivs = Ivs(10, 10, 10)
        // Real level 40 (power-up cost 10000) shown boosted to 41 by Best Buddy.
        val q = IvQuery(mewtwo, IvCalculator.cp(mewtwo, ivs, 41.0), IvCalculator.hp(mewtwo, 10, 41.0), stardust = 10000, bestBuddy = true)
        val r = IvCalculator.calculate(q)
        assertTrue(IvMatch(41.0, ivs) in r.matches)
        assertTrue(r.levels.all { it in 40.0..41.5 })
    }

    @Test
    fun luckyFloorRemovesLowCombos() {
        val ivs = Ivs(13, 12, 14)
        val q = IvQuery(mewtwo, IvCalculator.cp(mewtwo, ivs, 30.0), IvCalculator.hp(mewtwo, 14, 30.0))
        assertTrue(IvCalculator.calculate(q).matches.any { it.ivs.attack < 12 || it.ivs.defense < 12 })
        val r = IvCalculator.calculate(q.copy(lucky = true))
        assertTrue(IvMatch(30.0, ivs) in r.matches)
        assertTrue(r.matches.all { it.ivs.attack >= 12 && it.ivs.defense >= 12 && it.ivs.stamina >= 12 })
    }
}
