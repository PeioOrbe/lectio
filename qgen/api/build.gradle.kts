// El contrato de los cuatro generadores de preguntas (docs/06 §1). Kotlin puro: aquí no hay ni un
// generador, solo la interfaz, los modelos que viajan entre ellos y la puerta de calidad de §3.3.
//
// Es el único módulo de `qgen/` que `:domain` puede nombrar, y la guarda de `lectio.jvm.engine` lo
// dice por su ruta exacta: el resolutor conoce el contrato, nunca a los generadores.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // QuestionType con sus pesos, QualityTier y TextSegmentRecord, que es lo que se le pide a un
    // generador: un segmento, no un texto entero.
    api(project(":core:model"))
}
