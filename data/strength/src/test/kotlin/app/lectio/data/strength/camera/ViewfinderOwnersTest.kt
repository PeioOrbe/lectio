package app.lectio.data.strength.camera

import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * El encuadre con dueños, sin CameraX (capa E, G769): con dos pantallas que lo abren —Fuerza y la de los discos—, el
 * `close` tardío de una no le quita el encuadre a la otra, lo pinta la última que lo pidió, y su petición de superficie
 * le llega solo a ella. Que CameraX mande una petición nueva al pasar de una a otra es pegamento: se prueba en la
 * tableta.
 */
class ViewfinderOwnersTest {
    private val strength = Any()
    private val discs = Any()

    @Test
    fun elCloseTardioDeUnaPantallaNoLeQuitaElEncuadreALaOtra() {
        val owners = ViewfinderOwners()

        owners.open(strength)
        owners.open(discs)
        owners.close(strength)

        withClue("Fuerza se pausó después de que los discos lo pidieran: el encuadre sigue, y lo pintan los discos") {
            owners.wanted shouldBe true
            (owners.current === discs) shouldBe true
        }
        owners.close(discs)
        owners.wanted shouldBe false
        owners.current.shouldBeNull()
        withClue("abrir dos veces es abrir una: un cierre lo deja sin dueño") {
            owners.open(discs)
            owners.open(discs)
            owners.close(discs)
            owners.wanted shouldBe false
        }
        withClue("cerrar en nombre de quien no lo abrió no quita a nadie") {
            owners.open(discs)
            owners.close(strength)
            owners.wanted shouldBe true
        }
        withClue("por su identidad: dos pantallas iguales son dos dueños") {
            owners.clear()
            owners.open(Screen("discos"))
            owners.close(Screen("discos"))
            owners.wanted shouldBe true
        }
        withClue("salir de la sección los quita a todos") {
            owners.clear()
            owners.wanted shouldBe false
        }
    }

    @Test
    fun loPintaLaUltimaPantallaQueLoPidioYAlSoltarloLaAnterior() {
        val owners = ViewfinderOwners()

        owners.open(strength)
        (owners.current === strength) shouldBe true
        owners.open(discs)
        withClue("los discos encima: lo pintan ellos") { (owners.current === discs) shouldBe true }
        owners.close(discs)
        withClue("al salir de los discos, Fuerza, que no lo había soltado") {
            (owners.current === strength) shouldBe true
        }
        owners.open(discs)
        owners.open(strength)
        withClue("volver a pedirlo lo hace el último") { (owners.current === strength) shouldBe true }
    }

    @Test
    fun laPeticionDelEncuadreLeLlegaSoloALaPantallaQueLoPinta() {
        val requests = ViewfinderRequests<Request>()
        val forStrength = requests.flowFor(strength)
        val forDiscs = requests.flowFor(discs)
        val first = Request(1)
        val second = Request(2)

        requests.show(strength, first)
        forStrength.value shouldBe first
        forDiscs.value.shouldBeNull()

        requests.show(discs, second)
        withClue("pasa a los discos, y Fuerza ya no tiene nada que pintar") {
            forDiscs.value shouldBe second
            forStrength.value.shouldBeNull()
            requests.shown shouldBe second
        }
        withClue("una pantalla que pregunta después ve lo que hay para ella") {
            requests.flowFor(discs).value shouldBe second
            requests.flowFor(Any()).value.shouldBeNull()
        }
        withClue("cancelar una petición que ya se sustituyó no cambia nada, ni otra igual que no es la misma") {
            requests.forget(first)
            requests.forget(Request(2))
            forDiscs.value shouldBe second
        }
        withClue("cancelar la que se pinta la quita") {
            requests.forget(second)
            forDiscs.value.shouldBeNull()
            requests.shown.shouldBeNull()
        }
        requests.show(strength, Request(3))
        withClue("sin encuadre, nadie pinta nada") {
            requests.clear()
            forStrength.value.shouldBeNull()
            forDiscs.value.shouldBeNull()
        }
    }
}

private data class Screen(val name: String)

/** Una petición de superficie de mentira: dos iguales no son la misma. */
private data class Request(val number: Int)
