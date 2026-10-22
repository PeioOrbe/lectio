package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.PagedText
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.LevelVerdict
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * La sesión de un experimento (docs/08 §3.1): qué plaza toca, con qué condición se lee, de dónde sale su
 * WPM y qué se dice cuando la plaza no se puede leer. Lo que se comprueba aquí es sobre todo lo que **no**
 * puede pasar: que la velocidad salga del adaptativo y no de la fila, que una plaza se reasigne, que un
 * experimento mueva la curva o un nivel, o que una sesión de entrenamiento gaste el texto que una plaza
 * está esperando.
 *
 * El plan no escribe ninguna sesión (ver el informe de la capa B), así que donde hace falta una la
 * escribe el arnés: la **forma** de esa sesión es de la capa que falta, y el plan la lee por su paso de
 * lectura para no depender de ella.
 */
class ExperimentSessionTest : StringSpec({

    /** El WPM objetivo que congela la fila del experimento, distinto de cualquier objetivo del adaptativo. */
    val targetWpm = 400

    /** Las palabras por fijación del brazo que agrupa, congeladas en la fila (docs/08 §3.1). */
    val chunkWords = 3

    /** El experimento de las pruebas: dos sesiones por condición, cuatro plazas. */
    val runId = "run-1"

    /**
     * La fila de un experimento del catálogo, con su predicción negativa —coherente con cualesquiera
     * brazos, que es lo que hace que sirva para B y para D— y lo que define su condición congelado.
     */
    fun runOf(
        template: ExperimentId = ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
        words: Int? = chunkWords,
        endedAt: Instant? = null,
    ): ExperimentRunRecord = ExperimentRunRecord(
        id = runId,
        templateId = template,
        name = "¿Me sirven los grupos?",
        hypothesis = "Leeré más rápido entendiendo lo mismo.",
        prediction = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 20.0,
        ),
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = ExperimentCatalog.templateOf(template).arms.map { it.name },
        plannedSessionsPerArm = 2,
        textAssignmentSeed = 7L,
        genre = TextGenre.NARRATIVA_SENCILLA,
        targetWpm = targetWpm,
        chunkWordsPerFixation = words,
        deviceModel = "test",
        appVersionCode = 1,
        startedAt = Instant.ofEpochMilli(1_000),
        endedAt = endedAt,
        conclusion = null,
    )

    /** Una plaza del reparto: su brazo y el trozo único (`<id>k0`) de su texto curado. */
    fun slotOf(
        index: Int,
        arm: ReadingMode,
        text: String,
        segment: String = "${text}k0",
    ): ExperimentSlotRecord = ExperimentSlotRecord(
        id = "slot-$index",
        runId = runId,
        sessionIndex = index,
        arm = arm.name,
        textId = text,
        segmentId = segment,
        sessionId = null,
    )

    /** El reparto ABBA de un experimento de dos sesiones por condición, con sus cuatro textos. */
    fun slotsOfD(): List<ExperimentSlotRecord> = listOf(
        slotOf(0, ReadingMode.CHUNKED, "a"),
        slotOf(1, ReadingMode.RSVP, "b"),
        slotOf(2, ReadingMode.RSVP, "c"),
        slotOf(3, ReadingMode.CHUNKED, "d"),
    )

    /**
     * Los experimentos en memoria, con las dos reglas que el puerto pide y el esquema no puede dar: no se
     * preregistra si ya hay uno en curso, y **una plaza cumplida no se reasigna**
     * ([ExperimentRepository.linkSession]).
     */
    @Suppress("TooManyFunctions") // el puerto las tiene, y el doble las tiene todas
    class FakeExperiments : ExperimentRepository {
        private val runs = mutableMapOf<String, ExperimentRunRecord>()
        private val slots = mutableListOf<ExperimentSlotRecord>()

        override suspend fun preregister(
            run: ExperimentRunRecord,
            slots: List<ExperimentSlotRecord>,
        ): Boolean {
            if (runs.values.any { it.endedAt == null }) return false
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

        /** La plaza tal como está guardada, para comprobar a quién quedó atada. */
        fun slot(id: String): ExperimentSlotRecord = slots.first { it.id == id }
    }

    /**
     * El plan de la sesión de experimento con sus puertos en memoria. [signed] son los trozos con una
     * variante curada de calidad A sin usar: vacío es el corpus de hoy, sin firmar (A5), donde no hay
     * medida posible.
     */
    class Harness(
        signed: List<String> = listOf("a", "b", "c", "d"),
        prefs: UserPreferences = UserPreferences(),
    ) {
        val curated = ScriptedCurated(
            unusedBySegment = signed.associate { id ->
                "${id}k0" to listOf(
                    StepPlans.questionSet(
                        segmentHash = "${id}k0",
                        scoring = CorpusSchema.SCORING_QUESTIONS_PER_SET,
                        generatorId = GeneratorIds.CURATED,
                        variant = "A",
                    ),
                )
            },
        )
        val training = TrainingHarness(prefs, curated)
        val experiments = FakeExperiments()
        private val planner = PlanExperimentSession(
            training.texts,
            training.sessions,
            training.settings,
            experiments,
            curated,
            SpanishProfile(),
            training.seeds,
        )
        val claim = ClaimExperimentSlot(training.sessions, experiments)
        private var sessionsRead = 0

        /** Los textos del corpus curado entre los que reparte el experimento: uno por plaza, de un trozo. */
        fun corpus(ids: List<String> = listOf("a", "b", "c", "d")) = ids.forEach { training.single(it) }

        suspend fun preregister(
            run: ExperimentRunRecord = runOf(),
            slots: List<ExperimentSlotRecord> = slotsOfD(),
        ) {
            experiments.preregister(run, slots) shouldBe true
        }

        suspend fun plan(): ExperimentPlan? = planner()

        suspend fun ready(): ExperimentPlan.Ready = plan().shouldBeInstanceOf<ExperimentPlan.Ready>()

        /**
         * Empieza la plaza **con el caso de uso de verdad** ([StartExperimentSession]) y la deja cerrada
         * con su resultado, que es lo que el informe lee.
         *
         * Antes esto escribía la fila a mano, porque la pieza que la escribe no existía; ahora existe, y
         * un arnés que siguiera simulándola probaría su propia imitación. Lo que se hace a mano es solo
         * **cerrarla con su comprensión**, que es lo que haría el lector leyendo.
         */
        suspend fun read(
            ready: ExperimentPlan.Ready,
            comprehension: Double? = null,
        ): String {
            sessionsRead++
            val id = start(ready).shouldBeInstanceOf<StartExperimentSession.Started.Ready>().sessionId
            val session = requireNotNull(training.sessions.get(id))
            training.sessions.update(
                session.copy(
                    endedAt = training.clock.instant(),
                    mode = ready.arm,
                    textId = ready.text.text.id,
                    segmentId = ready.text.segment.id,
                    textGenre = ready.text.text.genre,
                    achievedWpm = (ready.reading.targetWpm ?: 0).toDouble(),
                    comprehension = comprehension,
                    comprehensionCorrected = comprehension,
                    completed = comprehension != null,
                    excludedFromAnalysis = comprehension == null,
                ),
            )
            return id
        }

        /** Solo empezarla, sin cerrarla: es lo que hace «Empezar la siguiente sesión» en la pantalla. */
        suspend fun start(ready: ExperimentPlan.Ready): StartExperimentSession.Started = StartExperimentSession(
            training.sessions,
            experiments,
            claim,
            training.clock,
            CountingIds("xs$sessionsRead-"),
        )(ready, training.device)
    }

    "sin experimento en curso no hay nada que planificar" {
        runTest {
            val h = Harness()
            h.corpus()

            h.plan().shouldBeNull()
            withClue("y con uno ya cerrado, tampoco: lo que queda de él es su informe") {
                h.preregister(run = runOf(endedAt = Instant.ofEpochMilli(9_000)))
                h.plan().shouldBeNull()
            }
        }
    }

    "la plaza que toca es la primera sin cumplir, y su brazo es el modo en que se lee" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()

            val first = h.ready()
            withClue("la 0 del reparto, con su brazo y su trozo: aquí no se elige nada") {
                first.slot.sessionIndex shouldBe 0
                first.arm shouldBe ReadingMode.CHUNKED
                first.text.segment.id shouldBe "ak0"
                first.reading.mode shouldBe ReadingMode.CHUNKED
                first.reading.kind shouldBe BlockKind.CHUNKED
            }

            val session = h.read(first)
            val second = h.ready()
            withClue("cumplida la 0, toca la 1, que es del otro brazo: el contrapeso ya estaba escrito") {
                second.slot.sessionIndex shouldBe 1
                second.arm shouldBe ReadingMode.RSVP
                second.text.segment.id shouldBe "bk0"
            }
            withClue("leer la plaza 0 marcó su texto, y eso no impide volver a planificar: el trozo era suyo") {
                h.experiments.slot("slot-0").sessionId shouldBe session
            }
        }
    }

    "el brazo que agrupa lee con las palabras por fijación de la fila y al WPM de la fila" {
        runTest {
            // Ajustes con dos palabras por fijación y el ORP encendido, y un bucket del modo 4 apuntando a
            // 700: si el plan mirara cualquiera de los dos, la condición del experimento cambiaría sola.
            val h = Harness(prefs = UserPreferences().copy(wordsPerFixation = 2, orpEnabled = true))
            h.corpus()
            h.training.bucketWith(ReadingMode.CHUNKED, TextGenre.NARRATIVA_SENCILLA, target = 700, probeWpm = null)
            h.preregister()

            val reading = h.ready().reading
            withClue("las de la fila, que son la condición de D") {
                reading.config.wordsPerFixation shouldBe chunkWords
            }
            withClue("el WPM congelado al preregistrar, nunca el objetivo vigente del bucket") {
                reading.targetWpm shouldBe targetWpm
                reading.wpmFromAdaptive.shouldBeFalse()
            }
            withClue("y el ORP apagado: con él, D compararía agrupar y anclar a la vez") {
                reading.config.orpEnabled.shouldBeFalse()
            }
            withClue("el papel es corriente: un experimento no sondea, que leería por encima del techo") {
                reading.role shouldBe SessionRole.STANDARD
            }
        }
    }

    "el brazo palabra a palabra es una palabra por presentación y sin ORP" {
        runTest {
            val h = Harness(prefs = UserPreferences().copy(wordsPerFixation = 4, orpEnabled = true))
            h.corpus()
            h.preregister()
            h.read(h.ready())

            val reading = h.ready().reading
            reading.mode shouldBe ReadingMode.RSVP
            reading.config.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
            reading.config.orpEnabled.shouldBeFalse()
            reading.targetWpm shouldBe targetWpm
        }
    }

    "el brazo del modo 1 lee una página normal y sin ritmo impuesto: es la condición de control" {
        runTest {
            val h = Harness()
            h.corpus(listOf("a", "b"))
            // B compara el modo 2 con el modo 1: la plaza 0 es la del modo 2 y la 1 la de la página
            h.preregister(
                run = runOf(template = ExperimentId.B_RSVP_VS_CONVENTIONAL, words = null),
                slots = listOf(slotOf(0, ReadingMode.CONVENTIONAL, "a"), slotOf(1, ReadingMode.RSVP, "b")),
            )

            val reading = h.ready().reading
            reading.mode shouldBe ReadingMode.CONVENTIONAL
            reading.kind shouldBe BlockKind.REAL_TEXT
            reading.config.columnCount shouldBe ConventionalColumns.ONE
            reading.config.pacerEnabled.shouldBeFalse()
            withClue("el ritmo lo pone quien lee: el «mismo WPM objetivo» de docs/08 §3 no se le impone") {
                reading.targetWpm.shouldBeNull()
            }
        }
    }

    "la sesión son dos pasos, la lectura y sus preguntas inmediatas, y ninguno cuenta para el nivel" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()

            val ready = h.ready()
            ready.steps.size shouldBe 2
            ready.steps.none { it.forLevel }.shouldBeTrue()
            withClue("las preguntas son de una medida comparable, en la ventana inmediata y sobre su lectura") {
                ready.questions.kind shouldBe BlockKind.TEST
                ready.questions.aboutStepIndex shouldBe ready.reading.index
                ready.questions.delayBucket shouldBe DelayBucket.IMMEDIATE
                ready.questions.questionCount shouldBe EXPERIMENT_QUESTIONS
            }
            withClue("el paso que no lee congela la configuración de su lectura, que es la que describe algo") {
                ready.questions.config shouldBe ready.reading.config
            }
            withClue("y ninguno es un calentamiento: un calentamiento entrena, y esto mide") {
                ready.steps.none { it.kind == BlockKind.WARMUP }.shouldBeTrue()
            }
        }
    }

    "sin variante curada de calidad A sin usar no hay plan, y la plaza no se gasta" {
        runTest {
            // el caso de hoy si A5 se quedara a medias: el trozo existe y su variante no está firmada
            val h = Harness(signed = emptyList())
            h.corpus()
            h.preregister()

            val missing = h.plan().shouldBeInstanceOf<ExperimentPlan.Missing>()
            missing.problem shouldBe ExperimentSlotProblem.NO_UNUSED_CURATED_VARIANT
            missing.slot.sessionIndex shouldBe 0
            withClue("decirlo no gasta la plaza: sigue sin sesión y su trozo sigue reservado") {
                h.experiments.slot("slot-0").sessionId.shouldBeNull()
                h.experiments.reservedSegmentIds() shouldBe listOf("ak0", "bk0", "ck0", "dk0")
            }
        }
    }

    "una plaza que no se puede leer se dice con su motivo en vez de saltarse" {
        runTest {
            val only = listOf(slotOf(0, ReadingMode.CHUNKED, "a"))

            withClue("el texto de la plaza ya no está en la biblioteca") {
                val h = Harness()
                h.preregister(slots = only)
                h.plan().shouldBeInstanceOf<ExperimentPlan.Missing>().problem shouldBe
                    ExperimentSlotProblem.TEXT_GONE
            }
            withClue("un brazo que esta versión no conoce: una fila que vuelve de un volcado de otra") {
                val h = Harness()
                h.corpus()
                h.preregister(slots = listOf(only.single().copy(arm = "MODO_NUEVO")))
                h.plan().shouldBeInstanceOf<ExperimentPlan.Missing>().problem shouldBe
                    ExperimentSlotProblem.UNKNOWN_ARM
            }
            withClue("el modo 4 con una palabra por fijación en la fila: así no hay grupos que comparar") {
                val h = Harness()
                h.corpus()
                h.preregister(run = runOf(words = 1), slots = only)
                h.plan().shouldBeInstanceOf<ExperimentPlan.Missing>().problem shouldBe
                    ExperimentSlotProblem.NO_CHUNK_SIZE
            }
        }
    }

    "con todas las plazas cumplidas lo que queda es cerrar el experimento" {
        runTest {
            val h = Harness()
            h.corpus(listOf("a"))
            h.preregister(slots = listOf(slotOf(0, ReadingMode.CHUNKED, "a")))
            h.read(h.ready())

            h.plan().shouldBeInstanceOf<ExperimentPlan.AllSlotsRead>().run.id shouldBe runId
        }
    }

    "la plaza se ata al empezar, y una segunda llamada no la reasigna" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()
            val ready = h.ready()
            val first = h.read(ready)

            val other = "otra"
            h.training.sessions.create(
                TestRecords.session(other, "a", "ak0", 2_000, completed = true).copy(
                    plannedBy = SessionOrigin.EXPERIMENT,
                    experimentRunId = runId,
                    experimentArm = ready.arm.name,
                ),
            )
            withClue("lo que se leyó, se leyó: la segunda sesión no cuenta en esa plaza y se le dice") {
                h.claim(ready.slot, other) shouldBe ExperimentWriteOutcome.ALREADY_DONE
                h.experiments.slot(ready.slot.id).sessionId shouldBe first
            }
        }
    }

    "una sesión que no es de esa plaza no se le ata: mediría una condición en la casilla de la otra" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()
            val ready = h.ready()
            h.training.sessions.create(TestRecords.session("libre", "a", "ak0", 2_000, completed = true))

            withClue("una sesión libre") { shouldThrow<IllegalArgumentException> { h.claim(ready.slot, "libre") } }
            h.training.sessions.create(
                TestRecords.session("otroBrazo", "a", "ak0", 3_000, completed = true).copy(
                    plannedBy = SessionOrigin.EXPERIMENT,
                    experimentRunId = runId,
                    experimentArm = ReadingMode.RSVP.name,
                ),
            )
            withClue("y una del otro brazo del mismo experimento") {
                shouldThrow<IllegalArgumentException> { h.claim(ready.slot, "otroBrazo") }
            }
            withClue("ninguna de las dos escribió: la plaza sigue libre") {
                h.experiments.slot(ready.slot.id).sessionId.shouldBeNull()
            }
        }
    }

    "si los ajustes cambiaron, se avisa: la lectura anterior ya no se presentaría igual" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()
            val first = h.read(h.ready())
            withClue("sin tocar nada, no hay nada que avisar") { h.ready().drift.shouldBeNull() }

            // la letra del lector, que es de lo que más cambia lo que se ve (docs/09 G93); el aviso salta
            // con cualquier ajuste congelado, porque lo que se compara es el snapshot entero
            h.training.settings.update { it.copy(fontSizeSp = it.fontSizeSp + 6f) }

            val drift = h.ready().drift.shouldNotBeNull()
            drift.previousSessionId shouldBe first
            withClue("se compara con la última plaza cumplida, y se dice con qué brazo se leyó") {
                drift.arm shouldBe ReadingMode.CHUNKED.name
            }
            withClue("es un aviso y no un bloqueo: la plaza que toca sigue teniendo plan") {
                h.ready().slot.sessionIndex shouldBe 1
            }
        }
    }

    // G588: la lectura anterior se guardó en la v11 —sin interlineado, justificado, guiones ni animación— y
    // los ajustes de hoy sí los congelan. Actualizar la app no es mover un ajuste.
    "una lectura anterior a la v12 no avisa por lo que no registró, y un ajuste movido después sí" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()
            val first = h.read(h.ready())
            val step = h.training.sessions.stepsOf(first).first { it.textId != null }
            h.training.sessions.updateStep(step.copy(config = TestRecords.recordedBeforeV12(step.config)))

            withClue("la fila de la v11 frente a los ajustes de hoy, sin tocar nada") {
                h.ready().drift.shouldBeNull()
            }
            h.training.settings.update { it.copy(fontSizeSp = it.fontSizeSp + 6f) }
            withClue("lo que las dos registraron se sigue comparando") {
                h.ready().drift.shouldNotBeNull().previousSessionId shouldBe first
            }
        }
    }

    "la misma condición: lo que un lado no registró no se compara, y lo que los dos registraron sí" {
        val today = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
        val beforeV12 = TestRecords.recordedBeforeV12(today)
        withClue("una fila de la v11 contra una de hoy, en los dos sentidos") {
            beforeV12.sameConditionAs(today).shouldBeTrue()
            today.sameConditionAs(beforeV12).shouldBeTrue()
        }
        val paged = PagedText.LINE_HEIGHT_EM.toFloat()
        withClue("contra la página de los modos 1 y 5, que pinta con otro interlineado, tampoco se sabe distinta") {
            beforeV12.sameConditionAs(today.copy(lineHeightEm = paged)).shouldBeTrue()
        }
        withClue("con los dos registrados, cada uno de los cinco campos cuenta") {
            today.sameConditionAs(today.copy(lineHeightEm = paged)).shouldBeFalse()
            today.sameConditionAs(today.copy(justified = true)).shouldBeFalse()
            today.sameConditionAs(today.copy(hyphenated = true)).shouldBeFalse()
            today.sameConditionAs(today.copy(pageTurnAnimated = true)).shouldBeFalse()
            today.sameConditionAs(today.copy(continuousScroll = true)).shouldBeFalse()
        }
        withClue("una fila de la v12 no registró el desplazamiento: no se sabe distinta de una que desplazó") {
            val beforeV13 = TestRecords.recordedBeforeV13(today)
            beforeV13.sameConditionAs(today).shouldBeTrue()
            beforeV13.sameConditionAs(today.copy(continuousScroll = true)).shouldBeTrue()
            today.copy(continuousScroll = true).sameConditionAs(beforeV13).shouldBeTrue()
            withClue("y lo que la v12 sí registró sigue contando") {
                beforeV13.sameConditionAs(today.copy(justified = true)).shouldBeFalse()
            }
        }
        withClue("y un campo de antes de la v12 sigue contando contra una fila de la v11") {
            beforeV12.sameConditionAs(today.copy(fontSizeSp = today.fontSizeSp + 6f)).shouldBeFalse()
        }
        withClue("la semilla de la alternancia del ORP se sortea por sesión: no es la condición") {
            today.copy(orpAbSeed = 1L).sameConditionAs(today.copy(orpAbSeed = 2L)).shouldBeTrue()
        }
    }

    "la alternancia de brazos no es un aviso: lo que se compara es la condición de aquel brazo" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()

            h.read(h.ready())
            withClue("la plaza 1 es del otro brazo, así que su condición es distinta por construcción") {
                val second = h.ready()
                second.arm shouldBe ReadingMode.RSVP
                second.reading.config.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
                second.drift.shouldBeNull()
            }
            h.read(h.ready())
            withClue("y con las dos leídas tampoco, que es el caso en que el contrapeso vuelve a empezar") {
                h.ready().drift.shouldBeNull()
            }
        }
    }

    "una sesión de experimento no mueve la curva ni cuenta para ningún nivel" {
        runTest {
            val h = Harness()
            h.corpus()
            h.training.bucketWith(ReadingMode.CHUNKED, TextGenre.NARRATIVA_SENCILLA, target = 700, probeWpm = null)
            h.preregister()
            val id = h.read(h.ready(), comprehension = 0.9)

            val session = h.training.sessions.get(id).shouldNotBeNull()
            withClue("aunque su lectura esté medida: mide una condición que el adaptativo no gobierna") {
                session.feedsCurve.shouldBeFalse()
            }
            val outcome = h.training.apply(id)
            withClue("no es del programa de niveles, así que ningún nivel la cuenta (docs/10 §118b)") {
                outcome.level.shouldBeNull()
            }
            val adjustment = outcome.adjustments.single().adjustment
            withClue("pasa por el controlador —su fatiga es de la persona— y no deja observación") {
                adjustment.reason shouldBe AdjustmentReason.NOT_MEASURED
                adjustment.targetAfter shouldBe adjustment.targetBefore
                adjustment.targetAfter shouldBe 700
            }
        }
    }

    "empezar una plaza escribe su sesión con el experimento y el brazo, y la ata en el acto" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()
            val ready = h.ready()

            val id = h.start(ready).shouldBeInstanceOf<StartExperimentSession.Started.Ready>().sessionId

            val session = h.training.sessions.get(id).shouldNotBeNull()
            withClue("la fila dice qué condición mide: sin las dos, la plaza no se puede atar") {
                session.plannedBy shouldBe SessionOrigin.EXPERIMENT
                session.experimentRunId shouldBe ready.run.id
                session.experimentArm shouldBe ready.arm.name
            }
            withClue("y no es una lectura de un texto ni una línea base: tiene dos pasos") {
                session.planKind shouldBe SessionPlanKind.EXPERIMENT
                h.training.sessions.stepsOf(id).size shouldBe 2
                session.levelId.shouldBeNull()
            }
            withClue("la plaza queda atada al empezar, no al cerrar") {
                h.experiments.slotsOf(runId).first { it.id == ready.slot.id }.sessionId shouldBe id
            }
        }
    }

    // El caso que impide una medida fantasma: si la plaza ya la cumplió otra sesión, esta lectura no
    // contaría en el experimento, y escribirla gastaría su texto curado para nada.
    "una plaza ya cumplida no se puede volver a empezar, y no se escribe ninguna sesión" {
        runTest {
            val h = Harness()
            h.corpus()
            h.preregister()
            val ready = h.ready()
            h.start(ready).shouldBeInstanceOf<StartExperimentSession.Started.Ready>()
            val antes = h.training.sessions.observeAll().first().size

            h.start(ready) shouldBe StartExperimentSession.Started.SlotTaken

            withClue("ni una fila más: la segunda llamada no escribe nada") {
                h.training.sessions.observeAll().first().size shouldBe antes
            }
        }
    }

    "el trozo que un experimento reserva no lo propone el plan de entrenamiento" {
        runTest {
            val h = Harness()
            h.corpus(listOf("a"))
            h.preregister(slots = listOf(slotOf(0, ReadingMode.CHUNKED, "a")))
            val program = PlanProgramSession(
                h.training.texts,
                h.training.sessions,
                h.training.profiles,
                experiments = h.experiments,
            )

            withClue("el único trozo que hay lo espera una plaza: entrenar con él lo gastaría") {
                program().shouldBeInstanceOf<ProgramPlan.NoText>()
            }
            withClue("sin el puerto no hay reserva que descontar, y el mismo trozo se propone") {
                PlanProgramSession(h.training.texts, h.training.sessions, h.training.profiles, experiments = null)()
                    .shouldBeInstanceOf<ProgramPlan.Ready>().segmentId shouldBe "ak0"
            }
            h.experiments.finish(runId, Instant.ofEpochMilli(9_000))
            withClue("y un experimento cerrado no reserva nada para siempre") {
                program().shouldBeInstanceOf<ProgramPlan.Ready>().segmentId shouldBe "ak0"
            }
        }
    }

    /**
     * La otra puerta, que la primera versión de la reserva dejaba abierta y encontró la revisión de la capa
     * B: en los niveles 1–5 los pasos de lectura que **no** son del nivel eligen **antes** que el plan del
     * nivel (`PlanTrainingSession.othersFirst`), así que descontar la reserva solo dentro de
     * `PlanProgramSession` no servía de nada y el par de la sesión completa podía gastar el trozo virgen que
     * una plaza espera. Con el corpus del MVP y sin un PDF importado, los curados son los únicos candidatos.
     */
    "el trozo que un experimento reserva no lo gasta tampoco la sesión completa" {
        runTest {
            val h = Harness()
            // Un texto de varios trozos, y no el corpus curado, por un motivo que conviene saber: con
            // textos curados de un trozo la completa **no puede** formar su par —son dos trozos seguidos
            // del mismo texto— y diría que le falta material por otra razón, así que el caso no probaría
            // nada. Lo que se prueba aquí es el mecanismo: que `pick` descuente la reserva.
            h.training.own("libro", chunks = 6)
            h.preregister(slots = listOf(slotOf(0, ReadingMode.CHUNKED, "libro", segment = "librok1")))
            val guarded = PlanTrainingSession(
                h.training.texts,
                h.training.sessions,
                h.training.settings,
                PlanProgramSession(
                    h.training.texts,
                    h.training.sessions,
                    h.training.profiles,
                    experiments = h.experiments,
                ),
                h.training.suggest,
                SpanishProfile(),
                h.training.seeds,
            )

            val reserved = guarded(SessionPlanKind.FULL).shouldBeInstanceOf<TrainingPlan.Ready>()
            withClue("ningún paso de la completa lee el trozo que la plaza espera") {
                reserved.steps.mapNotNull { it.reading?.segment?.id } shouldNotContain "librok1"
            }
            val unguarded = h.training.plan(SessionPlanKind.FULL).shouldBeInstanceOf<TrainingPlan.Ready>()
            withClue("sin el puerto la misma sesión sí lo gasta: es lo que la revisión encontró") {
                unguarded.steps.mapNotNull { it.reading?.segment?.id } shouldContain "librok1"
            }
        }
    }

    /**
     * El nivel 7 con sus cinco sesiones hechas, que es cuando lo único que le falta es la prueba de
     * transferencia (docs/07 §6). La pantalla y el cierre de una sesión tienen que decir **lo mismo**, así
     * que el arnés construye los dos con el mismo puerto.
     */
    class Seventh {
        val clock = MutableClock(Instant.ofEpochMilli(2_000_000))
        val profiles = FakeProfileRepository()
        val adaptive = FakeAdaptiveRepository(profiles)
        val sessions = FakeSessionRepository(adaptive, profiles)
        val levels = FakeLevelRepository(profiles = profiles)
        val transfers = FakeTransferRepository()
        val observe = ObserveLevelStatus(sessions, levels, profiles, transfers = transfers)
        val apply = ApplySessionOutcome(
            sessions, FakeQuestionRepository(), adaptive, FakeFatigueRepository(), levels, profiles,
            FakeSettingsRepository(), clock, CountingIds("u"), transfers = transfers,
        )
        private var n = 0

        /** Una sesión del programa del nivel 7, cerrada y medida por encima de su umbral. */
        suspend fun levelSession(): String {
            val id = "n${++n}"
            sessions.create(
                TestRecords.session(id, "t", null, n * 1_000L, completed = true).copy(
                    plannedBy = SessionOrigin.LEVEL_PROGRAM,
                    levelId = 7,
                    comprehension = 0.81,
                    comprehensionCorrected = 0.81,
                    excludedFromAnalysis = false,
                ),
            )
            return id
        }

        /** Una prueba de transferencia [probe] anotada sobre una sesión cerrada, medida en [raw]. */
        suspend fun transfer(
            probe: Int,
            raw: Double?,
        ) {
            val id = "tr$probe"
            sessions.create(
                TestRecords.session(id, "t", null, 900_000, completed = true).copy(
                    plannedBy = SessionOrigin.TRANSFER_TEST,
                    comprehension = raw,
                    comprehensionCorrected = raw,
                    excludedFromAnalysis = raw == null,
                ),
            )
            transfers.save(
                TransferTestRecord(
                    id = "tt$probe", sessionId = id, stepIndex = 0, probe = probe, textId = "t",
                    segmentId = "tk0", referenceSegmentId = null, difficultyDelta = null,
                    lengthRatio = null, matched = null,
                ),
            )
        }

        suspend fun verdict(): LevelVerdict = observe().first().shouldNotBeNull().levels[6].verdict
    }

    "el nivel 7 no se abre sin su prueba de transferencia, y una sin medir no cuenta" {
        runTest {
            val h = Seventh()
            repeat(5) { h.levelSession() }

            withClue("cinco sesiones cumplidas y lo que falta es la prueba") {
                h.verdict().qualifying shouldBe 5
                h.verdict().transferMissing.shouldBeTrue()
            }
            h.transfer(probe = 2, raw = null)
            withClue("una prueba 2 sin comprensión medida no la supera: no hay nada que comparar con el 0,80") {
                h.verdict().transferMissing.shouldBeTrue()
            }
            h.transfer(probe = 1, raw = 0.95)
            withClue("y la prueba 1 no es la que el nivel 7 pide, por bien que saliera") {
                h.verdict().transferMissing.shouldBeTrue()
                h.verdict().unlockNext.shouldBeFalse()
            }
        }
    }

    "con una prueba 2 medida por encima del 0,80 el nivel 7 se abre, y el cierre dice lo mismo" {
        runTest {
            val h = Seventh()
            h.profiles.update(h.profiles.local().copy(currentLevel = 7))
            repeat(4) { h.levelSession() }
            val last = h.levelSession()
            h.transfer(probe = 2, raw = TransferTests.LEVEL_SEVEN_MIN_COMPREHENSION_RAW)

            withClue("la pantalla") {
                h.verdict().transferMissing.shouldBeFalse()
                h.verdict().unlockNext.shouldBeTrue()
            }
            val level = h.apply(last).level.shouldNotBeNull()
            withClue("y el cierre, que es el que abre el 8 y sube el nivel vigente") {
                level.verdict.transferMissing.shouldBeFalse()
                level.unlockedLevelId shouldBe 8
                h.profiles.local().currentLevel shouldBe 8
            }
        }
    }
})
