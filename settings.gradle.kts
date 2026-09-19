@file:Suppress("UnstableApiUsage")

pluginManagement {
    // Los convention plugins se compilan antes que cualquier módulo.
    includeBuild("build-logic")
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

// Estructura de docs/02 §3. En la fase 0 nacen los módulos con contenido y los nueve
// motores, que fijan desde el primer día la frontera de Kotlin puro. Los de data/, qgen/,
// feature/, tracking/ y tools/ entran en la fase que los estrena.

include(":app")

include(":core:model")
include(":core:common")
include(":core:database")
include(":core:datastore")
include(":core:designsystem")
include(":core:ui")
include(":core:i18n")
include(":core:testing")

include(":domain")

include(":engine:tokenizer")
include(":engine:scheduling")
include(":engine:rsvp")
include(":engine:orp")
include(":engine:chunking")
include(":engine:difficulty")
include(":engine:adaptive")
include(":engine:metrics")
include(":engine:drills")

include(":tracking:api")

include(":data:library")
include(":data:sessions")

include(":feature:home")
include(":feature:import")
include(":feature:reader")
include(":feature:settings")
