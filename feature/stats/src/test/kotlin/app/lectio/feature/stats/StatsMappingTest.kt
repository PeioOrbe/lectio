package app.lectio.feature.stats

import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.ui.text.DrillThresholdBound
import app.lectio.core.ui.text.DrillThresholdKind
import app.lectio.core.ui.text.DrillThresholdLabel
import app.lectio.domain.ConventionalColumns
import app.lectio.domain.conventionalPage
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.feature.stats.StatsFixtures.pass
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/**
 * De las sesiones y sus pasos a las estadísticas (docs/03 §2.4 y docs/04 §6.6, docs/07 §8.3): las
 * medias salen de las lecturas, cada paso en su modo; una sesión de un texto da lo mismo que antes, por
 * su espejo; y los ejercicios, con su último umbral y sin tendencia por debajo de cinco umbrales.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class StatsMappingTest : StringSpec({

    "una sesión de un texto es una lectura, la de su paso 0: la misma que su fila" {
        val session = StatsFixtures.session("a")
        val mirrored = readingsOf(session, emptyList())
        val stored = readingsOf(session, listOf(SessionStepRecord.mirrorOf(session)))

        mirrored shouldContainExactly listOf(
            ReadingRow(
                ReadingMode.RSVP,
                420.0,
                0.83,
                session.effectiveWpm,
                false,
                scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
            ),
        )
        withClue("leer el paso 0 de la base o tomar el espejo da lo mismo") { stored shouldBe mirrored }
    }

    "cada lectura lleva la fórmula de su velocidad efectiva, la de su paso: dos fórmulas no se promedian (G331)" {
        val other = StatsFixtures.reading("p", 8, ReadingMode.GUIDED_FIXATIONS, 298.0, 0.83, forLevel = true)
            .copy(scoreFormulaId = ScoreFormula.THRESHOLDED)
        val steps = StatsFixtures.fullSteps("p").map { if (it.forLevel) other else it }
        val readings = readingsOf(StatsFixtures.session("p", kind = SessionPlanKind.FULL), steps)

        withClue("las fijaciones y los grupos no tienen comprensión, y su fórmula es el centinela") {
            readings.map { it.scoreFormulaId } shouldContainExactly listOf(
                ScoreFormula.NONE,
                ScoreFormula.CHANCE_CORRECTED,
                ScoreFormula.CHANCE_CORRECTED,
                ScoreFormula.NONE,
                ScoreFormula.THRESHOLDED,
            )
        }
    }

    "una lectura de un texto que no presentó ninguna palabra no tiene números ni cuenta como lectura (P1)" {
        // Se abrió y se salió: `achievedWpm` es el 0 de dividir cero entre cero. Un «WPM real 0» se leería
        // como una medida (docs/00 P1, regla 2), y las lecturas son las que empezaron (docs/07 §8.3).
        val empty = StatsFixtures.session("z", wpm = 0.0, comprehension = null, words = 0)
        empty.achievedWpm shouldBe 0.0
        val row = sessionRowOf(empty, emptyList(), mapOf("t-z" to "Cartas desde el faro"))

        row.achievedWpm.shouldBeNull()
        row.comprehension.shouldBeNull()
        row.effectiveWpm.shouldBeNull()
        withClue("la fila sigue saliendo, con su título y su modo: no se borra nada") {
            row.title shouldBe "Cartas desde el faro"
            row.mode shouldBe ReadingMode.RSVP
        }
        readingsOf(empty, emptyList()).shouldBeEmpty()
        readingsOf(empty, listOf(SessionStepRecord.mirrorOf(empty))).shouldBeEmpty()
        withClue("y no entra en el total de lecturas del resumen") {
            summaryOf(readingsOf(empty, emptyList()), sessions = 1).total shouldBe 0
        }
    }

    "la fila de un experimento lleva los números, el título y el modo de su única lectura (docs/08 §3)" {
        // Un experimento no tiene texto del nivel —no cuenta para ninguno, docs/04 §6.6— pero lee un solo
        // texto, en la condición de su brazo: esa lectura resume la sesión.
        val steps = StatsFixtures.experimentSteps("e", mode = ReadingMode.RSVP_ORP)
        val read = steps.single { it.textId != null }
        val row = sessionRowOf(
            StatsFixtures.session("e", kind = SessionPlanKind.EXPERIMENT, wpm = 0.0, comprehension = null),
            steps,
            mapOf("exp-1" to "El suelo que baja"),
        )

        row.planKind shouldBe SessionPlanKind.EXPERIMENT
        row.title shouldBe "El suelo que baja"
        row.mode shouldBe ReadingMode.RSVP_ORP
        withClue("los números de la lectura, con su comprensión al lado (regla 2), y no los de la fila") {
            row.achievedWpm shouldBe 410.0
            row.comprehension shouldBe 0.75
            row.effectiveWpm.shouldNotBeNull()
            row.effectiveWpm shouldBe read.effectiveWpm
        }
        row.excluded shouldBe false
    }

    "un experimento cerrado antes de empezar su lectura sale sin números: ni un 0 WPM" {
        val steps = StatsFixtures.experimentSteps("e", started = false)
        val row = sessionRowOf(
            StatsFixtures.session("e", kind = SessionPlanKind.EXPERIMENT, wpm = 0.0, comprehension = null),
            steps,
            mapOf("exp-1" to "El suelo que baja"),
        )

        row.achievedWpm.shouldBeNull()
        row.comprehension.shouldBeNull()
        row.effectiveWpm.shouldBeNull()
        row.mode shouldBe ReadingMode.RSVP_ORP
        readingsOf(StatsFixtures.session("e", kind = SessionPlanKind.EXPERIMENT), steps).shouldBeEmpty()
    }

    "una ronda de transferencia no tiene números en su fila; sus pruebas cuentan cada una en su modo" {
        // docs/08 §4.1: lee varias pruebas, y ninguna resume la sesión.
        val session = StatsFixtures.session("t", kind = SessionPlanKind.TRANSFER, wpm = 0.0, comprehension = null)
        val steps = StatsFixtures.transferSteps("t")
        val row = sessionRowOf(session, steps, mapOf("tr-1" to "Uno", "tr-2" to "Dos"))

        row.planKind shouldBe SessionPlanKind.TRANSFER
        withClue("lee varias pruebas y ninguna resume la sesión: sin título y sin números") {
            row.title shouldBe ""
            row.achievedWpm.shouldBeNull()
            row.comprehension.shouldBeNull()
            row.effectiveWpm.shouldBeNull()
        }
        withClue("sus lecturas siguen en las medias, cada una en el modo en que se leyó") {
            readingsOf(session, steps).map { it.mode to it.achievedWpm } shouldContainExactly listOf(
                ReadingMode.RSVP to 380.0,
                ReadingMode.CONVENTIONAL to 250.0,
            )
            summaryOf(readingsOf(session, steps), sessions = 1, hasPlans = true).measured shouldBe 2
        }
    }

    "un experimento abierto y abandonado sin presentar ninguna palabra sale sin números: su 0 no es una medida" {
        // La lectura se marca al abrirse (`markStepStarted`): empezada, pero sin una sola palabra presentada.
        // Su «WPM real 0» es el mismo que B5 quita de una lectura vacía (docs/00 P1, regla 2).
        val steps = StatsFixtures.experimentSteps("e").map {
            if (it.textId == null) {
                it
            } else {
                it.copy(wordsPresented = 0, achievedWpm = 0.0, comprehension = null, effectiveWpm = null)
            }
        }
        val row = sessionRowOf(
            StatsFixtures.session("e", kind = SessionPlanKind.EXPERIMENT, wpm = 0.0, comprehension = null),
            steps,
            mapOf("exp-1" to "El suelo que baja"),
        )

        row.achievedWpm.shouldBeNull()
        row.comprehension.shouldBeNull()
        row.effectiveWpm.shouldBeNull()
        withClue("la fila sigue diciendo de qué texto y en qué modo: solo faltan los números") {
            row.title shouldBe "El suelo que baja"
            row.mode shouldBe ReadingMode.RSVP_ORP
        }
    }

    "una ronda de transferencia de una sola prueba tampoco tiene números: no es un experimento" {
        // Una ronda parcial existe —una prueba sin texto no impide las otras, `TransferPlan.Ready` solo pide
        // una—, y leer un solo texto no la convierte en la lectura que resume la sesión: eso es del experimento.
        val session = StatsFixtures.session("t", kind = SessionPlanKind.TRANSFER, wpm = 0.0, comprehension = null)
        val steps = StatsFixtures.transferSteps("t").filter { it.stepIndex < 2 }
        val row = sessionRowOf(session, steps, mapOf("tr-1" to "Uno", "tr-2" to "Dos"))

        withClue("sin título y sin números, como la ronda de dos pruebas") {
            row.title shouldBe ""
            row.achievedWpm.shouldBeNull()
            row.comprehension.shouldBeNull()
            row.effectiveWpm.shouldBeNull()
        }
        withClue("su prueba sigue contando en las medias de su modo") {
            readingsOf(session, steps).map { it.mode to it.achievedWpm } shouldContainExactly listOf(
                ReadingMode.RSVP to 380.0,
            )
        }
    }

    "una sesión con plan aporta cada lectura a su modo, con su propia comprensión y exclusión" {
        val session = StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 298.0)
        val readings = readingsOf(session, StatsFixtures.fullSteps("p"))

        readings.map { it.mode } shouldContainExactly listOf(
            ReadingMode.GUIDED_FIXATIONS,
            ReadingMode.RSVP,
            ReadingMode.RSVP_ORP,
            ReadingMode.CHUNKED,
            ReadingMode.GUIDED_FIXATIONS,
        )
        withClue("las preguntas tienen comprensión pero no leen: no son lecturas") {
            readings.size shouldBe 5
        }
        val summary = summaryOf(readings, sessions = 1, hasPlans = true)
        withClue("la media del modo 5 es la del texto del nivel, no la de la fila ADAPTIVE") {
            summary.byMode.none { it.mode == ReadingMode.ADAPTIVE } shouldBe true
            summary.byMode.single { it.mode == ReadingMode.GUIDED_FIXATIONS }.meanWpm shouldBe 298.0
        }
    }

    "las lecturas del par, de tres preguntas, no son una medida por sí solas: no entran en las medias (G51)" {
        val session = StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 298.0)
        val summary = summaryOf(readingsOf(session, StatsFixtures.fullSteps("p")), sessions = 1, hasPlans = true)

        withClue("con tres ítems un porcentaje finge una resolución que no hay (docs/06 §7)") {
            summary.byMode.map { it.mode } shouldContainExactly listOf(ReadingMode.GUIDED_FIXATIONS)
            summary.measured shouldBe 1
        }
        withClue("van aparte, en recuento y por modo, como en el resumen de la sesión: «2 de 3», no «67 %»") {
            summary.counted shouldContainExactly listOf(
                CountedMode(ReadingMode.RSVP, readings = 1, correct = 2, items = 3),
                CountedMode(ReadingMode.RSVP_ORP, readings = 1, correct = 3, items = 3),
            )
        }
        withClue("no son «sin medir»: sin medir quedan las fijaciones y los grupos, que no tienen preguntas") {
            summary.unmeasured shouldBe 2
            summary.total shouldBe summary.measured + summary.fewItems + summary.unmeasured
        }
    }

    "cada lectura lleva los ítems de sus inmediatas; la retención y una sesión de un texto no los dan" {
        val session = StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 298.0)
        withClue("RSVP 3 y RSVP con ORP 3, aunque el RSVP tenga además su retención de 3; el nivel, 6") {
            readingsOf(session, StatsFixtures.fullSteps("p")).map { it.items } shouldContainExactly
                listOf(null, 3, 3, null, 6)
        }
        readingsOf(StatsFixtures.session("a"), emptyList()).single().measuresAlone shouldBe true
    }

    "una lectura del plan que no empezó no cuenta; una sesión abierta, ninguna" {
        val notStarted = StatsFixtures.reading("p", 8, ReadingMode.GUIDED_FIXATIONS, 0.0, null, started = false)
        val steps = StatsFixtures.fullSteps("p").map { if (it.stepIndex == 8) notStarted else it }
        readingsOf(StatsFixtures.session("p", kind = SessionPlanKind.FULL), steps).size shouldBe 4
        readingsOf(StatsFixtures.session("o", open = true), emptyList()).shouldBeEmpty()
    }

    "la fila de una sesión con plan lleva el modo y el título del texto del nivel, y no el modo ADAPTIVE" {
        val session = StatsFixtures.session("p", kind = SessionPlanKind.SHORT, wpm = 298.0)
        val row = sessionRowOf(session, StatsFixtures.fullSteps("p"), mapOf("level" to "El suelo que baja"))

        row.mode shouldBe ReadingMode.GUIDED_FIXATIONS
        row.title shouldBe "El suelo que baja"
        row.planKind shouldBe SessionPlanKind.SHORT
        withClue("los números, los de la fila: son los del texto del nivel, con su comprensión (regla 2)") {
            row.achievedWpm shouldBe 298.0
            row.comprehension shouldBe 0.83
        }
        sessionRowOf(StatsFixtures.session("a"), emptyList(), mapOf("t-a" to "Otro")).let {
            it.mode shouldBe ReadingMode.RSVP
            it.title shouldBe "Otro"
        }
    }

    "la fila de una sesión con plan va con la exclusión de su texto del nivel, no con la de la sesión" {
        val abandoned = StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 298.0, excluded = true)
        withClue("la sesión quedó a medias, pero su texto del nivel se leyó entero y dentro del análisis") {
            sessionRowOf(abandoned, StatsFixtures.fullSteps("p"), emptyMap()).excluded shouldBe false
        }
        val badTiming = StatsFixtures.fullSteps("p").map {
            if (it.forLevel) it.copy(excludedFromAnalysis = true) else it
        }
        val row = sessionRowOf(StatsFixtures.session("p", kind = SessionPlanKind.FULL), badTiming, emptyMap())
        row.excluded shouldBe true
    }

    "una sesión con plan cerrada antes de su texto del nivel no tiene números en su fila: ni un 0 WPM" {
        val notStarted = StatsFixtures.shortAbandonedSteps("p").single { it.forLevel }.copy(stepIndex = 8)
        val steps = StatsFixtures.fullSteps("p").map { if (it.forLevel) notStarted else it }
        val row = sessionRowOf(
            StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 0.0, comprehension = null, excluded = true),
            steps,
            mapOf("level" to "El suelo que baja"),
        )
        row.achievedWpm.shouldBeNull()
        row.comprehension.shouldBeNull()
        row.effectiveWpm.shouldBeNull()
        withClue("el título y el modo siguen siendo los del paso que no se leyó") {
            row.title shouldBe "El suelo que baja"
            row.mode shouldBe ReadingMode.GUIDED_FIXATIONS
        }
    }

    "el texto continuo en dos columnas no se promedia con la condición de control del modo 1" {
        // docs/10 §119c: se guarda con el modo 1 y `cfg_columnCount = 2` es lo único que lo separa de él.
        val page = StatsFixtures.reading("c", 0, ReadingMode.CONVENTIONAL, 240.0, 0.8, textId = "base-1")
        val columns = StatsFixtures.reading("c", 2, ReadingMode.CONVENTIONAL, 180.0, 0.8, columns = 2)
        val readings = readingsOf(
            StatsFixtures.session("c", kind = SessionPlanKind.FULL, wpm = 240.0),
            listOf(page, StatsFixtures.questions("c", 1, about = 0, count = 6), columns) +
                StatsFixtures.questions("c", 3, about = 2, count = 6),
        )

        readings.map { it.inColumns } shouldContainExactly listOf(false, true)
        val summary = summaryOf(readings, sessions = 1, hasPlans = true)
        withClue("dos condiciones distintas: la página entera y las dos columnas, cada una con su media") {
            summary.byMode.map { it.mode to it.inColumns } shouldContainExactly listOf(
                ReadingMode.CONVENTIONAL to false,
                ReadingMode.CONVENTIONAL to true,
            )
            summary.byMode.map { it.meanWpm } shouldContainExactly listOf(240.0, 180.0)
            summary.byMode.map { it.measured } shouldContainExactly listOf(1, 1)
        }
    }

    "en recuento, las columnas también van aparte del modo 1 (G51 y docs/10 §119c juntos)" {
        val page = StatsFixtures.reading("c", 0, ReadingMode.CONVENTIONAL, 240.0, 2.0 / 3, textId = "base-1")
        val columns = StatsFixtures.reading("c", 2, ReadingMode.CONVENTIONAL, 180.0, 1.0, columns = 2)
        val readings = readingsOf(
            StatsFixtures.session("c", kind = SessionPlanKind.FULL, wpm = 240.0),
            listOf(page, StatsFixtures.questions("c", 1, about = 0, count = 3), columns) +
                StatsFixtures.questions("c", 3, about = 2, count = 3),
        )

        summaryOf(readings, sessions = 1, hasPlans = true).counted shouldContainExactly listOf(
            CountedMode(ReadingMode.CONVENTIONAL, readings = 1, correct = 2, items = 3, inColumns = false),
            CountedMode(ReadingMode.CONVENTIONAL, readings = 1, correct = 3, items = 3, inColumns = true),
        )
    }

    "una lectura libre en dos columnas lo dice en su fila, y no se llama lectura convencional" {
        val free = StatsFixtures.session("c", mode = ReadingMode.CONVENTIONAL)
        val inColumns = free.copy(config = free.config.conventionalPage(null, ConventionalColumns.TWO))

        sessionRowOf(free, emptyList(), emptyMap()).inColumns shouldBe false
        sessionRowOf(inColumns, emptyList(), emptyMap()).inColumns shouldBe true
        withClue("y su lectura, la de su paso 0, va a la media de las columnas") {
            readingsOf(inColumns, emptyList()).single().inColumns shouldBe true
        }
    }

    "la fila de una línea base lleva el modo de su primera lectura, no el ADAPTIVE de la sesión" {
        val session = StatsFixtures.session("b", kind = SessionPlanKind.BASELINE, wpm = 0.0, comprehension = null)
        val row = sessionRowOf(session, StatsFixtures.baselineSteps("b"), mapOf("base-1" to "El suelo que baja"))

        withClue("la línea base lee dos textos en el modo 1: nadie leyó en «entrenamiento adaptativo»") {
            row.mode shouldBe ReadingMode.CONVENTIONAL
            session.mode shouldBe ReadingMode.ADAPTIVE
        }
        withClue("y ninguno de los dos resume la sesión: sin título y sin números (docs/07 §6.2)") {
            row.title shouldBe ""
            row.achievedWpm.shouldBeNull()
            row.comprehension.shouldBeNull()
        }
        withClue("sus dos lecturas sí cuentan, cada una en la media del modo 1") {
            summaryOf(readingsOf(session, StatsFixtures.baselineSteps("b")), 1, hasPlans = true)
                .byMode.single().measured shouldBe 2
        }
    }

    "un ejercicio: su último umbral que cuenta, con su nivel, y cuántas pasadas lleva" {
        val history = listOf(
            pass(DrillType.VISUAL_FIELD, 3.0, minutes = 1),
            pass(DrillType.VISUAL_FIELD, 3.5, minutes = 2),
            pass(DrillType.VISUAL_FIELD, 9.0, minutes = 3, timingValid = false),
        )
        val stat = drillStatsOf(mapOf(DrillType.VISUAL_FIELD to history)).single()

        stat.passes shouldBe 3
        withClue("la del timing no válido no midió lo pedido: el último umbral es el de la anterior") {
            stat.last shouldBe LastThreshold("A", DrillThresholdLabel(DrillThresholdKind.DEGREES, 3.5))
        }
        stat.measures shouldBe 2
        stat.trend.shouldBeNull()
    }

    "sin cinco umbrales comparables no hay tendencia (docs/07 §8.3); con cinco, la recta" {
        fun oddOneOut(i: Int) =
            pass(DrillType.ODD_ONE_OUT, 1.0 * i, 1L * i, unit = ParameterUnit.FRAMES, millis = 200.0 - i * 10)
        val four = (1..4).map { oddOneOut(it) }
        drillStatsOf(mapOf(DrillType.ODD_ONE_OUT to four)).single().trend.shouldBeNull()

        val five = four + oddOneOut(5)
        val trend = drillStatsOf(mapOf(DrillType.ODD_ONE_OUT to five)).single().trend.shouldNotBeNull()
        withClue("190, 180, 170, 160 y 150 ms caen en una recta: de 190 a 150") {
            trend.from shouldBe (190.0 plusOrMinus 1e-9)
            trend.to shouldBe (150.0 plusOrMinus 1e-9)
            trend.points shouldBe 5
        }
    }

    "un límite censurado no es una medida: se enseña como último umbral y no entra en la tendencia" {
        val history = (1..5).map { pass(DrillType.VISUAL_FIELD, 3.0 + it / 10.0, it.toLong()) } +
            pass(DrillType.VISUAL_FIELD, 5.5, 6, censoring = Censoring.AT_CEILING)
        val stat = drillStatsOf(mapOf(DrillType.VISUAL_FIELD to history)).single()

        stat.last.shouldNotBeNull().label.bound shouldBe DrillThresholdBound.AT_LEAST
        stat.measures shouldBe 5
        stat.trend.shouldNotBeNull().points shouldBe 5
    }

    "los umbrales de otro nivel no entran en la serie del último" {
        val history =
            (1..5).map { pass(DrillType.NUMBER_FLASH, 5.0, it.toLong(), level = 1, unit = ParameterUnit.DIGITS) } +
                pass(DrillType.NUMBER_FLASH, 4.0, 6, level = 2, unit = ParameterUnit.DIGITS)
        val stat = drillStatsOf(mapOf(DrillType.NUMBER_FLASH to history)).single()

        stat.last.shouldNotBeNull().levelName shouldBe "2"
        stat.measures shouldBe 1
        stat.trend.shouldBeNull()
    }

    "sin ninguna pasada que cuente no hay último umbral; sin pasadas, el ejercicio no sale" {
        val stat = drillStatsOf(
            mapOf(
                DrillType.LETTER_FLASH to
                    listOf(pass(DrillType.LETTER_FLASH, 4.0, 1, unit = ParameterUnit.LETTERS, timingValid = false)),
            ),
        ).single()
        stat.last.shouldBeNull()
        stat.passes shouldBe 1
        drillStatsOf(mapOf(DrillType.COUNTING to emptyList())).shouldBeEmpty()
    }

    "los ejercicios salen en el orden de la lista: el campo visual y las columnas primero" {
        val stats = drillStatsOf(
            mapOf(
                DrillType.COUNTING to listOf(pass(DrillType.COUNTING, 9.0, 1, unit = ParameterUnit.ITEMS)),
                DrillType.VISUAL_FIELD to listOf(pass(DrillType.VISUAL_FIELD, 3.0, 2)),
            ),
        )
        stats.map { it.type } shouldContainExactly listOf(DrillType.VISUAL_FIELD, DrillType.COUNTING)
    }

    "la recta pasa por la media y sus extremos son los de la serie si está en línea" {
        val series = Arb.list(Arb.double(1.0..500.0, includeNaNs = false), 5..30)
        checkAll(PropTestConfig(seed = SEED), series) { values ->
            val trend = trendOf(values).shouldNotBeNull()
            withClue("la media de la recta en sus extremos es la media de la serie") {
                ((trend.from + trend.to) / 2) shouldBe (values.average() plusOrMinus 1e-6)
            }
        }
        trendOf(List(4) { 1.0 }).shouldBeNull()
    }
})

private const val SEED = 20_260_924L
