package app.lectio.data.export

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * `lectio-full.json` (docs/03 §5): la copia de seguridad.
 *
 * Lo que se vigila es lo único que de verdad importa de una copia: **que lo que entra vuelva a
 * salir igual**. No que el fichero sea bonito, sino que un valor no se redondee, un instante no
 * pierda sus nanosegundos y un nulo no se convierta en un cero por el camino.
 */
class FullJsonTest : StringSpec({

    val context = ExportContext(
        exportedAt = "2026-09-24T18:00:00Z",
        exportedAtMillis = 1_790_000_000_000L,
        lectioSchemaVersion = 8,
        timingSchemaVersion = 1,
        appVersionCode = 42,
    )

    /** Escribe la sonda y la vuelve a leer: el viaje completo de una copia de seguridad. */
    fun roundTrip(probe: RetentionProbeRecord): RetentionProbeRecord = Json.decodeFromString(
        RetentionProbeRecord.serializer(),
        Json.encodeToString(RetentionProbeRecord.serializer(), probe),
    )

    "un real vuelve con todos sus decimales, que es la razón de que esto no salga del CSV" {
        // El CSV formatea con tres decimales. Para leerlo está bien; para restaurar no: los
        // parámetros de la curva volverían redondeados y el adaptativo no reconstruiría su estado.
        val exacto = 0.8333333333333334
        val probe = probe(score = exacto)

        val vuelta = roundTrip(probe)

        vuelta.score shouldBe exacto
        withClue("y el CSV, en cambio, redondea a tres: por eso hacen falta los dos ficheros") {
            ProbeCsv.row(probe)[7] shouldBe "0.833"
        }
    }

    "un instante vuelve con sus nanosegundos" {
        // `Instant` los guarda y un `toEpochMilli` los perdería sin avisar. Van como texto ISO.
        val conNanos = Instant.parse("2026-09-24T18:00:00.123456789Z")
        val probe = probe(scheduledFor = conNanos)

        val vuelta = roundTrip(probe)

        vuelta.scheduledFor shouldBe conNanos
    }

    "un nulo vuelve nulo y NO se convierte en cero" {
        // La misma distinción que en el CSV (docs/00 P1), aquí en el fichero del que se restaura:
        // una sonda sin responder tiene `completedAt` y `score` vacíos, y un cero diría que se
        // respondió fallándolo todo.
        val sinResponder = probe(score = null, completedAt = null)

        val vuelta = roundTrip(sinResponder)

        vuelta shouldBe sinResponder
        vuelta.score shouldBe null
        vuelta.completedAt shouldBe null
    }

    "un campo que vale su valor por defecto se escribe igual" {
        // Sin `encodeDefaults`, kotlinx lo omitiría; y si mañana el valor por defecto cambiara, una
        // copia de ayer se restauraría con el nuevo y los datos cambiarían solos.
        val parte = FatigueReportRecord(
            sessionId = "s1",
            visualFatigue = 0,
            mentalFatigue = 0,
            perceivedDifficulty = null,
            concentration = null,
            subvocalization = null,
            note = null,
            recordedAt = Instant.parse("2026-09-24T18:05:00Z"),
            secondsSinceSessionEnd = 0,
        )

        val volcado = FullJson.dump(ExportData(fatigue = listOf(parte)), context)

        withClue("los ceros están escritos, no omitidos") {
            volcado shouldContain "\"visualFatigue\": 0"
            volcado shouldContain "\"secondsSinceSessionEnd\": 0"
        }
    }

    "el volcado lleva las dos versiones de esquema y TODAS las tablas" {
        // Sin las versiones, quien restaure no sabe contra qué migraciones está leyendo el fichero.
        val raiz = Json.parseToJsonElement(FullJson.dump(ExportData(), context)).jsonObject

        raiz.getValue("lectioSchemaVersion").jsonPrimitive.content shouldBe "8"
        raiz.getValue("timingSchemaVersion").jsonPrimitive.content shouldBe "1"
        raiz.getValue("tables").jsonObject.keys shouldBe setOf(
            "sessions", "steps", "blocks", "segments", "events", "questionSets", "questions",
            "answers", "timing", "drills", "drillTrials", "fatigue", "probes",
            // `device_discontinuity`, la tabla de la v9 (docs/10 §25d). Este test es lo que impide que
            // vuelva a faltar, y faltó: un volcado sin ella restaurado en un tercer móvil escribe la
            // marca del salto nuevo y **pierde las anteriores**, así que el gráfico dibujaría un corte
            // menos de los que hubo y un salto de 40 WPM parecería progreso.
            "discontinuities",
            // Las seis que el paquete de investigación no lleva. Este test es lo que impide que el
            // volcado vuelva a quedarse sin ellas: sin `texts` cada sesión restaurada apuntaría a un
            // texto que no existe, y sin las del adaptativo se perdería la curva entera.
            "texts", "textSegments", "adaptiveStates", "adaptiveUpdates", "levels", "profiles",
        )
        // «TODAS» son las que [ExportData] tiene, y ya son todas las de las dos bases.
    }

    "una marca de cambio de dispositivo va y vuelve igual, con sus modelos y su instante" {
        // Es el viaje que hacía falta para que restaurar en un tercer móvil no perdiera el corte
        // anterior. Si un modelo se cayera por el camino, la marca diría de dónde no se vino.
        val marca = DeviceDiscontinuityRecord(
            detectedAt = Instant.parse("2026-03-01T10:00:00.123456789Z"),
            fromDeviceModels = listOf("Pixel 6", "Pixel 7"),
            toDeviceModel = "Pixel 8",
        )

        val volcado = FullJson.dump(ExportData(discontinuities = listOf(marca)), context)
        val vuelta = FullJsonReader.parse(volcado, expectedLectioSchema = context.lectioSchemaVersion)

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        vuelta.backup.data.discontinuities shouldContainExactly listOf(marca)
    }

    "el paquete de investigación no lleva los textos ni el adaptativo, y sí las marcas" {
        // El volcado y el paquete son dos ficheros con dos propósitos, y mezclar sus contenidos haría
        // que uno de los dos dejara de cumplir el suyo (docs/03 §5): el paquete es para analizar.
        ResearchBundleWriter.TABLES.keys.none { it.startsWith("texts") || it.startsWith("adaptive") } shouldBe true
        withClue("y las marcas sí, porque el corte no está en ninguna otra tabla del paquete") {
            // `sessions.csv` trae un `device_model` por sesión y de ahí no sale: no distingue «cambié
            // de móvil y traje mi historial» de «leí una sesión en la tablet», y no existe hasta que hay
            // una sesión nueva. Quien dibuje una serie en R necesita la línea vertical igual que la app.
            ResearchBundleWriter.TABLES.keys.contains("discontinuities.csv") shouldBe true
        }
    }
})

private fun probe(
    score: Double? = 0.5,
    scheduledFor: Instant = Instant.parse("2026-09-25T18:00:00Z"),
    completedAt: Instant? = Instant.parse("2026-09-25T18:30:00Z"),
) = RetentionProbeRecord(
    id = "p1",
    originSessionId = "s1",
    originBlockId = "b1",
    scheduledFor = scheduledFor,
    completedAt = completedAt,
    delayBucket = DelayBucket.HOURS_24,
    score = score,
    questionSetId = "qs1",
    notifiedAt = null,
)
