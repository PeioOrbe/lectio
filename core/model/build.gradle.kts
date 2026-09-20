// Tipos de dominio compartidos, en Kotlin puro: los usan los motores, la persistencia y la
// interfaz, así que no pueden depender de ninguno de los tres (docs/02 §3).

plugins {
    id("lectio.jvm.engine")

    // El esquema del corpus curado (docs/06 §2.2) se declara con @Serializable, así que hace falta
    // el plugin del compilador y no solo la biblioteca. Está en la raíz con `apply false`.
    id("org.jetbrains.kotlin.plugin.serialization")
}

dependencies {
    // api, no implementation: las clases anotadas están en el API público de este módulo y las
    // leen tanto :tools:corpus-authoring como :data:corpus.
    api(libs.kotlinx.serialization.json)
}
