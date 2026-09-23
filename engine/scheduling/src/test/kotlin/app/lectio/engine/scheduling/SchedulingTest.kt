package app.lectio.engine.scheduling

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe

/** Casos concretos del planificador, el registro y el reloj, con números que se pueden seguir a mano. */
class SchedulingTest : StringSpec({
    val frame = 16_666_666L // 60 Hz

    "se cuantizan instantes, no duraciones: 500 y 550 WPM ya no se presentan igual (docs/02 §2.3)" {
        // Redondeando cada duración, 120 ms y 109 ms dan los dos 7 fotogramas (116,7 ms): 514 WPM.
        val at500 = PresentationScheduler(LongArray(100) { 120_000_000L }, frame)
        val at550 = PresentationScheduler(LongArray(100) { 109_090_909L }, frame)
        (100 * 60e9 / at500.totalNanos) shouldBe (500.0 plusOrMinus 1.0)
        (100 * 60e9 / at550.totalNanos) shouldBe (550.0 plusOrMinus 1.0)
    }

    "cada instante se redondea al fotograma más cercano" {
        val s = PresentationScheduler(longArrayOf(25_000_000, 25_000_000, 25_000_000), 10_000_000)
        // nominales 0, 25, 50, 75 ms → cuantizados 0, 30, 50, 80 (la mitad, hacia arriba)
        (0..2).map(s::onsetOf) shouldContainExactly listOf(0L, 30_000_000L, 50_000_000L)
        (0..2).map(s::nominalOnsetOf) shouldContainExactly listOf(0L, 25_000_000L, 50_000_000L)
        s.totalNanos shouldBe 80_000_000L
    }

    "indexAt devuelve el ítem vigente y -1 al terminar" {
        val s = PresentationScheduler(longArrayOf(30_000_000, 30_000_000), 10_000_000)
        s.indexAt(0) shouldBe 0
        s.indexAt(29_999_999) shouldBe 0
        s.indexAt(30_000_000) shouldBe 1
        s.indexAt(60_000_000) shouldBe -1
        // con el medio fotograma de margen, una marca que llega 50 µs antes ya cuenta
        s.indexForFrame(29_950_000) shouldBe 1
    }

    "un tramo empieza en su ítem y cuenta el tiempo desde él (G1)" {
        val s = PresentationScheduler(longArrayOf(30_000_000, 30_000_000, 40_000_000), 10_000_000).from(1)
        s.itemCount shouldBe 2
        s.indexAt(0) shouldBe 1
        s.indexAt(30_000_000) shouldBe 2
        s.nominalOnsetOf(2) shouldBe 30_000_000L
        s.totalNanos shouldBe 70_000_000L
        PresentationScheduler(longArrayOf(30_000_000), 10_000_000, firstItem = 1).indexAt(0) shouldBe -1
    }

    "se niega a planificar ítems más cortos que un fotograma" {
        shouldThrow<IllegalArgumentException> { PresentationScheduler(longArrayOf(10_000_000), frame) }
        shouldThrow<IllegalArgumentException> { PresentationScheduler(longArrayOf(30_000_000), 0) }
        shouldThrow<IllegalArgumentException> { PresentationScheduler(longArrayOf(30_000_000), frame, firstItem = 2) }
    }

    "el jitter se mide sobre instantes: un retraso fijo por palabra se acumula y lo invalida" {
        // 7,6 ms de más por palabra pasa el umbral palabra a palabra, pero no sobre instantes
        val recorder = TimingRecorder(totalItems = 20, frameNanos = frame)
        val s = PresentationScheduler(LongArray(20) { 120_000_000L }, frame)
        recorder.beginTramo(s, 0)
        for (i in 0 until 20) recorder.onShown(i, i * 127_600_000L)
        recorder.finish(20 * 127_600_000L)
        val report = recorder.report()
        report.timingValid.shouldBeFalse()
        report.meanSignedErrorNanos shouldBe report.meanAbsErrorNanos
        recorder.actualDurationNanos(0) shouldBe 127_600_000L
        recorder.actualDurationNanos(19) shouldBe 127_600_000L
    }

    "un display que pierde tres de cada cuatro fotogramas da un bloque inválido" {
        val s = PresentationScheduler(LongArray(200) { 100_000_000L }, frame)
        val recorder = TimingRecorder(s.itemCount, frame)
        val clock = PresentationClock(recorder)
        clock.startTramo(s)
        var k = 0L
        while (clock.onFrame(k * frame) >= 0) k += 4 // ítems de 6 fotogramas: la mitad llega 2 tarde
        recorder.report().timingValid.shouldBeFalse()
        (recorder.report().p95Frames > 1.5).shouldBeTrue()
    }

    "un salto abre tramo en el fotograma siguiente y corta la duración del ítem que se veía" {
        val durations = LongArray(10) { 100_000_000L }
        val s = PresentationScheduler(durations, 10_000_000)
        val recorder = TimingRecorder(10, 10_000_000)
        val clock = PresentationClock(recorder)
        clock.startTramo(s)
        var t = 0L
        repeat(25) { clock.onFrame(t).also { t += 10_000_000 } } // ítems 0, 1 y la mitad del 2
        clock.shownItem shouldBe 2
        clock.startTramo(s.from(0)) // ← retroceder al principio
        clock.onFrame(t) shouldBe 0
        recorder.eventCount shouldBe 4
        recorder.actualDurationNanos(2) shouldBe -1 // el ítem 2 se cortó
        recorder.onsetErrorNanos(3) shouldBe 0L // el tramo nuevo cuenta desde su comienzo
        recorder.wasShown(2).shouldBeTrue()
        recorder.wasShown(5).shouldBeFalse()
    }

    "se muestrea uno de cada N ítems y todos los que se desviaron más de un fotograma" {
        val s = PresentationScheduler(LongArray(40) { 100_000_000L }, 10_000_000)
        val recorder = TimingRecorder(40, 10_000_000)
        recorder.beginTramo(s, 0)
        for (i in 0 until 40) recorder.onShown(i, i * 100_000_000L + if (i == 7) 25_000_000L else 0L)
        recorder.samples(sampleRate = 20).map { it.item } shouldContainExactly listOf(0, 7, 20)
        recorder.samples(sampleRate = 20)[1].let {
            it.nominalOnsetNanos shouldBe 700_000_000L
            it.onsetOffsetNanos shouldBe 725_000_000L
            it.nominalDurationNanos shouldBe 100_000_000L
            it.actualDurationNanos shouldBe 75_000_000L
        }
        recorder.actualDurationNanos(39) shouldBe -1 // sin cerrar el bloque no se sabe
        shouldThrow<IllegalArgumentException> { recorder.samples(0) }
    }

    "el p95 es por rango más cercano: con 10 medidas, una de 30 ms a 60 Hz ya lo invalida" {
        val s = PresentationScheduler(LongArray(11) { 100_000_000L }, frame)
        val recorder = TimingRecorder(11, frame)
        recorder.beginTramo(s, 0)
        for (i in 0..10) recorder.onShown(i, s.nominalOnsetOf(i) + if (i == 5) 30_000_000L else 0L)
        val report = recorder.report()
        report.eventCount shouldBe 10 // la primera aparición del tramo no se mide
        report.p95AbsErrorNanos shouldBe 30_000_000L
        report.timingValid.shouldBeFalse()
    }

    "un tramo que no empieza en el primer ítem registra por índice del texto (G1)" {
        val s = PresentationScheduler(LongArray(10) { 100_000_000L }, 10_000_000).from(6)
        val recorder = TimingRecorder(s.totalItems, 10_000_000)
        val clock = PresentationClock(recorder)
        clock.startTramo(s)
        var t = 0L
        while (clock.onFrame(t) >= 0) t += 10_000_000
        recorder.wasShown(9).shouldBeTrue()
        recorder.wasShown(5).shouldBeFalse()
        shouldThrow<IllegalArgumentException> { TimingRecorder(4, 10_000_000).beginTramo(s, 0) }
    }

    "itemOf traduce aparición a ítem: con un ítem saltado, los dos índices dejan de coincidir" {
        // Tres ítems de un fotograma y uno de dos, a 100 Hz. El fotograma del ítem 1 no llega: el
        // display pasa del 0 al 2, y la aparición 1 es el ítem 2, no el 1.
        val frame = 10_000_000L
        val s = PresentationScheduler(longArrayOf(frame, frame, frame, 2 * frame), frame)
        val recorder = TimingRecorder(4, frame)
        val clock = PresentationClock(recorder)
        clock.startTramo(s)
        listOf(0L, 2L, 3L, 4L, 5L).forEach { k -> clock.onFrame(k * frame) }
        recorder.eventCount shouldBe 3
        (0 until recorder.eventCount).map(recorder::itemOf) shouldContainExactly listOf(0, 2, 3)
        recorder.wasShown(1).shouldBeFalse()
        recorder.actualDurationNanos(0) shouldBe 2 * frame // el 0 siguió en pantalla el fotograma perdido
        recorder.actualDurationNanos(2) shouldBe 2 * frame
        shouldThrow<IllegalArgumentException> { recorder.itemOf(3) }
        shouldThrow<IllegalArgumentException> { recorder.itemOf(-1) }
    }

    "retroceder tras terminar no deja duraciones negativas ni corta el último ítem" {
        val s = PresentationScheduler(LongArray(5) { 100_000_000L }, 10_000_000)
        val recorder = TimingRecorder(5, 10_000_000)
        val clock = PresentationClock(recorder)
        clock.startTramo(s)
        var t = 0L
        while (clock.onFrame(t) >= 0) t += 10_000_000 // termina a los 500 ms
        clock.startTramo(s.from(2)) // ← al ítem 2
        repeat(15) { clock.onFrame(t).also { t += 10_000_000 } }
        (0 until recorder.eventCount).map(recorder::actualDurationNanos).filter { it < -1 }.shouldBeEmpty()
        recorder.actualDurationNanos(4) shouldBe 100_000_000L // el que terminó el bloque, entero
    }

    "sin apariciones, el informe está vacío y es válido" {
        TimingRecorder(0, frame).report().let {
            it.eventCount shouldBe 0
            it.timingValid.shouldBeTrue()
        }
    }

    "el registro crece si los retrocesos repiten más ítems de los previstos" {
        val s = PresentationScheduler(LongArray(2) { 100_000_000L }, 10_000_000)
        val recorder = TimingRecorder(2, 10_000_000)
        recorder.beginTramo(s, 0)
        repeat(200) { recorder.onShown(it % 2, (it % 2) * 100_000_000L) }
        recorder.eventCount shouldBe 200
        shouldThrow<IllegalStateException> { TimingRecorder(2, 10_000_000).onShown(0, 0) }
    }

    "un tramo pendiente se sabe antes del fotograma que lo aplica" {
        val s = PresentationScheduler(longArrayOf(100_000_000L, 100_000_000L, 100_000_000L), 10_000_000L)
        val clock = PresentationClock(TimingRecorder(3, 10_000_000L))
        clock.startTramo(s)
        clock.pendingFirstItem shouldBe 0
        clock.onFrame(0L) shouldBe 0
        clock.pendingFirstItem shouldBe -1
        clock.startTramo(s.from(2))
        clock.pendingFirstItem shouldBe 2
    }

    "los fotogramas que llegan entre pausar y reanudar no mueven el reloj ni el ítem" {
        val frame = 10_000_000L
        val s = PresentationScheduler(longArrayOf(50_000_000L, 50_000_000L, 50_000_000L), frame)
        val clock = PresentationClock(TimingRecorder(3, frame))
        clock.startTramo(s)
        var t = 0L
        while (clock.onFrame(t) < 1) t += frame
        val elapsed = clock.elapsedNanos
        clock.pause()
        clock.onFrame(t + frame) shouldBe 1 // el fotograma que Compose entrega después de pausar
        clock.onFrame(t + 2_000_000_000L) shouldBe 1 // y cualquiera durante la pausa
        clock.elapsedNanos shouldBe elapsed
        clock.resume()
        var u = t + 3_000_000_000L
        clock.onFrame(u) shouldBe 1 // reanuda donde estaba
        clock.elapsedNanos shouldBe elapsed
        while (clock.onFrame(u) >= 0) u += frame
        clock.elapsedNanos shouldBe s.totalNanos
    }

    "el reloj cuenta cada vez que se detiene, una por pausa aunque se pida dos veces" {
        val clock = PresentationClock(TimingRecorder(1, 10_000_000L))
        clock.pauseCount shouldBe 0
        clock.pause()
        clock.pause()
        clock.pauseCount shouldBe 1
        clock.resume()
        clock.pause()
        clock.pauseCount shouldBe 2
    }
})
