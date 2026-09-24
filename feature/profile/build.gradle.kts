// Perfil, niveles y «Entrenar» (docs/02 §3 y §4, docs/07 §6; fase 5, capa E). Dos pantallas: el
// perfil con los nueve niveles y sus criterios, y el plan de la próxima sesión del programa, que
// es el «SessionPlan» de docs/02 §4 hasta que la capa F traiga la sesión de varios bloques.
//
// Ningún WPM de resultado (CLAUDE.md, regla 2): el perfil no enseña `maxWpmEverRecorded`, y el
// único WPM de «Entrenar» es el de partida, que es una consigna (docs/10 §179a).

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.profile"
}

dependencies {
    // BackHandler: en el anfitrión de una sesión con plan, atrás es «Salir», que pregunta (fase 6).
    implementation(libs.androidx.activity.compose)
}
