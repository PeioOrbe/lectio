package app.lectio.domain

import app.lectio.core.model.ChunkingDefaults
import app.lectio.core.model.ExperimentAvailability
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.rsvp.ChunkTiming
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * El preregistro (docs/08 §2 y §3.1, docs/10 §129a): qué congela la fila que se escribe y, sobre todo, las
 * ocho negativas, que son lo que de verdad protege la medida. Ninguna de ellas puede escribir nada: una
 * hipótesis y una predicción escritas no se vuelven a tocar nunca, así que lo que se rechaza se rechaza
 * **antes** de la fila y no después.
 *
 * El caso de hoy es una de las negativas: el corpus son doce textos de calidad B mientras A5 no esté hecha,
 * y un experimento pide veinticuatro de calidad A nunca leídos (docs/06 §1 y §2.5).
 */
class PreregisterExperimentTest : StringSpec({

    /** El nombre y la hipótesis del experimento B de las pruebas, en las palabras del lector. */
    val nameB = "¿Me sirve el RSVP?"
    val hypothesisB = "Leeré igual de rápido y entenderé lo mismo que en papel."

    /** La predicción de D, que el catálogo deja **abierta**: la escribe quien preregistra. */
    val chunkedFaster = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.FAVORS_ARM,
        favoredArm = ReadingMode.CHUNKED.name,
        minimumDifference = 20.0,
    )

    /** La predicción sugerida del catálogo, que en B es la negativa que docs/08 §3 saca de la literatura. */
    fun suggested(id: ExperimentId): PredictedOutcome =
        checkNotNull(ExperimentCatalog.templateOf(id).suggestedPrediction)

    /** Los identificadores de [count] textos del corpus: `c0`, `c1`… */
    fun corpusIds(count: Int): List<String> = List(count) { "c$it" }

    /**
     * El corpus **firmado** (A5 hecha): una variante de calidad A sin usar en el trozo de cada texto de
     * [ids]. Sin ella, `findUnused` no devuelve nada y no hay con qué medir (docs/06 §1).
     */
    fun signed(ids: List<String>): ScriptedCurated {
        val set = StepPlans.questionSet("h", scoring = 6, generatorId = GeneratorIds.CURATED, variant = "A")
        return ScriptedCurated(unusedBySegment = ids.associate { "${it}k0" to listOf(set) })
    }

    /** La fila del experimento que ya estaba en curso cuando se intenta preregistrar otro. */
    fun openRun(id: String): ExperimentRunRecord = ExperimentRunRecord(
        id = id,
        templateId = ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
        name = "Los grupos",
        hypothesis = "Con grupos de tres entenderé lo mismo a más velocidad.",
        prediction = chunkedFaster,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name),
        plannedSessionsPerArm = ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM,
        textAssignmentSeed = 7L,
        genre = TextGenre.NARRATIVA_SENCILLA,
        targetWpm = 400,
        chunkWordsPerFixation = 3,
        deviceModel = "Pixel 8a",
        appVersionCode = 42,
        startedAt = Instant.EPOCH,
        endedAt = null,
        conclusion = null,
    )

    /**
     * Los experimentos en memoria, con la única regla que su puerto pide y el esquema no puede dar:
     * [ExperimentRepository.preregister] devuelve false, **sin escribir nada**, si ya hay uno en curso.
     */
    @Suppress("TooManyFunctions") // el puerto las tiene; el doble las tiene todas, como FakeSessionRepository
    class FakeExperiments : ExperimentRepository {
        private val runs = mutableMapOf<String, ExperimentRunRecord>()
        private val slots = mutableListOf<ExperimentSlotRecord>()

        /** Cuántas veces se escribió: una negativa no puede escribir ninguna. */
        var writes = 0
            private set

        /** Lo que otro proceso hace justo antes de que la transacción mire si hay alguno en curso. */
        var meanwhile: () -> Unit = {}

        /** Mete una fila sin pasar por el preregistro: el experimento que ya estaba. */
        fun put(run: ExperimentRunRecord) {
            runs[run.id] = run
        }

        /** Ni fila ni plazas, que es lo que tiene que quedar tras una negativa. */
        fun nothingWritten() {
            writes shouldBe 0
            slots.shouldBeEmpty()
        }

        override suspend fun preregister(
            run: ExperimentRunRecord,
            slots: List<ExperimentSlotRecord>,
        ): Boolean {
            meanwhile()
            if (runs.values.any { it.endedAt == null }) return false
            writes++
            runs[run.id] = run
            this.slots += slots
            return true
        }

        override suspend fun run(id: String): ExperimentRunRecord? = runs[id]

        override suspend fun runInProgress(): ExperimentRunRecord? = runs.values.firstOrNull { it.endedAt == null }

        override fun observeRuns(): Flow<List<ExperimentRunRecord>> =
            flowOf(runs.values.sortedByDescending { it.startedAt })

        override suspend fun slotsOf(runId: String): List<ExperimentSlotRecord> =
            slots.filter { it.runId == runId }.sortedBy { it.sessionIndex }

        override suspend fun nextSlot(runId: String): ExperimentSlotRecord? =
            slotsOf(runId).firstOrNull { it.sessionId == null }

        override suspend fun linkSession(
            slotId: String,
            sessionId: String,
        ): ExperimentWriteOutcome {
            val at = slots.indexOfFirst { it.id == slotId && it.sessionId == null }
            if (at >= 0) slots[at] = slots[at].copy(sessionId = sessionId)
            return ExperimentWriteOutcome.ofChangedRows(if (at >= 0) 1 else 0)
        }

        override suspend fun reservedSegmentIds(): List<String> = slots
            .filter { it.sessionId == null && runs[it.runId]?.endedAt == null }
            .map { it.segmentId }

        override suspend fun finish(
            runId: String,
            endedAt: Instant,
        ): ExperimentWriteOutcome {
            val stored = runs.getValue(runId)
            if (stored.endedAt != null) return ExperimentWriteOutcome.ALREADY_DONE
            runs[runId] = stored.copy(endedAt = endedAt)
            return ExperimentWriteOutcome.APPLIED
        }

        override suspend fun setConclusion(
            runId: String,
            text: String,
        ): ExperimentWriteOutcome {
            val stored = runs.getValue(runId)
            if (stored.conclusion == text) return ExperimentWriteOutcome.ALREADY_DONE
            runs[runId] = stored.copy(conclusion = text)
            return ExperimentWriteOutcome.APPLIED
        }
    }

    /**
     * El preregistro con sus puertos en memoria: la biblioteca, las sesiones —que son lo que dice si un
     * texto se leyó—, los ajustes, el corpus curado y los experimentos.
     */
    class Harness(
        curated: CuratedSource,
        prefs: UserPreferences = UserPreferences(),
    ) {
        val clock = MutableClock(Instant.ofEpochMilli(1_700_000_000_000))
        val experiments = FakeExperiments()
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val device = DeviceContext("Pixel 8a", 42, 120f, powerSaveActive = false)
        val preregister = PreregisterExperiment(
            experiments = experiments,
            texts = texts,
            sessions = sessions,
            settings = FakeSettingsRepository(prefs),
            curated = curated,
            runner = ExperimentRunner(CountingIds("p")),
            clock = clock,
            ids = CountingIds("x"),
            seeds = CountingSeeds(),
        )

        /** Un texto del corpus curado por cada identificador, de un solo trozo (`<id>k0`) y sin leer. */
        fun corpus(
            ids: List<String>,
            genre: TextGenre = TextGenre.DIVULGACION,
            reservedFor: String = ImportProvenance.NO_RESERVATION,
        ) {
            ids.forEachIndexed { i, id ->
                // cada trozo con su dificultad: el reparto los empareja por ella
                val difficulty = 0.30 + i * 0.01
                val text = TestRecords.text(id, genre = genre, difficulty = difficulty, curated = true)
                    .copy(source = TextSource.CURATED, wordCount = 700, reservedFor = reservedFor)
                val only = TestRecords.segment("${id}k0", id, SegmentKind.CHUNK, 0, 0, 600)
                    .copy(wordCount = 700, difficultyScore = difficulty)
                texts.put(text, "x".repeat(600), listOf(only))
            }
        }

        /** Deja el texto leído, que es lo que lo gasta: media lectura lo contamina igual que una entera. */
        suspend fun read(id: String) {
            sessions.create(TestRecords.session("s-$id", id, "${id}k0", clock.millis(), completed = true))
        }
    }

    /** El preregistro de B con su hipótesis escrita y su WPM objetivo elegido. */
    fun newB(): NewExperiment = NewExperiment(
        templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        name = nameB,
        hypothesis = hypothesisB,
        prediction = suggested(ExperimentId.B_RSVP_VS_CONVENTIONAL),
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
    )

    /** El de D, con su predicción escrita y sus tres palabras por fijación. */
    fun newD(): NewExperiment = newB().copy(
        templateId = ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
        name = "¿Me sirven los grupos?",
        prediction = chunkedFaster,
        chunkWordsPerFixation = 3,
    )

    /** Un experimento de B listo para preregistrarse: veinticuatro textos curados, firmados y sin leer. */
    fun ready(prefs: UserPreferences = UserPreferences()): Harness {
        val ids = corpusIds(24)
        return Harness(signed(ids), prefs).apply { corpus(ids) }
    }

    "un experimento ejecutable se preregistra entero: su fila congelada y sus 24 plazas" {
        runTest {
            val h = ready()

            val done = h.preregister(newB(), h.device).shouldBeInstanceOf<PreregisterResult.Preregistered>()

            val run = done.run
            run.id shouldBe "x1"
            run.templateId shouldBe ExperimentId.B_RSVP_VS_CONVENTIONAL
            run.name shouldBe nameB
            run.hypothesis shouldBe hypothesisB
            run.prediction shouldBe suggested(ExperimentId.B_RSVP_VS_CONVENTIONAL)
            withClue("el diseño y los brazos salen del catálogo, en su orden (docs/08 §3)") {
                run.design shouldBe ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED
                run.arms shouldContainExactly listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name)
            }
            run.plannedSessionsPerArm shouldBe ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM
            withClue("la semilla del reparto se guarda: con ella se reconstruye años después") {
                run.textAssignmentSeed shouldBe 1L
            }
            run.genre shouldBe TextGenre.DIVULGACION
            run.targetWpm shouldBe 400
            withClue("en B ningún brazo agrupa, así que la fila no dice palabras por fijación") {
                run.chunkWordsPerFixation.shouldBeNull()
            }
            withClue("un experimento vale en un solo móvil (docs/10 §14a)") {
                run.deviceModel shouldBe "Pixel 8a"
                run.appVersionCode shouldBe 42
            }
            run.startedAt shouldBe h.clock.instant()
            withClue("nace en curso y sin conclusión: la escribe el lector, y la app no declara ganador") {
                run.endedAt.shouldBeNull()
                run.conclusion.shouldBeNull()
            }
            done.slots.size shouldBe 24
            done.slots.map { it.sessionIndex } shouldContainExactly List(24) { it }
            done.slots.all { it.runId == run.id && it.sessionId == null } shouldBe true
            h.experiments.writes shouldBe 1
        }
    }

    "D congela las palabras por fijación, que son su condición" {
        runTest {
            val h = ready()

            val done = h.preregister(newD(), h.device).shouldBeInstanceOf<PreregisterResult.Preregistered>()

            done.run.arms shouldContainExactly listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name)
            done.run.chunkWordsPerFixation shouldBe 3
            withClue("las plazas alternan los dos modos del catálogo y nada más") {
                done.slots.map { it.arm }.distinct().sorted() shouldContainExactly
                    listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name).sorted()
            }
        }
    }

    "A, C y E no se preregistran, y la negativa dice por qué no" {
        runTest {
            val h = ready()
            val notRunnable = listOf(
                ExperimentId.A_BASELINE to ExperimentAvailability.BASELINE,
                ExperimentId.C_ORP_ON_VS_OFF to ExperimentAvailability.NO_DATA_SOURCE,
                ExperimentId.E_FIXATIONS_VS_CONVENTIONAL to ExperimentAvailability.PRECONFIGURED,
            )

            notRunnable.forEach { (id, availability) ->
                h.preregister(newB().copy(templateId = id), h.device) shouldBe
                    PreregisterResult.NotRunnable(id, availability)
            }
            h.experiments.nothingWritten()
        }
    }

    "como mucho hay uno en curso" {
        runTest {
            val h = ready()
            val first = h.preregister(newB(), h.device).shouldBeInstanceOf<PreregisterResult.Preregistered>()

            val second = h.preregister(newB().copy(name = "el segundo"), h.device)

            second shouldBe PreregisterResult.AnotherInProgress(first.run)
            withClue("el segundo no escribe: dos a la vez intercalarían condiciones y arruinarían los dos") {
                h.experiments.writes shouldBe 1
            }
        }
    }

    "si otro se cuela mientras se escribe, manda la comprobación de dentro de la transacción" {
        runTest {
            val h = ready()
            val other = openRun("el que ya estaba")
            h.experiments.meanwhile = { h.experiments.put(other) }

            val result = h.preregister(newB(), h.device)

            result shouldBe PreregisterResult.AnotherInProgress(other)
            h.experiments.nothingWritten()
        }
    }

    "con el corpus de hoy no hay experimento: doce textos y de calidad B (A5)" {
        runTest {
            val unsigned = Harness(ScriptedCurated()).apply { corpus(corpusIds(12)) }

            withClue("sirven para entrenar y no para medir: la regla de oro solo admite calidad A") {
                unsigned.preregister(newB(), unsigned.device) shouldBe
                    PreregisterResult.NotEnoughTexts(needed = 24, available = 0, genre = TextGenre.DIVULGACION)
            }

            val ids = corpusIds(12)
            val half = Harness(signed(ids)).apply { corpus(ids) }
            half.preregister(newB(), half.device) shouldBe
                PreregisterResult.NotEnoughTexts(needed = 24, available = 12, genre = TextGenre.DIVULGACION)
            half.experiments.nothingWritten()
        }
    }

    "no cuentan los de otro género, los ya leídos ni los reservados para otra medida" {
        runTest {
            val ids = corpusIds(23) + listOf("juridico", "reservado", "leido")
            val h = Harness(signed(ids))
            h.corpus(corpusIds(23))
            h.corpus(listOf("juridico"), genre = TextGenre.JURIDICO)
            h.corpus(listOf("reservado"), reservedFor = CorpusReservation.BASELINE.name)
            h.corpus(listOf("leido"))
            h.read("leido")

            h.preregister(newB(), h.device) shouldBe
                PreregisterResult.NotEnoughTexts(needed = 24, available = 23, genre = TextGenre.DIVULGACION)
        }
    }

    "una hipótesis en blanco no es un preregistro" {
        runTest {
            val h = ready()

            h.preregister(newB().copy(hypothesis = "   "), h.device) shouldBe PreregisterResult.EmptyHypothesis
            h.experiments.nothingWritten()
        }
    }

    "una predicción que no se puede comprobar no se preregistra" {
        runTest {
            val h = ready()
            // los retrocesos contra el modo 1, que no los cuenta: su veredicto sería «no se puede decir»
            val backtracks = PredictedOutcome(
                metric = ExperimentMetric.BACKTRACKS_PER_100_WORDS,
                direction = PredictionDirection.FAVORS_ARM,
                favoredArm = ReadingMode.RSVP.name,
                minimumDifference = 1.0,
            )

            h.preregister(newB().copy(prediction = backtracks), h.device) shouldBe
                PreregisterResult.IncoherentPrediction
            h.experiments.nothingWritten()
        }
    }

    "el contrapeso ABBA necesita un número par de sesiones por condición" {
        runTest {
            val h = ready()

            listOf(11, 1, 0, -2).forEach { sessions ->
                h.preregister(newB().copy(sessionsPerArm = sessions), h.device) shouldBe
                    PreregisterResult.OddSessionsPerArm(sessions)
            }
            h.experiments.nothingWritten()
        }
    }

    "un brazo que agrupa sin palabras por fijación no dice qué condición mide" {
        runTest {
            val h = ready()

            h.preregister(newD().copy(chunkWordsPerFixation = null), h.device) shouldBe
                PreregisterResult.MissingChunkSize
            withClue("una palabra por presentación es el modo 2: D compararía el modo 4 contra sí mismo") {
                h.preregister(newD().copy(chunkWordsPerFixation = 1), h.device) shouldBe
                    PreregisterResult.MissingChunkSize
            }
            h.experiments.nothingWritten()
        }
    }

    "el tope de los grupos son 750 WPM con el coste fijo de aparición de 80 ms" {
        runTest {
            val h = ready()
            maxChunkedWpm(ChunkTiming.DEFAULT_FIXED_COST_MILLIS) shouldBe 750

            h.preregister(newD().copy(targetWpm = 775), h.device) shouldBe
                PreregisterResult.WpmTooHighForGroups(targetWpm = 775, maxWpm = 750, fixedCostMillis = 80)
            h.experiments.nothingWritten()
            withClue("justo en el tope cabe: el coste fijo iguala el presupuesto de una palabra") {
                h.preregister(newD().copy(targetWpm = 750), h.device)
                    .shouldBeInstanceOf<PreregisterResult.Preregistered>()
            }
        }
    }

    "con la temporización proporcional no hay coste fijo, así que no hay tope" {
        runTest {
            val h = ready(UserPreferences(chunkTimingId = ChunkingDefaults.TIMING_PROPORTIONAL))

            h.preregister(newD().copy(targetWpm = 900), h.device)
                .shouldBeInstanceOf<PreregisterResult.Preregistered>()
        }
    }
})
