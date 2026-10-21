package app.lectio.trainer.navigation

import androidx.navigation.NavController

/*
 * Las entradas de la biblioteca (fase 11, capa E): la biblioteca abierta en un autor o una serie, y la importación de
 * un nuevo de la carpeta vigilada. Viven fuera de LectioNavHost.kt por lo mismo que las de PagesNavigation.kt: se
 * prueban sin Hilt sobre el grafo de verdad (`LectioNavGraphTest`), y las pantallas las llaman por referencia, que es
 * lo que vigila su tabla `WIRING`.
 */

/**
 * La biblioteca abierta en el autor [author] o la serie [series] (G661): los enlaces de la ficha. **Sustituye** a la
 * biblioteca de debajo, si la hay —desde `[Inicio, Biblioteca, Ficha]` queda `[Inicio, Biblioteca]` con su
 * argumento—, para que atrás no lleve a otra biblioteca; sin ninguna debajo, se apila encima.
 */
internal fun NavController.showInLibrary(
    author: String? = null,
    series: String? = null,
) {
    navigate(Library(author, series)) {
        popUpTo<Library> { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * Importar el documento [documentId] de la carpeta vigilada, que está en [uri] (G649): la importación de siempre, con
 * su revisión, que lo da por visto al guardar ese fichero. Uno solo aunque se toque dos veces: el segundo reutiliza la
 * entrada, cuyo ViewModel ya ató su documento al fichero con que empezó.
 */
internal fun NavController.importWatched(
    uri: String,
    documentId: String,
) {
    navigate(ImportFile(uri, documentId)) { launchSingleTop = true }
}
