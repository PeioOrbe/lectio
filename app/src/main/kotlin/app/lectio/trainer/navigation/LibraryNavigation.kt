package app.lectio.trainer.navigation

import androidx.navigation.NavController

/*
 * Las entradas de la biblioteca y de la ficha (fase 11, capa E): la biblioteca abierta en un autor o una serie, la
 * importación de un nuevo de la carpeta vigilada y el cuestionario del libro. Viven fuera de LectioNavHost.kt por lo
 * mismo que las de PagesNavigation.kt: se prueban sin Hilt sobre el grafo de verdad (`LectioNavGraphTest`), y las
 * pantallas las llaman por referencia, que es lo que vigila su tabla `WIRING`.
 */

/**
 * El cuestionario del libro [textId] encima de la ficha, la que va a pantalla completa o la que va al lado de la
 * biblioteca en la tableta (G660); con [chapterSegmentId], el de ese capítulo. Atrás vuelve a la ficha. **Uno solo
 * aunque se toque dos veces**: `StartBookQuiz` no tiene cerrojo, y dos `BookQuiz` en la pila serían dos cuestionarios
 * del mismo alcance. Nace con el capítulo para que, si un día la ficha ofrece los del capítulo, la guarda de
 * `ReachableDestinationsTest` no se rehaga.
 */
internal fun NavController.openBookQuiz(
    textId: String,
    chapterSegmentId: String? = null,
) {
    navigate(BookQuiz(textId, chapterSegmentId)) { launchSingleTop = true }
}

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
