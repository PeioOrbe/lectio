@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Provisiona el JDK del toolchain (21) si la máquina no lo tiene. Sin esto, cada
    // desarrollador y el CI tendrían que instalarlo a mano y coincidir por casualidad.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    // Ningún módulo declara sus propios repositorios: todos resuelven contra estos.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "lectio-trainer"

// Los módulos entran en la tarea 4 de la fase 0, con la estructura de docs/02 §3.
