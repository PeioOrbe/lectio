package app.lectio.data.export

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.TextSource
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Leer un `lectio-full.json` (docs/03 §5): el otro sentido del volcado.
 *
 * Lo que se vigila es **que un fichero que no se entiende se rechace diciendo por qué**, en vez de
 * restaurarse a medias. Restaurar mal una copia de seguridad es peor que no restaurarla: los campos
 * que no encajaran se quedarían a su valor por defecto, y un valor por defecto en una medida es
 * indistinguible de una medida.
 */
class FullJsonReaderTest : StringSpec({

    val context = ExportContext(
        exportedAt = "2026-09-24T18:00:00Z",
        exportedAtMillis = 1_790_000_000_000L,
        lectioSchemaVersion = 8,
        timingSchemaVersion = 1,
        appVersionCode = 42,
        strengthSchemaVersion = 1,
    )

    val sonda = RetentionProbeRecord(
        id = "p1",
        originSessionId = "s1",
        originBlockId = null,
        scheduledFor = Instant.parse("2026-09-25T18:00:00.123456789Z"),
        completedAt = null,
        delayBucket = DelayBucket.HOURS_24,
        score = 0.8333333333333334,
        questionSetId = "qs1",
        notifiedAt = null,
    )

    "lo que se escribe se vuelve a leer igual, con sus decimales y sus nanosegundos" {
        // Es la propiedad de la que depende todo lo demás: si el viaje de ida y vuelta pierde algo,
        // la copia de seguridad no sirve para lo único que existe.
        val fichero = FullJson.dump(ExportData(probes = listOf(sonda)), context)

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.probes shouldBe listOf(sonda)
        withClue("y las cabeceras del fichero") {
            leido.backup.lectioSchemaVersion shouldBe 8
            leido.backup.timingSchemaVersion shouldBe 1
            leido.backup.appVersionCode shouldBe 42
            leido.backup.exportedAt shouldBe "2026-09-24T18:00:00Z"
        }
    }

    "un volcado de otra versión del esquema se RECHAZA, no se intenta" {
        // Las columnas cambian entre versiones: leer un volcado de la v7 con el código de la v8
        // dejaría campos a su valor por defecto sin avisar. Migrar un fichero de copia es un trabajo
        // aparte, y hasta que exista es más honesto no restaurar que restaurar mal.
        val fichero = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 7))

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal shouldBe BackupRefusal.WrongSchema(fileVersion = 7, appVersion = 8)
    }

    "y lo que no es un volcado de Lectio se dice aparte" {
        // «No se pudo restaurar» a secas deja sin saber si el fichero está roto, si es de otra app o
        // si es tuyo pero de una versión que esta no entiende. Son tres arreglos distintos.
        listOf("", "no soy json", "{}", """{"tables": {}}""").forEach { basura ->
            withClue("con «${basura.take(20)}»") {
                val leido = FullJsonReader.parse(basura, expectedLectioSchema = 8, expectedStrengthSchema = 1)
                leido shouldBe BackupParse.Failed(BackupRefusal.NotABackup)
            }
        }
    }

    "una tabla que no encaja falla diciendo cuál, y no se lee a medias" {
        val roto = """
            |{
            |  "exportedAt": "2026-09-24T18:00:00Z",
            |  "appVersionCode": 42,
            |  "lectioSchemaVersion": 8,
            |  "timingSchemaVersion": 1,
            |  "tables": { "probes": [ { "id": "p1" } ] }
            |}
        """.trimMargin()

        val leido = FullJsonReader.parse(roto, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "probes"
    }

    "una tabla que no está se lee vacía: es un volcado de una versión que aún no la tenía" {
        // Distinto de la anterior a propósito: que falte una tabla entera es lo que pasa con un
        // fichero viejo, y que una fila no encaje es que el fichero está roto.
        val sinTablas = """
            |{
            |  "exportedAt": "2026-09-24T18:00:00Z",
            |  "appVersionCode": 42,
            |  "lectioSchemaVersion": 8,
            |  "timingSchemaVersion": 1,
            |  "tables": { "sessions": [] }
            |}
        """.trimMargin()

        val leido = FullJsonReader.parse(sinTablas, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.probes.shouldBeEmpty()
        leido.backup.data.texts.shouldBeEmpty()
        withClue("y las marcas de cambio de dispositivo también: es «no se registró ninguna», no «no hubo»") {
            // La tabla nació con la v9 y hubo volcados sin ella. Leerla vacía dice lo mismo que dice la
            // tabla vacía en la base, y ninguna de las dos autoriza a concluir que la serie es continua
            // (docs/00 P1; KDoc de `DeviceDiscontinuityEntity`).
            leido.backup.data.discontinuities.shouldBeEmpty()
        }
        withClue("y las tres de la v10, que aquí NO es el hueco de una versión anterior") {
            // Un volcado de antes de la v10 **no se llega a leer**: su `lectioSchemaVersion` no es el
            // de esta app y sale por `WrongSchema`. O sea que para estas tres no hay «versión que aún
            // no la tenía», y lo que este caso prueba es que un fichero recortado a mano no reviente
            // la lectura entera. Leerlas vacías es lo mismo que dicen las tablas vacías en la base:
            // «no se ha preregistrado ningún experimento», no «no se ha experimentado».
            leido.backup.data.experiments.shouldBeEmpty()
            leido.backup.data.experimentSlots.shouldBeEmpty()
            leido.backup.data.transfers.shouldBeEmpty()
        }
        withClue("y las tres de la v11 también, con su lista vacía y no con un error") {
            // Un volcado de la v10 no las trae y no pasa por aquí: lo sube la subida explícita, que las
            // vacía a propósito (ver el test de la v10). Este es el fichero recortado a mano.
            leido.backup.data.summaries.shouldBeEmpty()
            leido.backup.data.bookQuizzes.shouldBeEmpty()
            leido.backup.data.bookQuizItems.shouldBeEmpty()
        }
    }

    "la cola del modelo va y vuelve igual, y sus nulos siguen siendo nulos" {
        // Una fila PENDING no tiene resumen, ni modelo, ni fecha de fin: «todavía no ha terminado». Un
        // `""` o un instante por defecto por el camino diría «hubo uno vacío», y la cola, al restaurarse,
        // daría por hecha una fila que no lo está.
        val pendiente = FullExport.pendingSummary()
        val hecha = FullExport.doneSummary()
        val fichero = FullJson.dump(ExportData(summaries = listOf(pendiente, hecha)), context)

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.summaries shouldBe listOf(pendiente, hecha)
        withClue("los cuatro nulos de la pendiente, uno a uno") {
            val vuelta = leido.backup.data.summaries.first()
            vuelta.summary shouldBe null
            vuelta.model shouldBe null
            vuelta.promptVersion shouldBe null
            vuelta.completedAt shouldBe null
        }
    }

    "un volcado de la v11 con el cuestionario del libro se lee entero" {
        // Las dos tablas, con los tres estados de una respuesta que no son un cero: respondida, en blanco
        // y —en otro cuestionario— sin corregir.
        val sinEntregar = FullExport.bookQuiz().copy(id = "bq2", completedAt = null)
        val sinCorregir = FullExport.answeredItem().copy(
            quizId = "bq2",
            selectedIndex = null,
            isCorrect = null,
            responseMillis = null,
            answeredAt = null,
        )
        val datos = ExportData(
            bookQuizzes = listOf(FullExport.bookQuiz(), sinEntregar),
            bookQuizItems = listOf(FullExport.answeredItem(), FullExport.blankItem(), sinCorregir),
        )

        val leido = FullJsonReader.parse(FullJson.dump(datos, context.copy(lectioSchemaVersion = 11)), 11, 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.bookQuizzes shouldBe datos.bookQuizzes
        leido.backup.data.bookQuizItems shouldBe datos.bookQuizItems
        withClue("en blanco es false y sin corregir es null: no son lo mismo") {
            leido.backup.data.bookQuizItems[1].isCorrect shouldBe false
            leido.backup.data.bookQuizItems[2].isCorrect shouldBe null
        }
    }

    "un volcado de la v10 se acepta y se sube con lo mismo que escribe la migración" {
        // Decidido al integrar la oleada 1 (H14): sin esto, cada copia escrita antes de actualizar —la
        // diaria incluida— habría dejado de restaurarse el día de la actualización. La subida es la de
        // MIGRATION_10_11, columna a columna, y no se deduce nada que no escriba ella.
        val v11 = FullExport.data()
        val pegado = v11.texts.single().copy(id = "t2", contentHash = "h-t2", source = TextSource.PASTED)
        val fichero = comoV10(FullJson.dump(v11.copy(texts = v11.texts + pegado), context))

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 11, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        val datos = leido.backup.data
        withClue("el PDF de la v10 tenía páginas y su mapa no se calculó: «UNKNOWN»") {
            datos.texts.single { it.source == TextSource.PDF }.pageMap shouldBe ImportProvenance.UNKNOWN
        }
        withClue("y el texto pegado no tiene páginas: nulo, que es un hecho y no un «no se sabe»") {
            datos.texts.single { it.source == TextSource.PASTED }.pageMap shouldBe null
        }
        withClue("ninguna continuación terminada ni ninguna tanda: la v10 no las tenía") {
            datos.sessions.map { it.continuedToEnd to it.sittingId } shouldBe listOf(false to null)
            datos.steps.map { it.continuedToEnd to it.sittingId } shouldBe listOf(false to null)
        }
        withClue("las tres tablas nuevas, vacías") {
            datos.summaries.shouldBeEmpty()
            datos.bookQuizzes.shouldBeEmpty()
            datos.bookQuizItems.shouldBeEmpty()
        }
        withClue("lo demás llega tal cual") {
            datos.probes shouldBe v11.probes
            datos.experiments shouldBe v11.experiments
            datos.questions shouldBe v11.questions
        }
        withClue("y la cabecera dice lo que el fichero es, no en qué se ha convertido") {
            leido.backup.lectioSchemaVersion shouldBe 10
        }
    }

    "un volcado que dice ser de la v10 y trae algo de la v11 no es de la v10: se rechaza" {
        // Es lo que habría hecho el lector estricto de la v10, que no conocía esas claves. Aceptarlo y
        // pisar lo que trae con los valores de la subida sería adivinar cuál de las dos cosas miente.
        val conColumnas = comoV10(FullJson.dump(FullExport.data(), context), quitarColumnas = false)

        val leido = FullJsonReader.parse(conColumnas, expectedLectioSchema = 11, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "texts"
        withClue("y una tabla de la v11 dentro de un volcado de la v10, lo mismo, por esa tabla") {
            val conTabla = comoV10(FullJson.dump(ExportData(), context), quitarTablas = false)
            val otro = FullJsonReader.parse(conTabla, expectedLectioSchema = 11, expectedStrengthSchema = 1)
            otro.shouldBeInstanceOf<BackupParse.Failed>()
            otro.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
            otro.refusal.table shouldBe "summaries"
        }
    }

    "un volcado que hay que subir desde la v10 y trae la sección de la fuerza no es de la v10: se rechaza" {
        // La fuerza llegó con la v11 todavía en lectio.db: ninguna app de la v10 pudo escribir la sección. Es la misma
        // regla que la de las columnas y las tablas de la v11 de arriba, aplicada a la sección (docs/09 G710).
        val conFuerza = comoV10(FullJson.dump(FullExport.data(), context), quitarFuerza = false)

        val leido = FullJsonReader.parse(conFuerza, expectedLectioSchema = 11, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "strength"
    }

    "cualquier otra versión sigue sin subida: se rechaza" {
        // La subida existe para la v10 y solo para ella. Una v9, una versión posterior a la de la app o
        // una v10 leída por una app que no es la v11 salen por WrongSchema, como antes.
        val v9 = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 9))
        val v12 = FullJson.dump(ExportData(), context.copy(lectioSchemaVersion = 12))
        val v10 = comoV10(FullJson.dump(ExportData(), context))

        FullJsonReader.parse(v9, expectedLectioSchema = 11, expectedStrengthSchema = 1) shouldBe
            BackupParse.Failed(BackupRefusal.WrongSchema(fileVersion = 9, appVersion = 11))
        FullJsonReader.parse(v12, expectedLectioSchema = 11, expectedStrengthSchema = 1) shouldBe
            BackupParse.Failed(BackupRefusal.WrongSchema(fileVersion = 12, appVersion = 11))
        withClue("sin la subida de la v11 a la v12, una v10 no llega a la v12") {
            FullJsonReader.parse(v10, expectedLectioSchema = 12, expectedStrengthSchema = 1) shouldBe
                BackupParse.Failed(BackupRefusal.WrongSchema(fileVersion = 10, appVersion = 12))
        }
    }

    "un experimento al que le falta la predicción rompe su tabla, y se dice qué tabla" {
        // Es el sitio por donde se rompe: la predicción va `@Embedded` en cuatro columnas, y un
        // fichero editado a mano o de otra versión se queda sin ellas. Leerlo «como se pueda» las
        // dejaría a su valor por defecto, y una predicción por defecto es indistinguible de una
        // predicción escrita antes de ver los números, que es lo único que el preregistro compra.
        val roto = """
            |{
            |  "exportedAt": "2026-09-24T18:00:00Z",
            |  "appVersionCode": 42,
            |  "lectioSchemaVersion": 8,
            |  "timingSchemaVersion": 1,
            |  "tables": { "experiments": [ { "id": "e1", "name": "¿Me sirve el RSVP?" } ] }
            |}
        """.trimMargin()

        val leido = FullJsonReader.parse(roto, expectedLectioSchema = 8, expectedStrengthSchema = 1)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "experiments"
    }
})

/** Las columnas que la v11 añadió a tablas que ya había, por tabla del volcado. */
private val COLUMNAS_V11 = mapOf(
    "texts" to setOf("pageMap"),
    "sessions" to setOf("continuedToEnd", "sittingId"),
    "steps" to setOf("continuedToEnd", "sittingId"),
)

/** Las tablas que nacieron con la v11. */
private val TABLAS_V11 = setOf("summaries", "bookQuizzes", "bookQuizItems")

/**
 * Un volcado de la v11 convertido en el que habría escrito la v10: sin las columnas ni las tablas que
 * la v10 no tenía y con su versión. Es la forma fiel de fabricarlo, porque los registros de la v10 son
 * los de la v11 menos eso, y el escritor escribe siempre todos los campos (`encodeDefaults`).
 *
 * Con [quitarColumnas] o [quitarTablas] a false deja dentro lo de la v11: un fichero que miente sobre su
 * versión.
 */
private fun comoV10(
    json: String,
    quitarColumnas: Boolean = true,
    quitarTablas: Boolean = true,
    // Un volcado de la v10 no podía traer la sección de la fuerza (fase 12): el `FullJson.dump` de hoy la escribe
    // siempre, así que para fabricar uno de la v10 hay que quitársela, como le faltaría a uno de verdad.
    quitarFuerza: Boolean = true,
): String {
    val raiz = Json.parseToJsonElement(json).jsonObject.let { if (quitarFuerza) JsonObject(it - "strength") else it }
    val tablas = raiz.getValue("tables").jsonObject
        .filterKeys { !quitarTablas || it !in TABLAS_V11 }
        .mapValues { (tabla, filas) ->
            val fuera = COLUMNAS_V11[tabla]
            if (!quitarColumnas || fuera == null) {
                filas
            } else {
                JsonArray(filas.jsonArray.map { fila -> JsonObject(fila.jsonObject.filterKeys { it !in fuera }) })
            }
        }
    return Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(raiz + ("tables" to JsonObject(tablas)) + ("lectioSchemaVersion" to JsonPrimitive(10))),
    )
}
