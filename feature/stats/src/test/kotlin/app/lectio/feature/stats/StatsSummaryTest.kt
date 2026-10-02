package app.lectio.feature.stats

import app.lectio.core.model.ReadingMode
import app.lectio.engine.metrics.ScoreFormula
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlin.math.roundToInt

/**
 * **La regla 2 de `CLAUDE.md` en una pantalla de listas.**
 *
 * Una media de WPM que incluyera sesiones sin comprensión sería exactamente el número que el
 * proyecto no enseña: sube con las sesiones rápidas y mal medidas, y nada la respalda. Estos
 * tests fijan que las tres medias van sobre el mismo subconjunto, que el resto se dice aparte,
 * desde la fase 4, que cada modo tiene las suyas y, desde la fase 6, que salen de las lecturas (los
 * pasos que leen) y no de las sesiones, y que una lectura de menos de cuatro ítems no entra en ellas (G51).
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class StatsSummaryTest : StringSpec({

    /**
     * Una lectura: la de una sesión de un texto, o un paso de lectura de una sesión con plan. Con comprensión,
     * medida con la fórmula de por defecto, como sale de la app; sin ella, el centinela.
     */
    @Suppress("UnusedParameter", "LongParameterList") // el nombre dice en cada caso qué lectura es
    fun row(
        name: String,
        wpm: Double,
        comprehension: Double?,
        effective: Double? = comprehension?.let { wpm * it },
        mode: ReadingMode = ReadingMode.RSVP,
        formula: String = if (comprehension == null) ScoreFormula.NONE else ScoreFormula.CHANCE_CORRECTED,
    ) = ReadingRow(
        mode = mode,
        achievedWpm = wpm,
        comprehension = comprehension,
        effectiveWpm = effective,
        excluded = false,
        scoreFormulaId = formula,
    )

    "la velocidad efectiva no se pinta nunca sin su etiqueta: se anuncia haya medias o no (P2)" {
        // Una lectura medida pero fuera del análisis no entra en las medias y **conserva** su efectiva:
        // la fila la pinta, y la nota «es una hipótesis de esta app» salía después del retorno de arriba.
        fun sessionRow(effective: Double?) = SessionRow(
            id = "s",
            title = "Un texto",
            startedAt = java.time.Instant.EPOCH,
            mode = ReadingMode.RSVP,
            achievedWpm = 420.0,
            comprehension = 0.8,
            effectiveWpm = effective,
            excluded = true,
        )

        val excluded = row("fuera del análisis", wpm = 420.0, comprehension = 0.8).copy(excluded = true)
        val state = StatsUiState(
            loading = false,
            sessions = listOf(sessionRow(effective = 312.0)),
            summary = summaryOf(listOf(excluded)),
        )
        withClue("sin medias, pero la fila pinta una efectiva: la etiqueta hace falta igual") {
            state.summary.measured shouldBe 0
            state.showsEffectiveWpm shouldBe true
        }
        withClue("con medias, siempre") {
            StatsUiState(
                loading = false,
                summary = summaryOf(listOf(row("medida", wpm = 420.0, comprehension = 0.8))),
            ).showsEffectiveWpm shouldBe true
        }
        withClue("y sin ninguna efectiva que pintar, no se anuncia lo que no sale") {
            StatsUiState(loading = false, sessions = listOf(sessionRow(effective = null)))
                .showsEffectiveWpm shouldBe false
        }
    }

    "sin sesiones no hay medias, y eso no es un cero" {
        val resumen = summaryOf(emptyList())

        resumen.total shouldBe 0
        resumen.measured shouldBe 0
        resumen.byMode.shouldBeEmpty()
    }

    "sin ninguna medida tampoco, por rápido que se haya leído" {
        // Es el caso de todo el que lee sin responder: tres sesiones a 800 WPM y ni una medida no
        // dan «800 WPM de media», dan «ninguna medida».
        val resumen = summaryOf(listOf(row("a", 800.0, null), row("b", 820.0, null)))

        resumen.total shouldBe 2
        resumen.measured shouldBe 0
        resumen.byMode.shouldBeEmpty()
        resumen.unmeasured shouldBe 2
    }

    "la media de WPM va solo sobre las medidas: una sin medir no la sube" {
        val conUnaSinMedir = summaryOf(
            listOf(
                row("a", 300.0, 0.90),
                row("b", 400.0, 0.70),
                row("rápida y a ciegas", 900.0, null),
            ),
        )

        withClue("con las tres serían 533; con las dos medidas, 350") {
            conUnaSinMedir.byMode.single().meanWpm shouldBe (350.0 plusOrMinus 0.01)
        }
        conUnaSinMedir.measured shouldBe 2
        conUnaSinMedir.unmeasured shouldBe 1
    }

    "y las tres medias salen del mismo subconjunto, para que se puedan comparar entre sí" {
        val resumen = summaryOf(listOf(row("a", 300.0, 0.90), row("b", 400.0, 0.70), row("c", 900.0, null)))

        val rsvp = resumen.byMode.single()
        rsvp.measured shouldBe 2
        rsvp.meanComprehension shouldBe (0.80 plusOrMinus 0.001)
        withClue("300·0,90 = 270 y 400·0,70 = 280, media 275") {
            rsvp.meanEffectiveWpm!! shouldBe (275.0 plusOrMinus 0.01)
        }
    }

    "una sesión excluida del análisis no entra en las medias, aunque esté medida" {
        // `excludedFromAnalysis` significa «esta no entra en las series que se analizan» (docs/03
        // §2.3). Si entrara en la media, el campo no significaría eso.
        val conExcluida = summaryOf(
            listOf(row("a", 300.0, 0.90), row("b", 400.0, 0.70), row("c", 900.0, 0.95).copy(excluded = true)),
        )

        conExcluida.measured shouldBe 2
        conExcluida.excluded shouldBe 1
        conExcluida.byMode.single().meanWpm shouldBe (350.0 plusOrMinus 0.01)
    }

    "una sesión medida pero sin velocidad efectiva no rompe las otras dos medias" {
        // Pasa con una sesión antigua recalculada con una fórmula que ya no se conoce: la
        // comprensión está y la efectiva no. Se cuenta donde se puede y no donde no.
        val resumen = summaryOf(listOf(row("a", 300.0, 0.90, effective = null), row("b", 400.0, 0.70)))

        resumen.measured shouldBe 2
        resumen.byMode.single().meanWpm shouldBe (350.0 plusOrMinus 0.01)
        resumen.byMode.single().meanEffectiveWpm!! shouldBe (280.0 plusOrMinus 0.01)
    }

    "las medias van por modo: una página sin ritmo y el RSVP no se promedian juntos" {
        // Leer una página a 250 WPM y RSVP a 450 no da «350 de media»: da dos condiciones, que son
        // las que comparan los experimentos (docs/08 §3). Una media de las dos subiría o bajaría con
        // cuántas sesiones hubo de cada una, no con cómo se lee. Y el marcapasos es otro modo (§54d).
        val resumen = summaryOf(
            listOf(
                row("a", 450.0, 0.80),
                row("b", 250.0, 0.90, mode = ReadingMode.CONVENTIONAL),
                row("c", 270.0, 0.70, mode = ReadingMode.CONVENTIONAL_PACED),
                row("d", 430.0, 0.60),
            ),
        )

        resumen.measured shouldBe 4
        resumen.byMode.map { it.mode } shouldContainExactly
            listOf(ReadingMode.CONVENTIONAL, ReadingMode.RSVP, ReadingMode.CONVENTIONAL_PACED)
        resumen.byMode.map { it.measured } shouldContainExactly listOf(1, 2, 1)
        resumen.byMode[0].meanWpm shouldBe (250.0 plusOrMinus 0.01)
        resumen.byMode[1].meanWpm shouldBe (440.0 plusOrMinus 0.01)
        resumen.byMode[1].meanComprehension shouldBe (0.70 plusOrMinus 0.001)
    }

    "la velocidad efectiva media sale de una sola fórmula: la de más lecturas, y las otras se cuentan (G331)" {
        // docs/10 §122d deja elegir dos fórmulas en Ajustes y dan números distintos de la misma lectura
        // (docs/04 §7.2): promediarlas haría subir o bajar la media por un ajuste y no por el lector.
        val resumen = summaryOf(
            listOf(
                row("a", 300.0, 0.90),
                row("b", 400.0, 0.70),
                row("con umbral", 500.0, 0.80, effective = 400.0, formula = ScoreFormula.THRESHOLDED),
            ),
        )

        val rsvp = resumen.byMode.single()
        withClue("270 y 280 con la corregida por azar: 275, sin los 400 de la de umbral (con ella serían 316,7)") {
            rsvp.meanEffectiveWpm!! shouldBe (275.0 plusOrMinus 0.01)
        }
        resumen.scoreFormulaId shouldBe ScoreFormula.CHANCE_CORRECTED
        resumen.otherScoreFormula shouldBe 1
        resumen.unknownScoreFormula shouldBe 0
        withClue("el WPM y la comprensión no dependen de la fórmula: van sobre las tres medidas") {
            resumen.measured shouldBe 3
            rsvp.measured shouldBe 3
            rsvp.meanWpm shouldBe (400.0 plusOrMinus 0.01)
            rsvp.meanComprehension shouldBe (0.80 plusOrMinus 0.001)
        }
    }

    "a igualdad de lecturas manda la primera fórmula vista, y una sin fórmula se cuenta aparte" {
        val resumen = summaryOf(
            listOf(
                row("con umbral", 500.0, 0.80, effective = 400.0, formula = ScoreFormula.THRESHOLDED),
                row("corregida", 300.0, 0.90),
                row("sin decir cuál", 600.0, 0.50, formula = ScoreFormula.NONE),
            ),
        )

        resumen.scoreFormulaId shouldBe ScoreFormula.THRESHOLDED
        resumen.otherScoreFormula shouldBe 1
        resumen.unknownScoreFormula shouldBe 1
        resumen.byMode.single().meanEffectiveWpm!! shouldBe (400.0 plusOrMinus 0.01)
    }

    "con una sola fórmula no hay nada fuera, y el resumen sale como antes" {
        val resumen = summaryOf(listOf(row("a", 300.0, 0.90), row("b", 400.0, 0.70), row("c", 900.0, null)))

        resumen.scoreFormulaId shouldBe ScoreFormula.CHANCE_CORRECTED
        resumen.otherScoreFormula shouldBe 0
        resumen.unknownScoreFormula shouldBe 0
        resumen.byMode.single().meanEffectiveWpm!! shouldBe (275.0 plusOrMinus 0.01)
        resumen.measured shouldBe 2
        resumen.unmeasured shouldBe 1
    }

    "sin ninguna lectura medida no hay fórmula que nombrar: ni el centinela" {
        val resumen = summaryOf(listOf(row("a", 800.0, null)))

        resumen.scoreFormulaId.shouldBeNull()
        resumen.otherScoreFormula shouldBe 0
        resumen.unknownScoreFormula shouldBe 0
    }

    "ninguna lectura de menos de cuatro ítems entra en una media en porcentaje: va al recuento, y cada una a un sitio" {
        // G51: con menos de cuatro ítems un porcentaje es el ruido. Sin ítems conocidos (una sesión de un
        // texto), la comprensión existe solo con cuatro o más, y cuenta como medida.
        val reading = Arb.bind(
            Arb.enum<ReadingMode>(),
            Arb.double(100.0..900.0, includeNaNs = false),
            Arb.int(1..8).orNull(0.3),
            Arb.double(0.0..1.0, includeNaNs = false).orNull(0.2),
            Arb.boolean(),
        ) { mode, wpm, items, fraction, excluded ->
            val comprehension = fraction?.let { f -> items?.let { (f * it).roundToInt().toDouble() / it } ?: f }
            ReadingRow(mode, wpm, comprehension, comprehension?.let { wpm * it }, excluded, items = items)
        }
        checkAll(PropTestConfig(seed = SEED), Arb.list(reading, 0..30)) { readings ->
            val summary = summaryOf(readings)
            val inAnalysis = readings.filter { it.comprehension != null && !it.excluded }
            val measured = inAnalysis.filter { it.items == null || it.items >= FLOOR }
            val few = inAnalysis.filter { it.items != null && it.items < FLOOR }

            summary.measured shouldBe measured.size
            summary.byMode.sumOf { it.measured } shouldBe measured.size
            ReadingMode.entries.forEach { mode ->
                val rows = measured.filter { it.mode == mode }
                summary.byMode.singleOrNull { it.mode == mode }?.let {
                    it.measured shouldBe rows.size
                    it.meanComprehension shouldBe (rows.mapNotNull { r -> r.comprehension }.average() plusOrMinus 1e-9)
                }
            }
            summary.counted.sumOf { it.readings } shouldBe few.size
            summary.counted.sumOf { it.items } shouldBe few.sumOf { checkNotNull(it.items) }
            withClue("los aciertos son los de cada lectura: su bruta por sus ítems, que el generador hizo exacta") {
                summary.counted.sumOf { it.correct } shouldBe
                    few.sumOf { (checkNotNull(it.comprehension) * checkNotNull(it.items)).roundToInt() }
                summary.counted.all { it.correct in 0..it.items } shouldBe true
            }
            summary.total shouldBe summary.measured + summary.fewItems + summary.unmeasured
        }
    }
})

private const val SEED = 20_260_924L

/** El suelo de G51 (`StepQuestionSplit.MIN_SCORING_ITEMS`), escrito aquí para no probar el código con el código. */
private const val FLOOR = 4
