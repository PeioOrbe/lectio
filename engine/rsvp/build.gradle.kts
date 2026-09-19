// Duración por ítem: temporización constante y natural (docs/04 §2).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
