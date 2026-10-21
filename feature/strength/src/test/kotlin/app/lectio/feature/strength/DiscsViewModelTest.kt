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
 * Los discos y el peso corporal (capa E, G768, y capa C2a) con los casos de uso de verdad ([StrengthWorld]), en lo que
 * una captura no ve: un peso fuera de rango **no se apunta** y se dice, y uno dentro sí; y «El mismo en todos» escribe
 * el diámetro en todos los discos, o en ninguno si se sale del rango.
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

    "«El mismo en todos» escribe el diámetro en cada disco; fuera de rango, en ninguno" {
        val world = StrengthWorld()
        val vm = world.discsViewModel()
        vm.uiState.awaitValue { it.discs.isNotEmpty() }

        vm.onIntent(DiscsIntent.Edit(10.0))
        vm.onIntent(DiscsIntent.EditDiameter("450"))
        vm.onIntent(DiscsIntent.SameDiameterForAll)
        vm.uiState.awaitValue { it.editing?.problem != null }.editing?.problem
            .shouldBeInstanceOf<EditProblem.DiameterOutOfRange>()
        withClue("el rango es el mismo para todos: el primero se rechaza y no se escribe ninguno") {
            world.settings.preferences.first().discs.mapTo(HashSet()) { it.diameterMm } shouldBe setOf(null)
        }

        vm.onIntent(DiscsIntent.EditDiameter("45"))
        vm.onIntent(DiscsIntent.SameDiameterForAll)
        vm.uiState.awaitValue { state -> state.discs.all { it.diameterMm == 450 } }
        withClue("el editor sigue abierto: el grosor de su disco sigue por guardar") {
            vm.uiState.value.editing?.weightKg shouldBe 10.0
        }
    }
})
