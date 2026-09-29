package app.lectio.trainer.navigation

import android.app.Application
import androidx.core.net.toUri
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El grafo de la navegación tal como lo arma [lectioGraph], sin pintar ninguna pantalla: **están todos los
 * destinos de Destinations.kt**, el de arranque es el inicio y la calibración sigue abriéndose por su deep
 * link. Qué pantalla pinta cada uno lo comprueba `NavHostWiringTest`; cómo se mueve la pila, `SessionNavigationTest`.
 *
 * Un destino declarado y sin registrar no se nota hasta que alguien navega a él, y entonces la app se cae:
 * la lista de destinos y la de registros se comparan aquí, las dos sacadas de lo que hay y no de una copia.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class LectioNavGraphTest {
    private lateinit var nav: NavHostController
    private lateinit var graph: NavGraph

    @Before
    fun setUp() {
        nav = NavHostController(ApplicationProvider.getApplicationContext())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        graph = nav.createGraph(startDestination = Home) { lectioGraph(nav) }
        nav.graph = graph
    }

    @Test
    fun todaRutaDeDestinationsTieneSuDestinoRegistradoYNoHayNingunoDeMás() {
        val registered = graph.map { routeName(it.route) }.toSortedSet()
        val declared = NavigationClasspath.routeClasses.map { NavigationClasspath.serialName(it) }.toSortedSet()
        withClue("navegar a un destino declarado y sin registrar tira la app") {
            registered shouldBe declared
        }
    }

    @Test
    fun cadaDestinoSeRegistraUnaSolaVez() {
        val names = graph.map { routeName(it.route) }
        names.distinct().size shouldBe names.size
    }

    @Test
    fun elDestinoDeArranqueEsElInicio() {
        routeName(nav.currentBackStackEntry?.destination?.route) shouldBe
            NavigationClasspath.serialName(Home::class.java)
    }

    /**
     * El aviso de una sonda de retención diferida abre su pantalla (docs/06 §7). La URI se escribe **entera
     * y a mano**, con su identificador dentro, porque es la que pone el `PendingIntent` de
     * `AndroidProbeNotifier` (`:data:sessions`) y la que registra el `<intent-filter>` del manifiesto:
     * ninguno de los tres puede leer la constante de otro. Si la forma de la ruta cambiara —el `probeId` de
     * segmento a parámetro—, el aviso dejaría de abrir nada y esto es lo único que lo notaría.
     */
    @Test
    fun elAvisoDeUnaSondaAbreSuPantallaConSuIdentificador() {
        nav.navigate("lectio://retention-probe/probe-42".toUri())
        val entry = checkNotNull(nav.currentBackStackEntry)
        routeName(entry.destination.route) shouldBe NavigationClasspath.serialName(RetentionProbe::class.java)
        withClue("sin el probeId la pantalla no sabe qué sonda responder") {
            entry.arguments?.getString("probeId") shouldBe "probe-42"
        }
    }

    /**
     * **Los dos destinos de un experimento llevan su identificador, y con la clave que lee su ViewModel.**
     *
     * `SetupViewModel` pide `savedState["templateId"]` y `RunViewModel`, `savedState["runId"]`: el
     * `SavedStateHandle` se indexa por texto, así que renombrar la propiedad de la ruta **compila** y deja
     * la pantalla sin saber qué plantilla abrir o qué experimento leer —un `checkNotNull` en el momento de
     * crearla—. No lo ve el compilador, no lo ve el test del módulo, que le pasa el `SavedStateHandle` que
     * él mismo escribe, y aquí sí, porque la clave la pone la navegación de verdad.
     *
     * El `templateId` viaja por el **nombre** de su `ExperimentId`, que no es `@Serializable`.
     */
    @Test
    fun elPreregistroYElInformeLlevanSuIdentificadorConLaClaveQueLeenSusModelos() {
        nav.navigate(ExperimentSetup(templateId = "B_RSVP_VS_CONVENTIONAL"))
        val setup = checkNotNull(nav.currentBackStackEntry)
        routeName(setup.destination.route) shouldBe NavigationClasspath.serialName(ExperimentSetup::class.java)
        withClue("SetupViewModel lee savedState[\"templateId\"]") {
            setup.arguments?.getString("templateId") shouldBe "B_RSVP_VS_CONVENTIONAL"
        }

        nav.navigate(ExperimentRun(runId = "run-7"))
        val run = checkNotNull(nav.currentBackStackEntry)
        routeName(run.destination.route) shouldBe NavigationClasspath.serialName(ExperimentRun::class.java)
        withClue("RunViewModel lee savedState[\"runId\"]") {
            run.arguments?.getString("runId") shouldBe "run-7"
        }
    }

    @Test
    fun laCalibraciónSigueAbriéndosePorSuDeepLink() {
        // `adb shell am start -a android.intent.action.VIEW -d lectio://calibration` (docs/08 §7)
        nav.navigate("lectio://calibration".toUri())
        routeName(nav.currentBackStackEntry?.destination?.route) shouldBe
            NavigationClasspath.serialName(Calibration::class.java)
    }

    /** El nombre del destino sin sus argumentos: `…navigation.Reader`, no su patrón con `{textId}`. */
    private fun routeName(route: String?): String = checkNotNull(route).substringBefore('/').substringBefore('?')
}
