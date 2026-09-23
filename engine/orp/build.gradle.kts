// Estrategias de OVP/ORP y su índice de ancla (docs/04 §3).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))

    // SplitMix64Random, el generador con semilla del reparto A/B. Vivía aquí hasta la fase 6, que lo
    // llevó a :core:model porque también sortea los estímulos de :engine:drills.
    implementation(project(":core:model"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
