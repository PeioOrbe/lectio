package app.lectio.core.designsystem.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import app.lectio.core.designsystem.R
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.nio.ByteBuffer

/**
 * Literata en el lector cómodo (fase 11, G590), en sus dos mitades: la familia de Compose y los ficheros
 * que empaqueta el APK.
 *
 * La familia se mira entrada a entrada: que cada estilo salga de **su** fichero —con la cursiva de la
 * redonda, Compose no inclinaría nada y el libro perdería sus cursivas sin un error— y que el eje `wght`
 * lleve el peso que la entrada dice tener.
 *
 * Los ficheros se leen del disco como binario, sin Android: lo que este módulo prueba en JVM no carga
 * recursos (no tiene Robolectric), así que en vez de cargar la fuente se comprueba lo que la carga daría
 * por bueno o no. Que el peso variable cubra los cuatro pesos de la familia —fuera de 400–700 la fuente
 * se quedaría en el extremo sin avisar—, que el tamaño óptico ya no sea un eje —G590 lo fija en 12—, que
 * la cursiva lo diga en su tabla `OS/2`, y los tamaños que citan G590 y `THIRD_PARTY.md`: si alguien
 * rehace los ficheros con `scripts/fuentes/literata.py` y cambian, cambian también esos dos sitios.
 */
class LiterataFontFamilyTest : StringSpec({

    "Literata trae redonda y cursiva en los cuatro pesos, y cada estilo sale de su fichero" {
        val fonts = resourceFonts(LiterataFontFamily)
        fonts.map { it.style to it.weight } shouldContainExactlyInAnyOrder
            listOf(FontStyle.Normal, FontStyle.Italic).flatMap { style -> WEIGHTS.map { style to it } }
        fonts.forEach { font ->
            withClue("${font.style} ${font.weight}") {
                font.resId shouldBe if (font.style == FontStyle.Italic) R.font.literata_italic else R.font.literata
                font.wghtAxis() shouldBe font.weight.weight.toFloat()
            }
        }
    }

    "Atkinson sigue igual tras darle estilo al ayudante: solo redonda, de su fichero, en sus pesos" {
        // la cursiva de un texto en Atkinson sale sintética (G590) porque aquí no hay ninguna entrada en cursiva
        val next = resourceFonts(LectioFontFamily)
        next.map { it.weight } shouldContainExactlyInAnyOrder WEIGHTS
        next.forEach { font ->
            font.style shouldBe FontStyle.Normal
            font.resId shouldBe R.font.atkinson_hyperlegible_next
            font.wghtAxis() shouldBe font.weight.weight.toFloat()
        }
        val mono = resourceFonts(LectioMonospaceFamily)
        mono.map { it.weight } shouldContainExactlyInAnyOrder listOf(FontWeight.Normal, FontWeight.Medium)
        mono.forEach { it.style shouldBe FontStyle.Normal }
    }

    "los dos ficheros: peso de 400 a 700, sin tamaño óptico, la cursiva marcada y los tamaños de G590" {
        listOf(
            FontFile("literata.ttf", bytes = 122_624, italic = false),
            FontFile("literata_italic.ttf", bytes = 119_888, italic = true),
        ).forEach { expected ->
            val file = repoFile("$FONT_DIR/${expected.name}")
            withClue(file) {
                file.length() shouldBe expected.bytes.toLong()
                val font = TrueType(file.readBytes())
                val axes = font.axes()
                axes shouldBe listOf(Axis("wght", min = 400f, max = 700f))
                font.isItalic() shouldBe expected.italic
                // y cada peso que pide la familia cae dentro del eje del fichero
                resourceFonts(LiterataFontFamily).forEach { entry ->
                    (entry.weight.weight.toFloat() in axes.single().min..axes.single().max) shouldBe true
                }
            }
        }
    }

    "la licencia viaja con el APK y no reserva el nombre" {
        val license = repoFile("core/designsystem/src/main/assets/licenses/Literata-OFL.txt").readText()
        val copyright = license.lineSequence().first()
        copyright shouldContain "The Literata Project Authors"
        // con un nombre reservado, la versión recortada no podría llamarse Literata (OFL 1.1, condición 3)
        copyright shouldNotContain "Reserved Font Name"
        license shouldContain "SIL Open Font License, Version 1.1"
    }
})

private val WEIGHTS = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

private const val FONT_DIR = "core/designsystem/src/main/res/font"

private fun resourceFonts(family: FontFamily): List<ResourceFont> =
    (family as FontListFontFamily).fonts.map { it as ResourceFont }

/** El valor del eje `wght` de la entrada, que tiene que ser el único que fija. */
private fun ResourceFont.wghtAxis(): Float {
    val setting = variationSettings.settings.single()
    setting.axisName shouldBe "wght"
    return setting.toVariationValue(null)
}

private data class FontFile(
    val name: String,
    val bytes: Int,
    val italic: Boolean,
)

private data class Axis(
    val tag: String,
    val min: Float,
    val max: Float,
)

/**
 * Lo justo de un fichero TrueType para estas comprobaciones: el directorio de tablas, los ejes de `fvar` y
 * el bit de cursiva de `OS/2` (`fsSelection`, bit 0). Todo es big-endian, que es el orden por defecto de
 * [ByteBuffer].
 */
private class TrueType(bytes: ByteArray) {
    private val buffer = ByteBuffer.wrap(bytes)

    /** Cada tabla por su etiqueta, con su offset en el fichero. */
    private val tables: Map<String, Int> = (0 until buffer.getShort(NUM_TABLES).toInt()).associate { i ->
        val record = TABLE_RECORDS + i * TABLE_RECORD_SIZE
        tag(record) to buffer.getInt(record + TABLE_OFFSET)
    }

    fun axes(): List<Axis> {
        val fvar = tables.getValue("fvar")
        val first = fvar + buffer.getShort(fvar + FVAR_AXES_OFFSET).toInt()
        val count = buffer.getShort(fvar + FVAR_AXIS_COUNT).toInt()
        val size = buffer.getShort(fvar + FVAR_AXIS_SIZE).toInt()
        return (0 until count).map { i ->
            val axis = first + i * size
            Axis(tag(axis), min = fixed(axis + AXIS_MIN), max = fixed(axis + AXIS_MAX))
        }
    }

    fun isItalic(): Boolean = (buffer.getShort(tables.getValue("OS/2") + OS2_FS_SELECTION).toInt() and 1) == 1

    private fun tag(at: Int): String = String(ByteArray(TAG_SIZE) { buffer.get(at + it) }, Charsets.US_ASCII)

    /** Un número `Fixed` de 16.16 bits. */
    private fun fixed(at: Int): Float = buffer.getInt(at) / FIXED_ONE

    private companion object {
        const val NUM_TABLES = 4
        const val TABLE_RECORDS = 12
        const val TABLE_RECORD_SIZE = 16
        const val TABLE_OFFSET = 8
        const val TAG_SIZE = 4
        const val FVAR_AXES_OFFSET = 4
        const val FVAR_AXIS_COUNT = 8
        const val FVAR_AXIS_SIZE = 10
        const val AXIS_MIN = 4
        const val AXIS_MAX = 12
        const val OS2_FS_SELECTION = 62
        const val FIXED_ONE = 65_536f
    }
}

/** Un fichero del repositorio por su ruta desde la raíz, la carpeta de `settings.gradle.kts`. */
private fun repoFile(path: String): File {
    var dir = File("").absoluteFile
    while (!File(dir, "settings.gradle.kts").isFile) {
        dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
    }
    return File(dir, path).also { file -> withClue("$file no existe") { file.isFile shouldBe true } }
}
