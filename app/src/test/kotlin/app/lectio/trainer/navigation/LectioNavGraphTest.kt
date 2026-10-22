package app.lectio.trainer.navigation

import android.app.Application
import android.os.Bundle
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.bookreader.ReturnedPlace
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El grafo de la navegación tal como lo arma [lectioGraph], sin pintar ninguna pantalla: **están todos los
 * destinos de Destinations.kt**, el de arranque es el inicio y la calibración sigue abriéndose por su deep
 * link. Qué pantalla pinta cada uno lo comprueba `NavHostWiringTest`; cómo se mueve la pila en una sesión con
 * plan, `SessionNavigationTest`, y aquí, cómo se llega a leer de corrido (fase 9), que un doble toque en una
 * entrada al lector o al modo 1 no deja dos y que las pantallas entran por esas funciones, leído en el fuente; y
 * los puentes del lector en páginas (fase 11): entrar, ir al RSVP, volver de él a la misma palabra y las preguntas.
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
        // sin él no hay `SavedStateHandle` de las entradas, que es por donde vuelve el RSVP al lector en páginas
        // (G628); y va antes que el grafo, que ya apila el inicio
        nav.setViewModelStore(ViewModelStore())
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
     * **Un nuevo de la carpeta vigilada se importa una sola vez y lleva su documento con la clave que lee su modelo**
     * (G649). `ImportFileViewModel` pide `savedState["watchedDocumentId"]`: renombrar el campo de la ruta compila y la
     * importación leería null, así que el documento importado seguiría saliendo como nuevo para siempre sin que nada
     * fallara. Y dos toques en «Importar» no dejan dos importaciones: el segundo reutiliza la entrada.
     */
    @Test
    fun unNuevoDeLaCarpetaSeImportaUnaVezConSuDocumentoConLaClaveQueLeeSuModelo() {
        nav.navigate(Library())
        nav.importWatched(WATCHED_URI, WATCHED_DOCUMENT)
        val first = topId()
        nav.importWatched(WATCHED_URI, WATCHED_DOCUMENT)

        stack() shouldBe listOf("Home", "Library", "ImportFile")
        topId() shouldBe first
        val arguments = checkNotNull(nav.currentBackStackEntry).arguments
        withClue("ImportFileViewModel lee savedState[\"watchedDocumentId\"]") {
            arguments?.getString("watchedDocumentId") shouldBe WATCHED_DOCUMENT
        }
        arguments?.getString("uri") shouldBe WATCHED_URI
    }

    /**
     * **Los enlaces de autor y serie** (G661): la biblioteca abierta en un autor **sustituye** a la de debajo y lleva
     * el autor con la clave que lee `LibraryViewModel` (`savedState["author"]`); sin biblioteca debajo, se apila.
     */
    @Test
    fun laBibliotecaEnUnAutorSustituyeALaDeDebajoYLlevaSuAutor() {
        nav.navigate(Library())
        nav.navigate(TextDetail(TEXT))
        nav.showInLibrary(author = AUTHOR)

        stack() shouldBe listOf("Home", "Library")
        withClue("LibraryViewModel lee savedState[\"author\"]") {
            checkNotNull(nav.currentBackStackEntry).arguments?.getString("author") shouldBe AUTHOR
        }

        nav.popBackStack<Library>(inclusive = true)
        nav.navigate(TextDetail(TEXT))
        nav.showInLibrary(series = SERIES)
        withClue("sin biblioteca debajo, la del enlace se apila encima de la ficha") {
            stack() shouldBe listOf("Home", "TextDetail", "Library")
        }
        checkNotNull(nav.currentBackStackEntry).arguments?.getString("series") shouldBe SERIES
    }

    /**
     * **Un fichero importado lleva a su ficha** (G902), no al lector: desde ella se elige leer en páginas o en RSVP
     * de corrido, y nada se abre solo. Hasta el 22-10-2026 abría el RSVP de corrido al momento (fase 9), que
     * arrancaba y movía el marcador sin que nadie lo pidiera. La ficha sustituye a la pantalla de importar.
     */
    @Test
    fun unFicheroImportadoLlevaASuFichaEnLugarDeLaPantallaDeImportar() {
        nav.navigate(ImportFile())
        nav.showImportedText(TEXT)

        stack() shouldBe listOf("Home", "TextDetail")
        checkNotNull(nav.currentBackStackEntry).toRoute<TextDetail>() shouldBe TextDetail(TEXT)
    }

    /** Importado desde la biblioteca, atrás desde la ficha vuelve a ella y no al inicio (G902). */
    @Test
    fun unFicheroImportadoDesdeLaBibliotecaDejaLaBibliotecaDebajo() {
        nav.navigate(Library())
        nav.navigate(ImportFile())
        nav.showImportedText(TEXT)

        stack() shouldBe listOf("Home", "Library", "TextDetail")
    }

    /** **Un texto pegado, también a su ficha**: sustituye a la pantalla de pegar, y atrás va a donde se empezó. */
    @Test
    fun unTextoPegadoLlevaASuFichaYAtrásVuelveAlInicio() {
        nav.navigate(Import())
        nav.showPastedText(TEXT)

        stack() shouldBe listOf("Home", "TextDetail")
        checkNotNull(nav.currentBackStackEntry).toRoute<TextDetail>() shouldBe TextDetail(TEXT)
    }

    /** «Seguir leyendo» de corrido desde la ficha: el lector encima, y atrás vuelve a ella. */
    @Test
    fun seguirLeyendoDeCorridoDejaDebajoLaPantallaDesdeLaQueSeTocó() {
        nav.navigate(TextDetail(TEXT))
        nav.readContinuously(TEXT)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, continuous = true)
    }

    /*
     * **Nunca hay dos lectores, ni con un doble toque** (docs/02 §4). Un doble toque en una entrada al lector o
     * al modo 1 son dos llamadas seguidas: la segunda llega con la pantalla de debajo todavía compuesta y el
     * lector ya arriba. Sin `launchSingleTop` apilaba un segundo lector, con su ViewModel y su sesión abierta, y
     * la pila quedaba `[Home, Reader, Reader]`. Con él, la segunda reutiliza la entrada de arriba: el mismo
     * identificador, y por tanto el mismo ViewModel, que no arranca otra vez.
     */

    @Test
    fun unTrozoTocadoDosVecesDesdeElInicioDejaUnSoloLector() {
        nav.readChunk(TEXT, CHUNK)
        val first = topId()
        nav.readChunk(TEXT, CHUNK)

        withClue("un doble toque en un trozo no deja dos lectores con dos sesiones (docs/02 §4)") {
            stack() shouldBe listOf("Home", "Reader")
        }
        withClue("es la misma entrada, así que el mismo ViewModel: no se abre otra sesión") {
            topId() shouldBe first
        }
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, CHUNK)
    }

    @Test
    fun unTrozoTocadoDosVecesDesdeLaFichaDejaUnSoloLectorConLaFichaDebajo() {
        nav.navigate(TextDetail(TEXT))
        nav.readChunk(TEXT, CHUNK)
        nav.readChunk(TEXT, CHUNK)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
    }

    @Test
    fun retomarDosVecesDejaUnSoloLector() {
        nav.resumeReading(SESSION, TEXT, continuous = true)
        val first = topId()
        nav.resumeReading(SESSION, TEXT, continuous = true)

        withClue("un doble toque en «Retomar» no deja dos lectores sobre la misma sesión") {
            stack() shouldBe listOf("Home", "Reader")
        }
        topId() shouldBe first
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe
            Reader(TEXT, sessionId = SESSION, continuous = true)
    }

    @Test
    fun seguirLeyendoDeCorridoDosVecesDesdeElInicioDejaUnSoloLector() {
        nav.readContinuously(TEXT)
        val first = topId()
        nav.readContinuously(TEXT)

        stack() shouldBe listOf("Home", "Reader")
        topId() shouldBe first
    }

    @Test
    fun seguirLeyendoDeCorridoDosVecesDesdeLaFichaDejaUnSoloLector() {
        nav.navigate(TextDetail(TEXT))
        nav.readContinuously(TEXT)
        nav.readContinuously(TEXT)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
    }

    @Test
    fun laLecturaGuiadaTocadaDosVecesDejaUnSoloLector() {
        nav.navigate(TextDetail(TEXT))
        nav.readGuided(TEXT, CHUNK)
        val first = topId()
        nav.readGuided(TEXT, CHUNK)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
        topId() shouldBe first
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, CHUNK, guided = true)
    }

    @Test
    fun elModo1TocadoDosVecesDejaUnaSolaLectura() {
        nav.navigate(TextDetail(TEXT))
        nav.readConventional(TEXT, CHUNK, paced = false)
        val first = topId()
        nav.readConventional(TEXT, CHUNK, paced = false)

        withClue("un doble toque en el modo 1 no deja dos lecturas cronometradas, cada una con su sesión") {
            stack() shouldBe listOf("Home", "TextDetail", "Conventional")
        }
        topId() shouldBe first
        checkNotNull(nav.currentBackStackEntry).toRoute<Conventional>() shouldBe Conventional(TEXT, CHUNK)
    }

    @Test
    fun elModo1ConMarcapasosTocadoDosVecesDejaUnaSolaLectura() {
        nav.navigate(TextDetail(TEXT))
        nav.readConventional(TEXT, CHUNK, paced = true)
        nav.readConventional(TEXT, CHUNK, paced = true)

        stack() shouldBe listOf("Home", "TextDetail", "Conventional")
        checkNotNull(nav.currentBackStackEntry).toRoute<Conventional>() shouldBe
            Conventional(TEXT, CHUNK, paced = true)
    }

    /**
     * **Dos toques distintos casi a la vez** caen en el mismo caso, y es lo que dice el KDoc de las entradas
     * en LectioNavHost.kt: un solo lector, la entrada reutilizada con los argumentos del **segundo**. Su
     * ViewModel ya arrancó con los del primero y es eso lo que se lee; la ruta solo manda si el sistema mata
     * el proceso y lo restaura. Se prefiere a dos lectores con dos sesiones abiertas.
     */
    @Test
    fun dosEntradasDistintasCasiALaVezDejanUnSoloLectorConLaRutaDeLaSegunda() {
        nav.navigate(TextDetail(TEXT))
        nav.readChunk(TEXT, CHUNK)
        val first = topId()
        nav.readGuided(TEXT, CHUNK)

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
        topId() shouldBe first
        checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe Reader(TEXT, CHUNK, guided = true)
    }

    /*
     * **El lector en páginas y sus puentes** (fase 11, capas-cd §6). Se entra desde la ficha; «Entrenar desde aquí»
     * abre encima el RSVP de corrido desde una palabra; al pararlo, el RSVP apunta en la entrada de debajo dónde se
     * quedó (G628) y al volver se aterriza ahí; y las preguntas de un capítulo o del libro se abren encima. Las
     * entradas que navegan no apilan dos con un doble toque, como las del RSVP.
     */

    @Test
    fun leerEnPáginasDosVecesDesdeLaFichaDejaUnSoloLectorEnPáginas() {
        nav.navigate(TextDetail(TEXT))
        nav.readInPages(TEXT)
        val first = topId()
        nav.readInPages(TEXT)

        withClue("un doble toque en «Leer en páginas» no deja dos lectores con dos tandas") {
            stack() shouldBe listOf("Home", "TextDetail", "BookReader")
        }
        topId() shouldBe first
        withClue("sin offset aterriza en el marcador: la ruta no lleva ninguno") {
            checkNotNull(nav.currentBackStackEntry).toRoute<BookReader>() shouldBe BookReader(TEXT)
        }
    }

    @Test
    fun entrenarDesdeAquíApilaUnSoloLectorDeCorridoDesdeEsaPalabraEncimaDeLasPáginas() {
        nav.readInPages(TEXT)
        nav.trainFromHere(TEXT, CHUNK, START_WORD)
        val first = topId()
        nav.trainFromHere(TEXT, CHUNK, START_WORD)

        withClue("las páginas se quedan debajo, y un doble toque no deja dos RSVP con dos sesiones") {
            stack() shouldBe listOf("Home", "BookReader", "Reader")
        }
        topId() shouldBe first
        withClue("de corrido, en ese trozo y desde la primera palabra de la página (G627)") {
            checkNotNull(nav.currentBackStackEntry).toRoute<Reader>() shouldBe
                Reader(TEXT, CHUNK, continuous = true, startWord = START_WORD)
        }
    }

    /**
     * **El viaje de vuelta, por la entrada de verdad** (G628): el RSVP apunta al parar, en la `NavBackStackEntry`
     * de las páginas, el trozo y la palabra; al salir del RSVP esa entrada vuelve arriba —la misma, con su
     * ViewModel— y lleva el `Bundle` que su destino pasa a la ruta. No el `SavedStateHandle` de Hilt, que es otro.
     */
    @Test
    fun alPararElRsvpDondeSeQuedóLlegaALaEntradaDeLasPáginasAlVolver() {
        nav.navigate(TextDetail(TEXT))
        nav.readInPages(TEXT)
        val pages = topId()
        nav.trainFromHere(TEXT, CHUNK, START_WORD)

        nav.handBackToPages(CHUNK, STOPPED_WORD)
        nav.popBackStack()

        val back = checkNotNull(nav.currentBackStackEntry)
        withClue("atrás desde el RSVP vuelve a las mismas páginas, no a otras") { back.id shouldBe pages }
        withClue("la entrada de las páginas lleva dónde se paró el RSVP") {
            returnedIn(back.savedStateHandle.get<Bundle>(PagesReturn.KEY)) shouldBe
                ReturnedPlace(CHUNK, STOPPED_WORD)
        }
    }

    /**
     * Por qué se apunta **al parar** y no al salir: las preguntas del último capítulo leído **sustituyen** al RSVP
     * (`popUpTo<Reader>`, la lambda de su destino), y lo apuntado sigue en las páginas, que quedan debajo de las
     * preguntas. La navegación de la lambda se repite aquí a mano porque la lambda solo corre al pintar la pantalla.
     */
    @Test
    fun loApuntadoSobreviveALasPreguntasDelCapítuloQueSustituyenAlRsvp() {
        nav.readInPages(TEXT)
        val pages = topId()
        nav.trainFromHere(TEXT, CHUNK, START_WORD)
        nav.handBackToPages(CHUNK, STOPPED_WORD)
        nav.navigate(BookQuiz(TEXT, CHAPTER)) {
            popUpTo<Reader> { inclusive = true }
            launchSingleTop = true
        }

        stack() shouldBe listOf("Home", "BookReader", "BookQuiz")
        nav.popBackStack()
        val back = checkNotNull(nav.currentBackStackEntry)
        back.id shouldBe pages
        returnedIn(back.savedStateHandle.get<Bundle>(PagesReturn.KEY)) shouldBe ReturnedPlace(CHUNK, STOPPED_WORD)
    }

    /**
     * **«Seguir leyendo» en el RSVP quita lo apuntado** (D15): empieza otra tanda en el mismo lector, y la parada de
     * antes ya no es dónde está la lectura. Si se sale sin parar la nueva —atrás entre dos trozos, «Volver» en un
     * error—, las páginas no reciben ningún regreso y aterrizan en el marcador (ajuste 2); antes aterrizaban en la
     * parada vieja aunque el RSVP hubiera leído más. Si la nueva se para, lo suyo se apunta como siempre.
     */
    @Test
    fun seguirLeyendoEnElRsvpQuitaElRegresoDeLaParadaDeAntes() {
        nav.navigate(TextDetail(TEXT))
        nav.readInPages(TEXT)
        val pages = topId()
        nav.trainFromHere(TEXT, CHUNK, START_WORD)
        nav.handBackToPages(CHUNK, STOPPED_WORD)

        nav.withdrawPagesReturn()
        val below = checkNotNull(nav.previousBackStackEntry)
        withClue("sin parada nueva no queda ningún regreso en las páginas") {
            below.id shouldBe pages
            below.savedStateHandle.contains(PagesReturn.KEY) shouldBe false
        }

        // la tanda nueva se para más adelante: eso es lo que vuelve
        nav.handBackToPages(CHUNK, LATER_WORD)
        nav.popBackStack()
        val back = checkNotNull(nav.currentBackStackEntry)
        back.id shouldBe pages
        returnedIn(back.savedStateHandle.get<Bundle>(PagesReturn.KEY)) shouldBe ReturnedPlace(CHUNK, LATER_WORD)
    }

    /** Con la ficha debajo, quitar no toca nada suyo: solo el lector en páginas lleva un regreso. */
    @Test
    fun conLaFichaDebajoQuitarElRegresoNoTocaSuEntrada() {
        nav.navigate(TextDetail(TEXT))
        nav.readContinuously(TEXT)
        val detail = checkNotNull(nav.previousBackStackEntry)
        detail.savedStateHandle[PagesReturn.KEY] = PagesReturn.bundleOf(CHUNK, STOPPED_WORD)

        nav.withdrawPagesReturn()

        stack() shouldBe listOf("Home", "TextDetail", "Reader")
        returnedIn(detail.savedStateHandle.get<Bundle>(PagesReturn.KEY)) shouldBe ReturnedPlace(CHUNK, STOPPED_WORD)
    }

    /**
     * **Con la ficha o el inicio debajo no se escribe nada**: el RSVP de corrido de siempre («Seguir leyendo»)
     * también para, y no hay páginas que lo lean. Lo decide el destino de la entrada de debajo, sin ninguna marca
     * aparte (capas-cd §0, `EXPECTS_KEY`).
     */
    @Test
    fun conLaFichaOElInicioDebajoParadoElRsvpNoSeApuntaNada() {
        nav.navigate(TextDetail(TEXT))
        nav.readContinuously(TEXT)
        val detail = checkNotNull(nav.previousBackStackEntry)
        nav.handBackToPages(CHUNK, STOPPED_WORD)
        withClue("la ficha no es el lector en páginas: no se le apunta nada") {
            detail.savedStateHandle.contains(PagesReturn.KEY) shouldBe false
        }

        nav.popBackStack()
        nav.popBackStack()
        nav.readContinuously(TEXT)
        val home = checkNotNull(nav.previousBackStackEntry)
        nav.handBackToPages(CHUNK, STOPPED_WORD)
        stack() shouldBe listOf("Home", "Reader")
        home.savedStateHandle.contains(PagesReturn.KEY) shouldBe false
    }

    /**
     * Las preguntas desde las páginas van **encima** y no las sustituyen: atrás vuelve a la misma página. Y unas
     * solas aunque se toque dos veces, con su capítulo con la clave que lee `BookQuizViewModel`.
     */
    @Test
    fun lasPreguntasDesdeLasPáginasSonUnasSolasEncimaYAtrásVuelveALasPáginas() {
        nav.readInPages(TEXT)
        val pages = topId()
        nav.openQuizOverPages(TEXT, CHAPTER)
        nav.openQuizOverPages(TEXT, CHAPTER)

        withClue("dos BookQuiz en la pila serían dos cuestionarios del mismo alcance (R6)") {
            stack() shouldBe listOf("Home", "BookReader", "BookQuiz")
        }
        withClue("BookQuizViewModel lee savedState[\"chapterSegmentId\"]") {
            checkNotNull(nav.currentBackStackEntry).arguments?.getString("chapterSegmentId") shouldBe CHAPTER
        }
        nav.popBackStack()
        topId() shouldBe pages
    }

    /*
     * **Y las pantallas entran por esas funciones.** Los tests de arriba las llaman directamente, así que no
     * ven si una lambda del grafo vuelve a escribir su propio `navigate(Reader(…))` sin `launchSingleTop`: el
     * doble toque volvería a dejar dos lectores con todo en verde. Lo compilado no lo distingue
     * (`NavHostWiringTest` mira qué pantalla pinta cada destino, no qué llaman sus lambdas), así que se lee el
     * fuente de `:app`, como `ReachableDestinationsTest` con las entradas al cuestionario del libro.
     */

    @Test
    fun lasPantallasEntranAlLectorYAlCuestionarioPorLasFuncionesQueNoApilanDos() {
        withClue("cada entrada de la tabla WIRING tiene que llamar a su función, sin un navigate propio") {
            miswired(navigationSource()).shouldBeEmpty()
        }
    }

    @Test
    fun ningunaEntradaAlLectorAlModo1NiAlCuestionarioSeEscribeFueraDeEsasFunciones() {
        withClue("una entrada nueva escrita a mano no lleva launchSingleTop: que pase por ENTRY_FUNCTIONS") {
            unguardedEntries(navigationSource()).shouldBeEmpty()
        }
    }

    /**
     * La única excepción, y a propósito: el trozo siguiente desde el propio lector **sustituye** al leído con
     * una entrada nueva, sin `launchSingleTop` (el KDoc de `ReaderRoute`). Reutilizar la entrada conservaría el
     * ViewModel ya arrancado, y el trozo nuevo no llegaría a leerse.
     */
    @Test
    fun elTrozoSiguienteDesdeElLectorSigueSiendoUnaEntradaNuevaQueSustituyeALaLeída() {
        val next = navigationSource().destinationBlock("Reader").argument("onReadChunk")
        next.contains("popUpTo<Reader>") shouldBe true
        withClue("con launchSingleTop el lector de arriba se reutilizaría y el trozo siguiente no se leería") {
            SINGLE_TOP.containsMatchIn(next) shouldBe false
        }
    }

    /**
     * Las dos guardas de arriba cazan las lambdas de antes del arreglo, en la ficha y en el «Medir» del lector. La
     * del trozo era la del inicio hasta que su tarjeta dejó de leer trozo a trozo (G658); la de la ficha es la misma,
     * y la de la ficha al lado de la biblioteca en la tableta (G659), escrita igual: la mutación cambia las dos.
     */
    @Test
    fun lasGuardasCazanUnaEntradaQueVuelveASuLambdaDeAntes() {
        val source = navigationSource()
        val chunk = source.mutated(
            "onRead = navController::readChunk",
            "onRead = { t, s -> navController.navigate(Reader(t, s)) }",
        )
        miswired(chunk) shouldBe listOf("TextDetail.onRead", "Library.onRead")
        unguardedEntries(chunk).size shouldBe 2

        val measure = source.mutated(
            "onMeasure = navController::readerToQuestions",
            "onMeasure = { navController.navigate(Comprehension(it)) { popUpTo<Reader> { inclusive = true } } }",
        )
        miswired(measure) shouldBe listOf("Reader.onMeasure")
        unguardedEntries(measure).size shouldBe 1
    }

    /**
     * Lo mismo con las conexiones del lector en páginas (fase 11), cada una escrita a mano como habría salido sin la
     * tabla. Las que entran al RSVP o a las páginas dejan además una entrada sin proteger; la de vuelta, que no
     * navega, deja el RSVP sin apuntar nada, y las páginas no sabrían dónde se paró; y la que lo retira (D15), que
     * tampoco navega, deja en las páginas la parada de antes de «Seguir leyendo». La de las páginas está en la ficha,
     * en la tarjeta del inicio (G658) y en la ficha al lado de la biblioteca (G659), escrita igual: la mutación cambia
     * las tres y la guarda caza las tres.
     */
    @Test
    fun lasGuardasCazanLasConexionesDelLectorEnPáginasEscritasAMano() {
        val source = navigationSource()
        val pages = source.mutated(
            "onReadInPages = navController::readInPages",
            "onReadInPages = { navController.navigate(BookReader(it)) }",
        )
        miswired(pages) shouldBe listOf("Home.onReadInPages", "TextDetail.onReadInPages", "Library.onReadInPages")
        unguardedEntries(pages).size shouldBe 3

        val train = source.mutated(
            "onTrainFromHere = navController::trainFromHere",
            "onTrainFromHere = { t, s, w -> navController.navigate(Reader(t, s, continuous = true, startWord = w)) }",
        )
        miswired(train) shouldBe listOf("BookReader.onTrainFromHere")
        unguardedEntries(train).size shouldBe 1

        val quiz = source.mutated(
            "onOpenQuiz = navController::openQuizOverPages",
            "onOpenQuiz = { t, c -> navController.navigate(BookQuiz(t, c)) }",
        )
        miswired(quiz) shouldBe listOf("BookReader.onOpenQuiz")

        val back = source.mutated("onStoppedAt = navController::handBackToPages", "onStoppedAt = { _, _ -> }")
        miswired(back) shouldBe listOf("Reader.onStoppedAt")

        val withdraw = source.mutated("onNewSitting = navController::withdrawPagesReturn", "onNewSitting = {}")
        miswired(withdraw) shouldBe listOf("Reader.onNewSitting")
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

    /** El identificador de la entrada de arriba: si es el mismo, es la misma entrada y el mismo ViewModel. */
    private fun topId(): String = checkNotNull(nav.currentBackStackEntry).id

    /** Lo que el RSVP apuntó en una entrada, o null si no apuntó nada. */
    private fun returnedIn(bundle: Bundle?): ReturnedPlace? = bundle?.let(PagesReturn::placeOf)

    /** Las entradas de [WIRING] que no llaman a su función, como `Destino.argumento`. */
    private fun miswired(source: String): List<String> = WIRING
        .filterNot { source.wiredThrough(it) }
        .map { "${it.destination}.${it.argument}" }

    /**
     * La entrada de [wire] llama a su función: por referencia (`navController::readChunk`) o desde una lambda
     * que no navega por su cuenta, y con lo que pida [Wire.mustContain].
     */
    private fun String.wiredThrough(wire: Wire): Boolean {
        val value = destinationBlock(wire.destination).argument(wire.argument)
        val byReference = value == "navController::${wire.entry}"
        val byLambda = value.startsWith("{") && "navController.${wire.entry}(" in value && "navigate(" !in value
        return (byReference || byLambda) && wire.mustContain.all { it in value }
    }

    /**
     * Los `navigate(Reader(`, `navigate(Conventional(` y `navigate(Comprehension(` que quedan fuera de las
     * funciones de [ENTRY_FUNCTIONS] y del trozo siguiente del propio lector, que es la excepción a propósito.
     */
    private fun unguardedEntries(source: String): List<String> {
        val outside = ENTRY_FUNCTIONS.fold(source) { text, name -> text.replace(text.functionBody(name), "") }
        val rest = outside.replace(outside.destinationBlock("Reader").argument("onReadChunk"), "")
        return GUARDED_DESTINATION.findAll(rest).map { it.value }.toList()
    }

    /** El contenido de `composable<[name]>`, de su llave de apertura a la que la cierra. */
    private fun String.destinationBlock(name: String): String {
        val at = indexOf("composable<$name>")
        check(at >= 0) { "no está composable<$name>" }
        return braceBlockFrom(at)
    }

    /** El cuerpo de `fun NavController.[name](…)`, con sus llaves. */
    private fun String.functionBody(name: String): String {
        val at = indexOf("fun NavController.$name(")
        check(at >= 0) { "no está la función $name" }
        return braceBlockFrom(at)
    }

    /** Lo que se pasa a [name]: una lambda entera, con sus llaves, o una referencia hasta la coma. */
    private fun String.argument(name: String): String {
        val match = checkNotNull(Regex("""\b$name\s*=\s*""").find(this)) { "falta el argumento $name" }
        val start = match.range.last + 1
        return if (this[start] == '{') {
            braceBlockFrom(start)
        } else {
            substring(start).substringBefore(',').substringBefore('\n').trim()
        }
    }

    /** Desde la primera llave a partir de [from] hasta la que la cierra, las dos incluidas. */
    private fun String.braceBlockFrom(from: Int): String {
        val open = indexOf('{', from)
        check(open >= 0) { "no hay ninguna llave desde $from" }
        var depth = 0
        for (i in open until length) {
            when (this[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return substring(open, i + 1)
            }
        }
        error("llave sin cerrar desde $open")
    }

    /** Una mutación del fuente: si el texto de partida ya no está, la mutación no prueba nada y se dice. */
    private fun String.mutated(
        from: String,
        to: String,
    ): String {
        check(from in this) { "el fuente ya no tiene «$from»: hay que actualizar la mutación" }
        return replace(from, to)
    }

    /** Todo el Kotlin de `:app`, concatenado, como en `ReachableDestinationsTest`. */
    private fun navigationSource(): String {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        return File(dir, "app/src/main/kotlin").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
    }

    /** En `composable<[destination]>`, [argument] llama a [entry] y lleva lo de [mustContain] (el marcapasos). */
    private data class Wire(
        val destination: String,
        val argument: String,
        val entry: String,
        val mustContain: List<String> = emptyList(),
    )

    private companion object {
        const val TEXT = "t1"
        const val CHUNK = "k2"
        const val SESSION = "s1"
        const val CHAPTER = "ch3"
        const val WATCHED_URI = "content://tree/Libros/document/Libros%2Ftrafalgar.epub"
        const val WATCHED_DOCUMENT = "Libros/trafalgar.epub"
        const val AUTHOR = "Benito Pérez Galdós"
        const val SERIES = "Episodios nacionales"

        /** La primera palabra de la página desde la que se entrena, y la siguiente a la última que vio el RSVP. */
        const val START_WORD = 37
        const val STOPPED_WORD = 120

        /** Donde se para la tanda que siguió con «Seguir leyendo»: más adelante que la primera parada. */
        const val LATER_WORD = 180

        /** Cada entrada al lector, al modo 1 o al cuestionario desde una pantalla, con la función que le toca. */
        val WIRING = listOf(
            // la tarjeta de seguir del inicio, como la ficha (G658): las páginas y el RSVP de corrido
            Wire("Home", "onReadInPages", "readInPages"),
            Wire("Home", "onReadContinuously", "readContinuously"),
            Wire("Home", "onResumeSession", "resumeReading"),
            Wire("TextDetail", "onRead", "readChunk"),
            Wire("TextDetail", "onReadContinuously", "readContinuously"),
            Wire("TextDetail", "onReadGuided", "readGuided"),
            Wire("TextDetail", "onReadConventional", "readConventional", listOf("paced = false")),
            Wire("TextDetail", "onReadPaced", "readConventional", listOf("paced = true")),
            Wire("Reader", "onMeasure", "readerToQuestions"),
            Wire("Conventional", "onMeasure", "conventionalToQuestions"),
            Wire("Drills", "onOpenColumnsText", "openColumnsText"),
            // el lector en páginas y sus puentes (fase 11, capas-cd §6)
            Wire("TextDetail", "onReadInPages", "readInPages"),
            Wire("BookReader", "onTrainFromHere", "trainFromHere"),
            Wire("BookReader", "onOpenQuiz", "openQuizOverPages"),
            Wire("Reader", "onStoppedAt", "handBackToPages"),
            Wire("Reader", "onNewSitting", "withdrawPagesReturn"),
            // la biblioteca (capa E): un nuevo de la carpeta vigilada, una sola importación
            Wire("Library", "onImportWatched", "importWatched"),
            // la ficha al lado de la biblioteca en la tableta (G659), con las mismas funciones que la ficha
            Wire("Library", "onRead", "readChunk"),
            Wire("Library", "onReadContinuously", "readContinuously"),
            Wire("Library", "onReadGuided", "readGuided"),
            Wire("Library", "onReadConventional", "readConventional", listOf("paced = false")),
            Wire("Library", "onReadPaced", "readConventional", listOf("paced = true")),
            Wire("Library", "onReadInPages", "readInPages"),
            // el cuestionario del libro desde las dos fichas, uno solo aunque se toque dos veces (G660)
            Wire("Library", "onOpenBookQuiz", "openBookQuiz"),
            Wire("TextDetail", "onOpenBookQuiz", "openBookQuiz"),
            // los enlaces de autor y serie de la cabecera (G661)
            Wire("TextDetail", "onShowAuthor", "showInLibrary", listOf("author = ")),
            Wire("TextDetail", "onShowSeries", "showInLibrary", listOf("series = ")),
        )

        /**
         * Las únicas funciones que pueden navegar a esos cuatro destinos. Pegar e importar ya no entran al lector:
         * `showPastedText` y `showImportedText` van a la ficha (G902), que no es un destino guardado.
         */
        val ENTRY_FUNCTIONS = listOf(
            "readChunk",
            "resumeReading",
            "readGuided",
            "readConventional",
            "readContinuously",
            "openColumnsText",
            "readerToQuestions",
            "conventionalToQuestions",
            "readInPages",
            "trainFromHere",
        )

        val GUARDED_DESTINATION = Regex("""navigate\s*\(\s*(?:Reader|Conventional|Comprehension|BookReader)\s*\(""")

        val SINGLE_TOP = Regex("""launchSingleTop\s*=\s*true""")
    }
}
