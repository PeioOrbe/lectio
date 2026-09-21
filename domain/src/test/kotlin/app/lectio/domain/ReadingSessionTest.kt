package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRole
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(60_000), CountingIds("s"))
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
            val session = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val session = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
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
            SessionLifecycle(sessions, FakeProfileRepository(), Clock.fixed(t0, ZoneOffset.UTC), CountingIds("s"))
                .start(m, ReadingMode.RSVP, device, 300)

            fun at(minutes: Long) = SessionLifecycle(
                sessions,
                FakeProfileRepository(),
                Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC),
                CountingIds("x"),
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
                FakeProfileRepository(),
                Clock.fixed(t0.plusSeconds(minutes * 60), ZoneOffset.UTC),
                ids,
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
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(0), CountingIds("s"))
            val session = lifecycle.start(material(), ReadingMode.RSVP, device.copy(powerSaveActive = true), 300)
            lifecycle.finish(session, completed = true).excludedFromAnalysis.shouldBeTrue()
        }
    }
})
