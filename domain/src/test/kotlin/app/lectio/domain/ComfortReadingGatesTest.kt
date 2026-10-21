package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * Las puertas de la lectura en páginas (fase 11, G576–G579): una sesión del lector cómodo es una sesión
 * `FREE` de un texto, con su espejo, y **no es una medida ni un entrenamiento**. Cada puerta tiene aquí su
 * caso, y cada caso lleva al lado su control —la misma lectura en RSVP sí pasa—, para que lo que la deja
 * fuera sea el modo y no otra cosa del fixture: sin la puerta, el caso se pone rojo.
 *
 * Lo que una lectura en páginas **sí** cuenta —el marcador, los trozos leídos, la biblioteca— no es de este
 * fichero: lo vigilan las pruebas de la biblioteca y del libro.
 */
class ComfortReadingGatesTest : StringSpec({

    /** Una lectura de un trozo de «t1», abierta, con su tiempo y sus palabras; en páginas si [comfort]. */
    fun openReading(
        id: String,
        comfort: Boolean,
        atMillis: Long = 0,
        textId: String = "t1",
    ): SessionRecord = TestRecords.session(id, textId, "c-$id", atMillis, completed = false, open = true).copy(
        mode = if (comfort) ReadingMode.COMFORT else ReadingMode.RSVP,
        activeMillis = 90_000,
        wordsPresented = 450,
    )

    /** La misma, ya cerrada como la deja `SessionLifecycle.finish`: completa, válida y con su exclusión. */
    fun closedReading(
        id: String,
        comfort: Boolean,
        atMillis: Long = 0,
        sitting: String? = null,
    ): SessionRecord = openReading(id, comfort, atMillis).copy(
        endedAt = Instant.ofEpochMilli(atMillis + 60_000),
        completed = true,
        sittingId = sitting,
    ).withExclusion(readInPagesBefore = false)

    // --- G577: la quinta causa de exclusión ---

    "una lectura en páginas completa y válida queda fuera del análisis: es la quinta causa (G577)" {
        val sessions = FakeSessionRepository()
        val lifecycle = SessionLifecycle(sessions, fixedClock(120_000), CountingIds(), installedVersionCode = 1)
        val pages = openReading("pag", comfort = true).also { sessions.create(it) }
        val rsvp = openReading("rsvp", comfort = false).also { sessions.create(it) }

        val closedPages = lifecycle.finish(pages, completed = true)
        val closedRsvp = lifecycle.finish(rsvp, completed = true)

        closedPages.excludedFromAnalysis shouldBe true
        withClue("su paso 0, el espejo, también") {
            sessions.step("pag", 0).shouldNotBeNull().excludedFromAnalysis shouldBe true
        }
        withClue("control: la misma lectura en RSVP, completa y válida, entra en el análisis") {
            closedRsvp.excludedFromAnalysis shouldBe false
        }
    }

    // --- G578: los totales del perfil ---

    "cerrar una lectura en páginas no suma al perfil ni sesiones, ni tiempo, ni palabras entrenadas (G578)" {
        val profiles = FakeProfileRepository()
        val sessions = FakeSessionRepository(profiles = profiles)
        val lifecycle = SessionLifecycle(sessions, fixedClock(120_000), CountingIds(), installedVersionCode = 1)
        val pages = openReading("pag", comfort = true).also { sessions.create(it) }
        val rsvp = openReading("rsvp", comfort = false).also { sessions.create(it) }

        lifecycle.finish(pages, completed = true)
        lifecycle.finish(rsvp, completed = true)

        profiles.local().let {
            withClue("solo la de RSVP") {
                it.totalSessions shouldBe 1
                it.totalActiveMillis shouldBe 90_000
                it.totalWordsProcessed shouldBe 450
            }
        }
        withClue("la de páginas se cerró igual, con su paso 0") {
            sessions.get("pag").shouldNotBeNull().isOpen shouldBe false
            sessions.observeCompletedSegmentIds("t1").first() shouldBe setOf("c-pag", "c-rsvp")
        }
    }

    "la que caduca en la ventana de retomar tampoco suma, y no necesita la fila del perfil (G578)" {
        val profiles = FakeProfileRepository(seeded = false)
        val sessions = FakeSessionRepository(profiles = profiles)
        sessions.create(openReading("pag", comfort = true))

        // pasados los 30 minutos, el inicio la cierra al buscar qué retomar: sin sumar, así que sin perfil
        // no falla, como `SessionDao.closeWith` con `addToTotals` en false
        SessionLifecycle(sessions, fixedClock(40 * 60_000L), CountingIds(), installedVersionCode = 1)
            .resumable()
            .shouldBeNull()

        sessions.get("pag").shouldNotBeNull().isOpen shouldBe false
        profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldBeNull()
    }

    "una lectura en páginas no se ofrece retomar en el RSVP: se cierra como incompleta, sin sumar (G576)" {
        val profiles = FakeProfileRepository()
        val sessions = FakeSessionRepository(profiles = profiles)
        sessions.create(openReading("pag", comfort = true))

        // reciente: dentro de la ventana de retomar, y aun así no se ofrece, porque su lector no es el RSVP
        SessionLifecycle(sessions, fixedClock(5 * 60_000L), CountingIds(), installedVersionCode = 1)
            .resumable()
            .shouldBeNull()

        sessions.get("pag").shouldNotBeNull().let {
            it.isOpen shouldBe false
            it.completed shouldBe false
        }
        profiles.local().totalSessions shouldBe 0
    }

    // --- G578: el calendario de transferencia y la línea base ---

    "las lecturas en páginas no son sesiones de entrenamiento: ni sueltas ni en tanda (G578)" {
        val pages = closedReading("pag", comfort = true)
        val sitting = (0 until 12).map {
            closedReading("tanda-$it", comfort = true, atMillis = it * 1_000L, sitting = "t")
        }
        val rsvp = closedReading("rsvp", comfort = false, atMillis = 100_000)

        pages.plannedBy shouldBe SessionOrigin.FREE
        pages.isTraining shouldBe false
        trainingSessionsIn(listOf(pages) + sitting) shouldBe 0
        withClue("control: la lectura libre en RSVP sí entrena") {
            trainingSessionsIn(listOf(pages, rsvp) + sitting) shouldBe 1
        }
        withClue("y el eje de la tarjeta de transferencia cuenta lo mismo") {
            trainingSessionsBefore(listOf(pages, rsvp) + sitting, Instant.MAX) shouldBe 1
        }
    }

    "leer en páginas entre dos rondas de línea base no la contamina (G578)" {
        val sessions = FakeSessionRepository()
        sessions.create(closedReading("pag", comfort = true, atMillis = 5_000))
        val rounds = BaselineRounds(sessions)
        val from = Instant.ofEpochMilli(1_000)
        val to = Instant.ofEpochMilli(10_000)

        rounds.contaminatedBetween(from, to) shouldBe false
        withClue("control: una lectura libre en RSVP en medio sí la contamina") {
            sessions.create(closedReading("rsvp", comfort = false, atMillis = 6_000))
            rounds.contaminatedBetween(from, to) shouldBe true
        }
    }

    // --- G578: el panel, la ficha y el barrido ---

    "las lecturas en páginas no son lecturas del panel, ni siquiera omitidas (G578)" {
        val sessions = listOf(
            closedReading("pag", comfort = true),
            closedReading("rsvp", comfort = false, atMillis = 1_000),
        )

        val readings = dashboardReadingsOf(sessions, steps = emptyList())

        readings.map { it.context.sessionId } shouldContainExactly listOf("rsvp")
    }

    "la ficha deja las lecturas en páginas fuera de su lista y da aparte su tiempo, sin WPM (G578)" {
        val sessions = FakeSessionRepository()
        val lifecycle = SessionLifecycle(sessions, fixedClock(120_000), CountingIds(), installedVersionCode = 1)
        val readings = ObserveTextReadings(sessions, FakeQuestionRepository())
        val inPages = ObserveTimeReadInPages(sessions)
        val pages = openReading("pag", comfort = true).also { sessions.create(it) }
        val otherText = openReading("otro", comfort = true, textId = "t2").also { sessions.create(it) }
        val rsvp = openReading("rsvp", comfort = false, atMillis = 1_000).also { sessions.create(it) }

        withClue("abierta, su tiempo todavía no cuenta: solo el de las cerradas") {
            inPages("t1").first() shouldBe Duration.ZERO
        }
        listOf(pages, otherText, rsvp).forEach { lifecycle.finish(it, completed = true) }

        readings("t1").first().map { it.step.sessionId } shouldContainExactly listOf("rsvp")
        withClue("el de sus lecturas en páginas, y no el de la de RSVP ni el de otro texto") {
            inPages("t1").first() shouldBe Duration.ofSeconds(90)
            inPages("t2").first() shouldBe Duration.ofSeconds(90)
        }
    }

    "el barrido del adaptativo no recorre las lecturas en páginas (G578)" {
        val h = AdaptiveHarness()
        val pages = h.closed(raw = null, mode = ReadingMode.COMFORT, excluded = true)

        withClue("como la consulta de Room desde la v12: no son pendientes, porque nunca dejan ajuste") {
            h.sessions.closedWithoutOutcome().map { it.id }.shouldBeEmpty()
        }
        ApplyPendingOutcomes(h.sessions, h.apply)().shouldBeEmpty()
        h.adaptive.allUpdates().filter { it.sessionId == pages.id }.shouldBeEmpty()
    }

    // --- G579: qué se abre en páginas ---

    "solo un texto propio que sigue en la biblioteca se abre en páginas; un curado nunca (G579)" {
        val own = TestRecords.text("propio")
        val curated = TestRecords.text("curado", curated = true)
        val removed = TestRecords.text("quitado", removedAt = Instant.ofEpochMilli(5_000))
        val curatedRemoved = TestRecords.text("raro", curated = true, removedAt = Instant.ofEpochMilli(5_000))

        ComfortReading.applies(own) shouldBe true
        ComfortReading.refusalOf(own).shouldBeNull()
        ComfortReading.applies(curated) shouldBe false
        ComfortReading.refusalOf(curated) shouldBe ComfortRefusal.CURATED
        ComfortReading.applies(removed) shouldBe false
        ComfortReading.refusalOf(removed) shouldBe ComfortRefusal.REMOVED
        withClue("un curado quitado dice que es curado: es la razón que no se arregla") {
            ComfortReading.applies(curatedRemoved) shouldBe false
            ComfortReading.refusalOf(curatedRemoved) shouldBe ComfortRefusal.CURATED
        }
    }

    "aplicar y el motivo nunca discrepan, sea cual sea el texto (G579)" {
        listOf(false, true).forEach { curated ->
            listOf(null, Instant.ofEpochMilli(1)).forEach { removedAt ->
                val text = TestRecords.text("x", curated = curated, removedAt = removedAt)
                withClue("curado $curated, quitado $removedAt") {
                    ComfortReading.applies(text) shouldBe (ComfortReading.refusalOf(text) == null)
                }
            }
        }
    }
})
