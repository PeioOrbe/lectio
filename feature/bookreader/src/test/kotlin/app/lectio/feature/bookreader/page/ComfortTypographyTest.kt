package app.lectio.feature.bookreader.page

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioFontFamily
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.StyleKind
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Los estilos de la página rica (§4 «Bloques» y «Medida»): la letra de cada identificador, el párrafo con el
 * interlineado, la alineación, los guiones, el corte de renglón y el idioma de los ajustes, la sangría, la
 * cita, el epígrafe, los tres títulos y el cambio de escena; el texto que se mide de cada bloque con su
 * cursiva y su negrita; y el bloque medido, con los offsets del cuerpo de cada renglón. Con Robolectric
 * porque medir pide la maquetación de Android.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComfortTypographyTest {
    private val typography = ComfortTypography(ComfortPreferences(), "es")

    @Test
    fun cadaIdentificadorDeLetraDaSuFamilia() {
        comfortFontFamily(FontFamilyId.LITERATA) shouldBe LiterataFontFamily
        comfortFontFamily(FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT) shouldBe LectioFontFamily
        comfortFontFamily(FontFamilyId.SYSTEM) shouldBe FontFamily.Default
        // la monoespaciada no la ofrece el lector cómodo: como cualquier otra que no conoce, la del sistema
        comfortFontFamily(FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO) shouldBe FontFamily.Default
        comfortFontFamily("") shouldBe FontFamily.Default
    }

    @Test
    fun elParrafoLlevaLosAjustesYElIdiomaDelTexto() {
        val body = typography.body
        body.fontFamily shouldBe LiterataFontFamily
        body.fontSize shouldBe 19.sp
        body.lineHeight shouldBe 1.6f.em
        body.lineHeightStyle shouldBe LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
        body.textAlign shouldBe TextAlign.Justify
        body.hyphens shouldBe Hyphens.Auto
        body.lineBreak shouldBe LineBreak.Paragraph
        languagesOf(body) shouldBe listOf("es")
        body.platformStyle?.paragraphStyle?.includeFontPadding shouldBe false
        body.textIndent.shouldBeNull()

        val plain = ComfortTypography(
            ComfortPreferences(font = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT, justified = false, hyphenated = false),
            "en",
        ).body
        plain.fontFamily shouldBe LectioFontFamily
        plain.textAlign shouldBe TextAlign.Start
        plain.hyphens shouldBe Hyphens.None
        languagesOf(plain) shouldBe listOf("en")
        // un texto que no dice su idioma se parte como español
        languagesOf(ComfortTypography(ComfortPreferences(), " ").body) shouldBe listOf("es")
    }

    @Test
    fun laSangriaLaCitaYElEpigrafe() {
        typography.styleOf(paragraph(ParagraphKind.NORMAL, indent = true)).textIndent shouldBe
            TextIndent(firstLine = 1.5f.em)
        typography.styleOf(paragraph(ParagraphKind.NORMAL, indent = false)) shouldBe typography.body

        val quote = typography.styleOf(paragraph(ParagraphKind.QUOTE, indent = false))
        quote.fontSize.value shouldBe (19f * 0.95f plusOrMinus 0.001f)
        quote.textAlign shouldBe TextAlign.Justify
        quote.textIndent.shouldBeNull()
        // 1,5 em de 19 sp a 2 px por dp: 57 px por cada lado
        typography.boxOf(paragraph(ParagraphKind.QUOTE, indent = false), columnPx = 1_000f, density = 2f).let {
            it.left shouldBe (57f plusOrMinus 0.01f)
            it.width shouldBe (886f plusOrMinus 0.01f)
        }

        val epigraph = typography.styleOf(paragraph(ParagraphKind.EPIGRAPH, indent = false))
        epigraph.fontSize.value shouldBe (19f * 0.9f plusOrMinus 0.001f)
        epigraph.fontStyle shouldBe FontStyle.Italic
        epigraph.textAlign shouldBe TextAlign.Start
        typography.boxOf(paragraph(ParagraphKind.EPIGRAPH, indent = false), columnPx = 1_000f, density = 2f).let {
            it.left shouldBe (300f plusOrMinus 0.01f)
            it.width shouldBe (700f plusOrMinus 0.01f)
        }
        typography.boxOf(RichBlock.SceneBreak(0), columnPx = 1_000f, density = 2f) shouldBe BlockBox(0f, 1_000f)
    }

    @Test
    fun losTresTitulosYElCambioDeEscena() {
        fun headingStyle(role: HeadingRole): TextStyle = typography.styleOf(RichBlock.Heading("Título", role, 1, 0))
        listOf(
            Triple(HeadingRole.TITLE, 1.45f, FontWeight.SemiBold),
            Triple(HeadingRole.SUBTITLE, 1.1f, FontWeight.Normal),
            Triple(HeadingRole.INNER, 1.15f, FontWeight.SemiBold),
        ).forEach { (role, scale, weight) ->
            withClue(role) {
                val style = headingStyle(role)
                style.fontSize.value shouldBe (19f * scale plusOrMinus 0.001f)
                style.fontWeight shouldBe weight
                style.textAlign shouldBe TextAlign.Center
                style.hyphens shouldBe Hyphens.None
                style.lineBreak shouldBe LineBreak.Heading
                languagesOf(style) shouldBe listOf("es")
            }
        }
        headingStyle(HeadingRole.SUBTITLE).fontStyle shouldBe FontStyle.Italic
        headingStyle(HeadingRole.TITLE).fontStyle shouldBe FontStyle.Normal

        val scene = RichBlock.SceneBreak(bodyOffset = 4)
        typography.textOf(scene, BODY).text shouldBe " "
        typography.styleOf(scene).lineHeight shouldBe 3.2f.em
    }

    @Test
    fun elTextoDeUnParrafoEsElDelCuerpoConSuCursivaYSuNegrita() {
        val start = BODY.indexOf("Llovía")
        val end = BODY.indexOf('\n', start)
        val spans = listOf(LocalSpan(StyleKind.ITALIC, 0, 6), LocalSpan(StyleKind.BOLD, 11, 15))
        val block = RichBlock.Paragraph(start, end, ParagraphKind.NORMAL, true, spans)
        val text = typography.textOf(block, BODY)
        text.text shouldBe "Llovía sin parar sobre el puerto."
        text.spanStyles.map { Triple(it.item, it.start, it.end) } shouldContainExactly listOf(
            Triple(SpanStyle(fontStyle = FontStyle.Italic), 0, 6),
            Triple(SpanStyle(fontWeight = FontWeight.Bold), 11, 15),
        )
        // dentro de un epígrafe, que ya va en cursiva, el énfasis va en redonda
        val epigraph = typography.textOf(block.copy(kind = ParagraphKind.EPIGRAPH), BODY)
        epigraph.spanStyles.first().item shouldBe SpanStyle(fontStyle = FontStyle.Normal)
        // un tramo que se sale del párrafo se recorta, y uno vacío no se pone
        val loose = block.copy(spans = listOf(LocalSpan(StyleKind.BOLD, 30, 99), LocalSpan(StyleKind.ITALIC, 3, 3)))
        typography.textOf(loose, BODY).spanStyles.map { it.start to it.end } shouldBe listOf(30 to 33)
    }

    @Test
    fun unBloqueMedidoLlevaLosOffsetsDelCuerpoDeCadaRenglon() {
        val context = RuntimeEnvironment.getApplication()
        val density = 2.625f
        val measurer = ParagraphMeasurer(comfortTextMeasurer(context, density), LONG, typography, 300f, density)

        val paragraph = RichBlock.Paragraph(FIRST, LONG.length, ParagraphKind.NORMAL, true, emptyList())
        val measured = measurer.measure(paragraph)
        val metrics = measured.metrics(Placement(spaceBefore = 7f, keepWithNext = false, breakBefore = true))
        (metrics.lineCount > 1) shouldBe true
        metrics.lineStarts.first() shouldBe FIRST
        metrics.lineStarts.toList() shouldBe metrics.lineStarts.sorted()
        metrics.lineStarts.forEach { (it in FIRST until LONG.length) shouldBe true }
        metrics.isText shouldBe true
        metrics.spaceBefore shouldBe 7f
        metrics.breakBefore shouldBe true
        measured.offsets.toBody(0) shouldBe FIRST
        measured.offsets.toLayout(FIRST + 5) shouldBe 5
        measurer.measured shouldBe 1

        // un título no está en el cuerpo: todos sus renglones llevan el offset de su sitio
        val title = RichBlock.Heading("Un título largo que ocupa más de un renglón", HeadingRole.TITLE, 1, 9)
        val measuredTitle = measurer.measure(title)
        // la maqueta mide el ancho entero de su caja, también un título corto: así se centra en la columna
        measuredTitle.layout.size.width shouldBe 300
        measurer.measure(RichBlock.Heading("II", HeadingRole.INNER, 2, 9)).layout.size.width shouldBe 300
        val heading = measuredTitle.metrics(Placement(0f, keepWithNext = true, breakBefore = false))
        (heading.lineCount > 1) shouldBe true
        heading.isText shouldBe false
        heading.keepWithNext shouldBe true
        heading.lineStarts.toSet() shouldBe setOf(9)

        // un cambio de escena es un renglón del alto de dos del cuerpo, con su adorno
        val scene = measurer.measure(RichBlock.SceneBreak(FIRST))
        scene.decoration shouldBe Decoration.SCENE_BREAK
        scene.layout.lineCount shouldBe 1
        val height = scene.layout.getLineBottom(0) - scene.layout.getLineTop(0)
        height shouldBe (2 * typography.lineHeightPx(density) plusOrMinus 1f)
    }

    private fun languagesOf(style: TextStyle): List<String>? = style.localeList?.map { it.toLanguageTag() }

    private fun paragraph(
        kind: ParagraphKind,
        indent: Boolean,
    ) = RichBlock.Paragraph(0, 4, kind, indent, emptyList())

    private companion object {
        const val BODY = "Era.\nLlovía sin parar sobre el puerto.\nFin."

        /** Un párrafo largo detrás de un arranque cualquiera: los offsets del cuerpo no empiezan en 0. */
        val LONG = "Breve.\n" + List(12) { "La marea subía despacio entre las barcas amarradas al muelle." }
            .joinToString(" ")

        /** Donde empieza el párrafo largo; va detrás de [LONG], que se inicializa antes. */
        val FIRST = LONG.indexOf("La marea")
    }
}
