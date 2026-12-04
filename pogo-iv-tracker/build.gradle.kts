plugins {
    // Loaded once here so :core and :app share one Kotlin plugin classloader.
    id("org.jetbrains.kotlin.jvm") apply false
}
