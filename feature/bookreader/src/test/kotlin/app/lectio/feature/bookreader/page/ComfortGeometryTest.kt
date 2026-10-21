package app.lectio.feature.bookreader.page

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.withClue
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.RandomSource
import io.kotest.property.arbitrary.single
import kotlin.math.roundToInt
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Dónde va el texto en la página (G618, §4 «Ancho»): en la tableta de 900 dp el renglón lleva unos 65
 * caracteres y el margen resuelto es lo que sobra a cada lado; en el móvil de 411 dp manda el margen del
 * ajuste, unos 39 caracteres; arriba y abajo, los márgenes de cada clase de pantalla con el recorte de la
 * cámara dentro. Los caracteres por renglón se cuentan maquetando prosa española de verdad en el renglón
 * resuelto, con la letra de fábrica (Literata a 19 sp), sin justificar ni partir palabras.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComfortGeometryTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun enLaTabletaElRenglonLlevaUnos65CaracteresYElMargenEsLoQueSobra() {
        val spec = ComfortBooks.tablet()
        val geometry = geometryOf(spec)
        val perLine = charsPerLine(spec, geometry)
        withClue("$perLine caracteres por renglón en ${geometry.columnPx} px") {
            perLine shouldBeGreaterThanOrEqual TABLET_MIN_CHARS
            perLine shouldBeLessThanOrEqual TABLET_MAX_CHARS
        }
        val margin = (spec.widthPx - geometry.columnPx) / 2
        geometry.leftPx shouldBe (margin plusOrMinus TOLERANCE_PX)
        geometry.marginDp shouldBe (margin / spec.density).roundToInt()
        // el tope del renglón manda: el margen resuelto es mayor que el del ajuste, y es el que se congela
        geometry.marginDp shouldBeGreaterThan ComfortMargins.MEDIUM.dp
        geometry.topPx shouldBe (56f * spec.density plusOrMinus TOLERANCE_PX)
        geometry.bottomPx shouldBe (48f * spec.density plusOrMinus TOLERANCE_PX)
    }

    /**
     * En la tableta manda el tope del renglón, no el margen: los márgenes del panel «Aa» cambian ese tope, o los
     * tres darían la misma página (lo vio el usuario el 21-10-2026).
     */
    @Test
    fun enLaTabletaLosTresMargenesDanTresRenglonesDistintos() {
        val tablet = ComfortBooks.tablet()
        val columns = ComfortMargins.entries.map { margins ->
            geometryOf(tablet.copy(comfort = tablet.comfort.copy(margins = margins))).columnPx
        }
        withClue("estrechos, medios y anchos: $columns") {
            columns[0] shouldBeGreaterThan columns[1]
            columns[1] shouldBeGreaterThan columns[2]
        }
    }

    @Test
    fun enElMovilMandaElMargenDelAjusteYSalenUnos39Caracteres() {
        val spec = ComfortBooks.phone()
        val geometry = geometryOf(spec)
        geometry.marginDp shouldBe ComfortMargins.MEDIUM.dp
        geometry.columnPx shouldBe
            (spec.widthPx - 2 * ComfortMargins.MEDIUM.dp * spec.density plusOrMinus TOLERANCE_PX)
        val perLine = charsPerLine(spec, geometry)
        withClue("$perLine caracteres por renglón") {
            perLine shouldBeGreaterThanOrEqual PHONE_MIN_CHARS
            perLine shouldBeLessThanOrEqual PHONE_MAX_CHARS
        }
        geometry.topPx shouldBe (32f * spec.density plusOrMinus TOLERANCE_PX)
        geometry.bottomPx shouldBe (28f * spec.density plusOrMinus TOLERANCE_PX)
        geometry.pageHeightPx shouldBe (spec.heightPx - geometry.topPx - geometry.bottomPx plusOrMinus TOLERANCE_PX)
    }

    @Test
    fun lasCuentasDelRenglonDelMargenYDeArribaYAbajo() {
        // un carácter medio de 10 px: el tope es de 650 px
        val phone = layout(width = 1_000, height = 2_000, density = 2f, tablet = false)
        comfortGeometry(phone, averageCharWidthPx = 10f) shouldBe ComfortGeometry(
            columnPx = 650f,
            leftPx = 175f,
            topPx = 64f,
            bottomPx = 56f,
            pageHeightPx = 1_880f,
            marginDp = 88,
        )
        // con un carácter más ancho manda el margen del ajuste (26 dp a cada lado)
        comfortGeometry(phone, averageCharWidthPx = 20f).let {
            it.columnPx shouldBe 896f
            it.leftPx shouldBe 52f
            it.marginDp shouldBe ComfortMargins.MEDIUM.dp
        }
        // la tableta, con el recorte de la cámara arriba y abajo
        val tablet = layout(width = 1_800, height = 2_880, density = 2f, tablet = true)
            .copy(cutoutTopPx = 30, cutoutBottomPx = 20)
        comfortGeometry(tablet, averageCharWidthPx = 10f).let {
            it.topPx shouldBe 56f * 2 + 30
            it.bottomPx shouldBe 48f * 2 + 20
            it.pageHeightPx shouldBe 2_880f - it.topPx - it.bottomPx
        }
        // una ventana diminuta da una página estrecha, nunca un renglón sin ancho
        val tiny = layout(width = 40, height = 100, density = 2f, tablet = false)
            .copy(comfort = ComfortPreferences(margins = ComfortMargins.WIDE))
        comfortGeometry(tiny, averageCharWidthPx = 10f).let {
            it.columnPx shouldBe 1f
            it.leftPx shouldBe 19.5f
            it.pageHeightPx shouldBe 1f
        }
    }

    @Test
    fun elCaracterMedioCreceConElTamanoDeLaLetra() {
        val measurer = comfortTextMeasurer(context, DENSITY)
        val small = averageCharWidthPx(measurer, ComfortTypography(ComfortPreferences(fontSizeSp = 16f), "es").body)
        val big = averageCharWidthPx(measurer, ComfortTypography(ComfortPreferences(fontSizeSp = 32f), "es").body)
        withClue("$small px a 16 sp y $big px a 32 sp") {
            (big / small).toDouble() shouldBeGreaterThanOrEqual 1.8
            (big / small).toDouble() shouldBeLessThanOrEqual 2.2
        }
    }

    private fun geometryOf(spec: LayoutSpec): ComfortGeometry {
        val measurer = comfortTextMeasurer(context, spec.density)
        return comfortGeometry(spec, averageCharWidthPx(measurer, ComfortTypography(spec.comfort, "es").body))
    }

    /** Los caracteres por renglón de prosa española en el renglón de [geometry], sin contar el último. */
    private fun charsPerLine(
        spec: LayoutSpec,
        geometry: ComfortGeometry,
    ): Double {
        val prose = SpanishText.text(PROSE_WORDS, PROSE_WORDS + 50).single(RandomSource.seeded(SEED)).replace('\n', ' ')
        val style = ComfortTypography(spec.comfort.copy(justified = false, hyphenated = false), "es").body
        val layout = comfortTextMeasurer(context, spec.density).measure(
            text = AnnotatedString(prose),
            style = style,
            constraints = Constraints.fixedWidth(geometry.columnPx.toInt()),
        )
        val full = (0 until layout.lineCount - 1).map { layout.getLineEnd(it) - layout.getLineStart(it) }
        return full.average()
    }

    private fun layout(
        width: Int,
        height: Int,
        density: Float,
        tablet: Boolean,
    ): LayoutSpec = LayoutSpec(width, height, density, 0, 0, ComfortPreferences(), tablet)

    private companion object {
        const val SEED = 20_261_017L
        const val DENSITY = 2.625f
        const val PROSE_WORDS = 600
        const val TOLERANCE_PX = 0.01f

        /**
         * Unos 65 en la tableta ([MAX_LINE_CHARS]): menos lo que se pierde al no partir la palabra que no cabe,
         * y alguno más si la prosa trae letras más estrechas que la muestra.
         */
        const val TABLET_MIN_CHARS = 55.0
        const val TABLET_MAX_CHARS = 70.0

        /** Unos 39 en el móvil (G618). */
        const val PHONE_MIN_CHARS = 30.0
        const val PHONE_MAX_CHARS = 46.0
    }
}
