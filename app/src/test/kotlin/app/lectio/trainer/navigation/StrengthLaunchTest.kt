package app.lectio.trainer.navigation

import android.app.Application
import android.content.Intent
import androidx.core.net.toUri
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **La sección de la fuerza con la actividad ya viva** (fase 12, G704; L6-2 y L6-3), en lo que `MainActivity` decide
 * con un `Intent` que no la crea. La actividad no se arranca aquí —es de Hilt, y `:app` no lo tiene en los tests—: se
 * prueban las tres decisiones que le pasa a la navegación, y que la actividad solo encadena.
 *
 * - **El enlace se reconoce** solo con `ACTION_VIEW` y `lectio://strength`, escrito a mano como en `StrengthEntryTest`.
 * - **El icono encima de su propia tarea se va** (L6-3): solo una instancia que no es la raíz y llega del lanzador.
 * - **Fuerza se abre encima de lo que haya, una sola vez** (L6-2): desde el inicio, a Fuerza; con la sección abierta
 *   —Fuerza arriba, o «Grabando» encima de ella—, nada, que es lo que se ve al traer la tarea al frente. Sin la guarda,
 *   `launchSingleTop` apilaría otra Fuerza encima de «Grabando».
 *
 * **Lo que no cubre**: que Android entregue el enlace por `onNewIntent` con la bandera del acceso, ni que el lanzador
 * apile la segunda actividad; eso es de `ActivityStarter`, y se ve en la tableta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class StrengthLaunchTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun elEnlaceDeLaSeccionSeReconoceYNadaMas() {
        isStrengthLink(Intent(Intent.ACTION_VIEW, STRENGTH_URI.toUri())) shouldBe true
        withClue("otra acción con el mismo enlace no lo es") {
            isStrengthLink(Intent(Intent.ACTION_SEND, STRENGTH_URI.toUri())) shouldBe false
        }
        withClue("ni otro enlace") {
            isStrengthLink(Intent(Intent.ACTION_VIEW, "lectio://otra".toUri())) shouldBe false
        }
        withClue("ni el icono, ni nada") {
            isStrengthLink(launcher()) shouldBe false
            isStrengthLink(null) shouldBe false
        }
    }

    @Test
    fun elIconoEncimaDeSuPropiaTareaSeVa() {
        withClue("el lanzador apila otra actividad sobre la tarea que abrió el enlace: se va (L6-3)") {
            isLauncherDuplicate(launcher(), isTaskRoot = false) shouldBe true
        }
        withClue("la que abre el icono como raíz de su tarea es la de siempre") {
            isLauncherDuplicate(launcher(), isTaskRoot = true) shouldBe false
        }
        withClue("el enlace o lo compartido, aunque no sean la raíz, no son el icono") {
            isLauncherDuplicate(Intent(Intent.ACTION_VIEW, STRENGTH_URI.toUri()), isTaskRoot = false) shouldBe false
            isLauncherDuplicate(Intent(Intent.ACTION_SEND), isTaskRoot = false) shouldBe false
            isLauncherDuplicate(null, isTaskRoot = false) shouldBe false
        }
        withClue("MAIN sin la categoría del lanzador no es el icono") {
            isLauncherDuplicate(Intent(Intent.ACTION_MAIN), isTaskRoot = false) shouldBe false
        }
    }

    @Test
    fun desdeElInicioElEnlaceAbreFuerza() {
        val nav = navigation()

        nav.openStrength()

        withClue("con la tarea viva fuera de la sección, el acceso lleva a Fuerza (L6-2)") {
            nav.currentDestination?.hasRoute<Strength>() shouldBe true
        }
        nav.openStrength()
        withClue("un segundo toque no apila otra") { strengths(nav) shouldBe 1 }
    }

    @Test
    fun conLaSeccionAbiertaElEnlaceNoApilaNada() {
        val nav = navigation()
        nav.navigate(Strength)
        nav.showRecording("grabando")
        val top = nav.currentBackStackEntry?.id

        nav.openStrength()

        withClue("encima de «Grabando» no se apila otra Fuerza, que al reanudarse apilaría otra «Grabando»") {
            nav.currentBackStackEntry?.id shouldBe top
            nav.currentDestination?.hasRoute<StrengthRecording>() shouldBe true
            strengths(nav) shouldBe 1
        }
    }

    /** El grafo de verdad, el que arma `LectioNavHost`, en Lectio dev. */
    private fun navigation(): NavHostController {
        val nav = NavHostController(app)
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.graph = nav.createGraph(startDestination = Home) { lectioGraph(nav, debuggable = true) }
        return nav
    }

    /** Cuántas Fuerza hay en la pila. */
    private fun strengths(nav: NavHostController): Int =
        nav.currentBackStack.value.count { it.destination.hasRoute<Strength>() }

    /** Lo que manda el icono de la app: `ACTION_MAIN` con `CATEGORY_LAUNCHER`. */
    private fun launcher(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

    private companion object {
        /** Escrita a mano, no leída de la constante, como en `StrengthEntryTest`. */
        const val STRENGTH_URI = "lectio://strength"
    }
}
