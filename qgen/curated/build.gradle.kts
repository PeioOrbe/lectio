// Generador A — corpus curado (docs/06 §2). Calidad A si lo revisó una persona, y **solo** si el
// texto no ha cambiado desde entonces.
//
// No lee ficheros ni base de datos: recibe los conjuntos por un puerto que implementa
// `:data:corpus`. Así la regla de oro de docs/06 §1 —una línea base solo admite una variante de
// calidad A nunca usada— se prueba en la JVM en milisegundos y sin Room.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":qgen:api"))
    // El esquema del fichero del corpus (docs/06 §2.2), que es lo que decide la calidad.
    implementation(project(":core:model"))
}
