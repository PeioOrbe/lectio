package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.database.entity.BodyWeightEntity
import app.lectio.core.database.entity.StrengthDoubtEntity
import app.lectio.core.database.entity.StrengthRepEntity
import app.lectio.core.database.entity.StrengthSessionDetail
import app.lectio.core.database.entity.StrengthSessionEntity
import app.lectio.core.database.entity.StrengthSetEntity
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * `strength.db` (fase 12, docs/03 §7), sin la base de la lectura al lado (G701): las cascadas desde la sesión y
 * desde la serie, la sustitución de las series que deja las dudas (G714), el puesto único de una serie, la última
 * actividad para la copia diaria (G712), la restauración que no reescribe nada (G724), el congelado con sus discos,
 * que vuelve igual, y las consultas de la capa B (contrato de la capa B, §4.6): las abiertas, las últimas y las tres
 * escrituras puntuales, que cambian sus columnas y ninguna más. Y las de la sesión en vivo (capa D, G759): cada serie
 * entera o nada con el analizador solo la primera vez (G722), las dudas pendientes y su cierre, «poco fiable» y el
 * registro definitivo, que no pisa el analizador que había. Y las de lo que queda de una sesión (capa E, G769): cada
 * sesión con lo suyo en una sola lectura, que se refresca entera al sustituir las series, las que quedan por ordenar, y
 * el clip de una serie y el borrado del vídeo, puntuales. Y lo que dejó la revisión de la fase: una respuesta escribe
 * solo lo suyo y no borra el clip (L1-1), y las cerradas pendientes de subir, para dar por perdidas las que ya no
 * tienen grabación (L5-3).
 */
// un test por consulta del DAO de la fuerza, con la base de verdad en memoria: partirlo separaría su montaje
@Suppress("LargeClass")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StrengthDaoTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: StrengthDatabase
    private val dao get() = db.strengthDao()

    @Before
    fun open() {
        db = inMemory()
    }

    @After
    fun close() = db.close()

    @Test
    fun borrarUnaSesionSeLlevaSusSeriesSusRepsYSusDudas() = runTest {
        dao.insertSession(sessionRow("s1"))
        dao.insertSession(sessionRow("s2", startedAt = at(DAY)))
        dao.replaceSets("s1", listOf(setRow("s1", 0), setRow("s1", 1)), repRows("s1-0", 3) + repRows("s1-1", 2))
        dao.replaceSets("s2", listOf(setRow("s2", 0)), repRows("s2-0", 4))
        dao.insertDoubt(doubtRow("d1", "s1", setId = "s1-1"))
        dao.insertDoubt(doubtRow("d2", "s2", setId = "s2-0"))

        // El DAO no borra sesiones, a propósito (regla 3): se borra a mano para probar las claves ajenas.
        db.openHelper.writableDatabase.delete("strength_session", "id = ?", arrayOf("s1")) shouldBe 1

        dao.session("s1").shouldBeNull()
        dao.setsOf("s1").shouldBeEmpty()
        dao.repsOf("s1-0").shouldBeEmpty()
        dao.repsOf("s1-1").shouldBeEmpty()
        dao.doubtsOf("s1").shouldBeEmpty()
        withClue("la otra sesión no se toca") {
            dao.setsOf("s2").map { it.id } shouldContainExactly listOf("s2-0")
            dao.repsOf("s2-0").map { it.repIndex } shouldContainExactly listOf(0, 1, 2, 3)
            dao.doubtsOf("s2").map { it.id } shouldContainExactly listOf("d2")
        }
    }

    @Test
    fun sustituirLasSeriesSeLlevaLasViejasConSusRepsYDejaLasDudas() = runTest {
        dao.insertSession(sessionRow("s1"))
        dao.replaceSets("s1", listOf(setRow("s1", 0), setRow("s1", 1)), repRows("s1-0", 3) + repRows("s1-1", 2))
        val answered = doubtRow("d1", "s1", setId = "s1-1", askedAt = at(20), answeredAt = at(21))
        val reasked = doubtRow("d2", "s1", setId = "s1-1", askedAt = at(80))
            .copy(moment = DoubtMoment.END, reaskOf = "d1")
        dao.insertDoubt(answered)
        dao.insertDoubt(reasked)

        // La pasada del fichero: otras series, con otros ids, dadas fuera de orden, y sus reps también.
        val definitive = listOf(setRow("s1", 1, id = "f-1"), setRow("s1", 0, id = "f-0"))
        val definitiveReps = listOf(repRow("f-0", 2), repRow("f-0", 0), repRow("f-1", 0), repRow("f-0", 1))
        dao.replaceSets("s1", definitive, definitiveReps)

        dao.setsOf("s1").map { it.id } shouldContainExactly listOf("f-0", "f-1")
        dao.repsOf("f-0").map { it.repIndex } shouldContainExactly listOf(0, 1, 2)
        dao.repsOf("f-1").map { it.repIndex } shouldContainExactly listOf(0)
        withClue("las reps de las series sustituidas caen con ellas") {
            dao.repsOf("s1-0").shouldBeEmpty()
            dao.repsOf("s1-1").shouldBeEmpty()
        }
        withClue("lo que el usuario contestó se queda, con el id de una serie que ya no existe (G714)") {
            dao.doubtsOf("s1") shouldContainExactly listOf(answered, reasked)
        }
        withClue("una duda puede nombrar una serie o una duda que no están: no son claves ajenas") {
            val stray = doubtRow("d3", "s1", setId = "no-esta", askedAt = at(90)).copy(reaskOf = "tampoco")
            dao.insertDoubt(stray)
            dao.doubtsOf("s1") shouldContainExactly listOf(answered, reasked, stray)
        }
        withClue("unas series de otra sesión, o unas reps de otras series, no se escriben y no se borra nada") {
            shouldThrow<IllegalArgumentException> { dao.replaceSets("s1", listOf(setRow("s2", 0)), emptyList()) }
            shouldThrow<IllegalArgumentException> {
                dao.replaceSets("s1", listOf(setRow("s1", 0, id = "g-0")), listOf(repRow("f-1", 1)))
            }
            dao.setsOf("s1").map { it.id } shouldContainExactly listOf("f-0", "f-1")
        }
    }

    @Test
    fun unaSesionNoTieneDosSeriesEnElMismoPuesto() = runTest {
        dao.insertSession(sessionRow("s1"))
        dao.replaceSets("s1", listOf(setRow("s1", 0)), repRows("s1-0", 3))

        withClue("la sustitución falla entera y deja lo que había, reps incluidas") {
            val twins = listOf(setRow("s1", 0, id = "a"), setRow("s1", 0, id = "b"))
            shouldThrow<SQLiteConstraintException> { dao.replaceSets("s1", twins, emptyList()) }
            dao.setsOf("s1").map { it.id } shouldContainExactly listOf("s1-0")
            dao.repsOf("s1-0").map { it.repIndex } shouldContainExactly listOf(0, 1, 2)
        }
        withClue("y desde una copia, el puesto ocupado cuenta como una fila que ya estaba") {
            dao.restoreSets(listOf(setRow("s1", 0, id = "de-la-copia"))) shouldContainExactly listOf(-1L)
            dao.setsOf("s1").map { it.id } shouldContainExactly listOf("s1-0")
        }
    }

    /**
     * Cada fecha, en una base nueva, como la más reciente y con las demás más viejas o nulas: si una faltara en la
     * consulta, saldría otra. El último caso escribe la más reciente primero, para que «la última escrita» no pase
     * por «la más reciente».
     */
    @Test
    fun laUltimaActividadEsNulaSinDatosYSiNoLaMasRecienteDeLasCincoFechas() = runTest {
        dao.latestActivityAt().shouldBeNull()

        activityCases.forEach { example ->
            val fresh = inMemory()
            try {
                example.write(fresh.strengthDao())
                withClue(example.source) { fresh.strengthDao().latestActivityAt() shouldBe example.expected }
            } finally {
                fresh.close()
            }
        }
    }

    @Test
    fun restaurarNoReescribeLoQueYaEstaYDevuelveMenosUnoPorCadaFila() = runTest {
        val session = sessionRow("s1")
        val sets = listOf(setRow("s1", 0))
        val reps = repRows("s1-0", 2)
        val doubt = doubtRow("d1", "s1", setId = "s1-0", askedAt = at(20))
        val weight = bodyWeightRow("p1", recordedAt = at(0))
        dao.insertSession(session)
        dao.replaceSets("s1", sets, reps)
        dao.insertDoubt(doubt)
        dao.insertBodyWeight(weight)

        // La copia trae las mismas filas, cambiadas —la sesión, ya definitiva—, y una nueva en cada tabla.
        val newerSession = session.closedAt(at(60))
            .copy(registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = at(90))
        val laterWeight = bodyWeightRow("p2", recordedAt = at(DAY))
        val restored = listOf(
            dao.restoreSessions(listOf(newerSession, sessionRow("s2", startedAt = at(DAY)))),
            dao.restoreSets(listOf(sets[0].copy(repCount = 9), setRow("s2", 0))),
            dao.restoreReps(listOf(reps[0].copy(confidence = 0.1), repRow("s2-0", 0))),
            dao.restoreDoubts(listOf(doubt.copy(answer = "7"), doubtRow("d2", "s2", setId = "s2-0"))),
            dao.restoreBodyWeights(listOf(weight.copy(kg = 99.0), laterWeight)),
        )

        withClue("en cada tabla, -1 por la fila que ya estaba y su rowId por la nueva") {
            restored.map { it.written() } shouldContainExactly List(restored.size) { listOf(false, true) }
        }
        withClue("lo que ya estaba no se reescribe, aunque la copia lo traiga más nuevo (G724)") {
            dao.session("s1") shouldBe session
            dao.setsOf("s1") shouldContainExactly sets
            dao.repsOf("s1-0") shouldContainExactly reps
            dao.doubtsOf("s1") shouldContainExactly listOf(doubt)
            dao.observeBodyWeights().first() shouldContainExactly listOf(laterWeight, weight)
        }
        withClue("lo nuevo entra con su sesión") {
            dao.sessionIds().toSet() shouldBe setOf("s1", "s2")
            dao.setsOf("s2").map { it.id } shouldContainExactly listOf("s2-0")
            dao.repsOf("s2-0").map { it.repIndex } shouldContainExactly listOf(0)
            dao.doubtsOf("s2").map { it.id } shouldContainExactly listOf("d2")
        }
        withClue("una fila cuya sesión no está no se salta: la clave ajena la rechaza") {
            shouldThrow<SQLiteConstraintException> { dao.restoreSets(listOf(setRow("nadie", 0))) }
            shouldThrow<SQLiteConstraintException> {
                dao.restoreDoubts(listOf(doubtRow("d3", "nadie", setId = null)))
            }
        }
    }

    @Test
    fun elCongeladoYSusDiscosVuelvenIgualesConSusNulos() = runTest {
        val open = sessionRow("abierta")
        val full = fullSessionRow("completa")
        dao.insertSession(open)
        dao.insertSession(full)

        dao.session("abierta") shouldBe open
        dao.session("completa") shouldBe full
        dao.session("completa")!!.config.discs shouldContainExactly DISCS

        withClue("y al actualizarla") {
            val closed = open.closedAt(at(45))
            dao.updateSession(closed) shouldBe 1
            dao.session("abierta") shouldBe closed
            dao.updateSession(sessionRow("nadie")) shouldBe 0
        }
        withClue("y una duda, al contestarla") {
            val asked = doubtRow("d1", "completa", setId = null, askedAt = at(30))
            dao.insertDoubt(asked)
            val answered = asked.copy(answer = "6", outcome = DoubtOutcome.CORRECTED, answeredAt = at(31))
            dao.updateDoubt(answered) shouldBe 1
            dao.doubtsOf("completa") shouldContainExactly listOf(answered)
        }
    }

    /**
     * La columna `cfg_discs` tiene una forma, y es esta: la lista en JSON con los nulos escritos. Lo que no tiene
     * esa forma hace fallar la lectura, en vez de dar un disco con valores que no puso nadie (docs/00 P1).
     */
    @Test
    fun unInventarioIlegibleHaceFallarLaLecturaEnVezDeInventarDiscos() {
        val converters = StrengthConverters()
        val unnamed = DiscSpec(
            weightKg = 5.0,
            count = 2,
            colorName = "",
            colorArgb = null,
            diameterMm = null,
            thicknessMm = null,
        )
        converters.discsToJson(listOf(unnamed)) shouldBe UNNAMED_DISC_JSON
        converters.jsonToDiscs(UNNAMED_DISC_JSON) shouldContainExactly listOf(unnamed)
        converters.jsonToDiscs(converters.discsToJson(DISCS)) shouldContainExactly DISCS

        withClue("un campo que falta no se rellena") {
            shouldThrow<SerializationException> {
                converters.jsonToDiscs(UNNAMED_DISC_JSON.replace(",\"thicknessMm\":null", ""))
            }
        }
        withClue("una clave que no conoce no se salta") {
            shouldThrow<SerializationException> {
                converters.jsonToDiscs(UNNAMED_DISC_JSON.replace("}]", ",\"brand\":\"Eleiko\"}]"))
            }
        }
        withClue("un nulo donde no cabe no se convierte en un cero") {
            shouldThrow<SerializationException> {
                converters.jsonToDiscs(UNNAMED_DISC_JSON.replace("\"count\":2", "\"count\":null"))
            }
        }
    }

    @Test
    fun lasSesionesYLosPesosSeObservanDelMasRecienteAlMasAntiguo() = runTest {
        dao.insertSession(sessionRow("lunes", startedAt = at(0)))
        dao.insertSession(sessionRow("miércoles", startedAt = at(2 * DAY)))
        dao.insertSession(sessionRow("martes", startedAt = at(DAY)))
        dao.insertBodyWeight(bodyWeightRow("peso-martes", recordedAt = at(DAY)))
        dao.insertBodyWeight(bodyWeightRow("peso-lunes", recordedAt = at(0)))

        dao.observeSessions().first().map { it.id } shouldContainExactly listOf("miércoles", "martes", "lunes")
        dao.observeBodyWeights().first().map { it.id } shouldContainExactly listOf("peso-martes", "peso-lunes")
    }

    /**
     * Las escrituras de la capa B son puntuales (contrato de la capa B, §4.6): la grabación —los cortes, el cierre— y
     * la subida —su estado y sus intentos— escriben la misma fila a la vez, y cada una cambia sus columnas y ninguna
     * más. Cada escritura lleva valores distintos de los de las otras, para que una columna escrita de más saliera con
     * el valor equivocado.
     */
    @Test
    fun lasEscriturasPuntualesCambianSusColumnasYNingunaMas() = runTest {
        val open = sessionRow("s1")
        val other = sessionRow("s2", startedAt = at(DAY))
        dao.insertSession(open)
        dao.insertSession(other)

        dao.setLiveGapCount("s1", 3) shouldBe 1
        dao.finish(
            id = "s1",
            endedAt = at(60),
            endReason = StrengthEndReason.INTERRUPTED_CAMERA,
            recordedDurationMicros = 3_581_400_000L,
            uploadState = StrengthUploadState.PENDING,
        ) shouldBe 1
        val finished = open.copy(
            liveGapCount = 3,
            endedAt = at(60),
            endReason = StrengthEndReason.INTERRUPTED_CAMERA,
            recordedDurationMicros = 3_581_400_000L,
            uploadState = StrengthUploadState.PENDING,
        )
        withClue("el cierre no toca los cortes") { dao.session("s1") shouldBe finished }

        dao.setUpload(
            id = "s1",
            state = StrengthUploadState.DONE,
            attempts = 2,
            lastError = "mismatch",
            lastAttemptAt = at(90),
        ) shouldBe 1
        val uploaded = finished.copy(
            uploadState = StrengthUploadState.DONE,
            uploadAttempts = 2,
            uploadLastError = "mismatch",
            uploadLastAttemptAt = at(90),
        )
        withClue("la subida no toca el cierre ni los cortes") { dao.session("s1") shouldBe uploaded }

        dao.setLiveGapCount("s1", 4) shouldBe 1
        withClue("los cortes no tocan la subida ni el cierre") {
            dao.session("s1") shouldBe uploaded.copy(liveGapCount = 4)
        }
        withClue("la otra sesión no se toca") { dao.session("s2") shouldBe other }
        withClue("una sesión que no está no cambia nada, y el 0 lo dice") {
            dao.setLiveGapCount("nadie", 1) shouldBe 0
            dao.finish("nadie", at(1), StrengthEndReason.USER_STOPPED, null, StrengthUploadState.PENDING) shouldBe 0
            dao.setUpload("nadie", StrengthUploadState.LOST, 1, "no_file", at(1)) shouldBe 0
            dao.session("nadie").shouldBeNull()
        }
    }

    /** Lo que se escribe nulo queda nulo: una duración sin medir o una subida sin fallo no se rellenan con nada. */
    @Test
    fun losNulosDelCierreYDeLaSubidaSeEscribenNulos() = runTest {
        val full = fullSessionRow("completa")
        dao.insertSession(full)

        dao.finish(
            id = "completa",
            endedAt = at(80),
            endReason = StrengthEndReason.INTERRUPTED_PROCESS,
            recordedDurationMicros = null,
            uploadState = StrengthUploadState.PENDING,
        ) shouldBe 1
        dao.setUpload(
            id = "completa",
            state = StrengthUploadState.LOST,
            attempts = 3,
            lastError = null,
            lastAttemptAt = null,
        ) shouldBe 1

        dao.session("completa") shouldBe full.copy(
            endedAt = at(80),
            endReason = StrengthEndReason.INTERRUPTED_PROCESS,
            recordedDurationMicros = null,
            uploadState = StrengthUploadState.LOST,
            uploadLastError = null,
            uploadLastAttemptAt = null,
        )
    }

    /**
     * Las abiertas, de la más antigua a la más reciente, que es el orden en que se cierran las que dejó un proceso
     * muerto; las últimas, al revés y con su tope, como la lista de la sección. Las dos con un orden total: dos
     * sesiones que empiezan en el mismo instante salen siempre en el mismo orden, por su id.
     */
    @Test
    fun lasAbiertasVanDeLaMasAntiguaALaMasRecienteYLasUltimasAlReves() = runTest {
        dao.insertSession(sessionRow("lunes", startedAt = at(0)))
        dao.insertSession(sessionRow("jueves", startedAt = at(3 * DAY)))
        dao.insertSession(sessionRow("martes", startedAt = at(DAY)).closedAt(at(DAY + 60)))
        dao.insertSession(sessionRow("miércoles", startedAt = at(2 * DAY)))

        dao.openSessions().map { it.id } shouldContainExactly listOf("lunes", "miércoles", "jueves")
        dao.observeRecent(2).first().map { it.id } shouldContainExactly listOf("jueves", "miércoles")
        dao.observeRecent(10).first().map { it.id } shouldContainExactly
            listOf("jueves", "miércoles", "martes", "lunes")
        dao.observeRecent(0).first().shouldBeEmpty()

        withClue("cerrar una la saca de las abiertas, y las últimas la enseñan cerrada") {
            dao.finish("lunes", at(90), StrengthEndReason.INTERRUPTED_PROCESS, null, StrengthUploadState.LOST)
            dao.openSessions().map { it.id } shouldContainExactly listOf("miércoles", "jueves")
            dao.observeRecent(4).first().last().endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
        }
        withClue("dos del mismo instante, por su id") {
            dao.insertSession(sessionRow("b", startedAt = at(5 * DAY)))
            dao.insertSession(sessionRow("a", startedAt = at(5 * DAY)))
            dao.observeRecent(2).first().map { it.id } shouldContainExactly listOf("b", "a")
            dao.openSessions().map { it.id }.takeLast(2) shouldContainExactly listOf("a", "b")
        }
    }

    /**
     * La sesión en vivo escribe cada serie al cerrarse (capa D, G759): la serie, sus reps y sus dudas juntas, y el
     * analizador de la sesión con la primera, que es el que dio todas (G722). La segunda no lo cambia aunque traiga
     * otro, y de la sesión no se toca nada más.
     */
    @Test
    fun cerrarUnaSerieEscribeSusRepsYSusDudasYElAnalizadorSoloConLaPrimera() = runTest {
        val open = sessionRow("s1")
        val other = sessionRow("s2", startedAt = at(DAY))
        dao.insertSession(open)
        dao.insertSession(other)
        val first = setRow("s1", 0)
        val doubts = listOf(liveDoubtRow("d1", first, DoubtKind.EXERCISE), liveDoubtRow("d2", first, DoubtKind.REPS))

        dao.closeSet(first, repRows(first.id, 3), doubts, ANALYZER, THRESHOLDS)

        dao.setsOf("s1") shouldContainExactly listOf(first)
        dao.repsOf(first.id) shouldContainExactly repRows(first.id, 3)
        dao.doubtsOf("s1") shouldContainExactly doubts
        dao.session("s1") shouldBe open.copy(analyzerId = ANALYZER, analyzerThresholdsHash = THRESHOLDS)

        val second = setRow("s1", 1)
        dao.closeSet(second, repRows(second.id, 2), emptyList(), "replay/16592c4a17e2", "replay")

        dao.setsOf("s1") shouldContainExactly listOf(first, second)
        dao.repsOf(second.id) shouldContainExactly repRows(second.id, 2)
        withClue("el analizador de la primera se queda: es el que dio las series que hay (G722)") {
            dao.session("s1") shouldBe open.copy(analyzerId = ANALYZER, analyzerThresholdsHash = THRESHOLDS)
        }
        withClue("la otra sesión no se toca") { dao.session("s2") shouldBe other }
    }

    @Test
    fun unaSerieQueNoSeEscribeEnteraNoDejaNadaAMedias() = runTest {
        dao.insertSession(sessionRow("s1"))
        val earlier = doubtRow("d1", "s1", setId = null)
        dao.insertDoubt(earlier)
        val set = setRow("s1", 0)

        withClue("una duda que choca con otra deshace la serie y sus reps, ya escritas, y no pone el analizador") {
            shouldThrow<SQLiteConstraintException> {
                dao.closeSet(set, repRows(set.id, 3), listOf(liveDoubtRow("d1", set, DoubtKind.REPS)), "a", "h")
            }
            dao.setsOf("s1").shouldBeEmpty()
            dao.repsOf(set.id).shouldBeEmpty()
            dao.doubtsOf("s1") shouldContainExactly listOf(earlier)
            dao.session("s1")?.analyzerId.shouldBeNull()
        }
        withClue("una rep repetida, igual") {
            shouldThrow<SQLiteConstraintException> {
                dao.closeSet(set, repRows(set.id, 2) + repRow(set.id, 1), emptyList(), "a", "h")
            }
            dao.setsOf("s1").shouldBeEmpty()
        }
        withClue("una serie de una sesión que no está: la clave ajena la rechaza") {
            shouldThrow<SQLiteConstraintException> {
                dao.closeSet(setRow("nadie", 0), emptyList(), emptyList(), "a", "h")
            }
        }
        withClue("unas reps o unas dudas que no son de la serie se rechazan antes de escribir") {
            shouldThrow<IllegalArgumentException> { dao.closeSet(set, repRows("otra", 1), emptyList(), "a", "h") }
            listOf(
                liveDoubtRow("d2", setRow("s1", 1), DoubtKind.REPS),
                liveDoubtRow("d2", set, DoubtKind.REPS).copy(sessionId = "s2"),
                liveDoubtRow("d2", set, DoubtKind.REPS).copy(setStartMicros = set.startMicros + 1),
            ).forEach { stranger ->
                shouldThrow<IllegalArgumentException> { dao.closeSet(set, emptyList(), listOf(stranger), "a", "h") }
            }
            dao.setsOf("s1").shouldBeEmpty()
            dao.session("s1")?.analyzerId.shouldBeNull()
        }
        withClue("y entra entera cuando está bien") {
            dao.closeSet(set, repRows(set.id, 3), emptyList(), "a", "h")
            dao.setsOf("s1") shouldContainExactly listOf(set)
            dao.repsOf(set.id) shouldContainExactly repRows(set.id, 3)
        }
    }

    /**
     * Las pendientes de una sesión, en un orden estable —por el inicio de su serie, y luego por id—, y las sesiones
     * que tienen alguna, cada una una vez y de la más antigua a la más reciente. Cerrarlas las deja `UNANSWERED` sin
     * tocar nada más de ellas —ni cuándo se enseñaron—, ni las ya contestadas o que habían dejado de tener sentido.
     */
    @Test
    fun lasPendientesSeLeenSeCierranSinContestarYDicenDeQueSesionesSon() = runTest {
        dao.insertSession(sessionRow("lunes", startedAt = at(0)))
        dao.insertSession(sessionRow("martes", startedAt = at(DAY)))
        dao.insertSession(sessionRow("miércoles", startedAt = at(2 * DAY)))
        val late = doubtRow("d1", "martes", setId = "martes-1", askedAt = at(DAY + 3))
        val early = doubtRow("d2", "martes", setId = "martes-0").copy(setStartMicros = 0L)
        val answered = doubtRow("d3", "martes", setId = "martes-0", askedAt = at(DAY + 5), answeredAt = at(DAY + 6))
        val moot = doubtRow("d4", "martes", setId = "martes-0").copy(setStartMicros = 0L, outcome = DoubtOutcome.MOOT)
        val monday = doubtRow("d5", "lunes", setId = "lunes-0")
        val wednesday =
            doubtRow("d6", "miércoles", setId = null, askedAt = at(2 * DAY + 1), answeredAt = at(2 * DAY + 2))
        listOf(late, early, answered, moot, monday, wednesday).forEach { dao.insertDoubt(it) }

        dao.pendingDoubtsOf("martes") shouldContainExactly listOf(early, late)
        withClue("cada sesión una vez, aunque tenga dos, y la que no tiene ninguna no sale") {
            dao.sessionsWithPendingDoubts() shouldContainExactly listOf("lunes", "martes")
        }

        dao.closePendingDoubts("martes") shouldBe 2

        val unanswered = { doubt: StrengthDoubtEntity -> doubt.copy(outcome = DoubtOutcome.UNANSWERED) }
        dao.pendingDoubtsOf("martes").shouldBeEmpty()
        withClue("sin contestar, con lo demás como estaba; las contestadas y las de MOOT no se tocan") {
            dao.doubtsOf("martes") shouldContainExactly listOf(unanswered(early), moot, unanswered(late), answered)
        }
        dao.sessionsWithPendingDoubts() shouldContainExactly listOf("lunes")
        withClue("otra vez no cierra nada, la de otra sesión sigue pendiente y una sesión que no está da 0") {
            dao.closePendingDoubts("martes") shouldBe 0
            dao.pendingDoubtsOf("lunes") shouldContainExactly listOf(monday)
            dao.closePendingDoubts("nadie") shouldBe 0
        }
    }

    @Test
    fun unaRespuestaReescribeSuSerieYPocoFiableSoloTocaSuColumna() = runTest {
        val open = sessionRow("s1")
        dao.insertSession(open)
        val set = setRow("s1", 0)
        dao.closeSet(set, repRows(set.id, 5), emptyList(), ANALYZER, THRESHOLDS)

        val corrected = set.copy(repCount = 6, repCountOrigin = FieldOrigin.CORRECTED)
        dao.answer(corrected) shouldBe 1

        dao.setsOf("s1") shouldContainExactly listOf(corrected)
        withClue("sus reps no se tocan") { dao.repsOf(set.id) shouldContainExactly repRows(set.id, 5) }
        withClue("una serie que no está no cambia nada, y el 0 lo dice") {
            dao.answer(setRow("s1", 1)) shouldBe 0
            dao.setsOf("s1") shouldContainExactly listOf(corrected)
        }

        dao.setUnreliable("s1") shouldBe 1
        val analyzed = open.copy(analyzerId = ANALYZER, analyzerThresholdsHash = THRESHOLDS)
        dao.session("s1") shouldBe analyzed.copy(unreliable = true)
        dao.setUnreliable("nadie") shouldBe 0
    }

    /**
     * Una respuesta escribe las nueve columnas que puede cambiar (`AnswerRules`) y ninguna más (L1-1): el clip que la
     * pasada de las definitivas guardó antes se queda, aunque la serie que trae la respuesta —la copia en memoria de la
     * sesión en vivo, que nació sin clip— lo tenga nulo. Antes era la fila entera, y el clip se perdía para siempre.
     * La respuesta trae también otros instantes, otras reps detectadas y otras confianzas, para que una columna escrita
     * de más saliera con el valor equivocado.
     */
    @Test
    fun unaRespuestaDespuesDeGuardarElClipNoLoBorraNiTocaLoQueNoEsSuyo() = runTest {
        dao.insertSession(sessionRow("s1"))
        val set = setRow("s1", 0)
        dao.closeSet(set, repRows(set.id, 5), emptyList(), ANALYZER, THRESHOLDS)
        val clip = "20261016_080000-serie-01.mp4"
        dao.setClip(set.id, clip, "ef".repeat(32)) shouldBe 1

        // De dominadas a sentadilla, con la carga leída y todo lo demás de la copia en memoria cambiado.
        val fromMemory = set.copy(
            exercise = StrengthExercise.PULL_UP,
            exerciseOrigin = FieldOrigin.CORRECTED,
            exerciseConfidence = 0.11,
            startMicros = set.startMicros + 1,
            endMicros = set.endMicros + 1,
            detectedRepCount = 9,
            repCount = 4,
            repCountOrigin = FieldOrigin.CONFIRMED,
            repCountConfidence = 0.12,
            loadKg = null,
            loadOrigin = LoadOrigin.BODY_WEIGHT,
            detectedLoadKg = null,
            loadConfidence = null,
            discsRead = null,
            clipName = null,
            clipSha256 = null,
        )
        dao.answer(fromMemory) shouldBe 1

        withClue("lo de la respuesta, cambiado; el clip, los instantes, las reps detectadas y las confianzas, no") {
            dao.setsOf("s1") shouldContainExactly listOf(
                set.copy(
                    exercise = StrengthExercise.PULL_UP,
                    exerciseOrigin = FieldOrigin.CORRECTED,
                    repCount = 4,
                    repCountOrigin = FieldOrigin.CONFIRMED,
                    loadKg = null,
                    loadOrigin = LoadOrigin.BODY_WEIGHT,
                    detectedLoadKg = null,
                    loadConfidence = null,
                    discsRead = null,
                    clipName = clip,
                    clipSha256 = "ef".repeat(32),
                ),
            )
        }
    }

    /**
     * Una respuesta y su tramo arrastrado (capa C2a) se escriben juntas (`answerSets`, en una transacción): de cada
     * serie, sus nueve columnas, y el clip de una se queda; una que no está no se crea. Y una serie arrastrada
     * (`CARRIED`) vuelve igual: es un valor más del enum, guardado por su nombre en una columna de texto, sin tocar el
     * esquema de la v1.
     */
    @Test
    fun unaRespuestaYSuTramoSeEscribenJuntosYUnaArrastradaVuelveIgual() = runTest {
        dao.insertSession(sessionRow("s1"))
        val root = setRow("s1", 0).copy(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED)
        val carried = setRow("s1", 1).copy(loadKg = null, loadOrigin = LoadOrigin.CARRIED, loadConfidence = 0.99)
        dao.closeSet(root, repRows(root.id, 5), emptyList(), ANALYZER, THRESHOLDS)
        dao.closeSet(carried, repRows(carried.id, 5), emptyList(), ANALYZER, THRESHOLDS)
        withClue("la arrastrada vuelve igual, con su origen") {
            dao.setsOf("s1") shouldContainExactly listOf(root, carried)
        }
        dao.setClip(carried.id, "20261021_180000-serie-02.mp4", "ab".repeat(32)) shouldBe 1

        val answered = listOf(
            root.copy(loadKg = 100.0, loadOrigin = LoadOrigin.CONFIRMED),
            carried.copy(loadKg = 100.0),
            setRow("s1", 2),
        )
        withClue("dos filas: la tercera no está") { dao.answerSets(answered) shouldBe 2 }

        dao.setsOf("s1") shouldContainExactly listOf(
            root.copy(loadKg = 100.0, loadOrigin = LoadOrigin.CONFIRMED),
            carried.copy(loadKg = 100.0, clipName = "20261021_180000-serie-02.mp4", clipSha256 = "ab".repeat(32)),
        )
    }

    /**
     * Las cerradas con la subida pendiente, de la más antigua a la más reciente y sin tope: las que se miran por si su
     * grabación ya no está (L5-3). Ni las abiertas, que son de la grabación, ni las que no están pendientes.
     */
    @Test
    fun lasCerradasPendientesDeSubirVanDeLaMasAntiguaALaMasReciente() = runTest {
        val pending = { session: StrengthSessionEntity -> session.copy(uploadState = StrengthUploadState.PENDING) }
        dao.insertSession(pending(sessionRow("martes", startedAt = at(DAY))).closedAt(at(DAY + 60)))
        dao.insertSession(pending(sessionRow("lunes", startedAt = at(0))).closedAt(at(60)))
        dao.insertSession(pending(sessionRow("abierta", startedAt = at(2 * DAY))))
        dao.insertSession(sessionRow("sin-subir", startedAt = at(3 * DAY)).closedAt(at(3 * DAY + 60)))
        dao.insertSession(fullSessionRow("subida"))

        dao.closedPendingUploads().map { it.id } shouldContainExactly listOf("lunes", "martes")

        dao.setUpload("lunes", StrengthUploadState.LOST, 0, "no_file", at(DAY + 90)) shouldBe 1
        dao.closedPendingUploads().map { it.id } shouldContainExactly listOf("martes")
    }

    @Test
    fun hacerDefinitivoElRegistroPoneElAnalizadorSoloSiNoHabiaNinguno() = runTest {
        val empty = sessionRow("sin-series")
        val analyzed = sessionRow("con-series", startedAt = at(DAY))
        dao.insertSession(empty)
        dao.insertSession(analyzed)
        dao.closeSet(setRow("con-series", 0), emptyList(), emptyList(), ANALYZER, THRESHOLDS)

        dao.markDefinitive("sin-series", at(90), ANALYZER, THRESHOLDS) shouldBe 1
        dao.markDefinitive("con-series", at(DAY + 90), "otro", "otros-umbrales") shouldBe 1

        withClue("una sesión definitiva sin series dice qué análisis dijo que no había ninguna") {
            dao.session("sin-series") shouldBe empty.copy(
                registryState = StrengthRegistryState.DEFINITIVE,
                definitiveAt = at(90),
                analyzerId = ANALYZER,
                analyzerThresholdsHash = THRESHOLDS,
            )
        }
        withClue("el analizador que había, el de sus series, no se pisa (G722)") {
            dao.session("con-series") shouldBe analyzed.copy(
                registryState = StrengthRegistryState.DEFINITIVE,
                definitiveAt = at(DAY + 90),
                analyzerId = ANALYZER,
                analyzerThresholdsHash = THRESHOLDS,
            )
        }
        withClue("una sesión que no está no cambia nada, y el 0 lo dice") {
            dao.markDefinitive("nadie", at(1), ANALYZER, THRESHOLDS) shouldBe 0
            dao.session("nadie").shouldBeNull()
        }
    }

    /**
     * Lo que leen el panel y el registro (capa E, G769): cada sesión desde una fecha con sus series y las reps de cada
     * una, y una sesión con sus dudas —también la de una serie que ya no está—, en una sola lectura.
     */
    @Test
    fun lasSesionesSeLeenConSusSeriesSusRepsYSusDudas() = runTest {
        dao.insertSession(sessionRow("lunes", startedAt = at(0)))
        dao.insertSession(sessionRow("martes", startedAt = at(DAY)))
        dao.insertSession(sessionRow("miércoles", startedAt = at(2 * DAY)))
        val tuesdaySets = listOf(setRow("martes", 1), setRow("martes", 0))
        dao.replaceSets("martes", tuesdaySets, repRows("martes-0", 3) + repRows("martes-1", 2))
        val asked = doubtRow("d1", "martes", setId = "martes-1", askedAt = at(DAY + 5))
        val stray = doubtRow("d2", "martes", setId = "ya-no-esta")
        dao.insertDoubt(asked)
        dao.insertDoubt(stray)

        val since = dao.observeSessionsSince(at(DAY)).first()

        withClue("desde el martes, el martes incluido, de la más antigua a la más reciente") {
            since.map { it.session.id } shouldContainExactly listOf("martes", "miércoles")
        }
        val tuesday = since.first()
        tuesday.session shouldBe dao.session("martes")
        withClue("cada serie con sus reps y ninguna otra; el orden lo pone quien las traduce") {
            val repCounts = mapOf("martes-0" to 3, "martes-1" to 2)
            tuesday.sets.map { it.set }.toSet() shouldBe tuesdaySets.toSet()
            tuesday.sets.forEach { (set, reps) ->
                reps.toSet() shouldBe repRows(set.id, repCounts.getValue(set.id)).toSet()
            }
        }
        since.last().sets.shouldBeEmpty()

        val detail = dao.observeSessionDetail("martes").first().shouldNotBeNull()
        detail.session shouldBe dao.session("martes")
        detail.sets.map { it.set.id }.toSet() shouldBe setOf("martes-0", "martes-1")
        withClue("las dudas de la sesión, también la de una serie que ya no está (G714)") {
            detail.doubts.toSet() shouldBe setOf(asked, stray)
        }
        dao.observeSessionDetail("nadie").first().shouldBeNull()
    }

    /**
     * El registro se refresca solo cuando la pasada del fichero sustituye las series (`replaceSets`), y la emisión
     * nueva trae las series nuevas con sus reps: nunca unas series con las reps de otras (G769).
     */
    @Test
    fun alSustituirLasSeriesElRegistroVuelveAEmitirConLasNuevasYSusReps() = runTest {
        dao.insertSession(sessionRow("s1"))
        dao.replaceSets("s1", listOf(setRow("s1", 0), setRow("s1", 1)), repRows("s1-0", 3) + repRows("s1-1", 2))
        val seen = Channel<StrengthSessionDetail?>(Channel.UNLIMITED)
        backgroundScope.launch { dao.observeSessionDetail("s1").collect { seen.send(it) } }
        val before = seen.receive().shouldNotBeNull().sets.map { it.set.id }.toSet()
        before shouldBe setOf("s1-0", "s1-1")

        dao.replaceSets("s1", listOf(setRow("s1", 0, id = "f-0")), repRows("f-0", 4))

        // Una emisión repetida con lo de antes no es un fallo: lo que no puede llegar es una mezcla.
        var after = seen.receive().shouldNotBeNull()
        while (after.sets.map { it.set.id }.toSet() == before) {
            after = seen.receive().shouldNotBeNull()
        }
        after.sets.map { it.set.id } shouldContainExactly listOf("f-0")
        after.sets.single().reps.map { it.repIndex }.sorted() shouldContainExactly listOf(0, 1, 2, 3)
    }

    /**
     * Las que quedan por ordenar son las definitivas con la grabación sin borrar; el clip de una serie y el borrado del
     * vídeo tocan su columna y ninguna más, y el borrado se queda con la primera hora y saca la sesión de las que
     * quedan (G769).
     */
    @Test
    fun losClipsYElBorradoDelVideoSonPuntualesYSacanLaSesionDeLasQueQuedan() = runTest {
        val definitive = sessionRow("definitiva", startedAt = at(DAY)).closedAt(at(DAY + 60))
            .copy(registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = at(DAY + 90))
        dao.insertSession(sessionRow("provisional"))
        dao.insertSession(definitive)
        dao.insertSession(fullSessionRow("ya-borrada"))
        val sets = listOf(setRow("definitiva", 0), setRow("definitiva", 1))
        dao.replaceSets("definitiva", sets, repRows("definitiva-0", 2))

        val pending = dao.definitiveWithVideo()
        pending.map { it.session.id } shouldContainExactly listOf("definitiva")
        pending.single().sets.map { it.set }.toSet() shouldBe sets.toSet()

        dao.setClip("definitiva-1", "20261017_080000-serie-02.mp4", "ab".repeat(32)) shouldBe 1
        withClue("el clip de una serie, y de las demás columnas ninguna") {
            dao.setsOf("definitiva") shouldContainExactly listOf(
                sets[0],
                sets[1].copy(clipName = "20261017_080000-serie-02.mp4", clipSha256 = "ab".repeat(32)),
            )
        }
        dao.setClip("no-esta", "20261017_080000-serie-09.mp4", "cd".repeat(32)) shouldBe 0

        dao.markVideoDeleted("definitiva", at(DAY + 120)) shouldBe 1
        withClue("videoFileName se queda, como el nombre de lo que hubo") {
            dao.session("definitiva") shouldBe definitive.copy(videoDeletedAt = at(DAY + 120))
        }
        dao.definitiveWithVideo().shouldBeEmpty()
        withClue("otra vez no la cambia: cuándo se borró es la primera vez, y una que no está da 0") {
            dao.markVideoDeleted("definitiva", at(DAY + 500)) shouldBe 0
            dao.session("definitiva")?.videoDeletedAt shouldBe at(DAY + 120)
            dao.markVideoDeleted("nadie", at(1)) shouldBe 0
        }
    }

    private fun inMemory(): StrengthDatabase =
        Room.inMemoryDatabaseBuilder(context, StrengthDatabase::class.java).allowMainThreadQueries().build()
}

// Filas de prueba de la fuerza: valores cualesquiera, pero válidos, y cada número distinto de los demás para que dos
// columnas cruzadas no pasen por buenas. Van aquí y no en TestEntities.kt, que es de las tablas de la lectura.
//
// El orden importa: Kotlin inicializa las propiedades de un fichero de arriba abajo, así que lo que se usa al
// construir otra propiedad va antes que ella (los casos de la última actividad, los últimos).

private const val DAY = 1_440L

private val T0: Instant = Instant.parse("2026-10-16T08:00:00Z")

/** [minutes] minutos después de las ocho de la mañana del 16-10-2026. */
private fun at(minutes: Long): Instant = T0.plusSeconds(minutes * 60)

/** Un disco de 5 kg sin nombre ni medidas, tal como lo guarda `cfg_discs`. */
private const val UNNAMED_DISC_JSON =
    """[{"weightKg":5.0,"count":2,"colorName":"","colorArgb":null,"diameterMm":null,"thicknessMm":null}]"""

private val BLUE = 0xFF1565C0.toInt()

/** Uno fotografiado y medido, uno a medias y uno sin nada: un nulo en cada campo que lo admite. */
private val DISCS = listOf(
    DiscSpec(weightKg = 20.0, count = 2, colorName = "azul", colorArgb = BLUE, diameterMm = 450, thicknessMm = 52),
    DiscSpec(weightKg = 15.0, count = 2, colorName = "limón", colorArgb = null, diameterMm = 400, thicknessMm = null),
    DiscSpec(weightKg = 2.5, count = 4, colorName = "", colorArgb = null, diameterMm = null, thicknessMm = null),
)

private val CONFIG = StrengthConfigSnapshot(
    setClosingPauseMillis = 15_000,
    repDefinitionId = StrengthDefinitions.REP_V1,
    exerciseDoubtThreshold = 0.80,
    repDoubtThreshold = 0.75,
    loadDoubtThreshold = 0.85,
    maxRestDoubts = 3,
    reconciliationToleranceMillis = 2_000,
    barWeightKg = 20.0,
    discs = DISCS,
    bodyWeightValidityDays = 7,
    oneRmFormulaId = StrengthDefinitions.EPLEY_V1,
    cameraLens = StrengthPreferences.FRONT_LENS,
    videoWidth = 1_080,
    videoHeight = 1_920,
    videoFps = 30,
    videoBitrateBps = 8_000_000,
)

/** Una sesión recién abierta, en directo y sin series: lo que se escribe al tocar «Grabar». */
private fun sessionRow(
    id: String,
    startedAt: Instant = at(0),
) = StrengthSessionEntity(
    id = id, startedAt = startedAt, endedAt = null, endReason = null, recordedDurationMicros = null,
    linkMode = StrengthLinkMode.LIVE, liveGapCount = 0, registryState = StrengthRegistryState.PROVISIONAL,
    definitiveAt = null, analyzerId = null, analyzerThresholdsHash = null, unreliable = false,
    uploadState = StrengthUploadState.NOT_NEEDED, uploadAttempts = 0, uploadLastError = null,
    uploadLastAttemptAt = null, videoFileName = "$id.mp4", videoDeletedAt = null,
    deviceModel = "Google Pixel Tablet", appVersionCode = 2, config = CONFIG,
)

/** Con todo lo que admite nulo escrito —salvo el vídeo, ya borrado— y cada enum en un valor que no es el primero. */
private fun fullSessionRow(id: String) = StrengthSessionEntity(
    id = id, startedAt = at(0), endedAt = at(75), endReason = StrengthEndReason.INTERRUPTED_BATTERY,
    recordedDurationMicros = 4_312_066_666L, linkMode = StrengthLinkMode.OFFLINE, liveGapCount = 2,
    registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = at(DAY), analyzerId = "lectio-pc/pose-0.3",
    analyzerThresholdsHash = "9f2c4e", unreliable = true, uploadState = StrengthUploadState.DONE,
    uploadAttempts = 3, uploadLastError = "TIMEOUT", uploadLastAttemptAt = at(DAY - 30), videoFileName = null,
    videoDeletedAt = at(DAY + 5), deviceModel = "Google Pixel Tablet", appVersionCode = 3, config = CONFIG,
)

/** La sesión parada a mano en [end]. */
private fun StrengthSessionEntity.closedAt(end: Instant) = copy(
    endedAt = end,
    endReason = StrengthEndReason.USER_STOPPED,
    recordedDurationMicros = 3_581_400_000L,
)

/** La serie [orderIndex] de [sessionId]: cinco sentadillas con 100 kg, todo detectado y dado por seguro. */
private fun setRow(
    sessionId: String,
    orderIndex: Int,
    id: String = "$sessionId-$orderIndex",
) = StrengthSetEntity(
    id = id, sessionId = sessionId, orderIndex = orderIndex, exercise = StrengthExercise.SQUAT,
    exerciseOrigin = FieldOrigin.DETECTED, exerciseConfidence = 0.93,
    startMicros = orderIndex * 180_000_000L, endMicros = orderIndex * 180_000_000L + 21_000_000L,
    detectedRepCount = 5, repCount = 5, repCountOrigin = FieldOrigin.DETECTED, repCountConfidence = 0.91,
    loadKg = 100.0, loadOrigin = LoadOrigin.DETECTED, detectedLoadKg = 100.0, loadConfidence = 0.88,
    discsRead = "20+20|20+20", clipName = null, clipSha256 = null,
)

/** La rep [repIndex] de [setId]: tres instantes del vídeo, la profundidad medida y el bloqueo sin medir. */
private fun repRow(
    setId: String,
    repIndex: Int,
) = StrengthRepEntity(
    setId = setId, repIndex = repIndex, startMicros = repIndex * 4_000_000L,
    turnMicros = repIndex * 4_000_000L + 1_700_000L, endMicros = repIndex * 4_000_000L + 3_300_000L,
    confidence = 0.96, bottomReached = true, topReached = null, meanConcentricVelocityCmPerS = null,
    rangeOfMotionCm = 48.5,
)

private fun repRows(
    setId: String,
    count: Int,
): List<StrengthRepEntity> = (0 until count).map { repRow(setId, it) }

/** Una duda del detector sobre las reps de una serie, en el descanso; corregida si lleva [answeredAt]. */
private fun doubtRow(
    id: String,
    sessionId: String,
    setId: String?,
    askedAt: Instant? = null,
    answeredAt: Instant? = null,
) = StrengthDoubtEntity(
    id = id, sessionId = sessionId, setId = setId, setStartMicros = 180_000_000L, kind = DoubtKind.REPS,
    raisedBy = DoubtRaisedBy.DETECTOR, moment = DoubtMoment.REST, confidence = 0.61,
    detected = StrengthDoubtValues.encodeReps(5), answer = answeredAt?.let { StrengthDoubtValues.encodeReps(6) },
    outcome = if (answeredAt == null) DoubtOutcome.PENDING else DoubtOutcome.CORRECTED,
    askedAt = askedAt, answeredAt = answeredAt, reaskOf = null,
)

/** El analizador y los umbrales de `analyzer.json` (`pc/fuerza/protocol.md` §5.4). */
private const val ANALYZER = "fuerza-0.2+pose-x"
private const val THRESHOLDS = "h-umbrales-1"

/**
 * Una duda del detector como la escribe la sesión en vivo al cerrar [set] (G759): de esa serie y de su inicio,
 * pendiente, sin enseñar todavía y en el descanso, con lo detectado en su forma canónica.
 */
private fun liveDoubtRow(
    id: String,
    set: StrengthSetEntity,
    kind: DoubtKind,
): StrengthDoubtEntity {
    val detected = when (kind) {
        DoubtKind.REPS -> StrengthDoubtValues.encodeReps(set.repCount)
        DoubtKind.LOAD -> set.detectedLoadKg?.let(StrengthDoubtValues::encodeLoad)
        DoubtKind.EXERCISE -> StrengthDoubtValues.encodeExercise(set.exercise)
    }
    return StrengthDoubtEntity(
        id = id, sessionId = set.sessionId, setId = set.id, setStartMicros = set.startMicros, kind = kind,
        raisedBy = DoubtRaisedBy.DETECTOR, moment = DoubtMoment.REST, confidence = 0.55, detected = detected,
        answer = null, outcome = DoubtOutcome.PENDING, askedAt = null, answeredAt = null, reaskOf = null,
    )
}

private fun bodyWeightRow(
    id: String,
    recordedAt: Instant,
) = BodyWeightEntity(id = id, recordedAt = recordedAt, kg = 78.4)

/** Qué filas escribió una restauración: false por cada -1, la que ya estaba. */
private fun List<Long>.written(): List<Boolean> = map { it != -1L }

/** Una respuesta, como la escribe `RoomStrengthLiveStore.updateSet`: las nueve columnas de [set] que puede cambiar. */
private suspend fun StrengthDao.answer(set: StrengthSetEntity): Int = answerSet(
    id = set.id,
    exercise = set.exercise,
    exerciseOrigin = set.exerciseOrigin,
    repCount = set.repCount,
    repCountOrigin = set.repCountOrigin,
    loadKg = set.loadKg,
    loadOrigin = set.loadOrigin,
    detectedLoadKg = set.detectedLoadKg,
    loadConfidence = set.loadConfidence,
    discsRead = set.discsRead,
)

/** Una de las cinco fechas de la última actividad: lo que se escribe y el instante que tiene que salir. */
private class ActivityCase(
    val source: String,
    val expected: Instant,
    val write: suspend StrengthDao.() -> Unit,
)

private val activityCases = listOf(
    ActivityCase("el inicio de una sesión abierta", expected = at(10)) {
        insertSession(sessionRow("s1", startedAt = at(10)))
    },
    ActivityCase("su cierre", expected = at(70)) {
        insertSession(sessionRow("s1", startedAt = at(10)).closedAt(at(70)))
    },
    ActivityCase("el registro definitivo, días después", expected = at(3 * DAY)) {
        val closed = sessionRow("s1", startedAt = at(10)).closedAt(at(70))
        insertSession(closed.copy(registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = at(3 * DAY)))
    },
    ActivityCase("una duda contestada al día siguiente", expected = at(DAY + 30)) {
        insertSession(sessionRow("s1", startedAt = at(10)).closedAt(at(70)))
        insertDoubt(doubtRow("d1", "s1", setId = null, askedAt = at(65), answeredAt = at(DAY + 30)))
    },
    ActivityCase("un peso apuntado sin ninguna sesión", expected = at(5)) {
        insertBodyWeight(bodyWeightRow("p1", recordedAt = at(5)))
    },
    ActivityCase("las cinco a la vez, con la más reciente escrita primero", expected = at(4 * DAY)) {
        insertBodyWeight(bodyWeightRow("p1", recordedAt = at(4 * DAY)))
        val closed = sessionRow("s1", startedAt = at(10)).closedAt(at(70))
        insertSession(closed.copy(registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = at(2 * DAY)))
        insertDoubt(doubtRow("d1", "s1", setId = null, askedAt = at(65), answeredAt = at(DAY)))
        insertBodyWeight(bodyWeightRow("p2", recordedAt = at(3 * DAY)))
    },
)
