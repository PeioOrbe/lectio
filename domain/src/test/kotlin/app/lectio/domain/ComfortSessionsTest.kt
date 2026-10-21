package app.lectio.domain

import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.PageTurnMode
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.asComfort
import app.lectio.core.model.coherent
import app.lectio.core.model.finishedChunk
import app.lectio.domain.ComfortEffect.Finish
import app.lectio.domain.ComfortEffect.Open
import app.lectio.domain.ComfortEffect.Save
import app.lectio.engine.orp.OrpStrategyId
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import kotlinx.coroutines.flow.first

/**
 * Las sesiones del lector cómodo contra la base (G580, G584, G586, G606, G629, G634 y G635): con qué configuración
 * nace cada una, qué tanda las une, cómo se cierra cada trozo y qué pasa con lo que ya no se puede escribir —un run
 * perdido vuelve al lector y no deja nada a medias—. La máquina que decide los efectos no entra aquí: los efectos se
 * escriben a mano, como los mandaría ella.
 */
class ComfortSessionsTest : StringSpec({

    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
    val nanos = 5_000_000_000L

    /** Lo que pinta la página en estos casos: nada es lo de fábrica, y el margen resuelto no es el de ningún ajuste. */
    val shown = ComfortPresentation(
        ComfortPreferences(theme = ReaderTheme.LIGHT, fontSizeSp = 22f, lineHeightEm = 1.8f, justified = false),
        marginDp = 37,
    )

    /** La última palabra local del trozo [chunk] del libro de [ComfortBooks]. */
    fun ComfortWorld.lastOf(chunk: Int): Int = chunks[chunk].wordCount - 1

    /** El trozo [chunk] leído entero en el run [run]: se abre, se guarda de la palabra 0 a la última y se completa. */
    fun ComfortWorld.whole(
        run: Long,
        chunk: Int,
    ): List<ComfortEffect> = listOf(
        Open(run, chunk, 0),
        Save(run, chunk, 0, lastOf(chunk), nanos),
        Finish(run, completed = true, continuedToEnd = false),
    )

    suspend fun ComfortWorld.all(): List<SessionRecord> = sessions.observeAll().first()

    suspend fun ComfortWorld.ofChunk(chunk: Int): SessionRecord = all().single { it.segmentId == chunks[chunk].id }

    "abrir congela lo que pinta la página con su margen resuelto, sin ORP y sin sortear su semilla (G586, G635)" {
        val prefs = UserPreferences(orpEnabled = true, orpStrategyId = OrpStrategyId.AB)
        withClue("control: preparar el mismo trozo sin congelar nada sí sortea la semilla de la alternancia") {
            ComfortWorld(prefs).run {
                prepare(ComfortBooks.TEXT, chunks[0].id)
                seeds.n shouldBe 1L
            }
        }
        val w = ComfortWorld(prefs)
        val sitting = w.sitting()

        sitting.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device).shouldBeEmpty()

        val session = w.sessions.get(sitting.openSessionId.shouldNotBeNull()).shouldNotBeNull()
        session.config shouldBe SessionConfigSnapshot.of(prefs.coherent(), w.profile.lexicon.id, orpAbSeed = null)
            .asComfort(shown.comfort, marginDp = 37)
        session.config.orpAbSeed.shouldBeNull()
        session.config.orpEnabled shouldBe false
        session.config.horizontalMarginDp shouldBe 37
        session.config.fontSizeSp shouldBe 22f
        w.seeds.n shouldBe 0L
        withClue("una lectura libre de un trozo, en páginas, abierta y sin velocidad pedida") {
            session.mode shouldBe ReadingMode.COMFORT
            session.plannedBy shouldBe SessionOrigin.FREE
            session.role shouldBe SessionRole.STANDARD.name
            session.nominalWpm shouldBe 0
            session.textId shouldBe ComfortBooks.TEXT
            session.segmentId shouldBe w.chunks[0].id
            session.isOpen shouldBe true
        }
    }

    "la tanda es la de la primera sesión y la comparten todas las de la apertura; una continuada guarda la suya" {
        val w = ComfortWorld()
        val sitting = w.sitting()
        sitting.sittingId.shouldBeNull()

        val effects = w.whole(1, 0) + listOf(Open(2, 1, 0), Save(2, 1, 0, 2, nanos))
        sitting.apply(effects, shown, device).shouldBeEmpty()

        val first = w.ofChunk(0)
        sitting.sittingId shouldBe first.id
        w.all().map { it.sittingId } shouldContainExactly listOf(first.id, first.id)
        withClue("también en su paso 0, que es lo que leen el progreso y la transferencia") {
            w.sessions.step(w.ofChunk(1).id, 0).shouldNotBeNull().sittingId shouldBe first.id
        }

        val restored = w.sitting("tanda-de-antes")
        restored.apply(listOf(Open(3, 2, 0), Save(3, 2, 0, 1, nanos)), shown, device).shouldBeEmpty()
        w.ofChunk(2).sittingId shouldBe "tanda-de-antes"
        restored.sittingId shouldBe "tanda-de-antes"
    }

    "un guardado suma lo que dicen las palabras de su trozo y el marcador queda en la última" {
        val w = ComfortWorld()
        val sitting = w.sitting()

        sitting.apply(listOf(Open(1, 1, 0), Save(1, 1, 0, 4, nanos)), shown, device).shouldBeEmpty()

        val counts = w.words.counts(1, 0, 4)
        counts.words shouldBe 5
        val block = w.sessions.blocks.single()
        block.wordsPresented shouldBe counts.words
        block.charsPresented shouldBe counts.chars
        block.syllablesPresented shouldBe counts.syllables
        block.startWordIndex shouldBe 0
        block.endWordIndex shouldBe 4
        block.activeMillis shouldBe 5_000L
        w.ofChunk(1).wordsPresented shouldBe 5
        w.sessions.lastWordReadIn(w.chunks[1].id) shouldBe 4
    }

    "un trozo entero se completa, uno empezado a mitad se continúa hasta el final, y cada leído se encola una vez" {
        val w = ComfortWorld()
        val sitting = w.sitting()

        sitting.apply(w.whole(1, 0), shown, device).shouldBeEmpty()
        val continued = listOf(
            Open(2, 1, 3),
            Save(2, 1, 3, w.lastOf(1), nanos),
            Finish(2, completed = false, continuedToEnd = true),
        )
        sitting.apply(continued, shown, device).shouldBeEmpty()
        val halfway = listOf(
            Open(3, 2, 0),
            Save(3, 2, 0, 2, nanos),
            Finish(3, completed = false, continuedToEnd = false),
        )
        sitting.apply(halfway, shown, device).shouldBeEmpty()

        w.ofChunk(0).run {
            completed shouldBe true
            continuedToEnd shouldBe false
        }
        w.ofChunk(1).run {
            completed shouldBe false
            continuedToEnd shouldBe true
        }
        w.ofChunk(2).finishedChunk shouldBe false
        withClue("todas cerradas, fuera del análisis (G577), y ninguna queda abierta en la tanda") {
            w.all().forEach {
                it.isOpen shouldBe false
                it.excludedFromAnalysis shouldBe true
            }
            sitting.openSessionId.shouldBeNull()
        }
        withClue("la cola del PC, una vez por trozo leído (G606)") {
            w.enqueuer.read shouldContainExactly listOf(ComfortBooks.TEXT, ComfortBooks.TEXT)
        }
        w.sessions.observeCompletedSegmentIds(ComfortBooks.TEXT).first() shouldBe
            setOf(w.chunks[0].id, w.chunks[1].id)
    }

    "un fallo de la cola del PC no deshace el cierre ni pierde el run" {
        val w = ComfortWorld()
        w.enqueuer.failing = true

        w.sitting().apply(w.whole(1, 0), shown, device).shouldBeEmpty()

        w.ofChunk(0).completed shouldBe true
        w.enqueuer.read shouldContainExactly listOf(ComfortBooks.TEXT)
    }

    "lo que cerró el barrido de los 30 minutos se da por perdido y no se vuelve a escribir (G629)" {
        val w = ComfortWorld()
        val sitting = w.sitting()
        withClue("sin sesión abierta no se ha perdido nada") { sitting.stillOpen() shouldBe true }
        sitting.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device).shouldBeEmpty()
        val id = sitting.openSessionId.shouldNotBeNull()
        w.clock.advance(Duration.ofMinutes(10))
        withClue("diez minutos fuera no la cierran") { sitting.stillOpen() shouldBe true }

        w.clock.advance(Duration.ofMinutes(21))
        sitting.stillOpen() shouldBe false

        sitting.openSessionId.shouldBeNull()
        val closed = w.sessions.get(id).shouldNotBeNull()
        closed.isOpen shouldBe false
        closed.completed shouldBe false
        val late = listOf(Save(1, 0, 4, w.lastOf(0), nanos), Finish(1, completed = true, continuedToEnd = false))
        sitting.apply(late, shown, device) shouldContainExactly listOf(1L)
        w.sessions.blocks shouldHaveSize 1
        w.sessions.get(id) shouldBe closed
        w.enqueuer.read.shouldBeEmpty()
    }

    "una sesión que otro cerró no se reescribe: su run vuelve como perdido y su cierre se queda como estaba" {
        val finish = Finish(1, completed = true, continuedToEnd = false)
        listOf(
            "con lo que faltaba por guardar" to listOf(Save(1, 0, 4, 6, nanos), finish),
            "con todo guardado, el cierre solo" to listOf(finish),
        ).forEach { (case, rest) ->
            withClue(case) {
                val w = ComfortWorld()
                val sitting = w.sitting()
                sitting.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device).shouldBeEmpty()
                val id = sitting.openSessionId.shouldNotBeNull()
                w.lifecycle.finish(w.sessions.get(id).shouldNotBeNull(), completed = false)
                val closedByOther = w.sessions.get(id)
                w.clock.advance(Duration.ofMinutes(1))

                sitting.apply(rest, shown, device) shouldContainExactly listOf(1L)

                w.sessions.get(id) shouldBe closedByOther
                w.sessions.blocks shouldHaveSize 1
                w.enqueuer.read.shouldBeEmpty()
            }
        }
    }

    "una sesión que no se pudo abrir pierde su run sin dejar nada a medias, y la siguiente se abre bien" {
        val w = ComfortWorld()
        val sitting = w.sitting()
        w.repo.failCreate = true

        sitting.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device) shouldContainExactly listOf(1L)

        w.all().shouldBeEmpty()
        w.sessions.blocks.shouldBeEmpty()
        sitting.openSessionId.shouldBeNull()
        sitting.sittingId.shouldBeNull()

        w.repo.failCreate = false
        withClue("un run perdido no vuelve: nada de él se escribe, aunque ahora se pudiera") {
            sitting.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device) shouldContainExactly listOf(1L)
            w.all().shouldBeEmpty()
        }
        sitting.apply(listOf(Open(2, 0, 0), Save(2, 0, 0, 3, nanos)), shown, device).shouldBeEmpty()
        w.all() shouldHaveSize 1
        w.sessions.blocks shouldHaveSize 1
    }

    "un fragmento que no se pudo guardar pierde su run y cierra su sesión sin completar" {
        val w = ComfortWorld()
        val sitting = w.sitting()
        sitting.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device).shouldBeEmpty()
        val id = sitting.openSessionId.shouldNotBeNull()
        w.repo.failSaveBlock = true

        val rest = listOf(Save(1, 0, 4, w.lastOf(0), nanos), Finish(1, completed = true, continuedToEnd = false))
        sitting.apply(rest, shown, device) shouldContainExactly listOf(1L)

        val closed = w.sessions.get(id).shouldNotBeNull()
        closed.isOpen shouldBe false
        closed.finishedChunk shouldBe false
        w.sessions.blocks shouldHaveSize 1
        sitting.openSessionId.shouldBeNull()
        w.enqueuer.read.shouldBeEmpty()
    }

    "tras la muerte del proceso se cierra sin completar la que quedó abierta, y ninguna otra (G634)" {
        val w = ComfortWorld()
        val before = w.sitting()
        before.apply(listOf(Open(1, 0, 0), Save(1, 0, 0, 3, nanos)), shown, device).shouldBeEmpty()
        val orphan = before.openSessionId.shouldNotBeNull()
        val rsvp = TestRecords.session("rsvp", ComfortBooks.TEXT, w.chunks[3].id, 0, completed = false, open = true)
        w.sessions.create(rsvp)

        // el lector vuelve con la tanda y la sesión que guardó antes de morir
        val after = w.sitting(before.sittingId)
        after.closeOrphan(orphan)
        after.closeOrphan("rsvp")
        after.closeOrphan("no-existe")

        val closed = w.sessions.get(orphan).shouldNotBeNull()
        closed.isOpen shouldBe false
        closed.completed shouldBe false
        closed.continuedToEnd shouldBe false
        withClue("una lectura que no es del lector cómodo no se cierra desde aquí") {
            w.sessions.get("rsvp").shouldNotBeNull().isOpen shouldBe true
        }
        withClue("cerrarla otra vez no la toca") {
            w.clock.advance(Duration.ofMinutes(1))
            after.closeOrphan(orphan)
            w.sessions.get(orphan) shouldBe closed
        }
        withClue("la tanda sigue: la siguiente sesión es de la misma") {
            after.apply(listOf(Open(2, 1, 0), Save(2, 1, 0, 1, nanos)), shown, device).shouldBeEmpty()
            w.ofChunk(1).sittingId shouldBe before.sittingId
        }
    }

    "la presentación difiere en todo lo que pinta la página y no en las teclas de volumen (G586)" {
        val base = ComfortPresentation(ComfortPreferences(), marginDp = 26)
        withClue("las teclas de volumen no van al snapshot") {
            base.differsFrom(base.copy(comfort = base.comfort.copy(volumeKeys = true))) shouldBe false
            base.differsFrom(base) shouldBe false
        }
        listOf(
            "tema" to base.copy(comfort = base.comfort.copy(theme = ReaderTheme.DARK)),
            "letra" to base.copy(comfort = base.comfort.copy(font = FontFamilyId.SYSTEM)),
            "tamaño" to base.copy(comfort = base.comfort.copy(fontSizeSp = 20f)),
            "interlineado" to base.copy(comfort = base.comfort.copy(lineHeightEm = 1.4f)),
            "márgenes" to base.copy(comfort = base.comfort.copy(margins = ComfortMargins.WIDE)),
            "justificado" to base.copy(comfort = base.comfort.copy(justified = false)),
            "guiones" to base.copy(comfort = base.comfort.copy(hyphenated = false)),
            "animación" to base.copy(comfort = base.comfort.copy(pageAnimation = false)),
            "desplazamiento continuo" to base.copy(comfort = base.comfort.copy(pageTurn = PageTurnMode.SCROLL)),
            "margen resuelto" to base.copy(marginDp = 40),
        ).forEach { (what, other) ->
            withClue(what) {
                base.differsFrom(other) shouldBe true
                other.differsFrom(base) shouldBe true
            }
        }
        withClue("en desplazamiento continuo no hay paso de página: el interruptor de la animación no reabre nada") {
            val scrolling = base.copy(comfort = base.comfort.copy(pageTurn = PageTurnMode.SCROLL))
            val withoutAnimation = scrolling.copy(comfort = scrolling.comfort.copy(pageAnimation = false))
            scrolling.differsFrom(withoutAnimation) shouldBe false
            withoutAnimation.differsFrom(scrolling) shouldBe false
        }
    }
})
