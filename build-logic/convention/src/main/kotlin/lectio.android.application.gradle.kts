import app.lectio.buildlogic.intVersionOf
import app.lectio.buildlogic.lib

// El módulo `app` es solo cableado: Application, MainActivity, NavHost y DI raíz (docs/02 §3).

// AGP 9 trae Kotlin incorporado; el plugin org.jetbrains.kotlin.android no se aplica.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("de.mannodermaus.android-junit5")
    id("lectio.quality")
}

android {
    compileSdk = intVersionOf("compileSdk")

    defaultConfig {
        minSdk = intVersionOf("minSdk")
        targetSdk = intVersionOf("targetSdk")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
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
    testImplementation(lib("junit4"))
}
