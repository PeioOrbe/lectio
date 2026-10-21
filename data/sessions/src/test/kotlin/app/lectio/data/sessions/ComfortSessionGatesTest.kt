package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.data.library.FileTextRepository
import app.lectio.domain.BaselineRounds
import app.lectio.domain.BodyWordMap
import app.lectio.domain.BookSummaryEnqueuer
import app.lectio.domain.ComfortEvent
import app.lectio.domain.ComfortPresentation
import app.lectio.domain.ComfortSessions
import app.lectio.domain.ComfortSitting
import app.lectio.domain.ComfortState
import app.lectio.domain.ComfortTracker
import app.lectio.domain.DeviceContext
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.ObserveTimeReadInPages
import app.lectio.domain.PageKind
import app.lectio.domain.PageSpan
import app.lectio.domain.PrepareReading
import app.lectio.domain.RecordComfortFragment
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SettingsRepository
import app.lectio.domain.dashboardReadingsOf
import app.lectio.domain.trainingSessionsIn
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las puertas de la lectura en páginas **sobre Room** (fase 11, G576–G578, G629; capas-cd §7 con el ajuste 6): las
 * sesiones no se escriben a mano, las escribe el lector cómodo de verdad —la máquina (`ComfortTracker`) y sus
 * sesiones (`ComfortSessions`, con `PrepareReading`, `SessionLifecycle` y `RecordComfortFragment`) sobre
 * `RoomSessionRepository` y un texto guardado por `FileTextRepository`—, y lo que se mira son las puertas con las
 * consultas SQL de verdad: lo que una puerta deja fuera tiene que dejarlo fuera tal como lo escribe su productor.
 * `ComfortReadingGatesTest` (`:domain`) prueba las mismas puertas sobre filas de prueba y dobles; aquí, el camino
 * entero hasta la base.
 *
 * Cada puerta lleva al lado su control: una lectura libre en RSVP del mismo texto, abierta y cerrada por la misma
 * puerta de siempre, que sí pasa. Así lo que deja fuera las páginas es el modo y no otra cosa del montaje.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComfortSessionGatesTest {
    @get:Rule
    val files = TemporaryFolder()

    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var sessions: RoomSessionRepository
    private lateinit var texts: FileTextRepository
    private lateinit var lifecycle: SessionLifecycle
    private lateinit var prepare: PrepareReading
    private lateinit var comfort: ComfortSessions
    private val clock = GatesClock(Instant.parse("2026-10-17T09:00:00Z"))
    private val profile = SpanishProfile()
    private val chunks: List<TextSegmentRecord> = chunksOf(BODY)
    private val words = BodyWordMap(BODY, chunks, profile)
    private val lost = mutableListOf<Long>()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(clock))
            .build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        sessions = RoomSessionRepository(db.sessionDao(), db.blockDao(), timingDb.timingDao(), clock)
        texts = FileTextRepository(files.root, db.textDao())
        val settings = FixedSettings()
        var sessionIds = 0
        var blockIds = 0
        lifecycle = SessionLifecycle(sessions, clock, { "s${++sessionIds}" }, installedVersionCode = 1)
        prepare = PrepareReading(texts, settings, profile) { NO_SEED_EXPECTED }
        comfort = ComfortSessions(
            prepare = prepare,
            lifecycle = lifecycle,
            record = RecordComfortFragment(sessions, { "b${++blockIds}" }, clock),
            sessions = sessions,
            enqueuer = QuietQueue(),
            settings = settings,
            profile = profile,
        )
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    /**
     * Una tanda que deja un trozo de cada clase —dos completos desde su principio, uno terminado tras un salto a su
     * mitad y uno a medias al salir— y, después, una lectura libre en RSVP: ninguna puerta de lo que mide o entrena
     * deja pasar las de páginas, también las completas, y todas dejan pasar la de RSVP.
     */
    @Test
    fun lasLecturasEnPaginasQuedanFueraDeLoQueMideOEntrenaYLaDeRsvpNo() = runTest {
        texts.save(book(), BODY, chunks)
        val before = profileTotals()
        val bounds = words.bounds
        val from = clock.instant()
        clock.advance(Duration.ofSeconds(1))

        val reading = Reading(anchor = 0)
        reading.readUntil { it.first >= bounds.endOf(1) }
        reading.jumpTo(page = (bounds.startOf(2) + bounds.endOf(2)) / 2 / PAGE_WORDS)
        reading.readUntil { it.first > bounds.endOf(2) }
        reading.exit()
        clock.advance(Duration.ofSeconds(1))
        val afterPages = clock.instant()

        val pages = comfortSessions()
        shouldLeaveOneOfEachKind(pages)

        clock.advance(Duration.ofMinutes(1))
        val rsvp = rsvpReading()
        clock.advance(Duration.ofMinutes(1))
        val to = clock.instant()
        val all = sessions.observeAll().first()

        shouldBeExcludedFromAnalysis(pages, rsvp)
        withClue("G578: cerrar una lectura en páginas no suma al perfil; la de RSVP sí") {
            profileTotals() shouldBe before.copy(sessions = before.sessions + 1)
        }
        withClue("G578: el barrido del adaptativo, en SQL, no ve las de páginas") {
            sessions.closedWithoutOutcome().map { it.id } shouldContainExactly listOf(rsvp.id)
        }
        withClue("G578: no son sesiones de entrenamiento, ni sueltas ni en tanda") {
            trainingSessionsIn(pages) shouldBe 0
            trainingSessionsIn(all) shouldBe 1
        }
        withClue("G578: leer en páginas entre dos rondas de línea base no la contamina; en RSVP, sí") {
            BaselineRounds(sessions).contaminatedBetween(from, afterPages) shouldBe false
            BaselineRounds(sessions).contaminatedBetween(from, to) shouldBe true
        }
        withClue("G578: el panel no las cuenta como lecturas, ni siquiera omitidas") {
            val steps = RoomDashboardRepository(db.dashboardDao()).observeSteps().first()
            dashboardReadingsOf(all, steps).map { it.context.sessionId } shouldContainExactly listOf(rsvp.id)
        }
        shouldShowOnlyTheirTimeInTheTextCard(pages, rsvp, reading.countedWords)
        withClue("G576: no tienen familia del adaptativo; la de RSVP, sí") {
            pages.forEach { ModeFamily.of(it.mode).shouldBeNull() }
            ModeFamily.of(rsvp.mode) shouldBe ModeFamily.WORD_BY_WORD
        }
    }

    /**
     * Una sesión en páginas que se queda abierta no se ofrece retomar en el RSVP (G576): `resumable()` la cierra sin
     * completar y sin sumar, su tiempo pasa a contar en la ficha, y la tanda del lector la da por perdida (G629).
     */
    @Test
    fun unaLecturaEnPaginasAbiertaNoSeOfreceRetomarYSeCierraSinSumar() = runTest {
        texts.save(book(), BODY, chunks)
        val before = profileTotals()
        val reading = Reading(anchor = 0)
        reading.readUntil { it.first >= PAGE_WORDS }
        val open = comfortSessions().single()
        open.isOpen shouldBe true
        withClue("abierta, su tiempo todavía no cuenta en la ficha") {
            ObserveTimeReadInPages(sessions)(TEXT_ID).first() shouldBe Duration.ZERO
        }
        clock.advance(Duration.ofMinutes(5))

        lifecycle.resumable().shouldBeNull()

        val closed = sessions.get(open.id).shouldNotBeNull()
        closed.isOpen shouldBe false
        closed.completed shouldBe false
        closed.excludedFromAnalysis shouldBe true
        profileTotals() shouldBe before
        ObserveTimeReadInPages(sessions)(TEXT_ID).first() shouldBe Duration.ofSeconds(reading.countedWords.toLong())
        withClue("la tanda ve que su sesión ya no está abierta: el lector mandará Lapsed") {
            reading.stillOpen() shouldBe false
        }
        lost.shouldBeEmpty()
    }

    /**
     * Lo que dejó la tanda: los dos primeros trozos completos, el tercero terminado tras el salto y lo demás a medias,
     * todas cerradas, de la misma tanda y sin nada perdido; y lo que sí cuenta de leer en páginas, los trozos leídos.
     */
    private suspend fun shouldLeaveOneOfEachKind(pages: List<SessionRecord>) {
        withClue("la tanda deja un trozo de cada clase, todas cerradas y de la misma tanda") {
            pages.filter { it.completed }.map { it.segmentId } shouldContainExactlyInAnyOrder
                listOf(chunks[0].id, chunks[1].id)
            pages.filter { it.continuedToEnd }.map { it.segmentId } shouldContainExactly listOf(chunks[2].id)
            pages.filter { !it.completed && !it.continuedToEnd }.map { it.segmentId }.shouldNotBeEmpty()
            pages.forEach { it.isOpen shouldBe false }
            val sitting = pages.first().sittingId.shouldNotBeNull()
            pages.map { it.sittingId }.distinct() shouldBe listOf(sitting)
            lost.shouldBeEmpty()
        }
        withClue("lo que sí cuenta de leer en páginas: los trozos leídos") {
            sessions.observeCompletedSegmentIds(TEXT_ID).first() shouldBe chunks.take(3).map { it.id }.toSet()
        }
    }

    /** G577: todas fuera del análisis, sus espejos también, y las completas solo por el modo; la de RSVP, dentro. */
    private suspend fun shouldBeExcludedFromAnalysis(
        pages: List<SessionRecord>,
        rsvp: SessionRecord,
    ) {
        withClue("G577: la quinta causa de exclusión, también para las completas") {
            pages.forEach {
                it.excludedFromAnalysis shouldBe true
                sessions.step(it.id, 0).shouldNotBeNull().excludedFromAnalysis shouldBe true
            }
            pages.filter { it.completed }.forEach {
                // ninguna de las otras cuatro causas: lo que las deja fuera es leer en páginas
                it.timingValid shouldBe true
                it.extractionQualityLow shouldBe false
                it.powerSaveActive shouldBe false
            }
            rsvp.excludedFromAnalysis shouldBe false
            sessions.step(rsvp.id, 0).shouldNotBeNull().excludedFromAnalysis shouldBe false
        }
    }

    /** G578: la ficha deja fuera de su lista las de páginas y da aparte su tiempo, que es el que pasaron a la vista. */
    private suspend fun shouldShowOnlyTheirTimeInTheTextCard(
        pages: List<SessionRecord>,
        rsvp: SessionRecord,
        countedWords: Int,
    ) {
        withClue("G578: la ficha lista solo la de RSVP y da aparte el tiempo leído en páginas") {
            val questions = RoomQuestionRepository(db.questionDao(), db.answerDao(), clock)
            ObserveTextReadings(sessions, questions)(TEXT_ID).first().map { it.step.sessionId } shouldContainExactly
                listOf(rsvp.id)
            val inPages = ObserveTimeReadInPages(sessions)(TEXT_ID).first()
            inPages shouldBe Duration.ofMillis(pages.sumOf { it.activeMillis })
            // un segundo por palabra pasada con tiempo, y nada de lo saltado ni de la página a la vista al salir
            inPages shouldBe Duration.ofSeconds(countedWords.toLong())
        }
    }

    /** Una lectura libre en RSVP del último trozo, completa, abierta y cerrada por la puerta de siempre. */
    private suspend fun rsvpReading(): SessionRecord {
        val material = prepare(TEXT_ID, chunks.last().id)
        val opened = lifecycle.start(material, ReadingMode.RSVP, DEVICE, initialWpm = RSVP_WPM)
        return lifecycle.finish(opened, completed = true)
    }

    private suspend fun comfortSessions(): List<SessionRecord> =
        sessions.observeAll().first().filter { it.mode == ReadingMode.COMFORT }

    private suspend fun profileTotals(): Totals = db.profileDao().get(SessionLifecycle.LOCAL_PROFILE)
        .shouldNotBeNull()
        .let { Totals(it.totalSessions, it.totalActiveMillis, it.totalWordsProcessed) }

    /**
     * Una apertura del lector cómodo, conducida como la conduce el lector: páginas de [PAGE_WORDS] palabras, el
     * tiempo activo de esta apertura desde 0 y los efectos escritos en orden por su tanda; lo perdido vuelve a la
     * máquina como `Lapsed`, como en `ComfortRunner`. Cada página que se pasa con tiempo está a la vista **un segundo
     * por palabra que cuenta**, así que el tiempo que acredita es exacto y [countedWords] dice cuánto tiene que sumar.
     */
    private inner class Reading(
        anchor: Int,
    ) {
        private val sitting: ComfortSitting = comfort.sittingFor(TEXT_ID, words, sittingId = null)
        private var now = 0L
        private var index = anchor / PAGE_WORDS
        private var state: ComfortState = ComfortTracker.start(anchor, pageAt(index), now)

        /** Las palabras pasadas con tiempo, contadas desde el ancla de cada página. */
        var countedWords = 0
            private set

        val visible: PageSpan get() = pageAt(index)

        /** Pasa páginas con tiempo hasta que la que se ve cumple [until]. */
        suspend fun readUntil(until: (PageSpan) -> Boolean) {
            while (!until(visible)) {
                check(visible.kind == PageKind.TEXT) { "desde «Fin» no hay paso adelante" }
                val counted = (visible.end - maxOf(state.anchor, visible.first)).coerceAtLeast(0)
                elapse(counted * NANOS_PER_WORD)
                countedWords += counted
                index++
                send(ComfortEvent.TurnedForward(visible, now))
            }
        }

        /** Un salto del índice o del deslizador a la página [page]: el ancla, su primera palabra. */
        suspend fun jumpTo(page: Int) {
            elapse(NANOS_PER_WORD)
            index = page
            send(ComfortEvent.Landed(visible.first, visible, now))
        }

        suspend fun exit() = send(ComfortEvent.Exited(now))

        suspend fun stillOpen(): Boolean = sitting.stillOpen()

        private fun elapse(nanos: Long) {
            now += nanos
            clock.advance(Duration.ofNanos(nanos))
        }

        private suspend fun send(event: ComfortEvent) {
            val step = ComfortTracker.step(state, event, words.bounds)
            state = step.state
            val runs = sitting.apply(step.effects, PRESENTATION, DEVICE)
            lost += runs
            runs.forEach { run ->
                state = ComfortTracker.step(state, ComfortEvent.Lapsed(run, now), words.bounds).state
            }
        }
    }

    /** La página [index] de [PAGE_WORDS] palabras; tras la última, «Fin». */
    private fun pageAt(index: Int): PageSpan {
        val first = index * PAGE_WORDS
        val total = words.totalWords
        return if (first >= total) {
            PageSpan(total, total, PageKind.BOOK_END)
        } else {
            PageSpan(first, minOf(first + PAGE_WORDS, total))
        }
    }

    /** El libro guardado: un texto propio pegado, bien extraído, de narrativa. */
    private fun book() = TextRecord(
        id = TEXT_ID, title = "La plaza", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/$TEXT_ID.txt", contentHash = "hash-$TEXT_ID", language = "es",
        genre = TextGenre.NARRATIVA_SENCILLA, genreAssignedBy = AssignedBy.USER, wordCount = words.totalWords,
        charCount = 0, syllableCount = 0, sentenceCount = 0, paragraphCount = PARAGRAPHS.size, inflesz = null,
        fernandezHuerta = null, meanWordLength = 0.0, meanSentenceLength = 0.0, rareWordRatio = null,
        lexiconId = "NONE", difficultyScore = 0.5, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = false,
    )

    /** Los totales del perfil que suma cada cierre (docs/03 §2.8). */
    private data class Totals(
        val sessions: Int,
        val activeMillis: Long,
        val words: Long,
    )

    /** Los ajustes de fábrica, sin cambios. */
    private class FixedSettings : SettingsRepository {
        override val preferences: Flow<UserPreferences> = MutableStateFlow(UserPreferences())

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) = Unit
    }

    /** La cola del PC: aquí no se mira (lo vigila `ComfortSessionsTest`); solo `enqueueRead` es del lector cómodo. */
    private class QuietQueue : BookSummaryEnqueuer {
        override suspend fun enqueueRead(textId: String): Int = 1

        override suspend fun enqueueAllInPipeline(): Int = error("el lector cómodo no rellena la cola entera")

        override suspend fun enqueueTouchedSince(since: Instant): Int = error("el lector cómodo encola solo lo que lee")
    }

    /** Un reloj de pared que avanza cuando el test lo dice. */
    private class GatesClock(
        private var now: Instant,
    ) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = now

        fun advance(by: Duration) {
            now = now.plus(by)
        }
    }

    private companion object {
        const val TEXT_ID = "plaza"

        /** Palabras por página: la máquina no sabe de párrafos, y las páginas cruzan trozos como las de verdad. */
        const val PAGE_WORDS = 5

        /** Un segundo por palabra pasada con tiempo: de sobra para el umbral de 1.000 por minuto (G581). */
        const val NANOS_PER_WORD = 1_000_000_000L

        const val RSVP_WPM = 300

        /** Con los ajustes de fábrica no se sortea nada; si alguien lo hiciera, esta semilla lo diría. */
        const val NO_SEED_EXPECTED = -1L

        val PRESENTATION = ComfortPresentation(ComfortPreferences(), marginDp = 26)
        val DEVICE = DeviceContext("test", 1, 60f, powerSaveActive = false)

        /** Cinco párrafos, un trozo cada uno, con tildes, ñ, `¿`, raya, comillas latinas y una cifra con coma. */
        val PARAGRAPHS = listOf(
            "Aquella mañana de enero, la señora Núñez abrió la ventana del despacho y miró la plaza vacía. " +
                "Había nevado durante toda la noche, y los tejados del pueblo brillaban bajo un sol pálido.",
            "¿Quién habría subido hasta allí con este frío? —preguntó en voz baja, sin esperar respuesta—. " +
                "El cartero no venía los domingos, y el médico había salido a las seis con su maletín.",
            "En la mesa la esperaba el informe teórico-práctico que le había encargado el ayuntamiento: " +
                "3,5 kilómetros de caminos, doce puentes de piedra y una presa que nadie revisaba desde hacía años.",
            "«Nada de esto es urgente», pensó, y sin embargo no pudo dejar de leer. ¡Cada página contaba una " +
                "historia distinta de descuido, de promesas olvidadas y de inviernos demasiado largos!",
            "Cuando por fin levantó la vista, la plaza ya no estaba vacía: un niño arrastraba un trineo rojo, " +
                "y detrás de él caminaba despacio el viejo Ramón, con su bastón de castaño y su perro.",
        )

        val BODY: String = PARAGRAPHS.joinToString("\n")

        /**
         * Un trozo por párrafo de [body], con sus palabras contadas por el tokenizador de verdad sobre el texto
         * recortado, como `SegmentPlanner` y `PrepareReading`: así casan las dos numeraciones.
         */
        fun chunksOf(body: String): List<TextSegmentRecord> {
            val starts = PARAGRAPHS.runningFold(0) { at, paragraph -> at + paragraph.length + 1 }.dropLast(1)
            val tokenizer = Tokenizer(SpanishProfile())
            return starts.mapIndexed { i, start ->
                val end = starts.getOrNull(i + 1) ?: body.length
                val count = tokenizer.tokenize(body.substring(start, end).trim()).count { it.isWord }
                TextSegmentRecord(
                    id = "$TEXT_ID-k$i", textId = TEXT_ID, kind = SegmentKind.CHUNK, label = "", orderIndex = i,
                    charStart = start, charEnd = end, contentHash = "hash-$TEXT_ID-k$i", wordCount = count,
                    syllableCount = count * 2, difficultyScore = 0.5, genreOverride = null, hasQuestionSet = false,
                )
            }
        }
    }
}
