package app.lectio.trainer.navigation

import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute

/*
 * El lector en páginas (fase 11) y sus puentes: entrar desde la ficha, ir al RSVP con «Entrenar desde aquí»,
 * volver de él a la misma palabra y abrir encima las preguntas de un capítulo o del libro. Viven fuera de
 * LectioNavHost.kt, que solo conecta cada pantalla con una de estas, por lo mismo que las de SessionNavigation.kt:
 * una lambda de un destino solo corre al pintar su pantalla, que pide Hilt, y estas se prueban sin él sobre el
 * grafo de verdad (`LectioNavGraphTest`). Las que navegan llevan `launchSingleTop`, como las entradas al RSVP de
 * LectioNavHost.kt: un doble toque no deja dos lectores con dos tandas, ni dos RSVP, ni dos cuestionarios. Que las
 * pantallas entren por ellas lo vigila la tabla `WIRING` de `LectioNavGraphTest`.
 */

/**
 * «Leer en páginas» desde la ficha: el lector cómodo encima, y atrás vuelve a ella. Aterriza en el marcador del
 * libro; con [bodyOffset], en la página de ese offset del cuerpo.
 */
internal fun NavController.readInPages(
    textId: String,
    bodyOffset: Int? = null,
) {
    navigate(BookReader(textId, bodyOffset)) { launchSingleTop = true }
}

/**
 * «Entrenar desde aquí» en el lector en páginas (G605 y G627): el RSVP **de corrido** en el trozo [segmentId] desde
 * la palabra [startWord] —la primera de la página a la vista, contada desde 0 en el trozo—, encima de las páginas,
 * que se quedan debajo. Al pararlo, el RSVP apunta en ellas dónde se quedó ([handBackToPages]), y atrás vuelve.
 */
internal fun NavController.trainFromHere(
    textId: String,
    segmentId: String,
    startWord: Int,
) {
    navigate(Reader(textId, segmentId, continuous = true, startWord = startWord)) { launchSingleTop = true }
}

/**
 * Las preguntas de un capítulo, o las del libro sin [chapterSegmentId], desde el lector en páginas (G609):
 * **encima** de las páginas, que siguen debajo con su ViewModel, y atrás vuelve a la misma página. Al revés que
 * desde el RSVP, no sustituye al lector: leer en páginas no se acaba al abrir unas preguntas.
 *
 * Uno solo aunque se toque dos veces, como desde la ficha y desde el RSVP (R6): `StartBookQuiz` no tiene cerrojo,
 * y dos `BookQuiz` en la pila serían dos cuestionarios del mismo alcance. Lo vigila `ReachableDestinationsTest`.
 */
internal fun NavController.openQuizOverPages(
    textId: String,
    chapterSegmentId: String?,
) {
    navigate(BookQuiz(textId, chapterSegmentId)) { launchSingleTop = true }
}

/**
 * Dónde se paró una tanda de corrido (G628): el trozo [segmentId] y la palabra [word], la siguiente a la última
 * vista. Se apunta en la entrada de **debajo** solo si es el lector en páginas —el único que abre el RSVP así,
 * con [trainFromHere]—, que al volver aterriza ahí con el ancla exacta. Con cualquier otra debajo —la ficha, el
 * inicio— no se escribe nada: nadie lo leería.
 *
 * Se apunta **al parar** y no al salir, porque las preguntas del capítulo sustituyen al RSVP (`popUpTo<Reader>`):
 * lo que se apuntara al salir se perdería con él. Y en el `SavedStateHandle` de la entrada, que es el que lee el
 * destino del lector en el grafo, no en el que Hilt da a su ViewModel. Si el RSVP no para —sale por un error—, no
 * hay nada que apuntar y las páginas se quedan donde estaban.
 */
internal fun NavController.handBackToPages(
    segmentId: String,
    word: Int,
) {
    val pages = previousBackStackEntry?.takeIf { it.destination.hasRoute<BookReader>() } ?: return
    pages.savedStateHandle[PagesReturn.KEY] = PagesReturn.bundleOf(segmentId, word)
}
