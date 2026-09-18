// Legibilidad en español, sílabas y frecuencia léxica (docs/04 §5).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":engine:tokenizer"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
