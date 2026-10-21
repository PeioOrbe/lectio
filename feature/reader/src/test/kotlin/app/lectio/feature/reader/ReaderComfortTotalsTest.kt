package app.lectio.feature.reader

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SessionLifecycle
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * Lo que el lector cierra sin sumar al perfil: una lectura en páginas (G578) que se quedó abierta. Leer
 * en páginas no es entrenar, así que `SessionLifecycle.finish` la cierra con `addToTotals` en false, y el
 * doble de `ReaderPorts.kt` tiene que hacer caso, como Room: si sumara igual, ningún test del lector vería
 * que una regresión volviera a sumarlas.
 */
class ReaderComfortTotalsTest : StringSpec({
    "la lectura en páginas abierta que el lector cierra al seguir de corrido no suma al perfil (G578)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            // una lectura del primer trozo con su fragmento, que se queda abierta, puesta como la dejaría
            // el lector cómodo: el RSVP la escribe y aquí se le cambia el modo
            val before = rig.viewModel()
            rig.open(before, text.id, segmentId = chunks[0].id)
            rig.go(before)
            rig.frames(before, FRAMES)
            rig.send(before, ReaderIntent.WentToBackground)
            val inPages = rig.sessions.all.single().copy(mode = ReadingMode.COMFORT)
            rig.sessions.update(inPages)
            inPages.wordsPresented shouldBeGreaterThan 0

            // «Seguir leyendo» mira la sesión abierta con `resumable`, que cierra la que no sabe retomar
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)

            withClue("una lectura en páginas no se retoma en el RSVP: se cierra") {
                rig.sessions.get(inPages.id).shouldNotBeNull().isOpen shouldBe false
            }
            val profile = rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull()
            withClue("ni la sesión, ni su tiempo, ni sus palabras cuentan como entrenamiento") {
                profile.totalSessions shouldBe 0
                profile.totalActiveMillis shouldBe 0L
                profile.totalWordsProcessed shouldBe 0L
            }
        }
    }
})

private const val FRAMES = 30

/** Trozos de 100 a 200 palabras, para que el libro de prueba tenga varios. */
private val BOOK_PREFS = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200)

/** Nueve párrafos de 50 palabras: un libro propio de varios trozos. */
private val BOOK = (0 until 9).joinToString("\n") { ReaderRig.bookParagraph(it) }
