package app.lectio.feature.bookreader.page

import android.content.Context
import app.lectio.core.model.ComfortPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * Crea las páginas de un libro para unas medidas y unos ajustes ([BookPaginator]): el `pages` del ViewModel
 * del lector cómodo es `PaginatorFactory::create`.
 *
 * [create] resuelve la geometría en el hilo que lo llama —mide una vez [GEOMETRY_SAMPLE], unos 300
 * caracteres, con la letra y el tamaño de [LayoutSpec.comfort]: unos milisegundos, más lo que tarde en
 * cargarse la letra la primera vez— porque [PageSource.geometry] se da sin esperar. Todo lo demás se mide
 * después, en un hilo propio de cada fuente (`Dispatchers.Default` con paralelismo 1), y lo de fondo corre en
 * [create]`(…, scope)`: cancelar ese ámbito o cerrar la fuente lo para.
 */
class PaginatorFactory @Inject constructor(@param:ApplicationContext private val context: Context) {
    fun create(
        input: BookLayoutInput,
        spec: LayoutSpec,
        scope: CoroutineScope,
    ): PageSource {
        val typography = ComfortTypography(spec.comfort, input.language)
        val measurer = comfortTextMeasurer(context, spec.density)
        val geometry = comfortGeometry(spec, averageCharWidthPx(measurer, typography.body))
        val paragraphs = ParagraphMeasurer(measurer, input.body, typography, geometry.columnPx, spec.density)
        val work = Dispatchers.Default.limitedParallelism(1, PAGINATOR_THREAD)
        return BookPaginator(input, geometry, paragraphs, work, scope)
    }
}

/**
 * Si las páginas que se cortaron para [this] valen para [other]: lo mismo salvo el tema, la animación del
 * paso de página y las teclas de volumen, que no mueven un renglón. Un tema nuevo se pinta sobre las mismas
 * páginas; todo lo demás —letra, tamaño, interlineado, márgenes, justificado, guiones, la pantalla— pide
 * otra fuente.
 */
fun LayoutSpec.paginatesLike(other: LayoutSpec): Boolean = withoutLooks() == other.withoutLooks()

private fun LayoutSpec.withoutLooks(): LayoutSpec = copy(
    comfort = comfort.copy(
        theme = NEUTRAL.theme,
        pageAnimation = NEUTRAL.pageAnimation,
        volumeKeys = NEUTRAL.volumeKeys,
        // desplazar o pasar página enseña las mismas páginas: solo cambia cómo se llega de una a otra
        pageTurn = NEUTRAL.pageTurn,
    ),
)

/** Los ajustes de fábrica: el valor de lo que no cuenta para cortar páginas. */
private val NEUTRAL = ComfortPreferences()

private const val PAGINATOR_THREAD = "lectio-paginas"
