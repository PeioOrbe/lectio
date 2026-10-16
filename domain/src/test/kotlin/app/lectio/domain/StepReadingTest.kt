package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest

/** Las palabras del texto largo del salto: más de las 301 que cubre el fragmento. */
private const val LONG_STEP_WORDS = 400

/**
 * Leer un paso de una sesión con plan (docs/07 §7.1 y docs/02 §4): el material congelado del paso,
 * retomar con los fragmentos **de ese paso** solos, los agregados del paso y de la sesión a la vez, y
 * cerrarlo con su exclusión del análisis (§5).
 */
class StepReadingTest : StringSpec({

    fun items(m: ReadingMaterial) = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())

    /** Lee el paso [index] desde donde lo dejó, hasta [untilWord] o hasta el final, y guarda el fragmento. */
    suspend fun StepWorld.read(
        index: Int,
        untilWord: Int? = null,
        wpm: Int? = null,
        interactions: List<InteractionDraft> = emptyList(),
        startedAt: Instant = Instant.ofEpochMilli(30_000),
    ): RecordedStepBlock {
        val reading = prepareStep()(StepPlans.SESSION, index)
        val laid = items(reading.material)
        val outcome = presentStep(
            reading.material,
            laid,
            wpm ?: reading.wpm,
            fromWord = reading.startWord,
            untilWord = untilWord,
            interactions = interactions,
            startedAt = startedAt,
        )
        return recordStep()(StepPlans.SESSION, index, reading.progress(laid), outcome)
    }

    "el material de un paso es su trozo con su configuración congelada, no la de los ajustes de hoy" {
        runTest {
            // los ajustes de hoy llevan ORP; el primero del par se congeló sin él
            val world = StepWorld(prefs = UserPreferences(orpEnabled = true, fontSizeSp = 40f))
            world.plan()
            val reading = world.prepareStep()(StepPlans.SESSION, StepPlans.RSVP)
            reading.material.content shouldBe StepPlans.CHUNK_A1
            reading.material.segment?.id shouldBe "a1"
            reading.material.snapshot shouldBe StepPlans.config(orp = false)
            reading.startWord shouldBe 0
            reading.resuming.shouldBeFalse()
            reading.role shouldBe SessionRole.STANDARD
            world.prepareStep()(StepPlans.SESSION, StepPlans.LEVEL).role shouldBe SessionRole.PROBE
        }
    }

    "retomar un paso sigue en su palabra con sus fragmentos, sin marcar palabras de otro paso ni de otro texto" {
        runTest {
            val world = StepWorld()
            world.plan()
            // el primero del par, interrumpido tras la palabra 3 (cuatro palabras vistas)
            world.read(StepPlans.RSVP, untilWord = 3)
            // la lectura del nivel, de otro texto, también empezada: sus índices no son de este trozo
            world.read(StepPlans.LEVEL, untilWord = 8)

            val resumed = world.prepareStep()(StepPlans.SESSION, StepPlans.RSVP)
            resumed.resuming.shouldBeTrue()
            resumed.fragments.map { it.stepIndex } shouldContainExactly listOf(StepPlans.RSVP)
            resumed.startWord shouldBe 4
            val progress = resumed.progress(items(resumed.material))
            progress.firstUnseenWord shouldBe 4
            progress.wordsPresented shouldBe 4

            // el segundo del par lee el trozo siguiente del mismo texto: empieza de cero
            val second = world.prepareStep()(StepPlans.SESSION, StepPlans.RSVP_ORP)
            second.fragments.shouldBeEmpty()
            second.startWord shouldBe 0
            val fresh = second.progress(items(second.material))
            withClue("ninguna palabra del trozo siguiente se vio, aunque el trozo anterior llegara a la 3") {
                fresh.firstUnseenWord shouldBe 0
                fresh.wordsPresented shouldBe 0
            }
        }
    }

    "los agregados del paso son los de su texto y los de la sesión, la suma de sus pasos" {
        runTest {
            val world = StepWorld()
            world.plan()
            val back = InteractionDraft(0, 100_000_000L, InteractionType.BACK, wordIndex = 1, valueAfter = 0)
            val pause = InteractionDraft(0, 200_000_000L, InteractionType.PAUSE, wordIndex = 2)
            val up = InteractionDraft(0, 100_000_000L, InteractionType.SPEED_UP, wordIndex = 1, valueAfter = 275)
            val down = InteractionDraft(0, 300_000_000L, InteractionType.SPEED_DOWN, wordIndex = 3, valueAfter = 250)
            // el primero del par en dos fragmentos (un punto de guardado a mitad, y el segundo empezado
            // más tarde) y la lectura del nivel entera, con dos cambios de velocidad
            world.read(StepPlans.RSVP, untilWord = 2, interactions = listOf(back, pause))
            world.read(StepPlans.RSVP, startedAt = Instant.ofEpochMilli(90_000))
            world.read(StepPlans.LEVEL, interactions = listOf(up, down))

            val pair = world.step(StepPlans.RSVP)
            val level = world.step(StepPlans.LEVEL)
            withClue("las palabras distintas del trozo: releer el fragmento no las cuenta dos veces") {
                pair.wordsPresented shouldBe 6
                level.wordsPresented shouldBe 10
            }
            pair.backtrackCount shouldBe 1
            pair.nominalWpm shouldBe StepPlans.PAIR_WPM
            level.nominalWpm shouldBe StepPlans.LEVEL_WPM
            withClue("el paso empieza con su primer fragmento, no con el último") {
                pair.startedAt shouldBe Instant.ofEpochMilli(30_000)
            }
            pair.status shouldBe StepStatus.PENDING

            val session = world.sessions.get(StepPlans.SESSION)!!
            withClue("la sesión no se queda con los agregados de un texto: suma los de sus pasos") {
                session.wordsPresented shouldBe pair.wordsPresented + level.wordsPresented
                session.charsPresented shouldBe pair.charsPresented + level.charsPresented
                session.syllablesPresented shouldBe pair.syllablesPresented + level.syllablesPresented
                session.activeMillis shouldBe pair.activeMillis + level.activeMillis
                session.nominalMillis shouldBe pair.nominalMillis + level.nominalMillis
                session.backtrackCount shouldBe 1
            }
            session.pauseCount shouldBe 1
            session.speedAdjustCount shouldBe 2
            withClue("la velocidad no se suma: una media de modos distintos no describe ninguno (G90)") {
                session.nominalWpm shouldBe StepPlans.LEVEL_WPM
                session.achievedWpm shouldBe 0.0
            }
            session.timingValid.shouldBeTrue()
            session.isOpen.shouldBeTrue()

            // los fragmentos, de sus pasos y en un solo orden para toda la sesión
            world.sessions.blocksOf(StepPlans.SESSION).map { it.stepIndex to it.orderIndex } shouldContainExactly
                listOf(StepPlans.RSVP to 0, StepPlans.RSVP to 1, StepPlans.LEVEL to 2)
            world.sessions.blocks.map { it.kind } shouldContainExactly
                listOf(BlockKind.RSVP, BlockKind.RSVP, BlockKind.REAL_TEXT)
            world.sessions.blocks.last().mode shouldBe ReadingMode.GUIDED_FIXATIONS
        }
    }

    "un progreso que no es el del paso guardado no se guarda: sustituiría lo leído por lo de una pasada" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.read(StepPlans.RSVP, untilWord = 3)
            val before = world.step(StepPlans.RSVP)
            val reading = world.prepareStep()(StepPlans.SESSION, StepPlans.RSVP)
            val laid = items(reading.material)
            val unrestored = SessionProgress(reading.material.tokens, laid, reading.material.content)
            val outcome = presentStep(reading.material, laid, reading.wpm, fromWord = reading.startWord)
            shouldThrow<IllegalStateException> {
                world.recordStep()(StepPlans.SESSION, StepPlans.RSVP, unrestored, outcome)
            }
            world.step(StepPlans.RSVP) shouldBe before
            world.sessions.blocks shouldHaveSize 1
        }
    }

    "un fragmento que llega tarde no reabre la sesión ni el paso que se cerraron mientras se guardaba" {
        runTest {
            // RecordStepBlock lee la sesión y el paso y se suspende; entre medias, «Salir» cierra la sesión
            // o «he terminado» cierra el paso. Lo que escribe después no puede devolverlos a como los leyó.
            suspend fun StepWorld.lateFragment(meanwhile: suspend () -> Unit) {
                plan()
                read(StepPlans.RSVP, untilWord = 2)
                val reading = prepareStep()(StepPlans.SESSION, StepPlans.RSVP)
                val laid = items(reading.material)
                val outcome = presentStep(reading.material, laid, reading.wpm, fromWord = reading.startWord)
                val racing = object : SessionRepository by sessions {
                    override suspend fun blocksOf(sessionId: String): List<BlockRecord> {
                        meanwhile()
                        return sessions.blocksOf(sessionId)
                    }
                }
                shouldThrow<IllegalStateException> {
                    RecordStepBlock(racing, CountingIds("late"), clock)(
                        StepPlans.SESSION,
                        StepPlans.RSVP,
                        reading.progress(laid),
                        outcome,
                    )
                }
                sessions.blocks shouldHaveSize 1
            }

            val leaving = StepWorld()
            val closed = StepPlans.session().copy(endedAt = leaving.clock.instant())
            leaving.lateFragment { leaving.sessions.close(closed, addToTotals = true) }
            withClue("la sesión sigue cerrada: si se reabriera, el barrido la sumaría otra vez al perfil") {
                leaving.sessions.get(StepPlans.SESSION) shouldBe closed
            }

            val finishing = StepWorld()
            finishing.lateFragment { finishing.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = false) }
            finishing.step(StepPlans.RSVP).let {
                it.status shouldBe StepStatus.DONE
                it.completedAt shouldBe finishing.clock.instant()
            }
        }
    }

    "el WPM: el del plan, el del último tramo al retomar, y en el par, siempre el del plan" {
        runTest {
            val world = StepWorld()
            world.plan()
            val prepare = world.prepareStep()
            prepare(StepPlans.SESSION, StepPlans.LEVEL).let {
                it.wpm shouldBe StepPlans.LEVEL_WPM
                it.speedLocked.shouldBeFalse()
            }
            world.read(StepPlans.LEVEL, untilWord = 4, wpm = 275)
            prepare(StepPlans.SESSION, StepPlans.LEVEL).wpm shouldBe 275

            // el par es la condición de docs/07 §7.1: mismo WPM y sin cambiarlo
            listOf(StepPlans.RSVP, StepPlans.RSVP_ORP).forEach { index ->
                prepare(StepPlans.SESSION, index).let {
                    it.wpm shouldBe StepPlans.PAIR_WPM
                    it.speedLocked.shouldBeTrue()
                }
            }
            world.read(StepPlans.RSVP, untilWord = 2, wpm = 325)
            prepare(StepPlans.SESSION, StepPlans.RSVP).wpm shouldBe StepPlans.PAIR_WPM
            comparedPair(world.sessions.stepsOf(StepPlans.SESSION)) shouldBe setOf(StepPlans.RSVP, StepPlans.RSVP_ORP)
            withClue("sin uno de los dos no hay par") {
                comparedPair(world.sessions.stepsOf(StepPlans.SESSION).filterNot { it.stepIndex == StepPlans.RSVP_ORP })
                    .shouldBeEmpty()
            }
        }
    }

    "el WPM de partida se recorta con el tope congelado del paso, no con el de los ajustes de hoy" {
        runTest {
            // el paso se congeló con el tope de 900; después, en Ajustes, se bajó a 200
            val world = StepWorld(prefs = UserPreferences(minWpm = 100, maxWpm = 200))
            world.plan()
            world.prepareStep()(StepPlans.SESSION, StepPlans.LEVEL).wpm shouldBe StepPlans.LEVEL_WPM
            world.read(StepPlans.LEVEL, untilWord = 4, wpm = 275)
            world.prepareStep()(StepPlans.SESSION, StepPlans.LEVEL).wpm shouldBe 275

            withClue("el mínimo sí es el de hoy: no se congela y se aplica en vivo (G22)") {
                val raised = StepWorld(prefs = UserPreferences(minWpm = 280))
                raised.plan()
                raised.prepareStep()(StepPlans.SESSION, StepPlans.LEVEL).wpm shouldBe 280
            }
        }
    }

    "la validez del timing y el jitter de la sesión son los de todos sus pasos, no los del último" {
        val session = StepPlans.session()
        val pair = StepPlans.steps()[StepPlans.RSVP]
        val level = StepPlans.steps()[StepPlans.LEVEL]
        // un fragmento del par con fotogramas perdidos, y después uno bueno de la lectura del nivel
        val broken = session.accumulating(
            pair,
            pair.copy(timingValid = false, timingJitterP95Nanos = 40_000_000L),
            emptyList(),
        )
        broken.timingValid.shouldBeFalse()
        broken.timingJitterP95Nanos shouldBe 40_000_000L
        val after = broken.accumulating(level, level.copy(timingJitterP95Nanos = 2_000_000L), emptyList())
        withClue("un paso roto deja la sesión rota aunque el siguiente vaya bien") {
            after.timingValid.shouldBeFalse()
            after.timingJitterP95Nanos shouldBe 40_000_000L
        }
    }

    "reponer un paso solo marca las palabras de sus fragmentos, aunque le lleguen los de toda la sesión" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.read(StepPlans.RSVP, untilWord = 1)
            world.read(StepPlans.RSVP_ORP, untilWord = 4)
            val m = world.prepareReading("a", "a1", frozen = world.step(StepPlans.RSVP).config)
            val progress = SessionProgress(m.tokens, items(m), m.content)
            // los fragmentos de toda la sesión, también los del trozo siguiente, que llegó a la palabra 4
            val next = progress.restoreStep(world.step(StepPlans.RSVP), world.sessions.blocksOf(StepPlans.SESSION))
            next shouldBe 2
            progress.firstUnseenWord shouldBe 2
            progress.wordsPresented shouldBe 2
        }
    }

    "un salto dentro de un fragmento deja el paso sin terminar al retomarlo, aunque luego se vea hasta el final" {
        // G18 y docs/04 §7.3: un fragmento guarda solo sus extremos, y `restoreStep` marca vistas todas las
        // palabras de entre ellos. Lo que se vio de verdad lo dice `step.wordsPresented`.
        val text = (1..LONG_STEP_WORDS).joinToString(" ") { if (it % 10 == 0) "final." else "palabra" }
        val tokens = Tokenizer(SpanishProfile()).tokenize(text)
        val config = StepPlans.config()
        val laid = RsvpItems.layout(tokens, config.timingMode(), config.naturalParams())
        val step = StepPlans.steps()[StepPlans.RSVP]

        fun fragment(
            stepIndex: Int,
            words: Int,
            from: Int = 0,
            to: Int = 300,
            order: Int = stepIndex,
        ) = BlockRecord(
            id = "b$order", sessionId = StepPlans.SESSION, orderIndex = order, kind = BlockKind.RSVP,
            mode = ReadingMode.RSVP, startedAt = Instant.ofEpochMilli(30_000), endedAt = Instant.ofEpochMilli(90_000),
            nominalWpm = 300, achievedWpm = 290.0, wordsPresented = words, charsPresented = 0, syllablesPresented = 0,
            itemsPresented = 0, activeMillis = 500, nominalMillis = 500, backtrackCount = 0, timingErrorMeanNanos = 0,
            timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0, timingEventCount = 0,
            comprehension = null, comprehensionCorrected = null, accuracy = null, startWordIndex = from,
            endWordIndex = to, stepIndex = stepIndex,
        )

        // 0..300 con un salto de la 100 a la 115: los extremos cubren 301 palabras y el paso vio 286
        val skipped = SessionProgress(tokens, laid, text)
        skipped.restoreStep(step.copy(wordsPresented = 286), listOf(fragment(StepPlans.RSVP, 286))) shouldBe 301
        skipped.sawEverything.shouldBeFalse()
        skipped.markSeen(301, LONG_STEP_WORDS - 1)
        skipped.firstUnseenWord shouldBe -1
        withClue("ninguna palabra queda sin ver que se pueda situar, pero el salto no se olvida") {
            skipped.sawEverything.shouldBeFalse()
        }

        // sin salto, las 301; y el fragmento con salto de otro paso no es de este
        val whole = SessionProgress(tokens, laid, text)
        val fragments = listOf(fragment(StepPlans.RSVP, 301), fragment(StepPlans.LEVEL, 286))
        whole.restoreStep(step.copy(wordsPresented = 301), fragments) shouldBe 301
        whole.markSeen(301, LONG_STEP_WORDS - 1)
        whole.sawEverything.shouldBeTrue()

        // el segundo fragmento retrocede a la 190 y salta 196..200, que ya vio el primero: tiene saltos dentro
        // (106 de un tramo de 111) pero no deja ninguna palabra sin ver, y el paso las cuenta todas (301)
        val revisited = listOf(
            fragment(StepPlans.RSVP, 201, to = 200, order = 0),
            fragment(StepPlans.RSVP, 106, from = 190, order = 1),
        )
        val over = SessionProgress(tokens, laid, text)
        over.restoreStep(step.copy(wordsPresented = 301), revisited) shouldBe 301
        over.markSeen(301, LONG_STEP_WORDS - 1)
        withClue("saltar por encima de palabras ya vistas no es un hueco (G18)") {
            over.sawEverything.shouldBeTrue()
        }
        // con los mismos fragmentos y un paso que contó 296, sí: hubo palabras sin ver
        val fewer = SessionProgress(tokens, laid, text)
        fewer.restoreStep(step.copy(wordsPresented = 296), revisited) shouldBe 301
        fewer.markSeen(301, LONG_STEP_WORDS - 1)
        fewer.sawEverything.shouldBeFalse()
    }

    "un paso leído en dos fragmentos sin saltos, repuesto, está visto entero" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.read(StepPlans.RSVP, untilWord = 2)
            world.read(StepPlans.RSVP, startedAt = Instant.ofEpochMilli(90_000))
            val reading = world.prepareStep()(StepPlans.SESSION, StepPlans.RSVP)
            val progress = reading.progress(items(reading.material))
            progress.firstUnseenWord shouldBe -1
            progress.sawEverything.shouldBeTrue()
        }
    }

    "cerrar un paso lo deja DONE con su exclusión: incompleto, timing o ahorro de batería lo dejan fuera" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.read(StepPlans.RSVP)
            val done = world.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = true)
            done.status shouldBe StepStatus.DONE
            done.completed.shouldBeTrue()
            done.completedAt shouldBe world.clock.instant()
            done.excludedFromAnalysis.shouldBeFalse()
            done.wordsPresented shouldBe 6

            world.clock.advance(Duration.ofMinutes(1))
            withClue("cerrar otra vez uno cerrado lo deja como estaba") {
                world.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = false) shouldBe done
            }
            world.read(StepPlans.LEVEL, untilWord = 3)
            val incomplete = world.completeStep()(StepPlans.SESSION, StepPlans.LEVEL, completed = false)
            incomplete.excludedFromAnalysis.shouldBeTrue()
            withClue("un paso cerrado no admite más fragmentos ni se vuelve a leer") {
                shouldThrow<IllegalArgumentException> { world.prepareStep()(StepPlans.SESSION, StepPlans.RSVP) }
                // un último guardado que llega tarde, con el progreso bien repuesto: no cambia nada
                val session = world.sessions.get(StepPlans.SESSION)
                val blocks = world.sessions.blocks.toList()
                val m = world.prepareReading("a", "a1", frozen = done.config)
                val laid = items(m)
                val late = SessionProgress(m.tokens, laid, m.content)
                    .also { it.restoreStep(done, world.sessions.blocksOf(StepPlans.SESSION)) }
                val outcome = presentStep(m, laid, StepPlans.PAIR_WPM)
                shouldThrow<IllegalStateException> {
                    world.recordStep()(StepPlans.SESSION, StepPlans.RSVP, late, outcome)
                }
                world.step(StepPlans.RSVP) shouldBe done
                world.sessions.get(StepPlans.SESSION) shouldBe session
                world.sessions.blocks shouldBe blocks
            }

            val saving = StepWorld()
            saving.plan(StepPlans.session(powerSave = true))
            saving.read(StepPlans.RSVP)
            val saved = saving.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = true)
            withClue("el ahorro de batería de la sesión deja fuera sus pasos (docs/10 §106d)") {
                saved.excludedFromAnalysis.shouldBeTrue()
            }

            val jittery = StepWorld()
            jittery.plan()
            jittery.read(StepPlans.RSVP)
            // lo que deja un fragmento con fotogramas perdidos (su TimingReport, docs/02 §2.3)
            jittery.sessions.updateStep(jittery.step(StepPlans.RSVP).copy(timingValid = false))
            withClue("un paso con el timing no válido queda fuera aunque se leyera entero") {
                jittery.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = true).excludedFromAnalysis
                    .shouldBeTrue()
            }

            val inPages = StepWorld()
            inPages.plan()
            inPages.read(StepPlans.RSVP)
            // ningún plan programa hoy un paso en páginas, pero la regla es una sola con la de la sesión
            inPages.sessions.updateStep(inPages.step(StepPlans.RSVP).copy(mode = ReadingMode.COMFORT))
            withClue("un paso en páginas queda fuera aunque se leyera entero y válido: no es una medida (G577)") {
                inPages.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = true).excludedFromAnalysis
                    .shouldBeTrue()
            }

            val badText = StepWorld()
            badText.texts.put(
                TestRecords.text("a").copy(extractionQuality = 0.1),
                StepPlans.CONTENT_A,
                listOf(StepPlans.a1),
            )
            badText.plan()
            badText.completeStep()(StepPlans.SESSION, StepPlans.RSVP, completed = true).let {
                it.extractionQualityLow.shouldBeTrue()
                it.excludedFromAnalysis.shouldBeTrue()
            }
        }
    }

    "una sesión de un texto no se lee ni se guarda por pasos: su paso 0 es su espejo" {
        runTest {
            val world = StepWorld()
            val reading = TestRecords.session("r", "a", "a1", startedAtMillis = 0, completed = false, open = true)
            reading.planKind shouldBe SessionPlanKind.READING
            world.sessions.create(reading)
            shouldThrow<IllegalArgumentException> { world.prepareStep()("r", 0) }
            val m = world.prepareReading("a", "a1")
            val laid = items(m)
            shouldThrow<IllegalArgumentException> {
                world.recordStep()("r", 0, SessionProgress(m.tokens, laid, m.content), presentStep(m, laid, 300))
            }
            world.sessions.blocks.shouldBeEmpty()
        }
    }

    "el dispositivo de un paso va a la sesión: el ahorro de batería la marca y la primera lectura le da su refresco" {
        runTest {
            val world = StepWorld()
            world.plan()
            // la sesión la empezó «Entrenar» a 60 Hz, sin haber pedido el modo de más refresco
            val presenting = DeviceContext("test", appVersionCode = 1, displayRefreshHz = 120f, powerSaveActive = false)

            world.sessions.noteStepDevice(StepPlans.SESSION, StepPlans.RSVP, presenting).shouldBeFalse()
            checkNotNull(world.sessions.get(StepPlans.SESSION)).displayRefreshHz shouldBe 120f
            withClue("y el paso guarda el suyo: la fila solo describe la primera lectura de la sesión") {
                val step = checkNotNull(world.sessions.step(StepPlans.SESSION, StepPlans.RSVP))
                step.displayRefreshHz shouldBe 120f
                step.powerSaveActive shouldBe false
            }

            world.read(StepPlans.RSVP)
            withClue("empezada la primera lectura, el refresco ya no se toca; el ahorro de batería sí, y lo dice") {
                val saving = presenting.copy(displayRefreshHz = 90f, powerSaveActive = true)
                world.sessions.noteStepDevice(StepPlans.SESSION, StepPlans.RSVP_ORP, saving).shouldBeTrue()
                val session = checkNotNull(world.sessions.get(StepPlans.SESSION))
                session.displayRefreshHz shouldBe 120f
                session.powerSaveActive.shouldBeTrue()
                world.sessions.noteStepDevice(StepPlans.SESSION, StepPlans.RSVP_ORP, saving).shouldBeFalse()
            }
            withClue("el paso posterior sí dice a cuánto se presentó y que el ahorro ya estaba puesto") {
                val step = checkNotNull(world.sessions.step(StepPlans.SESSION, StepPlans.RSVP_ORP))
                step.displayRefreshHz shouldBe 90f
                step.powerSaveActive shouldBe true
                withClue("el primero no se toca: se presentó a 120 Hz y sin ahorro") {
                    val first = checkNotNull(world.sessions.step(StepPlans.SESSION, StepPlans.RSVP))
                    first.displayRefreshHz shouldBe 120f
                    first.powerSaveActive shouldBe false
                }
            }
            withClue("una sesión de un texto la retoma SessionLifecycle.resume, no esto") {
                val reading = TestRecords.session("r", "a", "a1", startedAtMillis = 0, completed = false, open = true)
                world.sessions.create(reading)
                world.sessions.noteStepDevice("r", 0, presenting.copy(powerSaveActive = true)).shouldBeFalse()
                world.sessions.get("r") shouldBe reading
            }
        }
    }
})
