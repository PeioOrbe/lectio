package app.lectio.trainer.navigation

import android.app.Application
import androidx.core.net.toUri
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.navigation.toRoute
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
 * link. Qué pantalla pinta cada uno lo comprueba `NavHostWiringTest`; cómo se mueve la pila en una sesión con
 * plan, `SessionNavigationTest`, y aquí, cómo se llega a leer de corrido (fase 9).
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

    /**
     * **Leer de corrido viaja en la ruta del lector** (fase 9), y sin pedirlo no se lee así.
     *
     * `continuous` es una petición que el lector decide si vale, pero tiene que llegarle: un parámetro de la
     * ruta que se cae por el camino no rompe nada visible —el lector abre el primer trozo suelto y se comporta
     * como antes— y deja el «Seguir leyendo» de un texto propio leyendo trozo a trozo.
     */
    @Test
    fun leerDeCorridoViajaEnLaRutaDelLectorYSinPedirloVaTrozoATrozo() {
        nav.navigate(Reader(TEXT, continuous = true))
        val continuous = checkNotNull(nav.currentBackStackEntry)
        routeName(continuous.destination.route) shouldBe NavigationClasspath.serialName(Reader::class.java)
        withClue("de corrido no se pide trozo: lo elige el lector por el marcador del libro") {
            continuous.toRoute<Reader>() shouldBe Reader(TEXT, segmentId = null, continuous = true)
        }

        nav.navigate(Reader(TEXT, CHUNK))
        withClue("un trozo abierto de la lista va trozo a trozo, con su resumen y sus preguntas") {
            checkNotNull(nav.currentBackStackEntry).toRoute<Reader>().continuous shouldBe false
        }

        // «Retomar» una lectura libre de un texto propio: la sesión y la petición viajan juntas
        nav.navigate(Reader(TEXT, sessionId = SESSION, continuous = true))
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe
            Reader(TEXT, sessionId = SESSION, continuous = true)
    }

    /**
     * El cuestionario del libro lleva su texto **con la clave que lee su modelo**: `BookQuizViewModel` pide
     * `savedState["textId"]`, y el `SavedStateHandle` se indexa por texto, así que renombrar la propiedad de la
     * ruta compila y deja la pantalla sin saber de qué libro preguntar. Mismo motivo que el del preregistro.
     */
    @Test
    fun elCuestionarioDelLibroLlevaSuTextoConLaClaveQueLeeSuModelo() {
        nav.navigate(BookQuiz(textId = "text-9"))
        val entry = checkNotNull(nav.currentBackStackEntry)
        routeName(entry.destination.route) shouldBe NavigationClasspath.serialName(BookQuiz::class.java)
        withClue("BookQuizViewModel lee savedState[\"textId\"]") {
            entry.arguments?.getString("textId") shouldBe "text-9"
        }
    }

    /**
     * **Un fichero importado se lee de corrido** (fase 9): es el recorrido del criterio 6 de docs/08 §8,
     * importar un PDF y leerlo sin decidir a mano cuánto. Antes el lector abría el primer trozo suelto, con su
     * resumen y sus preguntas, y nada fallaba: el lector de corrido existía y la llamada de importar no lo pedía.
     *
     * La ficha queda debajo y las pantallas de importar salen de la pila: atrás desde el lector vuelve a ella.
     */
    @Test
    fun unFicheroImportadoSeLeeDeCorridoConSuFichaDebajo() {
        nav.navigate(ImportFile())
        nav.readImportedText(TEXT)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
        withClue("tras importar se lee de corrido, y el trozo lo elige el lector") {
            checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, continuous = true)
        }
    }

    /** **Un texto pegado, también de corrido**: el lector sustituye a la pantalla de pegar, y atrás va al inicio. */
    @Test
    fun unTextoPegadoSeLeeDeCorridoYAtrásVuelveAlInicio() {
        nav.navigate(Import())
        nav.readPastedText(TEXT)

        stack() shouldBe listOf("Home", "Reader")
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, continuous = true)
    }

    /** «Seguir leyendo» de corrido desde la ficha: el lector encima, y atrás vuelve a ella. */
    @Test
    fun seguirLeyendoDeCorridoDejaDebajoLaPantallaDesdeLaQueSeTocó() {
        nav.navigate(TextDetail(TEXT))
        nav.readContinuously(TEXT)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, continuous = true)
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

    /** La pila de destinos por su nombre corto, sin el grafo: `Reader`, no su patrón con argumentos. */
    private fun stack(): List<String> = nav.currentBackStack.value
        .filter { it.destination !is NavGraph }
        .map { routeName(it.destination.route).substringAfterLast('.') }

    private companion object {
        const val TEXT = "t1"
        const val CHUNK = "k2"
        const val SESSION = "s1"
    }
}
