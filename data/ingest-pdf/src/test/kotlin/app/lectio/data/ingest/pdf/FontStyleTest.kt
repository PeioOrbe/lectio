package app.lectio.data.ingest.pdf

import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe

/**
 * Nombre y negrita de una fuente ([FontStyle]), con los nombres que se encuentran en los PDF: las
 * fuentes estándar, las comerciales, las de TeX (Computer Modern, EC y cm-super) y las URW que usa
 * LaTeX para Times. Solo el nombre, sin peso en el descriptor, salvo donde se dice.
 */
class FontStyleTest : StringSpec({
    "la negrita por el nombre" {
        listOf(
            "Times-Bold" to true,
            "Times-Roman" to false,
            "Helvetica-BoldOblique" to true,
            "Minion-Semibold" to true,
            "Helvetica-Black" to true,
            "Bookman-Demi" to true,
            "NotoSansCJKjp-DemiLight" to false,
            "NotoSans-Demi-Light" to false,
            // Computer Modern: negrita extendida, sin extender, cursiva y sans.
            "CMBX12" to true,
            "CMBX10" to true,
            "CMB10" to true,
            "CMBXTI10" to true,
            "CMBXSL10" to true,
            "CMSSBX10" to true,
            "CMMIB10" to true,
            "CMR10" to false,
            "CMTI12" to false,
            "CMSS10" to false,
            "CMMI10" to false,
            // Computer Modern Bright: CMBR es la redonda, no una negrita.
            "CMBR10" to false,
            "CMBRBX10" to true,
            // cm-super y EC.
            "SFBX1000" to true,
            "SFBX1200" to true,
            "SFRB1000" to true,
            "SFSX1000" to true,
            "SFRM1000" to false,
            "SFTI1000" to false,
            "ecbx1000" to true,
            "ecrm1000" to false,
            // Las URW que LaTeX usa para Times.
            "NimbusRomNo9L-Medi" to true,
            "NimbusRomNo9L-MediItal" to true,
            "NimbusRomNo9L-Regu" to false,
            "NimbusRomNo9L-ReguItal" to false,
            // Una palabra con "medi" dentro no es la negrita de URW.
            "Mediaeval-Regular" to false,
        ).forAll { (name, bold) -> FontStyle.of(name, weight = 0f, forceBold = false).isBold shouldBe bold }
    }

    "el prefijo de subconjunto se quita y no decide nada" {
        listOf(
            "ABCDEF+CMBX12" to FontStyle("CMBX12", isBold = true),
            "QWERTY+CMR10" to FontStyle("CMR10", isBold = false),
            "XYZABC+Minion-Bold" to FontStyle("Minion-Bold", isBold = true),
            // Seis mayúsculas sin el más no son un prefijo.
            "ABCDEFBold" to FontStyle("ABCDEFBold", isBold = true),
        ).forAll { (raw, style) -> FontStyle.of(raw, weight = 0f, forceBold = false) shouldBe style }
        FontStyle.of(null, weight = 0f, forceBold = false) shouldBe FontStyle.NONE
    }

    "el descriptor manda aunque el nombre calle: peso desde el umbral, o ForceBold" {
        listOf(
            Triple(400f, false, false),
            Triple(599f, false, false),
            Triple(600f, false, true),
            Triple(700f, false, true),
            Triple(0f, true, true),
        ).forAll { (weight, forceBold, bold) ->
            FontStyle.of("Unnamed", weight, forceBold).isBold shouldBe bold
        }
        FontStyle.of("Unnamed", 600f, false, PdfExtractorConfig(boldFontWeight = 700f)).isBold shouldBe false
    }
})
