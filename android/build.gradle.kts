// The plugins every module may use, with their versions in one place. The app module applies them.
plugins {
    id("com.android.application") version "9.2.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
    id("org.jetbrains.kotlinx.kover") version "0.9.11" apply false
    id("io.github.takahirom.roborazzi") version "1.77.0" apply false
    // Writes res/raw/aboutlibraries.json from the runtime classpath; the app renders it itself.
    id("com.mikepenz.aboutlibraries.plugin.android") version "15.3.0" apply false
}
