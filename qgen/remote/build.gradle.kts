// Las preguntas del libro con el modelo que corre en el PC del usuario (fase 9, docs/10 §145–§148): el
// cliente de Ollama, los prompts, el presupuesto de contexto, el analizador de la respuesta, la cita que
// se convierte en evidencia, el filtro de trivialidades y la llamada que comprueba cada clave.
//
// **El único módulo con INTERNET** (CLAUDE.md, regla 7): lo declara su manifiesto, y la política de red
// —http solo a la red local— se aplica antes de abrir cada conexión (`RemoteEndpoint`). Es biblioteca de
// Android y no motor porque el permiso vive en un manifiesto, pero no usa nada de Android: el cliente es
// `HttpURLConnection`, sin biblioteca de red nueva.
//
// Depende solo del contrato (`:qgen:api`) y de los modelos (`:core:model`), igual que `:qgen:local`: no
// ve Room, ni la base, ni `:domain`. La cola que decide qué se envía y cuándo es de `:domain`.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.lectio.qgen.remote"
}

dependencies {
    // BookQuestionModel, GeneratedQuestion y la puerta de calidad de docs/06 §3.3.
    api(project(":qgen:api"))
    // RemoteEndpoint (la política de red) y SummaryLevel. Llega ya por :qgen:api; va explícita porque
    // este módulo la nombra directamente.
    implementation(project(":core:model"))
    // Las peticiones y respuestas de la API de Ollama y los esquemas JSON que fuerzan la salida.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.kotlinx.coroutines.test)
}
