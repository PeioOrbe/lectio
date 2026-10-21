package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.orp.OrpStrategyId
import app.lectio.engine.rsvp.ChunkTiming
import app.lectio.engine.rsvp.Grouping
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.PresentationScheduler
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest

// El ciclo de una lectura entero —abrir, guardar fragmentos, retomar, caducar y cerrar— sobre los mismos dobles:
// partirlo separaría casos que se leen uno detrás de otro.
@Suppress("LargeClass")
class ReadingSessionTest : StringSpec({
    val text = "Uno dos tres. Cuatro cinco seis.\n\nSiete ocho nueve diez."
    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
    val frame = 10_000_000L

    // reloj de pared de los bloques: abiertos a los 30 s, cerrados a los 90 s
    val blockStart = Instant.ofEpochMilli(30_000)
    val blockClock = fixedClock(90_000)

    fun recordBlock(sessions: SessionRepository) = RecordBlock(sessions, CountingIds("b"), blockClock)

    suspend fun importText(
        texts: TextRepository,
        content: String = text,
    ) = ImportPastedText(texts, FakeSettingsRepository(), SpanishProfile(), fixedClock(0), CountingIds("t"))(
        "T",
        content,
        TextGenre.DIVULGACION,
    )

    suspend fun material(
        prefs: UserPreferences = UserPreferences(),
        content: String = text,
    ): ReadingMaterial {
        val texts = FakeTextRepository()
        importText(texts, content)
        return PrepareReading(texts, FakeSettingsRepository(prefs), SpanishProfile(), CountingSeeds())("t1")
    }

    /** Presenta el tramo [from]..fin con fotogramas perfectos y devuelve lo que deja. */
    fun present(
        m: ReadingMaterial,
        items: RsvpItems,
        wpm: Int,
        from: Int = 0,
        interactions: List<InteractionDraft> = emptyList(),
    ): BlockOutcome {
        val plan = RsvpPlan.build(m.tokens, items, wpm, from)
        val scheduler = PresentationScheduler(plan.durationsNanos(), frame, from)
        val recorder = TimingRecorder(items.size, frame)
        val clock = PresentationClock(recorder)
        clock.startTramo(scheduler)
        var t = 0L
        while (clock.onFrame(t) >= 0) t += frame
        val resolver = OrpResolver(m.snapshot.orpConfig(), m.sentenceCount)
        val anchors = IntArray(items.size) { i ->
            val token = m.tokens[items.tokenIndex[i]]
            val core = m.content.substring(items.charStart[i], items.charEnd[i])
            resolver.anchorIndex(core, token.kind, m.sentenceIndices[items.tokenIndex[i]])
        }
        val strategies = Array(items.size) { i ->
            val sentence = m.sentenceIndices[items.tokenIndex[i]]
            if (anchors[i] == OrpResolver.CENTERED) null else resolver.strategyIdFor(sentence)
        }
        return BlockOutcome(
            spec = BlockSpec(ReadingMode.RSVP_ORP, BlockKind.RSVP_ORP),
            items = items,
            recorder = recorder,
            startedAt = blockStart,
            activeNanos = clock.elapsedNanos,
            segments = listOf(SegmentDraft(0, wpm, from, 0L)),
            interactions = interactions,
            anchors = AnchorTrace(anchors, strategies, BooleanArray(items.size)),
        )
    }

    /**
     * Presenta desde el ítem [from] con fotogramas perfectos hasta el final o hasta que se vea [untilItem],
     * que queda visto: un fragmento cortado ahí, como el que deja el proceso al morir. Con [skip], al ver
     * su primer ítem salta al segundo (→), y los de entre medias no se ven. Siempre a 300 WPM.
     */
    @Suppress("LongParameterList") // dónde empieza, dónde se corta, qué salta y qué bloque es, con su nombre
    fun presentRun(
        m: ReadingMaterial,
        items: RsvpItems,
        from: Int,
        untilItem: Int? = null,
        skip: Pair<Int, Int>? = null,
        spec: BlockSpec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP),
    ): BlockOutcome {
        val wpm = 300
        val recorder = TimingRecorder(items.size, frame)
        val clock = PresentationClock(recorder)
        val opening = RsvpPlan.build(m.tokens, items, wpm, from)
        clock.startTramo(PresentationScheduler(opening.durationsNanos(), frame, from))
        var pendingSkip = skip
        var t = 0L
        while (true) {
            val item = clock.onFrame(t)
            if (item < 0 || (untilItem != null && item >= untilItem)) break
            pendingSkip?.takeIf { item >= it.first }?.let { (_, to) ->
                val plan = RsvpPlan.build(m.tokens, items, wpm, to)
                clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame, to))
                pendingSkip = null
            }
            t += frame
        }
        return BlockOutcome(
            spec = spec,
            items = items,
            recorder = recorder,
            startedAt = blockStart,
            activeNanos = clock.elapsedNanos,
            segments = listOf(SegmentDraft(0, wpm, from, 0L)),
            interactions = emptyList(),
            anchors = AnchorTrace(IntArray(items.size) { -1 }, arrayOfNulls(items.size), BooleanArray(items.size)),
        )
    }

    /** Lo que vio [outcome], sumado al progreso sin guardar nada: una lectura que sigue en memoria. */
    fun SessionProgress.see(outcome: BlockOutcome) {
        addBlock(outcome.recorder, outcome.segments, outcome.activeNanos, jitterP95Nanos = 0L, valid = true)
    }

    "preparar la lectura congela los ajustes y solo sortea semilla con A/B" {
        val plain = material()
        plain.tokens.size shouldBe 11 // 10 palabras y un salto de párrafo
        plain.sentenceCount shouldBe 3
        plain.snapshot.orpAbSeed.shouldBeNull()
        plain.snapshot.lexiconId shouldBe "NONE"
        val ab = material(UserPreferences(orpEnabled = true, orpStrategyId = OrpStrategyId.AB))
        ab.snapshot.orpAbSeed shouldBe 1L
    }

    "una sesión guarda su bloque con agregados, muestras y eventos, y se cierra completa" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(60_000), CountingIds("s"), installedVersionCode = 1)
            val m = material(UserPreferences(orpEnabled = true, timingSampleRate = 4))
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = lifecycle.start(m, ReadingMode.RSVP_ORP, device, initialWpm = 300)
            session.isOpen.shouldBeTrue()
            session.excludedFromAnalysis.shouldBeTrue()

            val progress = SessionProgress(m.tokens, items, m.content)
            val back = InteractionDraft(0, 500_000_000L, InteractionType.BACK, wordIndex = 3)
            val outcome = present(m, items, 300, interactions = listOf(back))
            val updated = recordBlock(sessions)(session, progress, outcome)

            val block = sessions.blocks.single()
            block.id shouldBe "b1"
            block.wordsPresented shouldBe 10
            block.charsPresented shouldBe text.count { it.isLetter() }
            block.syllablesPresented shouldBe 16
            block.itemsPresented shouldBe items.size
            block.startWordIndex shouldBe 0
            block.endWordIndex shouldBe 9
            block.backtrackCount shouldBe 1
            block.nominalWpm shouldBe 300
            // 10 palabras a 300 WPM son 2 s nominales; cuantizado a 10 ms, casi exacto
            block.nominalMillis shouldBe 2_000L
            block.achievedWpm shouldBe (300.0 plusOrMinus 3.0)
            // con fotogramas perfectos solo queda la cuantización: medio fotograma como mucho
            block.timingJitterP95Nanos shouldBeLessThanOrEqual frame / 2
            block.timingErrorMeanNanos shouldBeLessThanOrEqual frame / 2
            block.timingValid.shouldBeTrue()
            block.timingEventCount shouldBe items.size - 1 // todas las apariciones menos la primera del tramo
            (block.timingErrorSignedNanos in -frame / 2..frame / 2).shouldBeTrue()
            block.startedAt shouldBe blockStart
            block.endedAt shouldBe Instant.ofEpochMilli(90_000)

            updated.wordsPresented shouldBe 10
            updated.charsPresented shouldBe text.count { it.isLetter() }
            updated.syllablesPresented shouldBe 16 // u-no dos tres cua-tro cin-co seis sie-te o-cho nue-ve diez
            updated.backtrackCount shouldBe 1
            updated.nominalWpm shouldBe 300
            updated.nominalMillis shouldBe 2_000L
            updated.timingValid.shouldBeTrue()
            // el texto tal como estaba al empezar
            updated.textGenre shouldBe TextGenre.DIVULGACION
            updated.textDifficultyScore shouldBe m.text.difficultyScore

            // 1 de cada 4 ítems: los índices 0, 4, 8 y 12 (13 ítems: 10 palabras, 3 pausas)
            sessions.samples.map { it.itemIndex } shouldContainExactly listOf(0, 4, 8, 12)
            sessions.samples.first().orpIndex.shouldNotBeNull()
            sessions.samples.first().orpStrategyId shouldBe OrpStrategyId.PROPORTIONAL
            sessions.samples.map { it.segmentIndex }.toSet() shouldBe setOf(0)
            // el bloque terminó solo: todas las duraciones reales se midieron, la última incluida
            sessions.samples.all { it.actualDurationNanos != null }.shouldBeTrue()
            sessions.segments.single().let {
                it.blockId shouldBe "b1"
                it.nominalWpm shouldBe 300
                it.startItem shouldBe 0
                it.wordsPresented shouldBe 10
                it.activeMillis shouldBe block.activeMillis
                it.nominalMillis shouldBe 2_000L
            }
            sessions.samples.map { it.wordIndex } shouldContainExactly listOf(0, 3, 6, 9)
            sessions.events.single().type shouldBe InteractionType.BACK
            sessions.events.single().blockId shouldBe "b1"

            val closed = lifecycle.finish(updated, completed = true)
            closed.endedAt shouldBe Instant.ofEpochMilli(60_000)
            closed.excludedFromAnalysis.shouldBeFalse()
            sessions.get("s1")!!.completed.shouldBeTrue()
        }
    }

    "los caracteres de una palabra son sus letras y cifras, como TextMetrics.charCount: sin guiones internos" {
        runTest {
            // docs/04 §7.3: los caracteres por minuto se calculan con la unidad de charCount del texto
            val content = "El curso teórico-práctico empieza el 3-4 de mayo."
            val sessions = FakeSessionRepository()
            val m = material(content = content)
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
                .start(m, ReadingMode.RSVP, device, 300)
            val progress = SessionProgress(m.tokens, items, m.content)
            val updated = recordBlock(sessions)(session, progress, present(m, items, 300))
            // El 2 · curso 5 · teórico-práctico 15, no 16 · empieza 7 · el 2 · 3-4 2, no 3 · de 2 · mayo 4
            updated.wordsPresented shouldBe 8
            updated.charsPresented shouldBe 39
            sessions.blocks.single().charsPresented shouldBe 39
            updated.charsPresented shouldBe TextMetrics.of(m.content, m.tokens).charCount
            m.text.charCount shouldBe 39 // el mismo recuento que el texto guardado
        }
    }

    // Lo que pidió la revisión de la fase 4 con la regla 2 en la mano: hasta aquí, cada ítem valía
    // una palabra por construcción, y un bloque agrupado de diez palabras en cuatro grupos habría
    // registrado cuatro. Con él, el WPM conseguido y todo lo que se enseña al lado de una comprensión.
    "un bloque agrupado cuenta todas sus palabras y las mismas letras que TextMetrics" {
        runTest {
            val sessions = FakeSessionRepository()
            val m = material(UserPreferences(timingSampleRate = 1))
            // Uno dos tres. | Cuatro cinco seis. | ¶ | Siete ocho | nueve diez.
            val groups = listOf(0 until 3, 3 until 6, 6 until 7, 7 until 9, 9 until 11)
            val grouping = Grouping(groups, ChunkTiming.FixedPlusLinear(), m.content)
            val items = RsvpItems.layoutGroups(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams(), grouping)
            val session = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
                .start(m, ReadingMode.CHUNKED, device, 300)
            val progress = SessionProgress(m.tokens, items, m.content)
            val updated = recordBlock(sessions)(session, progress, present(m, items, 300))

            items.kinds.count { it == ItemKind.GROUP } shouldBe 4
            val block = sessions.blocks.single()
            block.wordsPresented shouldBe 10
            block.charsPresented shouldBe text.count { it.isLetter() }
            block.charsPresented shouldBe TextMetrics.of(m.content, m.tokens).charCount
            block.syllablesPresented shouldBe 16
            block.startWordIndex shouldBe 0
            block.endWordIndex shouldBe 9
            block.itemsPresented shouldBe items.size
            // diez palabras a 300 WPM son 2 s aunque solo haya cuatro grupos: el experimento D
            block.nominalMillis shouldBe 2_000L
            block.achievedWpm shouldBe (300.0 plusOrMinus 3.0)
            sessions.segments.single().wordsPresented shouldBe 10
            updated.wordsPresented shouldBe 10

            // cada muestra de un grupo declara sus palabras y sus letras, no una y el tramo del original
            val groupSamples = sessions.samples.filter { items.kinds[it.itemIndex] == ItemKind.GROUP }
            groupSamples.map { it.itemWords } shouldContainExactly listOf(3, 3, 2, 2)
            groupSamples.map { it.itemChars } shouldContainExactly
                listOf("Unodostres", "Cuatrocincoseis", "Sieteocho", "nuevediez").map { it.length }
            sessions.samples.sumOf { it.itemWords } shouldBe 10
        }
    }

    "releer no suma palabras: dos bloques sobre el mismo tramo cuentan las mismas diez" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val m = material()
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = lifecycle.start(m, ReadingMode.RSVP, device, 300)
            val progress = SessionProgress(m.tokens, items, m.content)
            val record = recordBlock(sessions)
            val after1 = record(session, progress, present(m, items, 300, from = items.firstItemOfWord(5)))
            after1.wordsPresented shouldBe 5
            val after2 = record(after1, progress, present(m, items, 400, from = 0))
            after2.wordsPresented shouldBe 10
            sessions.blocks.map { it.orderIndex } shouldContainExactly listOf(0, 1)
            // el bloque cuenta todo lo que mostró (su WPM se calcula con ello); la sesión, solo distintas
            sessions.blocks[0].wordsPresented shouldBe 5
            sessions.blocks[0].syllablesPresented shouldBe 8 // seis sie-te o-cho nue-ve diez
            sessions.blocks[1].wordsPresented shouldBe 10
            sessions.blocks[1].syllablesPresented shouldBe 16
            after2.syllablesPresented shouldBe 16
            after2.activeMillis shouldBe (sessions.blocks.sumOf { it.activeMillis })
            after2.nominalMillis shouldBe (sessions.blocks.sumOf { it.nominalMillis })
            progress.firstUnseenWord shouldBe -1
        }
    }

    "cambiar la velocidad abre un segmento en el bloque, con sus propios instantes" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            // con todas las apariciones muestreadas se ve el segundo segmento
            val m = material(UserPreferences(timingSampleRate = 1))
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = lifecycle.start(m, ReadingMode.RSVP, device, 300)
            val progress = SessionProgress(m.tokens, items, m.content)

            // primer segmento a 300 WPM hasta la palabra 5; el segundo, a 400, desde ahí
            val recorder = TimingRecorder(items.size, frame)
            val clock = PresentationClock(recorder)
            var plan = RsvpPlan.build(m.tokens, items, 300)
            clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame))
            var t = 0L
            while (clock.onFrame(t) < items.firstItemOf(5)) t += frame
            val switchItem = clock.shownItem
            val switchAt = clock.elapsedNanos
            recorder.beginSegment(switchAt)
            plan = RsvpPlan.build(m.tokens, items, 400, switchItem)
            clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame, switchItem))
            while (clock.onFrame(t) >= 0) t += frame

            val outcome = BlockOutcome(
                spec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP),
                items = items,
                recorder = recorder,
                startedAt = blockStart,
                activeNanos = clock.elapsedNanos,
                segments = listOf(SegmentDraft(0, 300, 0, 0L), SegmentDraft(1, 400, switchItem, switchAt)),
                interactions = listOf(InteractionDraft(0, switchAt, InteractionType.SPEED_UP, 4, valueAfter = 400)),
                anchors = AnchorTrace(IntArray(items.size) { -1 }, arrayOfNulls(items.size), BooleanArray(items.size)),
            )
            val updated = recordBlock(sessions)(session, progress, outcome)

            sessions.blocks.single().let {
                it.wordsPresented shouldBe 10
                (it.nominalWpm in 301..399).shouldBeTrue() // media ponderada de los dos segmentos
            }
            sessions.segments.map { it.nominalWpm } shouldContainExactly listOf(300, 400)
            sessions.segments[1].startItem shouldBe switchItem
            sessions.segments.sumOf { it.activeMillis } shouldBe sessions.blocks.single().activeMillis
            // «seis» se vio en los dos segmentos: cada uno la cuenta; el bloque, una vez
            sessions.segments[0].wordsPresented shouldBe 6
            sessions.segments[1].wordsPresented shouldBe 5
            // el tiempo nominal del bloque es el de sus segmentos, y la media sale de ese peso
            (sessions.segments.sumOf { it.nominalMillis } - sessions.blocks.single().nominalMillis in -1L..1L)
                .shouldBeTrue()
            // las muestras del segundo segmento cuentan desde su comienzo, no desde el del bloque
            val second = sessions.samples.filter { it.segmentIndex == 1 }
            second.isNotEmpty().shouldBeTrue()
            second.minOf { it.onsetOffsetNanos } shouldBeLessThanOrEqual (clock.elapsedNanos - switchAt)
            // la aparición que cortó el cambio de velocidad no tiene duración real; las demás sí
            sessions.samples.single {
                it.segmentIndex == 0 && it.itemIndex == switchItem
            }.actualDurationNanos.shouldBeNull()
            sessions.samples.filter { it.segmentIndex == 0 && it.itemIndex < switchItem }
                .all { it.actualDurationNanos != null }
                .shouldBeTrue()
            updated.speedAdjustCount shouldBe 1
        }
    }

    "retroceder dentro de un bloque cuesta tiempo y no suma palabras, y el WPM nominal sigue siendo el pedido" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val m = material()
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = lifecycle.start(m, ReadingMode.RSVP, device, 300)
            val progress = SessionProgress(m.tokens, items, m.content)
            val plan = RsvpPlan.build(m.tokens, items, 300)
            val recorder = TimingRecorder(items.size, frame)
            val clock = PresentationClock(recorder)
            clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame))
            var t = 0L
            while (clock.onFrame(t) < items.firstItemOf(5)) t += frame
            val backAt = clock.elapsedNanos
            clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame, items.firstItemOfWord(3)))
            while (clock.onFrame(t) >= 0) t += frame
            val outcome = BlockOutcome(
                spec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP),
                items = items,
                recorder = recorder,
                startedAt = blockStart,
                activeNanos = clock.elapsedNanos,
                segments = listOf(SegmentDraft(0, 300, 0, 0L)),
                interactions = listOf(InteractionDraft(0, backAt, InteractionType.BACK, wordIndex = 5, valueAfter = 3)),
                anchors = AnchorTrace(IntArray(items.size) { -1 }, arrayOfNulls(items.size), BooleanArray(items.size)),
            )
            val updated = recordBlock(sessions)(session, progress, outcome)
            val block = sessions.blocks.single()
            block.wordsPresented shouldBe 10
            block.syllablesPresented shouldBe 16 // releer no suma sílabas
            block.backtrackCount shouldBe 1
            // el pedido: releer cuenta en el tiempo y no rebaja el WPM nominal (docs/03 §2.3)
            block.nominalWpm shouldBe 300
            (block.activeMillis > 2_000L).shouldBeTrue() // releer «Cuatro cinco seis» cuesta tiempo
            (block.nominalMillis > 2_000L).shouldBeTrue() // y también en tiempo nominal, que respalda el WPM
            (block.achievedWpm < 300.0).shouldBeTrue()
            updated.nominalWpm shouldBe 300
            updated.wordsPresented shouldBe 10
            sessions.events.single().valueAfter shouldBe 3 // la palabra de destino del retroceso
        }
    }

    "un tramo que empieza en la pausa final no cuenta ninguna palabra ni cubre ningún pasaje" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val m = material()
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = lifecycle.start(m, ReadingMode.RSVP, device, 300)
            val progress = SessionProgress(m.tokens, items, m.content)
            val outcome = present(m, items, 300, from = items.size - 1)
            val updated = recordBlock(sessions)(session, progress, outcome)
            sessions.blocks.single().wordsPresented shouldBe 0
            sessions.blocks.single().charsPresented shouldBe 0
            sessions.blocks.single().startWordIndex shouldBe RecordBlock.NO_WORD
            sessions.segments.single().wordsPresented shouldBe 0
            updated.wordsPresented shouldBe 0
            progress.firstUnseenWord shouldBe 0
            SessionProgress(m.tokens, items, m.content).restore(updated, sessions.blocks) shouldBe 0
        }
    }

    "retomar repone lo visto y los agregados sin contarlos dos veces, y sigue por la palabra siguiente" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val m = material()
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val session = lifecycle.start(m, ReadingMode.RSVP, device, 300)
            val record = recordBlock(sessions)
            // un bloque que llega hasta la palabra 5 y se guarda con la sesión abierta (punto de guardado)
            val plan = RsvpPlan.build(m.tokens, items, 300)
            val recorder = TimingRecorder(items.size, frame)
            val clock = PresentationClock(recorder)
            clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame))
            var t = 0L
            while (clock.onFrame(t) < items.firstItemOfWord(5)) t += frame
            val partial = BlockOutcome(
                spec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP),
                items = items,
                recorder = recorder,
                startedAt = blockStart,
                activeNanos = clock.elapsedNanos,
                segments = listOf(SegmentDraft(0, 300, 0, 0L)),
                interactions = emptyList(),
                anchors = AnchorTrace(IntArray(items.size) { -1 }, arrayOfNulls(items.size), BooleanArray(items.size)),
            )
            val saved = record(session, SessionProgress(m.tokens, items, m.content), partial)
            saved.isOpen.shouldBeTrue()
            saved.wordsPresented shouldBe 6
            (saved.nominalMillis > 0L).shouldBeTrue()

            // otro lector, otro SessionProgress: lo que se guardó se repone y no se vuelve a contar
            val again = SessionProgress(m.tokens, items, m.content)
            again.restore(sessions.get("s1")!!, sessions.blocksOf("s1")) shouldBe 6
            again.wordsPresented shouldBe 6
            again.nominalWpm shouldBe 300
            // el peso con que sigue la media es el tiempo nominal guardado, no el activo
            again.nominalNanos shouldBe saved.nominalMillis * RecordBlock.NANOS_PER_MILLI
            again.firstUnseenWord shouldBe 6
            val rest = record(saved, again, present(m, items, 300, from = items.firstItemOfWord(6)))
            rest.wordsPresented shouldBe 10
            rest.charsPresented shouldBe text.count { it.isLetter() }
            rest.nominalWpm shouldBe 300
            rest.activeMillis shouldBe sessions.blocks.sumOf { it.activeMillis }
        }
    }

    "preparar con el snapshot congelado de una sesión no lee los ajustes de ahora ni sortea semilla" {
        val texts = FakeTextRepository()
        importText(texts)
        val frozen = SessionConfigSnapshot.of(
            UserPreferences(orpEnabled = true, orpStrategyId = OrpStrategyId.AB, fontSizeSp = 40f),
            "NONE",
            orpAbSeed = 7L,
        )
        val live = UserPreferences(orpEnabled = true, orpStrategyId = OrpStrategyId.AB)
        val prepare = PrepareReading(texts, FakeSettingsRepository(live), SpanishProfile(), CountingSeeds())
        val resumed = prepare("t1", frozen = frozen)
        resumed.snapshot shouldBe frozen
        resumed.preferences shouldBe live // lo que no se congela sigue vivo: WPM inicial, mínimo, teclas de volumen
        prepare("t1").snapshot.orpAbSeed shouldBe 1L // la primera semilla: la retomada no consumió ninguna
    }

    "una sesión nace corriente, y un sondeo guarda su papel por el nombre (docs/04 §6.5)" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val standard = lifecycle.start(material(), ReadingMode.RSVP, device, 300)
            standard.role shouldBe "STANDARD"
            SessionRole.of(standard.role) shouldBe SessionRole.STANDARD
            val probe = lifecycle.start(material(), ReadingMode.RSVP, device, 345, role = SessionRole.PROBE)
            sessions.get(probe.id)!!.role shouldBe "PROBE"
            // lo que la v5 guardó no es ningún papel: se lee como «no se preguntó», no como STANDARD
            SessionRole.of(SessionRole.NOT_RECORDED).shouldBeNull()
        }
    }

    "retomar con otra tasa de refresco cierra la sesión; con el ahorro de batería activo la marca" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val session = lifecycle.start(material(), ReadingMode.RSVP, device, 300)
            lifecycle.resume(session, DeviceContext("test", 1, 120f, powerSaveActive = false)).shouldBeNull()
            sessions.get("s1")!!.isOpen.shouldBeFalse()

            val other = lifecycle.start(material(), ReadingMode.RSVP, device, 300)
            val kept = lifecycle.resume(other, DeviceContext("test", 1, 60f, powerSaveActive = true)).shouldNotBeNull()
            kept.powerSaveActive.shouldBeTrue()
            sessions.get(other.id)!!.powerSaveActive.shouldBeTrue()
            lifecycle.finish(kept, completed = true).excludedFromAnalysis.shouldBeTrue()
        }
    }

    "una sesión abierta se retoma durante 30 minutos; después se cierra incompleta" {
        runTest {
            val sessions = FakeSessionRepository()
            val m = material()
            val t0 = Instant.ofEpochMilli(0)
            SessionLifecycle(sessions, Clock.fixed(t0, ZoneOffset.UTC), CountingIds("s"), installedVersionCode = 1)
                .start(m, ReadingMode.RSVP, device, 300)

            fun at(minutes: Long) = SessionLifecycle(
                sessions,
                Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC),
                CountingIds("x"),
                installedVersionCode = 1,
            )
            at(20).resumable()!!.id shouldBe "s1"
            at(40).resumable().shouldBeNull()
            val stale = sessions.get("s1")!!
            stale.isOpen.shouldBeFalse()
            stale.completed.shouldBeFalse()
            stale.excludedFromAnalysis.shouldBeTrue()
        }
    }

    "una sesión del modo 1 abierta no se ofrece para retomar: se cierra incompleta y sale la anterior" {
        // El modo 1 mide un tirón hasta «he terminado», y ese cronómetro no se retoma. Ofrecerla abría
        // la sesión de control en el lector RSVP (revisión de la fase 4).
        runTest {
            val sessions = FakeSessionRepository()
            val m = material()
            val t0 = Instant.ofEpochMilli(0)
            val ids = CountingIds("s")
            fun at(minutes: Long) = SessionLifecycle(
                sessions,
                Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC),
                ids,
                installedVersionCode = 1,
            )
            val rsvp = at(0).start(m, ReadingMode.RSVP, device, 300)
            val conventional = at(1).start(m, ReadingMode.CONVENTIONAL, device, 0)
            val paced = at(2).start(m, ReadingMode.CONVENTIONAL_PACED, device, 250)

            at(3).resumable()!!.id shouldBe rsvp.id
            for (id in listOf(conventional.id, paced.id)) {
                val closed = sessions.get(id)!!
                closed.isOpen.shouldBeFalse()
                closed.completed.shouldBeFalse()
                closed.excludedFromAnalysis.shouldBeTrue()
            }
        }
    }

    "con el ahorro de batería activo la sesión queda fuera del análisis aunque termine bien" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
            val session = lifecycle.start(material(), ReadingMode.RSVP, device.copy(powerSaveActive = true), 300)
            lifecycle.finish(session, completed = true).excludedFromAnalysis.shouldBeTrue()
        }
    }
    // --- caducar (docs/10 §103 b+d, precisado al abrir la fase 6) ---

    "closeExpired cierra incompletas las abiertas sin actividad desde hace más de 30 minutos y deja las demás" {
        runTest {
            val sessions = FakeSessionRepository()
            val m = material()
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val t0 = Instant.ofEpochMilli(0)
            val ids = CountingIds("s")
            fun clockAt(minutes: Long): Clock = Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC)
            fun at(minutes: Long) = SessionLifecycle(sessions, clockAt(minutes), ids, installedVersionCode = 1)

            // sin más actividad que su comienzo, en el minuto 0
            val idle = at(0).start(m, ReadingMode.RSVP, device, 300)
            // empezó en el 0 y cerró un fragmento en el 20: cuenta desde el 20, no desde startedAt
            val saved = at(0).start(m, ReadingMode.RSVP, device, 300)
            RecordBlock(sessions, CountingIds("b"), clockAt(20))(
                saved,
                SessionProgress(m.tokens, items, m.content),
                present(m, items, 300),
            )
            // empezó en el 15
            val recent = at(15).start(m, ReadingMode.RSVP, device, 300)
            // con plan, empezada en el 0, con un paso terminado en el 25: el final de un paso también cuenta
            sessions.createWithSteps(StepPlans.session(), StepPlans.steps())
            val warmup = checkNotNull(sessions.step(StepPlans.SESSION, StepPlans.WARMUP))
            sessions.updateStep(
                warmup.copy(
                    status = StepStatus.DONE,
                    startedAt = t0.plusSeconds(24 * 60),
                    completedAt = t0.plusSeconds(25 * 60),
                    completed = true,
                ),
            )

            at(40).closeExpired()
            sessions.get(idle.id)!!.let {
                it.isOpen.shouldBeFalse()
                it.completed.shouldBeFalse()
                it.excludedFromAnalysis.shouldBeTrue()
                it.endedAt shouldBe t0.plusSeconds(40 * 60)
            }
            withClue("las que tuvieron actividad hace menos de 30 minutos siguen abiertas") {
                sessions.get(saved.id)!!.isOpen.shouldBeTrue()
                sessions.get(recent.id)!!.isOpen.shouldBeTrue()
                sessions.get(StepPlans.SESSION)!!.isOpen.shouldBeTrue()
            }

            withClue("resumable no cambia: de las que quedan, la de actividad más reciente (el paso del 25)") {
                at(40).resumable()!!.id shouldBe StepPlans.SESSION
                sessions.get(saved.id)!!.isOpen.shouldBeTrue()
                sessions.get(recent.id)!!.isOpen.shouldBeTrue()
            }

            // pasados 30 minutos desde la última actividad de cada una, todas
            at(56).closeExpired()
            listOf(saved.id, recent.id).forEach { id ->
                sessions.get(id)!!.let {
                    it.isOpen.shouldBeFalse()
                    it.completed.shouldBeFalse()
                }
            }
            sessions.get(StepPlans.SESSION)!!.isOpen.shouldBeFalse()
            at(56).resumable().shouldBeNull()
        }
    }

    // --- otra versión de la app (docs/02 §7.2, 07-10-2026) ---

    "tras actualizar, closeExpired cierra incompletas las abiertas con la versión anterior aunque estén en la ventana" {
        runTest {
            val sessions = FakeSessionRepository()
            val m = material()
            val t0 = Instant.ofEpochMilli(0)
            val ids = CountingIds("s")
            fun at(
                minutes: Long,
                installed: Int,
            ) = SessionLifecycle(
                sessions,
                Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC),
                ids,
                installedVersionCode = installed,
            )

            // una lectura y una sesión con plan, abiertas con la versión 1, con su calentamiento hecho
            val old = at(0, installed = 1).start(m, ReadingMode.RSVP, device, 300)
            sessions.createWithSteps(StepPlans.session(), StepPlans.steps())
            val warmup = checkNotNull(sessions.step(StepPlans.SESSION, StepPlans.WARMUP))
            val warmedUp = warmup.copy(
                status = StepStatus.DONE,
                startedAt = t0.plusSeconds(2 * 60),
                completedAt = t0.plusSeconds(4 * 60),
                completed = true,
            )
            sessions.updateStep(warmedUp)
            // la app se actualiza a la 2, y en el minuto 5 se abre otra con ella
            val current = at(5, installed = 2).start(m, ReadingMode.RSVP, device.copy(appVersionCode = 2), 300)

            at(10, installed = 2).closeExpired()
            withClue("la lectura de la 1 se cierra como una caducada: incompleta y fuera del análisis") {
                sessions.get(old.id)!!.let {
                    it.isOpen.shouldBeFalse()
                    it.completed.shouldBeFalse()
                    it.excludedFromAnalysis.shouldBeTrue()
                    it.endedAt shouldBe t0.plusSeconds(10 * 60)
                    it.appVersionCode shouldBe 1
                }
            }
            withClue("la sesión con plan de la 1 también, y sus pasos se quedan como estaban") {
                sessions.get(StepPlans.SESSION)!!.let {
                    it.isOpen.shouldBeFalse()
                    it.completed.shouldBeFalse()
                }
                sessions.step(StepPlans.SESSION, StepPlans.WARMUP) shouldBe warmedUp
                sessions.stepsOf(StepPlans.SESSION).drop(1).map { it.status }.toSet() shouldBe
                    setOf(StepStatus.PENDING)
            }
            withClue("la de la versión de ahora no se toca, y es la que se ofrece retomar") {
                sessions.get(current.id)!!.isOpen.shouldBeTrue()
                at(10, installed = 2).resumable()!!.id shouldBe current.id
            }
        }
    }

    "retomar desde el inicio tras actualizar no ofrece la sesión que se dejó a medias: la cierra" {
        runTest {
            val sessions = FakeSessionRepository()
            val t0 = Instant.ofEpochMilli(0)
            fun at(
                minutes: Long,
                installed: Int,
            ) = SessionLifecycle(
                sessions,
                Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC),
                CountingIds("s"),
                installedVersionCode = installed,
            )
            val open = at(0, installed = 3).start(material(), ReadingMode.RSVP, device.copy(appVersionCode = 3), 300)
            at(1, installed = 3).resumable()!!.id shouldBe open.id

            at(2, installed = 4).resumable().shouldBeNull()
            sessions.get(open.id)!!.let {
                it.isOpen.shouldBeFalse()
                it.completed.shouldBeFalse()
                it.excludedFromAnalysis.shouldBeTrue()
            }
        }
    }

    // --- la dificultad del trozo en el paso 0 (docs/03 §2.4, docs/07 §8.2) ---

    "start congela la dificultad del trozo en el paso 0, y la sesión la conserva al guardar y al cerrar" {
        runTest {
            val texts = FakeTextRepository()
            texts.put(
                TestRecords.text("a", difficulty = 0.5),
                StepPlans.CONTENT_A,
                listOf(StepPlans.a1.copy(difficultyScore = 0.42), StepPlans.a2),
            )
            val m = PrepareReading(texts, FakeSettingsRepository(), SpanishProfile(), CountingSeeds())("a", "a1")
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, fixedClock(60_000), CountingIds("s"), installedVersionCode = 1)
            val session = lifecycle.start(m, ReadingMode.RSVP, device, 300)

            sessions.step(session.id, SessionStepRecord.MIRROR_STEP)!!.let {
                it.segmentDifficultyScore shouldBe 0.42
                // la del texto entero sigue siendo la del texto: son dos cosas
                it.textDifficultyScore shouldBe 0.5
                it.segmentId shouldBe "a1"
            }

            // un fragmento reescribe la sesión, y con ella su espejo: lo que la sesión no tiene se conserva
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val progress = SessionProgress(m.tokens, items, m.content)
            val updated = recordBlock(sessions)(session, progress, present(m, items, 300))
            sessions.step(session.id, SessionStepRecord.MIRROR_STEP)!!.let {
                it.segmentDifficultyScore shouldBe 0.42
                it.wordsPresented shouldBe updated.wordsPresented
            }

            lifecycle.finish(updated, completed = true)
            sessions.step(session.id, SessionStepRecord.MIRROR_STEP)!!.let {
                it.segmentDifficultyScore shouldBe 0.42
                it.status shouldBe StepStatus.DONE
                it.completed.shouldBeTrue()
            }
        }
    }

    "una sesión del texto entero no tiene trozo: su paso 0 se queda sin dificultad del trozo" {
        runTest {
            val sessions = FakeSessionRepository()
            val m = material()
            m.segment.shouldBeNull()
            val session = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
                .start(m, ReadingMode.RSVP, device, 300)
            sessions.step(session.id, SessionStepRecord.MIRROR_STEP)!!.segmentDifficultyScore.shouldBeNull()
        }
    }

    // --- retomar y ver todo (G18, docs/04 §7.3) ---

    "un salto dentro de un fragmento deja la lectura sin terminar al retomarla, aunque luego se vea hasta el final" {
        runTest {
            val m = material(content = longText(LONG_WORDS))
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            fun progress() = SessionProgress(m.tokens, items, m.content)
            val open = TestRecords.session("s1", "t1", null, startedAtMillis = 0, completed = false, open = true)
            progress().wordCount shouldBe LONG_WORDS

            // 0..300 con un salto de la 100 a la 115: los extremos cubren 301 palabras y se vieron 286
            val skipped = listOf(wordFragment("s1", from = 0, to = 300, words = 286))
            val restored = progress()
            restored.restore(open.copy(wordsPresented = 286), skipped) shouldBe 301
            restored.sawEverything.shouldBeFalse()
            // y se lee el resto, hasta la última: no falta ninguna que se pueda situar, pero el hueco sigue
            restored.see(presentRun(m, items, from = items.firstItemOfWord(301)))
            restored.firstUnseenWord shouldBe -1
            restored.sawEverything.shouldBeFalse()

            // sin salto, las 301: retomada y leída hasta el final, está toda vista
            val whole = listOf(wordFragment("s1", from = 0, to = 300, words = 301))
            val complete = progress()
            complete.restore(open.copy(wordsPresented = 301), whole) shouldBe 301
            complete.sawEverything.shouldBeFalse() // aún faltan las de después
            complete.see(presentRun(m, items, from = items.firstItemOfWord(301)))
            complete.sawEverything.shouldBeTrue()
        }
    }

    // G18: solo las palabras sin ver sacan la lectura del análisis. Un fragmento retomado que retrocede con ←
    // a palabras del anterior y luego salta con → por encima de otras que también vio aquel tiene saltos
    // dentro (su `wordsPresented` es menor que su tramo), pero no deja ninguna palabra sin ver: la cuenta de
    // la sesión cuadra con lo que marcan los extremos, y eso es lo que decide.
    "un salto por encima de palabras que ya vio otro fragmento no es un hueco" {
        runTest {
            val m = material(content = longText(LONG_WORDS))
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val open = TestRecords.session("s1", "t1", null, startedAtMillis = 0, completed = false, open = true)
            // el primero, 0..200 sin saltos; el segundo, 190..300, saltó 196..200, que ya había visto el primero
            val fragments = listOf(
                wordFragment("s1", from = 0, to = 200, words = 201),
                wordFragment("s1", from = 190, to = 300, words = 106, order = 1),
            )

            val restored = SessionProgress(m.tokens, items, m.content)
            restored.restore(open.copy(wordsPresented = 301), fragments) shouldBe 301
            restored.see(presentRun(m, items, from = items.firstItemOfWord(301)))
            restored.firstUnseenWord shouldBe -1
            withClue("las 301 de los extremos se vieron todas: el salto no dejó ninguna sin ver") {
                restored.sawEverything.shouldBeTrue()
            }

            // con los mismos fragmentos, una cuenta que no llega a 301 sí es un hueco: hubo palabras sin ver
            val gap = SessionProgress(m.tokens, items, m.content)
            gap.restore(open.copy(wordsPresented = 296), fragments) shouldBe 301
            gap.see(presentRun(m, items, from = items.firstItemOfWord(301)))
            gap.firstUnseenWord shouldBe -1
            gap.sawEverything.shouldBeFalse()
        }
    }

    "el salto se nota al retomar también grabado de verdad, y sin él la misma lectura queda vista" {
        runTest {
            val m = material(content = longText(LONG_WORDS))
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            for (skip in listOf(true, false)) {
                val sessions = FakeSessionRepository()
                val session = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
                    .start(m, ReadingMode.RSVP, device, 300)
                // de la 0 a la 300, con → tras la 99 hasta la 115 si toca, y el proceso muere
                val first = presentRun(
                    m,
                    items,
                    from = 0,
                    untilItem = items.firstItemOfWord(300),
                    skip = (items.firstItemOfWord(99) to items.firstItemOfWord(115)).takeIf { skip },
                )
                val saved = recordBlock(sessions)(session, SessionProgress(m.tokens, items, m.content), first)
                saved.wordsPresented shouldBe if (skip) 286 else 301

                val again = SessionProgress(m.tokens, items, m.content)
                val next = again.restore(sessions.get(session.id)!!, sessions.blocksOf(session.id))
                next shouldBe 301
                recordBlock(sessions)(saved, again, presentRun(m, items, from = items.firstItemOfWord(next)))
                again.firstUnseenWord shouldBe -1
                withClue("con el salto, el proceso muerto no da la lectura por completa (skip = $skip)") {
                    again.sawEverything shouldBe !skip
                }
            }
        }
    }

    // `wordsPresented` cuenta una palabra cuando se ve el ítem que la empieza y, con grupos, un ítem trae
    // varias. Si los extremos de un fragmento cortado a mitad cubrieran palabras que la cuenta no sumó, toda
    // lectura agrupada retomada saldría sin terminar: un error sistemático, no conservador. Las dos cuentas
    // salen de los mismos ítems vistos (`wasShown` y `wordsOf`), y aquí se comprueba.
    "una lectura agrupada sin saltos, cortada a mitad de grupo y retomada varias veces, queda vista entera" {
        runTest {
            val m = material(content = longText(LONG_WORDS))
            // el modo 4 con grupos de 1 a 3 palabras, y el 5, cuyas zonas son grupos de 4 o 5
            val layouts = listOf(
                ReadingMode.CHUNKED to listOf(2, 3, 1, 3, 2),
                ReadingMode.GUIDED_FIXATIONS to listOf(4, 5),
            )
            for ((mode, sizes) in layouts) {
                val grouping = Grouping(groupsOf(m.tokens.size, sizes), ChunkTiming.FixedPlusLinear(), m.content)
                val items = RsvpItems.layoutGroups(
                    m.tokens,
                    m.snapshot.timingMode(),
                    m.snapshot.naturalParams(),
                    grouping,
                )
                val spec = BlockSpec(mode, SessionStepRecord.kindFor(mode))
                val sessions = FakeSessionRepository()
                var session = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
                    .start(m, mode, device, 300)
                var progress = SessionProgress(m.tokens, items, m.content)
                var from = 0
                // tres cortes, cada uno con un grupo a la vista, y el proceso muere tras cada uno
                for (cutWord in listOf(58, 161, 298)) {
                    val cutItem = items.firstItemOfWord(cutWord)
                    withClue("$mode: el corte cae en un grupo") { items.kinds[cutItem] shouldBe ItemKind.GROUP }
                    val cut = presentRun(m, items, from = from, untilItem = cutItem, spec = spec)
                    session = recordBlock(sessions)(session, progress, cut)
                    progress = SessionProgress(m.tokens, items, m.content)
                    val next = progress.restore(sessions.get(session.id)!!, sessions.blocksOf(session.id))
                    withClue("$mode: la palabra del corte y el resto de su grupo ya se vieron") {
                        (next > cutWord).shouldBeTrue()
                        progress.wordsPresented shouldBe next
                    }
                    from = items.firstItemOfWord(next)
                }
                session = recordBlock(sessions)(session, progress, presentRun(m, items, from = from, spec = spec))
                session.wordsPresented shouldBe LONG_WORDS
                withClue("$mode: sin saltos y retomada tres veces, está vista entera") {
                    progress.sawEverything.shouldBeTrue()
                }
                withClue("$mode: y repuesta una vez más con todo guardado, también") {
                    SessionProgress(m.tokens, items, m.content).let {
                        it.restore(sessions.get(session.id)!!, sessions.blocksOf(session.id))
                        it.sawEverything.shouldBeTrue()
                    }
                }
            }
        }
    }

    "una continuación que empezó dentro de un grupo no se toma por un salto al retomarla" {
        runTest {
            val m = material(content = longText(LONG_WORDS))
            val grouping = Grouping(groupsOf(m.tokens.size, listOf(5)), ChunkTiming.FixedPlusLinear(), m.content)
            val items = RsvpItems.layoutGroups(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams(), grouping)
            val spec = BlockSpec(ReadingMode.CHUNKED, SessionStepRecord.kindFor(ReadingMode.CHUNKED))
            val sessions = FakeSessionRepository()
            val session = SessionLifecycle(sessions, fixedClock(0), CountingIds("s"), installedVersionCode = 1)
                .start(m, ReadingMode.CHUNKED, device, 300)
            // el marcador dice 102 y el grupo que la contiene empieza en la 100: la sesión hereda 0..101
            val live = SessionProgress(m.tokens, items, m.content).also { it.markSeen(0, 101) }
            val start = items.firstItemOfWord(102)
            items.wordsOf(start).first shouldBe 100
            val saved = recordBlock(sessions)(
                session,
                live,
                presentRun(m, items, from = start, untilItem = items.firstItemOfWord(200), spec = spec),
            )
            val again = SessionProgress(m.tokens, items, m.content)
            val next = again.restore(sessions.get(session.id)!!, sessions.blocksOf(session.id))
            recordBlock(sessions)(saved, again, presentRun(m, items, from = items.firstItemOfWord(next), spec = spec))
            again.firstUnseenWord shouldBe -1
            again.sawEverything.shouldBeTrue()
        }
    }
})

/** Las palabras del texto largo de los casos de retomar: más de las 301 que cubre el fragmento del salto. */
private const val LONG_WORDS = 400

/** Un párrafo de [words] palabras en frases de diez: cada palabra es un token y no hay saltos de párrafo. */
private fun longText(words: Int): String = (1..words).joinToString(" ") { if (it % 10 == 0) "final." else "palabra" }

/** Grupos de tokens consecutivos con los tamaños de [sizes], en ciclo, que cubren los [tokens] en orden. */
private fun groupsOf(
    tokens: Int,
    sizes: List<Int>,
): List<IntRange> {
    val groups = mutableListOf<IntRange>()
    var start = 0
    while (start < tokens) {
        val end = minOf(tokens, start + sizes[groups.size % sizes.size])
        groups += start until end
        start = end
    }
    return groups
}

/**
 * El fragmento número [order] (el primero por defecto) de la sesión [sessionId], con sus extremos
 * [from]..[to] y las palabras distintas que vio él ([words]): menos que las de sus extremos es un salto
 * dentro de él.
 */
private fun wordFragment(
    sessionId: String,
    from: Int,
    to: Int,
    words: Int,
    order: Int = 0,
) = BlockRecord(
    id = "$sessionId-b$order", sessionId = sessionId, orderIndex = order, kind = BlockKind.RSVP,
    mode = ReadingMode.RSVP, startedAt = Instant.ofEpochMilli(0),
    endedAt = Instant.ofEpochMilli(500), nominalWpm = 300, achievedWpm = 290.0,
    wordsPresented = words, charsPresented = 0, syllablesPresented = 0, itemsPresented = 0, activeMillis = 500,
    nominalMillis = 500, backtrackCount = 0, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
    timingErrorSignedNanos = 0, timingEventCount = 0, comprehension = null, comprehensionCorrected = null,
    accuracy = null, startWordIndex = from, endWordIndex = to, stepIndex = SessionStepRecord.MIRROR_STEP,
)
