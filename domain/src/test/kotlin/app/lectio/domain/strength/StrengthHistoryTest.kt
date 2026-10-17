package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLimits
import app.lectio.core.model.StrengthPreferences
import app.lectio.domain.CountingIds
import app.lectio.domain.MutableClock
import app.lectio.engine.strength.StrengthPanel
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * Lo que queda de una sesión, salvo los clips (contrato de la capa E, §3.2; G767): un test de humo de los dos
 * `Observe…` —el panel y el registro salen del motor y se vuelven a emitir solos—, el peso corporal en el borde y fuera
 * de él, que nunca se acota, y los discos.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StrengthHistoryTest : StringSpec({

    "el panel: las sesiones del periodo con todos los pesos, y now en cada emisión" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(definitiveSession("ayer", startedAt = T0.minus(Duration.ofDays(1))))
            world.liveStore.seedSet(strengthSet("ayer", 0, exercise = StrengthExercise.PULL_UP))
            val panels = mutableListOf<StrengthPanel>()
            val observe = ObserveStrengthPanel(world.history, world.bodyWeights, world.clock, ZoneOffset.UTC)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { observe(weeks = 1).toList(panels) }

            // Unas dominadas sin ningún peso corporal: el día está, y su mejor serie no tiene carga.
            panels.last()[StrengthExercise.PULL_UP].bestByDay.single().best.shouldBeNull()

            // Apuntado hoy, vale para la de ayer: el panel vuelve a salir solo, ya con la carga.
            RecordBodyWeight(world.bodyWeights, world.clock, CountingIds("p"))(72.5)
            panels.last()[StrengthExercise.PULL_UP].bestByDay.single().best?.loadKg shouldBe 72.5

            // Una que empieza después de suscribirse entra: el periodo acaba en el now de cada emisión.
            world.clock.advance(Duration.ofHours(2))
            world.sessions.put(definitiveSession("luego", startedAt = T0.plus(Duration.ofHours(1))))
            world.liveStore.seedSet(strengthSet("luego", 0))
            panels.last().until shouldBe T0.plus(Duration.ofHours(2))
            panels.last()[StrengthExercise.SQUAT].tonnageBySession.map { it.sessionId } shouldContainExactly
                listOf("luego")
        }
    }

    "el registro: el del motor, NotFound sin la sesión, y Unreadable —sin romper nada— si el motor no puede armarlo" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(definitiveSession("d1"))
            world.liveStore.seedSet(strengthSet("d1", 0))
            world.liveStore.seedSet(strengthSet("d1", 1))
            val observe = ObserveSessionLog(world.history, world.bodyWeights)
            observe("no-esta").first() shouldBe SessionLogState.NotFound

            val states = mutableListOf<SessionLogState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { observe("d1").toList(states) }
            val log = states.last().shouldBeInstanceOf<SessionLogState.Ready>().log
            log.groups.single().sets.map { it.set.id } shouldContainExactly listOf("d1-0", "d1-1")
            log.groups.single().sets.first().restAfterMicros shouldBe 100 * SECOND

            // Una tercera que se solapa con la segunda: el motor la rechaza, y el registro lo dice.
            world.liveStore.seedSet(strengthSet("d1", 2).copy(startMicros = 130 * SECOND, endMicros = 150 * SECOND))
            states.last().shouldBeInstanceOf<SessionLogState.Unreadable>()

            // Corregida en su sitio, la emisión siguiente vuelve a ser el registro.
            world.liveStore.patchSet("d1-2") { it.copy(startMicros = 240 * SECOND, endMicros = 260 * SECOND) }
            states.last().shouldBeInstanceOf<SessionLogState.Ready>().log.groups.single().sets.size shouldBe 3
        }
    }

    "el peso corporal se apunta tal cual y con su hora, también en los bordes, y nunca reescribe otro" {
        val weights = FakeBodyWeights()
        val clock = MutableClock(T0)
        val record = RecordBodyWeight(weights, clock, CountingIds("p"))
        record(30.0) shouldBe BodyWeightOutcome.Recorded(BodyWeightRecord("p1", T0, 30.0))
        clock.advance(Duration.ofMinutes(1))
        record(250.0) shouldBe BodyWeightOutcome.Recorded(BodyWeightRecord("p2", T0.plusSeconds(60), 250.0))
        record(72.45)
        weights.weights.map { it.kg } shouldContainExactly listOf(30.0, 250.0, 72.45)
    }

    "fuera de 30–250 kg no se apunta nada ni se acota, y se dice con el rango" {
        val weights = FakeBodyWeights()
        val record = RecordBodyWeight(weights, MutableClock(T0), CountingIds("p"))
        listOf(29.99, 250.01, 0.0, -72.5, Double.NaN, Double.POSITIVE_INFINITY).forEach { kg ->
            withClue("$kg kg") {
                record(kg) shouldBe BodyWeightOutcome.OutOfRange(allowedKg = 30.0..250.0)
            }
        }
        weights.weights.shouldBeEmpty()
        StrengthLimits.BODY_WEIGHT_KG shouldBe 30.0..250.0
    }

    "un disco cambia por su peso y sin tocar los demás; una medida imposible o un peso que no está no escriben nada" {
        val settings = FakeStrengthSettings()
        val update = UpdateDiscs(settings)
        val blue = 0xFF2B4C9B.toInt()
        val changed = DiscSpec(
            weightKg = 20.0,
            count = 2,
            colorName = "Azul oscuro",
            colorArgb = blue,
            diameterMm = 450,
            thicknessMm = 50,
        )
        update(
            20.0,
            DiscChange.ColorName("  Azul oscuro "),
            DiscChange.Color(blue),
            DiscChange.Diameter(450),
            DiscChange.Thickness(50),
        ) shouldBe DiscUpdate.Updated(changed)
        settings.state.value.discs shouldContainExactly
            listOf(changed) + StrengthPreferences.DEFAULT_DISCS.filter { it.weightKg != 20.0 }

        val before = settings.state.value
        update(15.0, DiscChange.ColorName("Amarillo"), DiscChange.Diameter(700)) shouldBe
            DiscUpdate.OutOfRange(DiscChange.Diameter(700), StrengthLimits.DISC_DIAMETER_MM)
        update(15.0, DiscChange.Thickness(2)) shouldBe
            DiscUpdate.OutOfRange(DiscChange.Thickness(2), StrengthLimits.DISC_THICKNESS_MM)
        update(17.5, DiscChange.ColorName("Rojo")) shouldBe DiscUpdate.NoSuchDisc
        settings.state.value shouldBe before

        // Volver a «sin medir» sí se puede: null no es una medida.
        update(20.0, DiscChange.Diameter(null)) shouldBe DiscUpdate.Updated(changed.copy(diameterMm = null))
    }
})
