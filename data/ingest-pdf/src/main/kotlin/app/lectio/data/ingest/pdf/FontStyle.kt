package app.lectio.data.ingest.pdf

import com.tom_roush.pdfbox.pdmodel.font.PDFont

/**
 * El nombre de una fuente, sin el prefijo de subconjunto, y si es negrita (docs/05 §2.1, §3.7).
 *
 * El nombre pierde el prefijo de subconjunto (`ABCDEF+Minion-Bold` → `Minion-Bold`), que cambia de
 * un subconjunto a otro de la misma fuente. Es negrita si el descriptor declara un peso de
 * [PdfExtractorConfig.boldFontWeight] o más, si lleva `ForceBold` o si lo dice el nombre:
 *
 * - Bold, Black, Heavy (y con ellas Semibold, ExtraBold, UltraBlack…) y Demi, el seminegro de las
 *   fuentes PostScript clásicas (`Bookman-Demi`, `AvantGarde-Demi`), pero no DemiLight, que es más
 *   fina que la redonda (Noto Sans CJK: Thin, Light, DemiLight, Regular…).
 * - Las negritas de TeX, que no dicen Bold: pdfTeX incrusta Computer Modern como `CMBX12`, `CMB10`,
 *   `CMBXTI10` o `CMSSBX10`, y cm-super o las EC como `SFBX1000` o `ECBX1000`, con un descriptor
 *   sin `/FontWeight` y sin `ForceBold`. Sin esto, los títulos en negrita de los PDF de LaTeX
 *   (docs/05 §3.1) salían como redonda, y §3.7 solo podía reconocer los que además son mayores.
 * - `-Medi`, la negrita de las fuentes URW que LaTeX usa para Times y Helvetica
 *   (`NimbusRomNo9L-Medi`, `NimbusRomNo9L-MediItal`).
 */
internal data class FontStyle(
    val name: String?,
    val isBold: Boolean,
) {
    companion object {
        val NONE = FontStyle(name = null, isBold = false)

        private val SUBSET_PREFIX = Regex("^[A-Z]{6}\\+")
        private val BOLD_NAME = Regex("bold|black|heavy|demi(?!-?light)", RegexOption.IGNORE_CASE)

        /**
         * Computer Modern: B (negrita sin extender), BX, BXSL, BXTI, SSBX, SSDC (sans seminegra
         * condensada), BRBX (Bright), MIB y BSY (matemáticas en negrita). EC y cm-super: BX, BI, BL,
         * RB (negrita sin extender), SX (sans) y XC (versalitas). Siempre seguidas del cuerpo en cifras.
         */
        private val TEX_BOLD = Regex(
            "^(?:CM(?:B|BX|BXSL|BXTI|SSBX|SSDC|BRBX|MIB|BSY)|(?:SF|EC)(?:BX|BI|BL|RB|SX|XC))\\d",
            RegexOption.IGNORE_CASE,
        )
        private val URW_BOLD = Regex("-Medi(?:Ital)?$")

        fun of(
            font: PDFont,
            config: PdfExtractorConfig,
        ): FontStyle {
            val descriptor = font.fontDescriptor
            return of(
                name = font.name ?: descriptor?.fontName,
                weight = descriptor?.fontWeight ?: 0f,
                forceBold = descriptor?.isForceBold == true,
                config = config,
            )
        }

        fun of(
            name: String?,
            weight: Float,
            forceBold: Boolean,
            config: PdfExtractorConfig = PdfExtractorConfig(),
        ): FontStyle {
            val plain = name?.replace(SUBSET_PREFIX, "")
            val boldName = plain != null &&
                (plain.contains(BOLD_NAME) || plain.contains(TEX_BOLD) || plain.contains(URW_BOLD))
            return FontStyle(plain, weight >= config.boldFontWeight || forceBold || boldName)
        }
    }
}
