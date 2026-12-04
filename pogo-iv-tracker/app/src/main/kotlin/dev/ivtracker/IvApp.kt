package dev.ivtracker

import android.app.Application
import android.content.Context
import dev.ivtracker.core.Pokedex
import dev.ivtracker.core.ScreenTextParser
import dev.ivtracker.core.TrackerStore
import java.io.File

class IvApp : Application() {
    val pokedex: Pokedex by lazy { Pokedex.loadDefault() }
    val parser: ScreenTextParser by lazy { ScreenTextParser(pokedex) }
    val store: TrackerStore by lazy { TrackerStore(File(filesDir, "tracked.tsv")) }

    private val prefs get() = getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Trainer level caps the Pokémon level at trainer + 10. Null = unknown (no cap below 50). */
    var trainerLevel: Int?
        get() = prefs.getInt("trainer_level", 0).takeIf { it in 1..80 }
        set(value) = prefs.edit().putInt("trainer_level", value ?: 0).apply()
}

val Context.ivApp: IvApp get() = applicationContext as IvApp
