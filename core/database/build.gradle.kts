// Room: entidades, DAOs, migraciones y esquemas exportados (docs/03). Las entidades llegan
// en la fase 1, con la primera sesión que haya que guardar.

plugins {
    id("lectio.android.library")
    id("lectio.android.room")
}

android {
    namespace = "app.lectio.core.database"
}

dependencies {
    implementation(project(":core:model"))
}
