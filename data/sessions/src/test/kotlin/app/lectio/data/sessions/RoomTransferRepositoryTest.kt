package app.lectio.data.sessions

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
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
 * Las pruebas de transferencia sobre Room (docs/03 §2.9, docs/08 §4).
 *
 * Lo que se vigila aquí son las dos cosas que hacen legible una serie de pruebas años después, y las
 * dos son de forma y no de cálculo: que **una prueba se anota una vez** —un punto de más en la serie
 * de §4.3 no se distingue de una mejora— y que la equiparación de aquel día **se conserve tal cual**,
 * con su null cuando no había con qué equiparar. Un `matched` nulo no es un false: es «era la primera
 * de su número», y confundirlos convertiría cada estreno en una equiparación fallida.
 *
 * Y lo que **solo se puede comprobar contra Room**, que es la razón de que estos tests existan además
 * de los del dominio:
 * - Que `latestOf` ordene por la fecha de **su sesión** y no por nada de esta tabla, que no tiene
 *   fecha a propósito (docs/03 §2.3). Sale de un `JOIN session`, y con él que una prueba sin su fila
 *   de sesión no pueda ser «la más reciente» de nada.
 * - Que el índice único de `(sessionId, stepIndex)` **falle** en vez de reemplazar, que es lo que
 *   protege la equiparación ya escrita.
 * - Que [RoomTransferRepository.all] dé todas, incluidas las que `latestOf` no ve: el paquete de
 *   investigación no puede perder filas.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomTransferRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomTransferRepository

    private val inicio = Instant.parse("2026-09-26T09:00:00Z")
    private val dia = 86_400L

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomTransferRepository(db.transferDao())
    }

    @After
    fun close() = db.close()

    // --- el viaje de ida y vuelta ---

    @Test
    fun laPruebaVaYVuelveSinPerderNingunCampo() = runTest {
        val equiparada = newTest("x0", step = 0, segmentId = "g-b")
        val estreno = newTest("x1", step = 1, probe = 3, segmentId = "g-c").sinReferencia()

        repo.save(equiparada)
        repo.save(estreno)

        withClue("las diez columnas, y las cuatro de la equiparación llenas en una y vacías en la otra") {
            repo.of("ses-1") shouldContainExactly listOf(equiparada, estreno)
        }
    }

    @Test
    fun unMatchedNuloNoEsUnFalseYLaBaseLosDistingue() = runTest {
        // null = «no había con qué equiparar», que es la primera prueba de ese número; false = «se usó
        // el texto más cercano y no cumplía las tolerancias», que es una comparación más débil pero
        // una prueba válida (docs/08 §4.2). Un `?: false` por el camino borraría esa diferencia, y con
        // ella la única forma de saber si la serie empieza o si la equiparación falló.
        repo.save(newTest("estreno", step = 0).sinReferencia())
        repo.save(newTest("floja", step = 1, segmentId = "g-c").copy(matched = false))

        val porId = repo.of("ses-1").associateBy { it.id }

        porId.getValue("estreno").matched.shouldBeNull()
        porId.getValue("floja").matched shouldBe false
        withClue("y el null va acompañado: sin referencia no hay delta ni razón de longitud") {
            porId.getValue("estreno").referenceSegmentId.shouldBeNull()
            porId.getValue("estreno").difficultyDelta.shouldBeNull()
            porId.getValue("estreno").lengthRatio.shouldBeNull()
        }
    }

    @Test
    fun dosPruebasDelMismoPasoNoSeAnotanDosVeces() = runTest {
        // La inserción falla y el fallo sube, al contrario que en las sondas de retención: allí el
        // choque del índice significa «ya estaba» y aquí significa que alguien está apuntando en esta
        // lectura un resultado que no es suyo. Con REPLACE se perdería además la equiparación de
        // aquel día, que es la referencia de la prueba siguiente.
        val anotada = newTest("x0", step = 2)
        repo.save(anotada)

        shouldThrow<SQLiteConstraintException> { repo.save(newTest("otra", step = 2, segmentId = "g-z")) }

        repo.of("ses-1") shouldContainExactly listOf(anotada)
    }

    @Test
    fun lasPruebasDeUnaSesionVanEnElOrdenDeSusPasos() = runTest {
        // Una ronda de transferencia puede llevar varias en la misma sesión (docs/08 §4.1), y el paso
        // es lo que las distingue: es también donde está el resultado de cada una.
        repo.save(newTest("tarde", step = 5, probe = 4, segmentId = "g-d"))
        repo.save(newTest("pronto", step = 1, probe = 1, segmentId = "g-b"))

        repo.of("ses-1").map { it.id } shouldContainExactly listOf("pronto", "tarde")
    }

    // --- la última prueba de un número, que es contra la que se equipara la siguiente (§4.2) ---

    @Test
    fun laUltimaPruebaDeUnNumeroSaleDeLaFechaDeSuSesion() = runTest {
        // La tabla no guarda fecha, así que «la última» no se puede leer de ella: el orden sale de
        // `session.startedAt`. La vieja se escribe **antes** y con un identificador que ordena
        // **antes**, así que un orden por inserción o por `id` daría esa, que es la equivocada.
        db.sessionDao().insert(session("ses-vieja", startedAt = inicio).toEntity())
        db.sessionDao().insert(session("ses-nueva", startedAt = inicio.plusSeconds(30 * dia)).toEntity())
        repo.save(newTest("a-vieja", session = "ses-vieja", segmentId = "g-b"))
        repo.save(newTest("z-nueva", session = "ses-nueva", segmentId = "g-c"))

        repo.latestOf(2)?.id shouldBe "z-nueva"
    }

    @Test
    fun dentroDeUnaSesionLaUltimaEsLaDelPasoMasTardio() = runTest {
        // Dos pruebas del mismo número en una sesión con plan son dos pasos y comparten la fecha de
        // su sesión, así que el desempate tiene que ser el orden **dentro** de la sesión. La del paso
        // 2 se escribe antes y su identificador ordena antes: si el desempate saliera del orden de
        // escritura o del `id`, la respuesta sería esa.
        db.sessionDao().insert(session("ses-1").toEntity())
        repo.save(newTest("paso2", step = 2, segmentId = "g-b"))
        repo.save(newTest("paso7", step = 7, segmentId = "g-c"))

        repo.latestOf(2)?.id shouldBe "paso7"
    }

    @Test
    fun laUltimaVaPorNumeroDePruebaYNoPorLaUltimaQueSeHizo() = runTest {
        // Comparar la 2 con la 1 sería comparar dos formatos: cada número tiene su propia serie, y la
        // equiparación de la siguiente 2 solo puede mirar a la 2 anterior.
        db.sessionDao().insert(session("ses-1").toEntity())
        repo.save(newTest("dos", step = 0, probe = 2, segmentId = "g-b"))
        repo.save(newTest("uno", step = 1, probe = 1, segmentId = "g-c"))

        repo.latestOf(2)?.id shouldBe "dos"
        repo.latestOf(1)?.id shouldBe "uno"
        withClue("y un número sin ninguna prueba devuelve null, que es lo que escribe el matched nulo") {
            repo.latestOf(4).shouldBeNull()
        }
    }

    @Test
    fun unaPruebaSinSuFilaDeSesionNoEsLaMasRecienteDeNadaPeroNoSePierde() = runTest {
        // `sessionId` no es clave ajena, como el resto de tablas que apuntan a `session`, así que el
        // `JOIN` es lo único que las ata. Sin la sesión no hay fecha con la que ordenarse, y quedar
        // primera «por si acaso» daría a la equiparación una referencia que no se puede fechar.
        db.sessionDao().insert(session("ses-1").toEntity())
        repo.save(newTest("conSesion", session = "ses-1", segmentId = "g-b"))
        repo.save(newTest("huerfana", session = "sin-fila", segmentId = "g-c"))

        repo.latestOf(2)?.id shouldBe "conSesion"
        withClue("pero en el volcado están las dos: un paquete que pierde filas describe otro entrenamiento") {
            repo.all().map { it.id } shouldContainExactly listOf("conSesion", "huerfana")
        }
        withClue("y al día también, sin orden que pueda tomarse por cronológico: la consulta no ordena") {
            repo.observeAll().first().map { it.id } shouldContainExactlyInAnyOrder listOf("conSesion", "huerfana")
        }
    }

    @Test
    fun todasLasPruebasVanAgrupadasPorNumero() = runTest {
        // El orden de `all` es estable y no cronológico, y eso es a propósito: el eje de la serie de
        // §4.3 son las sesiones acumuladas, que no están en esta tabla. Quien la dibuje cruza con
        // `session`; quien la lea, la lee por número, que es como se leen cuatro series.
        repo.save(newTest("b", step = 0, probe = 4, segmentId = "g-b"))
        repo.save(newTest("a", step = 1, probe = 4, segmentId = "g-c"))
        repo.save(newTest("c", step = 2, probe = 1, segmentId = "g-d"))

        repo.all().map { it.id } shouldContainExactly listOf("c", "a", "b")
    }

    /**
     * Una prueba **equiparada** contra la anterior de su número: las cuatro columnas de la
     * equiparación llegan rellenas, que es el caso de todas menos la primera de cada número.
     */
    private fun newTest(
        id: String,
        session: String = "ses-1",
        step: Int = 0,
        probe: Int = 2,
        segmentId: String = "g-b",
    ) = TransferTestRecord(
        id = id,
        sessionId = session,
        stepIndex = step,
        probe = probe,
        textId = "t-$segmentId",
        segmentId = segmentId,
        referenceSegmentId = "g-a",
        difficultyDelta = -0.03,
        lengthRatio = 1.07,
        matched = true,
    )

    /** La primera prueba de su número: no hay contra qué equiparar, así que las cuatro van nulas. */
    private fun TransferTestRecord.sinReferencia() = copy(
        referenceSegmentId = null,
        difficultyDelta = null,
        lengthRatio = null,
        matched = null,
    )

    /** La fila de `session` que el `JOIN` de [RoomTransferRepository.latestOf] necesita fechar. */
    private fun session(
        id: String,
        startedAt: Instant = inicio,
    ) = SessionRecord(
        id = id,
        profileId = "local",
        startedAt = startedAt,
        endedAt = startedAt.plusSeconds(300),
        mode = ReadingMode.RSVP,
        textId = "t-g-b",
        segmentId = "g-b",
        levelId = null,
        plannedBy = SessionOrigin.TRANSFER_TEST,
        role = SessionRole.STANDARD.name,
        experimentRunId = null,
        experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.5,
        difficultyFormulaId = "d1",
        wordsPresented = 400,
        charsPresented = 2_000,
        syllablesPresented = 900,
        activeMillis = 60_000,
        nominalWpm = 400,
        nominalMillis = 60_000,
        achievedWpm = 400.0,
        comprehension = 0.8,
        comprehensionCorrected = 0.75,
        effectiveWpm = 320.0,
        scoreFormulaId = "chance_corrected_v1",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 0,
        speedAdjustCount = 0,
        completed = true,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = false,
        timingJitterP95Nanos = 0,
        displayRefreshHz = 60f,
        deviceModel = "Pixel 8a",
        appVersionCode = 42,
        config = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null),
    )
}
