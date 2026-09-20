// Velocidad efectiva, corrección por azar y agregados (docs/04 §7).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // QuestionType y sus pesos (docs/06 §6): la comprensión se pondera por tipo.
    api(project(":core:model"))
}
