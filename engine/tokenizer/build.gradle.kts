// Segmentación de palabras, frases y párrafos en español, y sílabas (docs/04 §1–§3).
//
// Los testFixtures llevan el generador de prosa española que usan los tests de propiedad de
// todos los motores (.claude/rules/tests.md): tildes, ñ, ¿, ¡, comillas latinas, raya de
// diálogo, cifras con coma decimal y palabras de 1 a 25 caracteres.

plugins {
    id("lectio.jvm.engine")
    `java-test-fixtures`
}

dependencies {
    testFixturesImplementation(libs.kotest.property)
}
