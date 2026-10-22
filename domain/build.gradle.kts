// Casos de uso y puertos (interfaces de repositorio), en Kotlin puro. Quien los implementa
// es data/, que depende de aquí y no al revés (docs/02 §2). Los motores sí entran: los casos de
// uso los orquestan.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":core:model"))
    api(project(":engine:tokenizer"))
    api(project(":engine:rsvp"))
    api(project(":engine:orp"))
    api(project(":engine:scheduling"))
    api(project(":engine:difficulty"))
    // La agrupación por fijaciones y la duración de un grupo (docs/04 §4).
    api(project(":engine:chunking"))
    // La comprensión en sus dos escalas y la velocidad efectiva (docs/04 §7).
    api(project(":engine:metrics"))
    // El controlador adaptativo y los niveles (docs/04 §6, docs/07 §6): el cierre de cada sesión
    // pasa por él, y el resumen enseña su ajuste.
    api(project(":engine:adaptive"))
    api(project(":engine:ingest"))
    // Los ejercicios (docs/04 §8, fase 6): `RecordDrillRun` recibe el resultado de una pasada y la
    // regla de niveles lee el historial. api: esos tipos están en las firmas, y la pantalla que conduce
    // la pasada (`:feature:drills`) llega al motor por aquí, como a los demás.
    api(project(":engine:drills"))
    // La fuerza (docs/04 §9, fase 12): la sesión en vivo cierra las series, las juzga y aplica las respuestas con las
    // reglas del motor, y sus tipos (RepObservation, LoadReading) están en los puertos del directo. api, como los demás.
    api(project(":engine:strength"))
    // El contrato de los generadores de preguntas (docs/06 §1). Es el único módulo de qgen que
    // :domain puede nombrar, y la guarda de lectio.jvm.engine lo dice por su ruta exacta: el
    // resolutor conoce el contrato y la política, nunca a los generadores.
    api(project(":qgen:api"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(testFixtures(project(":engine:tokenizer")))
    testImplementation(testFixtures(project(":engine:ingest")))
    testImplementation(libs.kotlinx.coroutines.test)
}

// Los tests del formato LFZ1 de la fuerza (fase 12, docs/09 G798) leen los ejemplos sintéticos del servicio del PC,
// `sample.lfz` y `truncated.lfz`, que el lado de Python lee también: es lo que impide que las dos definiciones del
// formato se separen. Gradle no los ve como entradas de esta tarea, y sin declararlos un cambio solo en los ejemplos
// saldría de la caché sin volver a comprobarlos, también en el CI (lo mismo que las cadenas de :core:i18n y el informe
// del fusionado de :app). La ruta llega por una propiedad del sistema: sin ella, o sin los ficheros, los tests fallan,
// nunca pasan en vacío.
val lfzExamples = rootDir.resolve("pc/fuerza/protocol/examples")
tasks.withType<Test>().configureEach {
    inputs
        .dir(lfzExamples)
        .withPropertyName("lfzExamples")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("lectio.lfzExamples", lfzExamples.absolutePath)
}
