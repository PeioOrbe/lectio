package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.serialization.json.Json

/**
 * Lo que fija este test es la parte de los registros de la fase 8 que no es una declaración de campos:
 * cuándo una predicción se puede comprobar contra unos brazos (docs/08 §2 y §3.2) y que los tres
 * registros van y vuelven del volcado de docs/03 §5 sin perder nada —ni un `Instant`, ni un nulo que
 * significa «no había con qué equiparar»—.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class ExperimentRecordsTest : StringSpec({

    // El formato del volcado usa prettyPrint y encodeDefaults (FullJson); aquí basta el compacto, que
    // además deja ver la cadena ISO del Instant en el JSON.
    val json = Json

    "sin diferencia no favorece a ningún brazo, y nombrar uno la deja sin comprobar" {
        val noDifference = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 20.0,
        )
        noDifference.coherentWith(ARMS) shouldBe true
        withClue("«sin diferencia» y «a favor de RSVP» no pueden ser la misma predicción") {
            noDifference.copy(favoredArm = ReadingMode.RSVP.name).coherentWith(ARMS) shouldBe false
        }
    }

    "a favor de un brazo pide un brazo, y que sea uno de los que compiten" {
        val favorsArm = PredictedOutcome(
            metric = ExperimentMetric.ACHIEVED_WPM,
            direction = PredictionDirection.FAVORS_ARM,
            favoredArm = ReadingMode.RSVP.name,
            minimumDifference = 15.0,
        )
        favorsArm.coherentWith(ARMS) shouldBe true
        withClue("un brazo que no está en el experimento no se puede favorecer") {
            favorsArm.copy(favoredArm = ReadingMode.CHUNKED.name).coherentWith(ARMS) shouldBe false
        }
        withClue("«a favor» sin decir de quién no es comprobable") {
            favorsArm.copy(favoredArm = null).coherentWith(ARMS) shouldBe false
        }
        withClue("el brazo se compara por el nombre exacto que guarda la fila") {
            favorsArm.copy(favoredArm = "rsvp").coherentWith(ARMS) shouldBe false
        }
    }

    "una diferencia mínima negativa no es una predicción, y un NaN tampoco" {
        val base = PredictedOutcome(
            metric = ExperimentMetric.COMPREHENSION_RAW,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 0.0,
        )
        withClue("cero es válido: pide que las dos condiciones salgan exactamente igual") {
            base.coherentWith(ARMS) shouldBe true
        }
        base.copy(minimumDifference = -0.01).coherentWith(ARMS) shouldBe false
        withClue("un NaN no se cuela: `NaN < 0` es falso, así que se comprueba aparte") {
            base.copy(minimumDifference = Double.NaN).coherentWith(ARMS) shouldBe false
        }
        withClue("un infinito es una predicción que no se cumple nunca, no una contradicción") {
            base.copy(minimumDifference = Double.POSITIVE_INFINITY).coherentWith(ARMS) shouldBe true
        }
    }

    // La nota de la fase 4 en docs/08 §3.2: la fila de retrocesos solo compara dos condiciones que tengan
    // ←, y contra el modo 1 no la hay —lo que el modo 1 guarda son marcas de relectura—. O sea que en B y
    // en E una predicción sobre retrocesos no se podría comprobar nunca, y el preregistro la bloquearía
    // para siempre con un veredicto de «no se puede decir».
    "una predicción sobre retrocesos no se puede comprobar contra un modo de página" {
        val onBacktracks = PredictedOutcome(
            metric = ExperimentMetric.BACKTRACKS_PER_100_WORDS,
            direction = PredictionDirection.FAVORS_ARM,
            favoredArm = ReadingMode.RSVP.name,
            minimumDifference = 1.0,
        )
        withClue("B compara el modo 2 con el modo 1, que no cuenta retrocesos") {
            onBacktracks.coherentWith(ARMS) shouldBe false
        }
        withClue("el modo 1 con marcapasos tampoco los cuenta: es la misma página") {
            onBacktracks.coherentWith(listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL_PACED.name))
                .shouldBeFalse()
        }
        withClue("entre dos modos del lector RSVP sí se comparan: es D, donde los dos tienen ←") {
            onBacktracks.coherentWith(listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name)) shouldBe true
        }
        withClue("las otras cuatro medidas no dependen del modo") {
            ExperimentMetric.entries
                .filter { it != ExperimentMetric.BACKTRACKS_PER_100_WORDS }
                .forEach { metric -> onBacktracks.copy(metric = metric).coherentWith(ARMS) shouldBe true }
        }
    }

    // La regla entera, sobre cualquier combinación: la dirección decide si hace falta brazo, y el signo
    // de la diferencia manda sobre las dos. Va sobre la fatiga, que las seis condiciones miden igual: lo
    // que la medida añade a la regla lo prueba el caso de los retrocesos, justo arriba.
    "la coherencia es la dirección, el brazo y el signo, y nada más" {
        checkAll(
            PropTestConfig(seed = 20_260_926),
            Arb.enum<PredictionDirection>(),
            // los dos brazos de ARMS, un modo que no compite, una cadena vacía y null
            Arb.of(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name, ReadingMode.CHUNKED.name, "").orNull(),
            Arb.double(-DIFFERENCE_BOUND, DIFFERENCE_BOUND, includeNaNs = false),
        ) { direction, arm, difference ->
            val prediction = PredictedOutcome(
                metric = ExperimentMetric.VISUAL_FATIGUE,
                direction = direction,
                favoredArm = arm,
                minimumDifference = difference,
            )
            val expected = difference >= 0.0 &&
                when (direction) {
                    PredictionDirection.FAVORS_ARM -> arm != null && arm in ARMS
                    PredictionDirection.NO_DIFFERENCE -> arm == null
                }
            withClue("$direction, $arm, $difference") { prediction.coherentWith(ARMS) shouldBe expected }
        }
    }

    "un experimento va y vuelve del volcado con su predicción y sus brazos dentro" {
        val encoded = json.encodeToString(ExperimentRunRecord.serializer(), RUN)
        withClue("el instante viaja como texto ISO, que es lo que se lee a mano cuando algo ha ido mal") {
            encoded shouldContain "\"startedAt\":\"2026-09-26T08:00:00Z\""
        }
        json.decodeFromString(ExperimentRunRecord.serializer(), encoded) shouldBe RUN
    }

    "un experimento en curso vuelve sin fecha de cierre y sin conclusión" {
        val inProgress = RUN.copy(endedAt = null, conclusion = null)
        val restored = json.decodeFromString(
            ExperimentRunRecord.serializer(),
            json.encodeToString(ExperimentRunRecord.serializer(), inProgress),
        )
        restored shouldBe inProgress
        restored.endedAt.shouldBeNull()
        restored.conclusion.shouldBeNull()
    }

    "una plaza sin cumplir vuelve sin sesión, que es lo que la distingue de una gastada" {
        val restored = json.decodeFromString(
            ExperimentSlotRecord.serializer(),
            json.encodeToString(ExperimentSlotRecord.serializer(), SLOT),
        )
        restored shouldBe SLOT
        restored.sessionId.shouldBeNull()

        val filled = SLOT.copy(sessionId = "s1")
        json.decodeFromString(
            ExperimentSlotRecord.serializer(),
            json.encodeToString(ExperimentSlotRecord.serializer(), filled),
        ) shouldBe filled
    }

    // El nulo de `matched` es el hallazgo que este registro tiene que conservar: null es «no había con
    // qué equiparar» y false es un veredicto. Una copia de seguridad que los confundiera convertiría la
    // primera prueba de un número en una comparación fallida.
    "la prueba de transferencia conserva el nulo de «no había con qué equiparar»" {
        val firstProbe = TRANSFER
        val restored = json.decodeFromString(
            TransferTestRecord.serializer(),
            json.encodeToString(TransferTestRecord.serializer(), firstProbe),
        )
        restored shouldBe firstProbe
        restored.matched.shouldBeNull()
        restored.referenceSegmentId.shouldBeNull()
        restored.difficultyDelta.shouldBeNull()
        restored.lengthRatio.shouldBeNull()

        val matchedRow = firstProbe.copy(
            referenceSegmentId = "g0",
            difficultyDelta = -0.02,
            lengthRatio = 1.04,
            matched = true,
        )
        val outOfTolerance = matchedRow.copy(difficultyDelta = 0.31, lengthRatio = 1.4, matched = false)
        listOf(matchedRow, outOfTolerance).forEach { row ->
            withClue(row.matched.toString()) {
                json.decodeFromString(
                    TransferTestRecord.serializer(),
                    json.encodeToString(TransferTestRecord.serializer(), row),
                ) shouldBe row
            }
        }
        withClue("false no es lo mismo que null y no se puede leer como él") {
            outOfTolerance.matched shouldBe false
        }
    }
})

/** Los brazos de B (docs/08 §3), tal como los guarda la fila: nombres de [ReadingMode]. */
private val ARMS = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name)

/**
 * El intervalo del que salen las diferencias mínimas del test de propiedad, a los dos lados del cero:
 * lo que se comprueba es el signo, así que basta con que el generador cruce el 0.
 */
private const val DIFFERENCE_BOUND = 50.0

private val RUN = ExperimentRunRecord(
    id = "x1",
    templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
    name = "¿Me sirve el RSVP?",
    hypothesis = "Leer con RSVP me deja la misma velocidad efectiva que leer la página, al mismo WPM objetivo.",
    prediction = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = 20.0,
    ),
    design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
    arms = ARMS,
    plannedSessionsPerArm = 12,
    textAssignmentSeed = 20_260_926L,
    genre = TextGenre.DIVULGACION,
    targetWpm = 350,
    chunkWordsPerFixation = null,
    deviceModel = "test",
    appVersionCode = 1,
    startedAt = Instant.parse("2026-09-26T08:00:00Z"),
    endedAt = Instant.parse("2026-10-20T19:30:00Z"),
    conclusion = "Estos datos no distinguen las dos condiciones.",
)

private val SLOT = ExperimentSlotRecord(
    id = "x1#0",
    runId = "x1",
    sessionIndex = 0,
    arm = ReadingMode.RSVP.name,
    textId = "div-001",
    segmentId = "div-001#0",
    sessionId = null,
)

private val TRANSFER = TransferTestRecord(
    id = "tt1",
    sessionId = "s1",
    stepIndex = 2,
    probe = 2,
    textId = "div-003",
    segmentId = "div-003#0",
    referenceSegmentId = null,
    difficultyDelta = null,
    lengthRatio = null,
    matched = null,
)
