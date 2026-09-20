package app.lectio.feature.stats

import app.lectio.core.model.ReadingMode
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * **La regla 2 de `CLAUDE.md` en una pantalla de listas.**
 *
 * Una media de WPM que incluyera sesiones sin comprensión sería exactamente el número que el
 * proyecto no enseña: sube con las sesiones rápidas y mal medidas, y nada la respalda. Estos
 * tests fijan que las tres medias van sobre el mismo subconjunto y que el resto se dice aparte.
 */
class StatsSummaryTest : StringSpec({

    fun row(
        id: String,
        wpm: Double,
        comprehension: Double?,
        effective: Double? = comprehension?.let { wpm * it },
    ) = SessionRow(
        id = id,
        title = "El suelo que baja",
        startedAt = Instant.EPOCH,
        mode = ReadingMode.RSVP,
        achievedWpm = wpm,
        comprehension = comprehension,
        effectiveWpm = effective,
        excluded = false,
    )

    "sin sesiones no hay medias, y eso no es un cero" {
        val resumen = summaryOf(emptyList())

        resumen.total shouldBe 0
        resumen.measured shouldBe 0
        resumen.meanWpm.shouldBeNull()
        resumen.meanComprehension.shouldBeNull()
        resumen.meanEffectiveWpm.shouldBeNull()
    }

    "sin ninguna medida tampoco, por rápido que se haya leído" {
        // Es el caso de todo el que lee sin responder: tres sesiones a 800 WPM y ni una medida no
        // dan «800 WPM de media», dan «ninguna medida».
        val resumen = summaryOf(listOf(row("a", 800.0, null), row("b", 820.0, null)))

        resumen.total shouldBe 2
        resumen.measured shouldBe 0
        resumen.meanWpm.shouldBeNull()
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
            conUnaSinMedir.meanWpm!! shouldBe (350.0 plusOrMinus 0.01)
        }
        conUnaSinMedir.measured shouldBe 2
        conUnaSinMedir.unmeasured shouldBe 1
    }

    "y las tres medias salen del mismo subconjunto, para que se puedan comparar entre sí" {
        val resumen = summaryOf(listOf(row("a", 300.0, 0.90), row("b", 400.0, 0.70), row("c", 900.0, null)))

        resumen.meanComprehension!! shouldBe (0.80 plusOrMinus 0.001)
        withClue("300·0,90 = 270 y 400·0,70 = 280, media 275") {
            resumen.meanEffectiveWpm!! shouldBe (275.0 plusOrMinus 0.01)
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
        conExcluida.meanWpm!! shouldBe (350.0 plusOrMinus 0.01)
    }

    "una sesión medida pero sin velocidad efectiva no rompe las otras dos medias" {
        // Pasa con una sesión antigua recalculada con una fórmula que ya no se conoce: la
        // comprensión está y la efectiva no. Se cuenta donde se puede y no donde no.
        val resumen = summaryOf(listOf(row("a", 300.0, 0.90, effective = null), row("b", 400.0, 0.70)))

        resumen.measured shouldBe 2
        resumen.meanWpm!! shouldBe (350.0 plusOrMinus 0.01)
        resumen.meanEffectiveWpm!! shouldBe (280.0 plusOrMinus 0.01)
    }
})
