package app.lectio.data.export

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * El paquete de investigación (docs/03 §5).
 *
 * Lo que se vigila: que el diccionario esté y se vea primero, que el `schema.json` describa los
 * ficheros **de verdad** y no una lista escrita aparte, y que dos exportaciones de los mismos datos
 * den el mismo fichero.
 */
class ResearchBundleTest : StringSpec({

    val context = ExportContext(
        exportedAt = "2026-09-24T18:00:00Z",
        exportedAtMillis = 1_790_000_000_000L,
        lectioSchemaVersion = 8,
        timingSchemaVersion = 1,
        appVersionCode = 42,
        strengthSchemaVersion = 1,
    )

    /** Lee el `.zip` de vuelta: nombre → contenido, en el orden en que están dentro. */
    fun read(bytes: ByteArray): List<Pair<String, String>> = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }
            .map { it.name to zip.readBytes().toString(Charsets.UTF_8) }
            .toList()
    }

    fun pack(data: ExportData = ExportData()): ByteArray = ByteArrayOutputStream().also { out ->
        ResearchBundle.write(out, ResearchBundleWriter.entries(data, context), context.exportedAtMillis)
    }.toByteArray()

    "el diccionario va el primero, antes que cualquier CSV" {
        // Un README que aparece entre questions.csv y sessions.csv se lee sin leerlo, y es lo único
        // que dice qué significa cada columna (docs/03 §5).
        val names = read(pack()).map { it.first }

        names.first() shouldBe ResearchBundle.README
        names[1] shouldBe ResearchBundle.SCHEMA
        withClue("y los datos detrás, en orden alfabético") {
            names.drop(2) shouldBe names.drop(2).sorted()
        }
    }

    "el schema.json describe las columnas que los ficheros traen de verdad" {
        // Es LA prueba de este fichero: un esquema escrito a mano se desincroniza a la primera
        // columna nueva, y quien lo lea buscará en el CSV una columna que no está.
        val files = read(pack()).toMap()
        val schema = Json.parseToJsonElement(files.getValue(ResearchBundle.SCHEMA))
            .jsonObject.getValue("tables").jsonObject

        withClue("todas las tablas del paquete están en el esquema, y ninguna de más") {
            schema.keys.sorted() shouldBe files.keys.filter { it.endsWith(".csv") }.sorted()
        }
        schema.forEach { (file, columns) ->
            val declaradas = columns.jsonArray.map { it.jsonPrimitive.content }
            val realesEnElFichero = files.getValue(file).lineSequence().first().split(",")
            withClue("las columnas de $file") {
                declaradas shouldContainExactly realesEnElFichero
            }
        }
    }

    "el schema.json declara el bloque cfg_* al final de sessions.csv y de steps.csv" {
        // El esquema es lo que lee quien escribe el análisis antes de abrir ningún CSV: si el bloque
        // de la configuración congelada no sale ahí, las columnas están y nadie las busca. Y va al
        // final en los dos, porque el orden es contrato y se lee por posición.
        val files = read(pack()).toMap()
        val schema = Json.parseToJsonElement(files.getValue(ResearchBundle.SCHEMA))
            .jsonObject.getValue("tables").jsonObject

        listOf("sessions.csv", "steps.csv").forEach { fichero ->
            withClue(fichero) {
                val declaradas = schema.getValue(fichero).jsonArray.map { it.jsonPrimitive.content }
                declaradas.takeLast(ConfigCsv.HEADER.size) shouldContainExactly ConfigCsv.HEADER
            }
        }
    }

    "una tabla vacía viaja con su cabecera y sin filas, que no es lo mismo que no viajar" {
        // Un fichero ausente se lee como «esta versión no exportaba eso»; uno con cabecera y cero
        // filas, como «no hubo ninguno». Con el corpus recién instalado, lo segundo es la verdad.
        val files = read(pack()).toMap()

        files.getValue("drills.csv") shouldBe DrillCsv.HEADER.joinToString(",") + "\n"
        withClue("y los tres de la fase 8 ya viajan: la v10 los trajo y la capa C los escribe") {
            files.getValue("experiments.csv") shouldBe ExperimentCsv.HEADER.joinToString(",") + "\n"
            files.getValue("slots.csv") shouldBe SlotCsv.HEADER.joinToString(",") + "\n"
            files.getValue("transfers.csv") shouldBe TransferCsv.HEADER.joinToString(",") + "\n"
            files.getValue(ResearchBundle.README) shouldContain "experiments.csv"
        }
    }

    "el cuestionario del libro viaja con su cabecera y sin filas cuando no hay ninguno" {
        // Las dos de la v11. Con la función del modelo apagada, que es como se instala, es la verdad:
        // no se ha hecho ningún cuestionario, y eso tiene que distinguirse de «esta versión no lo exportaba».
        val files = read(pack()).toMap()

        files.getValue("book_quizzes.csv") shouldBe BookQuizCsv.HEADER.joinToString(",") + "\n"
        files.getValue("book_quiz_items.csv") shouldBe BookQuizItemCsv.HEADER.joinToString(",") + "\n"
        withClue("y el schema.json los describe con esas mismas cabeceras, porque sale de ellas") {
            val schema = Json.parseToJsonElement(files.getValue(ResearchBundle.SCHEMA))
                .jsonObject.getValue("tables").jsonObject
            schema.getValue("book_quizzes.csv").jsonArray.map { it.jsonPrimitive.content } shouldContainExactly
                BookQuizCsv.HEADER
            schema.getValue("book_quiz_items.csv").jsonArray.map { it.jsonPrimitive.content } shouldContainExactly
                BookQuizItemCsv.HEADER
        }
        withClue("y el diccionario los nombra") {
            files.getValue(ResearchBundle.README) shouldContain "book_quiz_items.csv"
        }
    }

    "con un cuestionario, sus dos ficheros traen sus filas, y la cola del modelo no viaja" {
        // `text_summary` va solo al volcado: no es una medida sino la salida de un modelo y el estado de
        // una cola (docs/03 §5). Aunque ExportData la traiga, el paquete no tiene dónde ponerla.
        val datos = ExportData(
            bookQuizzes = listOf(FullExport.bookQuiz()),
            bookQuizItems = listOf(FullExport.answeredItem(), FullExport.blankItem()),
            summaries = listOf(FullExport.doneSummary()),
        )

        val files = read(pack(datos)).toMap()

        files.getValue("book_quizzes.csv").trimEnd('\n').lines().size shouldBe 2
        files.getValue("book_quiz_items.csv").trimEnd('\n').lines().size shouldBe 3
        withClue("ningún fichero de resúmenes, y el texto del resumen en ninguno") {
            files.keys.none { "summar" in it } shouldBe true
            files.values.none { "Las mareas suben y bajan" in it } shouldBe true
        }
    }

    "las marcas del lector viajan con su cabecera y sin filas cuando no hay ninguna" {
        // Las dos de la v12 (fase 11). Sin haber leído nada en páginas es la verdad, y tiene que distinguirse
        // de «esta versión no las exportaba».
        val files = read(pack()).toMap()

        files.getValue("bookmarks.csv") shouldBe BookmarkCsv.HEADER.joinToString(",") + "\n"
        files.getValue("highlights.csv") shouldBe HighlightCsv.HEADER.joinToString(",") + "\n"
        withClue("y el diccionario las nombra y dice que no son una medida") {
            files.getValue(ResearchBundle.README) shouldContain "bookmarks.csv"
            files.getValue(ResearchBundle.README) shouldContain "highlights.csv"
            files.getValue(ResearchBundle.README) shouldContain "Marcadores y subrayados (no son una medida)"
        }
    }

    "con marcas, sus dos ficheros traen sus filas, y el esquema declara las columnas nuevas al final" {
        val datos = ExportData(
            bookmarks = listOf(FullExport.bookmark()),
            highlights = listOf(FullExport.highlight(), FullExport.highlight().copy(id = "h2", note = null)),
        )

        val files = read(pack(datos)).toMap()

        files.getValue("bookmarks.csv").lines().first() shouldBe BookmarkCsv.HEADER.joinToString(",")
        files.getValue("bookmarks.csv").trimEnd('\n').lines().size shouldBe 2
        withClue("la cita del subrayado lleva un salto de línea y va entera, entre comillas, en su celda") {
            files.getValue("highlights.csv") shouldContain "\"La Luna tira del agua,\ndos veces al día.\""
        }
        withClue("las columnas nuevas de las sondas y del cuestionario están en el esquema, al final") {
            val schema = Json.parseToJsonElement(files.getValue(ResearchBundle.SCHEMA))
                .jsonObject.getValue("tables").jsonObject
            schema.getValue("probes.csv").jsonArray.map { it.jsonPrimitive.content }.last() shouldBe "reread_in_pages"
            schema.getValue("book_quizzes.csv").jsonArray.map { it.jsonPrimitive.content }.takeLast(2) shouldBe
                listOf("scope", "chapter_segment_id")
        }
    }

    "dos exportaciones de los mismos datos dan el mismo fichero byte a byte" {
        // Sin esto no se puede comprobar que un paquete no se ha tocado comparando su huella: la
        // marca de tiempo de cada entrada sería la del reloj al escribir.
        pack().toList() shouldBe pack().toList()
    }

    "sin diccionario no se escribe el paquete" {
        val error = shouldThrow<IllegalArgumentException> {
            ResearchBundle.write(ByteArrayOutputStream(), listOf(BundleEntry("sessions.csv", "id\n")), 0L)
        }

        error.message.orEmpty() shouldContain ResearchBundle.README
    }

    "dos ficheros con el mismo nombre tampoco: uno taparía al otro sin avisar" {
        shouldThrow<IllegalArgumentException> {
            ResearchBundle.write(
                ByteArrayOutputStream(),
                listOf(
                    BundleEntry(ResearchBundle.README, "#"),
                    BundleEntry("sessions.csv", "id\n"),
                    BundleEntry("sessions.csv", "otro\n"),
                ),
                0L,
            )
        }
    }

    "el flujo de quien llama no se cierra: puede que esté escribiendo en otra cosa" {
        var cerrado = false
        val out = object : ByteArrayOutputStream() {
            override fun close() {
                cerrado = true
                super.close()
            }
        }

        ResearchBundle.write(out, ResearchBundleWriter.entries(ExportData(), context), 0L)

        cerrado shouldBe false
        withClue("y aun así el .zip está entero: `finish` lo cierra sin cerrar el flujo") {
            read(out.toByteArray()).map { it.first }.first() shouldBe ResearchBundle.README
        }
    }
})
