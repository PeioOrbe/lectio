package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.engine.metrics.corrected
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Las tarjetas de docs/07 §8.2.
 *
 * Cada caso apunta a la manera concreta de mentir que la tarjeta tiene que evitar: una barra a 0 donde no
 * hay lecturas, una celda rellena con la sostenible de otro bucket, una media que promedia un modo con
 * otro, una serie de ceros donde no hay serie.
 */
class DashboardCardsTest : StringSpec({

    // --- Comparación de modos ---

    "compara dos modos dentro de la misma banda de dificultad congelada" {
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, achievedWpm = 400.0),
            reading("p", 2, ReadingMode.CONVENTIONAL, difficulty = 0.48, achievedWpm = 300.0),
        )

        val card = modeComparisonOf(readings)

        // El orden de las filas es el de `ReadingMode`, que es el de `docs/07` §2: el modo 1 primero.
        // Ordenarlas por cómo llegaron las lecturas haría que la tabla cambiara de forma según qué se
        // leyó antes, y comparar dos modos pide que estén siempre en el mismo sitio.
        card.rows.map { it.mode } shouldBe listOf(ReadingMode.CONVENTIONAL, ReadingMode.RSVP)
        card.rows.forEach { it.readings shouldBe 1 }
        card.band.shouldNotBeNull().start shouldBe (0.4 plusOrMinus 1e-9)
        card.outsideBand shouldBe 0
    }

    "no promedia lecturas de bandas de dificultad distintas" {
        // Comparar el modo 2 sobre un trozo fácil con el modo 1 sobre uno difícil mide el trozo, no el modo.
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.15),
            reading("p", 2, ReadingMode.RSVP, difficulty = 0.15),
            reading("p", 3, ReadingMode.CONVENTIONAL, difficulty = 0.85),
        )

        val card = modeComparisonOf(readings)

        card.rows.single().mode shouldBe ReadingMode.RSVP
        card.rows.single().readings shouldBe 2
        card.outsideBand shouldBe 1
    }

    "una lectura sin la dificultad de su trozo no se cuela en ninguna barra" {
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42),
            reading("p", 2, ReadingMode.CONVENTIONAL, difficulty = null),
        )

        val card = modeComparisonOf(readings)

        card.rows.single().mode shouldBe ReadingMode.RSVP
        card.withoutSegmentDifficulty shouldBe 1
    }

    "«texto en dos columnas» es una fila propia, aparte de la lectura convencional" {
        // Sin el filtro `readsInColumns`, una séptima condición de lectura se promediaría con la condición
        // de control, que es lo que G90 vino a arreglar.
        val readings = readingsOf(
            reading("p", 1, ReadingMode.CONVENTIONAL, difficulty = 0.42, achievedWpm = 300.0),
            reading("p", 2, ReadingMode.CONVENTIONAL, difficulty = 0.44, achievedWpm = 200.0, columns = 2),
        )

        val card = modeComparisonOf(readings)

        card.rows.map { it.inColumns } shouldBe listOf(false, true)
        card.rows.forEach { it.readings shouldBe 1 }
    }

    "las lecturas sin medir no dan barra y se cuentan aparte, en vez de bajar la media" {
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, achievedWpm = 400.0),
            reading("p", 2, ReadingMode.RSVP, difficulty = 0.42, comprehension = null),
            reading("p", 3, ReadingMode.RSVP, difficulty = 0.42, excluded = true),
        )

        val card = modeComparisonOf(readings)

        card.rows.single().readings shouldBe 1
        card.leftOut.notMeasured shouldBe 1
        card.leftOut.excludedFromAnalysis shouldBe 1
    }

    "cada barra lleva su comprensión, para que no se pueda leer el WPM efectivo solo" {
        val readings = readingsOf(reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, comprehension = 0.9))

        modeComparisonOf(readings).rows.single().meanComprehensionRaw.shouldNotBeNull() shouldBe
            (0.9 plusOrMinus 1e-12)
    }

    "sin ninguna lectura equiparable no hay banda ni filas, y no filas a cero" {
        modeComparisonOf(emptyList()).let {
            it.band.shouldBeNull()
            it.rows.shouldBeEmpty()
        }
    }

    "un sondeo no entra en la media de su modo: lee por encima del techo a propósito" {
        // Si contara, la barra del modo que le tocó el sondeo bajaría y la tarjeta mediría qué modo llevó
        // sondeos (docs/04 §6.5, y el mismo criterio de los niveles en §6.6: «sin sondeos»).
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, achievedWpm = 400.0),
            reading(
                "p",
                2,
                ReadingMode.RSVP,
                difficulty = 0.42,
                achievedWpm = 600.0,
                comprehension = 0.40,
                probe = true,
            ),
        )

        val card = modeComparisonOf(readings)

        card.rows.single().readings shouldBe 1
        card.rows.single().meanEffectiveWpm.shouldNotBeNull() shouldBe (400.0 * corrected(0.80, 4) plusOrMinus 1e-9)
        card.probes shouldBe 1
    }

    "una dificultad de fórmula desconocida no se equipara con otra: se cuentan aparte" {
        // El centinela de las filas anteriores a la v3 y un `difficultyFormulaId` nulo dicen lo mismo: no se
        // sabe si los dos números están en la misma escala, así que compararlos es lo que la tarjeta evita.
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, formulaId = ImportProvenance.UNKNOWN),
            reading("p", 2, ReadingMode.CONVENTIONAL, difficulty = 0.44, formulaId = null),
            reading("p", 3, ReadingMode.RSVP, difficulty = 0.45),
        )

        val card = modeComparisonOf(readings)

        card.difficultyFormulaId shouldBe ImportProvenance.DIFFICULTY_FORMULA
        card.rows.single().readings shouldBe 1
        card.unknownFormula shouldBe 2
    }

    "con la fórmula desconocida en todas no hay ninguna barra, y no una banda de centinelas" {
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, formulaId = ImportProvenance.UNKNOWN),
            reading("p", 2, ReadingMode.CONVENTIONAL, difficulty = 0.44, formulaId = ImportProvenance.UNKNOWN),
        )

        val card = modeComparisonOf(readings)

        card.rows.shouldBeEmpty()
        card.difficultyFormulaId.shouldBeNull()
        card.band.shouldBeNull()
        card.unknownFormula shouldBe 2
    }

    "no promedia dos fórmulas de velocidad efectiva: elige una y cuenta las demás" {
        // Las dos elegibles en Ajustes (docs/10 §122d) dan números distintos del mismo par de velocidad y
        // comprensión: promediarlas movería la barra por un cambio de ajustes y no por el lector.
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42),
            reading("p", 2, ReadingMode.RSVP, difficulty = 0.43),
            reading("p", 3, ReadingMode.CONVENTIONAL, difficulty = 0.44, scoreFormula = ScoreFormula.THRESHOLDED),
            reading("p", 4, ReadingMode.CONVENTIONAL, difficulty = 0.45, scoreFormula = ScoreFormula.NONE),
        )

        val card = modeComparisonOf(readings)

        card.scoreFormulaId shouldBe ScoreFormula.CHANCE_CORRECTED
        card.rows.single().mode shouldBe ReadingMode.RSVP
        card.rows.single().readings shouldBe 2
        card.otherScoreFormula shouldBe 1
        card.unknownScoreFormula shouldBe 1
    }

    "con la fórmula de velocidad efectiva desconocida en todas no hay ninguna barra" {
        // Dos lecturas que no dicen con qué fórmula se midieron tampoco se comparan entre sí: no se sabe si
        // sus números están en la misma escala, que es lo mismo que pasa con la dificultad.
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, difficulty = 0.42, scoreFormula = ScoreFormula.NONE),
            reading("p", 2, ReadingMode.CONVENTIONAL, difficulty = 0.43, scoreFormula = ScoreFormula.NONE),
        )

        val card = modeComparisonOf(readings)

        card.rows.shouldBeEmpty()
        card.scoreFormulaId.shouldBeNull()
        card.band.shouldBeNull()
        card.unknownScoreFormula shouldBe 2
    }

    "invariante: cada lectura medida cae en una sola casilla de la tarjeta, y ninguna se pierde" {
        // Es la propiedad de la que depende que la tarjeta pueda decir «quedan fuera N»: una lectura contada
        // dos veces infla el pie de página, y una que no se cuenta desaparece sin que nadie diga por qué.
        checkAll(PropTestConfig(seed = 20_260_926L), Arb.list(Arb.int(0..6), 1..8)) { kinds ->
            val fixtures = kinds.mapIndexed { i, kind -> variantReading(i + 1, kind) }
            val readings = readingsOf(*fixtures.toTypedArray())
            val card = modeComparisonOf(readings)

            val inBoxes = card.rows.sumOf { it.readings } + card.outsideBand + card.otherFormula +
                card.unknownFormula + card.probes + card.withoutSegmentDifficulty +
                card.otherScoreFormula + card.unknownScoreFormula
            inBoxes shouldBe readings.count { it is DashboardReading.Measured }
        }
    }

    // --- Por género: el mapa de calor ---

    "las dieciséis celdas están siempre, y las que no tienen curva lo dicen" {
        runTest {
            val world = CardsWorld()
            val cells = world.heatMap()

            cells.size shouldBe ModeFamily.entries.size * GenreFamily.entries.size
            cells.forEach { it.shouldBeInstanceOf<GenreHeatCell.Empty>().why shouldBe EmptyCellReason.NO_DATA }
        }
    }

    "con menos de ocho observaciones la celda queda vacía: la sostenible la sostiene el prior" {
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            world.state(bucket, observations = 4, sustainableWpm = 420)

            world.cell(bucket).shouldBeInstanceOf<GenreHeatCell.Empty>()
                .why shouldBe EmptyCellReason.NOT_ENOUGH_OBSERVATIONS
        }
    }

    "una sostenible de 0 es «el objetivo no se alcanza» y no una celda a cero" {
        // Un 0 en el mapa se leería como «sostiene 0 WPM en jurídico».
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket(genre = GenreFamily.SPECIALIZED)
            world.state(bucket, observations = 20, sustainableWpm = 0)

            world.cell(bucket).shouldBeInstanceOf<GenreHeatCell.Empty>()
                .why shouldBe EmptyCellReason.TARGET_UNREACHABLE
        }
    }

    "una celda llena lleva su objetivo, su ± y sobre cuántas observaciones va" {
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            world.state(bucket, observations = 20, sustainableWpm = 430)

            val filled = world.cell(bucket).shouldBeInstanceOf<GenreHeatCell.Filled>()
            filled.wpm shouldBe 430
            filled.band shouldBe SustainableBand.Of(38)
            filled.observations.atMostInFit shouldBe 20
            filled.observations.isWindowed shouldBe false
            filled.target.target.corrected shouldBe (corrected(0.85, 4) plusOrMinus 1e-12)
            // el objetivo es el de hoy y la cifra se calculó con el que hubiera entonces (docs/03 §2.7)
            filled.target.mayDifferFromEstimates shouldBe true
        }
    }

    "el recuento de una celda no promete más lecturas de las que sostienen su número" {
        // El estado acumula sin tope y la curva se ajusta sobre la ventana: con 120 observaciones en el
        // bucket, un «120» junto a un número ajustado con 40 dice que el dato se apoya en tres veces más.
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            world.state(bucket, observations = 120, sustainableWpm = 430)

            val cell = world.cell(bucket).shouldBeInstanceOf<GenreHeatCell.Filled>()
            cell.observations.atMostInFit shouldBe AdaptiveConfig().window
            cell.observations.inBucket shouldBe 120
            cell.observations.isWindowed shouldBe true
        }
    }

    "un ± que es el tope del motor es «no se sabe», y no una banda de ±2000" {
        // El motor devuelve su tope cuando no hay covarianza con la que calcular una banda (PsychometricFit):
        // pintarlo como banda sería enseñar una incertidumbre inventada, y pintarlo como número, otra.
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            world.state(bucket, observations = 20, sustainableWpm = 430, errorWpm = SustainableBand.UNKNOWN_WPM)

            world.cell(bucket).shouldBeInstanceOf<GenreHeatCell.Filled>().band shouldBe SustainableBand.Unknown
        }
    }

    "invariante: un ± solo es una banda si es positivo y por debajo del tope del motor" {
        checkAll(PropTestConfig(seed = 20_260_926L), Arb.int(-10..(SustainableBand.UNKNOWN_WPM + 10))) { error ->
            val expected = if (error in 1 until SustainableBand.UNKNOWN_WPM) {
                SustainableBand.Of(error)
            } else {
                SustainableBand.Unknown
            }
            SustainableBand.of(error) shouldBe expected
        }
        SustainableBand.of(null) shouldBe SustainableBand.Unknown
    }

    "invariante: el recuento que acompaña a una cifra nunca pasa de la ventana del ajuste" {
        checkAll(PropTestConfig(seed = 20_260_926L), Arb.int(0..500), Arb.int(1..200)) { inBucket, window ->
            val observations = FitObservations(inBucket = inBucket, window = window)

            (observations.atMostInFit <= window) shouldBe true
            (observations.atMostInFit <= inBucket) shouldBe true
            observations.isWindowed shouldBe (inBucket > window)
        }
    }

    // --- Velocidad sostenible ---

    "sin ningún ajuste con sostenible la serie no existe, y no es una serie de ceros" {
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            world.update(bucket, index = 0, sustainableWpm = null, curveActive = false)

            world.series(bucket).shouldBeInstanceOf<SustainableSeriesCard.NoData>()
        }
    }

    "la serie solo lleva los ajustes con curva activa y sostenible, en orden, con su tendencia" {
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            // una sesión sin medir repite la anterior y aplanaría la serie: no ocupa sitio (docs/04 §6.5)
            world.update(bucket, index = 0, sustainableWpm = null, curveActive = true)
            listOf(400, 410, 420, 430).forEachIndexed { i, wpm ->
                world.update(bucket, index = i + 1, sustainableWpm = wpm, curveActive = true)
            }

            val series = world.series(bucket).shouldBeInstanceOf<SustainableSeriesCard.Series>()
            series.points.map { it.wpm } shouldBe listOf(400, 410, 420, 430)
            // cuatro puntos no hacen una tendencia (docs/07 §8.3)
            series.trend.shouldBeInstanceOf<DashboardTrend.NotEnoughPoints>().points shouldBe 4
            series.target.target.raw shouldBe 0.85
            // el de hoy, y cada punto se calculó con el que hubiera entonces (docs/03 §2.7)
            series.target.mayDifferFromEstimates shouldBe true
        }
    }

    "un ajuste que no guardó su ± no da una banda de ancho cero" {
        runTest {
            val world = CardsWorld()
            val bucket = DashboardFixtures.bucket()
            world.update(bucket, index = 0, sustainableWpm = 420, curveActive = true, errorWpm = null)

            val series = world.series(bucket).shouldBeInstanceOf<SustainableSeriesCard.Series>()
            series.points.single().band shouldBe SustainableBand.Unknown
        }
    }

    // --- Fatiga vs. velocidad ---

    "cada punto lleva la fatiga de su sesión, y dice con cuántas lecturas la comparte" {
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP),
            reading("p", 2, ReadingMode.CHUNKED),
        )
        val report = fatigueOf("p", visual = 6, mental = 4)

        val card = fatigueVsSpeedOf(readings, listOf(report))

        card.points.size shouldBe 2
        card.points.forEach {
            it.visualFatigue shouldBe 6
            it.mentalFatigue shouldBe 4
            // una sola declaración por sesión: dos puntos verticales no son dos medidas (docs/03 §2.6)
            it.sharedWith shouldBe 2
        }
    }

    "una lectura cuya sesión no declaró fatiga no se dibuja en 0: se cuenta aparte" {
        val readings = readingsOf(reading("p", 1, ReadingMode.RSVP))

        val card = fatigueVsSpeedOf(readings, emptyList())

        card.points.shouldBeEmpty()
        card.withoutReport shouldBe 1
    }

    // --- Transferencia ---

    "la línea base va marcada y cada prueba cuenta el entrenamiento que hubo antes" {
        // la línea base se lee antes de entrenar; las tres sesiones de entrenamiento, después; y la prueba
        // de transferencia al final. El eje cuenta las que empezaron antes de que la prueba terminara.
        val training = (1..3).map { session("e$it", atMillis = it * 100_000L, origin = SessionOrigin.FREE) }
        val baseline = reading("b", 0, ReadingMode.CONVENTIONAL, atMillis = 0, origin = SessionOrigin.BASELINE)
        val transfer = reading(
            "t",
            0,
            ReadingMode.CONVENTIONAL,
            atMillis = 400_000,
            origin = SessionOrigin.TRANSFER_TEST,
        )
        val readings = readingsOf(baseline, transfer)

        val card = transferOf(readings, training + listOf(baseline.session, transfer.session))

        card.points.map { it.isBaseline } shouldBe listOf(true, false)
        card.points.first().trainingSessionsBefore shouldBe 0
        card.points.last().trainingSessionsBefore shouldBe 3
        // la nota de docs/08 §4.3 va siempre
        card.requiresSingleUserNote shouldBe true
    }

    "la serie de transferencia no encadena dos fórmulas de velocidad efectiva" {
        // Es el caso que más engaña de los tres: con la fórmula cambiada a mitad del entrenamiento, dos
        // pruebas igual de buenas valen cosas distintas y el escalón se leería como progreso del lector.
        val first = reading("a", 0, ReadingMode.CONVENTIONAL, atMillis = 1_000, origin = SessionOrigin.BASELINE)
        val second = reading(
            "b",
            0,
            ReadingMode.CONVENTIONAL,
            atMillis = 200_000,
            origin = SessionOrigin.TRANSFER_TEST,
            scoreFormula = ScoreFormula.THRESHOLDED,
        )
        val readings = readingsOf(first, second)

        val card = transferOf(readings, listOf(first.session, second.session))

        card.points.single().isBaseline shouldBe true
        card.scoreFormulaId shouldBe ScoreFormula.CHANCE_CORRECTED
        card.otherScoreFormula shouldBe 1
        card.unknownScoreFormula shouldBe 0
    }

    "las sesiones libres y del programa no son puntos de la tarjeta de transferencia" {
        val readings = readingsOf(reading("p", 1, ReadingMode.RSVP, origin = SessionOrigin.FREE))

        transferOf(readings, emptyList()).points.shouldBeEmpty()
    }

    "la prueba 1 en RSVP no es un punto de transferencia: la serie es del modo 1 (docs/07 §8.2)" {
        // una ronda lee la 1 en RSVP y la 2 en el modo 1 (docs/08 §4.1), las dos medidas: la tarjeta dice
        // «texto convencional no entrenado —modo 1—», así que solo entra la del modo 1, y la línea base
        // sigue entrando y marcada (docs/08 §4.3)
        val baseline = reading("b", 0, ReadingMode.CONVENTIONAL, atMillis = 0, origin = SessionOrigin.BASELINE)
        val rsvp = reading("t", 0, ReadingMode.RSVP, atMillis = 400_000, origin = SessionOrigin.TRANSFER_TEST)
        val control = reading(
            "t",
            2,
            ReadingMode.CONVENTIONAL,
            atMillis = 400_000,
            origin = SessionOrigin.TRANSFER_TEST,
        )
        val readings = readingsOf(baseline, rsvp, control)

        val card = transferOf(readings, listOf(baseline.session, rsvp.session))

        card.points.map { it.isBaseline } shouldBe listOf(true, false)
        card.points.map { it.reading.context.mode } shouldBe listOf(ReadingMode.CONVENTIONAL, ReadingMode.CONVENTIONAL)
        card.points.last().reading.context.stepIndex shouldBe 2
    }

    "una prueba en RSVP sin medir tampoco cuenta como omisión de esta serie: es de otra medida" {
        val rsvp = reading(
            "t",
            0,
            ReadingMode.RSVP,
            atMillis = 400_000,
            comprehension = null,
            origin = SessionOrigin.TRANSFER_TEST,
        )

        val card = transferOf(readingsOf(rsvp), listOf(rsvp.session))

        card.points.shouldBeEmpty()
        card.leftOut.isEmpty shouldBe true
    }

    "el modo 1 en dos columnas de una sesión de transferencia no entra en la serie (docs/10 §119c, G90)" {
        val columns = reading(
            "t",
            0,
            ReadingMode.CONVENTIONAL,
            atMillis = 400_000,
            columns = 2,
            origin = SessionOrigin.TRANSFER_TEST,
        )
        val single = reading("u", 0, ReadingMode.CONVENTIONAL, atMillis = 500_000, origin = SessionOrigin.TRANSFER_TEST)

        val card = transferOf(readingsOf(columns, single), listOf(columns.session, single.session))

        card.points.map { it.reading.context.sessionId } shouldBe listOf("u")
        card.leftOut.isEmpty shouldBe true
    }

    "una tanda de lectura de corrido es una sesión de entrenamiento en el eje, no una por trozo" {
        // De corrido hay una sesión libre por trozo (docs/03 §2.3). Contadas por filas, esta prueba caería en la
        // sesión 42 del eje cuando antes solo se entrenó tres veces: una tanda de 40 trozos y dos sueltas.
        val sittingRows = sittingOf("libro", chunks = 40, fromMillis = 100_000)
        val loose = listOf(
            session("e1", atMillis = 200_000, origin = SessionOrigin.FREE),
            session("e2", atMillis = 300_000, origin = SessionOrigin.LEVEL_PROGRAM),
        )
        val transfer = reading(
            "t",
            0,
            ReadingMode.CONVENTIONAL,
            atMillis = 400_000,
            origin = SessionOrigin.TRANSFER_TEST,
        )

        val card = transferOf(readingsOf(transfer), sittingRows + loose + transfer.session)

        card.points.single().trainingSessionsBefore shouldBe 3
    }

    "el eje del panel y el reloj del calendario cuentan lo mismo, con tandas y sin ellas" {
        // docs/08 §4.1 y §4.3: si contaran distinto, el gráfico pondría la prueba en un punto y la app diría que
        // tocaba en otro. Cada elemento de `sizes` es una tanda de n trozos, o una sesión suelta si n = 1, y la
        // prueba cae justo después de las `before` primeras.
        checkAll(PropTestConfig(seed = 20_260_930L), Arb.list(Arb.int(1..30), 0..12), Arb.int(0..12)) { sizes, cut ->
            val training = sizes.flatMapIndexed { k, n ->
                val from = AXIS_START + k * AXIS_GAP
                val origin = if (k % 2 == 0) SessionOrigin.FREE else SessionOrigin.LEVEL_PROGRAM
                if (n == 1) listOf(session("e$k", atMillis = from, origin = origin)) else sittingOf("t$k", n, from)
            }
            val before = minOf(cut, sizes.size)
            val transfer = reading(
                "p",
                0,
                ReadingMode.CONVENTIONAL,
                atMillis = AXIS_START + before * AXIS_GAP - AXIS_GAP / 2,
                origin = SessionOrigin.TRANSFER_TEST,
            )
            val sessions = training + transfer.session
            val row = TransferTestRecord(
                id = "x", sessionId = "p", stepIndex = 0, probe = 2, textId = "c", segmentId = "c0",
                referenceSegmentId = null, difficultyDelta = null, lengthRatio = null, matched = null,
            )

            val onPanel = transferOf(readingsOf(transfer), sessions).points.single().trainingSessionsBefore
            val onCalendar = TransferSchedule.doneIn(listOf(row), sessions).single().trainingSessionsBefore

            onPanel shouldBe before
            onCalendar shouldBe before
        }
    }

    // --- Retrocesos ---

    "el modo 1 queda fuera por su modo, no por no tener retrocesos" {
        val readings = readingsOf(
            reading("p", 1, ReadingMode.RSVP, backtracks = 5),
            reading("p", 2, ReadingMode.CONVENTIONAL, backtracks = 0),
        )

        val card = backtracksOf(readings)

        card.points.single().reading.context.mode shouldBe ReadingMode.RSVP
        card.points.single().backtracksPer100Words shouldBe (1.0 plusOrMinus 1e-12)
        card.modesWithoutBacktracks shouldBe 1
    }

    "el eje es el WPM pedido: sin él, la lectura no tiene abscisa y se cuenta aparte" {
        val readings = readingsOf(reading("p", 1, ReadingMode.RSVP, backtracks = 5, targetWpm = null, nominalWpm = 0))

        val card = backtracksOf(readings)

        card.points.shouldBeEmpty()
        card.withoutRequestedWpm shouldBe 1
    }

    // --- Volumen ---

    "el volumen sale de los totales del perfil, y sin fila de perfil no son tres ceros" {
        // La fila «local» la escribe la base al nacer o al migrar a la v6: no tenerla no es «no ha entrenado
        // nada», es que no se ha podido leer lo que suma cada cierre, y tres ceros lo contarían como medido.
        volumeOf(null) shouldBe VolumeCard.NoProfile
        volumeOf(profileOf(sessions = 12, millis = 3_600_000, words = 40_000)) shouldBe
            VolumeCard.Totals(sessions = 12, activeMillis = 3_600_000, words = 40_000)
    }
})

/** Una lectura de prueba: el paso con su sesión, para poder clasificarla sin base. */
private class Fixture(
    val session: SessionRecord,
    val step: SessionStepRecord,
)

@Suppress("LongParameterList") // valores neutros con nombre: cada caso pone solo los suyos
private fun reading(
    sessionId: String,
    stepIndex: Int,
    mode: ReadingMode = ReadingMode.RSVP,
    atMillis: Long = 1_000L,
    difficulty: Double? = 0.45,
    achievedWpm: Double = 400.0,
    nominalWpm: Int = 400,
    comprehension: Double? = 0.80,
    excluded: Boolean = false,
    columns: Int = 1,
    backtracks: Int = 0,
    targetWpm: Int? = 400,
    origin: SessionOrigin = SessionOrigin.LEVEL_PROGRAM,
    probe: Boolean = false,
    formulaId: String? = ImportProvenance.DIFFICULTY_FORMULA,
    scoreFormula: String = ScoreFormula.CHANCE_CORRECTED,
): Fixture = Fixture(
    session = session(sessionId, atMillis, origin),
    step = DashboardFixtures.readingStep(
        sessionId = sessionId,
        stepIndex = stepIndex,
        atMillis = atMillis,
        mode = mode,
        nominalWpm = nominalWpm,
        achievedWpm = achievedWpm,
        comprehension = comprehension,
        excluded = excluded,
        targetWpm = targetWpm,
        segmentDifficulty = difficulty,
        backtracks = backtracks,
        columns = columns,
    ).copy(
        // el papel es del paso desde la v7 (docs/04 §6.6) y va por su nombre, como `text.reservedFor`
        role = if (probe) SessionRole.PROBE.name else SessionRole.STANDARD.name,
        difficultyFormulaId = formulaId,
        // una lectura con velocidad efectiva dice con qué fórmula se calculó (docs/04 §7.2)
        scoreFormulaId = if (comprehension == null) ScoreFormula.NONE else scoreFormula,
    ),
)

/** Las siete formas de lectura que «Comparación de modos» reparte en casillas distintas. */
private fun variantReading(
    stepIndex: Int,
    kind: Int,
): Fixture = when (kind) {
    0 -> reading("p", stepIndex, ReadingMode.RSVP, difficulty = 0.42)
    1 -> reading("p", stepIndex, ReadingMode.CONVENTIONAL, difficulty = 0.85)
    2 -> reading("p", stepIndex, ReadingMode.RSVP, difficulty = null)
    3 -> reading("p", stepIndex, ReadingMode.RSVP, difficulty = 0.42, formulaId = ImportProvenance.UNKNOWN)
    4 -> reading("p", stepIndex, ReadingMode.RSVP, difficulty = 0.42, probe = true)
    5 -> reading("p", stepIndex, ReadingMode.RSVP, difficulty = 0.42, scoreFormula = ScoreFormula.THRESHOLDED)
    else -> reading("p", stepIndex, ReadingMode.RSVP, difficulty = 0.42, comprehension = null)
}

private fun session(
    id: String,
    atMillis: Long,
    origin: SessionOrigin = SessionOrigin.LEVEL_PROGRAM,
): SessionRecord = DashboardFixtures.planSession(id, atMillis, SessionPlanKind.FULL, origin)

/**
 * Una tanda de lectura de corrido de [chunks] trozos, como la escribe el lector (fase 9): una sesión libre de
 * un trozo, cerrada, por cada uno, todas con el mismo `sittingId`, la primera en [fromMillis] y cada una un
 * segundo después de la anterior.
 */
private fun sittingOf(
    sittingId: String,
    chunks: Int,
    fromMillis: Long,
): List<SessionRecord> = List(chunks) { i ->
    TestRecords.session(
        id = "$sittingId-$i",
        textId = "libro",
        segmentId = "trozo$i",
        startedAtMillis = fromMillis + i * 1_000L,
        completed = true,
    ).copy(sittingId = sittingId)
}

/** Dónde empieza la primera tanda en el test que compara el panel con el calendario. */
private const val AXIS_START = 1_000_000L

/**
 * Cuánto va de una tanda a la siguiente en ese test: de sobra para sus trozos (30 como mucho, uno por
 * segundo) y para el minuto de la lectura de la prueba (`DashboardFixtures.STEP_MILLIS`), así que la prueba,
 * puesta a mitad de un hueco, no se solapa con ninguna.
 */
private const val AXIS_GAP = 200_000L

/** Clasifica las lecturas de prueba juntas, como lo hace el panel. */
private fun readingsOf(vararg fixtures: Fixture): List<DashboardReading> = dashboardReadingsOf(
    sessions = fixtures.map { it.session }.distinctBy { it.id },
    steps = fixtures.map { it.step },
)

private fun fatigueOf(
    sessionId: String,
    visual: Int,
    mental: Int,
): FatigueReportRecord = FatigueReportRecord(
    sessionId = sessionId,
    visualFatigue = visual,
    mentalFatigue = mental,
    perceivedDifficulty = null,
    concentration = null,
    subvocalization = null,
    note = null,
    recordedAt = Instant.EPOCH,
    secondsSinceSessionEnd = 0,
)

private fun profileOf(
    sessions: Int,
    millis: Long,
    words: Long,
): UserProfileRecord = UserProfileRecord(
    id = SessionLifecycle.LOCAL_PROFILE,
    createdAt = Instant.EPOCH,
    displayName = null,
    baselineWpm = null,
    baselineComprehension = null,
    baselineMeasuredAt = null,
    currentLevel = 1,
    maxWpmEverRecorded = 0,
    bestComprehension = null,
    totalSessions = sessions,
    totalActiveMillis = millis,
    totalWordsProcessed = words,
    preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED,
    fatigueStreak = 0,
)

/** El mundo de las tarjetas que leen el adaptativo. */
private class CardsWorld {
    private val profiles = FakeProfileRepository()
    private val adaptive = FakeAdaptiveRepository(profiles)
    private val settings = FakeSettingsRepository()
    private val observeHeatMap = ObserveGenreHeatMap(adaptive, settings)
    private val observeSeries = ObserveSustainableSeries(adaptive, settings)

    suspend fun heatMap(): List<GenreHeatCell> = observeHeatMap().first()

    suspend fun cell(bucket: AdaptiveBucket): GenreHeatCell = heatMap().single { it.bucket == bucket }

    suspend fun series(bucket: AdaptiveBucket): SustainableSeriesCard = observeSeries(bucket).first()

    suspend fun state(
        bucket: AdaptiveBucket,
        observations: Int,
        sustainableWpm: Int,
        errorWpm: Int = DEFAULT_ERROR,
    ) {
        adaptive.upsert(
            AdaptiveStateRecord(
                bucket = bucket,
                priorAsymptote = 0.92,
                priorW50 = 450.0,
                priorSlope = 90.0,
                w50 = 450.0,
                slope = 90.0,
                asymptote = 0.92,
                fitConfidence = observations.toDouble() / (observations + 8),
                observationCount = observations,
                currentTargetWpm = 400,
                sustainableWpm = sustainableWpm,
                sustainableWpmError = errorWpm,
                plateauDetected = false,
                plateauWpm = null,
                lastComprehension = 0.85,
                consecutiveHighComprehension = 0,
                consecutiveLowComprehension = 0,
                sessionsSinceProbe = 0,
                fatigueCap = null,
                updatedAt = Instant.EPOCH,
            ),
        )
    }

    suspend fun update(
        bucket: AdaptiveBucket,
        index: Int,
        sustainableWpm: Int?,
        curveActive: Boolean,
        errorWpm: Int? = DEFAULT_ERROR,
    ) {
        adaptive.recordUpdate(
            DashboardFixtures.update(
                id = "u$index",
                bucket = bucket,
                atMillis = 1_000L + index,
                wpm = 400.0,
                comprehensionRaw = 0.85,
                sustainableWpm = sustainableWpm,
                curveActive = curveActive,
                // la columna es nullable: una fila sin ± tiene que poder escribirse para ver qué se enseña
            ).copy(sustainableWpmError = sustainableWpm?.let { errorWpm }),
        )
    }

    private companion object {
        /** El «±38» de docs/07 §7.4, que es el que traen las filas de prueba. */
        const val DEFAULT_ERROR = 38
    }
}
