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
// Fase 2: los limpiadores de la ingesta (docs/05 §3), en Kotlin puro; no estaba en el árbol de docs/02 §3.
include(":engine:ingest")
// Fase 12: las reglas de una sesión de fuerza —series, cargas, descansos, dudas, totales— en Kotlin puro
// (docs/04 §9); no estaba en el árbol de docs/02 §3.
include(":engine:strength")

// Fase 3: los generadores de preguntas (docs/06). `api` es el contrato y el único que :domain
// puede nombrar; `remote` y `ondevice` nacen en su fase, si nacen.
include(":qgen:api")
include(":qgen:local")
include(":qgen:curated")
// Fase 9: el modelo que corre en el PC del usuario con Ollama (docs/10 §145–§148); el único módulo con
// INTERNET (regla 7).
include(":qgen:remote")

include(":tracking:api")

include(":data:library")
include(":data:sessions")
include(":data:ingest-pdf")
include(":data:ingest-text")
// Fase 11: el EPUB (docs/05 §2.2, G598), el módulo 44 de docs/02 §3; el único con Jsoup.
include(":data:ingest-epub")
// Fase 3: el corpus curado empaquetado en assets (docs/02 §3, docs/06 §2).
include(":data:corpus")
include(":data:export")
// Fase 12: el dueño de strength.db y de los ajustes de la fuerza; la cámara llega en la capa B (docs/09 G775).
include(":data:strength")
// Fase 12, capa B: el cliente del servicio del PC de la fuerza, el segundo módulo con INTERNET (docs/09 G802).
include(":data:strength-remote")

include(":feature:home")
include(":feature:import")
// Fase 2: la biblioteca y la ficha de cada texto; no estaba en el árbol de docs/02 §3.
include(":feature:library")
// Fase 3: el cuestionario de comprensión y su corrección (docs/07 §5).
include(":feature:comprehension")
include(":feature:reader")
// Fase 3: las estadísticas básicas (docs/08 §8); el dashboard entero es de la fase 7.
include(":feature:stats")
// Fase 5: el perfil con los nueve niveles y «Entrenar», el plan de la sesión del programa (docs/07 §6).
include(":feature:profile")
include(":feature:settings")
// Fase 6: los ejercicios independientes del texto y el calentamiento (docs/07 §4–§5, docs/04 §8).
include(":feature:drills")
// Fase 8: el preregistro, el informe de un experimento y las pruebas de transferencia (docs/08 §2–§4).
include(":feature:experiments")
// Fase 11: el lector cómodo, un libro propio leído en páginas fuera de la medida (G602–G613), el módulo 45.
include(":feature:bookreader")
// Fase 12, capa B: las pantallas de la fuerza (docs/07 §11); hasta la capa G, solo en Lectio dev (docs/09 G761).
include(":feature:strength")

// Fase 3: el validador del JSON del corpus curado (docs/02 §3, docs/06 §2.3). Aplicación de
// consola en JVM puro: no entra en el APK, y `lectio.quality` impide que nadie la enlace.
include(":tools:corpus-authoring")
// Fase 5: el simulador del adaptativo (docs/02 §2.1, docs/04 §6.5). Lectores sintéticos con curva
// conocida, el motor real en lazo cerrado y los tres criterios de aceptación, que bloquean
// (docs/10 §159a). Consola en JVM puro, como el validador: no entra en el APK.
include(":tools:simulator")
