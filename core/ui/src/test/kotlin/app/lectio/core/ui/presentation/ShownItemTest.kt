package app.lectio.core.ui.presentation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.PresentationScheduler
import app.lectio.engine.scheduling.TimingRecorder
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El bucle de fotograma de la presentación (docs/02 §2.3) con el reloj de Compose a mano: lo que
 * [rememberShownItem] hace en cada `withFrameNanos`, con un [PresentationClock] como el de un bloque
 * del lector o un ensayo de los ejercicios. El arnés del lector lo imita llamando al reloj; esto
 * prueba el de verdad.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ShownItemTest {
    @get:Rule
    val compose = createComposeRule()

    private val frameTimes = ArrayList<Long>()
    private var ended = 0
    private lateinit var shown: ShownItem
    private var presenting by mutableStateOf(false)
    private var first by mutableStateOf(0)
    private var clock by mutableStateOf(clockFrom(0))

    @Test
    fun sinPresentarSeVeElPrimerItemYElBucleNoCorre() {
        first = 2
        clock = clockFrom(2)
        show(presentingAtStart = false)
        compose.mainClock.advanceTimeBy(TEN_FRAMES_MS)

        shown.started.value shouldBe true
        shown.index.intValue shouldBe 2
        frameTimes.shouldBeEmpty()
        clock.elapsedNanos shouldBe 0L
    }

    @Test
    fun alEmpezarNadaHastaElPrimerFotogramaYDespuesElIndiceEsElQueRegistraElReloj() {
        show(presentingAtStart = true)
        shown.started.value shouldBe false
        frameTimes.shouldBeEmpty()

        compose.mainClock.advanceTimeByFrame()
        shown.started.value shouldBe true
        frameTimes shouldHaveSize 1
        clock.elapsedNanos shouldBe 0L // el primer fotograma fija el origen del reloj
        shown.index.intValue shouldBe 0

        val seen = mutableListOf(0)
        untilEnded {
            if (clock.shownItem >= 0) shown.index.intValue shouldBe clock.shownItem
            if (seen.last() != shown.index.intValue) seen += shown.index.intValue
        }
        seen shouldBe (0 until ITEMS).toList()
        // cada fotograma llega a onFrame con su marca, uno tras otro
        frameTimes.zipWithNext { a, b -> b - a }.distinct() shouldContainExactly listOf(FRAME_NANOS)
    }

    @Test
    fun alTerminarAvisaUnaVezYElBuclePara() {
        show(presentingAtStart = true)
        untilEnded {}
        val frames = frameTimes.size
        compose.mainClock.advanceTimeBy(TEN_FRAMES_MS)

        ended shouldBe 1
        frameTimes shouldHaveSize frames
        // el -1 del final no se escribe: se queda a la vista el último ítem
        shown.index.intValue shouldBe ITEMS - 1
    }

    @Test
    fun pararDetieneElBucleYAlVolverAPresentarNadaHastaElPrimerFotograma() {
        show(presentingAtStart = true)
        repeat(FEW_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        val index = shown.index.intValue

        clock.pause()
        change { presenting = false }
        compose.mainClock.advanceTimeByFrame() // la recomposición que corta el bucle
        val frames = frameTimes.size
        compose.mainClock.advanceTimeBy(TEN_FRAMES_MS)
        frameTimes shouldHaveSize frames
        shown.started.value shouldBe true // en pausa se ve lo que haya
        shown.index.intValue shouldBe index

        val paused = shown.started
        clock.resume()
        change { presenting = true }
        var waited = false
        repeat(FEW_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            // ya recompuesto para presentar, no se dibuja nada hasta que el bucle da su primer fotograma
            if (shown.started !== paused) {
                shown.started.value shouldBe (frameTimes.size > frames)
                if (!shown.started.value) waited = true
            }
        }
        waited shouldBe true
        shown.started.value shouldBe true
    }

    @Test
    fun unRelojNuevoEmpiezaEnSuPrimerItemYElAnteriorDejaDeMoverse() {
        show(presentingAtStart = true)
        repeat(FEW_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        val previous = clock

        change {
            first = 2
            clock = clockFrom(2)
        }
        compose.mainClock.advanceTimeByFrame()
        val elapsed = previous.elapsedNanos
        shown.index.intValue shouldBe 2
        repeat(FEW_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            shown.index.intValue shouldBe clock.shownItem
        }
        previous.elapsedNanos shouldBe elapsed
        clock.elapsedNanos shouldBeGreaterThan 0L
    }

    private fun show(presentingAtStart: Boolean) {
        presenting = presentingAtStart
        compose.mainClock.autoAdvance = false
        compose.setContent {
            shown = rememberShownItem(clock, first, presenting, onFrame = { frameTimes += it }, onEnded = { ended++ })
        }
    }

    /**
     * Un cambio de estado que la composición ve en el próximo fotograma. Con el reloj a mano y sin
     * nada que espere un fotograma, el aviso del cambio no llega solo a la recomposición.
     */
    private fun change(write: () -> Unit) {
        write()
        Snapshot.sendApplyNotifications()
    }

    /** Fotograma a fotograma hasta que el bucle avisa del final, con [each] tras cada uno. */
    private fun untilEnded(each: () -> Unit) {
        var frames = 0
        while (ended == 0) {
            check(frames++ < MAX_FRAMES) { "el bloque no terminó en $MAX_FRAMES fotogramas" }
            compose.mainClock.advanceTimeByFrame()
            each()
        }
    }

    /** Un reloj con su primer tramo, desde el ítem [firstItem], como lo deja un bloque recién abierto. */
    private fun clockFrom(firstItem: Int): PresentationClock =
        PresentationClock(TimingRecorder(ITEMS, FRAME_NANOS)).apply {
            startTramo(PresentationScheduler(LongArray(ITEMS) { ITEM_NANOS }, FRAME_NANOS, firstItem))
        }

    private companion object {
        const val ITEMS = 5

        /** El fotograma del reloj de pruebas de Compose, 16 ms: el reloj del bloque va con el mismo. */
        const val FRAME_NANOS = 16_000_000L
        const val ITEM_NANOS = 100_000_000L
        const val TEN_FRAMES_MS = 160L
        const val FEW_FRAMES = 4
        const val MAX_FRAMES = 500
    }
}
