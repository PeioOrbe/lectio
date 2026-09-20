// Agrupación por fijaciones con programación dinámica (docs/04 §4).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))

    // FixationLimits: el tope de palabras por fijación de docs/10 §52b lo fija el modelo, que es
    // quien lo aplica en UserPreferences.coherent(). Aquí se usa el mismo número, no otro igual.
    api(project(":core:model"))

    // La duración de un grupo (docs/04 §4.3) se acota con los mismos NaturalParams que la de una
    // palabra, y la variante proporcional es literalmente la suma de las duraciones individuales.
    api(project(":engine:rsvp"))

    // El punto de fijación de una zona es el ORP de la zona tratada como unidad (docs/04 §4.4).
    api(project(":engine:orp"))

    testImplementation(testFixtures(project(":engine:tokenizer")))
}
