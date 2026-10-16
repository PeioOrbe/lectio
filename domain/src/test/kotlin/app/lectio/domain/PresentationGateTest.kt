package app.lectio.domain

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * La puerta de la presentación (fase 9): cuenta las pantallas que presentan, avisa cuando sale la
 * última y deja esperar a que no presente nadie. Es lo que la cola del modelo mira antes de cada
 * petición (docs/08 §8, criterio 3).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PresentationGateTest : StringSpec({
    /** Lo que emite [PresentationGate.released] desde ahora, recogido sin esperar a nadie. */
    fun TestScope.releasesOf(gate: PresentationGate): List<Unit> {
        val releases = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gate.released.toList(releases) }
        return releases
    }

    /** Los valores de [PresentationGate.presenting] desde ahora, el de la suscripción incluido. */
    fun TestScope.presentingOf(gate: PresentationGate): List<Boolean> {
        val values = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gate.presenting.toList(values) }
        return values
    }

    "cuenta y no alterna: con dos dentro, uno que sale no la libera; el segundo sí, y se avisa una vez" {
        runTest {
            val gate = PresentationGate()
            val releases = releasesOf(gate)
            gate.enter()
            gate.enter()
            gate.exit()
            runCurrent()
            gate.isPresenting.shouldBeTrue()
            gate.presenting.value.shouldBeTrue()
            gate.holders.value shouldBe 1
            releases.shouldBeEmpty()

            gate.exit()
            runCurrent()
            gate.isPresenting.shouldBeFalse()
            gate.holders.value shouldBe 0
            releases shouldHaveSize 1
        }
    }

    "un exit de más no baja de cero ni avisa de nada" {
        runTest {
            val gate = PresentationGate()
            val releases = releasesOf(gate)
            gate.exit()
            runCurrent()
            gate.holders.value shouldBe 0
            gate.isPresenting.shouldBeFalse()
            releases.shouldBeEmpty()

            // y tras liberarla, otro exit tampoco
            gate.enter()
            gate.exit()
            gate.exit()
            runCurrent()
            gate.holders.value shouldBe 0
            releases shouldHaveSize 1
            // la cuenta sigue bien: un enter vuelve a ocuparla
            gate.enter()
            gate.isPresenting.shouldBeTrue()
        }
    }

    "presenting solo cambia al pasar por cero, no con cada pantalla que entra o sale" {
        runTest {
            val gate = PresentationGate()
            val values = presentingOf(gate)
            gate.enter()
            runCurrent()
            gate.enter()
            runCurrent()
            gate.exit()
            runCurrent()
            gate.exit()
            runCurrent()
            values shouldContainExactly listOf(false, true, false)
        }
    }

    "cada vez que sale la última se avisa otra vez" {
        runTest {
            val gate = PresentationGate()
            val releases = releasesOf(gate)
            repeat(3) {
                gate.enter()
                runCurrent()
                gate.exit()
                runCurrent()
            }
            releases shouldHaveSize 3
        }
    }

    "suscribirse con la puerta libre no avisa: el estado de ahora lo da presenting" {
        runTest {
            val gate = PresentationGate()
            val releases = releasesOf(gate)
            runCurrent()
            releases.shouldBeEmpty()
        }
    }

    "un colector que empieza mientras se presenta recibe el aviso al salir" {
        runTest {
            val gate = PresentationGate()
            gate.enter()
            val releases = releasesOf(gate)
            runCurrent()
            releases.shouldBeEmpty()
            gate.exit()
            runCurrent()
            releases shouldHaveSize 1
        }
    }

    "awaitIdle espera mientras alguien presenta y vuelve al salir el último" {
        runTest {
            val gate = PresentationGate()
            gate.enter()
            gate.enter()
            val waiting = launch { gate.awaitIdle() }
            runCurrent()
            waiting.isCompleted.shouldBeFalse()

            gate.exit()
            runCurrent()
            waiting.isCompleted.shouldBeFalse() // queda una dentro

            gate.exit()
            runCurrent()
            waiting.isCompleted.shouldBeTrue()
        }
    }

    "awaitIdle vuelve al momento con la puerta libre" {
        runTest {
            val gate = PresentationGate()
            val waiting = launch { gate.awaitIdle() }
            runCurrent()
            waiting.isCompleted.shouldBeTrue()
        }
    }

    "enter y exit desde varios hilos a la vez dejan la cuenta en cero y los dos estados de acuerdo" {
        val gate = PresentationGate()
        // cada hilo entra antes de salir, así que la cuenta nunca llega a un exit de más: sin el
        // cerrojo, un recuento perdido la dejaría por encima de cero, o presenting a true con cero
        val threads = List(THREADS) {
            Thread {
                repeat(ROUNDS) {
                    gate.enter()
                    gate.exit()
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        gate.holders.value shouldBe 0
        gate.presenting.value.shouldBeFalse()
    }

    "cada puerta cuenta lo suyo, y la del proceso es siempre la misma" {
        PresentationGate.process shouldBeSameInstanceAs PresentationGate.process
        val before = PresentationGate.process.holders.value
        val own = PresentationGate()
        own.enter()
        own.isPresenting.shouldBeTrue()
        PresentationGate.process.holders.value shouldBe before
        own.exit()
    }
})

/** Hilos y vueltas de enter/exit de cada uno en la prueba de concurrencia. */
private const val THREADS = 8
private const val ROUNDS = 2_000
