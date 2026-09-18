// Estrategias de OVP/ORP y su índice de ancla (docs/04 §3).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
