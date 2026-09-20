// El generador heurístico local (docs/06 §3): calidad C, sin red y sin descargas. Es el que
// sostiene el día a día con los textos que el usuario importa.
//
// Kotlin puro y sin estado: todo lo que sortea recibe su `Random(seed)`, y la semilla va en el
// `QuestionSpec` que se guarda con la sesión. Un conjunto se puede reconstruir idéntico meses
// después, que es lo que hace comparable una sesión con otra.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // El contrato: QuestionGenerator, la puerta de calidad y los modelos que devuelve.
    api(project(":qgen:api"))
    // Frases, palabras función, rareza y offsets al texto original: todo sale del tokenizador.
    implementation(project(":engine:tokenizer"))
}
