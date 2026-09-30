package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TransferTestRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

/**
 * El calendario de las pruebas de transferencia (docs/08 §4.1, docs/10 §133d) y la regla del nivel 7
 * (docs/07 §6): cuándo toca cada prueba, qué cuenta como sesión de entrenamiento —una tanda de lectura de
 * corrido cuenta una, tenga los trozos que tenga—, que una ronda no se repite, y qué es —y qué no es—
 * superar la prueba que el nivel 7 exige.
 */
class TransferScheduleTest : StringSpec({

    /** Una sesión de [origin] que empezó en [atMillis]; cerrada salvo que se diga, y sin tanda salvo que se diga. */
    fun session(
        id: String,
        origin: SessionOrigin = SessionOrigin.FREE,
        atMillis: Long = 1_000,
        open: Boolean = false,
        sitting: String? = null,
    ): SessionRecord = TestRecords.session(id, "entreno", null, atMillis, completed = !open, open = open)
        .copy(plannedBy = origin, sittingId = sitting)

    /**
     * Una tanda de lectura de corrido de [chunks] trozos, como la escribe el lector (fase 9): una sesión
     * `FREE` cerrada por trozo, todas con el mismo `sittingId` [id], la primera en [fromMillis] y cada una un
     * segundo después de la anterior.
     */
    fun sitting(
        id: String,
        chunks: Int,
        fromMillis: Long = 1_000,
    ): List<SessionRecord> = List(chunks) { i -> session("$id-$i", atMillis = fromMillis + i * 1_000L, sitting = id) }

    /** Una fila de prueba de transferencia, sin equiparación: aquí no se mira. */
    fun probeRow(
        id: String,
        sessionId: String,
        probe: Int,
        stepIndex: Int = 0,
    ): TransferTestRecord = TransferTestRecord(
        id = id, sessionId = sessionId, stepIndex = stepIndex, probe = probe, textId = "c", segmentId = "c0",
        referenceSegmentId = null, difficultyDelta = null, lengthRatio = null, matched = null,
    )

    fun done(
        probe: TransferProbe,
        before: Int,
    ) = DoneTransferTest(probe, before)

    /** Los números de las pruebas de la ronda pendiente, o vacío si no toca ninguna. */
    fun numbersDue(
        trainingSessions: Int,
        done: List<DoneTransferTest>,
    ): List<Int> = TransferSchedule.due(trainingSessions, done)?.probes?.map { it.number }.orEmpty()

    // --- el calendario (docs/08 §4.1) ---

    "las cuatro pruebas tienen los periodos de docs/08 §4.1: 1 y 2 cada 10, 3 y 4 cada 20" {
        TransferProbe.entries.map { it.number to it.everySessions } shouldContainExactly listOf(
            1 to TRANSFER_EVERY_MAIN,
            2 to TRANSFER_EVERY_MAIN,
            3 to TRANSFER_EVERY_BROAD,
            4 to TRANSFER_EVERY_BROAD,
        )
    }

    "antes de la décima sesión de entrenamiento no toca ninguna prueba" {
        (0..9).assertEach { sessions -> numbersDue(sessions, emptyList()).shouldBeEmpty() }
    }

    "a las 10 tocan la 1 y la 2; a las 20, las cuatro" {
        numbersDue(10, emptyList()) shouldContainExactly listOf(1, 2)
        numbersDue(20, emptyList()) shouldContainExactly listOf(1, 2, 3, 4)
    }

    "a las 30 vuelven la 1 y la 2, y las de cada 20 esperan a las 40" {
        val doneAt20 = TransferProbe.entries.map { done(it, before = 20) }
        withClue("hecha la ronda de las 20, a las 30 solo vuelven las de cada 10") {
            numbersDue(30, doneAt20) shouldContainExactly listOf(1, 2)
        }
        val doneAt30 = doneAt20 +
            done(TransferProbe.RSVP_NEW_TEXT, 30) +
            done(TransferProbe.CONVENTIONAL_TEXT, 30)
        numbersDue(40, doneAt30) shouldContainExactly listOf(1, 2, 3, 4)
    }

    "una ronda no se repite: hecha en su hito, no vuelve hasta el siguiente" {
        val doneAt10 = listOf(done(TransferProbe.RSVP_NEW_TEXT, 10), done(TransferProbe.CONVENTIONAL_TEXT, 10))
        withClue("en el mismo hito ya no toca") { numbersDue(10, doneAt10).shouldBeEmpty() }
        withClue("ni entre hitos") { numbersDue(19, doneAt10).shouldBeEmpty() }
        withClue("y en el hito siguiente sí") { numbersDue(20, doneAt10) shouldContainExactly listOf(1, 2, 3, 4) }
    }

    "una prueba que no se pudo hacer sigue pendiente, y la que sí se hizo no" {
        // el caso de hoy: la 3 pide el texto del género no entrenado y el corpus del MVP no tiene ninguno
        val hecha = listOf(
            done(TransferProbe.RSVP_NEW_TEXT, 20),
            done(TransferProbe.CONVENTIONAL_TEXT, 20),
            done(TransferProbe.HARD_TEXT, 20),
        )
        numbersDue(20, hecha) shouldContainExactly listOf(3)
    }

    "el hito de cada prueba es el múltiplo de su periodo ya pasado, y 0 antes del primero" {
        TransferSchedule.milestoneOf(TransferProbe.CONVENTIONAL_TEXT, 9) shouldBe 0
        TransferSchedule.milestoneOf(TransferProbe.CONVENTIONAL_TEXT, 10) shouldBe 10
        TransferSchedule.milestoneOf(TransferProbe.CONVENTIONAL_TEXT, 19) shouldBe 10
        TransferSchedule.milestoneOf(TransferProbe.HARD_TEXT, 19) shouldBe 0
        TransferSchedule.milestoneOf(TransferProbe.HARD_TEXT, 41) shouldBe 40
    }

    // --- qué cuenta como sesión de entrenamiento (docs/08 §4.3) ---

    "solo cuentan las sesiones de entrenamiento cerradas: ni abiertas, ni medidas, ni experimentos" {
        val all = listOf(
            session("libre"),
            session("programa", SessionOrigin.LEVEL_PROGRAM),
            session("abierta", open = true),
            session("linea", SessionOrigin.BASELINE),
            session("prueba", SessionOrigin.TRANSFER_TEST),
            session("experimento", SessionOrigin.EXPERIMENT),
        )
        trainingSessionsIn(all) shouldBe 2
        TRAINING_SESSION_ORIGINS shouldContainExactly setOf(SessionOrigin.FREE, SessionOrigin.LEVEL_PROGRAM)
    }

    // --- una tanda de lectura de corrido es una sesión de entrenamiento (fase 9) ---

    "una tanda de corrido cuenta como una sesión de entrenamiento, no como tantas como trozos" {
        // de corrido hay una sesión FREE por trozo: contadas por filas, un libro de 150 trozos leído de una
        // sentada serían 150 sesiones de entrenamiento
        val book = sitting("libro", chunks = 150)
        val loose = listOf(session("suelta1", atMillis = 500_000), session("suelta2", atMillis = 600_000))
        withClue("150 trozos encadenados son una tanda") { trainingSessionsIn(book) shouldBe 1 }
        withClue("y cada sesión sin tanda, como las de antes de la v11, sigue contando la suya") {
            trainingSessionsIn(book + loose) shouldBe 3
        }
        withClue("dos tandas son dos") {
            trainingSessionsIn(sitting("a", chunks = 4) + sitting("b", chunks = 7, fromMillis = 100_000)) shouldBe 2
        }
    }

    "una tanda cuenta en cuanto tiene un trozo cerrado, aunque el último se quede abierto" {
        // salir sin confirmar deja abierta la sesión del trozo (G17): la tanda ya se entrenó
        val leftOpen = sitting("tanda", chunks = 3) +
            session("tanda-abierto", atMillis = 10_000, open = true, sitting = "tanda")
        trainingSessionsIn(leftOpen) shouldBe 1
        withClue("una tanda sin ningún trozo cerrado todavía no ha entrenado nada") {
            trainingSessionsIn(listOf(session("solo", open = true, sitting = "otra"))) shouldBe 0
        }
    }

    "partir la lectura en trozos de una tanda no cambia el recuento, en ningún orden" {
        // cada elemento es una tanda de n trozos o, con n = 1 en posición par, una sesión suelta sin tanda
        checkAll(PropTestConfig(seed = SITTING_SEED), Arb.list(Arb.int(1..40), 0..15), Arb.long()) { sizes, order ->
            val sessions = sizes.flatMapIndexed { k, n ->
                if (n == 1 && k % 2 == 0) {
                    listOf(session("suelta$k", atMillis = k * 100_000L))
                } else {
                    sitting("t$k", chunks = n, fromMillis = k * 100_000L)
                }
            }

            trainingSessionsIn(sessions.shuffled(Random(order))) shouldBe sizes.size
        }
    }

    "una tanda entra en el eje desde que empezó su primer trozo cerrado, y no se parte en dos" {
        val tanda = sitting("tanda", chunks = 3, fromMillis = 1_000) // trozos en 1 000, 2 000 y 3 000 ms
        withClue("lo que empezó justo en el instante no es anterior a él") {
            trainingSessionsBefore(tanda, Instant.ofEpochMilli(1_000)) shouldBe 0
        }
        trainingSessionsBefore(tanda, Instant.ofEpochMilli(1_001)) shouldBe 1
        withClue("a mitad de la tanda cuenta una entera, no los trozos que ya iban") {
            trainingSessionsBefore(tanda, Instant.ofEpochMilli(2_500)) shouldBe 1
        }
        trainingSessionsBefore(tanda, Instant.ofEpochMilli(60_000)) shouldBe 1

        val firstOpen = listOf(session("tanda2-0", atMillis = 1_000, open = true, sitting = "tanda2")) +
            session("tanda2-1", atMillis = 2_000, sitting = "tanda2")
        withClue("un trozo abierto no cuenta, así que la tanda entra con el primero cerrado") {
            trainingSessionsBefore(firstOpen, Instant.ofEpochMilli(1_500)) shouldBe 0
            trainingSessionsBefore(firstOpen, Instant.ofEpochMilli(2_500)) shouldBe 1
        }
    }

    "el recuento hasta un instante no decrece con él y acaba en el total" {
        val sittingSizes = Arb.list(Arb.int(1..20), 0..10)
        val instants = Arb.long(0L..1_200_000L)
        checkAll(PropTestConfig(seed = SITTING_SEED), sittingSizes, instants, instants) { sizes, a, b ->
            val sessions = sizes.flatMapIndexed { k, n -> sitting("t$k", chunks = n, fromMillis = k * 100_000L) }
            val earlier = trainingSessionsBefore(sessions, Instant.ofEpochMilli(minOf(a, b)))
            val later = trainingSessionsBefore(sessions, Instant.ofEpochMilli(maxOf(a, b)))

            (earlier <= later) shouldBe true
            (later <= trainingSessionsIn(sessions)) shouldBe true
            trainingSessionsBefore(sessions, Instant.MAX) shouldBe trainingSessionsIn(sessions)
        }
    }

    "una tanda larga no llega a la ronda de las 10; diez tandas sí" {
        withClue("150 trozos de una sentada son una sesión de entrenamiento, lejos de la décima") {
            TransferSchedule.roundIn(sitting("libro", chunks = 150), emptyList()).shouldBeNull()
        }
        val tenSittings = (0 until 10).flatMap { sitting("t$it", chunks = 12, fromMillis = it * 100_000L) }
        val round = TransferSchedule.roundIn(tenSittings, emptyList())

        round.shouldNotBeNull()
        round.trainingSessions shouldBe 10
        round.probes.map { it.number } shouldContainExactly listOf(1, 2)
    }

    "una prueba hecha después de una tanda la cuenta una vez en el eje" {
        val sessions = sitting("tanda", chunks = 20, fromMillis = 1_000) +
            session("e", atMillis = 100_000) +
            session("p1", SessionOrigin.TRANSFER_TEST, atMillis = 200_000) +
            sitting("despues", chunks = 5, fromMillis = 300_000)

        TransferSchedule.doneIn(listOf(probeRow("t1", "p1", probe = 2)), sessions) shouldContainExactly listOf(
            DoneTransferTest(TransferProbe.CONVENTIONAL_TEXT, trainingSessionsBefore = 2),
        )
    }

    "cada prueba hecha se coloca en el eje con las de entrenamiento cerradas anteriores a la suya" {
        val sessions = listOf(
            session("e1", atMillis = 1_000),
            session("e2", atMillis = 2_000),
            session("p1", SessionOrigin.TRANSFER_TEST, atMillis = 3_000),
            session("e3", atMillis = 4_000),
            session("p2", SessionOrigin.TRANSFER_TEST, atMillis = 5_000),
        )
        val tests = listOf(probeRow("t1", "p1", probe = 2), probeRow("t2", "p2", probe = 2))
        TransferSchedule.doneIn(tests, sessions) shouldContainExactly listOf(
            DoneTransferTest(TransferProbe.CONVENTIONAL_TEXT, trainingSessionsBefore = 2),
            DoneTransferTest(TransferProbe.CONVENTIONAL_TEXT, trainingSessionsBefore = 3),
        )
    }

    "una prueba sin su sesión, o con un número que esta versión no conoce, no cuenta como hecha" {
        val sessions = listOf(session("p1", SessionOrigin.TRANSFER_TEST))
        val tests = listOf(
            probeRow("huerfana", "no-existe", probe = 2),
            probeRow("futura", "p1", probe = 9, stepIndex = 1),
        )
        withClue("contarlas en el hito 0 las daría por hechas desde el principio") {
            TransferSchedule.doneIn(tests, sessions).shouldBeEmpty()
        }
        TransferProbe.of(9).shouldBeNull()
    }

    "el calendario sobre las filas: el recuento y las hechas salen de las sesiones" {
        val sessions = List(10) { session("e$it", atMillis = 1_000L + it) } +
            session("p1", SessionOrigin.TRANSFER_TEST, atMillis = 20_000)
        val round = TransferSchedule.roundIn(sessions, listOf(probeRow("t1", "p1", probe = 1)))

        round.shouldNotBeNull()
        round.trainingSessions shouldBe 10
        withClue("la 1 ya se hizo con las diez dentro; la 2 sigue pendiente") {
            round.probes.map { it.number } shouldContainExactly listOf(2)
        }
    }

    // --- la regla del nivel 7 (docs/07 §6) ---

    /** Un paso de lectura de [session]: con [comprehension] y dentro del análisis, un paso medido. */
    fun reading(
        session: SessionRecord,
        index: Int,
        comprehension: Double?,
        excluded: Boolean = false,
    ) = SessionStepRecord(
        sessionId = session.id,
        stepIndex = index,
        kind = BlockKind.REAL_TEXT,
        mode = ReadingMode.CONVENTIONAL,
        textId = "c",
        segmentId = "c0",
        config = StepPlans.config(),
        comprehension = comprehension,
        excludedFromAnalysis = excluded,
    )

    /** Si el nivel 7 se supera con una prueba [probe] en el paso 0 de una sesión con esa comprensión. */
    fun passedWith(
        probe: Int,
        comprehension: Double?,
        excluded: Boolean = false,
        open: Boolean = false,
    ): Boolean {
        val one = session("p", SessionOrigin.TRANSFER_TEST, open = open)
        return TransferTests.levelSevenPassed(
            tests = listOf(probeRow("t", one.id, probe = probe)),
            readings = listOf(TransferReading(one, reading(one, 0, comprehension, excluded))),
        )
    }

    "el nivel 7 lo supera una prueba 2 medida con comprensión bruta 0,80, y no con 0,79" {
        TransferTests.LEVEL_SEVEN_MIN_COMPREHENSION_RAW shouldBe 0.80
        passedWith(probe = 2, comprehension = 0.80) shouldBe true
        passedWith(probe = 2, comprehension = 0.79) shouldBe false
        passedWith(probe = 2, comprehension = 1.0) shouldBe true
    }

    "una prueba que no es la 2 no lo supera, por bien que saliera" {
        listOf(1, 3, 4).assertEach { probe -> passedWith(probe, comprehension = 1.0) shouldBe false }
    }

    "una prueba sin medir, excluida del análisis o de una sesión abierta no lo supera" {
        withClue("sin comprensión no hay nada que comparar con el 0,80 (regla 2)") {
            passedWith(probe = 2, comprehension = null) shouldBe false
        }
        passedWith(probe = 2, comprehension = 0.90, excluded = true) shouldBe false
        passedWith(probe = 2, comprehension = 0.90, open = true) shouldBe false
    }

    "la prueba se busca en su paso: otra lectura de la misma sesión no la supera por ella" {
        val one = session("p", SessionOrigin.TRANSFER_TEST)
        // la prueba 2 está en el paso 2, y lo que se midió con 0,90 es el paso 0, que es otra prueba
        val passed = TransferTests.levelSevenPassed(
            tests = listOf(probeRow("t", one.id, probe = 2, stepIndex = 2)),
            readings = listOf(TransferReading(one, reading(one, 0, comprehension = 0.90))),
        )

        passed shouldBe false
    }

    "TransferTestPassed lee las pruebas y sus pasos de los puertos" {
        runTest {
            val sessions = FakeSessionRepository()
            val transfers = FakeTransferRepository()
            // la ronda de transferencia no tiene todavía `planKind` propio (ver TransferPlan): el arnés usa
            // una sesión con plan cualquiera, porque lo que se prueba es que la regla lee las filas
            val one = session("p", SessionOrigin.TRANSFER_TEST).copy(planKind = SessionPlanKind.FULL)
            val readings = listOf(reading(one, 0, comprehension = 0.82), reading(one, 1, comprehension = 0.82))
            sessions.createWithSteps(one, readings)
            val passed = TransferTestPassed(sessions, transfers)

            withClue("sin ninguna prueba anotada, el nivel 7 no está superado") { passed.levelSeven() shouldBe false }
            transfers.save(probeRow("t", one.id, probe = 1, stepIndex = 0))
            withClue("la 1 no es la del nivel 7") { passed.levelSeven() shouldBe false }
            transfers.save(probeRow("t2", one.id, probe = 2, stepIndex = 1))
            passed.levelSeven() shouldBe true
        }
    }
})

/** La semilla de los tests de propiedad de las tandas: fija, para que un fallo se pueda repetir. */
private const val SITTING_SEED = 20_260_930L

/** Lo mismo para cada elemento, con el elemento en el mensaje si falla. */
internal fun <T> Iterable<T>.assertEach(check: (T) -> Unit) = forEach { withClue(it.toString()) { check(it) } }

/**
 * Las pruebas de transferencia en memoria (`TransferRepository`). Lo usan este test y
 * `PlanTransferSessionTest`.
 *
 * [latestOf] devuelve la última **insertada** de ese número, que es lo que la implementación de verdad
 * obtiene ordenando por la fecha de su sesión (docs/03 §2.9: la tabla no guarda fecha propia); los tests
 * las insertan en orden cronológico, así que coincide.
 */
class FakeTransferRepository(initial: List<TransferTestRecord> = emptyList()) : TransferRepository {
    private val state = MutableStateFlow(initial)

    override suspend fun save(test: TransferTestRecord) {
        require(state.value.none { it.sessionId == test.sessionId && it.stepIndex == test.stepIndex }) {
            "ya había una prueba en el paso ${test.stepIndex} de ${test.sessionId}: el índice único lo impide"
        }
        state.value = state.value + test
    }

    override suspend fun of(sessionId: String): List<TransferTestRecord> =
        state.value.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex }

    override suspend fun latestOf(probe: Int): TransferTestRecord? = state.value.lastOrNull { it.probe == probe }

    override suspend fun all(): List<TransferTestRecord> = state.value

    override fun observeAll(): Flow<List<TransferTestRecord>> = state
}
