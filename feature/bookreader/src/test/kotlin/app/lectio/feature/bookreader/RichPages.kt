package app.lectio.feature.bookreader

import android.content.Context
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.BookPaginator
import app.lectio.feature.bookreader.page.Decoration
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.LayoutSpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/**
 * Lo que las capturas de la página rica necesitan para montar una página como la montará el lector cómodo: la
 * pantalla de Robolectric como [LayoutSpec], la página **de verdad** que lleva un sitio del cuerpo —esperando al
 * paginador sin relojes— y los sitios de los libros de ejemplo ([BookSamples]), buscados por su texto o por sus
 * estilos y nunca por un número de página: así una captura sobrevive a un cambio de márgenes.
 */
internal object RichPages {
    /**
     * La pantalla entera de [context] —ancho, alto y densidad de sus `displayMetrics`— con los ajustes
     * [comfort], sin recorte de cámara y sin barras: la página a pantalla completa, como la medirá el lector
     * cómodo. La tableta es la clase de ancho de G618, `screenWidthDp ≥ 700` 🟦.
     */
    fun screenSpec(
        context: Context,
        comfort: ComfortPreferences,
    ): LayoutSpec {
        val metrics = context.resources.displayMetrics
        return LayoutSpec(
            widthPx = metrics.widthPixels,
            heightPx = metrics.heightPixels,
            density = metrics.density,
            cutoutTopPx = 0,
            cutoutBottomPx = 0,
            comfort = comfort,
            tablet = context.resources.configuration.screenWidthDp >= TABLET_MIN_WIDTH_DP,
        )
    }

    /**
     * La página de verdad de [source] que lleva el offset [anchor] del cuerpo de [input], con su capítulo
     * cortado entero y lo de fondo parado. Pide la página —que despierta lo de fondo—, espera a que el capítulo
     * tenga su número de páginas, la vuelve a pedir, que ya no puede salir provisional (ajuste 13), y espera a
     * que lo de fondo no tenga nada que hacer. Se espera a los `StateFlow` del paginador, no a un reloj: el tope
     * solo evita que un fallo cuelgue el test.
     */
    suspend fun settledPage(
        source: BookPaginator,
        input: BookLayoutInput,
        anchor: Int,
    ): LaidOutPage {
        val chapter = input.chapters.first { anchor in it.bodyStart until it.bodyEnd }.index
        source.pageAt(anchor)
        withTimeout(TIMEOUT_MS) { source.chapterPageCounts.first { chapter in it } }
        val page = source.pageAt(anchor)
        check(!page.provisional) { "la página del offset $anchor sigue provisional con su capítulo cortado" }
        withTimeout(TIMEOUT_MS) { source.idle.first { it } }
        return page
    }

    /**
     * La página de verdad que dibuja el adorno de un cambio de escena delante del párrafo de [anchor]: la que
     * lleva ese párrafo o, si el corte dejó el hueco al pie de la anterior, esa. Es la que pinta los tres puntos,
     * la que tiene el primer renglón del adorno.
     */
    suspend fun sceneBreakPage(
        source: BookPaginator,
        input: BookLayoutInput,
        anchor: Int,
    ): LaidOutPage {
        val page = settledPage(source, input, anchor)
        if (page.drawsSceneBreak()) return page
        val before = checkNotNull(source.previous(page)) { "no hay página antes de la del offset $anchor" }
        check(before.drawsSceneBreak()) { "ni la página del offset $anchor ni la anterior llevan el adorno" }
        return before
    }

    /** El offset del cuerpo de [input] donde empieza [phrase], que tiene que salir una sola vez. */
    fun offsetOf(
        input: BookLayoutInput,
        phrase: String,
    ): Int {
        val at = input.body.indexOf(phrase)
        require(at >= 0 && input.body.indexOf(phrase, at + 1) < 0) { "«$phrase» tiene que salir una sola vez" }
        return at
    }

    /** El tramo del cuerpo de [input] que ocupa [phrase], que sale una sola vez: `[inicio, fin)`. */
    fun rangeOf(
        input: BookLayoutInput,
        phrase: String,
    ): IntRange = offsetOf(input, phrase).let { it until it + phrase.length }

    /** El primer tramo de [kind] en los estilos de [input]. */
    fun firstSpan(
        input: BookLayoutInput,
        kind: StyleKind,
    ): StyleSpan = input.styles.spans.first { it.kind == kind }

    /** El texto de cada trozo de [page] con maqueta, en orden: un título lleva el suyo, un párrafo el entero. */
    fun textsOf(page: LaidOutPage): List<String> = page.slices.mapNotNull { it.layout?.layoutInput?.text?.text }

    /** Si [page] dibuja los tres puntos de un cambio de escena: si lleva el primer renglón de su adorno. */
    private fun LaidOutPage.drawsSceneBreak(): Boolean =
        slices.any { it.decoration == Decoration.SCENE_BREAK && it.firstLine == 0 }

    /** G618 🟦: desde este ancho, en dp, la pantalla es una tableta y cambian los márgenes de arriba y abajo. */
    private const val TABLET_MIN_WIDTH_DP = 700

    /** Lo más que se espera al paginador antes de dar el test por colgado. */
    private const val TIMEOUT_MS = 120_000L
}
