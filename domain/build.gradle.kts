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
    api(project(":engine:ingest"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(testFixtures(project(":engine:tokenizer")))
    testImplementation(testFixtures(project(":engine:ingest")))
    testImplementation(libs.kotlinx.coroutines.test)
}
