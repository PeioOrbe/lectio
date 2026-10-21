package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.dao.TextReadingRow
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.InteractionType
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.throwables.shouldThrow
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
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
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

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SessionDaoTest {
    private lateinit var db: LectioDatabase

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun laSesionGuardaSuConfiguracionCongeladaEntera() = runTest {
        db.textDao().insert(text)
        val snapshot = SessionConfigSnapshot.of(
            UserPreferences(readerTheme = ReaderTheme.SEPIA, orpEnabled = true, pacerWpm = 300),
            lexiconId = "NONE",
            orpAbSeed = 42L,
        )
        db.sessionDao().insert(session(snapshot = snapshot))
        val read = db.sessionDao().get("s1")!!
        read.config shouldBe snapshot
        read.config.questionTypeWeights.getValue(QuestionType.MAIN_IDEA) shouldBe 1.5
        read.config.maxWpm shouldBe 900
        read.startedAt shouldBe Instant.ofEpochMilli(1_000)
        read.textGenre shouldBe TextGenre.DIVULGACION
        read.textDifficultyScore shouldBe 0.4
        db.sessionDao().observeAll().first().map { it.id } shouldContainExactly listOf("s1")

        // los cuatro campos de la página que estrena la v12 (G588), con un valor y con el otro, también en el
        // paso: los tres booleanos admiten nulo y no se pueden quedar en «no se registró» por el camino
        val page = snapshot.copy(lineHeightEm = 1.6f, justified = true, hyphenated = false, pageTurnAnimated = true)
        val paged = sessionEntity(id = "s2").copy(config = page)
        db.sessionDao().insertReading(paged)
        db.sessionDao().get("s2")!!.config shouldBe page
        db.sessionDao().step("s2", 0)!!.config shouldBe page

        // y el de la v13, el desplazamiento continuo, con sus tres valores: true, false y «no se registró»
        listOf(true, false, null).forEachIndexed { i, scroll ->
            val scrolled = page.copy(continuousScroll = scroll)
            db.sessionDao().insertReading(sessionEntity(id = "s3-$i").copy(config = scrolled))
            db.sessionDao().get("s3-$i")!!.config shouldBe scrolled
            db.sessionDao().step("s3-$i", 0)!!.config shouldBe scrolled
        }
    }

    @Test
    fun unBloqueSeGuardaConSusSegmentosYEventosYLaSesionAlDia() = runTest {
        val dao = db.sessionDao()
        dao.insert(session())
        dao.saveBlock(session().copy(wordsPresented = 10), block, listOf(segment), listOf(event))
        dao.get("s1")!!.wordsPresented shouldBe 10
        db.blockDao().blocksOf("s1") shouldContainExactly listOf(block)
        db.blockDao().segmentsOf("b1") shouldContainExactly listOf(segment)
        db.blockDao().eventsOf("b1").map { it.copy(rowId = 0) } shouldContainExactly listOf(event)
    }

    @Test
    fun seOfreceRetomarSoloLaSesionAbiertaReciente() = runTest {
        val dao = db.sessionDao()
        dao.insert(session())
        dao.latestOpenSince(Instant.ofEpochMilli(0))!!.id shouldBe "s1"
        dao.latestOpenSince(Instant.ofEpochMilli(5_000)).shouldBeNull()
        dao.openBefore(Instant.ofEpochMilli(5_000)).map { it.id } shouldContainExactly listOf("s1")
        dao.update(session().copy(endedAt = Instant.ofEpochMilli(3_000)))
        dao.latestOpenSince(Instant.ofEpochMilli(0)).shouldBeNull()
    }

    @Test
    fun deUnTextoSeSabenSusSesionesLaUltimaYSiTieneAlguna() = runTest {
        val dao = db.sessionDao()
        dao.hasSessions("t1").shouldBeFalse()
        dao.insertReading(sessionEntity(id = "a", startedAt = Instant.ofEpochMilli(1_000), completed = true))
        dao.insertReading(sessionEntity(id = "b", startedAt = Instant.ofEpochMilli(3_000)))
        dao.insertReading(sessionEntity(id = "c", startedAt = Instant.ofEpochMilli(2_000), completed = true))
        dao.insertReading(sessionEntity(id = "otro", textId = "t2", startedAt = Instant.ofEpochMilli(9_000)))
        dao.insertReading(sessionEntity(id = "drill", textId = null, startedAt = Instant.ofEpochMilli(9_500)))
        dao.hasSessions("t1").shouldBeTrue()
        dao.hasSessions("t3").shouldBeFalse()
        // la última lectura es la última empezada, acabada o no
        dao.observeOfText("t1").first().map { it.id } shouldContainExactly listOf("b", "c", "a")
    }

    @Test
    fun seRepiteElUltimoTrozoLeidoEnteroAunqueDespuesHayaUnoAMedias() = runTest {
        // docs/10 §70d: repetir es el último trozo completado; la última sesión, a medias, es seguir
        val dao = db.sessionDao()
        dao.latestCompletedOfText("t1").shouldBeNull()
        dao.insertReading(
            sessionEntity(id = "a", segmentId = "c0", completed = true, startedAt = Instant.ofEpochMilli(1_000)),
        )
        dao.insertReading(
            sessionEntity(id = "b", segmentId = "c1", completed = true, startedAt = Instant.ofEpochMilli(2_000)),
        )
        dao.insertReading(
            sessionEntity(id = "c", segmentId = "c2", completed = false, startedAt = Instant.ofEpochMilli(3_000)),
        )
        dao.latestCompletedOfText("t1")!!.segmentId shouldBe "c1"
        // una sesión completada sin trozo (fase 1, el texto entero) no es un trozo que repetir
        dao.insertReading(
            sessionEntity(id = "d", segmentId = null, completed = true, startedAt = Instant.ofEpochMilli(4_000)),
        )
        dao.latestCompletedOfText("t1")!!.sessionId shouldBe "b"
        // ni cuenta la de otro texto
        dao.insertReading(
            sessionEntity(
                id = "e",
                textId = "t2",
                segmentId = "c9",
                completed = true,
                startedAt = Instant.ofEpochMilli(5_000),
            ),
        )
        dao.latestCompletedOfText("t1")!!.sessionId shouldBe "b"
        dao.latestCompletedOfText("t2")!!.sessionId shouldBe "e"
    }

    @Test
    fun losTrozosLeidosSonLosDeSesionesCompletadasDelTextoSinRepetir() = runTest {
        val dao = db.sessionDao()
        dao.insertReading(sessionEntity(id = "1", segmentId = "c0", completed = true))
        dao.insertReading(sessionEntity(id = "2", segmentId = "c0", completed = true))
        dao.insertReading(sessionEntity(id = "3", segmentId = "c1", completed = true))
        dao.insertReading(sessionEntity(id = "4", segmentId = "c2", completed = false))
        dao.insertReading(sessionEntity(id = "5", segmentId = null, completed = true))
        dao.insertReading(sessionEntity(id = "6", textId = "t2", segmentId = "c3", completed = true))
        dao.completedSegmentIds("t1") shouldContainExactlyInAnyOrder listOf("c0", "c1")
        dao.observeCompletedSegmentIds("t1").first() shouldContainExactlyInAnyOrder listOf("c0", "c1")
        dao.completedSegmentIds("t9").shouldBeEmpty()
    }

    @Test
    fun losTrozosLeidosCoincidenConLosCalculadosAMano() = runTest {
        // Sesiones al azar, con semilla (CLAUDE.md), entre dos textos y cinco trozos
        val sessionArb = Arb.bind(
            Arb.element("t1", "t2"),
            Arb.element("c0", "c1", "c2", "c3", "c4").orNull(0.2),
            Arb.boolean(),
        ) { textId, segmentId, completed -> Triple(textId, segmentId, completed) }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_918, iterations = 30), Arb.list(sessionArb, 0..12)) { sessions ->
            run++
            val textIds = mapOf("t1" to "t1-$run", "t2" to "t2-$run")
            sessions.forEachIndexed { i, (textId, segmentId, completed) ->
                db.sessionDao().insertReading(
                    sessionEntity(
                        id = "$run-$i",
                        textId = textIds.getValue(textId),
                        segmentId = segmentId,
                        completed = completed,
                    ),
                )
            }
            val expected = sessions.filter { it.first == "t1" && it.third }.mapNotNull { it.second }.distinct()
            db.sessionDao().completedSegmentIds("t1-$run") shouldContainExactlyInAnyOrder expected
            db.sessionDao().hasSessions("t1-$run") shouldBe sessions.any { it.first == "t1" }
        }
    }

    @Test
    fun elResumenDeCadaTextoEsSuUltimaSesionYSusTrozosLeidosEnteros() = runTest {
        val dao = db.sessionDao()
        dao.observeReadingSummaries().first().shouldBeEmpty()
        dao.insertReading(
            sessionEntity(id = "a", segmentId = "c0", completed = true, startedAt = Instant.ofEpochMilli(1_000)),
        )
        dao.insertReading(
            sessionEntity(id = "b", segmentId = "c0", completed = true, startedAt = Instant.ofEpochMilli(2_000)),
        )
        // la última lectura cuenta aunque se quedara a medias, pero su trozo no está leído
        dao.insertReading(
            sessionEntity(id = "c", segmentId = "c1", completed = false, startedAt = Instant.ofEpochMilli(5_000)),
        )
        // una sesión completada sin trozo (fase 1, el texto entero) no es un trozo leído
        dao.insertReading(
            sessionEntity(id = "d", segmentId = null, completed = true, startedAt = Instant.ofEpochMilli(3_000)),
        )
        dao.insertReading(
            sessionEntity(
                id = "e",
                textId = "t2",
                segmentId = "c9",
                completed = false,
                startedAt = Instant.ofEpochMilli(4_000),
            ),
        )
        // un drill puro no es de ningún texto
        dao.insertReading(
            sessionEntity(id = "drill", textId = null, completed = true, startedAt = Instant.ofEpochMilli(9_000)),
        )
        dao.observeReadingSummaries().first().associateBy { it.textId } shouldBe mapOf(
            // …pero sí que ese texto se leyó entero antes de los trozos: la sesión "d"
            "t1" to TextReadingRow(
                "t1",
                lastReadAt = Instant.ofEpochMilli(5_000),
                completedSegments = 1,
                readWholeBeforeChunks = true,
            ),
            "t2" to TextReadingRow(
                "t2",
                lastReadAt = Instant.ofEpochMilli(4_000),
                completedSegments = 0,
                readWholeBeforeChunks = false,
            ),
        )
    }

    @Test
    fun losResumenesCoincidenConLosCalculadosAMano() = runTest {
        // Sesiones al azar, con semilla (CLAUDE.md), entre dos textos, cinco trozos y diez instantes
        val sessionArb = Arb.bind(
            Arb.element("t1", "t2"),
            Arb.element("c0", "c1", "c2", "c3", "c4").orNull(0.2),
            Arb.boolean(),
            Arb.long(0L..9_000L),
        ) { textId, segmentId, completed, at -> Session(textId, segmentId, completed, Instant.ofEpochMilli(at)) }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_919, iterations = 30), Arb.list(sessionArb, 0..12)) { sessions ->
            run++
            val textIds = mapOf("t1" to "t1-$run", "t2" to "t2-$run")
            sessions.forEachIndexed { i, s ->
                db.sessionDao().insertReading(
                    sessionEntity(
                        id = "$run-$i",
                        textId = textIds.getValue(s.textId),
                        segmentId = s.segmentId,
                        completed = s.completed,
                        startedAt = s.startedAt,
                    ),
                )
            }
            val expected = sessions.groupBy { textIds.getValue(it.textId) }.mapValues { (textId, ofText) ->
                TextReadingRow(
                    textId = textId,
                    lastReadAt = ofText.maxOf { it.startedAt },
                    completedSegments = ofText.filter { it.completed }.mapNotNull { it.segmentId }.distinct().size,
                    readWholeBeforeChunks = ofText.any { it.completed && it.segmentId == null },
                )
            }
            db.sessionDao().observeReadingSummaries().first()
                .filter { it.textId in textIds.values }
                .associateBy { it.textId } shouldBe expected
        }
    }

    // --- v7: los pasos (docs/03 §2.4) ---

    @Test
    fun laBibliotecaCuentaLosTrozosQueUnaSesionConPlanLeeEnSusPasos() = runTest {
        val dao = db.sessionDao()
        // una lectura libre de t1, el trozo c0, entera
        dao.insertReading(sessionEntity(id = "r", segmentId = "c0", completed = true, startedAt = ms(1_000)))
        // una sesión completa sin texto propio: un calentamiento, c1 entero, c2 a medias y c3 de t2 sin empezar
        dao.insertWithSteps(
            fullSessionEntity("f", startedAt = ms(2_000)),
            listOf(
                stepEntity("f", 0, textId = null, completed = true, startedAt = ms(2_000), completedAt = ms(2_100)),
                stepEntity("f", 1, segmentId = "c1", completed = true, startedAt = ms(2_200), completedAt = ms(2_500)),
                stepEntity("f", 3, segmentId = "c2", startedAt = ms(2_600)),
                stepEntity("f", 5, textId = "t2", segmentId = "c3"),
            ),
        )
        dao.completedSegmentIds("t1") shouldContainExactlyInAnyOrder listOf("c0", "c1")
        dao.observeCompletedSegmentIds("t1").first() shouldContainExactlyInAnyOrder listOf("c0", "c1")
        dao.completedSegmentIds("t2").shouldBeEmpty()
        // el trozo que se repite es el del paso, no el de la fila de la sesión, que no tiene
        dao.latestCompletedOfText("t1")!!.let { (it.sessionId to it.segmentId) shouldBe ("f" to "c1") }
        // un texto que solo está en el plan tiene sesiones: se quita de la biblioteca, no se borra
        dao.hasSessions("t2").shouldBeTrue()
        dao.hasSessions("t3").shouldBeFalse()
        // la última lectura de t1 es la de c2, a medias; t2 no se ha empezado a leer y no sale
        dao.observeReadingSummaries().first() shouldContainExactly listOf(
            TextReadingRow("t1", lastReadAt = ms(2_600), completedSegments = 2, readWholeBeforeChunks = false),
        )
    }

    @Test
    fun lasLecturasDeUnTextoSonSusPasosEmpezadosDeCualquierSesionLaMasRecientePrimero() = runTest {
        // de ellas salen seguir y repetir: la lectura libre a medias en c0 ya no es la última
        val dao = db.sessionDao()
        dao.insertReading(sessionEntity(id = "r", segmentId = "c0", startedAt = ms(1_000)))
        dao.insertWithSteps(
            fullSessionEntity("f", startedAt = ms(2_000)),
            listOf(
                stepEntity("f", 0, textId = null, completed = true, startedAt = ms(2_000), completedAt = ms(2_100)),
                stepEntity("f", 1, segmentId = "c0", completed = true, startedAt = ms(2_200), completedAt = ms(2_500)),
                // dos pasos que empiezan en el mismo instante: el de índice mayor, primero
                stepEntity("f", 3, segmentId = "c1", completed = true, startedAt = ms(2_600), completedAt = ms(2_900)),
                stepEntity("f", 5, segmentId = "c2", startedAt = ms(2_600)),
                // sin empezar: no es una lectura
                stepEntity("f", 7, segmentId = "c3"),
                stepEntity("f", 8, textId = "t2", segmentId = "d0", startedAt = ms(3_000)),
            ),
        )
        dao.observeStartedStepsOfText("t1").first().map { it.sessionId to it.stepIndex } shouldContainExactly
            listOf("f" to 5, "f" to 3, "f" to 1, "r" to 0)
        dao.observeStartedStepsOfText("t2").first().map { it.segmentId } shouldContainExactly listOf("d0")
        dao.observeStartedStepsOfText("t3").first().shouldBeEmpty()
    }

    @Test
    fun unaSesionConPlanNaceConTodosSusPasosONoNace() = runTest {
        val dao = db.sessionDao()
        val steps = listOf(stepEntity("f", 2, textId = null), stepEntity("f", 0, textId = null), stepEntity("f", 1))
        dao.insertWithSteps(fullSessionEntity("f"), steps)
        dao.stepsOf("f").map { it.stepIndex } shouldContainExactly listOf(0, 1, 2)
        dao.observeSteps("f").first() shouldBe steps.sortedBy { it.stepIndex }
        dao.step("f", 1) shouldBe steps[2]
        dao.step("f", 9).shouldBeNull()
        dao.get("f")!!.planKind shouldBe SessionPlanKind.FULL

        // dos pasos con el mismo índice: ni la sesión ni ningún paso
        shouldThrow<SQLiteConstraintException> {
            dao.insertWithSteps(fullSessionEntity("g"), listOf(stepEntity("g", 0), stepEntity("g", 0)))
        }
        dao.get("g").shouldBeNull()
        dao.stepsOf("g").shouldBeEmpty()
    }

    @Test
    fun variosPasosSeActualizanTodosONinguno() = runTest {
        val dao = db.sessionDao()
        dao.insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0), stepEntity("f", 1)))
        val prepared = dao.step("f", 0)!!.copy(questionSetId = "q", questionIds = listOf("q#0", "q#2"))
        shouldThrow<IllegalStateException> { dao.updateSteps(listOf(prepared, stepEntity("f", 7))) }
        dao.step("f", 0)!!.questionSetId.shouldBeNull()

        dao.updateSteps(listOf(prepared, dao.step("f", 1)!!.copy(questionIds = listOf("q#1"))))
        dao.step("f", 0) shouldBe prepared
        dao.step("f", 1)!!.questionIds shouldContainExactly listOf("q#1")
        dao.updateStep(stepEntity("f", 7)) shouldBe 0
    }

    @Test
    fun escribirUnaSesionDeUnTextoDejaSuPasoCeroAlDiaEnLaMismaTransaccion() = runTest {
        val dao = db.sessionDao()
        val open = sessionEntity()
        dao.insertReading(open)
        val closed = open.copy(endedAt = ms(9_000), completed = true, wordsPresented = 400, comprehension = 0.75)
        val seen = mutableListOf<SessionStepEntity?>()
        dao.updateMirrored(closed) { previous ->
            seen += previous
            stepZeroOf(closed)
        }
        seen shouldContainExactly listOf(stepZeroOf(open))
        dao.get("s1") shouldBe closed
        dao.step("s1", 0) shouldBe stepZeroOf(closed)

        // un paso 0 que falta se crea
        dao.insert(sessionEntity(id = "sin-paso"))
        dao.updateMirrored(sessionEntity(id = "sin-paso")) { previous ->
            previous.shouldBeNull()
            stepZeroOf(sessionEntity(id = "sin-paso"))
        }
        dao.step("sin-paso", 0) shouldBe stepZeroOf(sessionEntity(id = "sin-paso"))

        // una sesión que no existe no escribe nada, como update
        dao.updateMirrored(sessionEntity(id = "nadie")) { error("no se llega a pedir el espejo") }
        dao.stepsOf("nadie").shouldBeEmpty()

        // un espejo que no es el paso 0 de su sesión deshace también la sesión
        shouldThrow<IllegalStateException> {
            dao.updateMirrored(closed.copy(wordsPresented = 1)) { stepZeroOf(closed).copy(stepIndex = 1) }
        }
        dao.get("s1")!!.wordsPresented shouldBe 400
    }

    @Test
    fun unFragmentoDeUnaSesionDeUnTextoGuardaTambienSuPasoCero() = runTest {
        val dao = db.sessionDao()
        dao.insertReading(session())
        val updated = session().copy(wordsPresented = 10)
        dao.saveBlockMirrored(updated, { stepZeroOf(updated) }, block, listOf(segment), listOf(event))
        dao.get("s1") shouldBe updated
        dao.step("s1", 0) shouldBe stepZeroOf(updated)
        db.blockDao().blocksOf("s1") shouldContainExactly listOf(block)
        db.blockDao().segmentsOf("b1") shouldContainExactly listOf(segment)
    }

    /**
     * `close` (revisión de cierre de la fase 5) es una escritura de la sesión más: en una `READING`,
     * `closeMirrored` cierra también su paso 0, en la transacción que suma la sesión al perfil. Sin la
     * fila del perfil no queda ni la sesión cerrada ni el paso; la de una sesión con plan no toca sus pasos.
     */
    @Test
    fun cerrarUnaSesionDeUnTextoCierraSuPasoCeroYSumaAlPerfilEnLaMismaTransaccion() = runTest {
        val open = sessionEntity(segmentId = "c0")
        val closed = open.copy(endedAt = ms(9_000), completed = true, activeMillis = 90_000, wordsPresented = 400)

        // la base de estas pruebas nace sin el perfil sembrado
        db.sessionDao().insertReading(open)
        shouldThrow<IllegalStateException> {
            db.sessionDao().closeMirrored(closed, addToTotals = true) { stepZeroOf(closed) }
        }
        db.sessionDao().get("s1") shouldBe open
        db.sessionDao().step("s1", 0) shouldBe stepZeroOf(open)

        val context: Context = ApplicationProvider.getApplicationContext()
        val seeded = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(ms(0), ZoneOffset.UTC)))
            .build()
        try {
            val dao = seeded.sessionDao()
            dao.insertReading(open)
            val seen = mutableListOf<SessionStepEntity?>()
            dao.closeMirrored(closed, addToTotals = true) { previous ->
                seen += previous
                stepZeroOf(closed)
            }.shouldBeTrue()
            seen shouldContainExactly listOf(stepZeroOf(open))
            dao.get("s1") shouldBe closed
            dao.step("s1", 0) shouldBe stepZeroOf(closed)
            dao.step("s1", 0)!!.status shouldBe StepStatus.DONE
            dao.completedSegmentIds("t1") shouldContainExactly listOf("c0")
            seeded.profileDao().get("local")!!.let {
                it.totalSessions shouldBe 1
                it.totalActiveMillis shouldBe 90_000
                it.totalWordsProcessed shouldBe 400
            }

            // otra vez, con otro cierre: lo guarda con su paso y no suma, porque la fila ya estaba cerrada
            val again = closed.copy(endedAt = ms(9_500))
            dao.closeMirrored(again, addToTotals = true) { stepZeroOf(again) }.shouldBeFalse()
            dao.step("s1", 0) shouldBe stepZeroOf(again)
            seeded.profileDao().get("local")!!.totalSessions shouldBe 1

            // un espejo que no es el paso 0 de su sesión deshace el cierre entero, también la suma
            dao.insertReading(open.copy(id = "s2"))
            val wrong = closed.copy(id = "s2")
            shouldThrow<IllegalStateException> {
                dao.closeMirrored(wrong, addToTotals = true) { stepZeroOf(wrong).copy(stepIndex = 1) }
            }
            dao.get("s2")!!.endedAt.shouldBeNull()
            seeded.profileDao().get("local")!!.totalSessions shouldBe 1

            // el cierre de una sesión con plan no toca sus pasos: los escribe el dominio
            dao.insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0)))
            dao.close(fullSessionEntity("f").copy(endedAt = ms(9_000)), addToTotals = true).shouldBeTrue()
            dao.stepsOf("f") shouldContainExactly listOf(stepEntity("f", 0))
            seeded.profileDao().get("local")!!.totalSessions shouldBe 2
        } finally {
            seeded.close()
        }
    }

    @Test
    fun unFragmentoDeUnPasoSeGuardaConSuPasoAlDiaOSinNada() = runTest {
        val dao = db.sessionDao()
        dao.insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0, textId = null), stepEntity("f", 1)))
        val reading = dao.step("f", 1)!!.copy(startedAt = ms(1_200), wordsPresented = 10)
        val fragment = block.copy(id = "fb", sessionId = "f", stepIndex = 1)
        dao.saveStepBlock(reading, fragment, listOf(segment.copy(blockId = "fb")), emptyList())
        dao.step("f", 1) shouldBe reading
        db.blockDao().blocksOf("f") shouldContainExactly listOf(fragment)
        // la sesión con plan no tiene espejo: su fila no se tocó y su paso 0 tampoco
        dao.step("f", 0) shouldBe stepEntity("f", 0, textId = null)

        // el mismo fragmento otra vez, con el paso cambiado: la clave repetida deshace también el paso,
        // que se escribe antes que el fragmento
        shouldThrow<SQLiteConstraintException> {
            dao.saveStepBlock(reading.copy(wordsPresented = 99), fragment, emptyList(), emptyList())
        }
        dao.step("f", 1) shouldBe reading

        // el fragmento de un paso que no está en el plan no entra
        shouldThrow<IllegalStateException> {
            dao.saveStepBlock(
                stepEntity("f", 7),
                block.copy(id = "otro", sessionId = "f", stepIndex = 7),
                emptyList(),
                emptyList(),
            )
        }
        db.blockDao().blocksOf("f").map { it.id } shouldContainExactly listOf("fb")
    }

    @Test
    fun conLaSesionElFragmentoDeUnPasoLaPoneAlDiaEnLaMismaTransaccion() = runTest {
        // RecordStepBlock, fase 6: los agregados del paso y los de su sesión, a la vez o ninguno
        val dao = db.sessionDao()
        dao.insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0, textId = null), stepEntity("f", 1)))
        val reading = dao.step("f", 1)!!.copy(startedAt = ms(1_200), wordsPresented = 10)
        val session = fullSessionEntity("f").copy(wordsPresented = 10, activeMillis = 2_016)
        val fragment = block.copy(id = "fb", sessionId = "f", stepIndex = 1)
        dao.saveStepBlockAndSession(session, reading, fragment, listOf(segment.copy(blockId = "fb")), emptyList())
        dao.get("f") shouldBe session
        dao.step("f", 1) shouldBe reading

        // el fragmento repetido deshace también la sesión, que se escribe la primera
        shouldThrow<SQLiteConstraintException> {
            dao.saveStepBlockAndSession(session.copy(wordsPresented = 99), reading, fragment, emptyList(), emptyList())
        }
        dao.get("f") shouldBe session

        // sin la sesión no se escribe nada
        shouldThrow<IllegalStateException> {
            dao.saveStepBlockAndSession(
                fullSessionEntity("otra"),
                reading,
                fragment.copy(id = "fc"),
                emptyList(),
                emptyList(),
            )
        }
        db.blockDao().blocksOf("f").map { it.id } shouldContainExactly listOf("fb")
    }

    @Test
    fun unFragmentoQueLlegaTardeNoReabreNiElPasoNiLaSesionQueSeCerraronMientras() = runTest {
        // RecordStepBlock lee la sesión y el paso fuera de la transacción y escribe las filas enteras:
        // si entre medias se cerraron, lo que escribe los devolvería a como los leyó
        val dao = db.sessionDao()
        dao.insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0, textId = null), stepEntity("f", 1)))
        val session = dao.get("f")!!
        val pending = dao.step("f", 1)!!
        val fragment = block.copy(id = "fb", sessionId = "f", stepIndex = 1)

        // el lector cerró el paso («he terminado») y llega un último guardado
        val done = pending.copy(status = StepStatus.DONE, completed = true, completedAt = ms(5_000))
        dao.updateSteps(listOf(done))
        shouldThrow<IllegalStateException> {
            dao.saveStepBlockAndSession(
                session.copy(wordsPresented = 10),
                pending.copy(wordsPresented = 10),
                fragment,
                emptyList(),
                emptyList(),
            )
        }
        shouldThrow<IllegalStateException> {
            dao.saveStepBlock(pending.copy(wordsPresented = 10), fragment, emptyList(), emptyList())
        }
        dao.step("f", 1) shouldBe done
        dao.get("f") shouldBe session

        // «Salir» cerró la sesión mientras se guardaba un fragmento de un paso todavía pendiente
        dao.insertWithSteps(fullSessionEntity("g"), listOf(stepEntity("g", 0)))
        val open = dao.get("g")!!
        val closed = open.copy(endedAt = ms(9_000))
        dao.update(closed)
        shouldThrow<IllegalStateException> {
            dao.saveStepBlockAndSession(
                open.copy(wordsPresented = 10),
                stepEntity("g", 0).copy(wordsPresented = 10),
                block.copy(id = "gb", sessionId = "g", stepIndex = 0),
                emptyList(),
                emptyList(),
            )
        }
        dao.get("g") shouldBe closed
        dao.step("g", 0) shouldBe stepEntity("g", 0)
        db.blockDao().blocksOf("f").shouldBeEmpty()
        db.blockDao().blocksOf("g").shouldBeEmpty()
    }

    @Test
    fun unPasoDePreguntasSeCompletaConSusRespuestasYSusPasosUnaSolaVez() = runTest {
        val dao = db.sessionDao()
        dao.insertWithSteps(
            fullSessionEntity("f"),
            listOf(stepEntity("f", 3), stepEntity("f", 4, textId = null), stepEntity("f", 10, textId = null)),
        )
        val test = dao.step("f", 4)!!.copy(status = StepStatus.DONE, completedAt = ms(5_000))
        val reading = dao.step("f", 3)!!.copy(comprehension = 2.0 / 3)
        val retention = dao.step("f", 10)!!.copy(questionSetId = "q", questionIds = listOf("q#1", "q#3"))
        val answers = listOf(answer("q#0"), answer("q#2"))

        // un paso que no existe entre los que cambian: ni respuestas ni pasos
        shouldThrow<IllegalStateException> { dao.completeQuestionStep(test, answers, listOf(stepEntity("f", 99))) }
        db.answerDao().answersOf("f").shouldBeEmpty()
        dao.step("f", 4)!!.status shouldBe StepStatus.PENDING

        dao.completeQuestionStep(test, answers, listOf(reading, retention)).shouldBeTrue()
        db.answerDao().answersOf("f").map { it.questionId to it.stepIndex } shouldContainExactlyInAnyOrder
            listOf("q#0" to 3, "q#2" to 3)
        dao.stepsOf("f") shouldContainExactly listOf(reading, test, retention)

        // otra vez, tras morir la app entre guardar y seguir: no puntúa dos veces
        dao.completeQuestionStep(test, answers, listOf(reading, retention)).shouldBeFalse()
        db.answerDao().answersOf("f").size shouldBe 2
    }

    @Test
    fun laVentanaDeRetomarCuentaDesdeLaUltimaActividadGuardada() = runTest {
        // docs/10 §103, precisado el 23-09-2026: el mayor de startedAt, los fragmentos y los pasos
        val dao = db.sessionDao()
        dao.insertReading(sessionEntity(id = "a", startedAt = ms(1_000)))
        dao.saveBlock(
            sessionEntity(id = "a", startedAt = ms(1_000)),
            block.copy(id = "ba", sessionId = "a", endedAt = ms(40_000)),
            emptyList(),
            emptyList(),
        )
        // empezó hace mucho, pero guardó un fragmento después de :since
        dao.latestOpenSince(ms(30_000))!!.id shouldBe "a"
        dao.latestOpenSince(ms(40_001)).shouldBeNull()
        dao.openBefore(ms(40_000)).shouldBeEmpty()
        dao.openBefore(ms(40_001)).map { it.id } shouldContainExactly listOf("a")

        // una con plan, empezada antes, que terminó un paso más tarde: es la más reciente
        dao.insertWithSteps(
            fullSessionEntity("f", startedAt = ms(500)),
            listOf(stepEntity("f", 0, textId = null, completedAt = ms(60_000)), stepEntity("f", 1)),
        )
        dao.latestOpenSince(ms(0))!!.id shouldBe "f"
        dao.openBefore(ms(50_000)).map { it.id } shouldContainExactly listOf("a")
        dao.openBefore(ms(70_000)).map { it.id } shouldContainExactlyInAnyOrder listOf("a", "f")

        // sin fragmentos ni pasos terminados, la actividad es el comienzo, como antes de la v7
        dao.insertReading(sessionEntity(id = "b", startedAt = ms(80_000)))
        dao.latestOpenSince(ms(80_000))!!.id shouldBe "b"
        dao.latestOpenSince(ms(80_001)).shouldBeNull()
    }

    @Test
    fun unTextoRepetidoSeEncuentraPorSuHash() = runTest {
        db.textDao().insert(text)
        db.textDao().findByHash("hash")!!.id shouldBe "t1"
        db.textDao().findByHash("otro").shouldBeNull()
        db.textDao().markOpened("t1", Instant.ofEpochMilli(9_000))
        db.textDao().get("t1")!!.lastOpenedAt shouldBe Instant.ofEpochMilli(9_000)
        db.textDao().observeAll().first().size shouldBe 1
    }

    private val text = textEntity()

    private fun session(snapshot: SessionConfigSnapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", null)) =
        sessionEntity().copy(config = snapshot)

    private val block = SessionBlockEntity(
        id = "b1", sessionId = "s1", orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(1_200), endedAt = Instant.ofEpochMilli(3_300), nominalWpm = 300,
        achievedWpm = 297.5, wordsPresented = 10, charsPresented = 48, syllablesPresented = 20, itemsPresented = 11,
        activeMillis = 2_016, nominalMillis = 2_000, backtrackCount = 1, timingErrorMeanNanos = 4_000_000,
        timingJitterP95Nanos = 8_000_000, timingValid = true, timingErrorSignedNanos = -1_500_000,
        timingEventCount = 10, framePeriodNanos = null, comprehension = null,
        comprehensionCorrected = null, accuracy = null,
        startWordIndex = 0, endWordIndex = 9, stepIndex = 0,
    )

    private val segment = BlockSegmentEntity(
        blockId = "b1",
        segmentIndex = 0,
        nominalWpm = 300,
        startItem = 0,
        wordsPresented = 10,
        activeMillis = 2_016,
        nominalMillis = 2_000,
        timingErrorMeanNanos = 4_000_000,
        timingJitterP95Nanos = 8_000_000,
    )

    private val event = InteractionEventEntity(
        blockId = "b1",
        segmentIndex = 0,
        atOffsetNanos = 1_000_000_000,
        type = InteractionType.BACK,
        wordIndex = 4,
        valueAfter = null,
    )

    private fun ms(millis: Long): Instant = Instant.ofEpochMilli(millis)

    /** Una respuesta de la sesión "f" sobre su paso de lectura 3. */
    private fun answer(questionId: String) = AnswerEntity(
        sessionId = "f", blockId = null, questionId = questionId, selectedIndex = 1, isCorrect = true,
        responseMillis = 4_000, confidence = null, delayBucket = DelayBucket.IMMEDIATE, stepIndex = 3,
        answeredAt = ms(4_900),
    )

    /** Una sesión generada al azar para [losResumenesCoincidenConLosCalculadosAMano]. */
    private data class Session(
        val textId: String,
        val segmentId: String?,
        val completed: Boolean,
        val startedAt: Instant,
    )
}
