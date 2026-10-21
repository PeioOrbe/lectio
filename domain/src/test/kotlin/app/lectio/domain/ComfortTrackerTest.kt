package app.lectio.domain

import app.lectio.domain.ComfortEffect.Finish
import app.lectio.domain.ComfortEffect.Open
import app.lectio.domain.ComfortEffect.Save
import app.lectio.domain.ComfortEvent.Backgrounded
import app.lectio.domain.ComfortEvent.Exited
import app.lectio.domain.ComfortEvent.Landed
import app.lectio.domain.ComfortEvent.Lapsed
import app.lectio.domain.ComfortEvent.PresentationChanged
import app.lectio.domain.ComfortEvent.Repaginated
import app.lectio.domain.ComfortEvent.TrainFromHere
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * La máquina de la sesión cómoda (fase 11, `capas-cd` §3): una prueba por fila de su tabla y los casos de §7, sobre un
 * libro de tres trozos de 20 palabras —`[0, 20)`, `[20, 40)` y `[40, 60)`— con páginas de cinco palabras. Con el
 * tope de fábrica, 1.000 palabras por minuto (G581), una página de cinco palabras cuenta si estuvo a la vista 300 ms.
 */
class ComfortTrackerTest : StringSpec({

    "start acota el ancla a la página, pone el suelo en ella y empieza sin run" {
        ComfortTracker.start(anchor = 7, page = p(1), at = 3 * SECOND) shouldBe ComfortState(
            anchor = 7,
            page = p(1),
            shownAt = 3 * SECOND,
            run = null,
            nextRun = ComfortTracker.FIRST_RUN,
            floor = 7,
        )
        ComfortTracker.start(anchor = 2, page = p(1), at = 0).let { it.anchor to it.floor } shouldBe (5 to 5)
        ComfortTracker.start(anchor = 80, page = p(1), at = 0).let { it.anchor to it.floor } shouldBe (10 to 10)
    }

    // --- Landed ---

    "Landed con un run abierto guarda lo que faltaba y lo cierra sin completar" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND) shouldBe listOf(Open(1, 0, 0), Save(1, 0, 0, 4, SECOND))
        reader.forward(p(2), at = 2 * SECOND).shouldBeEmpty()
        reader.on(Landed(anchor = 42, page = p(8), at = 3 * SECOND)) shouldBe
            listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state shouldBe ComfortState(anchor = 42, page = p(8), shownAt = 3 * SECOND, run = null, nextRun = 2)
    }

    "Landed con un run recién guardado lo cierra sin otro fragmento" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.on(Landed(anchor = 42, page = p(8), at = 2 * SECOND)) shouldBe listOf(closed(1))
        reader.state.run.shouldBeNull()
    }

    "Landed sin run solo cambia el ancla y la página, con el ancla acotada a la página" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.on(Landed(anchor = 23, page = p(4), at = SECOND)).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 23, page = p(4), shownAt = SECOND, run = null, nextRun = 1)
        reader.on(Landed(anchor = 3, page = p(4), at = SECOND)).shouldBeEmpty()
        reader.state.anchor shouldBe 20
        reader.on(Landed(anchor = 99, page = p(4), at = SECOND)).shouldBeEmpty()
        reader.state.anchor shouldBe 25
    }

    "aterrizar y salir no escribe nada (G580)" {
        val reader = TrackerDriver(anchor = 7, page = p(1))
        reader.on(Exited(at = 10 * SECOND)).shouldBeEmpty()
        reader.effects.shouldBeEmpty()
    }

    // --- TurnedForward ---

    "pasar una página que queda por detrás del ancla es una relectura: no pasa nada" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        val run = reader.state.run
        reader.backward(p(1), at = 3 * SECOND).shouldBeEmpty()
        // [max(10, 5), 10) está vacío: la página entera se leyó antes, por rápido que se pase
        reader.forward(p(2), at = 3 * SECOND + MS).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 10, page = p(2), shownAt = 3 * SECOND + MS, run = run, nextRun = 2)
    }

    "saltar y salir tampoco escribe nada, y el ancla pasa a la página siguiente (G580)" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = 100 * MS).shouldBeEmpty()
        reader.state.anchor shouldBe 5
        reader.on(Exited(at = 200 * MS)).shouldBeEmpty()
        reader.effects.shouldBeEmpty()
    }

    "un salto con un run abierto lo cierra sin completar, y la siguiente pasada abre otra sesión" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.forward(p(3), at = 2 * SECOND + 100 * MS) shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state.anchor shouldBe 15
        reader.state.run.shouldBeNull()
        reader.forward(p(4), at = 3 * SECOND + 100 * MS) shouldBe
            listOf(Open(2, 0, 15), Save(2, 0, 15, 19, SECOND), continued(2))
    }

    "el primer paso que cuenta abre la sesión y guarda su primer fragmento a la vez: el marcador queda en p.end" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND) shouldBe listOf(Open(1, 0, 0), Save(1, 0, 0, 4, SECOND))
        // la última palabra guardada es la 4: el marcador, la 5, es la primera de la página que se ve
        reader.state shouldBe ComfortState(
            anchor = 5,
            page = p(1),
            shownAt = SECOND,
            run = ComfortRun(id = 1, chunk = 0, startWord = 0, savedEnd = 5, frontier = 5, pendingNanos = 0),
            nextRun = 2,
        )
    }

    "los pasos siguientes del mismo trozo solo mueven la frontera y acumulan su tiempo" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2500 * MS).shouldBeEmpty()
        reader.forward(p(3), at = 3 * SECOND).shouldBeEmpty()
        reader.state.run shouldBe
            ComfortRun(id = 1, chunk = 0, startWord = 0, savedEnd = 5, frontier = 15, pendingNanos = 2 * SECOND)
        reader.state.anchor shouldBe 15
    }

    "el umbral se cuenta desde el ancla: tras aterrizar a mitad de página solo se exigen sus palabras" {
        // [8, 10) son dos palabras: 120 ms bastan, cuando la página entera pediría 300
        val landed = TrackerDriver(anchor = 8, page = p(1))
        landed.forward(p(2), at = 150 * MS) shouldBe listOf(Open(1, 0, 8), Save(1, 0, 8, 9, 150 * MS))
        TrackerDriver(anchor = 8, page = p(1)).forward(p(2), at = 100 * MS).shouldBeEmpty()
        TrackerDriver(anchor = 5, page = p(1)).forward(p(2), at = 150 * MS).shouldBeEmpty()
    }

    "una página que cruza dos trozos reparte su tiempo por palabras (G622)" {
        val reader = TrackerDriver(anchor = 10, page = PageSpan(10, 15))
        reader.forward(PageSpan(15, 22), at = SECOND)
        // [15, 22): cinco palabras del trozo 0 y dos del 1, así que 700 ms son 500 y 200
        reader.forward(PageSpan(22, 27), at = 1700 * MS) shouldBe listOf(
            Save(1, 0, 15, 19, 500 * MS),
            continued(1),
            Open(2, 1, 0),
            Save(2, 1, 0, 1, 200 * MS),
        )
        reader.state.run shouldBe
            ComfortRun(id = 2, chunk = 1, startWord = 20, savedEnd = 22, frontier = 22, pendingNanos = 0)
        reader.state.anchor shouldBe 22
    }

    "el reparto por palabras suma exactamente el tiempo acreditado" {
        // una palabra del trozo 0 y dos del 1 con un segundo: 333.333.333 y 666.666.667 ns
        TrackerDriver(anchor = 19, page = PageSpan(19, 22)).forward(PageSpan(22, 27), at = SECOND) shouldBe listOf(
            Open(1, 0, 19),
            Save(1, 0, 19, 19, 333_333_333),
            continued(1),
            Open(2, 1, 0),
            Save(2, 1, 0, 1, 666_666_667),
        )
    }

    "completed si el trozo se leyó desde su palabra 0, continuedToEnd si se empezó más adelante" {
        val whole = TrackerDriver(anchor = 0, page = p(0))
        whole.forward(p(1), at = SECOND)
        whole.forward(p(2), at = 2 * SECOND)
        whole.forward(p(3), at = 3 * SECOND)
        whole.forward(p(4), at = 4 * SECOND) shouldBe listOf(Save(1, 0, 5, 19, 3 * SECOND), completed(1))
        whole.state.run.shouldBeNull()
        whole.state.anchor shouldBe 20

        val rest = TrackerDriver(anchor = 7, page = p(1))
        rest.forward(p(2), at = SECOND) shouldBe listOf(Open(1, 0, 7), Save(1, 0, 7, 9, SECOND))
        rest.forward(p(3), at = 2 * SECOND)
        rest.forward(p(4), at = 3 * SECOND) shouldBe listOf(Save(1, 0, 10, 19, 2 * SECOND), continued(1))
    }

    "un trozo entero en una sola página se abre, se guarda y se completa en el mismo paso" {
        val small = ChunkBounds(intArrayOf(0, 4), totalWords = 10)
        val reader = TrackerDriver(anchor = 0, page = PageSpan(0, 4), bounds = small)
        reader.forward(PageSpan(4, 10), at = SECOND) shouldBe
            listOf(Open(1, 0, 0), Save(1, 0, 0, 3, SECOND), completed(1))
        reader.state.run.shouldBeNull()
        reader.state.anchor shouldBe 4
    }

    "pasar a «Fin» con tiempo cierra el último trozo (G583)" {
        val landed = TrackerDriver(anchor = 55, page = p(11))
        landed.forward(END, at = SECOND) shouldBe listOf(Open(1, 2, 15), Save(1, 2, 15, 19, SECOND), continued(1))
        landed.state.anchor shouldBe 60
        landed.state.page shouldBe END

        val whole = TrackerDriver(anchor = 40, page = p(8))
        whole.forward(p(9), at = SECOND)
        whole.forward(p(10), at = 2 * SECOND)
        whole.forward(p(11), at = 3 * SECOND)
        whole.forward(END, at = 4 * SECOND) shouldBe listOf(Save(1, 2, 5, 19, 3 * SECOND), completed(1))
    }

    "pasar a «Fin» sin tiempo es un salto: cierra sin completar" {
        val reader = TrackerDriver(anchor = 40, page = p(8))
        reader.forward(p(9), at = SECOND)
        reader.forward(p(10), at = 2 * SECOND)
        reader.forward(p(11), at = 3 * SECOND)
        reader.forward(END, at = 3 * SECOND + 100 * MS) shouldBe listOf(Save(1, 2, 5, 14, 2 * SECOND), closed(1))
        reader.state.anchor shouldBe 60
        reader.state.run.shouldBeNull()
        TrackerDriver(anchor = 55, page = p(11)).forward(END, at = 100 * MS).shouldBeEmpty()
    }

    "«Fin del capítulo» no hace nada: su tiempo no se acredita y la página siguiente cuenta desde ella" {
        val reader = TrackerDriver(anchor = 15, page = p(3))
        reader.forward(CHAPTER_END, at = SECOND) shouldBe
            listOf(Open(1, 0, 15), Save(1, 0, 15, 19, SECOND), continued(1))
        reader.forward(p(4), at = 5 * SECOND).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 20, page = p(4), shownAt = 5 * SECOND, run = null, nextRun = 2)
        // un segundo en [20, 25): los cuatro de «Fin del capítulo» no van a ningún fragmento
        reader.forward(p(5), at = 6 * SECOND) shouldBe listOf(Open(2, 1, 0), Save(2, 1, 0, 4, SECOND))
    }

    // --- TurnedBackward ---

    "mirar atrás desde «Fin del capítulo» no vuelve a contar nada (G623)" {
        val reader = TrackerDriver(anchor = 15, page = p(3))
        reader.forward(CHAPTER_END, at = SECOND)
        // sin run y desde una página de fin, atrás es relectura: el ancla vuelve al suelo, la 20
        reader.backward(p(3), at = 2 * SECOND).shouldBeEmpty()
        reader.state.anchor shouldBe 20
        reader.forward(CHAPTER_END, at = 10 * SECOND).shouldBeEmpty()
        reader.forward(p(4), at = 11 * SECOND).shouldBeEmpty()
        reader.effects shouldBe listOf(Open(1, 0, 15), Save(1, 0, 15, 19, SECOND), continued(1))
    }

    "mirar atrás desde «Fin del capítulo» o «Fin» no vuelve a contar aunque la última página cruce dos trozos (G623)" {
        // trozos [0, 20), [20, 24) y [24, 44); el primer capítulo acaba en 24 y su última página, [17, 24), empieza en
        // el trozo 0: el 1 es más corto que ella. Con 700 ms, cada palabra se lleva 100
        val short = ChunkBounds(intArrayOf(0, 20, 24), totalWords = 44)
        val last = PageSpan(17, 24)
        val chapterEnd = PageSpan(24, 24, PageKind.CHAPTER_END)
        val bothChunks = listOf(
            Open(1, 0, 17),
            Save(1, 0, 17, 19, 300 * MS),
            continued(1),
            Open(2, 1, 0),
            Save(2, 1, 0, 3, 400 * MS),
            completed(2),
        )
        val reader = TrackerDriver(anchor = 17, page = last, bounds = short)
        reader.forward(chapterEnd, at = 700 * MS) shouldBe bothChunks
        // sin run, ancla − 1 = 23 es del trozo 1 y [17, 24) empieza en el 0; desde una página de fin es relectura
        reader.backward(last, at = 2 * SECOND).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 24, page = last, shownAt = 2 * SECOND, run = null, nextRun = 3)
        reader.forward(chapterEnd, at = 10 * SECOND).shouldBeEmpty()
        reader.forward(PageSpan(24, 29), at = 11 * SECOND).shouldBeEmpty()
        reader.effects shouldBe bothChunks

        // un libro terminado se abre en «Fin» (G630): mirar su última página, que cruza dos trozos, tampoco cuenta
        val book = ChunkBounds(intArrayOf(0, 20), totalWords = 24)
        val end = PageSpan(24, 24, PageKind.BOOK_END)
        val reopened = TrackerDriver(anchor = 24, page = end, bounds = book)
        reopened.backward(last, at = SECOND).shouldBeEmpty()
        reopened.state.anchor shouldBe 24
        reopened.forward(end, at = 10 * SECOND).shouldBeEmpty()
        reopened.effects.shouldBeEmpty()

        // y si la última página se pasó deprisa, volver a ella desde el fin deja contarla: el suelo se quedó en 17
        val skimmed = TrackerDriver(anchor = 17, page = last, bounds = short)
        skimmed.forward(chapterEnd, at = 100 * MS).shouldBeEmpty()
        skimmed.backward(last, at = 200 * MS).shouldBeEmpty()
        skimmed.state.anchor shouldBe 17
        skimmed.forward(chapterEnd, at = 900 * MS) shouldBe bothChunks
    }

    "atrás dentro del trozo no reduce lo visto: lo que se vuelve a pasar es relectura" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        val run = reader.state.run
        reader.backward(p(1), at = 3 * SECOND).shouldBeEmpty()
        reader.backward(p(0), at = 4 * SECOND).shouldBeEmpty()
        reader.state.run shouldBe run
        reader.state.anchor shouldBe 10
        reader.forward(p(1), at = 5 * SECOND).shouldBeEmpty()
        reader.forward(p(2), at = 6 * SECOND).shouldBeEmpty()
        reader.forward(p(3), at = 7 * SECOND).shouldBeEmpty()
        reader.on(Exited(at = 7 * SECOND)) shouldBe listOf(Save(1, 0, 5, 14, 2 * SECOND), closed(1))
    }

    "atrás a una página que empieza en K−1 con el run en K cierra la sesión, y la siguiente pasada la reabre (G623)" {
        val reader = TrackerDriver(anchor = 23, page = PageSpan(23, 28))
        reader.forward(PageSpan(28, 33), at = SECOND) shouldBe listOf(Open(1, 1, 3), Save(1, 1, 3, 7, SECOND))
        reader.backward(PageSpan(23, 28), at = 2 * SECOND).shouldBeEmpty()
        // [17, 23) empieza en el trozo 0 y toca el 1, el del run
        reader.backward(PageSpan(17, 23), at = 3 * SECOND) shouldBe listOf(closed(1))
        reader.state shouldBe
            ComfortState(anchor = 17, page = PageSpan(17, 23), shownAt = 3 * SECOND, run = null, nextRun = 2)
        reader.forward(PageSpan(23, 28), at = 4 * SECOND) shouldBe listOf(
            Open(2, 0, 17),
            Save(2, 0, 17, 19, 500 * MS),
            continued(2),
            Open(3, 1, 0),
            Save(3, 1, 0, 2, 500 * MS),
        )
    }

    "atrás sin run toma como referencia el trozo de ancla − 1" {
        // aterrizado en 23, del trozo 1: [17, 23) empieza en el 0 y vuelve a aterrizar en su primera palabra
        val inside = TrackerDriver(anchor = 23, page = PageSpan(23, 28))
        inside.backward(PageSpan(17, 23), at = SECOND).shouldBeEmpty()
        inside.state.anchor shouldBe 17
        // aterrizado en 20, el principio del trozo 1: ancla − 1 es del 0, y la página de atrás también
        val atStart = TrackerDriver(anchor = 20, page = p(4))
        atStart.backward(p(3), at = SECOND).shouldBeEmpty()
        atStart.state.anchor shouldBe 20
        atStart.state.page shouldBe p(3)
    }

    "una visita acredita como mucho diez minutos (G621)" {
        TrackerDriver(anchor = 0, page = p(0)).forward(p(1), at = 15 * MINUTE) shouldBe
            listOf(Open(1, 0, 0), Save(1, 0, 0, 4, 10 * MINUTE))
    }

    // --- Repaginated ---

    "Repaginated que conserva la primera palabra no mide nada, y la visita vuelve a empezar (G581)" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.on(Repaginated(PageSpan(0, 8), at = 200 * MS)).shouldBeEmpty()
        reader.state shouldBe
            ComfortState(anchor = 0, page = PageSpan(0, 8), shownAt = 200 * MS, run = null, nextRun = 1)
        // [0, 8) pide 480 ms y con la letra nueva lleva 300 a la vista: es un salto, aunque desde 0 vayan 500
        reader.forward(PageSpan(8, 16), at = 500 * MS).shouldBeEmpty()
        reader.state shouldBe
            ComfortState(anchor = 8, page = PageSpan(8, 16), shownAt = 500 * MS, run = null, nextRun = 1, floor = 0)
        // con 480 ms desde que se repaginó sí cuenta, y acredita solo esos 480
        val enough = TrackerDriver(anchor = 0, page = p(0))
        enough.on(Repaginated(PageSpan(0, 8), at = 200 * MS))
        enough.forward(PageSpan(8, 16), at = 680 * MS) shouldBe listOf(Open(1, 0, 0), Save(1, 0, 0, 7, 480 * MS))

        val running = TrackerDriver(anchor = 0, page = p(0))
        running.forward(p(1), at = SECOND)
        running.forward(p(2), at = 2 * SECOND)
        val before = running.state
        running.on(Repaginated(PageSpan(8, 14), at = 2500 * MS)).shouldBeEmpty()
        running.state shouldBe before.copy(page = PageSpan(8, 14), shownAt = 2500 * MS)
    }

    "«Aa» que repagina a una página con más palabras no le pasa el tiempo de la vieja (G581, G586)" {
        val reader = TrackerDriver(anchor = 20, page = p(4))
        reader.forward(p(5), at = SECOND) shouldBe listOf(Open(1, 1, 0), Save(1, 1, 0, 4, SECOND))
        // [25, 30) lleva 30 s a la vista; «Aa» la repagina en [25, 40) con el reloj parado, y al cerrarse cierra la
        // sesión
        reader.on(Repaginated(PageSpan(25, 40), at = 31 * SECOND)).shouldBeEmpty()
        reader.on(PresentationChanged(at = 31 * SECOND)) shouldBe listOf(closed(1))
        // [25, 40) pide 900 ms: pasarla medio segundo después es un salto, y [25, 40) no se da por leído
        reader.forward(p(8), at = 31_500 * MS).shouldBeEmpty()
        reader.state shouldBe
            ComfortState(anchor = 40, page = p(8), shownAt = 31_500 * MS, run = null, nextRun = 2, floor = 25)
        reader.effects shouldBe listOf(Open(1, 1, 0), Save(1, 1, 0, 4, SECOND), closed(1))
    }

    "Repaginated a una página que no tiene la primera palabra de la anterior es un salto" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.on(Repaginated(PageSpan(16, 24), at = 2500 * MS)) shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state shouldBe
            ComfortState(anchor = 16, page = PageSpan(16, 24), shownAt = 2500 * MS, run = null, nextRun = 2)
    }

    // --- PresentationChanged ---

    "«Aa» cierra la sesión y la siguiente pasada abre otra en la misma palabra (G586)" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.on(PresentationChanged(at = 2500 * MS)) shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state shouldBe
            ComfortState(anchor = 10, page = p(2), shownAt = 2500 * MS, run = null, nextRun = 2)
        // la visita vuelve a empezar con la presentación nueva: la sesión nueva no se lleva el medio segundo de antes
        reader.forward(p(3), at = 3 * SECOND) shouldBe listOf(Open(2, 0, 10), Save(2, 0, 10, 14, 500 * MS))
    }

    "PresentationChanged sin run no escribe nada, y la visita también vuelve a empezar" {
        val reader = TrackerDriver(anchor = 12, page = p(2))
        val before = reader.state
        reader.on(PresentationChanged(at = SECOND)).shouldBeEmpty()
        reader.state shouldBe before.copy(shownAt = SECOND)
    }

    // --- Backgrounded ---

    "Backgrounded guarda lo leído que faltaba y deja el run abierto; sin nada pendiente no guarda" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.on(Backgrounded(at = 2500 * MS)) shouldBe listOf(Save(1, 0, 5, 9, SECOND))
        reader.state.run shouldBe
            ComfortRun(id = 1, chunk = 0, startWord = 0, savedEnd = 10, frontier = 10, pendingNanos = 0)
        reader.on(Backgrounded(at = 2600 * MS)).shouldBeEmpty()
        reader.forward(p(3), at = 3 * SECOND).shouldBeEmpty()
        reader.on(Exited(at = 3 * SECOND)) shouldBe listOf(Save(1, 0, 10, 14, SECOND), closed(1))
        TrackerDriver(anchor = 0, page = p(0)).on(Backgrounded(at = SECOND)).shouldBeEmpty()
    }

    // --- Lapsed ---

    "Lapsed del run abierto lo olvida sin escribir y sigue en la misma palabra" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.on(Lapsed(run = 1, at = 2500 * MS)).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 10, page = p(2), shownAt = 2 * SECOND, run = null, nextRun = 2)
        // [5, 10) se pierde con su sesión; la siguiente pasada abre otra en la misma palabra
        reader.forward(p(3), at = 3 * SECOND) shouldBe listOf(Open(2, 0, 10), Save(2, 0, 10, 14, SECOND))
    }

    "Lapsed de un run antiguo se ignora" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.on(Lapsed(run = 1, at = SECOND))
        reader.forward(p(2), at = 2 * SECOND)
        val before = reader.state
        before.run?.id shouldBe 2
        reader.on(Lapsed(run = 1, at = 2500 * MS)).shouldBeEmpty()
        reader.state shouldBe before
    }

    // --- TrainFromHere ---

    "«Entrenar desde aquí» guarda hasta la página anterior, cierra y no cuenta la página a la vista (G627)" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        val step = reader.step(TrainFromHere(at = 30 * SECOND))
        step.effects shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        step.trainFrom shouldBe 10
        step.state.run.shouldBeNull()
    }

    "«Entrenar desde aquí» empieza en la primera palabra de la página, también donde se aterrizó (G627)" {
        val step = TrackerDriver(anchor = 12, page = p(2)).step(TrainFromHere(at = SECOND))
        step.effects.shouldBeEmpty()
        step.trainFrom shouldBe 10
        TrackerDriver(anchor = 12, page = p(2)).step(Exited(at = SECOND)).trainFrom.shouldBeNull()
    }

    // --- Exited ---

    "salir guarda lo que faltaba y cierra sin completar; sin run no hace nada" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.on(Exited(at = 3 * SECOND)) shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state.run.shouldBeNull()
        reader.on(Exited(at = 4 * SECOND)).shouldBeEmpty()
    }

    // --- una página que no sigue a la anterior ---

    "pasar a una página que no sigue a la anterior es un salto para las palabras de en medio" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        // de [5, 10) a [15, 20): [5, 10) se pasó con tiempo, pero [10, 15) no se vio, y el suelo se queda en 10
        reader.forward(p(3), at = 2 * SECOND) shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state shouldBe
            ComfortState(anchor = 15, page = p(3), shownAt = 2 * SECOND, run = null, nextRun = 2, floor = 10)
        // y atrás a una página por delante del ancla, lo mismo
        val back = TrackerDriver(anchor = 10, page = p(2))
        back.backward(p(5), at = SECOND).shouldBeEmpty()
        back.state.anchor shouldBe 25
        back.state.floor shouldBe 10
    }

    // --- el suelo: volver atrás tras un salto ---

    "tras un salto, volver a la página saltada deja contarla: al pasarla con tiempo se abre un run desde el suelo" {
        val reader = TrackerDriver(anchor = 5, page = p(1))
        // [5, 10) en 100 ms es un salto: el ancla pasa a la página siguiente y el suelo se queda en 5
        reader.forward(p(2), at = 100 * MS).shouldBeEmpty()
        reader.state shouldBe
            ComfortState(anchor = 10, page = p(2), shownAt = 100 * MS, run = null, nextRun = 1, floor = 5)
        reader.backward(p(1), at = 200 * MS).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 5, page = p(1), shownAt = 200 * MS, run = null, nextRun = 1)
        reader.forward(p(2), at = 1200 * MS) shouldBe listOf(Open(1, 0, 5), Save(1, 0, 5, 9, SECOND))
        reader.forward(p(3), at = 2200 * MS).shouldBeEmpty()
        reader.state.run shouldBe
            ComfortRun(id = 1, chunk = 0, startWord = 5, savedEnd = 10, frontier = 15, pendingNanos = SECOND)
    }

    "hojear cinco páginas deprisa y volver a donde se estaba sigue contando desde allí, sin hueco en el trozo" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND) shouldBe listOf(Open(1, 0, 0), Save(1, 0, 0, 4, SECOND))
        // cinco páginas en medio segundo, hasta [30, 35) del trozo 1: el primer salto cierra la sesión
        reader.forward(p(2), at = 1100 * MS) shouldBe listOf(closed(1))
        reader.forward(p(3), at = 1200 * MS).shouldBeEmpty()
        reader.forward(p(4), at = 1300 * MS).shouldBeEmpty()
        reader.forward(p(5), at = 1400 * MS).shouldBeEmpty()
        reader.forward(p(6), at = 1500 * MS).shouldBeEmpty()
        reader.state.anchor shouldBe 30
        // y de vuelta, página a página, hasta [5, 10), la que se estaba leyendo
        reader.backward(p(5), at = 2000 * MS).shouldBeEmpty()
        reader.backward(p(4), at = 2100 * MS).shouldBeEmpty()
        reader.backward(p(3), at = 2200 * MS).shouldBeEmpty()
        reader.backward(p(2), at = 2300 * MS).shouldBeEmpty()
        reader.backward(p(1), at = 2400 * MS).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 5, page = p(1), shownAt = 2400 * MS, run = null, nextRun = 2)
        reader.forward(p(2), at = 3400 * MS) shouldBe listOf(Open(2, 0, 5), Save(2, 0, 5, 9, SECOND))
        reader.forward(p(3), at = 4400 * MS).shouldBeEmpty()
        reader.forward(p(4), at = 5400 * MS) shouldBe listOf(Save(2, 0, 10, 19, 2 * SECOND), continued(2))
        reader.forward(p(5), at = 6400 * MS) shouldBe listOf(Open(3, 1, 0), Save(3, 1, 0, 4, SECOND))
        // el trozo 0 queda guardado de su palabra 0 a la 19, sin hueco: puede llegar a «leído entero»
        reader.effects.filterIsInstance<Save>().filter { it.chunk == 0 }.flatMap { it.fromWord..it.toWord } shouldBe
            (0..19).toList()
    }

    "hojear por encima de una página que cruza dos trozos y volver: su aterrizaje (G623) no sube el suelo" {
        val reader = TrackerDriver(anchor = 5, page = PageSpan(5, 10))
        reader.forward(PageSpan(10, 17), at = 50 * MS).shouldBeEmpty()
        reader.forward(PageSpan(17, 23), at = 100 * MS).shouldBeEmpty()
        reader.forward(PageSpan(23, 28), at = 150 * MS).shouldBeEmpty()
        // [17, 23) empieza en el trozo 0 y ancla − 1 = 22 es del 1: vuelve a aterrizar en 17, y el suelo sigue en 5
        reader.backward(PageSpan(17, 23), at = 200 * MS).shouldBeEmpty()
        reader.state shouldBe
            ComfortState(anchor = 17, page = PageSpan(17, 23), shownAt = 200 * MS, run = null, nextRun = 1, floor = 5)
        reader.backward(PageSpan(10, 17), at = 250 * MS).shouldBeEmpty()
        reader.backward(PageSpan(5, 10), at = 300 * MS).shouldBeEmpty()
        reader.state.anchor shouldBe 5
        // si el aterrizaje subiera el suelo a 17, [5, 17) quedaría por contada sin haberse leído
        reader.forward(PageSpan(10, 17), at = 1300 * MS) shouldBe listOf(Open(1, 0, 5), Save(1, 0, 5, 9, SECOND))
        reader.forward(PageSpan(17, 23), at = 2300 * MS).shouldBeEmpty()
        reader.forward(PageSpan(23, 28), at = 3300 * MS) shouldBe listOf(
            Save(1, 0, 10, 19, 1500 * MS),
            continued(1),
            Open(2, 1, 0),
            Save(2, 1, 0, 2, 500 * MS),
        )
    }

    "atrás sin un salto antes no cambia nada: el ancla ya estaba en el suelo" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        reader.forward(p(3), at = 3 * SECOND)
        reader.forward(p(4), at = 4 * SECOND) shouldBe listOf(Save(1, 0, 5, 19, 3 * SECOND), completed(1))
        val before = reader.state
        before shouldBe ComfortState(anchor = 20, page = p(4), shownAt = 4 * SECOND, run = null, nextRun = 2)
        reader.backward(p(3), at = 5 * SECOND).shouldBeEmpty()
        reader.backward(p(2), at = 6 * SECOND).shouldBeEmpty()
        reader.state shouldBe before.copy(page = p(2), shownAt = 6 * SECOND)
        reader.forward(p(3), at = 7 * SECOND).shouldBeEmpty()
        reader.forward(p(4), at = 8 * SECOND).shouldBeEmpty()
        reader.forward(p(5), at = 9 * SECOND) shouldBe listOf(Open(2, 1, 0), Save(2, 1, 0, 4, SECOND))
    }

    "atrás más allá del suelo no vuelve a contar las páginas ya contadas, y la saltada cuenta una vez" {
        val reader = TrackerDriver(anchor = 0, page = p(0))
        reader.forward(p(1), at = SECOND)
        reader.forward(p(2), at = 2 * SECOND)
        // [10, 15) pasada deprisa: un salto que guarda [5, 10), cierra la sesión y deja el suelo en 10
        reader.forward(p(3), at = 2100 * MS) shouldBe listOf(Save(1, 0, 5, 9, SECOND), closed(1))
        reader.state.anchor shouldBe 15
        reader.backward(p(2), at = 3 * SECOND).shouldBeEmpty()
        reader.state.anchor shouldBe 10
        reader.backward(p(1), at = 4 * SECOND).shouldBeEmpty()
        reader.backward(p(0), at = 5 * SECOND).shouldBeEmpty()
        reader.state shouldBe ComfortState(anchor = 10, page = p(0), shownAt = 5 * SECOND, run = null, nextRun = 2)
        // [0, 10) se contó antes del salto: es relectura, por despacio que se pase
        reader.forward(p(1), at = 6 * SECOND).shouldBeEmpty()
        reader.forward(p(2), at = 7 * SECOND).shouldBeEmpty()
        reader.forward(p(3), at = 8 * SECOND) shouldBe listOf(Open(2, 0, 10), Save(2, 0, 10, 14, SECOND))
        reader.effects.filterIsInstance<Save>().flatMap { it.fromWord..it.toWord } shouldBe (0..14).toList()
    }

    "tras un salto, repaginar deja contar lo saltado que enseña la página nueva" {
        val reader = TrackerDriver(anchor = 5, page = p(1))
        reader.forward(p(2), at = 100 * MS).shouldBeEmpty()
        // [8, 16) contiene la 10, la primera de la página de antes: la misma lectura, con el ancla en max(8, suelo)
        reader.on(Repaginated(PageSpan(8, 16), at = 200 * MS)).shouldBeEmpty()
        reader.state shouldBe
            ComfortState(anchor = 8, page = PageSpan(8, 16), shownAt = 200 * MS, run = null, nextRun = 1, floor = 5)
        // [8, 16) pide 480 ms y está a la vista desde los 200, no desde los 100 de la página de antes
        reader.forward(PageSpan(16, 24), at = 1100 * MS) shouldBe
            listOf(Open(1, 0, 8), Save(1, 0, 8, 15, 900 * MS))
    }
})

private const val MS = 1_000_000L
private const val SECOND = 1_000 * MS
private const val MINUTE = 60 * SECOND

/** Tres trozos de 20 palabras: `[0, 20)`, `[20, 40)` y `[40, 60)`. */
private val BOOK = ChunkBounds(intArrayOf(0, 20, 40), totalWords = 60)

/** «Fin», detrás de la última página. */
private val END = PageSpan(60, 60, PageKind.BOOK_END)

/** «Fin del capítulo» tras el trozo 0, que es un capítulo entero. */
private val CHAPTER_END = PageSpan(20, 20, PageKind.CHAPTER_END)

/** La página [index] de cinco palabras: `[5·index, 5·index + 5)`. */
private fun p(index: Int) = PageSpan(5 * index, 5 * index + 5)

private fun closed(run: Long) = Finish(run, completed = false, continuedToEnd = false)

private fun completed(run: Long) = Finish(run, completed = true, continuedToEnd = false)

private fun continued(run: Long) = Finish(run, completed = false, continuedToEnd = true)

/** La máquina desde un aterrizaje en el instante 0, con todos los efectos que va pidiendo en [effects]. */
private class TrackerDriver(
    anchor: Int,
    page: PageSpan,
    private val bounds: ChunkBounds = BOOK,
) {
    var state: ComfortState = ComfortTracker.start(anchor, page, at = 0L)
        private set
    val effects = mutableListOf<ComfortEffect>()

    fun step(event: ComfortEvent): ComfortStep = ComfortTracker.step(state, event, bounds).also {
        state = it.state
        effects += it.effects
    }

    fun on(event: ComfortEvent): List<ComfortEffect> = step(event).effects

    fun forward(
        to: PageSpan,
        at: Long,
    ): List<ComfortEffect> = on(ComfortEvent.TurnedForward(to, at))

    fun backward(
        to: PageSpan,
        at: Long,
    ): List<ComfortEffect> = on(ComfortEvent.TurnedBackward(to, at))
}
