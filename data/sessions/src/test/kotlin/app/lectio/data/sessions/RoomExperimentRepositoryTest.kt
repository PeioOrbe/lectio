package app.lectio.data.sessions

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.TextGenre
import app.lectio.domain.ExperimentWriteOutcome
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los experimentos preregistrados sobre Room (docs/03 §2.9, docs/08 §2 y §3).
 *
 * Lo que se vigila aquí es **que ninguna escritura pueda tocar lo preregistrado**, que es de lo que
 * vive el experimento: la hipótesis y la predicción se escriben antes de la primera sesión y no hay
 * camino que las cambie (docs/10 §129a). De las dos negativas del preregistro, una se recupera
 * cerrando el otro experimento y la otra **es** esa protección, así que el test las separa: el false
 * es «hay otro en curso» y la excepción es «esta fila ya existe, y no la vas a sustituir».
 *
 * Y lo que **solo se puede comprobar contra Room**, que es la razón de que estos tests existan además
 * de los dobles de `:domain`:
 * - Que el «uno en curso como máximo» lo decida la transacción del DAO y no el que llama, porque el
 *   esquema no lo puede declarar: SQLite tiene índices parciales y Room no los expone.
 * - Los tres índices únicos de `experiment_slot`, que compran invariantes y no velocidad: el reparto
 *   idempotente, ningún trozo dos veces en un experimento, y **una sesión no cumple dos plazas**.
 * - Los dos filtros de `reservedSegmentIds`, que salen de un `JOIN` con `experiment_run` y por tanto
 *   no los ve ningún doble en memoria.
 * - Que las escrituras condicionales digan «aplicada» o «ya estaba» **contando filas de verdad**: el
 *   doble lo deduce de su estado, y aquí lo dice SQLite.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomExperimentRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomExperimentRepository

    private val inicio = Instant.parse("2026-09-26T09:00:00Z")
    private val cierre = Instant.parse("2026-10-24T20:30:00Z")
    private val dia = 86_400L

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomExperimentRepository(db.experimentDao())
    }

    @After
    fun close() = db.close()

    // --- el viaje de ida y vuelta ---

    @Test
    fun elExperimentoVaYVuelveSinPerderNingunCampo() = runTest {
        val preregistrado = newRun("e1")

        repo.preregister(preregistrado, listOf(newSlot("p0", index = 0))).shouldBeTrue()

        withClue("los diecisiete campos, con la predicción que Room reparte en cuatro columnas pred_") {
            repo.run("e1") shouldBe preregistrado
        }
        repo.finish("e1", cierre) shouldBe ExperimentWriteOutcome.APPLIED
        repo.setConclusion("e1", "no veo diferencia") shouldBe ExperimentWriteOutcome.APPLIED
        withClue("y las dos que cambian después son exactamente las dos que tienen consulta") {
            repo.run("e1") shouldBe preregistrado.copy(endedAt = cierre, conclusion = "no veo diferencia")
        }
    }

    @Test
    fun unExperimentoSinBrazoQueAgrupeGuardaSuHuecoComoNuloYNoComoCero() = runTest {
        // null es «ningún brazo agrupa», que es todo experimento menos D, y no un centinela de «no se
        // sabe»: la tabla nace vacía en la v10. Un 0 diría que el grupo es de cero palabras.
        val sinGrupos = newRun("e1", chunk = null)

        repo.preregister(sinGrupos, listOf(newSlot("p0", index = 0))).shouldBeTrue()

        repo.run("e1")?.chunkWordsPerFixation.shouldBeNull()
        repo.run("e1") shouldBe sinGrupos
    }

    @Test
    fun laPlazaVaYVuelveSinPerderNingunCampo() = runTest {
        val plazas = listOf(
            newSlot("p0", index = 0, arm = ReadingMode.CHUNKED.name, segmentId = "g-a"),
            newSlot("p1", index = 1, arm = ReadingMode.RSVP.name, segmentId = "g-b"),
        )

        repo.preregister(newRun("e1"), plazas).shouldBeTrue()

        repo.slotsOf("e1") shouldContainExactly plazas
        repo.linkSession("p0", "ses-1") shouldBe ExperimentWriteOutcome.APPLIED
        withClue("y la sesión que la cumple es lo único que cambia de una plaza en toda su vida") {
            repo.slotsOf("e1") shouldContainExactly listOf(plazas[0].copy(sessionId = "ses-1"), plazas[1])
        }
    }

    // --- las dos negativas del preregistro, que no son la misma cosa ---

    @Test
    fun unSegundoPreregistroConOtroEnCursoDevuelveFalseYNoEscribeNada() = runTest {
        repo.preregister(newRun("e1"), listOf(newSlot("p0", index = 0))).shouldBeTrue()

        repo.preregister(
            newRun("e2", name = "el siguiente"),
            listOf(newSlot("p9", runId = "e2", index = 0, segmentId = "g-z")),
        ).shouldBeFalse()

        withClue("ni la fila ni sus plazas: dos abiertos intercalarían condiciones y arruinarían los dos") {
            repo.run("e2").shouldBeNull()
            repo.slotsOf("e2").shouldBeEmpty()
        }
        withClue("y el que había sigue en curso, con su reparto intacto") {
            repo.runInProgress()?.id shouldBe "e1"
            repo.slotsOf("e1").map { it.id } shouldContainExactly listOf("p0")
        }
    }

    @Test
    fun unIdRepetidoNoDevuelveFalseSinoQueFallaYDejaLaFilaOriginal() = runTest {
        // La otra negativa, y la que de verdad protege el preregistro (docs/10 §129a): con el primero
        // ya cerrado, el camino del false no se cruza, así que lo único que puede parar al segundo es
        // el `ABORT` de la inserción. Si aquí se colara un REPLACE, la hipótesis y la predicción de la
        // fila original se sustituirían en silencio y nada lo diría.
        val original = newRun("e1")
        repo.preregister(original, listOf(newSlot("p0", index = 0))).shouldBeTrue()
        repo.finish("e1", cierre)

        shouldThrow<SQLiteConstraintException> {
            repo.preregister(
                newRun("e1", hypothesis = "lo que me habría gustado escribir"),
                listOf(newSlot("p1", index = 1, segmentId = "g-b")),
            )
        }

        repo.run("e1")?.hypothesis shouldBe original.hypothesis
        withClue("y la transacción se lleva también la plaza que venía con él") {
            repo.slotsOf("e1").map { it.id } shouldContainExactly listOf("p0")
        }
    }

    // --- cumplir una plaza ---

    @Test
    fun laPlazaCumplidaNoSeReasignaYLoDiceAQuienLlama() = runTest {
        // El cierre de una sesión se repite de verdad, y la segunda vez la plaza ya está: moverla
        // correría el contrapeso, y no decirlo dejaría creer que esa segunda lectura cuenta.
        repo.preregister(newRun("e1"), listOf(newSlot("p0", index = 0))).shouldBeTrue()

        repo.linkSession("p0", "ses-1") shouldBe ExperimentWriteOutcome.APPLIED
        repo.linkSession("p0", "ses-2") shouldBe ExperimentWriteOutcome.ALREADY_DONE

        repo.slotsOf("e1").single().sessionId shouldBe "ses-1"
        withClue("y una plaza que no existe tampoco cambia ninguna fila") {
            repo.linkSession("nadie", "ses-3") shouldBe ExperimentWriteOutcome.ALREADY_DONE
        }
    }

    @Test
    fun unaSesionNoPuedeCumplirDosPlazasYPorTantoNoCuentaEnLosDosBrazos() = runTest {
        // El índice único de `sessionId`, que es lo contrario de un 0 filas: aquí no hay nada «ya
        // hecho», hay una sesión que estaría contando en las dos condiciones a la vez.
        repo.preregister(
            newRun("e1"),
            listOf(newSlot("p0", index = 0), newSlot("p1", index = 1, segmentId = "g-b")),
        ).shouldBeTrue()
        repo.linkSession("p0", "ses-1")

        shouldThrow<SQLiteConstraintException> { repo.linkSession("p1", "ses-1") }

        repo.slotsOf("e1").map { it.sessionId } shouldContainExactly listOf("ses-1", null)
    }

    @Test
    fun elOrdenDeLasPlazasEsElDelContrapesoYNoElDeEscritura() = runTest {
        // ABBA es un orden y no una bolsa de sesiones: la que toca es la primera sin cumplir por
        // `sessionIndex`, y no la que quedara libre ni la que se escribió antes.
        repo.preregister(
            newRun("e1"),
            listOf(
                newSlot("p2", index = 2, segmentId = "g-c"),
                newSlot("p0", index = 0, segmentId = "g-a"),
                newSlot("p1", index = 1, segmentId = "g-b"),
            ),
        ).shouldBeTrue()

        repo.slotsOf("e1").map { it.id } shouldContainExactly listOf("p0", "p1", "p2")
        repo.nextSlot("e1")?.id shouldBe "p0"
        repo.linkSession("p0", "ses-1")
        withClue("cumplir la primera no adelanta el orden: la siguiente es la siguiente, no la libre") {
            repo.nextSlot("e1")?.id shouldBe "p1"
        }
        repo.linkSession("p1", "ses-2")
        repo.linkSession("p2", "ses-3")
        withClue("y con todas cumplidas no hay siguiente, que es el experimento entero leído") {
            repo.nextSlot("e1").shouldBeNull()
        }
    }

    // --- la reserva de textos (docs/06 §1) ---

    @Test
    fun losTrozosReservadosDejanFueraLoLeidoYLoDeUnExperimentoCerrado() = runTest {
        // Las dos mitades de la reserva, y las dos por lo mismo: la plaza cumplida ya gastó su trozo
        // —el plan de entrenamiento lo descarta igual, por leído—, y un experimento cerrado con
        // plazas sin leer no puede reservar sus textos para siempre. Lo que queda es exactamente lo
        // que una sesión de entrenamiento no puede gastar.
        repo.preregister(
            newRun("cerrado"),
            listOf(newSlot("c0", runId = "cerrado", index = 0, segmentId = "g-suelto")),
        ).shouldBeTrue()
        repo.finish("cerrado", cierre)
        repo.preregister(
            newRun("abierto", startedAt = inicio.plusSeconds(dia)),
            listOf(
                newSlot("a0", runId = "abierto", index = 0, segmentId = "g-leido"),
                newSlot("a1", runId = "abierto", index = 1, segmentId = "g-virgen"),
            ),
        ).shouldBeTrue()
        repo.linkSession("a0", "ses-1")

        repo.reservedSegmentIds() shouldContainExactly listOf("g-virgen")
    }

    @Test
    fun sinNingunExperimentoAbiertoNoHayNadaReservado() = runTest {
        // Que la lista salga vacía es lo que deja al entrenamiento usar el corpus entero: si alguien
        // invirtiera un filtro, la app se quedaría sin textos y diría que no hay material.
        repo.preregister(newRun("e1"), listOf(newSlot("p0", index = 0))).shouldBeTrue()
        repo.reservedSegmentIds() shouldContainExactly listOf("g-a")

        repo.finish("e1", cierre)

        repo.reservedSegmentIds().shouldBeEmpty()
    }

    // --- cerrar y concluir ---

    @Test
    fun cerrarDosVecesNoMueveLaFechaDelCierre() = runTest {
        // Correrle el final a un experimento sería decidir dónde para mirando los datos, que es lo
        // que el preregistro existe para impedir (docs/08 §2). Sin parada anticipada no hay nada que
        // decidir: son 12 sesiones por brazo (docs/10 §130b).
        repo.preregister(newRun("e1"), listOf(newSlot("p0", index = 0))).shouldBeTrue()

        repo.finish("e1", cierre) shouldBe ExperimentWriteOutcome.APPLIED
        repo.finish("e1", cierre.plusSeconds(dia)) shouldBe ExperimentWriteOutcome.ALREADY_DONE

        repo.run("e1")?.endedAt shouldBe cierre
        withClue("y un experimento que no existe cambia cero filas, igual que uno ya cerrado") {
            repo.finish("nadie", cierre) shouldBe ExperimentWriteOutcome.ALREADY_DONE
        }
    }

    @Test
    fun laConclusionSeReescribeYSuAlreadyDoneEsQueElExperimentoNoExiste() = runTest {
        // Es la única columna de la fila con un camino de vuelta (docs/10 §132b): una interpretación
        // se puede cambiar al volver a mirar los números, y no es una medida. Por eso aquí un
        // ALREADY_DONE no puede leerse como «ya estaba así»: no hay a qué escribirla.
        repo.preregister(newRun("e1"), listOf(newSlot("p0", index = 0))).shouldBeTrue()

        repo.setConclusion("e1", "parece que no cambia nada") shouldBe ExperimentWriteOutcome.APPLIED
        repo.setConclusion("e1", "lo he vuelto a mirar y sigo sin verlo") shouldBe ExperimentWriteOutcome.APPLIED

        repo.run("e1")?.conclusion shouldBe "lo he vuelto a mirar y sigo sin verlo"
        withClue("y se puede escribir con el experimento abierto: el informe se recalcula desde las sesiones") {
            repo.run("e1")?.endedAt.shouldBeNull()
        }
        withClue("cero filas aquí solo puede ser «no hay tal experimento»: la sentencia no tiene condición") {
            repo.setConclusion("nadie", "lo que sea") shouldBe ExperimentWriteOutcome.ALREADY_DONE
        }
    }

    @Test
    fun laListaDeExperimentosVaDelMasRecienteAlMasAntiguoYNoEscondeLosCerrados() = runTest {
        // La lista de la pantalla es el historial: un experimento cerrado sigue siendo lo único que
        // guarda su preregistro, y esconderlo dejaría la predicción sin dónde leerse.
        repo.preregister(newRun("viejo"), listOf(newSlot("p0", runId = "viejo", index = 0))).shouldBeTrue()
        repo.finish("viejo", cierre)
        repo.preregister(
            newRun("nuevo", startedAt = inicio.plusSeconds(30 * dia)),
            listOf(newSlot("p1", runId = "nuevo", index = 0, segmentId = "g-b")),
        ).shouldBeTrue()

        repo.observeRuns().first().map { it.id } shouldContainExactly listOf("nuevo", "viejo")
        withClue("y «en curso» es el abierto, no el último escrito") {
            repo.runInProgress()?.id shouldBe "nuevo"
        }
    }

    /**
     * Un experimento D preregistrado: es el que tiene [ExperimentRunRecord.chunkWordsPerFixation] no
     * nulo, así que con él el viaje de ida y vuelta pasa por **todas** las columnas y no solo por las
     * que un experimento B rellena.
     */
    private fun newRun(
        id: String,
        name: String = "¿Me sirven los grupos?",
        hypothesis: String = "con grupos de dos leo más rápido y entiendo lo mismo",
        chunk: Int? = 2,
        startedAt: Instant = inicio,
    ) = ExperimentRunRecord(
        id = id,
        templateId = ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
        name = name,
        hypothesis = hypothesis,
        prediction = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.FAVORS_ARM,
            favoredArm = ReadingMode.CHUNKED.name,
            minimumDifference = 20.0,
        ),
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name),
        plannedSessionsPerArm = 12,
        // Fuera del rango de un Int, a propósito: una semilla que se narrara a 32 bits dejaría de
        // reconstruir el reparto, y con ella la única forma de comprobar el contrapeso años después.
        textAssignmentSeed = -6_148_914_691_236_517_205L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
        chunkWordsPerFixation = chunk,
        deviceModel = "Pixel 8a",
        appVersionCode = 42,
        startedAt = startedAt,
        endedAt = null,
        conclusion = null,
    )

    /**
     * Una plaza sin cumplir. El texto sale del trozo —un texto curado tiene un solo trozo (docs/06
     * §2.2)—, así que dos plazas distintas traen también textos distintos sin tener que decirlo.
     */
    private fun newSlot(
        id: String,
        runId: String = "e1",
        index: Int = 0,
        arm: String = ReadingMode.CHUNKED.name,
        segmentId: String = "g-a",
    ) = ExperimentSlotRecord(
        id = id,
        runId = runId,
        sessionIndex = index,
        arm = arm,
        textId = "t-$segmentId",
        segmentId = segmentId,
        sessionId = null,
    )
}
