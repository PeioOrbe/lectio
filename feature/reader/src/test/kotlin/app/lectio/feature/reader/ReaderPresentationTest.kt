package app.lectio.feature.reader

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.UserPreferences
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Con qué configuración se presenta una lectura y cuándo volver de Ajustes la reabre (G12, docs/07
 * §6): lo que el nivel de una sesión del programa impone no cuenta como cambio, porque no cambia lo
 * que se ve.
 */
class ReaderPresentationTest : StringSpec({
    val table = LevelTable()

    "volver de Ajustes reabre la sesión solo si cambió lo que se ve; en el programa, la guía es del nivel" {
        // G12 cierra la sesión como incompleta: en una del programa, la medida se perdería para nada
        val before = UserPreferences()
        val level3 = table[3] // guía 2 y dos palabras por fijación; los ajustes, guía 3
        fun reopens(
            now: UserPreferences,
            guided: Boolean,
            level: LevelDefinition?,
        ) = ReaderPresentation.reopensAfterSettings(before, now, "NONE", orpAbSeed = null, guided, level)

        // (lo cambiado, guiada, nivel) → reabre
        val rows = listOf(
            Triple(before.copy(guideLevel = 1), true, level3) to false,
            Triple(before.copy(wordsPerFixation = 3), true, level3) to false,
            Triple(before.copy(fontSizeSp = 40f), true, level3) to false,
            // lo que el nivel no fija sigue reabriendo: las zonas del modo 5 salen de las fijaciones por renglón
            Triple(before.copy(fixationsPerLine = 2), true, level3) to true,
            // sin nivel, la guía del modo 5 es la de los ajustes
            Triple(before.copy(guideLevel = 1), true, null) to true,
            Triple(before.copy(fontSizeSp = 40f), true, null) to false,
            // en el RSVP la letra cuenta
            Triple(before.copy(fontSizeSp = 40f), false, null) to true,
            Triple(before, true, level3) to false,
        )
        rows.forEach { (input, expected) ->
            val (now, guided, level) = input
            withClue("guiada $guided, nivel ${level?.id}, ahora $now") { reopens(now, guided, level) shouldBe expected }
        }
    }

    "la lectura del programa se presenta con la guía y las palabras por fijación de su nivel, también sobre la página" {
        val snapshot = SessionConfigSnapshot.of(UserPreferences(guideLevel = 1), "NONE", orpAbSeed = null)
        val presented = ReaderPresentation.presented(snapshot, guided = true, table[4])
        presented.guideLevel shouldBe table[4].presentation.guideLevel
        presented.wordsPerFixation shouldBe table[4].presentation.wordsPerFixation
        ReaderPresentation.presented(snapshot, guided = false, null) shouldBe snapshot
        ReaderPresentation.presented(snapshot, guided = true, null).guideLevel shouldBe 1
    }
})
