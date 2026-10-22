// La biblioteca (docs/05 §6, docs/07 §8): la lista de textos con portada, filtros y búsqueda por
// título y autor (docs/10 §72a), y la ficha de cada texto con sus capítulos y trozos, seguir o
// repetir (§70d), el género y el borrado. No estaba en el árbol de docs/02 §3; nace en la fase 2.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.library"
}

dependencies {
    // el selector de carpetas del sistema (OpenDocumentTree) para la carpeta vigilada y el atrás de la lista
    implementation(libs.androidx.activity.compose)
}
