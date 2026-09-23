package app.lectio.feature.reader

import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.StartSuggestion
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/** Una sesión abierta del lector sobre el trozo `k1` del texto `t`, con lo justo cambiado en cada caso. */
private fun session(
    mode: ReadingMode = ReadingMode.RSVP,
    plannedBy: SessionOrigin = SessionOrigin.FREE,
    levelId: Int? = null,
    role: String = SessionRole.STANDARD.name,
) = SessionRecord(
    id = "s", profileId = SessionLifecycle.LOCAL_PROFILE, startedAt = Instant.EPOCH, endedAt = null, mode = mode,
    textId = "t", segmentId = "k1", levelId = levelId, plannedBy = plannedBy, role = role, experimentRunId = null,
    experimentArm = null, textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.5,
    difficultyFormulaId = "DIFFICULTY_1", wordsPresented = 0, charsPresented = 0, syllablesPresented = 0,
    activeMillis = 0, nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null,
    comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = SessionLifecycle.NO_SCORE,
    retentionImmediate = null, backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = false,
    timingValid = true, extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = true,
    timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
    config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null),
)

/**
 * Lo que el lector decide sobre el programa de niveles y la velocidad de partida (docs/07 §6, §7.1
 * y §2.4): qué es la lectura según la ruta o la sesión retomada, con qué WPM y papel empieza, qué
 * sigue al cierre y qué no se deja cambiar en una sesión del programa.
 */
class ReaderProgramTest : StringSpec({
    val table = LevelTable()

    "la ruta: con nivel es del programa y va sobre la página; sin él, lo que pida; un nivel que no existe, libre" {
        ReaderProgram.levelFromRoute(4, table) shouldBe table[4]
        ReaderProgram.levelFromRoute(null, table).shouldBeNull()
        ReaderProgram.levelFromRoute(12, table).shouldBeNull()
        ReaderProgram.origin(table[4], null, requestedGuided = false, resumed = null, false, table) shouldBe
            ReaderProgram.Origin(level = table[4], role = null, guided = true)
        ReaderProgram.origin(null, null, requestedGuided = false, resumed = null, false, table) shouldBe
            ReaderProgram.Origin(level = null, role = null, guided = false)
        ReaderProgram.origin(null, null, requestedGuided = true, resumed = null, false, table) shouldBe
            ReaderProgram.Origin(level = null, role = null, guided = true)
    }

    "una sesión del programa retomada sigue siéndolo: su nivel, su papel y su modo, aunque la ruta no traiga nivel" {
        val resumed = session(
            mode = ReadingMode.GUIDED_FIXATIONS,
            plannedBy = SessionOrigin.LEVEL_PROGRAM,
            levelId = 3,
            role = SessionRole.PROBE.name,
        )
        ReaderProgram.origin(null, null, requestedGuided = false, resumed = resumed, false, table) shouldBe
            ReaderProgram.Origin(level = table[3], role = SessionRole.PROBE, guided = true)
    }

    "la sesión retomada manda sobre la ruta: una libre sigue libre aunque la ruta pida un nivel" {
        val free = session(mode = ReadingMode.RSVP_ORP)
        ReaderProgram.origin(table[2], SessionRole.PROBE, requestedGuided = true, free, false, table) shouldBe
            ReaderProgram.Origin(level = null, role = SessionRole.STANDARD, guided = false)
    }

    "lo decidido en una carga anterior (G12, leer otra vez) se conserva sin sesión retomada" {
        ReaderProgram.origin(table[5], SessionRole.PROBE, requestedGuided = true, resumed = null, false, table) shouldBe
            ReaderProgram.Origin(level = table[5], role = SessionRole.PROBE, guided = true)
    }

    "la calibración no es del programa ni va sobre la página" {
        ReaderProgram.origin(table[4], SessionRole.PROBE, requestedGuided = true, resumed = null, true, table) shouldBe
            ReaderProgram.Origin(level = null, role = null, guided = false)
    }

    "el nivel de una sesión guardada: solo si la planificó el programa y la tabla lo tiene" {
        val rows = listOf(
            session(plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = 6) to table[6],
            session(plannedBy = SessionOrigin.FREE, levelId = 6) to null,
            session(plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = null) to null,
            session(plannedBy = SessionOrigin.EXPERIMENT, levelId = 2) to null,
            session(plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = 42) to null,
        )
        rows.forEach { (stored, level) ->
            withClue("${stored.plannedBy} con nivel ${stored.levelId}") {
                ReaderProgram.levelOf(stored, table) shouldBe level
            }
        }
    }

    "el papel guardado; una fila sin papel registrado (anterior a la v6) es corriente" {
        ReaderProgram.roleOf(session(role = SessionRole.PROBE.name)) shouldBe SessionRole.PROBE
        ReaderProgram.roleOf(session(role = SessionRole.STANDARD.name)) shouldBe SessionRole.STANDARD
        ReaderProgram.roleOf(session(role = SessionRole.NOT_RECORDED)) shouldBe SessionRole.STANDARD
    }

    "el origen que guarda la sesión" {
        ReaderProgram.sessionOrigin(table[1]) shouldBe SessionOrigin.LEVEL_PROGRAM
        ReaderProgram.sessionOrigin(null) shouldBe SessionOrigin.FREE
    }

    "se pregunta al adaptativo solo si la lectura no trae velocidad" {
        ReaderProgram.needsSuggestion(carriedWpm = null).shouldBeTrue()
        ReaderProgram.needsSuggestion(carriedWpm = 320).shouldBeFalse()
    }

    "el WPM y el papel de partida: el papel va con la velocidad, y todo dentro del rango de los ajustes" {
        val probe = StartSuggestion(345, SessionRole.PROBE, fromAdaptive = true)
        val target = StartSuggestion(300, SessionRole.STANDARD, fromAdaptive = true)
        val settings = StartSuggestion(250, SessionRole.STANDARD, fromAdaptive = false)
        // carriedWpm, carriedRole, sugerencia → esperado; ajustes: 250 de partida, de 100 a 600
        val rows = listOf(
            Triple(null, null, probe) to ReaderProgram.Start(345, SessionRole.PROBE),
            Triple(null, null, target) to ReaderProgram.Start(300, SessionRole.STANDARD),
            Triple(null, null, settings) to ReaderProgram.Start(250, SessionRole.STANDARD),
            // la consulta falló: los ajustes, con papel corriente
            Triple(null, null, null) to ReaderProgram.Start(250, SessionRole.STANDARD),
            // reabierta por G12 o retomada: la velocidad que llevaba y su papel, sin mirar la sugerencia
            Triple(410, SessionRole.PROBE, null) to ReaderProgram.Start(410, SessionRole.PROBE),
            Triple(410, SessionRole.STANDARD, probe) to ReaderProgram.Start(410, SessionRole.STANDARD),
            // una velocidad traída sin papel no se etiqueta como sondeo
            Triple(410, null, probe) to ReaderProgram.Start(410, SessionRole.STANDARD),
            // por encima del tope o por debajo del mínimo, al borde
            Triple(null, null, StartSuggestion(750, SessionRole.STANDARD, true)) to
                ReaderProgram.Start(600, SessionRole.STANDARD),
            Triple(80, SessionRole.STANDARD, null) to ReaderProgram.Start(100, SessionRole.STANDARD),
        )
        rows.forEach { (input, expected) ->
            val (wpm, role, suggestion) = input
            withClue("traída $wpm/$role, sugerencia $suggestion") {
                ReaderProgram.start(wpm, role, suggestion, defaultWpm = 250, minWpm = 100, maxWpm = 600) shouldBe
                    expected
            }
        }
    }

    "al cerrar: el cuestionario directo solo en una sesión del programa completa" {
        // programa, completa, trozo → siguiente paso
        val rows = listOf(
            Triple(true, true, true) to ReaderProgram.AfterClose.MEASURE,
            Triple(true, true, false) to ReaderProgram.AfterClose.MEASURE,
            Triple(true, false, true) to ReaderProgram.AfterClose.OFFER_NEXT_CHUNK,
            Triple(true, false, false) to ReaderProgram.AfterClose.SUMMARY,
            Triple(false, true, true) to ReaderProgram.AfterClose.OFFER_NEXT_CHUNK,
            Triple(false, false, true) to ReaderProgram.AfterClose.OFFER_NEXT_CHUNK,
            Triple(false, true, false) to ReaderProgram.AfterClose.SUMMARY,
            Triple(false, false, false) to ReaderProgram.AfterClose.SUMMARY,
        )
        rows.forEach { (input, expected) ->
            val (program, completed, chunk) = input
            withClue("programa $program, completa $completed, trozo $chunk") {
                ReaderProgram.afterClose(program, completed, chunk) shouldBe expected
            }
        }
    }

    "en una sesión del programa la guía y las palabras por fijación son del nivel; lo demás, no" {
        val locked = listOf(
            ReaderIntent.SetGuideLevel(GuideLevel.ZONE.level),
            ReaderIntent.CycleGuideLevel,
            ReaderIntent.SetWordsPerFixation(3),
        )
        locked.forEach { withClue("$it") { ReaderProgram.lockedByLevel(it).shouldBeTrue() } }
        val free = listOf(
            ReaderIntent.SetFixationsPerLine(2),
            ReaderIntent.ToggleOrp,
            ReaderIntent.SetTimingMode(TimingModeId.CONSTANT),
            ReaderIntent.SpeedUp,
            ReaderIntent.RequestExit,
        )
        free.forEach { withClue("$it") { ReaderProgram.lockedByLevel(it).shouldBeFalse() } }
    }

    "volver de Ajustes reabre la sesión solo si cambió lo que se ve; en el programa, la guía es del nivel" {
        // G12 cierra la sesión como incompleta: en una del programa, la medida se perdería para nada
        val before = UserPreferences()
        val level3 = table[3] // guía 2 y dos palabras por fijación; los ajustes, guía 3
        fun reopens(
            now: UserPreferences,
            guided: Boolean,
            level: LevelDefinition?,
        ) = ReaderProgram.reopensAfterSettings(before, now, "NONE", orpAbSeed = null, guided, level)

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
        val presented = ReaderProgram.presented(snapshot, guided = true, table[4])
        presented.guideLevel shouldBe table[4].presentation.guideLevel
        presented.wordsPerFixation shouldBe table[4].presentation.wordsPerFixation
        ReaderProgram.presented(snapshot, guided = false, null) shouldBe snapshot
        ReaderProgram.presented(snapshot, guided = true, null).guideLevel shouldBe 1
    }
})
