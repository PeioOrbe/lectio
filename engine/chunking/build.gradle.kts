// Agrupación por fijaciones con programación dinámica (docs/04 §4).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
