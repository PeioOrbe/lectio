// Composables compartidos con estado. Lo que usan dos pantallas o más vive aquí, nunca en
// un :feature:* que otro tenga que importar (docs/02 §6).

plugins {
    id("lectio.android.compose")
}

android {
    namespace = "app.lectio.core.ui"
}

dependencies {
    // api: `ClaimKind` (el de las etiquetas de P2) aparece en la firma de `ClaimLabel`, así que
    // quien use el componente necesita ver el tipo.
    api(project(":core:designsystem"))
    implementation(project(":core:model"))
    implementation(project(":core:i18n"))
    // La tabla de niveles (docs/07 §6): `leverLabel` pone nombre a la palanca de cada nivel, y lo
    // enseñan el inicio y el perfil. Es Kotlin puro y no arrastra nada.
    implementation(project(":engine:adaptive"))
    // Solo en los tests: el porcentaje de `extractionQualityPercent` se comprueba contra el umbral
    // del aviso (`QualityConfig.DEFAULT_LOW_THRESHOLD`), que es el número que no puede duplicarse.
    testImplementation(project(":engine:ingest"))
}
