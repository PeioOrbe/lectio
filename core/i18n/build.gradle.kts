// Cadenas en español e inglés desde el primer día, con pluralización (docs/07 §10). Aquí
// vive también el test que vigila las afirmaciones prohibidas de docs/00 §4.

plugins {
    id("lectio.android.library")
}

android {
    namespace = "app.lectio.core.i18n"
}

dependencies {
    // Solo en los tests: `DifficultyNoteTest` comprueba que la explicación 🟦 de la dificultad
    // nombra todos los términos de `difficultyScore`, y los pesos viven en el motor.
    testImplementation(project(":engine:difficulty"))
}

// ForbiddenClaimsTest y TranslationsTest leen los `strings.xml` de **todos** los módulos, porque las
// pantallas viven en los suyos (regla 5: ninguna cadena de la app). Gradle no los vería como entradas
// de esta tarea, así que un commit que solo cambiara cadenas de otro módulo saldría de la caché sin
// volver a comprobarlas, también en el CI, que restaura la caché de Gradle. Se declaran a mano.
val stringResourceFiles = fileTree(rootDir) {
    include("**/src/main/res/values*/strings*.xml")
    // El corpus curado también: viaja en el APK y lo lee el usuario, así que la regla 5 vale para
    // él. Si no se declarara, un texto nuevo del corpus no volvería a pasar por ForbiddenClaimsTest.
    include("docs/corpus/**/*.json")
    exclude("**/build/**", ".claude/**", ".git/**", ".gradle/**")
}
tasks.withType<Test>().configureEach {
    inputs
        .files(stringResourceFiles)
        .withPropertyName("stringResources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
