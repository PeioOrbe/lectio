package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import kotlinx.coroutines.test.runTest

/**
 * La línea base como sesión con plan (docs/10 §83b, §84d y §85b, docs/fase-6-diseno.md §3.3): qué lee
 * cada ronda, qué pasa cuando no quedan textos reservados, cuándo se ofrece la segunda y qué deja —o no
 * deja— en el perfil.
 */
class BaselineTest : StringSpec({

    /** Los trozos de los dos textos que se lleva la primera ronda, para darles sus variantes curadas. */
    val divSegment = "div-ak0"
    val narSegment = "nar-ak0"

    /** Los cuatro textos reservados del corpus del MVP: dos por ronda, de dos géneros. */
    suspend fun TrainingHarness.reservedCorpus() {
        reserved("div-a", TextGenre.DIVULGACION)
        reserved("div-b", TextGenre.DIVULGACION)
        reserved("nar-a", TextGenre.NARRATIVA_SENCILLA)
        reserved("nar-b", TextGenre.NARRATIVA_SENCILLA)
    }

    /** Termina la sesión de línea base [id] con [comprehension] en las dos lecturas (null = sin medir). */
    suspend fun TrainingHarness.finishBaseline(
        id: String,
        comprehension: Double?,
        wpm: Double = 220.0,
    ) {
        sessions.stepsOf(id).forEach { step ->
            done(id, step.stepIndex) {
                if (it.textId == null) {
                    it
                } else {
                    it.copy(achievedWpm = wpm, comprehension = comprehension, excludedFromAnalysis = false)
                }
            }
        }
        finish(id)
        apply(id)
    }

    "la primera ronda: dos textos reservados de géneros distintos en el modo 1, con sus diez preguntas" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val plan = h.baselineReady()

            plan.kind shouldBe SessionPlanKind.BASELINE
            plan.steps.map { it.kind } shouldContainExactly listOf(
                BlockKind.REAL_TEXT,
                BlockKind.TEST,
                BlockKind.REAL_TEXT,
                BlockKind.TEST,
                BlockKind.VISUAL_FIELD,
                BlockKind.DRILL,
            )
            plan.steps.map { it.mode } shouldContainExactly listOf(
                ReadingMode.CONVENTIONAL,
                ReadingMode.COMPREHENSION_TEST,
                ReadingMode.CONVENTIONAL,
                ReadingMode.COMPREHENSION_TEST,
                ReadingMode.PERIPHERAL_DRILL,
                ReadingMode.PERIPHERAL_DRILL,
            )
            withClue("de géneros distintos (docs/10 §84b)") {
                plan.steps.mapNotNull { it.reading?.text?.genre } shouldContainExactly
                    listOf(TextGenre.DIVULGACION, TextGenre.NARRATIVA_SENCILLA)
            }
            plan.steps.filter { it.kind == BlockKind.TEST }.map {
                listOf(it.index, it.aboutStepIndex, it.delayBucket, it.questionCount)
            } shouldContainExactly listOf(
                listOf(1, 0, DelayBucket.IMMEDIATE, BASELINE_QUESTIONS),
                listOf(3, 2, DelayBucket.IMMEDIATE, BASELINE_QUESTIONS),
            )
            plan.steps.mapNotNull { it.drillType } shouldContainExactly
                listOf(DrillType.VISUAL_FIELD, DrillType.ODD_ONE_OUT)
            withClue("no cuenta para ningún nivel: se mide antes de entrenar (docs/10 §83b)") {
                plan.steps.none { it.forLevel } shouldBe true
                plan.levelStep.shouldBeNull()
                plan.principal.index shouldBe 0
            }
            withClue("la condición de control: una columna, sin marcapasos y sin ritmo impuesto") {
                plan.steps.all { !it.config.pacerEnabled && it.config.columnCount == ConventionalColumns.ONE } shouldBe
                    true
                plan.steps.all { it.targetWpm == null && it.role == SessionRole.STANDARD } shouldBe true
            }
        }
    }

    "sin textos reservados no hay plan, y se dice cuántos faltan" {
        runTest {
            val h = TrainingHarness()
            h.own("propio", chunks = 8)
            h.single("curado")

            val missing = h.baseline().shouldBeInstanceOf<TrainingPlan.Missing>()
            missing.kind shouldBe SessionPlanKind.BASELINE
            missing.baseline shouldBe BaselineRequirement(round = 1, texts = BASELINE_TEXTS, available = 0)
            missing.levelText.shouldBeNull()
            missing.reading.shouldBeNull()
        }
    }

    "dos textos reservados del mismo género no valen: la ronda pide géneros distintos" {
        runTest {
            val h = TrainingHarness()
            h.reserved("div-a", TextGenre.DIVULGACION)
            h.reserved("div-b", TextGenre.DIVULGACION)

            val missing = h.baseline().shouldBeInstanceOf<TrainingPlan.Missing>()
            withClue("los dos son del mismo género, así que sirve uno: la tarjeta cuenta lo que sirve") {
                missing.baseline shouldBe BaselineRequirement(round = 1, texts = BASELINE_TEXTS, available = 1)
            }
        }
    }

    "un texto reservado ya leído no vuelve a la línea base: la segunda ronda lee los otros dos" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val first = h.start(h.baselineReady(), h.device)
            val read = h.sessions.stepsOf(first).mapNotNull { it.textId }
            h.finishBaseline(first, comprehension = 0.8)
            h.clock.advance(BASELINE_ROUND_GAP)

            val second = h.baselineReady()
            withClue("los dos que quedan, de géneros distintos") {
                second.steps.mapNotNull { it.reading?.text?.id }.none { it in read } shouldBe true
                second.steps.mapNotNull { it.reading?.text?.genre } shouldContainExactly
                    listOf(TextGenre.DIVULGACION, TextGenre.NARRATIVA_SENCILLA)
            }
            h.baseline.progress().round shouldBe 2
        }
    }

    "la ronda puede medirse solo si los dos textos tienen variante curada sin usar (regla 8)" {
        runTest {
            val set = StepPlans.questionSet("h", scoring = 6, generatorId = GeneratorIds.CURATED, variant = "A")
            val both = TrainingHarness(
                curated = ScriptedCurated(
                    unusedBySegment = mapOf(divSegment to listOf(set), narSegment to listOf(set)),
                ),
            )
            both.reservedCorpus()
            both.baseline.progress().measurable shouldBe true

            val half = TrainingHarness(curated = ScriptedCurated(unusedBySegment = mapOf(divSegment to listOf(set))))
            half.reservedCorpus()
            withClue("una medida comparable son los dos textos: con uno no se puede medir la ronda") {
                half.baseline.progress().measurable shouldBe false
            }
        }
    }

    "con el corpus sin firmar hay conjunto, pero no de calidad A sin usar: la ronda no mide (A5)" {
        runTest {
            val set = StepPlans.questionSet("h", scoring = 6, generatorId = GeneratorIds.CURATED, variant = "A")
            val segments = listOf(divSegment, narSegment)
            val h = TrainingHarness(
                curated = ScriptedCurated(
                    // lo que hay hoy: `find` lo encuentra y sirve para entrenar; `findUnused`, no
                    bySegment = segments.associateWith { set },
                    unusedBySegment = segments.associateWith { emptyList() },
                ),
            )
            h.reservedCorpus()

            val progress = h.baseline.progress()
            progress.plan.shouldBeInstanceOf<TrainingPlan.Ready>()
            withClue("se puede leer y cronometrar, pero la comprensión saldrá «sin medir»") {
                progress.measurable shouldBe false
            }
        }
    }

    "la tarjeta puede decir cuántos textos reservados quedan sin leer, porque la pasada los gasta" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()

            h.baseline.progress().let {
                it.reservedUnread shouldBe 4
                it.spendsTexts shouldBe BASELINE_TEXTS
            }
            // leer uno lo gasta, también a medias: quedan tres, y a la segunda ronda le faltaría un género
            val started = h.start(h.baselineReady(), h.device)
            h.sessions.markStepStarted(started, 0, h.clock.instant())
            withClue("con dos gastados la segunda ronda se queda sin par, y eso es lo que hay que avisar antes") {
                h.baseline.progress().reservedUnread shouldBe 3
            }
        }
    }

    "un texto reservado leído a medias ya está gastado: la ronda no vuelve a ofrecerlo" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val abandoned = h.start(h.baselineReady(), h.device)
            val seen = checkNotNull(h.sessions.step(abandoned, 0)?.textId)
            // lo que deja el modo 1 al maquetar su página: el paso empezado y nada más (markStepStarted)
            h.sessions.markStepStarted(abandoned, 0, h.clock.instant())
            h.abandon(abandoned)

            withClue("media lectura contamina el texto igual que una entera (docs/10 §84b)") {
                h.baselineReady().steps.mapNotNull { it.reading?.text?.id }.shouldNotContain(seen)
            }
            withClue("y la ronda sigue siendo la primera: no se midió nada") {
                h.baseline.progress().round shouldBe 1
            }
        }
    }

    "gastados los dos textos de un género, la ronda dice que falta uno" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val abandoned = h.start(h.baselineReady(), h.device)
            h.sessions.markStepStarted(abandoned, 0, h.clock.instant())
            h.abandon(abandoned)
            val second = h.start(h.baselineReady(), h.device)
            h.sessions.markStepStarted(second, 0, h.clock.instant())
            h.abandon(second)

            val missing = h.baseline().shouldBeInstanceOf<TrainingPlan.Missing>()
            missing.baseline shouldBe BaselineRequirement(round = 1, texts = BASELINE_TEXTS, available = 1)
        }
    }

    "la segunda ronda se ofrece a los siete días de la primera, y se propone sin imponerse" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val first = h.start(h.baselineReady(), h.device)
            h.finishBaseline(first, comprehension = 0.8)
            val measuredAt = h.profiles.local().baselineMeasuredAt.shouldNotBeNull()

            h.clock.advance(Duration.ofDays(3))
            val waiting = h.baseline.progress()
            waiting.round shouldBe 2
            waiting.availableAt shouldBe measuredAt.plus(BASELINE_ROUND_GAP)
            waiting.canStart shouldBe false
            withClue("hay plan: lo que falta es la fecha, no los textos") {
                waiting.plan.shouldBeInstanceOf<TrainingPlan.Ready>()
            }

            h.clock.advance(Duration.ofDays(5))
            val ready = h.baseline.progress()
            ready.availableAt.shouldBeNull()
            ready.canStart shouldBe true
        }
    }

    "con las dos rondas medidas no queda ninguna: la línea base está hecha" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.8)
            h.clock.advance(BASELINE_ROUND_GAP)
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.7, wpm = 300.0)

            val progress = h.baseline.progress()
            progress.round.shouldBeNull()
            progress.plan.shouldBeNull()
            progress.measured.map { it.wpm } shouldContainExactly listOf(220, 300)
            withClue("la primera es la referencia: la segunda no la sustituye (docs/10 §85b)") {
                h.profiles.local().baselineWpm shouldBe 220
                withClue("y no se pide escribirla otra vez: lo ve RecordBaseline con el perfil delante") {
                    h.profiles.baselineWrites shouldBe 1
                }
            }
        }
    }

    "entrenar entre las dos rondas deja la segunda contaminada para el efecto de práctica" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            h.own("propio", chunks = 8)
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.8)
            h.baseline.progress().contaminated shouldBe false

            h.clock.advance(Duration.ofDays(2))
            h.started(SessionPlanKind.SHORT)
            h.clock.advance(Duration.ofDays(5))

            h.baseline.progress().contaminated shouldBe true
        }
    }

    "lo que se entrenó entre las dos rondas se sigue diciendo con la segunda ya medida" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            h.own("propio", chunks = 8)
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.8)

            h.clock.advance(Duration.ofDays(2))
            h.abandon(h.started(SessionPlanKind.SHORT))
            h.clock.advance(Duration.ofDays(5))
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.7, wpm = 300.0)

            val progress = h.baseline.progress()
            progress.round.shouldBeNull()
            withClue("el hecho no se borra al hacer la segunda: es lo que docs/08 §4.4 necesita") {
                progress.contaminated shouldBe true
            }
        }
    }

    "lo que se entrena después de la segunda ronda no contamina la comparación" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            h.own("propio", chunks = 8)
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.8)
            h.clock.advance(BASELINE_ROUND_GAP)
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.7, wpm = 300.0)

            h.clock.advance(Duration.ofDays(1))
            h.abandon(h.started(SessionPlanKind.SHORT))

            h.baseline.progress().contaminated shouldBe false
        }
    }

    "la sesión de línea base nace sin nivel, sin velocidad pedida y con su origen" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val plan = h.baselineReady()
            val id = h.start(plan, h.device)

            val session = h.sessions.get(id).shouldNotBeNull()
            session.planKind shouldBe SessionPlanKind.BASELINE
            session.plannedBy shouldBe SessionOrigin.BASELINE
            session.mode shouldBe ReadingMode.ADAPTIVE
            withClue("no es del programa: no cuenta para ningún nivel ni alimenta la curva") {
                session.levelId.shouldBeNull()
                session.feedsCurve shouldBe false
            }
            withClue("el modo 1 no impone ritmo: nadie pide velocidad") { session.nominalWpm shouldBe 0 }
            session.textId.shouldBeNull()
            session.config shouldBe plan.principal.config
            h.sessions.stepsOf(id).size shouldBe plan.steps.size
        }
    }

    "sin comprensión medida el perfil no escribe la línea base: un WPM solo no es un resultado" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val id = h.start(h.baselineReady(), h.device)
            h.finishBaseline(id, comprehension = null)

            val profile = h.profiles.local()
            profile.baselineWpm.shouldBeNull()
            profile.baselineComprehension.shouldBeNull()
            profile.baselineMeasuredAt.shouldBeNull()
            withClue("la sesión y sus pasos se guardan igual: la lectura y su tiempo son datos reales") {
                h.sessions.get(id)!!.isOpen shouldBe false
                h.sessions.stepsOf(id).filter { it.textId != null }.all { it.completed } shouldBe true
            }
            withClue("y la línea base sigue sin hacer: la ronda que toca es la primera") {
                h.baseline.progress().round shouldBe 1
            }
        }
    }

    "una sola lectura medida tampoco es media línea base" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val id = h.start(h.baselineReady(), h.device)
            h.sessions.stepsOf(id).forEach { step ->
                h.done(id, step.stepIndex) {
                    when {
                        it.textId == null -> it
                        // solo la primera lectura se mide
                        it.stepIndex == 0 -> it.copy(achievedWpm = 220.0, comprehension = 0.8)
                        else -> it.copy(achievedWpm = 240.0)
                    }.copy(excludedFromAnalysis = false)
                }
            }
            h.finish(id)
            h.apply(id)

            h.profiles.local().baselineMeasuredAt.shouldBeNull()
            h.baseline.progress().measured.shouldBeInstanceOf<List<MeasuredBaseline>>().size shouldBe 0
        }
    }

    "con las dos medidas, el perfil guarda el WPM con su comprensión y cuándo se midió" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val id = h.start(h.baselineReady(), h.device)
            h.sessions.stepsOf(id).forEach { step ->
                h.done(id, step.stepIndex) {
                    when (it.stepIndex) {
                        0 -> it.copy(achievedWpm = 200.0, comprehension = 0.9, excludedFromAnalysis = false)
                        2 -> it.copy(achievedWpm = 260.0, comprehension = 0.7, excludedFromAnalysis = false)
                        else -> it
                    }
                }
            }
            h.finish(id)
            h.apply(id)

            val profile = h.profiles.local()
            withClue("la media de las dos lecturas 🟦: los dos textos pesan lo mismo") {
                profile.baselineWpm shouldBe 230
                profile.baselineComprehension shouldBe 0.8
            }
            profile.baselineMeasuredAt shouldBe h.sessions.get(id)!!.endedAt
        }
    }

    "el prior de los buckets que toca sale de la línea base, no del WPM por defecto (docs/04 §6.2, G102)" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            h.finishBaseline(h.start(h.baselineReady(), h.device), comprehension = 0.8, wpm = 320.0)

            h.profiles.local().baselineWpm shouldBe 320
            listOf(TextGenre.DIVULGACION, TextGenre.NARRATIVA_SENCILLA).forEach { genre ->
                val bucket = AdaptiveBucket(
                    SessionLifecycle.LOCAL_PROFILE,
                    ModeFamily.FREE_PAGE,
                    GenreFamily.of(genre),
                )
                val state = h.adaptive.get(bucket).shouldNotBeNull()
                withClue("$genre: el codo del prior, en la línea base más dos anchos (fromBaseline)") {
                    state.priorW50 shouldBe 320.0 + 2 * AdaptiveConfig().prior.slope
                }
            }
        }
    }

    "una lectura fuera del análisis no cuenta como línea base" {
        runTest {
            val h = TrainingHarness()
            h.reservedCorpus()
            val id = h.start(h.baselineReady(), h.device)
            h.sessions.stepsOf(id).forEach { step ->
                h.done(id, step.stepIndex) {
                    if (it.textId == null) {
                        it
                    } else {
                        it.copy(achievedWpm = 220.0, comprehension = 0.8, excludedFromAnalysis = it.stepIndex == 2)
                    }
                }
            }
            h.finish(id)
            h.apply(id)

            h.profiles.local().baselineMeasuredAt.shouldBeNull()
        }
    }
})
