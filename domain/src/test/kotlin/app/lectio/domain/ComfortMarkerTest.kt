package app.lectio.domain

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.flow.first

/**
 * El marcador del libro tras leer en páginas, de punta a punta (fase 11, D3-b; capas-cd §7): la máquina de verdad
 * escribe con las sesiones de verdad, y lo que se mira es lo que enseñan la ficha, el inicio y el propio lector al
 * reabrir —`ObserveBookProgress`—, no los efectos. Cada caso es una de las decisiones que dicen qué está leído:
 *
 * - G580: un vistazo, hojear o un salto seguidos de salir no abren nada ni mueven el marcador.
 * - G581: tras unas pasadas con tiempo, el marcador es la primera palabra de la página a la vista.
 * - G582: releer en páginas un trozo ya leído no lo mueve.
 * - El suelo de la máquina (`ComfortState.floor`): hojear deprisa y volver deja contar lo saltado, también por
 *   encima de una página que cruza dos trozos, sin dejar hueco en los fragmentos.
 */
class ComfortMarkerTest : StringSpec({

    "un vistazo, hojear o un salto seguidos de salir no abren ninguna sesión ni mueven el marcador (G580)" {
        val s = ComfortScenario()
        s.marker() shouldBe 0

        s.open().exit()
        s.open().run {
            skim(3)
            exit()
        }
        s.open().run {
            jumpTo(pages.size / 2)
            skim(2)
            exit()
        }
        withClue("con el libro sin leer: ni una sesión, y el marcador en la primera palabra") {
            s.sessions.observeAll().first().shouldBeEmpty()
            s.marker() shouldBe 0
        }

        val reading = s.open()
        reading.read(4)
        reading.exit()
        val marker = reading.visible.first
        s.marker() shouldBe marker
        val written = s.sessions.observeAll().first().size
        val fragments = s.sessions.blocks.size

        s.open().exit()
        s.open().run {
            skim(5)
            exit()
        }
        s.open().run {
            jumpTo(1)
            exit()
        }
        s.open().run {
            back(1)
            exit()
        }
        withClue("con algo leído: ninguna sesión ni ningún fragmento nuevos, y el marcador donde estaba") {
            s.sessions.observeAll().first() shouldHaveSize written
            s.sessions.blocks shouldHaveSize fragments
            s.marker() shouldBe marker
        }
        s.lost.shouldBeEmpty()
    }

    "tras unas pasadas con tiempo, el marcador es la primera palabra de la página a la vista (G581)" {
        val probe = ComfortScenario()
        val pages = probe.pages.size
        val otherPages = probe.pagesOf(ComfortScenario.OTHER_PAGE_CHARS).size
        val config = PropTestConfig(seed = 20_261_017L, iterations = 40)
        checkAll(config, Arb.int(1..pages), Arb.int(0..otherPages), Arb.boolean()) { passes, more, paused ->
            withClue("$passes pasadas, $more con otra letra, ${if (paused) "con" else "sin"} segundo plano") {
                val s = ComfortScenario()
                val first = s.open()
                first.read(passes)
                if (paused) {
                    first.background()
                    withClue("ON_PAUSE guarda: el marcador ya es el de la página a la vista") {
                        s.shouldMarkTheStartOf(first.visible)
                    }
                }
                first.exit()
                s.shouldMarkTheStartOf(first.visible)

                // otra letra: el marcador cae a mitad de una página, y solo cuenta desde él
                val marker = s.marker()
                val second = s.open(on = s.pagesOf(ComfortScenario.OTHER_PAGE_CHARS))
                val turns = minOf(more, second.pages.size - second.index)
                second.read(turns)
                second.exit()
                if (turns == 0) {
                    withClue("aterrizar y salir no lo mueve") { s.marker() shouldBe marker }
                } else {
                    s.shouldMarkTheStartOf(second.visible)
                }
                s.lost.shouldBeEmpty()
            }
        }
    }

    "releer en páginas un trozo ya leído no mueve el marcador, aunque se vuelva a terminar (G582)" {
        listOf(2, 4).forEach { reread ->
            withClue("releyendo $reread páginas del primer trozo") {
                val s = ComfortScenario()
                val bounds = s.words.bounds
                // hasta una página a mitad del cuarto trozo: los tres primeros, leídos
                val target = s.pages.spans.indexOfFirst { page ->
                    bounds.chunkOf(page.first) == 3 && page.first > bounds.startOf(3)
                }
                target shouldBeGreaterThan 0
                s.open().run {
                    read(target)
                    exit()
                }
                val marker = s.marker()
                marker shouldBe s.pages.span(target).first
                (0..2).forEach { s.progress().overview.chunks[it].read shouldBe true }
                withClue("la página 1 es del primer trozo") { bounds.chunkOf(s.pages.span(1).first) shouldBe 0 }

                val again = s.open()
                again.jumpTo(1)
                again.read(reread)
                again.exit()

                val rereadings = s.comfortSessions().filter { it.segmentId == s.chunks[0].id }
                withClue("lo releído se guarda: una sesión nueva sobre el primer trozo") {
                    rereadings.size shouldBeGreaterThan 1
                }
                if (reread == 4) {
                    withClue("la página 4 cruza al segundo trozo: el primero se vuelve a terminar") {
                        rereadings.any { it.continuedToEnd } shouldBe true
                    }
                }
                s.marker() shouldBe marker
                s.lost.shouldBeEmpty()
            }
        }
    }

    "hojear deprisa y volver deja contar lo saltado, sin hueco, y el marcador sigue a la página a la vista" {
        val s = ComfortScenario()
        val bounds = s.words.bounds
        withClue("las cuatro primeras páginas son del primer trozo") {
            (0..3).forEach { bounds.chunkOf(s.pages.span(it).end - 1) shouldBe 0 }
        }
        val reading = s.open()
        reading.read(1)
        reading.skim(1)
        withClue("lo hojeado no cuenta: el marcador se queda al principio de la página saltada") {
            s.marker() shouldBe s.pages.span(1).first
        }

        reading.back(1)
        reading.read(2)
        reading.exit()

        reading.visible shouldBe s.pages.span(3)
        s.marker() shouldBe reading.visible.first
        withClue("los fragmentos cubren el trozo hasta la página a la vista, la saltada incluida") {
            s.coverage(0) shouldBe (0 until s.local(reading.visible.first)).toSet()
        }
        s.lost.shouldBeEmpty()
    }

    "hojear por encima de una página que cruza dos trozos y volver tampoco deja hueco (G623)" {
        val s = ComfortScenario()
        val bounds = s.words.bounds
        // la primera página que empieza en un trozo y acaba en el siguiente, con dos páginas antes
        val crossing = (2 until s.pages.size).first { i ->
            val page = s.pages.span(i)
            bounds.chunkOf(page.first) != bounds.chunkOf(page.end - 1)
        }
        val chunk = bounds.chunkOf(s.pages.span(crossing).first)
        withClue("la página de antes de la que cruza es del mismo trozo y no lo empieza") {
            bounds.chunkOf(s.pages.span(crossing - 1).first) shouldBe chunk
            s.pages.span(crossing - 1).first shouldBeGreaterThan bounds.startOf(chunk)
        }

        val reading = s.open()
        reading.read(crossing - 1)
        // la de antes, la que cruza y la siguiente, sin tiempo; y de vuelta a la de antes
        reading.skim(3)
        reading.back(3)
        reading.visible shouldBe s.pages.span(crossing - 1)
        reading.read(4)
        reading.exit()

        s.marker() shouldBe reading.visible.first
        withClue("el trozo que se dejó leído, entero en los fragmentos") {
            s.progress().overview.chunks[chunk].read shouldBe true
            s.coverage(chunk) shouldBe (0 until s.chunks[chunk].wordCount).toSet()
        }
        withClue("el siguiente, desde su principio hasta la página a la vista") {
            s.coverage(chunk + 1).shouldNotBeEmpty()
            s.coverage(chunk + 1) shouldBe (0 until s.local(reading.visible.first)).toSet()
        }
        s.lost.shouldBeEmpty()
    }
})

/**
 * Que el marcador del libro sea la primera palabra de [page], la página a la vista (G581); si es «Fin», que el libro
 * esté terminado y no haya marcador (G583).
 */
private suspend fun ComfortScenario.shouldMarkTheStartOf(page: PageSpan) {
    if (page.kind == PageKind.BOOK_END) {
        progress().place?.finished shouldBe true
        marker().shouldBeNull()
    } else {
        marker() shouldBe page.first
    }
}
