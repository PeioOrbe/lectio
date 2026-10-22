package app.lectio.data.export

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * `probes.csv` y su columna de la v12, `reread_in_pages` (fase 11, G596).
 *
 * La regla de qué es una relectura vive en `:domain` (`rereadInPages`) y se prueba allí; aquí se vigila lo
 * que es del fichero: que la columna esté **al final** —el orden es contrato y se lee por posición—, que
 * salga de los pasos y los fragmentos que el paquete ya trae, y que diga `1` en el caso que la decisión del
 * usuario nombra y `0` en los que no: una relectura que no es en páginas, una en páginas de **otro** trozo,
 * una **después** de responder, una en páginas **sin ninguna palabra guardada** y una sonda **sin responder**.
 */
class ProbeCsvTest : StringSpec({

    /** La celda `reread_in_pages` de la única sonda, con la lectura medida y [lecturas] delante. */
    fun releida(
        sonda: RetentionProbeRecord,
        lecturas: List<Pair<SessionStepRecord, BlockRecord>>,
    ): String {
        val pasos = listOf(LECTURA_MEDIDA.first) + lecturas.map { it.first }
        val fragmentos = listOf(LECTURA_MEDIDA.second) + lecturas.map { it.second }
        val filas = ProbeCsv.file(listOf(sonda), pasos, fragmentos).trimEnd('\n').lines()
        filas.size shouldBe 2
        return filas[1].split(",").last()
    }

    "la columna nueva va al final, después de todas las que ya leen los scripts" {
        ProbeCsv.HEADER.last() shouldBe "reread_in_pages"
        ProbeCsv.HEADER.indexOf("question_set_id") shouldBe ProbeCsv.HEADER.size - 2
    }

    "una lectura en páginas del mismo trozo entre la lectura medida y la respuesta da 1" {
        releida(SONDA, listOf(relectura(trozo = TROZO, at = UNA_HORA_DESPUES))) shouldBe "1"
    }

    "una relectura que no es en páginas, una de otro trozo o una después de responder dan 0" {
        withClue("una relectura en RSVP no es la lectura en páginas que la decisión nombra") {
            releida(SONDA, listOf(relectura(trozo = TROZO, at = UNA_HORA_DESPUES, mode = ReadingMode.RSVP))) shouldBe
                "0"
        }
        withClue("en páginas, pero de otro trozo") {
            releida(SONDA, listOf(relectura(trozo = "t1-k1", at = UNA_HORA_DESPUES))) shouldBe "0"
        }
        withClue("en páginas y del mismo trozo, pero con la sonda ya respondida") {
            releida(SONDA, listOf(relectura(trozo = TROZO, at = RESPONDIDA.plusSeconds(HORA)))) shouldBe "0"
        }
        withClue("sin ninguna lectura más") {
            releida(SONDA, emptyList()) shouldBe "0"
        }
    }

    "una lectura en páginas que no guardó ninguna palabra da 0: no leyó nada, como en read_in_pages_before" {
        // la app se cerró antes del primer guardado: el paso en páginas está, abierto, y no tiene ningún fragmento
        val (abierta, _) = relectura(trozo = TROZO, at = UNA_HORA_DESPUES)
        val pasos = listOf(LECTURA_MEDIDA.first, abierta)
        val filas = ProbeCsv.file(listOf(SONDA), pasos, listOf(LECTURA_MEDIDA.second)).trimEnd('\n').lines()

        filas[1].split(",").last() shouldBe "0"
    }

    "una sonda sin responder da 0 aunque se releyera en páginas: no hay respuesta que la relectura tocara" {
        val sinResponder = SONDA.copy(completedAt = null, score = null)

        releida(sinResponder, listOf(relectura(trozo = TROZO, at = UNA_HORA_DESPUES))) shouldBe "0"
    }
})

private const val HORA = 3_600L
private const val TROZO = "t1-k0"

private val SNAPSHOT = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null)
private val EMPIEZA: Instant = Instant.parse("2026-10-01T10:00:00Z")
private val FIN_DE_LA_LECTURA: Instant = EMPIEZA.plusSeconds(300)
private val UNA_HORA_DESPUES: Instant = FIN_DE_LA_LECTURA.plusSeconds(HORA)
private val RESPONDIDA: Instant = FIN_DE_LA_LECTURA.plusSeconds(25 * HORA)

/** La lectura medida por la que pregunta la sonda: el paso 0 de `s1`, en RSVP, y su fragmento `b1`. */
private val LECTURA_MEDIDA = paso("s1", TROZO, ReadingMode.RSVP, EMPIEZA, FIN_DE_LA_LECTURA) to
    fragmento("b1", "s1", ReadingMode.RSVP, EMPIEZA, FIN_DE_LA_LECTURA)

/** La sonda de 24 horas de esa lectura, respondida un día y una hora después. */
private val SONDA = RetentionProbeRecord(
    id = "p1",
    originSessionId = "s1",
    originBlockId = "b1",
    scheduledFor = FIN_DE_LA_LECTURA.plusSeconds(24 * HORA),
    completedAt = RESPONDIDA,
    delayBucket = DelayBucket.HOURS_24,
    score = 0.5,
    questionSetId = "qs1",
    notifiedAt = FIN_DE_LA_LECTURA.plusSeconds(24 * HORA),
)

/** Otra lectura de diez minutos de [trozo], de otra sesión, que empieza en [at]: su paso y su fragmento. */
private fun relectura(
    trozo: String,
    at: Instant,
    mode: ReadingMode = ReadingMode.COMFORT,
): Pair<SessionStepRecord, BlockRecord> {
    val sesion = "relectura-$trozo-${at.epochSecond}"
    val fin = at.plusSeconds(600)
    return paso(sesion, trozo, mode, at, fin) to fragmento("b-$sesion", sesion, mode, at, fin)
}

private fun paso(
    sessionId: String,
    trozo: String,
    mode: ReadingMode,
    startedAt: Instant,
    completedAt: Instant,
) = SessionStepRecord(
    sessionId = sessionId,
    stepIndex = 0,
    kind = SessionStepRecord.kindFor(mode),
    mode = mode,
    status = StepStatus.DONE,
    textId = "t1",
    segmentId = trozo,
    config = SNAPSHOT,
    startedAt = startedAt,
    completedAt = completedAt,
    completed = true,
    wordsPresented = 400,
)

private fun fragmento(
    id: String,
    sessionId: String,
    mode: ReadingMode,
    startedAt: Instant,
    endedAt: Instant,
) = BlockRecord(
    id = id,
    sessionId = sessionId,
    orderIndex = 0,
    kind = SessionStepRecord.kindFor(mode),
    mode = mode,
    startedAt = startedAt,
    endedAt = endedAt,
    nominalWpm = if (mode == ReadingMode.COMFORT) 0 else 300,
    achievedWpm = 300.0,
    wordsPresented = 400,
    charsPresented = 2_000,
    syllablesPresented = 900,
    itemsPresented = 400,
    activeMillis = 80_000,
    nominalMillis = 80_000,
    backtrackCount = 0,
    timingErrorMeanNanos = 0,
    timingJitterP95Nanos = 0,
    timingValid = true,
    timingErrorSignedNanos = 0,
    timingEventCount = 0,
    comprehension = null,
    comprehensionCorrected = null,
    accuracy = null,
    startWordIndex = 0,
    endWordIndex = 399,
    stepIndex = 0,
)
