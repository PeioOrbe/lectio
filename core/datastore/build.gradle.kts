// Ajustes de usuario en DataStore Proto (docs/03 §3): el esquema está en src/main/proto y la
// traducción a UserPreferences, que es la única fuente de valores por defecto, en PreferencesMapper.

plugins {
    id("lectio.android.library")
    alias(libs.plugins.protobuf)
}

android {
    namespace = "app.lectio.core.datastore"
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                register("java") { option("lite") }
                register("kotlin") { option("lite") }
            }
        }
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":domain"))
    implementation(libs.androidx.datastore)
    implementation(libs.protobuf.kotlin.lite)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
