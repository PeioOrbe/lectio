package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Una sesión con plan de principio a fin (docs/07 §7.1 y docs/02 §4): empezarla con todos sus pasos,
 * seguirla paso a paso, marcar el calentamiento, cerrarla terminada o a medias, y retomarla.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TrainingSessionTest : StringSpec({

    "empezar escribe la sesión, con el género y la configuración del paso del nivel, y todos sus pasos pendientes" {
        runTest {
            val h = TrainingHarness()
            h.atLevel(2)
            h.own("x", chunks = 8)
            val plan = h.ready(SessionPlanKind.FULL)
            val id = h.start(plan, h.device.copy(powerSaveActive = true))

            val session = h.sessions.get(id).shouldNotBeNull()
            session.planKind shouldBe SessionPlanKind.FULL
            session.mode shouldBe ReadingMode.ADAPTIVE
            session.plannedBy shouldBe SessionOrigin.LEVEL_PROGRAM
            session.levelId shouldBe 2
            session.role shouldBe SessionRole.STANDARD.name
            withClue("la fila no nombra texto ni trozo: los nombran sus pasos") {
                session.textId.shouldBeNull()
                session.segmentId.shouldBeNull()
            }
            session.textGenre shouldBe h.texts.get("x")!!.genre
            session.config shouldBe plan.levelStep!!.config
            session.nominalWpm shouldBe plan.levelStep!!.targetWpm
            session.isOpen.shouldBeTrue()
            session.powerSaveActive.shouldBeTrue()
            session.excludedFromAnalysis.shouldBeTrue()

            val steps = h.sessions.stepsOf(id)
            steps shouldBe plan.steps.map { it.toRecord(id) }
            steps.all { it.status == StepStatus.PENDING && it.startedAt == null }.shouldBeTrue()
            withClue("solo los pasos que leen nombran un texto (el contrato de SessionStepRecord.textId)") {
                steps.map { it.textId } shouldContainExactly
                    listOf(null, "x", null, "x", null, "x", null, "x", "x", null, null)
            }
            steps[8].forLevel.shouldBeTrue()
            steps[8].targetWpm shouldBe 250
            steps[1].textGenre shouldBe h.texts.get("x")!!.genre
            withClue("cada paso congela la dificultad de **su trozo**, no solo la del libro (docs/03 §2.1)") {
                val chunks = h.texts.segments("x", SegmentKind.CHUNK)
                steps.filter { it.textId != null }.forEach { step ->
                    step.textDifficultyScore shouldBe h.texts.get("x")!!.difficultyScore
                    step.segmentDifficultyScore shouldBe chunks.single { it.id == step.segmentId }.difficultyScore
                }
                withClue("y no son la misma cifra: el par lee dos trozos seguidos, y no son igual de difíciles") {
                    steps[3].segmentDifficultyScore shouldNotBe steps[5].segmentDifficultyScore
                    steps[3].segmentDifficultyScore shouldNotBe steps[3].textDifficultyScore
                }
            }
            withClue("un paso que no lee no tiene ninguna de las dos") {
                steps.filter { it.textId == null }.forEach { it.segmentDifficultyScore.shouldBeNull() }
            }
        }
    }

    "el paso siguiente es el primero pendiente, hasta que no queda ninguno" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)

            val visited = mutableListOf<StepDestination>()
            while (true) {
                val next = h.next(id)
                if (next !is NextStepResult.Next) {
                    next shouldBe NextStepResult.AllDone
                    break
                }
                val destination = next.destination
                destination.total shouldBe 11
                visited += destination
                if (destination is StepDestination.Warmup) {
                    h.warmup(id, destination.step.stepIndex, skipped = false).shouldBeTrue()
                } else {
                    h.done(id, destination.step.stepIndex)
                }
            }
            visited.map { it::class.simpleName } shouldContainExactly listOf(
                "Warmup", "Reading", "Drill", "Reading", "Questions", "Reading", "Questions", "Reading", "Reading",
                "Questions", "Questions",
            )
            val reading = visited[1].shouldBeInstanceOf<StepDestination.Reading>()
            (reading.textId to reading.segmentId) shouldBe ("x" to "xk0")
            reading.mode shouldBe ReadingMode.GUIDED_FIXATIONS
            visited[2].shouldBeInstanceOf<StepDestination.Drill>().drillType shouldBe DrillType.VISUAL_FIELD
            val retention = visited[10].shouldBeInstanceOf<StepDestination.Questions>()
            listOf(retention.aboutStepIndex, retention.delayBucket, retention.questionCount) shouldBe
                listOf(3, DelayBucket.MIN_10, 3)

            h.finish(id)
            h.next(id) shouldBe NextStepResult.Closed
            h.next("no-existe") shouldBe NextStepResult.Closed
        }
    }

    "el calentamiento se hace o se salta, y el salto queda registrado; marcarlo dos veces no cambia nada" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val skipped = h.started(SessionPlanKind.FULL)
            h.warmup(skipped, 0, skipped = true).shouldBeTrue()
            val step = h.sessions.step(skipped, 0).shouldNotBeNull()
            step.status shouldBe StepStatus.SKIPPED
            step.skipReason shouldBe StepSkipReason.SKIPPED_BY_READER
            step.startedAt.shouldBeNull()
            step.completedAt shouldBe h.clock.instant()
            h.warmup(skipped, 0, skipped = false).shouldBeFalse()
            h.sessions.step(skipped, 0)!!.status shouldBe StepStatus.SKIPPED

            val done = h.started(SessionPlanKind.FULL)
            val began = h.clock.instant()
            h.clock.advance(Duration.ofMinutes(2))
            h.warmup(done, 0, skipped = false, startedAt = began).shouldBeTrue()
            val warm = h.sessions.step(done, 0).shouldNotBeNull()
            warm.status shouldBe StepStatus.DONE
            warm.completed.shouldBeTrue()
            (warm.startedAt to warm.completedAt) shouldBe (began to h.clock.instant())
            withClue("solo el calentamiento") {
                shouldThrow<IllegalArgumentException> { h.warmup(done, 1, skipped = true) }
            }
        }
    }

    "terminar cierra la sesión con lo sumado de sus pasos y la velocidad y la comprensión del paso del nivel" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = true)
            for (index in 1..10) {
                h.done(id, index) { step ->
                    if (step.forLevel) {
                        step.copy(
                            comprehension = 5.0 / 6,
                            comprehensionCorrected = 0.78,
                            effectiveWpm = 187.0,
                            scoreFormulaId = "chance_corrected_v1",
                            // quien lee subió la velocidad a mitad del paso: el nominal final no es el de partida
                            nominalWpm = 275,
                            achievedWpm = 240.0,
                        )
                    } else {
                        step
                    }
                }
            }
            withClue("la retención sin preguntas bastantes no hace incompleta la sesión") {
                val retention = h.sessions.step(id, 10)!!
                h.sessions.updateStep(
                    retention.copy(status = StepStatus.SKIPPED, skipReason = StepSkipReason.NOT_ENOUGH_ITEMS),
                )
            }
            h.clock.advance(Duration.ofMinutes(27))

            val closed = h.finish(id)
            closed.isOpen.shouldBeFalse()
            closed.endedAt shouldBe h.clock.instant()
            closed.completed.shouldBeTrue()
            closed.excludedFromAnalysis.shouldBeFalse()
            closed.wordsPresented shouldBe 5 * TrainingHarness.WORDS
            withClue("tiempo activo: las cinco lecturas y el campo visual") {
                closed.activeMillis shouldBe 6 * TrainingHarness.ACTIVE_MILLIS
            }
            closed.achievedWpm shouldBe 240.0
            withClue("el WPM nominal, el del paso del nivel al terminarlo, no el de partida de la fila") {
                closed.nominalWpm shouldBe 275
            }
            closed.comprehension shouldBe 5.0 / 6
            closed.comprehensionCorrected shouldBe 0.78
            closed.effectiveWpm shouldBe 187.0
            closed.scoreFormulaId shouldBe "chance_corrected_v1"
            h.sessions.get(id) shouldBe closed

            val profile = h.profiles.local()
            (profile.totalSessions to profile.totalWordsProcessed) shouldBe (1 to (5L * TrainingHarness.WORDS))
            withClue("cerrar otra vez no cambia el final ni vuelve a sumar") {
                h.clock.advance(Duration.ofMinutes(1))
                h.finish(id) shouldBe closed
                h.profiles.local().totalSessions shouldBe 1
            }
        }
    }

    "terminar con un paso pendiente falla; con una lectura que no llegó al final, la sesión queda incompleta" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = false)
            for (index in 1..9) h.done(id, index)
            shouldThrow<IllegalStateException> { h.finish(id) }
            h.sessions.get(id)!!.isOpen.shouldBeTrue()

            h.done(id, 10)
            h.done(id, 7) { it.copy(completed = false) } // un salto hacia delante en los grupos (G18)
            val closed = h.finish(id)
            closed.completed.shouldBeFalse()
            closed.excludedFromAnalysis.shouldBeTrue()
        }
    }

    "el timing inválido o un texto mal extraído en un paso dejan la sesión fuera del análisis" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8, extractionQuality = 0.2)
            val id = h.started(SessionPlanKind.FULL)
            withClue("la calidad de la extracción se congela en el paso al planificar") {
                h.sessions.step(id, 1)!!.extractionQualityLow.shouldBeTrue()
                h.sessions.step(id, 0)!!.extractionQualityLow.shouldBeFalse()
            }
            h.warmup(id, 0, skipped = false)
            for (index in 1..10) h.done(id, index)
            h.finish(id).excludedFromAnalysis.shouldBeTrue()

            val other = TrainingHarness()
            other.own("y", chunks = 8)
            val valid = other.started(SessionPlanKind.FULL)
            other.warmup(valid, 0, skipped = false)
            for (index in 1..10) other.done(valid, index) { if (index == 3) it.copy(timingValid = false) else it }
            val closed = other.finish(valid)
            closed.timingValid.shouldBeFalse()
            closed.excludedFromAnalysis.shouldBeTrue()
        }
    }

    "abandonar cierra incompleta y conserva lo hecho: los pasos se quedan como están y se suman una vez" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = false)
            h.done(id, 1) { it.copy(excludedFromAnalysis = false) }
            // el paso 3 a medias: sus fragmentos guardados, sin terminar
            val half = h.sessions.step(id, 3)!!
                .copy(startedAt = h.clock.instant(), wordsPresented = 200, activeMillis = 40_000)
            h.sessions.updateStep(half)

            val closed = h.abandon(id).shouldNotBeNull()
            closed.isOpen.shouldBeFalse()
            closed.completed.shouldBeFalse()
            closed.excludedFromAnalysis.shouldBeTrue()
            closed.wordsPresented shouldBe TrainingHarness.WORDS + 200
            closed.comprehension.shouldBeNull()
            closed.achievedWpm shouldBe 0.0
            withClue("el WPM nominal de la fila se queda en el de partida: el paso del nivel no se leyó") {
                closed.nominalWpm shouldBe 250
            }
            val steps = h.sessions.stepsOf(id)
            steps[1].status shouldBe StepStatus.DONE
            steps[1].excludedFromAnalysis.shouldBeFalse()
            steps[3] shouldBe half
            steps.drop(4).all { it.status == StepStatus.PENDING }.shouldBeTrue()
            h.profiles.local().totalSessions shouldBe 1

            h.abandon(id) shouldBe closed
            h.profiles.local().totalSessions shouldBe 1
            h.next(id) shouldBe NextStepResult.Closed
            h.abandon("no-existe").shouldBeNull()
        }
    }

    "una sesión con plan se ofrece para retomar aunque su modo no sea de lectura, y sigue por su paso pendiente" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)
            h.clock.advance(Duration.ofMinutes(20))
            h.lifecycle.resumable()?.id shouldBe id
            h.warmup(id, 0, skipped = false)
            h.done(id, 1)

            withClue("la ventana cuenta desde el último paso terminado, no desde el comienzo") {
                h.clock.advance(Duration.ofMinutes(25))
                h.lifecycle.resumable()?.id shouldBe id
            }
            h.next(id).shouldBeInstanceOf<NextStepResult.Next>().destination.step.stepIndex shouldBe 2

            h.clock.advance(Duration.ofMinutes(31))
            h.lifecycle.resumable().shouldBeNull()
            val expired = h.sessions.get(id).shouldNotBeNull()
            expired.isOpen.shouldBeFalse()
            expired.completed.shouldBeFalse()
            withClue("caducada, se cierra con lo sumado de sus pasos") {
                expired.wordsPresented shouldBe TrainingHarness.WORDS
            }
            h.profiles.local().totalWordsProcessed shouldBe TrainingHarness.WORDS.toLong()
        }
    }

    "«Seguir leyendo» no toma la fila de una sesión con plan: tras abandonarla sigue en el primer trozo sin leer" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = false)
            h.done(id, 1)
            h.sessions.updateStep(h.sessions.step(id, 3)!!.copy(startedAt = h.clock.instant(), wordsPresented = 100))
            h.abandon(id)
            withClue("la fila de la sesión no nombra trozo; el del paso del nivel, xk4, nadie lo empezó") {
                h.sessions.get(id)!!.segmentId.shouldBeNull()
                h.sessions.step(id, 8)!!.segmentId shouldBe "xk4"
            }

            val overview = ObserveTextOverview(h.texts, h.sessions)("x").first().shouldNotBeNull()
            overview.suggestion.continueWith?.segment?.id shouldBe "xk1"
            h.ready(SessionPlanKind.FULL).steps.mapNotNull { it.reading?.segment?.id } shouldContainExactly
                listOf("xk1", "xk2", "xk3", "xk4", "xk5")
        }
    }

    "tras una completa terminada, la siguiente sigue donde se quedó el texto" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = false)
            for (index in 1..10) h.done(id, index)
            h.finish(id)
            h.clock.advance(Duration.ofMinutes(1))

            h.ready(SessionPlanKind.FULL).steps.mapNotNull { it.reading?.segment?.id } shouldContainExactly
                listOf("xk5", "xk6", "xk7", "xk8", "xk9")
        }
    }

    "una lectura libre a medias no fija «Seguir leyendo»: tras una completa, se sigue tras lo que leyeron sus pasos" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val now = h.clock.instant().toEpochMilli()
            h.sessions.create(TestRecords.session("libre", "x", "xk0", now, completed = false))
            h.clock.advance(Duration.ofMinutes(5))
            val id = h.started(SessionPlanKind.FULL)
            withClue("la completa empieza por el trozo que quedó a medias") {
                h.sessions.stepsOf(id).mapNotNull { it.segmentId } shouldContainExactly
                    listOf("xk0", "xk1", "xk2", "xk3", "xk4")
            }
            h.warmup(id, 0, skipped = false)
            for (index in 1..10) {
                h.clock.advance(Duration.ofMinutes(2))
                h.done(id, index)
            }
            h.finish(id)
            h.clock.advance(Duration.ofMinutes(1))

            val suggestion = ObserveTextOverview(h.texts, h.sessions)("x").first().shouldNotBeNull().suggestion
            suggestion.continueWith?.segment?.id shouldBe "xk5"
            withClue("repetir es el último trozo leído entero, aunque lo leyera un paso") {
                suggestion.repeat?.segment?.id shouldBe "xk4"
            }
            h.ready(SessionPlanKind.FULL).steps.mapNotNull { it.reading?.segment?.id } shouldContainExactly
                listOf("xk5", "xk6", "xk7", "xk8", "xk9")
            withClue("la corta tampoco vuelve al trozo de la lectura libre") {
                h.ready(SessionPlanKind.SHORT).levelStep!!.reading!!.segment.id shouldBe "xk5"
            }
        }
    }

    "una corta abandonada antes del paso del nivel no protege su texto: se puede borrar y volver a trocear" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 6)
            val id = h.started(SessionPlanKind.SHORT)
            val session = h.sessions.get(id).shouldNotBeNull()
            session.textId.shouldBeNull()
            session.segmentId.shouldBeNull()
            withClue("el género y la dificultad, los del texto del paso del nivel") {
                session.textGenre shouldBe h.texts.get("x")!!.genre
                session.textDifficultyScore shouldBe h.texts.get("x")!!.difficultyScore
            }
            withClue("abierta, su paso del nivel pendiente protege el texto: se leerá al retomar") {
                h.sessions.hasSessions("x").shouldBeTrue()
            }
            h.warmup(id, 0, skipped = false)
            h.abandon(id)

            h.sessions.hasSessions("x").shouldBeFalse()
            val rechunked = List(3) { i ->
                TestRecords.segment("xn$i", "x", SegmentKind.CHUNK, i, i * 200, (i + 1) * 200)
            }
            h.texts.replaceSegments("x", rechunked).shouldBeTrue()
            RemoveText(h.texts, h.sessions, h.clock)("x") shouldBe Removal.DELETED
        }
    }

    "una sesión con plan con todos sus pasos hechos que caduca sin cerrarse se cierra completa" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = false)
            for (index in 1..10) h.done(id, index)
            // la app se cerró tras la retención, antes de FinishTrainingSession
            h.clock.advance(Duration.ofMinutes(31))

            h.lifecycle.resumable().shouldBeNull()
            val closed = h.sessions.get(id).shouldNotBeNull()
            closed.isOpen.shouldBeFalse()
            closed.completed.shouldBeTrue()
            closed.excludedFromAnalysis.shouldBeFalse()
            withClue("abandonarla con todo hecho tampoco la hace incompleta") {
                val other = h.started(SessionPlanKind.FULL)
                h.warmup(other, 0, skipped = true)
                for (index in 1..10) h.done(other, index)
                h.abandon(other)!!.completed.shouldBeTrue()
            }
        }
    }

    "empezar dos veces el mismo plan no abre dos sesiones, ni seguido ni a la vez" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val plan = h.ready(SessionPlanKind.FULL)
            val first = h.start(plan, h.device)
            h.start(plan, h.device) shouldBe first

            // un guardado que tarda, como en Room: el segundo toque llega mientras el primero escribe
            val gate = CompletableDeferred<Unit>()
            val slow = object : SessionRepository by h.sessions {
                override suspend fun createWithSteps(
                    session: SessionRecord,
                    steps: List<SessionStepRecord>,
                ) {
                    gate.await()
                    h.sessions.createWithSteps(session, steps)
                }
            }
            val start = StartTrainingSession(slow, h.clock, CountingIds("g"))
            val short = h.ready(SessionPlanKind.SHORT)
            val a = async { start(short, h.device) }
            val b = async { start(short, h.device) }
            testScheduler.runCurrent()
            gate.complete(Unit)
            a.await() shouldBe b.await()

            h.sessions.observeAll().first().map { it.planKind } shouldContainExactlyInAnyOrder
                listOf(SessionPlanKind.FULL, SessionPlanKind.SHORT)
            withClue("una abierta de hace más de la ventana de retomar no se reaprovecha: caducaría a media sesión") {
                h.clock.advance(SessionLifecycle.RESUME_WINDOW.plusMinutes(1))
                h.start(plan, h.device) shouldNotBe first
            }
        }
    }

    "tras actualizar la app, empezar el mismo plan no reaprovecha la sesión que abrió la versión anterior" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 12)
            val plan = h.ready(SessionPlanKind.FULL)
            val before = h.start(plan, h.device)
            // entre los dos toques se instaló la versión siguiente: el segundo llega con ella
            val updated = h.device.copy(appVersionCode = h.device.appVersionCode + 1)
            val after = h.start(plan, updated)
            after shouldNotBe before
            h.sessions.get(after)!!.appVersionCode shouldBe updated.appVersionCode
            withClue("la de antes la cierra el anfitrión antes de dejar hacer nada en ella; la nueva sigue") {
                SessionLifecycle(h.sessions, h.clock, CountingIds("v"), updated.appVersionCode).closeExpired()
                h.sessions.get(before)!!.isOpen.shouldBeFalse()
                h.sessions.get(after)!!.isOpen.shouldBeTrue()
                h.next(before) shouldBe NextStepResult.Closed
            }
        }
    }

    "la fila lleva el papel del paso del nivel: si es un sondeo, la sesión no cuenta para el nivel" {
        runTest {
            val h = TrainingHarness()
            h.own("x", genre = TextGenre.DIVULGACION)
            h.bucketWith(ReadingMode.GUIDED_FIXATIONS, TextGenre.DIVULGACION, target = 300, probeWpm = 345)
            val plan = h.ready(SessionPlanKind.FULL)
            plan.levelStep!!.role shouldBe SessionRole.PROBE
            val id = h.start(plan, h.device)
            h.sessions.get(id)!!.let { (it.role to it.nominalWpm) shouldBe (SessionRole.PROBE.name to 345) }

            h.warmup(id, 0, skipped = false)
            for (index in 1..10) {
                h.done(id, index) { step ->
                    if (step.forLevel) step.copy(comprehension = 1.0, comprehensionCorrected = 1.0) else step
                }
            }
            val closed = h.finish(id)
            // desde el adaptativo por pasos (docs/04 §6.6), lo que se mide y cuenta es el paso
            val level = h.sessions.stepsOf(id).single { it.forLevel }
            level.isMeasuredIn(closed).shouldBeTrue()
            level.isProbe.shouldBeTrue()
            level.countsForLevelIn(closed).shouldBeFalse()
        }
    }

    "un ejercicio a medias o saltado deja incompleta la sesión, como una lectura" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val full = h.started(SessionPlanKind.FULL)
            h.warmup(full, 0, skipped = false)
            for (index in 1..10) h.done(full, index) { if (index == 2) it.copy(completed = false) else it }
            h.finish(full).let { closed ->
                closed.completed.shouldBeFalse()
                closed.excludedFromAnalysis.shouldBeTrue()
            }

            // la segunda corta es la del ejercicio de procesamiento, y quien entrena lo salta
            h.abandon(h.started(SessionPlanKind.SHORT))
            val short = h.started(SessionPlanKind.SHORT)
            val drill = h.sessions.step(short, 1).shouldNotBeNull()
            drill.drillType shouldBe DrillType.ODD_ONE_OUT
            h.warmup(short, 0, skipped = false)
            h.sessions.updateStep(
                drill.copy(
                    status = StepStatus.SKIPPED,
                    skipReason = StepSkipReason.SKIPPED_BY_READER,
                    completedAt = h.clock.instant(),
                ),
            )
            h.done(short, 2)
            h.done(short, 3)
            h.finish(short).let { closed ->
                closed.completed.shouldBeFalse()
                closed.excludedFromAnalysis.shouldBeTrue()
            }
        }
    }

    "un texto mal extraído en un paso que no es el del nivel también deja la sesión fuera del análisis" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 2, extractionQuality = 0.2)
            listOf("c1", "c2", "c3").forEach { h.single(it) }
            val plan = h.ready(SessionPlanKind.FULL)
            withClue("el par lee x, mal extraído; el paso del nivel, un curado bien extraído") {
                plan.steps[3].reading!!.text.id shouldBe "x"
                plan.levelStep!!.reading!!.text.id shouldBe "c3"
            }
            val id = h.start(plan, h.device)
            h.sessions.get(id)!!.extractionQualityLow.shouldBeFalse()
            h.warmup(id, 0, skipped = false)
            for (index in 1..10) h.done(id, index)

            val closed = h.finish(id)
            closed.extractionQualityLow.shouldBeTrue()
            closed.excludedFromAnalysis.shouldBeTrue()
        }
    }

    "abandonar una sesión ya terminada la devuelve tal cual: ni cambia su final ni la hace incompleta" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)
            h.warmup(id, 0, skipped = false)
            for (index in 1..10) h.done(id, index)
            val closed = h.finish(id)
            closed.completed.shouldBeTrue()

            h.clock.advance(Duration.ofMinutes(1))
            h.abandon(id) shouldBe closed
            h.sessions.get(id) shouldBe closed
        }
    }

    "el calentamiento de una sesión ya cerrada no se marca" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val id = h.started(SessionPlanKind.FULL)
            h.abandon(id)
            h.warmup(id, 0, skipped = false).shouldBeFalse()
            h.sessions.step(id, 0)!!.status shouldBe StepStatus.PENDING
        }
    }

    "una sesión de un texto del modo 1 sigue sin ofrecerse para retomar; una con plan no se toma por ella" {
        runTest {
            val h = TrainingHarness()
            h.own("x", chunks = 8)
            val plan = h.started(SessionPlanKind.SHORT)
            h.clock.advance(Duration.ofMinutes(1))
            val now = h.clock.instant().toEpochMilli()
            val conventional = TestRecords.session("m1", "x", "xk0", now, completed = false, open = true)
                .copy(mode = ReadingMode.CONVENTIONAL)
            h.sessions.create(conventional)

            h.lifecycle.resumable()?.id shouldBe plan
            h.sessions.get("m1")!!.isOpen.shouldBeFalse()
            h.sessions.stepsOf(plan).first().kind shouldBe BlockKind.WARMUP
        }
    }
})
