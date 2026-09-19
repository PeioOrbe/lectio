// Composables compartidos con estado. Lo que usan dos pantallas o más vive aquí, nunca en
// un :feature:* que otro tenga que importar (docs/02 §6).

plugins {
    id("lectio.android.compose")
}

android {
    namespace = "app.lectio.core.ui"
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:model"))
    implementation(project(":core:i18n"))
}
