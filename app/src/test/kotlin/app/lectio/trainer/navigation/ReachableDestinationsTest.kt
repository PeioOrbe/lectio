package app.lectio.trainer.navigation

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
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
        val orphans = orphansOf(source)
        withClue("registrados y sin por dónde llegar: $orphans (los admitidos, en UNREACHABLE)") {
            orphans shouldBe UNREACHABLE.keys.toSortedSet()
        }
    }

    /**
     * **La guarda sigue cazando lo que cazaba**, comprobado quitando lo que arregla el defecto en vez de
     * confiando en que la lista de excepciones vacía signifique algo.
     *
     * `Stats` llevaba desde la fase 3 registrado, declarado y sin que nadie navegara a él (G293), y esta
     * guarda lo llevaba como excepción nombrada. La fase 7 le dio entrada («Ver detalle» del resumen,
     * docs/07 §7.4) y la excepción se fue. Si con la excepción fuera la comprobación de arriba pasara por
     * otro motivo —un `navigate` que se le colara, una expresión regular que dejara de casar—, el arreglo
     * se podría deshacer sin que nada fallara: esto lo impide borrando del fuente **todas** las llamadas
     * que llevan a él y exigiendo que el destino vuelva a salir huérfano.
     */
    @Test
    fun laGuardaCazaUnDestinoAlQueNadieNavega() {
        val withoutEntry = Regex("""navigate\s*\(\s*Stats""").replace(navigationSource(), "navigate(Removed")
        withClue("sin ninguna de sus entradas, Stats tiene que volver a salir huérfano: si no, no mira") {
            orphansOf(withoutEntry) shouldContain Stats::class.java.simpleName
        }
    }

    /**
     * **Alcanzable no es usable, y esto es lo que la guarda de arriba no puede ver.**
     *
     * Con solo el «Ver detalle» del resumen (docs/07 §7.4), `Stats` ya contaba como alcanzable: alguien
     * navega a él. Pero ese resumen solo existe justo después de cerrar una sesión y guardar la fatiga, así
     * que para mirar el panel había que **terminar una sesión entera**, y recién instalada la app no había
     * ninguna forma de abrirlo. La entrada de la barra superior del inicio (docs/07 §8, decidida el
     * 26-09-2026) es la que está siempre a un toque, y borrarla dejaría la comprobación de arriba en verde.
     *
     * Por eso se mira **esa** llamada por su nombre: el `onOpenStats` del inicio es el único sitio donde
     * `LectioNavHost` la escribe, y sin él el panel vuelve a costar una sesión.
     */
    @Test
    fun elPanelSeAbreDesdeElInicioYNoSoloAlTerminarUnaSesión() {
        withClue("el inicio se quedó sin su entrada al panel: volvería a costar una sesión entera") {
            HOME_TO_STATS.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * **Lo mismo para la lista de experimentos** (docs/02 §4, fase 8), que recorrió los tres pasos del
     * defecto: declarado desde la fase 0, registrado sobre una pantalla vacía hasta la fase 8, y hasta
     * ahora nombrado en [UNREACHABLE] como excepción admitida.
     *
     * La entrada del inicio es la **única**, así que aquí no hay que distinguirla de otra por lo que pide
     * —como sí hace [HOME_TO_STATS]—: basta con que `onOpenExperiments` lleve a `navigate(Experiments)`.
     * Si algún día hay una segunda entrada, esta comprobación sigue valiendo para la del inicio, que es la
     * que garantiza el «cuando quieras».
     */
    @Test
    fun laListaDeExperimentosSeAbreDesdeElInicioYNoColgandoDeOtraPantalla() {
        withClue("el inicio se quedó sin su entrada a Experimentos: volvería a ser un destino sin puerta") {
            HOME_TO_EXPERIMENTS.containsMatchIn(navigationSource()) shouldBe true
        }
    }

    /**
     * Y que la comprobación de arriba no pasa por casualidad: **sin ninguna llamada a `navigate(Experiments)`
     * el destino vuelve a salir huérfano.**
     *
     * Se prueba por separado de [laGuardaCazaUnDestinoAlQueNadieNavega] porque `Experiments` estrena algo
     * que `Stats` no tiene: dos destinos hermanos cuyo nombre **empieza igual**, `ExperimentSetup` y
     * `ExperimentRun`. Una expresión regular sin frontera de palabra los borraría también, y entonces los
     * tres saldrían huérfanos y el test pasaría por el motivo equivocado. Aquí se exige exactamente uno.
     */
    @Test
    fun laGuardaCazaLaListaDeExperimentosSinSuEntrada() {
        val withoutEntry = Regex("""navigate\s*\(\s*Experiments\b""").replace(navigationSource(), "navigate(Removed")
        withClue("sin su entrada, Experiments tiene que volver a salir huérfano: si no, esto no mira") {
            orphansOf(withoutEntry) shouldBe sortedSetOf(Experiments::class.java.simpleName)
        }
    }

    /**
     * Los destinos registrados a los que no llega nadie: ni un `navigate`, ni un deep link, ni ser el de
     * arranque. Se saca del **fuente** que se le pase, que es lo que permite comprobar la guarda en negativo.
     */
    private fun orphansOf(source: String): Set<String> {
        val linked = NAVIGATE.findAll(source).map { it.groupValues[1] }.toSet()
        val byDeepLink = DEEP_LINK.findAll(source).map { it.groupValues[1] }.toSet()
        val reachable = linked + byDeepLink + Home::class.java.simpleName
        val declared = NavigationClasspath.routeClasses.map { it.simpleName }.toSet()
        return (declared - reachable).toSortedSet()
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
         * La entrada al panel desde la barra superior del inicio: `navigate(Stats())`, **sin argumentos**.
         *
         * Nombrar `onOpenStats` no basta para atarla a esa entrada: `composable<Adjustment>` escribe ese
         * mismo parámetro para su «Ver detalle», así que una regex que solo mirara el nombre seguiría
         * pasando con la entrada del inicio borrada. Lo que las distingue es **lo que piden**: el inicio
         * abre el panel (`Stats()`) y el resumen las sesiones de esa sesión (`Stats(openSessions = true)`).
         */
        val HOME_TO_STATS = Regex("""onOpenStats\s*=\s*\{[^}]*navigate\s*\(\s*Stats\s*\(\s*\)\s*\)""")

        /**
         * La entrada a Experimentos desde el inicio: `navigate(Experiments)`, el destino de primer nivel
         * de docs/02 §4. Es la única entrada, y es la que hace que se pueda abrir **cuando quieras** en
         * vez de colgando de otra pantalla.
         */
        val HOME_TO_EXPERIMENTS = Regex("""onOpenExperiments\s*=\s*\{[^}]*navigate\s*\(\s*Experiments\s*\)""")

        /**
         * Los registrados a los que hoy no llega nadie, con su motivo. **Hoy está vacía**, y no por
         * casualidad: que la guarda seguiría cazando un huérfano lo comprueban
         * [laGuardaCazaUnDestinoAlQueNadieNavega] y [laGuardaCazaLaListaDeExperimentosSinSuEntrada], no
         * esta lista.
         *
         * **Estar en esta lista no es estar bien.** Los dos que estuvieron lo dicen: `Stats` era un
         * defecto abierto desde la fase 3 (G293) —el módulo existía, el destino estaba registrado y la app
         * no tenía por dónde abrirlo— y la fase 7 le dio el «Ver detalle» de docs/07 §7.4; `Experiments`
         * llevaba declarado desde la fase 0 y registrado sobre una pantalla vacía, y la fase 8 le dio su
         * módulo y su entrada en el inicio.
         */
        val UNREACHABLE: Map<String, String> = emptyMap()
    }
}
