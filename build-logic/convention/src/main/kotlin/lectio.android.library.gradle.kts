import app.lectio.buildlogic.intVersionOf
import app.lectio.buildlogic.lib

// Biblioteca de Android: lo que necesita Context, recursos o Compose. Cada módulo pone
// su propio `namespace` en su build.gradle.kts.

// AGP 9 trae Kotlin incorporado (android.builtInKotlin) y el plugin
// org.jetbrains.kotlin.android es incompatible con su DSL nueva: no se aplica.
plugins {
    id("com.android.library")
    id("de.mannodermaus.android-junit5")
    id("lectio.quality")
}

android {
    compileSdk = intVersionOf("compileSdk")

    defaultConfig {
        minSdk = intVersionOf("minSdk")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    jvmToolchain(intVersionOf("jvmToolchain"))
}

dependencies {
    testImplementation(lib("kotest-runner-junit5"))
    testImplementation(lib("kotest-assertions-core"))
    testImplementation(lib("kotest-property"))
    testImplementation(lib("junit4"))
    // las pruebas de JUnit 4 (Room, Robolectric, Roborazzi) corren en la misma plataforma que kotest
    testRuntimeOnly(lib("junit-vintage-engine"))
}
