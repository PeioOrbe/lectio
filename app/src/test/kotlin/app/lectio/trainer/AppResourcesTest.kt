package app.lectio.trainer

import app.lectio.core.model.ReaderTheme
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeEmpty
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/**
 * **El idioma por app y el icono del lanzador**, leídos de los ficheros del módulo, sin compilar recursos.
 *
 *  - **Idiomas** (docs/07 §10, cadenas en ES y EN desde el primer día): el manifiesto apunta a
 *    `locales_config.xml`, y ese fichero declara **exactamente** el español, que es el idioma por defecto
 *    del proyecto, más un idioma por cada carpeta `values-xx` de `:core:i18n`. Si alguien añade un idioma
 *    a las cadenas y no lo declara, Android 13+ no lo ofrece en el selector por app, y esto falla; si se
 *    declara uno sin cadenas, el selector ofrece un idioma que sale en español, y también falla.
 *  - **Icono**: el manifiesto declara `icon` y `roundIcon`, los dos son `adaptive-icon` con fondo, primer
 *    plano y monocromo, y lo que nombran existe. El fondo es el del tema oscuro del lector y el primer plano
 *    usa su texto y su ancla (docs/07 §1.1): las copias de los colores no se separan de la paleta de
 *    [ReaderTheme]. El monocromo es la misma silueta que el primer plano, en blanco.
 *
 * **Lo que no cubre**: que el glifo quede dentro de la zona segura de 66 dp (lo dice el comentario del
 * propio vector) ni cómo se ve el icono en un lanzador concreto.
 */
class AppResourcesTest {

    @Test
    fun elManifiestoDeclaraLosIdiomasYElIcono() {
        val application = parse(file(MANIFEST)).childElements().single { it.tagName == "application" }
        withClue("<application> tiene que apuntar a los idiomas y a los dos iconos") {
            application.android("localeConfig") shouldBe "@xml/locales_config"
            application.android("icon") shouldBe "@mipmap/ic_launcher"
            application.android("roundIcon") shouldBe "@mipmap/ic_launcher_round"
        }
    }

    @Test
    fun losIdiomasDeclaradosSonElEspanolMasLosDeLasCadenas() {
        val strings = File(root(), I18N_RES).listFiles().orEmpty().filter { it.isDirectory }.map { it.name }
        withClue("se leyeron las carpetas de :core:i18n: si no, la guarda pasaría en vacío") {
            strings shouldContain "values"
        }
        val expected = setOf(DEFAULT_LANGUAGE) + languagesOf(strings)
        withClue("docs/07 §10 promete el inglés desde el primer día") { expected shouldContain "en" }

        val declared = parse(file(LOCALES_CONFIG)).childElements()
            .filter { it.tagName == "locale" }
            .map { it.android("name") }
        withClue("un idioma declarado dos veces") { declared.distinct().size shouldBe declared.size }
        withClue("locales_config.xml frente a values y los values-xx de :core:i18n (docs/07 §10)") {
            declared.toSet() shouldBe expected
        }
    }

    /** La traducción de carpetas a idiomas no confunde otros cualificadores con un idioma. */
    @Test
    fun soloLosCualificadoresDeIdiomaCuentanComoIdioma() {
        val dirs = listOf("values", "values-en", "values-night", "values-v26", "values-pt-rBR", "values-land")
        languagesOf(dirs) shouldBe setOf("en", "pt-BR")
    }

    @Test
    fun losDosIconosSonAdaptativosConFondoPrimerPlanoYMonocromo() {
        listOf(ICON, ROUND_ICON).forEach { name ->
            val icon = parse(file(name))
            withClue("$name tiene que ser un adaptive-icon") { icon.tagName shouldBe "adaptive-icon" }
            val layers = icon.childElements().associateBy({ it.tagName }, { it.android("drawable") })
            withClue("$name: las tres capas, y ninguna más") {
                layers.keys shouldBe setOf("background", "foreground", "monochrome")
            }
            layers["background"] shouldBe "@color/ic_launcher_background"
            layers["foreground"] shouldBe "@drawable/ic_launcher_foreground"
            layers["monochrome"] shouldBe "@drawable/ic_launcher_monochrome"
        }
        withClue("lo que nombran las capas existe") {
            file(FOREGROUND).isFile shouldBe true
            file(MONOCHROME).isFile shouldBe true
        }
    }

    @Test
    fun elFondoDelIconoEsElDelTemaOscuroDelLector() {
        val color = parse(file(BACKGROUND)).childElements()
            .single { it.tagName == "color" && it.getAttribute("name") == "ic_launcher_background" }
        withClue("ic_launcher_background frente a ReaderTheme.DARK.backgroundArgb (docs/07 §1.1)") {
            argbOf(color.textContent) shouldBe ReaderTheme.DARK.backgroundArgb
        }
    }

    @Test
    fun elPrimerPlanoUsaElTextoYElAnclaDelTemaOscuro() {
        val fills = paths(FOREGROUND).map { argbOf(it.first) }
        withClue("la barra en el color del texto y la marca en el del ancla (docs/07 §1.1)") {
            fills shouldBe listOf(ReaderTheme.DARK.textArgb, ReaderTheme.DARK.anchorArgb)
        }
    }

    @Test
    fun elMonocromoEsLaMismaSiluetaEnBlanco() {
        val foreground = paths(FOREGROUND)
        val monochrome = paths(MONOCHROME)
        withClue("se leyeron los trazados del primer plano") { foreground.shouldNotBeEmpty() }
        withClue("los mismos trazados, en el mismo orden") {
            monochrome.map { it.second } shouldBe foreground.map { it.second }
        }
        withClue("el monocromo, en blanco opaco") {
            monochrome.map { argbOf(it.first) }.toSet() shouldBe setOf(OPAQUE_WHITE)
        }
    }

    /** Los trazados de un vector: su color de relleno y su `pathData`, en orden. */
    private fun paths(name: String): List<Pair<String, String>> =
        parse(file(name)).childElements().filter { it.tagName == "path" }.map { path ->
            val data = path.android("pathData")
            data.shouldNotBeEmpty()
            path.android("fillColor") to data
        }

    /** `#AARRGGBB` o `#RRGGBB` (opaco) a un entero ARGB, como `ReaderTheme`. */
    private fun argbOf(hex: String): Int {
        val digits = hex.trim().removePrefix("#")
        val full = when (digits.length) {
            ARGB_DIGITS -> digits
            RGB_DIGITS -> "FF$digits"
            else -> error("color sin entender: $hex")
        }
        return full.toLong(HEX).toInt()
    }

    private fun Element.android(attribute: String): String = getAttributeNS(ANDROID_NS, attribute)

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    private fun parse(file: File): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)
        .documentElement

    private fun file(path: String): File {
        val file = File(root(), path)
        withClue("$file no existe: la guarda no puede pasar en vacío") { file.isFile shouldBe true }
        return file
    }

    private fun root(): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        return dir
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        const val MANIFEST = "app/src/main/AndroidManifest.xml"
        const val LOCALES_CONFIG = "app/src/main/res/xml/locales_config.xml"
        const val ICON = "app/src/main/res/mipmap-anydpi/ic_launcher.xml"
        const val ROUND_ICON = "app/src/main/res/mipmap-anydpi/ic_launcher_round.xml"
        const val FOREGROUND = "app/src/main/res/drawable/ic_launcher_foreground.xml"
        const val MONOCHROME = "app/src/main/res/drawable/ic_launcher_monochrome.xml"
        const val BACKGROUND = "app/src/main/res/values/ic_launcher_background.xml"
        const val I18N_RES = "core/i18n/src/main/res"

        /** El idioma de `values` a secas en todo el proyecto (las cadenas de `:core:i18n` lo dicen). */
        const val DEFAULT_LANGUAGE = "es"

        const val ARGB_DIGITS = 8
        const val RGB_DIGITS = 6
        const val HEX = 16
        const val OPAQUE_WHITE = -1

        /** `values-en` o `values-pt-rBR`: un idioma de dos o tres letras y, si acaso, su región. */
        val LANGUAGE_DIR = Regex("""values-([a-z]{2,3})(?:-r([A-Z]{2}))?""")

        /** Los idiomas de unas carpetas de recursos, en la forma de `locale-config` (`pt-BR`, no `pt-rBR`). */
        fun languagesOf(dirs: List<String>): Set<String> = dirs.mapNotNull { dir ->
            LANGUAGE_DIR.matchEntire(dir)?.let { match ->
                val (language, region) = match.destructured
                if (region.isEmpty()) language else "$language-$region"
            }
        }.toSet()
    }
}
