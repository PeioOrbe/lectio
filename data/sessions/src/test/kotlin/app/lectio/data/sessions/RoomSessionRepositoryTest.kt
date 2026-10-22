package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.RecordBlock
import app.lectio.domain.TextReadingSummary
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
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

// Un caso por operación del repositorio sobre la misma base: partir la clase repartiría el helper y la
// siembra que comparten.
@Suppress("LargeClass")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomSessionRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var repository: RoomSessionRepository
    private val clock = Clock.fixed(Instant.ofEpochMilli(77_000), ZoneOffset.UTC)

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        repository = RoomSessionRepository(db.sessionDao(), db.blockDao(), timingDb.timingDao(), clock)
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun idaYVueltaDeLaSesionConSuSnapshotYSusBloques() = runTest {
        repository.create(session)
        repository.get("s1") shouldBe session
        repository.saveBlock(session.copy(wordsPresented = 10), block, listOf(segment), listOf(sample), listOf(event))
        repository.get("s1")!!.wordsPresented shouldBe 10
        repository.blocksOf("s1") shouldContainExactly listOf(block)
        repository.segmentsOf("b1") shouldContainExactly listOf(segment)
        db.blockDao().eventsOf("b1").single().type shouldBe InteractionType.SPEED_UP
        repository.observeAll().first().map { it.id } shouldContainExactly listOf("s1")
    }

    @Test
    fun lasMuestrasVanATimingDbConLaFechaDeCierreDelBloque() = runTest {
        repository.create(session)
        repository.saveBlock(session, block, listOf(segment), listOf(sample), listOf(event))
        timingDb.timingDao().samplesOf("b1").single().let {
            it.recordedAt shouldBe block.endedAt
            it.itemIndex shouldBe 3
            it.orpIndex shouldBe 1
            it.orpStrategyId shouldBe "PROPORTIONAL"
            it.segmentIndex shouldBe 0
            it.actualDurationNanos.shouldBeNull() // no se midió: la cortó un salto
        }
        // La poda de timing.db no toca el histórico de lectio.db.
        timingDb.timingDao().pruneRecordedBefore(block.endedAt.plusMillis(1)) shouldBe 1
        repository.blocksOf("s1") shouldContainExactly listOf(block)
    }

    @Test
    fun siElBloqueNoSeGuardaSusMuestrasTampoco() = runTest {
        repository.create(session)
        repository.saveBlock(session, block, listOf(segment), emptyList(), listOf(event))
        val saved = repository.get("s1")
        val savedStep = repository.step("s1", 0)
        // El mismo bloque otra vez, con la sesión cambiada: la clave repetida aborta la transacción de
        // lectio.db antes de timing.db, y con ella la sesión y su paso 0, que se escriben antes que el bloque.
        val later = session.copy(wordsPresented = 999, endedAt = Instant.ofEpochMilli(9_000), completed = true)
        runCatching { repository.saveBlock(later, block, listOf(segment), listOf(sample), listOf(event)) }
            .isFailure shouldBe true
        timingDb.timingDao().samplesOf("b1").shouldBeEmpty()
        repository.get("s1") shouldBe saved
        repository.step("s1", 0) shouldBe savedStep
    }

    @Test
    fun cerrarSumaAlPerfilUnaVezEnLaMismaTransaccionYSinPerfilNoTocaNada() = runTest {
        // esta base nace sin el perfil sembrado: cerrar falla y la sesión se queda abierta
        repository.create(session)
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), activeMillis = 90_000, wordsPresented = 500)
        runCatching { repository.close(closed, addToTotals = true) }.isFailure.shouldBeTrue()
        repository.get("s1")!!.isOpen.shouldBeTrue()

        val context: Context = ApplicationProvider.getApplicationContext()
        val seeded = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(Instant.ofEpochMilli(0), ZoneOffset.UTC)))
            .build()
        try {
            val sessions = RoomSessionRepository(seeded.sessionDao(), seeded.blockDao(), timingDb.timingDao())
            sessions.create(session)
            sessions.close(closed, addToTotals = true).shouldBeTrue()
            sessions.get("s1") shouldBe closed
            seeded.profileDao().get("local")!!.let {
                it.totalSessions shouldBe 1
                it.totalActiveMillis shouldBe 90_000
                it.totalWordsProcessed shouldBe 500
            }
            // otra vez, y con el registro de antes del cierre: lo decide la fila, que ya está cerrada
            sessions.close(closed, addToTotals = true).shouldBeFalse()
            sessions.close(session.copy(endedAt = Instant.ofEpochMilli(9_500)), addToTotals = true).shouldBeFalse()
            seeded.profileDao().get("local")!!.totalSessions shouldBe 1
        } finally {
            seeded.close()
        }
    }

    /**
     * Una sesión que no suma —la del lector cómodo, G578— se cierra igual, con su paso 0, y **no toca el
     * perfil**: ni lo suma ni lo necesita. Lo decide quien cierra (`SessionLifecycle.finish`), y el
     * repositorio pasa esa decisión tal cual a la transacción; si la ignorara y sumara siempre, el perfil de
     * la base sembrada no se quedaría en cero.
     */
    @Test
    fun cerrarSinSumarCierraLaSesionYSuPasoCeroYNoTocaElPerfil() = runTest {
        val open = ofText("pag", "t1", segmentId = "c0")
            .copy(mode = ReadingMode.COMFORT, activeMillis = 120_000, wordsPresented = 600)
        val closed = open.copy(endedAt = Instant.ofEpochMilli(9_000), completed = true)
        // esta base nace sin el perfil sembrado, y no sumar no lo necesita
        repository.create(open)
        repository.close(closed, addToTotals = false).shouldBeTrue()
        repository.get("pag") shouldBe closed
        repository.step("pag", 0)!!.status shouldBe StepStatus.DONE

        withSeededDatabase { sessions, seeded ->
            sessions.create(open)
            sessions.close(closed, addToTotals = false).shouldBeTrue()
            seeded.profileDao().get("local")!!.let {
                it.totalSessions shouldBe 0
                it.totalActiveMillis shouldBe 0
                it.totalWordsProcessed shouldBe 0
            }
            // y lo que sí cuenta de una lectura en páginas, el trozo leído, sigue contando
            sessions.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0")
        }
    }

    /**
     * El tiempo leído en páginas de un texto (G578, la ficha): el de sus pasos del lector cómodo **ya
     * cerrados**, y nada de otro modo, de otro texto ni de una sesión abierta. Es tiempo, y nunca un WPM.
     */
    @Test
    fun elTiempoEnPaginasSumaSoloLasCerradasDelLectorComodoDeEseTexto() = runTest {
        repository.observeComfortActiveMillis("t1").first() shouldBe 0L
        val first = ofText("p1", "t1", segmentId = "c0").copy(mode = ReadingMode.COMFORT, activeMillis = 60_000)
        val second = ofText("p2", "t1", segmentId = "c1", startedAt = 2_000)
            .copy(mode = ReadingMode.COMFORT, activeMillis = 30_000)
        val stillOpen = ofText("p3", "t1", segmentId = "c2", startedAt = 3_000)
            .copy(mode = ReadingMode.COMFORT, activeMillis = 45_000)
        val rsvp = ofText("r1", "t1", segmentId = "c0", startedAt = 4_000).copy(activeMillis = 90_000)
        val otherText = ofText("p4", "t2", segmentId = "d0", startedAt = 5_000)
            .copy(mode = ReadingMode.COMFORT, activeMillis = 15_000)
        listOf(first, second, stillOpen, rsvp, otherText).forEach { repository.create(it) }
        listOf(first, second, rsvp, otherText).forEach {
            repository.close(it.copy(endedAt = Instant.ofEpochMilli(9_000)), addToTotals = false)
        }

        repository.observeComfortActiveMillis("t1").first() shouldBe 90_000L
        repository.observeComfortActiveMillis("t2").first() shouldBe 15_000L
    }

    @Test
    fun abiertasRecientesYAntiguas() = runTest {
        repository.create(session)
        repository.latestOpenSince(Instant.ofEpochMilli(0))!!.id shouldBe "s1"
        repository.latestOpenSince(Instant.ofEpochMilli(2_000)).shouldBeNull()
        repository.openBefore(Instant.ofEpochMilli(2_000)).map { it.id } shouldContainExactly listOf("s1")
        repository.update(session.copy(endedAt = Instant.ofEpochMilli(3_000), completed = false))
        repository.latestOpenSince(Instant.ofEpochMilli(0)).shouldBeNull()
        repository.openBefore(Instant.ofEpochMilli(9_000)).shouldBe(emptyList())
    }

    @Test
    fun abiertasConOtraVersionDeLaApp() = runTest {
        // docs/02 §7.2: una sesión abierta con otra versión ya no se retoma, tenga la actividad que tenga
        repository.create(session.copy(id = "vieja", appVersionCode = 3))
        repository.create(session.copy(id = "actual", appVersionCode = 4))
        repository.create(session.copy(id = "cerrada", appVersionCode = 3))
        repository.update(session.copy(id = "cerrada", appVersionCode = 3, endedAt = Instant.ofEpochMilli(3_000)))
        repository.openWithOtherVersion(4).map { it.id } shouldContainExactly listOf("vieja")
        withClue("una más nueva que la instalada tampoco es la de ahora") {
            repository.openWithOtherVersion(2).map { it.id } shouldContainExactlyInAnyOrder listOf("vieja", "actual")
        }
        repository.openWithOtherVersion(3).map { it.id } shouldContainExactly listOf("actual")
    }

    @Test
    fun lasSesionesDeUnTextoLaMasRecientePrimero() = runTest {
        repository.hasSessions("t1").shouldBeFalse()
        repository.observeOfText("t1").first().shouldBeEmpty()
        repository.create(ofText("a", "t1", startedAt = 1_000))
        repository.create(ofText("b", "t1", startedAt = 3_000))
        repository.create(ofText("c", "t1", startedAt = 2_000))
        repository.create(ofText("otro", "t2", startedAt = 9_000))
        repository.create(session.copy(id = "drill", startedAt = Instant.ofEpochMilli(9_500)))
        repository.hasSessions("t1").shouldBeTrue()
        repository.hasSessions("t3").shouldBeFalse()
        repository.observeOfText("t1").first().map { it.id } shouldContainExactly listOf("b", "c", "a")
    }

    @Test
    fun losTrozosLeidosEnterosSonUnConjuntoAlDia() = runTest {
        repository.observeCompletedSegmentIds("t1").first().shouldBeEmpty()
        repository.create(ofText("1", "t1", segmentId = "c0", completed = true))
        repository.create(ofText("2", "t1", segmentId = "c0", completed = true))
        // a medias no está leído; sin trozo (fase 1) no es un trozo; de otro texto no cuenta
        repository.create(ofText("3", "t1", segmentId = "c1", completed = false))
        repository.create(ofText("4", "t1", segmentId = null, completed = true))
        repository.create(ofText("5", "t2", segmentId = "c2", completed = true))
        repository.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0")
        // acabar la de a medias la añade
        repository.update(ofText("3", "t1", segmentId = "c1", completed = true))
        repository.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0", "c1")
    }

    @Test
    fun laBibliotecaSabeLaUltimaLecturaYLosTrozosLeidosDeCadaTexto() = runTest {
        repository.observeReadingSummaries().first() shouldBe emptyMap()
        repository.create(ofText("a", "t1", segmentId = "c0", completed = true, startedAt = 1_000))
        repository.create(ofText("b", "t1", segmentId = "c1", completed = true, startedAt = 2_000))
        repository.create(ofText("c", "t1", segmentId = "c0", completed = true, startedAt = 3_000))
        // la última lectura es la última empezada, aunque se quedara a medias
        repository.create(ofText("d", "t1", segmentId = "c2", completed = false, startedAt = 4_000))
        repository.create(ofText("e", "t2", segmentId = null, completed = true, startedAt = 5_000))
        // un drill puro no es de ningún texto
        repository.create(session.copy(id = "drill", startedAt = Instant.ofEpochMilli(9_000)))
        repository.observeReadingSummaries().first() shouldBe mapOf(
            "t1" to TextReadingSummary(lastReadAt = Instant.ofEpochMilli(4_000), completedChunks = 2),
            // «e» leyó t2 entero sin trozo: ningún trozo leído, pero el texto se leyó (fase 1)
            "t2" to TextReadingSummary(
                lastReadAt = Instant.ofEpochMilli(5_000),
                completedChunks = 0,
                readWholeBeforeChunks = true,
            ),
        )
    }

    @Test
    fun laPodaBorraSoloLasMuestrasAnterioresYDejaLosBloques() = runTest {
        // docs/10 §29b: las muestras se podan; los agregados de timing de cada bloque se quedan
        repository.create(session)
        val old = block
        val recent = block.copy(
            id = "b2",
            orderIndex = 1,
            startedAt = Instant.ofEpochMilli(5_000),
            endedAt = Instant.ofEpochMilli(8_000),
        )
        repository.saveBlock(session, old, listOf(segment), listOf(sample, sample.copy(itemIndex = 4)), listOf(event))
        repository.saveBlock(
            session,
            recent,
            listOf(segment.copy(blockId = "b2")),
            listOf(sample.copy(blockId = "b2")),
            listOf(event.copy(blockId = "b2")),
        )
        // antes del cierre del primer bloque no hay nada que podar
        repository.pruneSamplesRecordedBefore(old.endedAt) shouldBe 0
        repository.pruneSamplesRecordedBefore(recent.endedAt) shouldBe 2
        timingDb.timingDao().samplesOf("b1").shouldBeEmpty()
        timingDb.timingDao().samplesOf("b2").map { it.blockId } shouldContainExactly listOf("b2")
        repository.blocksOf("s1") shouldContainExactly listOf(old, recent)
    }

    @Test
    fun lasSesionesDeUnNivelSonLasQuePlanificoSuProgramaDeAntiguaAReciente() = runTest {
        repository.ofLevel(1).shouldBeEmpty()
        val planned = session.copy(plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = 1)
        repository.create(planned.copy(id = "b", startedAt = Instant.ofEpochMilli(3_000)))
        repository.create(planned.copy(id = "a", startedAt = Instant.ofEpochMilli(1_000)))
        // otro nivel no; y una libre del mismo nivel tampoco cuenta para desbloquear (docs/07 §6)
        repository.create(planned.copy(id = "otroNivel", levelId = 2))
        repository.create(session.copy(id = "libre", levelId = 1))
        repository.ofLevel(1).map { it.id } shouldContainExactly listOf("a", "b")
        repository.ofLevel(2).map { it.id } shouldContainExactly listOf("otroNivel")
    }

    @Test
    fun losPasosDelNivelSonLosForLevelDeTodasLasSesionesYSeVenAlDia() = runTest {
        repository.observeForLevelSteps().first().shouldBeEmpty()
        // una de un texto del programa: su paso 0, espejo con forLevel; una libre, sin él
        repository.create(session.copy(id = "programa", plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = 1))
        repository.create(session.copy(id = "libre"))
        // una con plan: el paso que dice su plan (docs/04 §6.6)
        repository.createWithSteps(full, planSteps.map { if (it.stepIndex == 3) it.copy(forLevel = true) else it })
        repository.observeForLevelSteps().first().map { it.sessionId to it.stepIndex } shouldContainExactly
            listOf("f" to 3, "programa" to 0)
        // al día: la comprensión escrita en el paso se ve
        val measured = repository.step("f", 3)!!.copy(comprehension = 0.9, status = StepStatus.DONE)
        repository.updateStep(measured)
        repository.observeForLevelSteps().first().first { it.sessionId == "f" } shouldBe measured
    }

    @Test
    fun lasCerradasSinAjusteSonLasQueElBarridoAplicaDeAntiguaAReciente() = runTest {
        repository.closedWithoutOutcome().shouldBeEmpty()
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), completed = true)
        repository.create(closed.copy(id = "b", startedAt = Instant.ofEpochMilli(3_000)))
        repository.create(closed.copy(id = "a", startedAt = Instant.ofEpochMilli(1_000)))
        // sin medir también: su fatiga cuenta para el adaptativo (docs/04 §6.4), y NOT_MEASURED es un ajuste
        repository.create(closed.copy(id = "sinMedir", startedAt = Instant.ofEpochMilli(2_000), comprehension = null))
        // abierta no: el adaptativo lee sesiones cerradas
        repository.create(session.copy(id = "abierta"))
        repository.closedWithoutOutcome().map { it.id } shouldContainExactly listOf("a", "sinMedir", "b")
        // la que ya dejó su ajuste en cualquier bucket sale de la lista
        db.adaptiveDao().insertUpdate(
            AdaptiveUpdateRecord(
                id = "u1", sessionId = "sinMedir",
                bucket = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.NARRATIVE),
                observedWpm = null, observedComprehensionRaw = null, observedComprehensionCorrected = null,
                observationWeight = 0.0, reason = "NOT_MEASURED", targetBefore = 300, targetAfter = 300,
                sustainableWpm = null, sustainableWpmError = null, fitConfidence = 0.0, observationCount = 0,
                curveActive = false, plateauDetected = false, probeNext = false, probeWpm = null,
                fatigueAdvice = emptyList(), plateauAdvice = emptyList(), recordedAt = Instant.ofEpochMilli(9_500),
            ).toEntity(),
        )
        repository.closedWithoutOutcome().map { it.id } shouldContainExactly listOf("a", "b")
    }

    @Test
    fun elPapelSeGuardaPorSuNombre() = runTest {
        repository.create(session.copy(id = "sondeo", role = SessionRole.PROBE.name))
        repository.create(session)
        repository.get("sondeo")!!.role shouldBe "PROBE"
        repository.get("s1")!!.role shouldBe "STANDARD"
    }

    // --- v7: el espejo y los pasos (docs/03 §2.4) ---

    /**
     * Toda vía por la que hoy se escribe una sesión de un texto —crearla, actualizarla, guardar un
     * bloque, cerrarla con `close`— deja su paso 0 igual a ella, campo a campo, y sin ningún otro paso.
     * Sobre una base sembrada, porque `close` suma la sesión al perfil (revisión de cierre de la fase 5)
     * y sin su fila falla; y la suma es la de las veces que `close` encontró la fila abierta.
     *
     * Desde la v11 (fase 9) también las dos columnas de la lectura de corrido: cada escritura deja el trozo
     * sin terminar, visto entero o terminado por una continuación, y una de cada cuatro sesiones es de una
     * tanda.
     */
    @Test
    @Suppress("CyclomaticComplexMethod") // una rama por forma de escribir la sesión, a propósito en un solo recorrido
    fun cadaEscrituraDeUnaSesionDeUnTextoDejaSuPasoCeroIgualAElla() = runTest {
        val change = Arb.bind(
            Arb.boolean(),
            Arb.element(Ending.entries),
            Arb.int(0..5_000),
            Arb.double(0.0, 1.0, includeNaNs = false).orNull(),
            Arb.element(Via.entries),
        ) { close, ending, words, comprehension, via ->
            Write(close || via == Via.CLOSE, ending, words, comprehension, via)
        }
        withSeededDatabase { repository, seeded ->
            var run = 0
            var summed = 0
            checkAll(PropTestConfig(seed = 20_260_923, iterations = 20), Arb.list(change, 1..5)) { writes ->
                run++
                var current = ofText("p$run", "t1", segmentId = "c0").copy(
                    plannedBy = if (run % 2 == 0) SessionOrigin.LEVEL_PROGRAM else SessionOrigin.FREE,
                    levelId = if (run % 2 == 0) 1 else null,
                    // un sondeo también: STANDARD es el valor por defecto del paso y no probaría que se copia
                    role = if (run % 3 == 0) SessionRole.PROBE.name else SessionRole.STANDARD.name,
                    // una libre de una tanda: null es el valor por defecto y tampoco probaría que se copia
                    sittingId = if (run % 4 == 1) "tanda-$run" else null,
                )
                repository.create(current)
                repository.stepsOf(current.id).single().shouldMirror(current)
                writes.forEachIndexed { i, write ->
                    val wasOpen = repository.get(current.id)!!.isOpen
                    current = current.copy(
                        endedAt = if (write.close) Instant.ofEpochMilli(9_000) else null,
                        completed = write.ending == Ending.COMPLETED,
                        continuedToEnd = write.ending == Ending.CONTINUED_TO_END,
                        wordsPresented = write.words,
                        comprehension = write.comprehension,
                        comprehensionCorrected = write.comprehension?.let { it * 0.9 },
                        effectiveWpm = write.comprehension?.let { it * 250 },
                        scoreFormulaId = if (write.comprehension == null) "NONE" else "chance_corrected_v1",
                        excludedFromAnalysis = write.ending != Ending.COMPLETED,
                    )
                    when (write.via) {
                        Via.BLOCK -> repository.saveBlock(
                            current,
                            block.copy(id = "p$run-b$i", sessionId = current.id, orderIndex = i),
                            emptyList(),
                            emptyList(),
                            emptyList(),
                        )
                        Via.UPDATE -> repository.update(current)
                        Via.CLOSE -> {
                            repository.close(current, addToTotals = true) shouldBe wasOpen
                            if (wasOpen) summed++
                        }
                    }
                    repository.get(current.id) shouldBe current
                    repository.stepsOf(current.id).single().shouldMirror(current)
                }
                repository.blocksOf(current.id).forEach { it.stepIndex shouldBe 0 }
            }
            seeded.profileDao().get("local")!!.totalSessions shouldBe summed
        }
    }

    /**
     * El cierre de una sesión de un texto por `close` —el de `SessionLifecycle.finish`, desde la revisión
     * de cierre de la fase 5— la cierra con su paso 0 en la misma transacción, y lo que lee los pasos lo
     * ve: los trozos leídos, la biblioteca y la ventana de retomar. Sin la fila del perfil no escribe ni
     * la sesión ni el paso. El de una sesión con plan suma al perfil y no toca sus pasos.
     */
    @Test
    fun cerrarUnaSesionDeUnTextoCierraSuPasoCeroYLoQueLeeLosPasosLoVe() = runTest {
        val open = ofText("r", "t1", segmentId = "c0").copy(activeMillis = 60_000, wordsPresented = 450)
        val closed = open.copy(
            endedAt = Instant.ofEpochMilli(9_000),
            completed = true,
            excludedFromAnalysis = false,
            comprehension = 0.8,
        )

        // esta base nace sin el perfil sembrado
        repository.create(open)
        runCatching { repository.close(closed, addToTotals = true) }.isFailure.shouldBeTrue()
        repository.get("r") shouldBe open
        repository.step("r", 0)!!.shouldMirror(open)
        repository.observeCompletedSegmentIds("t1").first().shouldBeEmpty()

        withSeededDatabase { sessions, seeded ->
            sessions.create(open)
            sessions.latestOpenSince(Instant.ofEpochMilli(0))!!.id shouldBe "r"
            sessions.close(closed, addToTotals = true).shouldBeTrue()
            sessions.step("r", 0)!!.let {
                it.shouldMirror(closed)
                it.status shouldBe StepStatus.DONE
                it.completedAt shouldBe Instant.ofEpochMilli(9_000)
            }
            sessions.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0")
            sessions.observeReadingSummaries().first().getValue("t1").completedChunks shouldBe 1
            sessions.latestOpenSince(Instant.ofEpochMilli(0)).shouldBeNull()
            seeded.profileDao().get("local")!!.totalSessions shouldBe 1

            sessions.createWithSteps(full, planSteps)
            sessions.close(full.copy(endedAt = Instant.ofEpochMilli(9_000)), addToTotals = true).shouldBeTrue()
            sessions.stepsOf("f") shouldBe planSteps
            seeded.profileDao().get("local")!!.totalSessions shouldBe 2
        }
    }

    @Test
    fun elPasoCeroConservaLoQueNoEsDeLaSesionAlEscribirla() = runTest {
        repository.create(session)
        val prepared = repository.step("s1", 0)!!.copy(questionSetId = "q", questionIds = listOf("q#0", "q#1"))
        repository.updateStep(prepared)
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), completed = true, comprehension = 0.5)
        repository.update(closed)
        repository.step("s1", 0)!!.let {
            it.questionSetId shouldBe "q"
            it.questionIds shouldContainExactly listOf("q#0", "q#1")
            it.shouldMirror(closed)
        }
    }

    @Test
    fun unaSesionDeUnTextoSoloTieneElPasoCero() = runTest {
        repository.create(session)
        shouldThrow<IllegalArgumentException> {
            repository.saveBlock(session, block.copy(stepIndex = 1), emptyList(), emptyList(), emptyList())
        }
        repository.blocksOf("s1").shouldBeEmpty()
    }

    @Test
    fun unaSesionConPlanNaceConSusPasosYNoTieneEspejo() = runTest {
        repository.createWithSteps(full, planSteps)
        repository.get("f") shouldBe full
        repository.stepsOf("f") shouldBe planSteps
        repository.observeSteps("f").first() shouldBe planSteps
        repository.step("f", 1) shouldBe planSteps[1]
        repository.step("f", 9).shouldBeNull()

        // escribir la sesión no toca sus pasos: los escribe el dominio
        repository.update(full.copy(wordsPresented = 500))
        repository.saveBlock(
            full,
            block.copy(id = "fb", sessionId = "f", stepIndex = 1),
            emptyList(),
            emptyList(),
            emptyList(),
        )
        repository.stepsOf("f") shouldBe planSteps
        // y una con plan no se crea sin sus pasos: create es de las sesiones de un texto
        shouldThrow<IllegalArgumentException> { repository.create(full.copy(id = "g")) }
        repository.get("g").shouldBeNull()
        repository.stepsOf("g").shouldBeEmpty()
    }

    /** docs/06 §7: «`SKIPPED` con su motivo», que el resumen necesita para decir por qué. */
    @Test
    fun unPasoSaltadoGuardaSuMotivo() = runTest {
        repository.createWithSteps(full, planSteps)
        val skipped = planSteps[2].copy(status = StepStatus.SKIPPED, skipReason = StepSkipReason.NO_QUESTIONS)
        repository.updateStep(skipped)
        repository.step("f", 2) shouldBe skipped
        repository.stepsOf("f").mapNotNull { it.skipReason } shouldContainExactly listOf(StepSkipReason.NO_QUESTIONS)
    }

    @Test
    fun unaSesionConPlanMalFormadaNoSeCrea() = runTest {
        // una de un texto tiene su paso 0 por espejo; los pasos van de 0 a n-1; todos son suyos
        shouldThrow<IllegalArgumentException> { repository.createWithSteps(session, emptyList()) }
        shouldThrow<IllegalArgumentException> { repository.createWithSteps(full, planSteps.drop(1)) }
        shouldThrow<IllegalArgumentException> {
            repository.createWithSteps(full, planSteps.map { it.copy(sessionId = "otra") })
        }
        repository.get("f").shouldBeNull()
        repository.get("s1").shouldBeNull()
    }

    @Test
    fun unFragmentoDeUnPasoGuardaElPasoYSusMuestras() = runTest {
        repository.createWithSteps(full, planSteps)
        val reading = planSteps[1].copy(startedAt = Instant.ofEpochMilli(1_200), wordsPresented = 10)
        val fragment = block.copy(id = "fb", sessionId = "f", stepIndex = 1)
        repository.saveStepBlock(
            reading,
            fragment,
            listOf(segment.copy(blockId = "fb")),
            listOf(sample.copy(blockId = "fb")),
            emptyList(),
        )
        repository.step("f", 1) shouldBe reading
        repository.blocksOf("f") shouldContainExactly listOf(fragment)
        timingDb.timingDao().samplesOf("fb").single().recordedAt shouldBe fragment.endedAt
        // un fragmento que no es de ese paso no entra
        shouldThrow<IllegalArgumentException> {
            repository.saveStepBlock(
                reading,
                fragment.copy(id = "otro", stepIndex = 2),
                emptyList(),
                emptyList(),
                emptyList(),
            )
        }
        shouldThrow<IllegalStateException> { repository.updateStep(planSteps[1].copy(stepIndex = 7)) }
    }

    @Test
    fun unPasoDePreguntasSeCompletaUnaSolaVezConSusRespuestasFechadas() = runTest {
        repository.createWithSteps(full, planSteps)
        val test = planSteps[2].copy(
            status = StepStatus.DONE,
            completedAt = Instant.ofEpochMilli(5_000),
            questionIds = listOf("q#0", "q#2"),
        )
        val reading = planSteps[1].copy(comprehension = 2.0 / 3)
        val given = Instant.ofEpochMilli(4_000)
        val answers = listOf(answer("q#0", answeredAt = given), answer("q#2", answeredAt = null))

        repository.completeQuestionStep(test, answers, reading).shouldBeTrue()
        repository.step("f", 1) shouldBe reading
        repository.step("f", 2) shouldBe test
        db.answerDao().answersOf("f").map { Triple(it.questionId, it.stepIndex, it.answeredAt) }.toSet() shouldBe
            setOf(Triple("q#0", 1, given), Triple("q#2", 1, clock.instant()))

        repository.completeQuestionStep(test, answers, reading).shouldBeFalse()
        db.answerDao().answersOf("f").size shouldBe 2
    }

    /**
     * Lo que no cuadra no entra, ni respuestas ni pasos: un paso que llega pendiente —seguiría
     * pendiente, y retomar lo puntuaría otra vez— y respuestas que no cuelgan de la lectura por la que
     * pregunta, como las de `ScoreAnswers`, que salen con el `stepIndex` 0 por defecto.
     */
    @Test
    fun unPasoDePreguntasQueNoCuadraNoSeCompleta() = runTest {
        repository.createWithSteps(full, planSteps)
        val test = planSteps[2].copy(status = StepStatus.DONE, questionIds = listOf("q#0", "q#2"))
        val reading = planSteps[1].copy(comprehension = 2.0 / 3)
        val answers = listOf(answer("q#0", answeredAt = null), answer("q#2", answeredAt = null))
        listOf(
            suspend { repository.completeQuestionStep(test.copy(status = StepStatus.PENDING), answers, reading) },
            suspend { repository.completeQuestionStep(test, answers.map { it.copy(stepIndex = 0) }, reading) },
            suspend { repository.completeQuestionStep(test, answers, planSteps[3]) },
            suspend { repository.completeQuestionStep(test.copy(questionIds = listOf("q#0")), answers, reading) },
        ).forEach { attempt -> shouldThrow<IllegalArgumentException> { attempt() } }
        db.answerDao().answersOf("f").shouldBeEmpty()
        repository.stepsOf("f") shouldBe planSteps
    }

    @Test
    fun laBibliotecaLeeLosTrozosDeLosPasosDeUnaSesionConPlan() = runTest {
        repository.create(ofText("r", "t1", segmentId = "c0", completed = true, startedAt = 1_000))
        repository.createWithSteps(full, planSteps)
        repository.updateStep(
            planSteps[1].copy(completed = true, startedAt = Instant.ofEpochMilli(2_000), status = StepStatus.DONE),
        )
        repository.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0", "c1")
        repository.observeReadingSummaries().first() shouldBe mapOf(
            "t1" to TextReadingSummary(lastReadAt = Instant.ofEpochMilli(2_000), completedChunks = 2),
        )
        // t2 solo está en el plan, sin empezar: tiene sesiones, pero no se ha leído
        repository.hasSessions("t2").shouldBeTrue()
    }

    @Test
    fun seRetomaDesdeElUltimoBloqueGuardadoYNoDesdeElComienzo() = runTest {
        // docs/10 §103, precisado: la única diferencia deliberada con la v6
        repository.create(session)
        repository.saveBlock(session, block, emptyList(), emptyList(), emptyList())
        repository.latestOpenSince(Instant.ofEpochMilli(2_000))!!.id shouldBe "s1"
        repository.openBefore(Instant.ofEpochMilli(3_400)).shouldBeEmpty()
        repository.openBefore(Instant.ofEpochMilli(3_401)).map { it.id } shouldContainExactly listOf("s1")
    }

    // --- v11: la lectura de corrido (fase 9) ---

    /**
     * Los cuatro traductores llevan las dos columnas de la v11 en las dos direcciones, con los valores que
     * no son los de por defecto también: la continuación terminada y la tanda, en una sesión, en su paso 0
     * y en el paso de un plan. Un traductor que se dejara una pasaría con los de por defecto.
     */
    @Test
    fun losTraductoresLlevanLaContinuacionYLaTandaEnLasDosDirecciones() = runTest {
        checkAll(
            PropTestConfig(seed = 20_260_930, iterations = 30),
            Arb.boolean(),
            Arb.element(sittingIds).orNull(),
        ) { continued, sittingId ->
            val read = session.copy(textId = "t1", segmentId = "c0", continuedToEnd = continued, sittingId = sittingId)
            read.toEntity().continuedToEnd shouldBe continued
            read.toEntity().sittingId shouldBe sittingId
            read.toEntity().toRecord() shouldBe read

            val planStep = planSteps[1].copy(continuedToEnd = continued, sittingId = sittingId)
            listOf(SessionStepRecord.mirrorOf(read), planStep).forEach { step ->
                step.toEntity().continuedToEnd shouldBe continued
                step.toEntity().sittingId shouldBe sittingId
                step.toEntity().toRecord() shouldBe step
            }
        }
    }

    /**
     * Una continuación que llega al final de su trozo (`docs/fase-9-contratos/lectura.md` D9 y D10): la
     * sesión y su paso 0 guardan `continuedToEnd` sin `completed`, y la tanda que la encadenó; un `update`
     * posterior no pierde ninguna de las dos; y el trozo queda leído para la biblioteca aunque la sesión
     * no sea completa ni se pueda medir.
     */
    @Test
    fun unaContinuacionTerminadaSeGuardaEnLaSesionYEnSuPasoCeroYUnUpdateNoLaPierde() = runTest {
        val open = ofText("cont", "t1", segmentId = "c2").copy(
            sittingId = "tanda-1",
            activeMillis = 30_000,
            wordsPresented = 200,
        )
        // sin completed: una continuación nunca lo es (G18), y queda fuera del análisis (D9)
        val closed = open.copy(endedAt = Instant.ofEpochMilli(9_000), continuedToEnd = true)
        withSeededDatabase { sessions, _ ->
            sessions.create(open)
            sessions.step("cont", 0)!!.shouldMirror(open)
            sessions.observeCompletedSegmentIds("t1").first().shouldBeEmpty()

            sessions.close(closed, addToTotals = true).shouldBeTrue()
            sessions.get("cont") shouldBe closed
            sessions.step("cont", 0)!!.let {
                it.shouldMirror(closed)
                it.continuedToEnd.shouldBeTrue()
                it.completed.shouldBeFalse()
                it.sittingId shouldBe "tanda-1"
            }

            // un update posterior, por otra cosa, no las pierde
            val later = closed.copy(pauseCount = 2)
            sessions.update(later)
            sessions.get("cont") shouldBe later
            sessions.step("cont", 0)!!.shouldMirror(later)

            // el trozo está leído: completados o continuaciones terminadas
            sessions.observeCompletedSegmentIds("t1").first() shouldBe setOf("c2")
            sessions.observeReadingSummaries().first().getValue("t1").completedChunks shouldBe 1
        }
    }

    /**
     * El marcador de «Seguir leyendo» (`docs/fase-9-contratos/lectura.md` D11): la última palabra del
     * fragmento más reciente **por su cierre** que leyó el trozo, también si es el de un paso de una sesión
     * con plan, cuya fila no nombra ningún trozo. Ni el orden en que se escribieron ni la palabra mayor
     * mandan; un fragmento sin palabra no dice dónde se quedó nadie; null sin fragmentos.
     */
    @Test
    fun laUltimaPalabraLeidaDeUnTrozoEsLaDelFragmentoMasRecienteAunqueSeaDeUnPlan() = runTest {
        repository.lastWordReadIn("c1").shouldBeNull()
        val reading = ofText("r", "t1", segmentId = "c1")
        repository.create(reading)
        // leerlo sin haber guardado ningún fragmento todavía no deja marcador
        repository.lastWordReadIn("c1").shouldBeNull()
        repository.saveBlock(reading, block.copy(id = "r0", sessionId = "r"), emptyList(), emptyList(), emptyList())
        repository.lastWordReadIn("c1") shouldBe 9

        // el paso 1 de una sesión completa sigue leyendo c1 después, desde la palabra 10
        repository.createWithSteps(full, planSteps)
        val step = planSteps[1].copy(startedAt = Instant.ofEpochMilli(5_000))
        repository.saveStepBlock(
            step,
            fragment("f0", "f", stepIndex = 1, endedAt = 8_000, words = 10..140),
            emptyList(),
            emptyList(),
            emptyList(),
        )
        repository.lastWordReadIn("c1") shouldBe 140

        // un fragmento de la primera lectura que se cerró antes y se guarda después, aunque llegue más
        // lejos, no mueve el marcador; uno sin palabra, más reciente, tampoco
        repository.saveBlock(
            reading,
            fragment("r1", "r", stepIndex = 0, endedAt = 4_000, words = 10..300).copy(orderIndex = 1),
            emptyList(),
            emptyList(),
            emptyList(),
        )
        repository.saveStepBlock(
            step,
            fragment("f1", "f", stepIndex = 1, endedAt = 9_000, words = null).copy(orderIndex = 1),
            emptyList(),
            emptyList(),
            emptyList(),
        )
        repository.lastWordReadIn("c1") shouldBe 140

        // el de otro trozo, más reciente todavía, tampoco: es el marcador de ese trozo
        val other = ofText("o", "t1", segmentId = "c0", startedAt = 9_500)
        repository.create(other)
        repository.saveBlock(
            other,
            fragment("o0", "o", stepIndex = 0, endedAt = 10_000, words = 0..400),
            emptyList(),
            emptyList(),
            emptyList(),
        )
        repository.lastWordReadIn("c1") shouldBe 140
        repository.lastWordReadIn("c0") shouldBe 400
        repository.lastWordReadIn("c9").shouldBeNull()
    }

    /** Cada campo que el paso 0 copia de su sesión, uno a uno. */
    private fun SessionStepRecord.shouldMirror(s: SessionRecord) {
        sessionId shouldBe s.id
        stepIndex shouldBe 0
        kind shouldBe SessionStepRecord.kindFor(s.mode)
        mode shouldBe s.mode
        status shouldBe if (s.isOpen) StepStatus.PENDING else StepStatus.DONE
        forLevel shouldBe (s.plannedBy == SessionOrigin.LEVEL_PROGRAM)
        role shouldBe s.role
        textId shouldBe s.textId
        segmentId shouldBe s.segmentId
        textGenre shouldBe s.textGenre
        textDifficultyScore shouldBe s.textDifficultyScore
        difficultyFormulaId shouldBe s.difficultyFormulaId
        config shouldBe s.config
        startedAt shouldBe s.startedAt
        completedAt shouldBe s.endedAt
        completed shouldBe s.completed
        wordsPresented shouldBe s.wordsPresented
        charsPresented shouldBe s.charsPresented
        syllablesPresented shouldBe s.syllablesPresented
        activeMillis shouldBe s.activeMillis
        nominalMillis shouldBe s.nominalMillis
        nominalWpm shouldBe s.nominalWpm
        achievedWpm shouldBe s.achievedWpm
        backtrackCount shouldBe s.backtrackCount
        timingValid shouldBe s.timingValid
        timingJitterP95Nanos shouldBe s.timingJitterP95Nanos
        extractionQualityLow shouldBe s.extractionQualityLow
        excludedFromAnalysis shouldBe s.excludedFromAnalysis
        comprehension shouldBe s.comprehension
        comprehensionCorrected shouldBe s.comprehensionCorrected
        effectiveWpm shouldBe s.effectiveWpm
        scoreFormulaId shouldBe s.scoreFormulaId
        continuedToEnd shouldBe s.continuedToEnd
        sittingId shouldBe s.sittingId
    }

    /** Una escritura al azar de [cadaEscrituraDeUnaSesionDeUnTextoDejaSuPasoCeroIgualAElla]. */
    private data class Write(
        val close: Boolean,
        val ending: Ending,
        val words: Int,
        val comprehension: Double?,
        val via: Via,
    )

    /** Por dónde entra la escritura: las tres vías que escriben una sesión ya creada. */
    private enum class Via { UPDATE, BLOCK, CLOSE }

    /**
     * Cómo deja el trozo una escritura: sin terminar, visto entero (`completed`) o terminado por una
     * continuación (`continuedToEnd`, v11). Excluyentes, como en `SessionLifecycle.finish`.
     */
    private enum class Ending { UNFINISHED, COMPLETED, CONTINUED_TO_END }

    /**
     * Una base como la del móvil, con el perfil `local` y los niveles sembrados: la de [open] nace sin
     * ellos, y `close` suma a esa fila. Las muestras van a la misma `timing.db`.
     */
    private suspend fun withSeededDatabase(test: suspend (RoomSessionRepository, LectioDatabase) -> Unit) {
        val context: Context = ApplicationProvider.getApplicationContext()
        val seeded = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(Instant.ofEpochMilli(0), ZoneOffset.UTC)))
            .build()
        try {
            test(RoomSessionRepository(seeded.sessionDao(), seeded.blockDao(), timingDb.timingDao(), clock), seeded)
        } finally {
            seeded.close()
        }
    }

    private fun answer(
        questionId: String,
        answeredAt: Instant?,
    ) = AnswerRecord(
        sessionId = "f", blockId = null, questionId = questionId, selectedIndex = 0, isCorrect = true,
        responseMillis = 3_000, confidence = null, delayBucket = DelayBucket.IMMEDIATE, stepIndex = 1,
        answeredAt = answeredAt,
    )

    /** Una sesión completa, sin texto propio. Con `get()`: [session] se inicializa después. */
    private val full get() = session.copy(id = "f", planKind = SessionPlanKind.FULL)

    /** Tres pasos: un calentamiento, una lectura del trozo c1 de t1 y sus preguntas; y un cuarto de t2. */
    private val planSteps get() = listOf(
        SessionStepRecord("f", 0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, config = snapshot),
        SessionStepRecord(
            "f", 1, BlockKind.RSVP, ReadingMode.RSVP, textId = "t1", segmentId = "c1",
            textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
            targetWpm = 300, config = snapshot,
        ),
        SessionStepRecord(
            "f",
            2,
            BlockKind.TEST,
            ReadingMode.COMPREHENSION_TEST,
            aboutStepIndex = 1,
            delayBucket = DelayBucket.IMMEDIATE,
            questionCount = 3,
            config = snapshot,
        ),
        SessionStepRecord("f", 3, BlockKind.REAL_TEXT, ReadingMode.GUIDED_FIXATIONS, textId = "t2", config = snapshot),
    )

    /** Una sesión de un texto, con su trozo; el resto como [session]. */
    private fun ofText(
        id: String,
        textId: String,
        segmentId: String? = null,
        completed: Boolean = false,
        startedAt: Long = 1_000,
    ) = session.copy(
        id = id,
        textId = textId,
        segmentId = segmentId,
        completed = completed,
        startedAt = Instant.ofEpochMilli(startedAt),
    )

    /**
     * Un fragmento como [block] —el primero de su sesión, `orderIndex` 0—, de la sesión y el paso dados, que
     * se cerró en [endedAt] (ms) y cubrió las palabras [words] del trozo; null = ninguna (`RecordBlock.NO_WORD`).
     */
    private fun fragment(
        id: String,
        sessionId: String,
        stepIndex: Int,
        endedAt: Long,
        words: IntRange?,
    ) = block.copy(
        id = id,
        sessionId = sessionId,
        stepIndex = stepIndex,
        startedAt = Instant.ofEpochMilli(endedAt - 500),
        endedAt = Instant.ofEpochMilli(endedAt),
        startWordIndex = words?.first ?: RecordBlock.NO_WORD,
        endWordIndex = words?.last ?: RecordBlock.NO_WORD,
    )

    /** Tandas de lectura de corrido: como las escribe el lector, un identificador por tanda. */
    private val sittingIds = listOf("tanda-1", "0b7c9e2a-4f1d-4c3b-9a8e-5d6f7a8b9c0d")

    private val snapshot = SessionConfigSnapshot.of(
        UserPreferences(readerTheme = ReaderTheme.LIGHT, orpEnabled = true),
        lexiconId = "NONE",
        orpAbSeed = 7L,
    )

    private val session = SessionRecord(
        id = "s1", profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
        mode = ReadingMode.RSVP_ORP, textId = null, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.NARRATIVA_SENCILLA,
        textDifficultyScore = 0.35, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0,
        nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
        speedAdjustCount = 0, completed = false, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = true, timingJitterP95Nanos = 0, displayRefreshHz = 120f,
        deviceModel = "test", appVersionCode = 1, config = snapshot,
    )

    private val block = BlockRecord(
        id = "b1", sessionId = "s1", orderIndex = 0, kind = BlockKind.RSVP_ORP, mode = ReadingMode.RSVP_ORP,
        startedAt = Instant.ofEpochMilli(1_200), endedAt = Instant.ofEpochMilli(3_400), nominalWpm = 300,
        achievedWpm = 298.0, wordsPresented = 10, charsPresented = 47, syllablesPresented = 16, itemsPresented = 13,
        activeMillis = 2_010, nominalMillis = 2_000, backtrackCount = 0, timingErrorMeanNanos = 2_000_000,
        timingJitterP95Nanos = 4_000_000, timingValid = true, timingErrorSignedNanos = 500_000,
        timingEventCount = 12, comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = 0, endWordIndex = 9,
    )

    private val segment = BlockSegmentRecord(
        blockId = "b1",
        segmentIndex = 0,
        nominalWpm = 300,
        startItem = 0,
        wordsPresented = 10,
        activeMillis = 2_010,
        nominalMillis = 2_000,
        timingErrorMeanNanos = 2_000_000,
        timingJitterP95Nanos = 4_000_000,
    )

    private val sample = PresentationSampleRecord(
        blockId = "b1", segmentIndex = 0, itemIndex = 3, wordIndex = 2, itemChars = 4, itemWords = 1,
        nominalDurationNanos = 200_000_000, actualDurationNanos = null, nominalOnsetNanos = 600_000_000,
        onsetOffsetNanos = 600_000_000, orpIndex = 1, orpStrategyId = "PROPORTIONAL", anchorRelaxed = false,
    )

    private val event =
        InteractionRecord("b1", 0, 900_000_000, InteractionType.SPEED_UP, wordIndex = 4, valueAfter = 325)
}
