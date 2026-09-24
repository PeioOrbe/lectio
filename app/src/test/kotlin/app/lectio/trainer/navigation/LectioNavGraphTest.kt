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
