// Ajustes de usuario en DataStore Proto (docs/03 §3). El esquema .proto y el plugin de
// protobuf entran en la fase 1, con el primer ajuste que el lector necesite.

plugins {
    id("lectio.android.library")
}

android {
    namespace = "app.lectio.core.datastore"
}

dependencies {
    implementation(project(":core:model"))
    implementation(libs.androidx.datastore)
}
