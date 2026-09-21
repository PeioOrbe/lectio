// Duración por ítem: temporización constante y natural (docs/04 §2).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))

    // Los identificadores de la temporización de un grupo (ChunkingDefaults) los fija el modelo,
    // que es quien los corrige en UserPreferences.coherent(): aquí se usan los mismos.
    api(project(":core:model"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
