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
    // El contrato de los generadores de preguntas (docs/06 §1). Es el único módulo de qgen que
    // :domain puede nombrar, y la guarda de lectio.jvm.engine lo dice por su ruta exacta: el
    // resolutor conoce el contrato y la política, nunca a los generadores.
    api(project(":qgen:api"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(testFixtures(project(":engine:tokenizer")))
    testImplementation(testFixtures(project(":engine:ingest")))
    testImplementation(libs.kotlinx.coroutines.test)
}
