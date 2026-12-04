package dev.ivtracker.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScreenTextParserTest {
    private val dex = Pokedex.loadDefault()
    private val parser = ScreenTextParser(dex)

    @Test
    fun parsesTypicalDetailScreen() {
        val r = parser.parse(
            listOf(
                "9:41", "CP2487", "Gyarados", "134/134 HP", "WATER / FLYING", "235.0kg", "6.5m",
                "WEIGHT", "HEIGHT", "123456", "STARDUST", "56", "MAGIKARP CANDY", "POWER UP", "3000", "6",
            ),
        )
        assertEquals(2487, r.cp)
        assertEquals(134, r.hp)
        assertEquals(3000, r.stardust)
        assertEquals("GYARADOS", r.speciesCandidates.first().id)
        assertTrue(r.speciesCandidates.any { it.id == "MAGIKARP" })
    }

    @Test
    fun toleratesOcrNoise() {
        val r = parser.parse(listOf("cP 1O52", "Charizzard", "1O7 / 107 HP", "2,500"))
        assertEquals(1052, r.cp)
        assertEquals(107, r.hp)
        assertEquals(2500, r.stardust)
        assertEquals("CHARIZARD", r.speciesCandidates.first().id)
    }

    @Test
    fun ambiguousDustIsLeftForUser() {
        val r = parser.parse(listOf("CP500", "Pidgey", "60/60 HP", "1000", "2500"))
        assertNull(r.stardust)
    }

    @Test
    fun trackerRoundTrip() {
        val f = kotlin.io.path.createTempFile().toFile()
        val store = TrackerStore(f)
        val mewtwo = dex.byName("Mewtwo").first()
        val res = IvCalculator.calculate(IvQuery(mewtwo, IvCalculator.cp(mewtwo, Ivs(15, 15, 15), 40.0), IvCalculator.hp(mewtwo, 15, 40.0), 10000))
        store.add(TrackedPokemon.fromResult(res, 1000L, "raid, nice"))
        val back = store.all().single()
        assertEquals(mewtwo.key, back.speciesKey)
        assertTrue(back.combos.startsWith("15/15/15@40"))
        assertTrue(store.exportCsv().contains("\"raid, nice\""))
        store.delete(1000L)
        assertTrue(store.all().isEmpty())
    }
}
