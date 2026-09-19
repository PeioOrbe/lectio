package app.lectio.data.ingest.pdf.fixtures

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.pdf.PdfDocumentExtractor
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Escribe los fixtures de docs/05 §7 en `src/test/resources/fixtures/`: los PDF y, a partir del
 * texto fuente de `source/`, su `.expected.txt` (y el `.expected-notes.txt` de las notas).
 *
 * Son sintéticos a propósito: un PDF de un libro de verdad no se puede subir al repositorio por sus
 * derechos de autor. Se parecen a uno real en lo que importa a la ingesta: fuentes estándar Type 1
 * con WinAnsiEncoding, párrafos justificados con sangría, guiones de corte por sílabas,
 * encabezados alternos, números de página, llamadas voladas, dos columnas en retícula y páginas
 * escaneadas sin capa de texto. libro-encabezado-repetido tiene otra página que los demás (13 × 20
 * cm, cuerpo de 10 sobre 12,5, folio en la línea del encabezado): los limpiadores no pueden pasar
 * solo por haberse ajustado a la A5 de sus propios tests.
 *
 * Solo se ejecuta a petición, porque reescribe ficheros del repositorio:
 *
 * ```
 * ./gradlew :data:ingest-pdf:testDebugUnitTest --tests '*FixtureGenerator*' -Plectio.regenerateFixtures
 * ```
 *
 * o con `LECTIO_REGENERATE_FIXTURES=1` en el entorno y `--rerun`, porque Gradle no cuenta el
 * entorno entre las entradas de la tarea. Imprime la composición línea a línea, con el hueco entre
 * palabras, y no escribe nada si alguna línea queda demasiado floja, un corte forzado no cabe, un
 * fixture no tiene sus páginas o las notas no van numeradas por orden de aparición: entonces hay que
 * retocar el texto fuente.
 *
 * La salida es determinista (identificador del documento fijo, cifrado RC4 sin sal aleatoria,
 * imagen con semilla): regenerar sin cambiar el texto fuente no cambia ningún byte.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FixtureGenerator {
    @Test
    fun regenerate() {
        assumeTrue("solo con -Plectio.regenerateFixtures o LECTIO_REGENERATE_FIXTURES=1", requested())
        val dir = File(checkNotNull(System.getProperty(DIR_PROPERTY)) { "falta $DIR_PROPERTY" })
        val context: Context = ApplicationProvider.getApplicationContext()
        PdfDocumentExtractor.ensureResourceLoader(context)

        val problems = ArrayList<String>()
        val report = ArrayList<String>()
        val files = LinkedHashMap<String, ByteArray>()
        fun text(name: String) = FixtureSource.parse(File(dir, "source/$name.src.txt").readText())

        val book = text(Fixtures.BOOK)
        files += pdf(Fixtures.BOOK, problems, info = "Las horas lentas" to "Irene Salvatierra") { doc ->
            // Otra página que la de los tests de los limpiadores, y el folio en la línea del encabezado.
            val furniture = BookFurniture(
                firstFolio = 9,
                oddHead = "Las horas lentas",
                evenHead = "Irene Salvatierra",
                folioInHead = true,
                headFont = PDType1Font.TIMES_ITALIC,
            )
            BookLayout(BookGeometry.NOVEL, furniture, problems, report).render(doc, book)
        }
        val columns = text(Fixtures.TWO_COLUMNS)
        files += pdf(Fixtures.TWO_COLUMNS, problems, info = "Velocidad de lectura y comprensión en adultos" to null) {
            ColumnLayout(ColumnGeometry(), firstFolio = 57, problems, report).render(it, columns)
        }
        val hyphenated = text(Fixtures.HYPHENATED)
        files += pdf(Fixtures.HYPHENATED, problems) {
            BookLayout(BookGeometry(), BookFurniture(firstFolio = 42), problems, report).render(it, hyphenated)
        }
        val footnotes = text(Fixtures.FOOTNOTES)
        files += pdf(Fixtures.FOOTNOTES, problems) {
            BookLayout(BookGeometry(), BookFurniture(firstFolio = 117), problems, report).render(it, footnotes)
        }
        files += pdf(Fixtures.SCANNED, problems) { scanned(it) }
        val protected = text(Fixtures.PROTECTED)
        files += pdf(Fixtures.PROTECTED, problems, password = Fixtures.PASSWORD) {
            BookLayout(BookGeometry(), BookFurniture(firstFolio = null), problems, report).render(it, protected)
        }

        for ((name, blocks) in listOf(
            Fixtures.BOOK to book,
            Fixtures.TWO_COLUMNS to columns,
            Fixtures.HYPHENATED to hyphenated,
            Fixtures.FOOTNOTES to footnotes,
            Fixtures.PROTECTED to protected,
        )) {
            files["$name.expected.txt"] = FixtureSource.expectedBody(blocks).toByteArray()
            if (blocks.any { it is FixtureSource.Block.Note }) {
                files["$name.expected-notes.txt"] = FixtureSource.expectedNotes(blocks).toByteArray()
            }
        }
        files["${Fixtures.SCANNED}.expected.txt"] = ByteArray(0)

        // La composición línea a línea, con el hueco entre palabras: sirve para retocar el texto fuente.
        println(report.joinToString("\n"))
        check(problems.isEmpty()) { "los fixtures no se han escrito:\n" + problems.joinToString("\n") }
        files.forEach { (file, bytes) -> File(dir, file).writeBytes(bytes) }
    }

    private fun pdf(
        name: String,
        problems: MutableList<String>,
        info: Pair<String, String?>? = null,
        password: String? = null,
        render: (PDDocument) -> Unit,
    ): Pair<String, ByteArray> = PDDocument().use { doc ->
        render(doc)
        val pages = doc.numberOfPages
        if (pages != Fixtures.PAGES[name]) problems += "$name: $pages páginas en lugar de ${Fixtures.PAGES[name]}"
        info?.let { (title, author) ->
            doc.documentInformation = PDDocumentInformation().apply {
                this.title = title
                this.author = author
            }
        }
        // Un identificador fijo en lugar del que PdfBox deriva de la hora: la misma salida en cada ejecución.
        val id = COSString(MessageDigest.getInstance("MD5").digest(name.toByteArray()))
        doc.document.trailer.setItem(
            COSName.ID,
            COSArray().apply {
                add(id)
                add(id)
            },
        )
        password?.let {
            val policy = StandardProtectionPolicy("$it-propietario", it, AccessPermission())
            policy.encryptionKeyLength = 128
            policy.isPreferAES = false
            doc.protect(policy)
        }
        val out = ByteArrayOutputStream()
        doc.save(out)
        "$name.pdf" to out.toByteArray()
    }

    /**
     * Cuatro páginas escaneadas: una imagen en escala de grises por página, con renglones de
     * manchas oscuras donde irían las palabras, y ni un solo carácter de texto.
     */
    private fun scanned(doc: PDDocument) {
        val geometry = BookGeometry()
        val random = Random(SCAN_SEED)
        repeat(Fixtures.PAGES.getValue(Fixtures.SCANNED)) {
            val page = PDPage(PDRectangle(geometry.pageWidth, geometry.pageHeight))
            doc.addPage(page)
            val width = (geometry.pageWidth * SCAN_SCALE).toInt()
            val height = (geometry.pageHeight * SCAN_SCALE).toInt()
            val pixels = scanPixels(width, height, geometry, random)
            val deflated = ByteArrayOutputStream().also { out ->
                DeflaterOutputStream(out, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(pixels) }
            }.toByteArray()
            val image = PDImageXObject(
                doc,
                ByteArrayInputStream(deflated),
                COSName.FLATE_DECODE,
                width,
                height,
                8,
                PDDeviceGray.INSTANCE,
            )
            PDPageContentStream(doc, page).use { it.drawImage(image, 0f, 0f, geometry.pageWidth, geometry.pageHeight) }
        }
    }

    private fun scanPixels(
        width: Int,
        height: Int,
        geometry: BookGeometry,
        random: Random,
    ): ByteArray {
        val pixels = ByteArray(width * height) { PAPER }
        fun ink(
            x0: Int,
            y0: Int,
            w: Int,
            h: Int,
        ) {
            for (y in y0 until (y0 + h).coerceAtMost(height)) {
                for (x in x0 until (x0 + w).coerceAtMost(width)) pixels[y * width + x] = INK
            }
        }
        val scale = SCAN_SCALE
        var baseline = geometry.firstBaseline
        while (baseline <= geometry.lastBaseline) {
            var x = geometry.left + if (random.nextInt(6) == 0) geometry.indent else 0f
            val end = geometry.left + geometry.measure - if (random.nextInt(7) == 0) random.nextInt(200) else 0
            while (x < end - 10f) {
                val word = (8 + random.nextInt(45)).toFloat().coerceAtMost(end - x)
                ink(
                    (x * scale).toInt(),
                    ((baseline - 7f) * scale).toInt(),
                    (word * scale).toInt(),
                    (7f * scale).toInt(),
                )
                x += word + 3f + random.nextInt(3)
            }
            baseline += geometry.leading
        }
        val folio = (geometry.pageWidth / 2f - 5f) * scale
        ink(folio.toInt(), ((geometry.folioBaseline - 7f) * scale).toInt(), (10f * scale).toInt(), (7f * scale).toInt())
        return pixels
    }

    private fun requested(): Boolean = System.getProperty(REGENERATE_PROPERTY) == "true" ||
        System.getenv(REGENERATE_ENV)?.lowercase() in setOf("1", "true", "yes")

    private companion object {
        const val DIR_PROPERTY = "lectio.fixturesDir"
        const val REGENERATE_PROPERTY = "lectio.regenerateFixtures"
        const val REGENERATE_ENV = "LECTIO_REGENERATE_FIXTURES"
        const val SCAN_SEED = 20260919L

        /** Píxeles por punto: 1,5 son 108 ppp, lo justo para que parezca un escaneo sin pesar mucho. */
        const val SCAN_SCALE = 1.5f
        const val PAPER: Byte = -8 // 248: papel casi blanco
        const val INK: Byte = 40
    }
}
