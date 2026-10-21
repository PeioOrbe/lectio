package app.lectio.feature.strength

import app.lectio.core.model.StrengthDefinitions
import app.lectio.domain.strength.PcHello
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * «El PC» (G807; contrato de la capa B §4.5): se rellena con lo guardado, «Probar conexión» dice las frases de §4.5,
 * «Guardar» solo guarda una dirección `http` de la red local con su token, y editar borra lo que se dijo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PairingViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "se rellena con lo guardado: la dirección con su puerto y el token" {
        val vm = StrengthWorld(pairing = LAN_PAIRING).pairingViewModel()
        vm.uiState.value.address shouldBe "192.168.1.20:11435"
        vm.uiState.value.token shouldBe LAN_PAIRING.token
    }

    "el token sale oculto, y «Mostrar» lo enseña sin borrar lo que dijo la prueba" {
        val vm = StrengthWorld(pairing = LAN_PAIRING).pairingViewModel()
        vm.uiState.value.tokenVisible shouldBe false
        vm.onIntent(PairingIntent.Test)

        vm.onIntent(PairingIntent.ToggleTokenVisible)

        vm.uiState.value.tokenVisible shouldBe true
        vm.uiState.value.result shouldBe PairingResult.RESPONDS
        vm.onIntent(PairingIntent.ToggleTokenVisible)
        vm.uiState.value.tokenVisible shouldBe false
    }

    "probar con el token: el PC responde, y el token vale" {
        val world = StrengthWorld(pairing = null)
        val vm = world.pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("192.168.1.20"))
        vm.onIntent(PairingIntent.ChangeToken("  secreto  "))

        vm.onIntent(PairingIntent.Test)

        vm.uiState.value.result shouldBe PairingResult.RESPONDS
        withClue("sin puerto se prueba el de la fuerza, y el token va sin los espacios del copiar y pegar") {
            world.link.hellos.single().first.port shouldBe StrengthDefinitions.PC_PORT
            world.link.hellos.single().second shouldBe "secreto"
        }
    }

    "probar sin token: es el servicio de Lectio, pero no se dice que responda" {
        val world = StrengthWorld(pairing = null)
        val vm = world.pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("192.168.1.20:11435"))

        vm.onIntent(PairingIntent.Test)

        vm.uiState.value.result shouldBe PairingResult.RESPONDS_WITHOUT_TOKEN
    }

    "un token que el PC no acepta es «Token incorrecto»" {
        val world = StrengthWorld(pairing = null)
        world.link.helloAnswer = PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = false)
        val vm = world.pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("192.168.1.20"))
        vm.onIntent(PairingIntent.ChangeToken("otro"))

        vm.onIntent(PairingIntent.Test)

        vm.uiState.value.result shouldBe PairingResult.WRONG_TOKEN
    }

    "una dirección de fuera de la red local no se prueba ni se guarda, y no se abre nada" {
        val world = StrengthWorld(pairing = null)
        val vm = world.pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("8.8.8.8"))
        vm.onIntent(PairingIntent.ChangeToken("secreto"))

        vm.onIntent(PairingIntent.Test)
        vm.uiState.value.result shouldBe PairingResult.NOT_LOCAL
        vm.onIntent(PairingIntent.Save)
        vm.uiState.value.result shouldBe PairingResult.NOT_LOCAL

        world.link.hellos.shouldBeEmpty()
        world.pairings.pairing.shouldBeNull()
        vm.saved.value shouldBe false
    }

    "guardar sin token no guarda nada, y lo dice" {
        val world = StrengthWorld(pairing = null)
        val vm = world.pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("192.168.1.20"))

        vm.onIntent(PairingIntent.Save)

        vm.uiState.value.result shouldBe PairingResult.MISSING_TOKEN
        world.pairings.pairing.shouldBeNull()
    }

    "guardar bien guarda la dirección con el puerto de la fuerza y vuelve a Fuerza, sin exigir haber probado" {
        val world = StrengthWorld(pairing = null)
        world.link.reachable = false
        val vm = world.pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("192.168.1.20"))
        vm.onIntent(PairingIntent.ChangeToken("secreto"))

        vm.onIntent(PairingIntent.Save)

        val saved = world.pairings.pairing.shouldNotBeNull()
        saved.endpoint.port shouldBe StrengthDefinitions.PC_PORT
        saved.token shouldBe "secreto"
        vm.saved.value shouldBe true
        vm.onSavedHandled()
        vm.saved.value shouldBe false
    }

    "editar borra el resultado: ya no hablaría de lo que hay escrito" {
        val vm = StrengthWorld(pairing = null).pairingViewModel()
        vm.onIntent(PairingIntent.ChangeAddress("no es una dirección"))
        vm.onIntent(PairingIntent.Test)
        vm.uiState.value.result shouldBe PairingResult.INVALID_ADDRESS

        vm.onIntent(PairingIntent.ChangeAddress("192.168.1.20"))

        vm.uiState.value.result.shouldBeNull()
    }
})
