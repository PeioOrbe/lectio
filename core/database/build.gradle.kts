// Room: entidades, DAOs, migraciones y esquemas exportados (docs/03). La versión 1 llega en la
// fase 1, con la primera sesión que hay que guardar.

plugins {
    id("lectio.android.library")
    id("lectio.android.room")
}

android {
    namespace = "app.lectio.core.database"

    // MigrationTest crea cada versión anterior desde su esquema exportado: los esquemas tienen
    // que estar entre los assets de las pruebas.
    sourceSets {
        getByName("test") {
            assets.directories.add("$projectDir/schemas")
        }
    }
}

dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
