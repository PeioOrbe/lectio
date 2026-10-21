package app.lectio.trainer.navigation

import android.app.Application
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SessionOrigin
import app.lectio.qgen.api.Purpose
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La pila de una sesión con plan (docs/02 §4, docs/02 §4), sobre **el grafo de verdad** de
 * [lectioGraph] con sus rutas tipadas: lo que hace cada función de SessionNavigation.kt, que es lo que
 * LectioNavHost conecta a cada pantalla. No se pinta ninguna pantalla —el contenido de un destino es una
 * lambda que solo corre al enseñarlo—, así que no hace falta Hilt; y al ser el grafo de verdad, un destino
 * que no estuviera registrado tiraría estos tests y no solo la app.
 *
 * La promesa que vigila: atrás nunca lleva a un paso ya hecho, nunca hay dos anfitriones de la misma sesión
 * y la fatiga no deja un anfitrión debajo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class SessionNavigationTest {
    private lateinit var nav: NavHostController

    @Before
    fun setUp() {
        nav = NavHostController(ApplicationProvider.getApplicationContext())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.graph = nav.createGraph(startDestination = Home) { lectioGraph(nav) }
    }

    @Test
    fun unPasoHechoVuelveAUnAnfitriónNuevoYAtrásNuncaLlevaAUnPasoHecho() {
        nav.navigate(Train)
        nav.showSessionHost(SESSION)
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
        val first = nav.currentBackStackEntry?.id

        // el ejercicio del paso 2, hecho
        nav.navigate(DrillRun("VISUAL_FIELD", sessionId = SESSION, stepIndex = 2))
        nav.showSessionHost(SESSION)
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
        withClue("el anfitrión es otro: el de debajo salió con el paso, y el nuevo pregunta a la base") {
            nav.currentBackStackEntry?.id shouldNotBe first
        }

        // las preguntas del paso 4, hechas: tampoco quedan debajo
        nav.navigate(Comprehension(SESSION, stepIndex = 4))
        nav.showSessionHost(SESSION)
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
    }

    @Test
    fun salirDeUnPasoSinTerminarloVuelveAlAnfitriónDeDebajo() {
        nav.navigate(Train)
        nav.showSessionHost(SESSION)
        val host = nav.currentBackStackEntry?.id

        // una lectura del paso 3: atrás, «Volver» en un error o salir, confirmado, que la cierra
        nav.navigate(Reader("t1", "k2", sessionId = SESSION, stepIndex = 3))
        nav.leaveStep<Reader>()
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
        withClue("es el mismo anfitrión: él decide si sigue con el paso o, si la sesión se cerró, va al inicio") {
            nav.currentBackStackEntry?.id shouldBe host
        }

        nav.navigate(Conventional("t1", "k2", sessionId = SESSION, stepIndex = 3))
        nav.leaveStep<Conventional>()
        stack() shouldBe listOf("Home", "Train", "TrainingSession")
    }

    @Test
    fun retomarDosVecesNoDejaDosAnfitriones() {
        // un doble toque en «Retomar» durante la transición: dos llamadas seguidas
        nav.showSessionHost(SESSION)
        nav.showSessionHost(SESSION)
        stack() shouldBe listOf("Home", "TrainingSession")

        nav.navigate(Warmup(SESSION, stepIndex = 0, minutes = 2))
        nav.showSessionHost(SESSION)
        stack() shouldBe listOf("Home", "TrainingSession")
    }

    @Test
    fun sinPasosPendientesLaFatigaSustituyeAlAnfitrión() {
        nav.navigate(Train)
        nav.showSessionHost(SESSION)
        nav.hostToFatigue(SESSION)
        stack() shouldBe listOf("Home", "Train", "Fatigue")
    }

    @Test
    fun elCuestionarioDeUnaLecturaRecibeElPurposeDeSuOrigen() {
        nav.navigate(Conventional("t1", "k0", origin = SessionOrigin.BASELINE.name))
        nav.conventionalToQuestions(SESSION, SessionOrigin.BASELINE)

        stack() shouldBe listOf("Home", "Comprehension")
        withClue("la línea base solo admite corpus curado sin usar (docs/06 §1): el purpose viaja con ella") {
            nav.currentBackStackEntry?.toRoute<Comprehension>() shouldBe
                Comprehension(SESSION, purpose = Purpose.BASELINE.name)
        }
    }

    @Test
    fun unaLecturaLibreSigueMidiendoParaEntrenar() {
        nav.navigate(Conventional("t1", "k0"))
        nav.conventionalToQuestions(SESSION, SessionOrigin.FREE)

        nav.currentBackStackEntry?.toRoute<Comprehension>()?.purpose shouldBe Purpose.TRAINING.name
    }

    /**
     * **«Medir» dos veces deja un solo cuestionario** (docs/02 §4: nunca hay dos pantallas iguales, ni con un
     * doble toque; docs/07 §5 y §7.4: el cuestionario sustituye al lector). El segundo llega con el lector ya
     * fuera de la pila: su `popUpTo<Reader>` no encuentra nada que quitar y, sin `launchSingleTop`, apilaba un
     * segundo `Comprehension` de la misma sesión encima del primero.
     */
    @Test
    fun medirDosVecesDesdeElLectorDejaUnSoloCuestionarioQueLoSustituye() {
        nav.navigate(Reader("t1", "k0"))
        stack() shouldBe listOf("Home", "Reader")

        nav.readerToQuestions(SESSION)
        val first = nav.currentBackStackEntry?.id
        nav.readerToQuestions(SESSION)

        withClue("dos cuestionarios de la misma sesión: quien entrega el de arriba cae en el de abajo") {
            stack() shouldBe listOf("Home", "Comprehension")
        }
        nav.currentBackStackEntry?.id shouldBe first
        withClue("el cuestionario del lector RSVP libre mide para entrenar, como antes") {
            nav.currentBackStackEntry?.toRoute<Comprehension>() shouldBe Comprehension(SESSION)
        }
    }

    /** Lo mismo desde el modo 1, con el `purpose` de su origen: un solo cuestionario, que sustituye a la lectura. */
    @Test
    fun medirDosVecesDesdeElModo1DejaUnSoloCuestionarioQueLoSustituye() {
        nav.navigate(Conventional("t1", "k0", origin = SessionOrigin.BASELINE.name))
        stack() shouldBe listOf("Home", "Conventional")

        nav.conventionalToQuestions(SESSION, SessionOrigin.BASELINE)
        val first = nav.currentBackStackEntry?.id
        nav.conventionalToQuestions(SESSION, SessionOrigin.BASELINE)

        stack() shouldBe listOf("Home", "Comprehension")
        nav.currentBackStackEntry?.id shouldBe first
        nav.currentBackStackEntry?.toRoute<Comprehension>() shouldBe
            Comprehension(SESSION, purpose = Purpose.BASELINE.name)
    }

    /** Un doble toque en el texto en dos columnas de Ejercicios tampoco deja dos lecturas, cada una con su sesión. */
    @Test
    fun elTextoEnDosColumnasTocadoDosVecesDejaUnaSolaLectura() {
        nav.navigate(Drills)
        nav.openColumnsText("t1", "k0")
        val first = nav.currentBackStackEntry?.id
        nav.openColumnsText("t1", "k0")

        stack() shouldBe listOf("Home", "Drills", "Conventional")
        nav.currentBackStackEntry?.id shouldBe first
    }

    @Test
    fun ejerciciosAbreElTextoEnDosColumnasYNoElModo1DeSiempre() {
        nav.navigate(Drills)
        nav.openColumnsText("t1", "k0")

        stack() shouldBe listOf("Home", "Drills", "Conventional")
        withClue("sin las dos columnas (docs/10 §119c) sería la condición de control con otro nombre") {
            nav.currentBackStackEntry?.toRoute<Conventional>() shouldBe
                Conventional("t1", "k0", columns = StepRoutes.TWO_COLUMNS)
        }
    }

    @Test
    fun salirDeLaSesiónVaAlInicio() {
        nav.navigate(Train)
        nav.showSessionHost(SESSION)
        nav.leaveToHome()
        stack() shouldBe listOf("Home")
    }

    @Test
    fun dosAtrásSeguidosDejanElInicioEnPieYNoUnaPilaVacía() {
        nav.navigate(Settings)
        stack() shouldBe listOf("Home", "Settings")

        nav.goBackFrom<Settings>()
        nav.goBackFrom<Settings>()

        withClue("con la pila vacía el NavHost no pinta nada: la app se queda en blanco y viva") {
            stack() shouldBe listOf("Home")
        }
    }

    @Test
    fun dosAtrásSeguidosDesdeUnaPantallaHondaSoloDesapilanEsaPantalla() {
        nav.navigate(Library())
        nav.navigate(TextDetail(TEXT))
        stack() shouldBe listOf("Home", "Library", "TextDetail")

        nav.goBackFrom<TextDetail>()
        nav.goBackFrom<TextDetail>()

        withClue("el segundo toque pide desapilar algo que ya no está: la biblioteca no se salta") {
            stack() shouldBe listOf("Home", "Library")
        }
    }

    @Test
    fun atrásDesdeElInicioNoDesapilaNada() {
        nav.goBackFrom<Home>()
        stack() shouldBe listOf("Home")
    }

    @Test
    fun salirDosVecesDelMismoPasoNoSeLlevaAlAnfitrión() {
        nav.navigate(Train)
        nav.showSessionHost(SESSION)
        nav.navigate(DrillRun("VISUAL_FIELD", sessionId = SESSION, stepIndex = 2))
        stack() shouldBe listOf("Home", "Train", "TrainingSession", "DrillRun")

        nav.leaveStep<DrillRun>()
        nav.leaveStep<DrillRun>()

        withClue("el segundo toque llega antes de que el paso deje de estar compuesto") {
            stack() shouldBe listOf("Home", "Train", "TrainingSession")
        }
    }

    /** La pila de destinos, por el nombre de su ruta: `TrainingSession`, no su patrón con argumentos. */
    private fun stack(): List<String> = nav.currentBackStack.value
        .filter { it.destination !is NavGraph }
        .map { entry ->
            checkNotNull(entry.destination.route).substringBefore('/').substringBefore('?').substringAfterLast('.')
        }

    private companion object {
        const val SESSION = "s1"
        const val TEXT = "t1"
    }
}
