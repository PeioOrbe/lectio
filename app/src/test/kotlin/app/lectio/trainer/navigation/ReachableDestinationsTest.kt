package app.lectio.trainer.navigation

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cada destino registrado tiene **por dónde llegar**: alguien navega a él, es el de arranque o se abre
 * por su deep link.
 *
 * `LectioNavGraphTest` compara lo declarado con lo registrado, y las dos listas pueden cuadrar mientras
 * la pantalla es **inalcanzable**: basta con que nadie la enlace. Eso no lo ve el test de la pantalla
 * —el módulo se prueba solo— ni ninguna captura, y es la forma del defecto que la fase 6 encontró en el
 * emulador y no en 263 suites en verde (docs/09 §13).
 *
 * Se mira el **código fuente** de `:app`, al revés que [NavigationClasspath]: en el `.class`,
 * `navigate(Stats)` y `composable<Stats>` dejan el mismo nombre en el pozo de constantes, así que lo
 * compilado no distingue registrar de enlazar, que es justo la diferencia que esto busca.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ReachableDestinationsTest {

    @Test
    fun todoDestinoRegistradoTienePorDóndeLlegar() {
        val source = navigationSource()
        withClue("no se leyó ningún fuente de :app: el test estaría pasando en vacío") {
            source.isBlank() shouldBe false
        }
        val linked = NAVIGATE.findAll(source).map { it.groupValues[1] }.toSet()
        val byDeepLink = DEEP_LINK.findAll(source).map { it.groupValues[1] }.toSet()
        val reachable = linked + byDeepLink + Home::class.java.simpleName
        val declared = NavigationClasspath.routeClasses.map { it.simpleName }.toSet()
        val orphans = (declared - reachable).toSortedSet()
        withClue("registrados y sin por dónde llegar: $orphans (los admitidos, en UNREACHABLE)") {
            orphans shouldBe UNREACHABLE.keys.toSortedSet()
        }
    }

    @Test
    fun cadaExcepciónLlevaSuMotivo() {
        UNREACHABLE.filterValues { it.isBlank() }.keys.shouldBeEmpty()
    }

    @Test
    fun ningunaExcepciónSobra() {
        val declared = NavigationClasspath.routeClasses.map { it.simpleName }.toSet()
        withClue("UNREACHABLE nombra destinos que ya no existen: se quedarían tapando un hueco") {
            (UNREACHABLE.keys - declared).shouldBeEmpty()
        }
    }

    /** Todo el Kotlin de `:app`, concatenado: las llamadas a `navigate` viven solo aquí. */
    private fun navigationSource(): String {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        return File(dir, "app/src/main/kotlin").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
    }

    private companion object {
        /** `navigate(Reader(…))`, `navigate(Stats)`; también recoge variables, que no son destinos. */
        val NAVIGATE = Regex("""navigate\s*[(<]\s*(\w+)""")

        /** `composable<Calibration>(deepLinks = …)`: se llega desde fuera de la app (docs/08 §7). */
        val DEEP_LINK = Regex("""composable<(\w+)>\s*\(\s*deepLinks""")

        /**
         * Los registrados a los que hoy no llega nadie, con su motivo.
         *
         * **Estar en esta lista no es estar bien.** `Experiments` sí lo está: hoy registra un
         * `PendingScreen` y su entrada llega con la fase 8. `Stats` no: es un defecto abierto, y está
         * aquí para que quede escrito y para que la guarda pueda existir, no porque se admita.
         */
        val UNREACHABLE: Map<String, String> = mapOf(
            "Experiments" to "de la fase 8: hoy es un PendingScreen y su entrada llega con ella",
            "Stats" to "DEFECTO: :feature:stats existe desde la fase 3 y la app no tiene por dónde abrirlo",
        )
    }
}
