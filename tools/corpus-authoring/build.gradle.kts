// Validador del corpus curado (docs/06 §2.3): lee los .json del corpus, comprueba lo que se puede
// comprobar a máquina —sobre todo el filtro 2, la forma de las opciones— y emite un informe por
// ítem, una hoja de tapado y una hoja de evidencia.
//
// Lo que NO hace, y está vigilado por un test: no arregla ítems, no dice nunca «apto» y no calcula
// `answerableWithoutText`. La calidad A la da una persona (docs/06 §2.4); un ítem que bendice una
// máquina se queda en calidad B.
//
// Usa lectio.jvm.engine, que es el plugin de los módulos de Kotlin puro. Sus dos añadidos
// exclusivos de los motores —Kover al 85 % y checkPresentationTiming— cuelgan de un
// `if (path.startsWith(":engine:"))` y aquí no se aplican: la garantía equivalente es
// PilotGoldenTest, que fija qué tiene que encontrar el validador sobre los dos borradores.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // El esquema del corpus (docs/06 §2.2), QuestionType con sus pesos, TextGenre y
    // ImportProvenance.DIFFICULTY_FORMULA, para sellar el informe con la fórmula de las cifras.
    implementation(project(":core:model"))
    // Decisión de A1: wordCount y difficultyScore salen del fichero y los mide el motor. Esta
    // herramienta se los enseña a quien redacta, con el mismo número que guardará :data:corpus.
    implementation(project(":engine:difficulty"))
    // Token.start/end para la frontera de palabra, isSentenceEnd para el hueco entre dos
    // evidencias e isFunctionWord para separar contenido de función. Declarado aparte aunque
    // :engine:difficulty lo exponga con api: aquí se nombran sus tipos.
    implementation(project(":engine:tokenizer"))

    // SpanishText: prosa española realista para los tests de propiedad del normalizador.
    testImplementation(testFixtures(project(":engine:tokenizer")))
    // Solo para el test: la puerta de calidad que aplica la app a los ítems generados usa los
    // mismos números de docs/06 §3.3 que este validador aplica a los escritos a mano, y están
    // duplicados porque una herramienta de consola no puede ser dependencia de producción.
    // ThresholdsMatchQualityGateTest los compara para que un cambio en uno no pase inadvertido.
    testImplementation(project(":qgen:api"))
}

// El atajo del día a día. NO cuelga de `check` ni entra en el CI: los borradores tienen 28
// problemas conocidos y documentados (docs/corpus/borradores/validacion.md), así que el CI se
// pondría rojo por diseño mientras se escribe el corpus. Se reconsidera al cerrar la fase 3, con
// los doce textos revisados y apuntando a docs/corpus/aceptados.
//
// Lo que sí corre en el CI es la batería de tests del módulo, que `testDebugUnitTest` recoge por
// el alias que registra lectio.jvm.engine.
//
//   ./gradlew validateCorpus
//   ./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-001.json
//   ./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-001.json -Popts="--hoja-tapado --semilla 7"
tasks.register<JavaExec>("validateCorpus") {
    group = "verification"
    description = "Valida los ítems del corpus contra docs/06 §2.3 y escribe el informe por ítem."
    mainClass.set("app.lectio.tools.corpus.MainKt")
    classpath = sourceSets["main"].runtimeClasspath
    // Las rutas se escriben y se imprimen desde la raíz del repositorio.
    workingDir = rootDir
    // El informe va en español y se lee en una consola de Windows. org.gradle.jvmargs fija el
    // encoding del demonio, no el de esta JVM, que se lanza aparte.
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
    // -Popts pasa las opciones de la herramienta: las hojas de tapado y de evidencia se piden
    // desde aquí, que es de donde se ejecuta todo en este proyecto.
    val extra = providers.gradleProperty("opts").getOrElse("").split(" ").filter { it.isNotEmpty() }
    args(providers.gradleProperty("corpus").getOrElse("docs/corpus"), *extra.toTypedArray())
    // Un corpus con hallazgos no es un fallo de build cuando se ejecuta a mano.
    isIgnoreExitValue = true
}
