package app.lectio.domain

import app.lectio.core.model.ReadingMode
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * El viaje de ida y vuelta entre el lector cómodo y el RSVP (fase 11, criterio 2; G605, G627 y G628), de punta a
 * punta sobre los dobles: se leen páginas con tiempo hasta una a mitad de trozo, «Entrenar desde aquí» guarda lo
 * leído hasta la palabra anterior a esa página y cierra la sesión, el RSVP de corrido presenta desde la primera
 * palabra de la página hasta la W − 1 y se para, y al volver:
 *
 * - `ObserveBookProgress` —la ficha y el inicio— dice el trozo y la palabra W;
 * - la página donde aterriza el lector, buscada como la busca él (`landingOffsetOf`), contiene W;
 * - el porcentaje del lector (`BodyWordMap.percentAt`) es el de la ficha;
 * - y la siguiente página pasada con tiempo abre otra sesión cómoda justo en W: entre lo que leyó el RSVP y lo que
 *   se lee en páginas no queda ni hueco ni solape.
 *
 * Se recorren **todas** las W del trozo después del principio de la página, y entre ellas hay palabras partidas
 * entre dos páginas: con `startOffsetOf` el lector aterrizaría en la página de antes, y el test lo comprueba para
 * que no pase en vacío.
 */
class ComfortRoundTripTest : StringSpec({

    "la página, la ficha y el porcentaje dicen la misma palabra tras entrenar desde aquí y volver (criterio 2)" {
        val probe = ComfortScenario()
        val chunk = TRAINED_CHUNK
        val page = probe.trainingPage(chunk)
        val start = probe.local(probe.pages.span(page).first)
        val last = probe.chunks[chunk].wordCount - 1
        withClue("la página donde se entrena empieza a mitad del trozo, y quedan palabras detrás") {
            start shouldBeGreaterThan 0
            start shouldBeLessThan last
        }

        val misplaced = mutableListOf<Int>()
        for (w in start + 1..last) {
            // la sesión del RSVP se queda abierta (el punto de guardado) o se cierra: la vuelta es la misma
            val close = w % 2 == 0
            val session = if (close) "cerrada" else "abierta"
            withClue("el RSVP se para antes de la palabra $w del trozo, con su sesión $session") {
                val s = ComfortScenario()
                val segmentId = s.chunks[chunk].id
                val trainFrom = s.readAndTrain(page)
                withClue("«Entrenar desde aquí» guarda hasta la palabra anterior a la página (G605, G627)") {
                    trainFrom shouldBe s.pages.span(page).first
                    s.sessions.lastWordReadIn(segmentId) shouldBe start - 1
                    s.marker() shouldBe trainFrom
                }

                s.rsvp(chunk, from = start, until = w, close = close)

                val progress = s.progress()
                val position = progress.position.shouldNotBeNull()
                position.chunk.segment.id shouldBe segmentId
                position.word shouldBe w
                val global = s.words.globalOf(segmentId, w).shouldNotBeNull()
                val landing = s.pages.span(s.pages.indexOfWord(global))
                withClue("la página de aterrizaje $landing contiene la palabra $global") {
                    (global >= landing.first && global < landing.end) shouldBe true
                }
                s.words.percentAt(global) shouldBe progress.place.shouldNotBeNull().percent
                val naive = s.pages.span(s.pages.indexAt(s.words.startOffsetOf(global)))
                if (global < naive.first || global >= naive.end) misplaced += w

                s.returnAndRead(segmentId, w, landing)
                s.lost.shouldBeEmpty()
            }
        }
        withClue("alguna W está partida entre dos páginas: si no, aterrizar por su primer carácter pasaría igual") {
            misplaced.shouldNotBeEmpty()
        }
    }

    "si el RSVP termina el trozo, la ficha, la página y el porcentaje dicen la primera palabra del siguiente (G628)" {
        val s = ComfortScenario()
        val chunk = TRAINED_CHUNK
        val page = s.trainingPage(chunk)
        val start = s.local(s.pages.span(page).first)
        val segmentId = s.chunks[chunk].id
        s.readAndTrain(page)

        val closed = s.rsvp(chunk, from = start, until = s.chunks[chunk].wordCount, close = false)

        withClue("el RSVP lo cierra terminado, como una continuación: el trozo queda leído") {
            closed.continuedToEnd shouldBe true
            s.progress().overview.chunks[chunk].read shouldBe true
        }
        val next = s.chunks[chunk + 1].id
        val progress = s.progress()
        progress.position.shouldNotBeNull().chunk.segment.id shouldBe next
        progress.position.shouldNotBeNull().word shouldBe 0
        // el final del trozo, como lo devuelve el RSVP (`word == wordCount`), es la primera palabra del siguiente
        val global = s.words.globalOf(segmentId, s.chunks[chunk].wordCount).shouldNotBeNull()
        global shouldBe s.words.globalOf(next, 0)
        val landing = s.pages.span(s.pages.indexOfWord(global))
        (global >= landing.first && global < landing.end) shouldBe true
        s.words.percentAt(global) shouldBe progress.place.shouldNotBeNull().percent

        s.returnAndRead(next, 0, landing)
        s.lost.shouldBeEmpty()
    }
})

/** El trozo donde se entrena: el tercero, con dos trozos enteros antes y uno después. */
private const val TRAINED_CHUNK = 2

/** La primera página que empieza a mitad del trozo [chunk]: desde ella se entrena. */
private fun ComfortScenario.trainingPage(chunk: Int): Int {
    val bounds = words.bounds
    return pages.spans.indexOfFirst { page ->
        bounds.chunkOf(page.first) == chunk && page.first > bounds.startOf(chunk)
    }
}

/** Abre el libro, lee con tiempo hasta la página [page] y entrena desde ella; la palabra global del RSVP. */
private suspend fun ComfortScenario.readAndTrain(page: Int): Int {
    val reading = open()
    reading.read(page)
    reading.visible shouldBe pages.span(page)
    return reading.train()
}

/**
 * La vuelta (G628): el lector se abre en el marcador, que es la palabra [word] del trozo [segmentId], en la página
 * [landing], y la pasa con tiempo. La sesión cómoda que abre empieza justo en esa palabra.
 */
private suspend fun ComfortScenario.returnAndRead(
    segmentId: String,
    word: Int,
    landing: PageSpan,
) {
    val back = open()
    withClue("el lector vuelve a la página de la palabra, con el ancla en ella") {
        back.visible shouldBe landing
        back.state.anchor shouldBe words.globalOf(segmentId, word)
    }
    back.read(1)
    val resumed = comfortSessions().filter { it.segmentId == segmentId }.maxBy { it.startedAt }
    withClue("lo leído en páginas sigue justo donde se paró el RSVP: ni hueco ni solape") {
        resumed.mode shouldBe ReadingMode.COMFORT
        sessions.blocksOf(resumed.id).minBy { it.orderIndex }.startWordIndex shouldBe word
    }
    back.exit()
    marker() shouldBe back.visible.first
}
