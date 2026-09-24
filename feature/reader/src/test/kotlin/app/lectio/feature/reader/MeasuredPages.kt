package app.lectio.feature.reader

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.lectio.domain.ReadingMaterial
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import org.robolectric.RuntimeEnvironment

/**
 * [m] maquetado en páginas como lo maqueta la ruta del modo 1 y del modo 5, con la pantalla de las
 * capturas (411 × 891 dp) y las columnas que congeló. Solo bajo Robolectric: una página necesita la
 * maquetación de verdad.
 */
internal fun measuredPages(m: ReadingMaterial): PagedBlock {
    val context = RuntimeEnvironment.getApplication()
    val density = Density(context)
    val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr, cacheSize = 0)
    val margin = m.snapshot.horizontalMarginDp
    val page =
        pageGeometry(WIDTH_DP * density.density, HEIGHT_DP * density.density, density, margin, m.snapshot.columnCount)
    return PageCompiler(measurer, pagedTextStyle(), page).compile(m)
}

private const val WIDTH_DP = 411f
private const val HEIGHT_DP = 891f
