package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** Cuántos ítems como máximo generan estas propiedades: el suelo de G51 es cuatro, así que se cruza. */
private const val MAX_ITEMS = 6

/**
 * La clasificación de una lectura del panel (docs/07 §8), que es lo que hace cumplir P1 por el tipo: una
 * lectura sin comprensión medida **no tiene ningún número que pintar**, y una del par tiene aciertos y
 * ningún porcentaje.
 *
 * Cada caso dice qué rompería si el código estuviera mal: un 0 donde tendría que decir «sin medir», un
 * porcentaje con tres ítems, o una media que se cuela una lectura excluida del análisis.
 */
class DashboardReadingsTest : StringSpec({

    "una lectura sin comprensión es «sin medir» y no lleva ningún WPM de resultado" {
        // Si esto se clasificara como medida con comprensión 0, el panel dibujaría un punto en el 0 % de
        // comprensión: una lectura que nadie puntuó se leería como una que no se entendió.
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000, comprehension = null)
        val readings = dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))

        val omitted = readings.single().shouldBeInstanceOf<DashboardReading.Omitted>()
        omitted.why shouldBe ReadingOmission.NOT_MEASURED
        // el contexto sí lleva el WPM pedido, que es un control y puede ir solo (docs/10 §179a)
        omitted.context.requestedWpm shouldBe 400
    }

    "una lectura excluida del análisis lo dice, aunque además esté sin medir" {
        // Al revés —«sin medir» primero— alguien leería que basta con responder las preguntas, cuando lo
        // que le pasa a la lectura es que no entra en el análisis (G57).
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000, comprehension = null, excluded = true)
        val readings = dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))

        readings.single().shouldBeInstanceOf<DashboardReading.Omitted>()
            .why shouldBe ReadingOmission.EXCLUDED_FROM_ANALYSIS
    }

    "con tres ítems la lectura va en recuento y no tiene porcentaje ni velocidad efectiva" {
        // Es el par de los pasos 4 y 5 (G51): con tres ítems un porcentaje finge una resolución que no hay.
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)
        val steps = listOf(
            DashboardFixtures.readingStep("p", stepIndex = 4, atMillis = 1_000, comprehension = 2.0 / 3.0),
            DashboardFixtures.testStep("p", stepIndex = 6, about = 4, items = 3),
        )

        val counted = dashboardReadingsOf(listOf(session), steps).single()
            .shouldBeInstanceOf<DashboardReading.Counted>()
        counted.scoredItems shouldBe 3
        counted.correctItems shouldBe 2
    }

    "con cuatro ítems sí mide: el suelo de G51 es cuatro y no tres" {
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)
        val steps = listOf(
            DashboardFixtures.readingStep("p", stepIndex = 4, atMillis = 1_000, comprehension = 0.75),
            DashboardFixtures.testStep("p", stepIndex = 6, about = 4, items = 4),
        )

        val measured = dashboardReadingsOf(listOf(session), steps).single()
            .shouldBeInstanceOf<DashboardReading.Measured>()
        measured.scoredItems shouldBe 4
        measured.comprehensionRaw shouldBe 0.75
    }

    "el paso 0 de una lectura de un texto no dice sus ítems, y no se inventa un recuento" {
        // docs/07 §8: su comprensión solo existe con cuatro o más, así que cuenta como medida; lo que no
        // hay es de dónde leer cuántos fueron, y un recuento inventado se enseñaría como «4 de 4».
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000, comprehension = 0.8)
        val measured = dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))
            .single()
            .shouldBeInstanceOf<DashboardReading.Measured>()

        measured.scoredItems.shouldBeNull()
        measured.comprehensionRaw shouldBe 0.8
    }

    "un paso de preguntas que no se llegó a responder no baja la lectura a recuento" {
        // El `questionCount` de un paso `PENDING` es lo que el plan pensaba enseñar, no lo que midió: si
        // contara, una sesión abandonada en su cuestionario convertiría una lectura medida en «2 de 3».
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)
        val steps = listOf(
            DashboardFixtures.readingStep("p", stepIndex = 4, atMillis = 1_000, comprehension = 0.8),
            DashboardFixtures.testStep("p", 6, about = 4, items = 3, status = StepStatus.PENDING),
        )

        dashboardReadingsOf(listOf(session), steps).single().shouldBeInstanceOf<DashboardReading.Measured>()
    }

    "las preguntas de retención no deciden los ítems de la lectura: los de la inmediata sí" {
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)
        val steps = listOf(
            DashboardFixtures.readingStep("p", stepIndex = 4, atMillis = 1_000, comprehension = 0.8),
            DashboardFixtures.testStep("p", 6, about = 4, items = 3, bucket = DelayBucket.MIN_10),
        )

        dashboardReadingsOf(listOf(session), steps).single().shouldBeInstanceOf<DashboardReading.Measured>()
    }

    "una sesión abierta no da ninguna lectura" {
        // Sin cerrar no hay ni WPM real ni comprensión: enseñarla con ceros sería una medida que nadie hizo.
        val open = DashboardFixtures.freeSession("a", atMillis = 1_000).copy(endedAt = null)

        dashboardReadingsOf(listOf(open), listOf(SessionStepRecord.mirrorOf(open))).shouldBeEmpty()
    }

    "el espejo se repone cuando falta ese paso, no solo cuando la sesión no tiene ninguno" {
        // Una lectura de un texto con su sonda de retención guardada como paso 1 y sin su paso 0 tiene la
        // lista llena: con un `ifEmpty` la lectura entera desaparecía del panel sin decir «sin medir».
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000, comprehension = 0.75)
        val onlyItsTest = DashboardFixtures.testStep("a", stepIndex = 1, about = 0, items = 4)

        val measured = dashboardReadingsOf(listOf(session), listOf(onlyItsTest)).single()
            .shouldBeInstanceOf<DashboardReading.Measured>()

        measured.context.stepIndex shouldBe SessionStepRecord.MIRROR_STEP
        // y el paso de preguntas sigue diciendo cuántos ítems la midieron
        measured.scoredItems shouldBe 4
    }

    "un paso 0 guardado manda: el espejo no lo repone dos veces" {
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000, comprehension = 0.75)
        val saved = SessionStepRecord.mirrorOf(session).copy(achievedWpm = 333.0)

        val readings = dashboardReadingsOf(listOf(session), listOf(saved))

        readings.single().context.achievedWpm shouldBe 333.0
    }

    "un paso sin su sesión no se clasifica" {
        val orphan = DashboardFixtures.readingStep("desconocida", stepIndex = 0, atMillis = 1_000)

        dashboardReadingsOf(emptyList(), listOf(orphan)).shouldBeEmpty()
    }

    "las lecturas salen ordenadas por cuándo terminaron" {
        val first = DashboardFixtures.freeSession("a", atMillis = 5_000)
        val second = DashboardFixtures.freeSession("b", atMillis = 1_000)
        val steps = listOf(SessionStepRecord.mirrorOf(first), SessionStepRecord.mirrorOf(second))

        dashboardReadingsOf(listOf(first, second), steps).map { it.context.sessionId } shouldBe listOf("b", "a")
    }

    "el bucket y el eje de una lectura son los de su modo y su género" {
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000, nominalWpm = 450, achievedWpm = 470.0)
        val context = dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))
            .single()
            .context

        context.bucket.shouldNotBeNull().modeFamily shouldBe ModeFamily.WORD_BY_WORD
        // palabra a palabra impone el ritmo: el eje es el nominal, no el real (docs/03 §6)
        context.axisWpm shouldBe 450.0
        context.achievedWpm shouldBe 470.0
    }

    "en la página libre el eje es el WPM real, porque el nominal es 0" {
        val session = DashboardFixtures.freeSession(
            "a",
            atMillis = 1_000,
            mode = ReadingMode.CONVENTIONAL,
            nominalWpm = 0,
            achievedWpm = 310.0,
        )
        val context = dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))
            .single()
            .context

        context.bucket.shouldNotBeNull().modeFamily shouldBe ModeFamily.FREE_PAGE
        context.axisWpm shouldBe 310.0
        // y nadie pidió ninguna velocidad: un 0 en ese eje diría que se pidió leer a cero
        context.requestedWpm.shouldBeNull()
    }

    "el texto en dos columnas se reconoce por su configuración congelada" {
        val session = DashboardFixtures.freeSession(
            "a",
            atMillis = 1_000,
            mode = ReadingMode.CONVENTIONAL,
            columns = 2,
        )

        dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))
            .single()
            .context
            .inColumns shouldBe true
    }

    "los retrocesos por 100 palabras son null sin palabras presentadas, no 0" {
        // Un 0 diría «no retrocedió»; de una lectura sin palabras eso no es verdad.
        val session = DashboardFixtures.freeSession("a", atMillis = 1_000).copy(wordsPresented = 0)
        val context = dashboardReadingsOf(listOf(session), listOf(SessionStepRecord.mirrorOf(session)))
            .single()
            .context

        context.backtracksPer100Words.shouldBeNull()
    }

    "los retrocesos por 100 palabras se calculan sobre las palabras presentadas" {
        val step = DashboardFixtures.readingStep("p", stepIndex = 1, atMillis = 1_000, backtracks = 10)
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)

        dashboardReadingsOf(listOf(session), listOf(step)).single().context.backtracksPer100Words
            .shouldNotBeNull() shouldBe (2.0 plusOrMinus 1e-12)
    }

    "no se sabe con qué fórmula se midió una dificultad con el centinela, ni sin identificador" {
        // Las dos dicen lo mismo —«no se sabe si está en la misma escala que la otra»— y quien equipara las
        // deja fuera: `UNKNOWN` es el centinela de las filas anteriores a la v3 (docs/03 §4).
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)
        val step = DashboardFixtures.readingStep("p", stepIndex = 1, atMillis = 1_000)

        dashboardReadingsOf(listOf(session), listOf(step)).single().context.difficultyFormulaKnown shouldBe true
        dashboardReadingsOf(listOf(session), listOf(step.copy(difficultyFormulaId = ImportProvenance.UNKNOWN)))
            .single()
            .context
            .difficultyFormulaKnown shouldBe false
        dashboardReadingsOf(listOf(session), listOf(step.copy(difficultyFormulaId = null)))
            .single()
            .context
            .difficultyFormulaKnown shouldBe false
    }

    "solo los modos del lector RSVP miden retrocesos" {
        // El modo 1 y su marcapasos no los miden, y sus marcas de relectura no son retrocesos (docs/07 §3).
        ReadingMode.RSVP.measuresBacktracks shouldBe true
        ReadingMode.RSVP_ORP.measuresBacktracks shouldBe true
        ReadingMode.CHUNKED.measuresBacktracks shouldBe true
        ReadingMode.GUIDED_FIXATIONS.measuresBacktracks shouldBe true
        ReadingMode.CONVENTIONAL.measuresBacktracks shouldBe false
        ReadingMode.CONVENTIONAL_PACED.measuresBacktracks shouldBe false
    }

    "lo que se deja fuera se cuenta en su casilla, y el par no cuenta como «sin medir»" {
        val session = DashboardFixtures.planSession("p", atMillis = 1_000)
        val steps = listOf(
            DashboardFixtures.readingStep("p", 1, atMillis = 1_000, comprehension = null),
            DashboardFixtures.readingStep("p", 2, atMillis = 2_000, excluded = true),
            DashboardFixtures.readingStep("p", 4, atMillis = 3_000, comprehension = 0.66),
            DashboardFixtures.testStep("p", 6, about = 4, items = 3),
            DashboardFixtures.readingStep("p", 8, atMillis = 4_000, comprehension = 0.8),
        )

        val left = LeftOutReadings.of(dashboardReadingsOf(listOf(session), steps))

        left.notMeasured shouldBe 1
        left.excludedFromAnalysis shouldBe 1
        left.inCount shouldBe 1
        left.total shouldBe 3
    }

    "invariante: una lectura está dibujada o contada fuera, nunca las dos ni ninguna" {
        // Es la propiedad de la que depende que el panel pueda decir «quedan fuera N»: si una lectura se
        // perdiera por los dos lados —como le pasaba a una sonda respondida sin puntuar (G303)—,
        // desaparecería de la pantalla sin que nadie dijera «sin medir».
        checkAll(
            PropTestConfig(seed = 20_260_925L),
            Arb.int(1..MAX_ITEMS),
            // en centésimas y no como Double: un Arb de dobles puede sacar NaN por los bordes, y una
            // comprensión que no es un número es un fallo de quien la calculó, no un caso del panel
            Arb.int(0..100),
            Arb.boolean(),
            Arb.boolean(),
        ) { items, centesimas, excluded, measured ->
            val comprehension = centesimas / 100.0
            val session = DashboardFixtures.planSession("p", atMillis = 1_000)
            val steps = listOf(
                DashboardFixtures.readingStep(
                    sessionId = "p",
                    stepIndex = 1,
                    atMillis = 1_000,
                    comprehension = comprehension.takeIf { measured },
                    excluded = excluded,
                ),
                DashboardFixtures.testStep("p", stepIndex = 2, about = 1, items = items),
            )

            val readings = dashboardReadingsOf(listOf(session), steps)
            val drawn = readings.count { it is DashboardReading.Measured }
            drawn + LeftOutReadings.of(readings).total shouldBe readings.size
        }
    }

    "invariante: el recuento de una lectura del par nunca se sale de sus ítems" {
        checkAll(PropTestConfig(seed = 20_260_925L), Arb.int(1..3), Arb.int(0..100)) { items, centesimas ->
            val comprehension = centesimas / 100.0
            val session = DashboardFixtures.planSession("p", atMillis = 1_000)
            val steps = listOf(
                DashboardFixtures.readingStep("p", stepIndex = 1, atMillis = 1_000, comprehension = comprehension),
                DashboardFixtures.testStep("p", stepIndex = 2, about = 1, items = items),
            )

            val counted = dashboardReadingsOf(listOf(session), steps).single()
                .shouldBeInstanceOf<DashboardReading.Counted>()
            (counted.correctItems in 0..items) shouldBe true
        }
    }

    "una tendencia necesita cinco puntos: con cuatro dice cuántos hay" {
        DashboardTrend.of(listOf(1.0, 2.0, 3.0, 4.0))
            .shouldBeInstanceOf<DashboardTrend.NotEnoughPoints>()
            .points shouldBe 4

        val line = DashboardTrend.of(listOf(1.0, 2.0, 3.0, 4.0, 5.0)).shouldBeInstanceOf<DashboardTrend.Line>()
        line.from shouldBe (1.0 plusOrMinus 1e-12)
        line.to shouldBe (5.0 plusOrMinus 1e-12)
        line.points shouldBe 5
    }
})
