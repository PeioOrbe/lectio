package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.domain.AdaptiveCommit
import app.lectio.domain.BucketCommit
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** El estado por bucket y el registro de cada ajuste (docs/03 §2.7 y §6), ida y vuelta por Room. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomAdaptiveRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repository: RoomAdaptiveRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repository = RoomAdaptiveRepository(db.adaptiveDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun elEstadoVaPorBucketYSeSustituyeEntero() = runTest {
        repository.get(narrative).shouldBeNull()
        repository.upsert(state)
        repository.get(narrative) shouldBe state
        // otro género del mismo modo es otro bucket: no lo ve
        repository.get(narrative.copy(genreFamily = GenreFamily.INFORMATIVE)).shouldBeNull()
        repository.upsert(state.copy(bucket = paced, currentTargetWpm = 250))
        // el mismo bucket otra vez: una instantánea, no dos filas
        repository.upsert(state.copy(currentTargetWpm = 325, observationCount = 4))
        repository.get(narrative)!!.currentTargetWpm shouldBe 325
        // en un orden fijo, el del nombre guardado: no es un orden con significado, solo uno que no baila
        repository.observeStates().first().map { it.bucket to it.currentTargetWpm } shouldContainExactly
            listOf(paced to 250, narrative to 325)
        // los nulables en su otra forma: meseta con su WPM, tope de fatiga, y sin comprensión aún
        val plateaued = state.copy(plateauDetected = true, plateauWpm = 380, fatigueCap = 290, lastComprehension = null)
        repository.upsert(plateaued)
        repository.get(narrative) shouldBe plateaued
        // el prior es del bucket y vuelve tal cual: el de una línea base no es el de la configuración
        val fromBaseline = plateaued.copy(priorAsymptote = 0.9, priorW50 = 380.0, priorSlope = 75.0)
        repository.upsert(fromBaseline)
        repository.get(narrative) shouldBe fromBaseline
    }

    @Test
    fun elAjusteDeUnaSesionEnUnBucketSeEncuentraPorLosDosYLlevaElWpmDelSondeo() = runTest {
        repository.updateOf("s-u1", narrative).shouldBeNull()
        val probing = update("u1", recordedAt = 1_000).copy(probeNext = true, probeWpm = 500)
        repository.recordUpdate(probing)
        repository.recordUpdate(update("u2", recordedAt = 2_000))
        repository.updateOf("s-u1", narrative) shouldBe probing
        repository.updateOf("s-u2", narrative)!!.probeWpm.shouldBeNull()
        // la misma sesión en otro bucket es otro ajuste, que aquí no existe
        repository.updateOf("s-u1", paced).shouldBeNull()
    }

    @Test
    fun losAjustesDeUnBucketSalenElMasRecientePrimeroYSoloLosSuyos() = runTest {
        repository.updatesOf(narrative, limit = 8).shouldBeEmpty()
        repository.recordUpdate(update("u1", recordedAt = 1_000))
        repository.recordUpdate(update("u3", recordedAt = 3_000))
        repository.recordUpdate(update("u2", recordedAt = 2_000))
        repository.recordUpdate(update("otro", recordedAt = 9_000, bucket = paced))
        repository.updatesOf(narrative, limit = 8).map { it.id } shouldContainExactly listOf("u3", "u2", "u1")
        repository.updatesOf(narrative, limit = 2).map { it.id } shouldContainExactly listOf("u3", "u2")
        repository.observeUpdates(narrative).first().map { it.id } shouldContainExactly listOf("u3", "u2", "u1")
        repository.observeUpdates(paced).first().map { it.id } shouldContainExactly listOf("otro")
        // un ajuste es un registro: no se reescribe
        shouldThrowAny { repository.recordUpdate(update("u1", recordedAt = 5_000)) }
        // y una fila por sesión y bucket lo garantiza la tabla, no el KDoc: cerrar dos veces la
        // misma sesión —la app muere entre guardar y volver— no mete un punto duplicado en la serie
        shouldThrowAny { repository.recordUpdate(update("u1-otra-vez", recordedAt = 6_000).copy(sessionId = "s-u1")) }
        repository.updatesOf(narrative, limit = 8).map { it.id } shouldContainExactly listOf("u3", "u2", "u1")
    }

    @Test
    fun aIgualInstanteMandaElOrdenEnQueSeGuardaron() = runTest {
        // El barrido aplica muchas sesiones seguidas y dos pueden caer en el mismo milisegundo. Los
        // identificadores van a propósito en otro orden alfabético que el de guardado: sin desempate,
        // SQLite podría devolverlos en cualquiera, y el historial de la curva dejaría de ser el de
        // las sesiones.
        listOf("z1", "a2", "m3").forEach { id ->
            repository.recordUpdate(update(id, recordedAt = 1_000).copy(curveActive = true))
        }
        val newestFirst = listOf("m3", "a2", "z1")
        repository.updatesOf(narrative, limit = 8).map { it.id } shouldContainExactly newestFirst
        repository.observedUpdatesOf(narrative, limit = 8).map { it.id } shouldContainExactly newestFirst
        repository.sustainableUpdatesOf(narrative, limit = 8).map { it.id } shouldContainExactly newestFirst
        repository.observeUpdates(narrative).first().map { it.id } shouldContainExactly newestFirst
        repository.updatesOf(narrative, limit = 1).map { it.id } shouldContainExactly listOf("m3")
    }

    @Test
    fun elCierreEscribeElAjusteYElEstadoJuntosONinguno() = runTest {
        repository.commit(state, update("u1", recordedAt = 1_000))
        repository.get(narrative) shouldBe state
        repository.updateOf("s-u1", narrative)!!.id shouldBe "u1"
        // la misma sesión otra vez —la app murió entre guardar y volver—: el índice único rechaza el
        // ajuste y el estado se queda como estaba, no avanzado una segunda vez por la misma sesión
        val advanced = state.copy(observationCount = 4, currentTargetWpm = 315)
        shouldThrowAny {
            repository.commit(advanced, update("u1-otra-vez", recordedAt = 2_000).copy(sessionId = "s-u1"))
        }
        repository.get(narrative) shouldBe state
        repository.updatesOf(narrative, limit = 8).map { it.id } shouldContainExactly listOf("u1")
    }

    @Test
    fun elCierreDeUnaSesionEscribeTodosSusBucketsYSuRachaJuntosONinguno() = runTest {
        val context: Context = ApplicationProvider.getApplicationContext()
        // una base como la del móvil, con el perfil sembrado: la racha va a su fila
        val seeded = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)))
            .build()
        try {
            val repository = RoomAdaptiveRepository(seeded.adaptiveDao())
            val profiles = RoomProfileRepository(seeded.profileDao())
            fun commit(
                session: String,
                vararg buckets: AdaptiveBucket,
                streak: Int = 1,
                profile: String = "local",
            ) = AdaptiveCommit(
                profileId = profile,
                fatigueStreak = streak,
                buckets = buckets.mapIndexed { i, bucket ->
                    BucketCommit(
                        state.copy(bucket = bucket, observationCount = 10 + i),
                        update("$session-$i", recordedAt = 1_000).copy(sessionId = session, bucket = bucket),
                    )
                },
            )

            repository.commitSession(commit("s1", narrative, paced))
            repository.get(narrative)!!.observationCount shouldBe 10
            repository.get(paced)!!.observationCount shouldBe 11
            repository.updateOf("s1", narrative)!!.id shouldBe "s1-0"
            repository.updateOf("s1", paced)!!.id shouldBe "s1-1"
            profiles.get("local")!!.fatigueStreak shouldBe 1

            // la segunda sesión choca en su segundo bucket —ya tenía ajuste en él—: no queda el primero,
            // ni su estado, ni la racha
            repository.recordUpdate(update("antes", recordedAt = 2_000).copy(sessionId = "s2", bucket = paced))
            val other = narrative.copy(genreFamily = GenreFamily.INFORMATIVE)
            shouldThrowAny { repository.commitSession(commit("s2", other, paced, streak = 2)) }
            repository.updateOf("s2", other).shouldBeNull()
            repository.get(other).shouldBeNull()
            repository.get(paced)!!.observationCount shouldBe 11
            profiles.get("local")!!.fatigueStreak shouldBe 1

            // sin fila del perfil, tampoco
            val nobody = other.copy(profileId = "nadie")
            shouldThrowAny { repository.commitSession(commit("s3", nobody, profile = "nadie")) }
            repository.updateOf("s3", nobody).shouldBeNull()
            repository.get(nobody).shouldBeNull()
        } finally {
            seeded.close()
        }
    }

    @Test
    fun elHistorialVistoYLaSerieDeLaMesetaSalenFiltradosDeLaBase() = runTest {
        // seis filas del bucket: dos sin observación —la segunda con la curva activa y la sostenible
        // que arrastra el estado, como deja una sesión sin medir—, una por reglas, una con la curva
        // activa y el objetivo inalcanzable, y dos que dejan punto en la serie
        val unobserved = update("u1", recordedAt = 1_000).copy(observedWpm = null, observationWeight = 0.0)
        val byRules = update("u2", recordedAt = 2_000)
        val unreachable = update("u3", recordedAt = 3_000)
            .copy(curveActive = true, sustainableWpm = null, sustainableWpmError = null)
        val point1 = update("u4", recordedAt = 4_000).copy(curveActive = true)
        val unobserved2 = update("u5", recordedAt = 5_000)
            .copy(observedWpm = null, observationWeight = 0.0, curveActive = true)
        val point2 = update("u6", recordedAt = 6_000).copy(curveActive = true)
        listOf(unobserved, byRules, unreachable, point1, unobserved2, point2).forEach { repository.recordUpdate(it) }
        repository.recordUpdate(update("otro", recordedAt = 9_000, bucket = paced).copy(curveActive = true))

        repository.observedUpdatesOf(narrative, limit = 8).map { it.id } shouldContainExactly
            listOf("u6", "u4", "u3", "u2")
        repository.observedUpdatesOf(narrative, limit = 2).map { it.id } shouldContainExactly listOf("u6", "u4")
        repository.sustainableUpdatesOf(narrative, limit = 8).map { it.id } shouldContainExactly listOf("u6", "u4")
        repository.sustainableUpdatesOf(narrative, limit = 1).map { it.id } shouldContainExactly listOf("u6")
        repository.sustainableUpdatesOf(paced, limit = 8).map { it.id } shouldContainExactly listOf("otro")
    }

    @Test
    fun unaSesionSinObservacionSeGuardaConSusNulosYVuelveIgual() = runTest {
        // sin comprensión medida no hay observación: los cinco observados a null y peso cero
        val unobserved = update("u1", recordedAt = 1_000).copy(
            observedWpm = null,
            observedComprehensionRaw = null,
            observedComprehensionCorrected = null,
            sustainableWpm = null,
            sustainableWpmError = null,
            observationWeight = 0.0,
            reason = "NO_OBSERVATION",
            targetAfter = 300,
        )
        repository.recordUpdate(unobserved)
        repository.updatesOf(narrative, limit = 1).single() shouldBe unobserved
    }

    @Test
    fun losConsejosVanYVuelvenComoListaYElVacioEsVacio() = runTest {
        val advised = update("u1", recordedAt = 1_000).copy(
            fatigueAdvice = listOf("SLOW_DOWN", "SHORTER_SESSION"),
            plateauAdvice = emptyList(),
        )
        repository.recordUpdate(advised)
        repository.updatesOf(narrative, limit = 1).single() shouldBe advised
        // un consejo no es un nombre de enum si lleva coma o está vacío: se rechaza antes de guardarlo
        shouldThrowAny { repository.recordUpdate(update("u2", recordedAt = 2_000).copy(plateauAdvice = listOf("a,b"))) }
        shouldThrowAny { repository.recordUpdate(update("u3", recordedAt = 3_000).copy(fatigueAdvice = listOf(""))) }
    }

    private val narrative = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.NARRATIVE)
    private val paced = AdaptiveBucket("local", ModeFamily.PACED_PAGE, GenreFamily.NARRATIVE)

    private val state = AdaptiveStateRecord(
        bucket = narrative, priorAsymptote = 0.92, priorW50 = 420.0, priorSlope = 90.0,
        w50 = 410.0, slope = 0.012, asymptote = 0.93, fitConfidence = 0.4, observationCount = 3,
        currentTargetWpm = 300, sustainableWpm = 335, sustainableWpmError = 38, plateauDetected = false,
        plateauWpm = null, lastComprehension = 0.85, consecutiveHighComprehension = 1, consecutiveLowComprehension = 0,
        sessionsSinceProbe = 2, fatigueCap = null, updatedAt = Instant.ofEpochMilli(7_000),
    )

    private fun update(
        id: String,
        recordedAt: Long,
        bucket: AdaptiveBucket = narrative,
    ) = AdaptiveUpdateRecord(
        id = id, sessionId = "s-$id", bucket = bucket, observedWpm = 298.0, observedComprehensionRaw = 0.85,
        observedComprehensionCorrected = 0.8, observationWeight = 1.0, reason = "CONSECUTIVE_HIGH", targetBefore = 300,
        targetAfter = 315, sustainableWpm = 335, sustainableWpmError = 38, fitConfidence = 0.4, observationCount = 3,
        curveActive = false, plateauDetected = false, probeNext = false, probeWpm = null, fatigueAdvice = emptyList(),
        plateauAdvice = emptyList(), recordedAt = Instant.ofEpochMilli(recordedAt),
    )
}
