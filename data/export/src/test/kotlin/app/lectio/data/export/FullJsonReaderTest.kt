package app.lectio.data.export

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant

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

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8)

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

        val leido = FullJsonReader.parse(fichero, expectedLectioSchema = 8)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal shouldBe BackupRefusal.WrongSchema(fileVersion = 7, appVersion = 8)
    }

    "y lo que no es un volcado de Lectio se dice aparte" {
        // «No se pudo restaurar» a secas deja sin saber si el fichero está roto, si es de otra app o
        // si es tuyo pero de una versión que esta no entiende. Son tres arreglos distintos.
        listOf("", "no soy json", "{}", """{"tables": {}}""").forEach { basura ->
            withClue("con «${basura.take(20)}»") {
                val leido = FullJsonReader.parse(basura, expectedLectioSchema = 8)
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

        val leido = FullJsonReader.parse(roto, expectedLectioSchema = 8)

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

        val leido = FullJsonReader.parse(sinTablas, expectedLectioSchema = 8)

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

        val leido = FullJsonReader.parse(roto, expectedLectioSchema = 8)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe "experiments"
    }
})
