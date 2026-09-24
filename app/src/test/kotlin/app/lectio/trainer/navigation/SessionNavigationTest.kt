package app.lectio.trainer.navigation

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SessionOrigin
import app.lectio.qgen.api.Purpose
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La pila de una sesión con plan (docs/02 §4, docs/fase-6-diseno.md §4), sobre un `NavHost` de verdad con las
 * rutas tipadas de la app y pantallas vacías: lo que hace cada función de SessionNavigation.kt, que es lo que
 * LectioNavHost conecta a cada pantalla. Sin Hilt ni la aplicación de verdad (`application = Application`).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class SessionNavigationTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController

    @Before
    fun setUp() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Home) {
                composable<Home> {}
                composable<Train> {}
                composable<TrainingSession> {}
                composable<Reader> {}
                composable<Conventional> {}
                composable<Comprehension> {}
                composable<DrillRun> {}
                composable<Warmup> {}
                composable<Fatigue> {}
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun unPasoHechoVuelveAUnAnfitriónNuevoYAtrásNuncaLlevaAUnPasoHecho() {
        go { navigate(Train) }
        go { showSessionHost(SESSION) }
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
        val first = nav.currentBackStackEntry?.id

        // el ejercicio del paso 2, hecho
        go { navigate(DrillRun("VISUAL_FIELD", sessionId = SESSION, stepIndex = 2)) }
        go { showSessionHost(SESSION) }
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
        withClue("el anfitrión es otro: el de debajo salió con el paso, y el nuevo pregunta a la base") {
            nav.currentBackStackEntry?.id shouldNotBe first
        }

        // las preguntas del paso 4, hechas: tampoco quedan debajo
        go { navigate(Comprehension(SESSION, stepIndex = 4)) }
        go { showSessionHost(SESSION) }
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
    }

    @Test
    fun salirDeUnPasoSinTerminarloVuelveAlAnfitriónDeDebajo() {
        go { navigate(Train) }
        go { showSessionHost(SESSION) }
        val host = nav.currentBackStackEntry?.id

        // una lectura del paso 3: atrás, «Volver» en un error o salir, confirmado, que la cierra
        go { navigate(Reader("t1", "k2", sessionId = SESSION, stepIndex = 3)) }
        go { leaveStep() }
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
        withClue("es el mismo anfitrión: él decide si sigue con el paso o, si la sesión se cerró, va al inicio") {
            nav.currentBackStackEntry?.id shouldBe host
        }

        go { navigate(Conventional("t1", "k2", sessionId = SESSION, stepIndex = 3)) }
        go { leaveStep() }
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
    }

    @Test
    fun retomarDosVecesNoDejaDosAnfitriones() {
        // un doble toque en «Retomar» durante la transición: dos llamadas seguidas
        go {
            showSessionHost(SESSION)
            showSessionHost(SESSION)
        }
        stack() shouldBe listOf("Home", "TrainingSession")

        go { navigate(Warmup(SESSION, stepIndex = 0, minutes = 2)) }
        go { showSessionHost(SESSION) }
        stack() shouldBe listOf("Home", "TrainingSession")
    }

    @Test
    fun sinPasosPendientesLaFatigaSustituyeAlAnfitrión() {
        go { navigate(Train) }
        go { showSessionHost(SESSION) }
        go { hostToFatigue(SESSION) }
        stack() shouldBe listOf("Home", "Train", "Fatigue")
    }

    @Test
    fun elCuestionarioDeUnaLecturaRecibeElPurposeDeSuOrigen() {
        go { navigate(Conventional("t1", "k0", origin = SessionOrigin.BASELINE.name)) }
        go { conventionalToQuestions(SESSION, SessionOrigin.BASELINE) }

        stack() shouldBe listOf("Home", "Comprehension")
        withClue("la línea base solo admite corpus curado sin usar (docs/06 §1): el purpose viaja con ella") {
            nav.currentBackStackEntry?.toRoute<Comprehension>() shouldBe
                Comprehension(SESSION, purpose = Purpose.BASELINE.name)
        }
    }

    @Test
    fun unaLecturaLibreSigueMidiendoParaEntrenar() {
        go { navigate(Conventional("t1", "k0")) }
        go { conventionalToQuestions(SESSION, SessionOrigin.FREE) }

        nav.currentBackStackEntry?.toRoute<Comprehension>()?.purpose shouldBe Purpose.TRAINING.name
    }

    @Test
    fun salirDeLaSesiónVaAlInicio() {
        go { navigate(Train) }
        go { showSessionHost(SESSION) }
        go { leaveToHome() }
        stack() shouldBe listOf("Home")
    }

    /** Mueve la pila en el hilo de la interfaz, como la mueve una pantalla, y espera a que se asiente. */
    private fun go(action: NavHostController.() -> Unit) {
        compose.runOnIdle { nav.action() }
        compose.waitForIdle()
    }

    /** La pila de destinos, por el nombre de su ruta: `TrainingSession`, no su patrón con argumentos. */
    private fun stack(): List<String> = nav.currentBackStack.value
        .filter { it.destination !is NavGraph }
        .map { entry ->
            checkNotNull(entry.destination.route).substringBefore('/').substringBefore('?').substringAfterLast('.')
        }

    private companion object {
        const val SESSION = "s1"
    }
}
