package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * La ronda de pruebas de transferencia (docs/08 §4): con qué textos se hace, en qué modos se leen, cómo
 * se equipara cada una con la anterior de su número y qué dice el plan cuando no hay texto que valga, que
 * con el corpus de hoy —calidad B mientras A5 no lo firme— es el camino normal.
 */
class PlanTransferSessionTest : StringSpec({

    /** La dificultad de un trozo difícil (la prueba 4 pide > 0,7) y la de uno normal. */
    val hard = 0.80
    val normal = 0.50

    "hasta la décima sesión de entrenamiento no toca ninguna ronda: no hay plan" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            h.corpus("a")
            h.corpus("b")
            h.trained(9)

            h.plan().shouldBeNull()
        }
    }

    "con el corpus sin firmar no hay ronda, y se dice que a los textos que hay les falta la variante" {
        runTest {
            // el caso de hoy: doce textos de calidad B, así que `findUnused` no devuelve ninguna variante
            val h = TransferHarness()
            h.corpus("a")
            h.corpus("b")
            h.trained(10)

            val missing = h.plan().shouldBeInstanceOf<TransferPlan.Missing>()
            missing.round.probes.map { it.number } shouldContainExactly listOf(1, 2)
            withClue("los dos textos cumplen lo demás: lo que les falta es la firma, no el texto (A5)") {
                missing.missing.map { it.probe.number to it.unread } shouldContainExactly listOf(1 to 2, 2 to 2)
            }
        }
    }

    "la ronda de las 10: la 1 en RSVP y la 2 en el modo 1, cada una con sus preguntas" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            h.corpus("a")
            h.corpus("b")
            h.trained(10)

            val ready = h.ready()
            val rsvp = ready.tests.single { it.probe == TransferProbe.RSVP_NEW_TEXT }
            val page = ready.tests.single { it.probe == TransferProbe.CONVENTIONAL_TEXT }
            val reading = ready.steps[rsvp.readingStepIndex]
            val control = ready.steps[page.readingStepIndex]

            ready.steps.size shouldBe 4
            ready.missing.shouldBeEmpty()
            withClue("la 1 en RSVP palabra a palabra, al objetivo vigente y nunca como sondeo") {
                reading.kind shouldBe BlockKind.RSVP
                reading.mode shouldBe ReadingMode.RSVP
                reading.config.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
                reading.config.orpEnabled shouldBe false
                reading.targetWpm.shouldNotBeNull().shouldBeGreaterThan(0)
                reading.role shouldBe SessionRole.STANDARD
            }
            withClue("las 2, 3 y 4 en el modo 1: una página normal, una columna y sin marcapasos") {
                control.kind shouldBe BlockKind.REAL_TEXT
                control.mode shouldBe ReadingMode.CONVENTIONAL
                control.config.columnCount shouldBe ConventionalColumns.ONE
                control.config.pacerEnabled shouldBe false
                withClue("el ritmo lo pone quien lee, que es lo que se mide") { control.targetWpm.shouldBeNull() }
            }
            withClue("cada prueba lleva sus preguntas detrás, inmediatas y de una medida comparable") {
                ready.tests.forEach { test ->
                    val questions = ready.steps[test.questionsStepIndex]
                    questions.kind shouldBe BlockKind.TEST
                    questions.aboutStepIndex shouldBe test.readingStepIndex
                    questions.delayBucket shouldBe DelayBucket.IMMEDIATE
                    questions.questionCount shouldBe TRANSFER_QUESTIONS
                }
            }
        }
    }

    "una ronda no lleva calentamiento, ni paso del nivel, ni ventana de retención" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            h.corpus("a")
            h.corpus("b")
            h.trained(10)

            val ready = h.ready()
            withClue("un calentamiento entrena, y esto mide") {
                ready.steps.none { it.kind == BlockKind.WARMUP } shouldBe true
            }
            withClue("la transferencia no cuenta para ningún nivel (docs/10 §118b)") {
                ready.steps.none { it.forLevel } shouldBe true
            }
            withClue("las dos variantes se gastan en la inmediata: la de 10 min no tendría qué preguntar") {
                ready.steps.none { it.delayBucket == DelayBucket.MIN_10 } shouldBe true
            }
        }
    }

    "cada prueba pide su texto: la 3 el reservado, la 4 uno difícil, las 1 y 2 uno sin reserva" {
        runTest {
            val h = TransferHarness(signed = listOf("libre1", "libre2", "genero", "dificil", "reservado"))
            h.corpus("libre1")
            h.corpus("libre2")
            val genre = h.corpus("genero", reservedFor = CorpusReservation.TRANSFER.name)
            val difficult = h.corpus("dificil", difficulty = hard)
            h.corpus("reservado", reservedFor = CorpusReservation.BASELINE.name)
            h.trained(20)

            val ready = h.ready()
            val byProbe = ready.tests.associate { it.probe to it.text.segment.id }

            ready.missing.shouldBeEmpty()
            byProbe[TransferProbe.UNTRAINED_GENRE] shouldBe genre.segment.id
            byProbe[TransferProbe.HARD_TEXT] shouldBe difficult.segment.id
            withClue("el reservado de la línea base no se gasta nunca aquí (docs/06 §2.2)") {
                ready.tests.none { it.text.text.id == "reservado" } shouldBe true
            }
            withClue("dos pruebas de la misma ronda no leen el mismo trozo") {
                ready.tests.map { it.text.segment.id }.distinct().size shouldBe ready.tests.size
            }
        }
    }

    "la ronda es parcial: la prueba sin texto no impide las otras y se dice qué le falta" {
        runTest {
            // el corpus del MVP no trae ningún texto reservado para la transferencia (el jurídico está fuera)
            val h = TransferHarness(signed = listOf("a", "b", "c"))
            h.corpus("a")
            h.corpus("b")
            h.corpus("c", difficulty = hard)
            h.trained(20)

            val ready = h.ready()
            ready.tests.map { it.probe.number }.sorted() shouldContainExactly listOf(1, 2, 4)
            withClue("sin texto reservado para ella, la 3 no se hace, y no hay ninguno que cumpla") {
                ready.missing.map { it.probe.number to it.unread } shouldContainExactly listOf(3 to 0)
            }
        }
    }

    "el orden de las pruebas se sortea con semilla: reproducible y no siempre el mismo" {
        runTest {
            suspend fun orders(): List<List<Int>> {
                val h = TransferHarness(signed = listOf("a", "b", "c", "d"))
                h.corpus("a")
                h.corpus("b")
                h.corpus("c", difficulty = hard)
                h.corpus("d", reservedFor = CorpusReservation.TRANSFER.name)
                h.trained(20)
                return List(SEEDS_TRIED) { h.ready().tests.map { test -> test.probe.number } }
            }

            val first = orders()
            withClue("la misma semilla da el mismo orden: el plan es reproducible") { orders() shouldBe first }
            withClue("y el sorteo sortea de verdad: con otras semillas sale otro orden") {
                first.distinct().size shouldBeGreaterThan 1
            }
            withClue("cada ronda lee las cuatro pruebas, en algún orden") {
                first.forEach { it.sorted() shouldContainExactly listOf(1, 2, 3, 4) }
            }
        }
    }

    "la primera prueba de un número no tiene contra qué equipararse, y lo dice con nulos" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            h.corpus("a")
            h.corpus("b")
            h.trained(10)

            val match = h.ready().tests.first().match
            match.referenceSegmentId.shouldBeNull()
            match.difficultyDelta.shouldBeNull()
            match.lengthRatio.shouldBeNull()
            withClue("null no es un false: no es que no cumpliera, es que no había con qué comparar") {
                match.matched.shouldBeNull()
            }
        }
    }

    "dentro de tolerancia se elige el equiparado y la fila lo dice" {
        runTest {
            // «aaa» es para la prueba 1, que elige antes que la 2 y sin referencia se queda con el primero
            val h = TransferHarness(signed = listOf("aaa", "cerca", "lejos"))
            val reference = h.corpus("vieja", words = 700, difficulty = normal)
            h.corpus("aaa")
            h.corpus("cerca", words = 720, difficulty = normal + 0.02)
            h.corpus("lejos", words = 1_000, difficulty = hard)
            h.previous(reference, TransferProbe.CONVENTIONAL_TEXT)
            h.trained(10)

            val test = h.ready().tests.single { it.probe == TransferProbe.CONVENTIONAL_TEXT }

            test.text.text.id shouldBe "cerca"
            test.match.referenceSegmentId shouldBe reference.segment.id
            test.match.difficultyDelta.shouldNotBeNull() shouldBe (0.02 plusOrMinus TOLERANCE)
            test.match.lengthRatio.shouldNotBeNull() shouldBe (720.0 / 700.0 plusOrMinus TOLERANCE)
            test.match.matched shouldBe true
        }
    }

    "si ninguno cumple las tolerancias se usa el más cercano y la fila dice que no cumplió" {
        runTest {
            val h = TransferHarness(signed = listOf("aaa", "menos", "mas"))
            val reference = h.corpus("vieja", words = 700, difficulty = normal)
            h.corpus("aaa")
            h.corpus("menos", words = 700, difficulty = normal + 0.10)
            h.corpus("mas", words = 700, difficulty = normal + 0.20)
            h.previous(reference, TransferProbe.CONVENTIONAL_TEXT)
            h.trained(10)

            val test = h.ready().tests.single { it.probe == TransferProbe.CONVENTIONAL_TEXT }

            withClue("el más cercano de los dos que incumplen") { test.text.text.id shouldBe "menos" }
            withClue("un false no invalida la prueba: dice que la comparación con la anterior es más débil") {
                test.match.matched shouldBe false
            }
        }
    }

    "los bordes de las tolerancias están dentro: ±10 % de palabras y ±0,05 de dificultad (docs/08 §4.2)" {
        // en coma flotante 550/500 y 0,65 − 0,60 quedan a 1,0000000000000009 tolerancias y salían fuera,
        // mientras 450 entraba: el borde se decide en decimal exacto
        fun segment(
            id: String,
            words: Int = 500,
            difficulty: Double = 0.60,
        ) = TestRecords.segment(id, "t", SegmentKind.CHUNK, 0, 0, 100)
            .copy(wordCount = words, difficultyScore = difficulty)

        val reference = segment("ref")

        fun matched(candidate: TextSegmentRecord) = TransferMatch.of(candidate, reference).matched

        withClue("550 frente a 500, el +10 % justo") { matched(segment("a", words = 550)) shouldBe true }
        withClue("450 frente a 500, el −10 % justo") { matched(segment("b", words = 450)) shouldBe true }
        withClue("551 ya no") { matched(segment("c", words = 551)) shouldBe false }
        withClue("449 tampoco") { matched(segment("d", words = 449)) shouldBe false }
        withClue("0,65 frente a 0,60, el +0,05 justo") { matched(segment("e", difficulty = 0.65)) shouldBe true }
        withClue("0,55 frente a 0,60, el −0,05 justo") { matched(segment("f", difficulty = 0.55)) shouldBe true }
        withClue("0,66 ya no") { matched(segment("g", difficulty = 0.66)) shouldBe false }
        withClue("una referencia sin palabras no se cumple nunca") {
            TransferMatch.of(segment("h", words = 0), segment("ref0", words = 0)).matched shouldBe false
        }
    }

    "entre uno justo en el borde y otro apenas fuera gana el que cumple, aunque la distancia los empate" {
        runTest {
            // 0,65 y 0,5499999999999999 quedan los dos a 1,0000000000000009 tolerancias de 0,60 en coma
            // flotante; solo el primero cumple ±0,05. Ordenando solo por la distancia ganaba «ab», que va
            // antes por identificador, y la fila decía que no cumplía habiendo uno que sí (docs/08 §4.2)
            val h = TransferHarness(signed = listOf("aaa", "ab", "borde"))
            val reference = h.corpus("vieja", words = 700, difficulty = 0.60)
            h.corpus("aaa")
            h.corpus("ab", words = 700, difficulty = 0.5499999999999999)
            h.corpus("borde", words = 700, difficulty = 0.65)
            h.previous(reference, TransferProbe.CONVENTIONAL_TEXT)
            h.trained(10)

            val test = h.ready().tests.single { it.probe == TransferProbe.CONVENTIONAL_TEXT }

            test.text.text.id shouldBe "borde"
            test.match.matched shouldBe true
        }
    }

    "en el borde exacto de palabras también se elige el que cumple frente al que se pasa por una" {
        runTest {
            val h = TransferHarness(signed = listOf("aaa", "borde", "fuera"))
            val reference = h.corpus("vieja", words = 500, difficulty = normal)
            h.corpus("aaa")
            h.corpus("borde", words = 550, difficulty = normal)
            h.corpus("fuera", words = 551, difficulty = normal)
            h.previous(reference, TransferProbe.CONVENTIONAL_TEXT)
            h.trained(10)

            val test = h.ready().tests.single { it.probe == TransferProbe.CONVENTIONAL_TEXT }

            test.text.text.id shouldBe "borde"
            withClue("550 frente a 500 cumple el ±10 %: la fila no puede decir que se usó el más cercano") {
                test.match.matched shouldBe true
            }
        }
    }

    "la hora del día de la ronda anterior se dice, y no bloquea nada" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            val reference = h.corpus("vieja")
            h.corpus("a")
            h.corpus("b")
            h.previous(reference, TransferProbe.CONVENTIONAL_TEXT, atMillis = 500)
            h.trained(10)

            val ready = h.ready()

            ready.sameTimeOfDayAs shouldBe Instant.ofEpochMilli(500)
            withClue("es una sugerencia: la ronda se puede hacer igual") { ready.tests.isNotEmpty() shouldBe true }
            TRANSFER_TIME_OF_DAY_TOLERANCE shouldBe Duration.ofHours(3)
        }
    }

    "la prueba 1 lee al objetivo vigente del bucket y no al del sondeo que el adaptativo anuncie" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            h.corpus("a")
            h.corpus("b")
            h.trained(10)
            h.training.bucketWith(ReadingMode.RSVP, TextGenre.DIVULGACION, target = 400, probeWpm = 500)

            val ready = h.ready()
            val rsvp = ready.steps[ready.tests.single { it.probe == TransferProbe.RSVP_NEW_TEXT }.readingStepIndex]

            withClue("un sondeo lee al 115 % del techo: mediría el sondeo y no la transferencia") {
                rsvp.targetWpm shouldBe 400
            }
            rsvp.role shouldBe SessionRole.STANDARD
        }
    }

    "un texto ya leído no vuelve a una prueba: una prueba mide sobre texto nuevo" {
        runTest {
            val h = TransferHarness(signed = listOf("a", "b"))
            val read = h.corpus("a")
            h.corpus("b")
            h.previous(read, TransferProbe.RSVP_NEW_TEXT)
            h.trained(10)

            val ready = h.ready()

            ready.tests.map { it.text.text.id } shouldContainExactly listOf("b")
            withClue("a la otra prueba ya no le queda texto, y se dice") {
                ready.missing.map { it.probe.number to it.unread } shouldContainExactly listOf(2 to 0)
            }
        }
    }

    /**
     * La tercera puerta que come del mismo fondo, y que la revisión de la capa B encontró abierta: una
     * ronda de transferencia pide texto curado de calidad A y sin leer, que es **exactamente** lo que un
     * experimento reparte entre sus plazas, y las dos cosas pueden coexistir —un experimento no mueve el
     * recuento de sesiones de entrenamiento que dispara la ronda—.
     *
     * Manda el experimento: su reparto está preregistrado y cambiarlo a mitad rompe el contrapeso, mientras
     * que una ronda sin texto **se dice y se espera** sin invalidar nada (docs/08 §4.2).
     */
    "un trozo que un experimento tiene reservado no lo gasta la ronda" {
        runTest {
            val reserving = FakeReservingExperiments()
            val h = TransferHarness(signed = listOf("div-001"), experiments = reserving)
            val only = h.corpus("div-001")
            h.trained(TRANSFER_EVERY_MAIN)

            withClue("sin reserva la ronda lo usa: es el único texto que hay") {
                h.ready().steps.any { it.reading?.segment?.id == only.segment.id }.shouldBeTrue()
            }
            reserving.reserve(only.segment.id)
            withClue("reservado, la ronda dice que le falta texto en vez de gastar la plaza") {
                h.plan().shouldBeInstanceOf<TransferPlan.Missing>()
            }
        }
    }

    "empezar la ronda escribe su sesión y una fila por prueba, con lo que cada una se equiparó" {
        runTest {
            val h = TransferHarness(signed = listOf("div-001", "div-002"))
            val primero = h.corpus("div-001", words = 700, difficulty = 0.50)
            h.corpus("div-002", words = 700, difficulty = 0.50)
            h.previous(primero, TransferProbe.CONVENTIONAL_TEXT)
            h.trained(TRANSFER_EVERY_MAIN)
            val plan = h.ready()

            val id = h.start(plan)

            val session = h.training.sessions.get(id).shouldNotBeNull()
            withClue("la sesión es de transferencia y sin nivel: no cuenta para ninguno (docs/10 §118b)") {
                session.plannedBy shouldBe SessionOrigin.TRANSFER_TEST
                session.planKind shouldBe SessionPlanKind.TRANSFER
                session.levelId.shouldBeNull()
            }
            // las de esta ronda: la prueba anterior del arnés dejó la suya, y sigue ahí
            val filas = h.transfers.all().filter { it.sessionId == id }
            withClue("una fila por prueba de la ronda, ni una más") {
                filas.size shouldBe plan.tests.size
            }
            filas.forEach { fila ->
                val prueba = plan.tests.first { it.probe.number == fila.probe }
                withClue("la fila nombra el paso que la mide: sin él no podría decir cómo salió") {
                    fila.stepIndex shouldBe prueba.readingStepIndex
                    fila.sessionId shouldBe id
                }
                withClue("y lo que se equiparó, que es lo que no está en ninguna otra tabla") {
                    fila.segmentId shouldBe prueba.text.segment.id
                    fila.referenceSegmentId shouldBe prueba.match.referenceSegmentId
                    fila.matched shouldBe prueba.match.matched
                }
            }
        }
    }

    // Se escriben al empezar y no al terminar: una ronda abandonada a mitad es una prueba que se intentó
    // y no se midió, y eso es la verdad. Sin fila sería una prueba que nunca existió, y la siguiente de
    // ese número se equipararía contra la anterior sin saber que hubo un intento en medio.
    "las filas están antes de leer nada, y sin comprensión ni WPM: eso es de su paso" {
        runTest {
            val h = TransferHarness(signed = listOf("div-001"))
            h.corpus("div-001")
            h.trained(TRANSFER_EVERY_MAIN)

            h.start(h.ready())

            val fila = h.transfers.all().first()
            withClue("la tabla dice qué prueba fue y contra qué se comparó, no cómo salió") {
                h.training.sessions.get(fila.sessionId).shouldNotBeNull().comprehension.shouldBeNull()
            }
        }
    }
})

/** Cuántas semillas se prueban para ver que el sorteo no da siempre el mismo orden. */
private const val SEEDS_TRIED = 8

/** Los decimales de una dificultad y de un cociente de palabras, con holgura de coma flotante. */
private const val TOLERANCE = 1e-9

/**
 * El arnés de una ronda: la biblioteca, las sesiones y los ajustes de [TrainingHarness]; las pruebas ya
 * hechas, en memoria; y el plan.
 *
 * [signed] son los textos cuyo trozo tiene una variante curada de **calidad A sin usar**, que es lo único
 * que una medida admite (docs/06 §1, CLAUDE.md regla 8). Vacío es el corpus de hoy —los doce del MVP
 * viajan como calidad B hasta que A5 los firme—, donde el plan dice que falta.
 */
private class TransferHarness(
    signed: List<String> = emptyList(),
    /** Los experimentos, para el caso en que una plaza reserve el texto que la ronda necesitaba. */
    val experiments: FakeReservingExperiments? = null,
) {
    private val curated = ScriptedCurated(
        unusedBySegment = signed.associate { id ->
            val segment = "$id$SEGMENT_SUFFIX"
            segment to listOf(
                StepPlans.questionSet(
                    segmentHash = segment,
                    scoring = CorpusSchema.SCORING_QUESTIONS_PER_SET,
                    generatorId = GeneratorIds.CURATED,
                    variant = "A",
                ),
            )
        },
    )
    val training = TrainingHarness(curated = curated)
    val transfers = FakeTransferRepository()
    private val planner = PlanTransferSession(
        training.texts, training.sessions, training.settings, transfers, curated, training.suggest,
        SpanishProfile(), training.seeds, experiments,
    )

    /** Un texto del corpus curado de un solo trozo, con las palabras y la dificultad de ese trozo. */
    fun corpus(
        id: String,
        genre: TextGenre = TextGenre.DIVULGACION,
        words: Int = 700,
        difficulty: Double = 0.5,
        reservedFor: String = ImportProvenance.NO_RESERVATION,
    ): PlannedText {
        val record = TestRecords.text(id, genre = genre, curated = true)
            .copy(source = TextSource.CURATED, wordCount = words, reservedFor = reservedFor)
        val only = TestRecords.segment("$id$SEGMENT_SUFFIX", id, SegmentKind.CHUNK, 0, 0, CONTENT_CHARS)
            .copy(wordCount = words, difficultyScore = difficulty)
        training.texts.put(record, "x".repeat(CONTENT_CHARS), listOf(only))
        return PlannedText(record, only, chunkPosition = null)
    }

    /**
     * [n] sesiones de entrenamiento cerradas, que es el eje del calendario (docs/08 §4.3). Leen un texto
     * que no está en la biblioteca: lo que cuenta aquí es cuántas hay, no qué leyeron.
     */
    suspend fun trained(n: Int) {
        repeat(n) { i ->
            training.sessions.create(TestRecords.session("e$i", "entreno", null, TRAINED_AT + i, completed = true))
        }
    }

    /**
     * Una prueba [probe] ya hecha sobre [text], que así queda **leído** y deja de ser texto nuevo. Su
     * sesión es de transferencia, así que no cuenta como entrenamiento y no mueve el calendario.
     */
    suspend fun previous(
        text: PlannedText,
        probe: TransferProbe,
        atMillis: Long = 500,
    ) {
        val id = "prev${probe.number}"
        training.sessions.create(
            TestRecords.session(id, text.text.id, text.segment.id, atMillis, completed = true)
                .copy(plannedBy = SessionOrigin.TRANSFER_TEST),
        )
        transfers.save(
            TransferTestRecord(
                id = "tt${probe.number}", sessionId = id, stepIndex = 0, probe = probe.number,
                textId = text.text.id, segmentId = text.segment.id, referenceSegmentId = null,
                difficultyDelta = null, lengthRatio = null, matched = null,
            ),
        )
    }

    suspend fun ready(): TransferPlan.Ready = plan().shouldBeInstanceOf<TransferPlan.Ready>()

    suspend fun plan(): TransferPlan? = planner()

    /** Empieza la ronda con el caso de uso de verdad: es lo que hace «Empezar» en la pantalla. */
    suspend fun start(plan: TransferPlan.Ready): String =
        StartTransferRound(training.sessions, transfers, training.clock, CountingIds("tr"))(plan, training.device)

    private companion object {
        /** El trozo único de un texto del corpus, como lo nombra `TrainingHarness.single`. */
        const val SEGMENT_SUFFIX = "k0"
        const val CONTENT_CHARS = 600
        const val TRAINED_AT = 1_000L
    }
}

/** Un [ExperimentRepository] que solo sabe decir qué trozos están reservados, que es lo único que se le pide. */
private class FakeReservingExperiments : ExperimentRepository {
    private val reserved = mutableListOf<String>()

    fun reserve(segmentId: String) {
        reserved += segmentId
    }

    override suspend fun reservedSegmentIds(): List<String> = reserved.toList()

    override suspend fun preregister(
        run: ExperimentRunRecord,
        slots: List<ExperimentSlotRecord>,
    ): Boolean = error("la ronda no preregistra")

    override suspend fun run(id: String): ExperimentRunRecord? = null

    override suspend fun runInProgress(): ExperimentRunRecord? = null

    override fun observeRuns(): Flow<List<ExperimentRunRecord>> = flowOf(emptyList())

    override suspend fun slotsOf(runId: String): List<ExperimentSlotRecord> = emptyList()

    override suspend fun nextSlot(runId: String): ExperimentSlotRecord? = null

    override suspend fun linkSession(
        slotId: String,
        sessionId: String,
    ): ExperimentWriteOutcome = error("la ronda no cumple plazas")

    override suspend fun finish(
        runId: String,
        endedAt: Instant,
    ): ExperimentWriteOutcome = error("la ronda no cierra experimentos")

    override suspend fun setConclusion(
        runId: String,
        text: String,
    ): ExperimentWriteOutcome = error("la ronda no escribe conclusiones")
}
