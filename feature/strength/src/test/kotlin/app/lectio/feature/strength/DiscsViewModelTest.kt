package app.lectio.feature.strength

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * Los discos y el peso corporal (capa E, G768) con los casos de uso de verdad ([StrengthWorld]), en lo que una captura
 * no ve: un peso fuera de rango **no se apunta** y se dice, y uno dentro sí; «Fotografiar» abre el encuadre de esta
 * pantalla solo mientras está abierto y en primer plano; sin imagen no se guarda ningún color, y con ella se guarda el
 * del disco y se cierra el encuadre.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscsViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "un peso fuera de rango no se apunta y se dice; uno dentro se apunta y deja el campo vacío" {
        val world = StrengthWorld()
        val vm = world.discsViewModel()

        vm.onIntent(DiscsIntent.WeightInput("300"))
        vm.onIntent(DiscsIntent.RecordWeight)
        vm.uiState.awaitValue { it.weightProblem != null }.weightProblem.shouldBeInstanceOf<WeightProblem.OutOfRange>()
        withClue("un peso es una medida: fuera de rango no se acota, no se apunta") {
            world.bodyWeights.entries.shouldBeEmpty()
        }

        vm.onIntent(DiscsIntent.WeightInput("72,5"))
        vm.onIntent(DiscsIntent.RecordWeight)
        val state = vm.uiState.awaitValue { it.bodyWeight is BodyWeightView.Current }
        world.bodyWeights.entries.single().kg shouldBe 72.5
        state.weightInput shouldBe ""
        state.weightProblem.shouldBeNull()
    }

    "sin imagen no se guarda ningún color; con ella se guarda el del disco y el encuadre se suelta" {
        val world = StrengthWorld()
        val vm = world.discsViewModel()
        vm.onCameraAccess(CameraAccess.GRANTED)
        vm.onResume()
        withClue("sin «Fotografiar» abierto, la pantalla no quiere el encuadre") { world.viewfinder.opens shouldBe 0 }

        vm.onIntent(DiscsIntent.TakePhoto(10.0))
        world.viewfinder.wishes.last() shouldBe true
        vm.onIntent(DiscsIntent.ReadColor)
        vm.uiState.awaitValue { it.photo?.problem != null }.photo?.problem shouldBe PhotoProblem.NO_IMAGE
        world.settings.preferences.first().discs.first { it.weightKg == 10.0 }.colorArgb.shouldBeNull()

        world.colorSampler.color = GREEN
        vm.onIntent(DiscsIntent.ReadColor)
        vm.uiState.awaitValue { it.photo == null }
        world.settings.preferences.first().discs.first { it.weightKg == 10.0 }.colorArgb shouldBe GREEN
        withClue("guardado el color, «Fotografiar» se cierra y con él el encuadre de esta pantalla") {
            world.viewfinder.wishes.last() shouldBe false
        }
    }
})

private val GREEN = 0xFF2E8B57.toInt()
