package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ElapsedProbe
import app.lectio.domain.ProbeWriteOutcome
import app.lectio.domain.RetentionCurvePoint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las sondas de retención sobre Room (docs/03 §2.5, docs/06 §7).
 *
 * Lo que se vigila aquí es **que ninguna de las tres escrituras pise un dato medido**. Las tres
 * consultas llevan su guarda (`ABORT`, `IS NULL`, `IS NULL`) y las tres guardan lo mismo: una
 * respuesta que ya está no se reescribe, porque la segunda no mediría retención sino la prueba
 * anterior. Y a la vez, que repetir la operación **no sea un error**: el cierre de una sesión se
 * repite de verdad —la app puede morir entre escribir la fila y volver—.
 *
 * Y lo que **solo se puede comprobar contra Room**, que es la razón de que estos tests existan además
 * de los del dominio:
 * - El filtro de `excludedFromAnalysis` de `observeCurvePoints` (docs/09 G57) sale de un `JOIN` con
 *   `session`, y el doble de `:domain` no ve esa tabla: si alguien invierte el `= 0`, nada más falla.
 * - El filtro de tiempo de `elapsedProbes`, que es lo que impide contar como omisión una cita que aún
 *   no ha llegado, y el orden y el límite con los que se lee una racha (docs/10 §96d).
 * - Que las dos marcas condicionales devuelvan «aplicada» o «ya estaba» **contando filas de verdad**:
 *   el doble lo deduce de su estado, y aquí lo dice SQLite.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomRetentionRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomRetentionRepository

    private val cita = Instant.parse("2026-09-25T18:00:00Z")
    private val dia = 86_400L

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomRetentionRepository(db.retentionDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun programarDosVecesLaMismaCitaNoFallaYNoPisaLaQueYaEstaba() = runTest {
        repo.save(probe("p1"))
        repo.markCompleted("p1", at = cita.plusSeconds(600), score = 0.75)

        // El segundo cierre de la sesión llega con otro identificador: es una sonda nueva para el
        // mismo par (sesión, ventana), y el índice único la rechaza. Eso NO es un error de la app.
        repo.save(probe("p2"))

        repo.probesOf("s1").map { it.id } shouldContainExactly listOf("p1")
        withClue("y la respuesta que ya había sigue ahí: un REPLACE la habría borrado") {
            repo.get("p1")?.score shouldBe 0.75
        }
    }

    @Test
    fun unaRespuestaNoSePisaConOtra() = runTest {
        repo.save(probe("p1"))
        repo.markCompleted("p1", at = cita.plusSeconds(600), score = 0.5)

        repo.markCompleted("p1", at = cita.plusSeconds(99_999), score = 1.0)

        val sonda = repo.get("p1")
        sonda?.score shouldBe 0.5
        withClue("ni el instante: el retraso real de docs/06 §7 sale de este campo") {
            sonda?.completedAt shouldBe cita.plusSeconds(600)
        }
    }

    @Test
    fun cerrarUnaSondaDiceSiEstaLlamadaEsLaQueLaCerro() = runTest {
        // Sin este dato la pantalla enseñaría como recién medido algo que no se guardó: con
        // ALREADY_DONE la fila conserva la respuesta anterior, que es otra medida.
        repo.save(probe("p1"))

        repo.markCompleted("p1", at = cita.plusSeconds(600), score = 0.75) shouldBe ProbeWriteOutcome.APPLIED
        repo.markCompleted("p1", at = cita.plusSeconds(900), score = 1.0) shouldBe ProbeWriteOutcome.ALREADY_DONE
        withClue("y una sonda que no existe cambia cero filas, igual que una ya cerrada") {
            repo.markCompleted("nadie", at = cita, score = 1.0) shouldBe ProbeWriteOutcome.ALREADY_DONE
        }
    }

    @Test
    fun avisarDiceSiElAvisoSaleAhoraOYaHabiaSalido() = runTest {
        // La app pide una prueba una vez y no insiste (docs/06 §7): un ALREADY_DONE es «no vuelvas a
        // notificar», y un `Worker` que despierta dos veces no tiene otra forma de saberlo.
        repo.save(probe("p1"))

        repo.markNotified("p1", at = cita) shouldBe ProbeWriteOutcome.APPLIED
        repo.markNotified("p1", at = cita.plusSeconds(3_600)) shouldBe ProbeWriteOutcome.ALREADY_DONE
        repo.markNotified("nadie", at = cita) shouldBe ProbeWriteOutcome.ALREADY_DONE
    }

    @Test
    fun avisarDosVecesNoMueveLaMarcaDelPrimerAviso() = runTest {
        // `notifiedAt` separa la sonda que avisó y no se contestó de la que nunca llegó a avisar; si
        // el segundo aviso la moviera, esa distinción mediría el último intento y no el primero.
        repo.save(probe("p1"))
        repo.markNotified("p1", at = cita)

        repo.markNotified("p1", at = cita.plusSeconds(3_600))

        repo.get("p1")?.notifiedAt shouldBe cita
    }

    @Test
    fun pendienteEsSinResponderAunqueYaSeHayaAvisado() = runTest {
        repo.save(probe("p1"))
        repo.save(probe("p2", session = "s2", bucket = DelayBucket.DAYS_7))
        repo.markNotified("p1", at = cita)

        withClue("avisar no cierra nada: las dos siguen pendientes") {
            repo.pending().map { it.id } shouldContainExactly listOf("p1", "p2")
        }

        repo.markCompleted("p1", at = cita.plusSeconds(60), score = null)

        withClue("responder sí, y sin puntuación sigue siendo responder: «sin medir» no es «sin hacer»") {
            repo.pending().map { it.id } shouldContainExactly listOf("p2")
        }
    }

    @Test
    fun vencidasSonLasPendientesCuyaCitaYaPaso() = runTest {
        repo.save(probe("p1"))
        repo.save(probe("p2", session = "s2", at = cita.plusSeconds(86_400)))

        repo.due(cita.plusSeconds(1)).map { it.id } shouldContainExactly listOf("p1")
        withClue("justo antes de la cita todavía no toca") {
            repo.due(cita.minusSeconds(1)).shouldBeEmpty()
        }
    }

    // --- el historial con el que se cuentan las omisiones (docs/10 §96d) ---

    @Test
    fun unaCitaQueTodaviaNoHaLlegadoNoEstaEnElHistorial() = runTest {
        // El fallo concreto que arregla el filtro de tiempo: tres textos propios leídos hoy dejan tres
        // citas de mañana y tres de la semana que viene, todas con `completedAt` nulo. Sin filtro eran
        // las primeras que devolvía la consulta, y con ellas se apagaban las pruebas diferidas el mismo
        // día por citas a las que nadie había faltado.
        repo.save(probe("manana", session = "s1", at = cita.plusSeconds(dia)))
        repo.save(probe("semana", session = "s2", at = cita.plusSeconds(7 * dia)))
        repo.save(probe("ayer", session = "s3", at = cita.minusSeconds(dia)))

        repo.elapsedProbes(asOf = cita, since = null, limit = 10).map { it.probe.id } shouldContainExactly
            listOf("ayer")
        withClue("la cita del instante exacto ya ha llegado: el borde cuenta como cumplida") {
            repo.elapsedProbes(asOf = cita.plusSeconds(dia), since = null, limit = 10)
                .map { it.probe.id } shouldContainExactly listOf("manana", "ayer")
        }
    }

    @Test
    fun elHistorialVaDeLaCitaMasRecienteHaciaAtrasYExigeUnLimitePositivo() = runTest {
        repo.save(probe("vieja", session = "s1", at = cita.minusSeconds(3 * dia)))
        repo.save(probe("media", session = "s2", at = cita.minusSeconds(2 * dia)))
        repo.save(probe("nueva", session = "s3", at = cita.minusSeconds(dia)))

        withClue("«seguidas» es el orden en que se pidieron, así que la última cita va primero") {
            repo.elapsedProbes(cita, since = null, limit = 10).map { it.probe.id } shouldContainExactly
                listOf("nueva", "media", "vieja")
        }
        withClue("y el límite corta por el extremo reciente, que es por donde se lee una racha") {
            repo.elapsedProbes(cita, since = null, limit = 2).map { it.probe.id } shouldContainExactly
                listOf("nueva", "media")
        }
        withClue("un límite que no acota no daría un historial corto sino la tabla entera: LIMIT -1") {
            shouldThrow<IllegalArgumentException> { repo.elapsedProbes(cita, since = null, limit = 0) }
            shouldThrow<IllegalArgumentException> { repo.elapsedProbes(cita, since = null, limit = -1) }
        }
    }

    @Test
    fun elCuentaDesdeAcotaElHistorialYEsLoQueHaceReversibleElApagado() = runTest {
        // Sin acotar, volver a encender las sondas no serviría de nada: la racha derivada de las filas
        // viejas seguiría valiendo tres y se apagarían otra vez en la siguiente sonda (docs/10 §96d).
        val reencendido = cita.minusSeconds(2 * dia)
        repo.save(probe("antes", session = "s1", at = reencendido.minusSeconds(1)))
        repo.save(probe("justo", session = "s2", at = reencendido))
        repo.save(probe("despues", session = "s3", at = reencendido.plusSeconds(dia)))

        repo.elapsedProbes(cita, since = reencendido, limit = 10).map { it.probe.id } shouldContainExactly
            listOf("despues", "justo")
        withClue("sin «cuenta desde» se mira desde el principio, que es el valor de fábrica") {
            repo.elapsedProbes(cita, since = null, limit = 10).map { it.probe.id } shouldContainExactly
                listOf("despues", "justo", "antes")
        }
    }

    @Test
    fun deLasCitasCumplidasLaOmisionEsSoloLaAvisadaYSinResponder() = runTest {
        // Tres hechos distintos, y hoy solo existe el tercero: de fábrica no hay hora de aviso (docs/10
        // §141b), así que ninguna fila lleva `notifiedAt`. Un contador que no distinguiera apagaría el
        // sistema solo antes de que existiera una sola notificación.
        val vencida = cita.minusSeconds(dia)
        repo.save(probe("sinAvisar", session = "s1", at = vencida))
        repo.save(probe("saltada", session = "s2", at = vencida))
        repo.save(probe("respondida", session = "s3", at = vencida))
        repo.markNotified("saltada", at = vencida)
        repo.markNotified("respondida", at = vencida)
        repo.markCompleted("respondida", at = cita, score = null)

        val historial = repo.elapsedProbes(cita, since = null, limit = 10).associateBy { it.probe.id }

        historial.getValue("sinAvisar").shouldBeInstanceOf<ElapsedProbe.NeverNotified>()
        historial.getValue("saltada").shouldBeInstanceOf<ElapsedProbe.Skipped>()
        withClue("responder sin puntuar sigue siendo responder: rompe la racha igual (docs/00 P1)") {
            historial.getValue("respondida").shouldBeInstanceOf<ElapsedProbe.Answered>()
        }
    }

    // --- los puntos de la curva de olvido (docs/07 §8.2) ---

    @Test
    fun laCurvaDejaFueraLasSondasDeSesionesExcluidasDelAnalisis() = runTest {
        // docs/09 G57: `excludedFromAnalysis` significa «esta no entra en las series que se analizan», y
        // si entrara en la curva de olvido no significaría eso. El filtro es un JOIN con `session`, así
        // que solo se puede comprobar aquí.
        db.sessionDao().insert(session("s1").toEntity())
        db.sessionDao().insert(session("s2", excluida = true).toEntity())
        repo.save(probe("dentro", session = "s1"))
        repo.save(probe("fuera", session = "s2"))
        repo.markCompleted("dentro", at = cita.plusSeconds(60), score = 0.5)
        repo.markCompleted("fuera", at = cita.plusSeconds(120), score = 0.9)

        repo.observeCurvePoints().first().map { it.probe.id } shouldContainExactly listOf("dentro")
    }

    @Test
    fun unaSondaSinSuFilaDeSesionNoLlegaALaCurva() = runTest {
        // `originSessionId` no es clave ajena, como el resto de tablas que apuntan a `session`, así que
        // el JOIN es lo único que las ata: una sonda huérfana —solo posible en una base incoherente— no
        // sale. Queda fijado para que nadie lo descubra echando en falta un punto medido.
        repo.save(probe("huerfana", session = "sin-fila"))
        repo.markCompleted("huerfana", at = cita.plusSeconds(60), score = 0.5)

        repo.observeCurvePoints().first().shouldBeEmpty()
    }

    @Test
    fun unaSondaRespondidaSinNadaQuePuntuarSigueSiendoUnPuntoSinMedir() = runTest {
        // El fallo de P1 que arregla la consulta: descartaba `score IS NULL`, así que esta sonda no
        // estaba en la curva ni en el recuento de las no respondidas —porque sí se respondió— y se caía
        // de la tarjeta sin que nadie dijera «sin medir».
        db.sessionDao().insert(session("s1").toEntity())
        db.sessionDao().insert(session("s2").toEntity())
        repo.save(probe("medida", session = "s1"))
        repo.save(probe("sinMedir", session = "s2"))
        repo.markCompleted("sinMedir", at = cita.plusSeconds(60), score = null)
        repo.markCompleted("medida", at = cita.plusSeconds(120), score = 0.5)

        val puntos = repo.observeCurvePoints().first()

        withClue("el más reciente primero, por `completedAt`") {
            puntos.map { it.probe.id } shouldContainExactly listOf("medida", "sinMedir")
        }
        puntos.first() shouldBe RetentionCurvePoint.Measured(repo.get("medida")!!, 0.5)
        puntos.last() shouldBe RetentionCurvePoint.Unscored(repo.get("sinMedir")!!)
    }

    @Test
    fun unaCitaSinResponderNoEsUnPuntoDeLaCurva() = runTest {
        // Ni siquiera uno «sin medir»: es una cita a la que nadie ha acudido, y contarla como punto
        // sería contar una medida que no existe (docs/06 §7).
        db.sessionDao().insert(session("s1").toEntity())
        repo.save(probe("p1"))
        repo.markNotified("p1", at = cita)

        repo.observeCurvePoints().first().shouldBeEmpty()
    }

    private fun probe(
        id: String,
        session: String = "s1",
        bucket: DelayBucket = DelayBucket.HOURS_24,
        at: Instant = cita,
    ) = RetentionProbeRecord(
        id = id,
        originSessionId = session,
        originBlockId = null,
        scheduledFor = at,
        completedAt = null,
        delayBucket = bucket,
        score = null,
        questionSetId = "qs-$id",
        notifiedAt = null,
    )

    /** La fila de `session` que el `JOIN` de la curva necesita; de ella solo importa [excluida]. */
    private fun session(
        id: String,
        excluida: Boolean = false,
    ) = SessionRecord(
        id = id,
        profileId = "local",
        startedAt = cita.minusSeconds(86_400),
        endedAt = cita.minusSeconds(86_100),
        mode = ReadingMode.RSVP,
        textId = "t1",
        segmentId = null,
        levelId = null,
        plannedBy = SessionOrigin.FREE,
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
        comprehension = null,
        comprehensionCorrected = null,
        effectiveWpm = null,
        scoreFormulaId = "NONE",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 0,
        speedAdjustCount = 0,
        completed = true,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = excluida,
        timingJitterP95Nanos = 0,
        displayRefreshHz = 60f,
        deviceModel = "test",
        appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null),
    )
}
