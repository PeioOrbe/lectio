package app.lectio.trainer.navigation

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionOrigin
import app.lectio.feature.bookreader.BookReaderRoute
import app.lectio.feature.comprehension.AdjustmentRoute
import app.lectio.feature.comprehension.BookQuizRoute
import app.lectio.feature.comprehension.ComprehensionRoute
import app.lectio.feature.comprehension.FatigueRoute
import app.lectio.feature.comprehension.RetentionProbeRoute
import app.lectio.feature.drills.DrillsRoute
import app.lectio.feature.drills.run.DrillRunRoute
import app.lectio.feature.drills.warmup.WarmupRoute
import app.lectio.feature.experiments.ExperimentsRoute
import app.lectio.feature.experiments.RunRoute
import app.lectio.feature.experiments.SetupRoute
import app.lectio.feature.home.HomeRoute
import app.lectio.feature.importer.ImportFileRoute
import app.lectio.feature.importer.PasteTextRoute
import app.lectio.feature.library.LibraryRoute
import app.lectio.feature.library.TextDetailRoute
import app.lectio.feature.profile.ProfileRoute
import app.lectio.feature.profile.TrainRoute
import app.lectio.feature.profile.session.TrainingSessionRoute
import app.lectio.feature.reader.CalibrationRoute
import app.lectio.feature.reader.ReaderRoute
import app.lectio.feature.reader.conventional.ConventionalRoute
import app.lectio.feature.settings.SettingsRoute
import app.lectio.feature.stats.StatsRoute
import app.lectio.feature.stats.StatsTab
import app.lectio.trainer.SharedContent

/**
 * La navegación de docs/02 §4. [shared] es lo que otra app compartió con Lectio (docs/05 §2.4): en
 * cuanto llega se abre su pantalla y se avisa con [onSharedOpened] para no abrirlo dos veces. El
 * texto compartido no viaja en la ruta: la pantalla de pegar lo pide con [sharedText].
 *
 * **Una sesión con plan** (fase 6, docs/02 §4) va por su anfitrión, `TrainingSession`: se
 * llega desde «Entrenar» al empezarla y desde el inicio al retomarla. El anfitrión abre la pantalla del
 * paso que toca ([StepRoutes]) encima de él; el paso, hecho, vuelve a un anfitrión **nuevo** que sustituye
 * al de debajo y pregunta otra vez a la base, así que atrás nunca lleva a un paso ya hecho, y nunca hay dos
 * anfitriones. Salir de un paso sin terminarlo —atrás, o salir de una lectura— vuelve al anfitrión de
 * debajo, que al pasar a primer plano pregunta lo mismo: sigue con ese paso, o va al inicio si el paso cerró
 * la sesión al salir. Sin pasos pendientes, la fatiga sustituye al anfitrión, y el resumen, al terminar,
 * vuelve a donde se empezó: «Entrenar» o el inicio. Cómo se mueve la pila en cada caso está en
 * SessionNavigation.kt, que se prueba aparte. Ninguna de estas pantallas barre las sesiones pendientes
 * (G124): lo hace el inicio al pasar a primer plano.
 */
@Composable
fun LectioNavHost(
    navController: NavHostController = rememberNavController(),
    shared: SharedContent? = null,
    onSharedOpened: () -> Unit = {},
    sharedText: () -> String? = { null },
    onSharedTextTaken: () -> Unit = {},
) {
    LaunchedEffect(shared) {
        when (shared) {
            is SharedContent.Text -> navController.navigate(Import(shared = true))
            is SharedContent.Document -> navController.navigate(ImportFile(shared.uri))
            null -> return@LaunchedEffect
        }
        onSharedOpened()
    }
    // Lectio dev sí, la de publicación no: el camino provisional a la fuerza (G761, StrengthNavigation.kt).
    val debuggable = LocalContext.current.isDebuggable
    NavHost(navController = navController, startDestination = Home) {
        lectioGraph(navController, sharedText, onSharedTextTaken, debuggable)
    }
}

/**
 * El grafo entero: cada destino de Destinations.kt con la pantalla de su módulo `:feature:*`.
 *
 * Vive aparte de [LectioNavHost] para poder **construirlo en un test sin pintar ninguna pantalla**
 * (`LectioNavGraphTest`): el contenido de cada destino es una lambda que solo se ejecuta al enseñarlo, así
 * que el grafo se puede armar y mirar sin Hilt. Se separó al descubrir que un puente de pantallas de relleno
 * en este mismo paquete había ocupado cuatro destinos —`ReaderRoute`, `ConventionalRoute`, `TrainRoute` y
 * `HomeRoute`— sin que nada fallara: ningún test recorría la navegación con los módulos de verdad. Lo que lo
 * vigila ahora está en `LectioNavGraphTest` (que todos los destinos están registrados) y en
 * `NavHostWiringTest` (que cada uno lo pinta su módulo).
 */
// Es la tabla de destinos de docs/02 §4, no lógica: repartirla en trozos por longitud deja el grafo
// en cuatro sitios y se lee peor que la lista entera.
@Suppress("LongMethod")
internal fun NavGraphBuilder.lectioGraph(
    navController: NavHostController,
    sharedText: () -> String? = { null },
    onSharedTextTaken: () -> Unit = {},
    debuggable: Boolean = false,
) {
    // Un paso hecho vuelve a un anfitrión nuevo, que sustituye al de debajo y al paso (SessionNavigation.kt).
    val backToHost: (String) -> Unit = navController::showSessionHost
    composable<Home> {
        HomeRoute(
            onTrain = { navController.navigate(Train) },
            onOpenProfile = { navController.navigate(Profile) },
            onOpenLibrary = { navController.navigate(Library()) },
            onImportFile = { navController.navigate(ImportFile()) },
            onPasteText = { navController.navigate(Import()) },
            onOpenText = { textId -> navController.navigate(TextDetail(textId)) },
            // La tarjeta de seguir, como la ficha (G658): «Seguir leyendo» abre las páginas encima del inicio y
            // «Entrenar», el RSVP de corrido, los dos en el marcador; solo es de libros propios. Un doble toque no
            // deja dos lectores: las dos funciones llevan launchSingleTop
            onReadInPages = navController::readInPages,
            onReadContinuously = navController::readContinuously,
            // «Retomar» una lectura libre de un texto propio sigue encadenando después de retomarla
            onResumeSession = navController::resumeReading,
            onOpenSettings = { navController.navigate(Settings) },
            // una sesión con plan se retoma por su anfitrión, que sigue por su primer paso pendiente; un
            // doble toque no deja dos
            onResumePlan = navController::showSessionHost,
            onOpenDrills = { navController.navigate(Drills) },
            // La entrada al panel que no exige terminar una sesión (docs/07 §8, decidido el 26-09-2026).
            // La otra, el «Ver detalle» del resumen, solo existe al cerrar una sesión: con ella sola el
            // panel era inalcanzable recién instalada la app.
            onOpenStats = { navController.navigate(Stats()) },
            // La **única** entrada a Experimentos (docs/02 §4, fase 8), y por eso está en el inicio y no
            // colgando de otra pantalla: es un destino de primer nivel, y el defecto que G293 y G326
            // documentan es exactamente este —el destino llevaba registrado desde la fase 0 sobre una
            // pantalla vacía—. Lo que vigila que siga estando aquí es `ReachableDestinationsTest`.
            onOpenExperiments = { navController.navigate(Experiments) },
            // La entrada a la fuerza (fase 12, G764), la única en la de publicación; ReachableDestinationsTest la mira
            // por su nombre. Un doble toque no apila dos secciones.
            onOpenStrength = { navController.navigate(Strength) { launchSingleTop = true } },
        )
    }
    composable<Import> { entry ->
        val route = entry.toRoute<Import>()
        val prefill = remember(route) { if (route.shared) sharedText().also { onSharedTextTaken() } else null }
        PasteTextRoute(
            prefill = prefill,
            onSaved = { saved -> navController.readPastedText(saved.textId) },
            onBack = { navController.goBackFrom<Import>() },
        )
    }
    composable<ImportFile> { entry ->
        val route = entry.toRoute<ImportFile>()
        ImportFileRoute(
            uri = route.uri,
            // el trozo no hace falta: de corrido, el lector elige por el marcador del libro
            onOpenReader = { textId, _ -> navController.readImportedText(textId) },
            onBack = { navController.goBackFrom<ImportFile>() },
        )
    }
    composable<Library> {
        LibraryRoute(
            onOpenText = { textId -> navController.navigate(TextDetail(textId)) },
            onImportFile = { navController.navigate(ImportFile()) },
            // un nuevo de la carpeta vigilada (G649): la importación de siempre, que lo da por visto al guardarlo; un
            // doble toque en «Importar» no deja dos importaciones
            onImportWatched = navController::importWatched,
            onPasteText = { navController.navigate(Import()) },
            onBack = { navController.goBackFrom<Library>() },
            // La ficha al lado, en la tableta (G659): sus botones navegan como los de la ficha a pantalla completa, por
            // las mismas funciones, encima de la biblioteca; atrás vuelve a ella con el mismo libro elegido
            onRead = navController::readChunk,
            onReadContinuously = navController::readContinuously,
            onReadInPages = navController::readInPages,
            onOpenBookQuiz = navController::openBookQuiz,
            onReadConventional = { textId, segmentId ->
                navController.readConventional(textId, segmentId, paced = false)
            },
            onReadGuided = navController::readGuided,
            onReadPaced = { textId, segmentId ->
                navController.readConventional(textId, segmentId, paced = true)
            },
        )
    }
    composable<TextDetail> { entry ->
        val route = entry.toRoute<TextDetail>()
        TextDetailRoute(
            textId = route.textId,
            // un trozo de la lista, «Repetir» y el «Seguir leyendo» de un curado: trozo a trozo, con preguntas
            onRead = navController::readChunk,
            onReadContinuously = navController::readContinuously,
            // «Leer en páginas» (fase 11): el lector cómodo encima de la ficha, en el marcador del libro
            onReadInPages = navController::readInPages,
            // La entrada al cuestionario del libro **cuando quieras** (fase 9): las otras, la del resumen de una
            // tanda de corrido y las del lector en páginas, solo salen al parar, en «Fin» o con un capítulo
            // leído entero. Encima de la ficha: atrás vuelve a ella. Lo que vigila que siga aquí es
            // `ReachableDestinationsTest`, que la busca en este bloque por su nombre. Un solo cuestionario aunque se
            // toque dos veces: `StartBookQuiz` no tiene cerrojo, y `openBookQuiz` lleva `launchSingleTop` (G660)
            onOpenBookQuiz = navController::openBookQuiz,
            onReadConventional = { textId, segmentId ->
                navController.readConventional(textId, segmentId, paced = false)
            },
            onReadGuided = navController::readGuided,
            onReadPaced = { textId, segmentId ->
                navController.readConventional(textId, segmentId, paced = true)
            },
            // Los enlaces de autor y serie de la cabecera (G661): la biblioteca en ese autor o esa serie, en lugar de
            // la que haya debajo, para que atrás no lleve a otra biblioteca
            onShowAuthor = { navController.showInLibrary(author = it) },
            onShowSeries = { navController.showInLibrary(series = it) },
            onBack = { navController.goBackFrom<TextDetail>() },
        )
    }
    composable<Reader> { entry ->
        val route = entry.toRoute<Reader>()
        ReaderRoute(
            textId = route.textId,
            segmentId = route.segmentId,
            sessionId = route.sessionId,
            guided = route.guided,
            levelId = route.levelId,
            stepIndex = route.stepIndex,
            continuous = route.continuous,
            startWord = route.startWord,
            // en un paso, al anfitrión de debajo: si al salir se cerró la sesión, él lleva al inicio
            onExit = { navController.leaveStep<Reader>() },
            onOpenSettings = { navController.navigate(Settings) },
            // el trozo siguiente sustituye al leído, en el mismo modo: atrás vuelve a donde se
            // empezó a leer
            onReadChunk = { textId, segmentId, guided ->
                navController.navigate(Reader(textId, segmentId, guided = guided)) {
                    popUpTo<Reader> { inclusive = true }
                }
            },
            // El cuestionario sustituye al lector, y uno solo aunque «Medir» llegue dos veces
            // (SessionNavigation.kt).
            onMeasure = navController::readerToQuestions,
            // Al terminar el libro de corrido, el cuestionario del libro sustituye al lector, igual que el de
            // un trozo: atrás vuelve a donde se empezó a leer y no a un lector que ya llegó al final. Lo mismo
            // el del último capítulo que la tanda dejó leído entero (fase 11, G609), con su capítulo.
            // Un solo cuestionario aunque se toque dos veces, como desde la ficha (R6): el segundo toque llega
            // con el lector ya fuera de la pila, su `popUpTo` no encuentra nada que quitar y, sin
            // `launchSingleTop`, apilaría otro `BookQuiz` que crearía otro cuestionario del mismo alcance.
            onOpenBookQuiz = { textId, chapterSegmentId ->
                navController.navigate(BookQuiz(textId, chapterSegmentId)) {
                    popUpTo<Reader> { inclusive = true }
                    launchSingleTop = true
                }
            },
            onStepDone = backToHost,
            // Dónde se quedó una tanda de corrido (fase 11, G628): se apunta en la entrada de debajo solo si es
            // el lector en páginas, que es quien abrió este RSVP con «Entrenar desde aquí». No navega.
            onStoppedAt = navController::handBackToPages,
            // «Seguir leyendo» desde ese resumen empieza otra tanda (D15): lo apuntado al parar ya no vale, y se
            // quita, para que salir sin parar la nueva no devuelva las páginas a la parada de antes. No navega.
            onNewSitting = navController::withdrawPagesReturn,
        )
    }
    // El lector en páginas (fase 11): un libro propio, a gusto y fuera de la medida. Dónde se paró el RSVP de
    // «Entrenar desde aquí» (G628) llega por el `SavedStateHandle` de **esta entrada**, que no es el que Hilt da
    // al ViewModel: la ruta lo pasa al lector en cuanto lo ve y lo quita para que no vuelva a aterrizar ahí.
    composable<BookReader> { entry ->
        val route = entry.toRoute<BookReader>()
        val returned by entry.savedStateHandle
            .getStateFlow<Bundle?>(PagesReturn.KEY, null)
            .collectAsStateWithLifecycle()
        BookReaderRoute(
            textId = route.textId,
            bodyOffset = route.bodyOffset,
            returned = returned?.let(PagesReturn::placeOf),
            onReturnHandled = { entry.savedStateHandle.remove<Bundle>(PagesReturn.KEY) },
            onExit = { navController.goBackFrom<BookReader>() },
            onTrainFromHere = navController::trainFromHere,
            onOpenQuiz = navController::openQuizOverPages,
        )
    }
    composable<Conventional> { entry ->
        val route = entry.toRoute<Conventional>()
        val origin = SessionOrigin.entries.firstOrNull { it.name == route.origin } ?: SessionOrigin.FREE
        ConventionalRoute(
            textId = route.textId,
            segmentId = route.segmentId,
            origin = origin,
            paced = route.paced,
            sessionId = route.sessionId,
            stepIndex = route.stepIndex,
            columns = route.columns,
            onExit = { navController.leaveStep<Conventional>() },
            // Igual que en el lector, y con el `purpose` del origen (SessionNavigation.kt).
            onMeasure = { sessionId -> navController.conventionalToQuestions(sessionId, origin) },
            onStepDone = backToHost,
        )
    }
    // El cierre de una sesión en tres pantallas (docs/02 §2.2 y §4): cuestionario → fatiga →
    // resumen. Cada una sustituye a la anterior en la pila, para que atrás desde cualquiera
    // vuelva a donde se empezó a leer y no a una medida que ya se hizo. Las preguntas de un paso no
    // cierran nada: vuelven al anfitrión, y atrás, al de debajo, que enseña el primer paso pendiente.
    composable<Comprehension> { entry ->
        val route = entry.toRoute<Comprehension>()
        ComprehensionRoute(
            onDone = { sessionId ->
                navController.navigate(Fatigue(sessionId)) { popUpTo<Comprehension> { inclusive = true } }
            },
            stepIndex = route.stepIndex,
            onStepDone = backToHost,
        )
    }
    composable<Fatigue> {
        FatigueRoute(
            onSaved = { sessionId ->
                navController.navigate(Adjustment(sessionId)) { popUpTo<Fatigue> { inclusive = true } }
            },
            // salir sin guardar: la sesión sigue cerrada, y su ajuste lo hará más tarde el barrido de
            // pendientes, sin la fatiga (ApplyPendingOutcomes dice cuándo corre)
            onExit = { navController.goBackFrom<Fatigue>() },
        )
    }
    composable<Adjustment> {
        AdjustmentRoute(
            onDone = { navController.goBackFrom<Adjustment>() },
            // «Ver detalle» de docs/07 §7.4: la entrada a las estadísticas, que estaban registradas desde
            // la fase 3 y sin nadie que las abriera (G293). Van encima del resumen: atrás vuelve aquí.
            onOpenStats = { navController.navigate(Stats(openSessions = true)) },
            // Una sonda de retención diferida que ya venció (docs/06 §7). Es la forma de llegar a ella
            // **sin** el aviso del sistema, que puede no llegar nunca si su permiso está denegado.
            onOpenProbe = { probeId -> navController.navigate(RetentionProbe(probeId)) },
        )
    }
    // El aviso del sistema abre esto, con `lectio://retention-probe/<id>`: el notificador de :data:sessions
    // construye esa URI y el manifiesto de :app registra su intent-filter, que es la única cosa de la
    // navegación que se nombra desde fuera de aquí. Salir no escribe nada y la sonda se queda pendiente,
    // así que «Terminar» y atrás hacen lo mismo.
    composable<RetentionProbe>(
        deepLinks = listOf(navDeepLink<RetentionProbe>(basePath = RETENTION_PROBE_DEEP_LINK)),
    ) {
        RetentionProbeRoute(onDone = { navController.goBackFrom<RetentionProbe>() })
    }
    // El cuestionario del libro (fase 9): no es un paso de nada ni cierra ninguna sesión, así que terminar,
    // salir sin entregar y atrás hacen lo mismo. Lo que le falta y se arregla en Ajustes —la función apagada,
    // sin dirección, con el aviso sin confirmar, una dirección que no responde como Ollama o un modelo que tu
    // PC no tiene— abre Ajustes encima: atrás vuelve al cuestionario, que se pone al día solo.
    composable<BookQuiz> {
        BookQuizRoute(
            onDone = { navController.goBackFrom<BookQuiz>() },
            onOpenSettings = { navController.navigate(Settings) },
        )
    }
    composable<Calibration>(deepLinks = listOf(navDeepLink<Calibration>(basePath = CALIBRATION_DEEP_LINK))) {
        CalibrationRoute(onExit = { navController.goBackFrom<Calibration>() })
    }
    composable<Settings> {
        SettingsRoute(
            onBack = { navController.goBackFrom<Settings>() },
            onOpenTimingCheck = { navController.navigate(Calibration) },
        )
    }
    composable<Train> {
        // «Entrenar» → el anfitrión de la sesión recién empezada (docs/02 §4). «Entrenar» se queda
        // debajo: el resumen, al terminar, vuelve aquí, donde el plan ya es el de la próxima.
        TrainRoute(
            onStartSession = navController::showSessionHost,
            onOpenLibrary = { navController.navigate(Library()) },
            onImportFile = { navController.navigate(ImportFile()) },
            onBack = { navController.goBackFrom<Train>() },
        )
    }
    composable<TrainingSession> {
        TrainingSessionRoute(
            onOpenStep = navController::openStep,
            // la sesión ya está cerrada: la fatiga sustituye al anfitrión, como al cuestionario libre
            onFinished = navController::hostToFatigue,
            onLeave = navController::leaveToHome,
        )
    }
    composable<Drills> {
        DrillsRoute(
            onOpenDrill = { type -> navController.navigate(DrillRun(type.name)) },
            onOpenWarmup = { navController.navigate(Warmup()) },
            // el texto continuo en dos columnas (docs/10 §119c): el modo 1 libre, que va a sus
            // preguntas, a la fatiga y al resumen, y al terminar vuelve aquí
            onOpenColumnsText = navController::openColumnsText,
            onBack = { navController.goBackFrom<Drills>() },
        )
    }
    // Una pasada o el calentamiento: libres, vuelven a la lista; como paso de una sesión, hechos vuelven a
    // un anfitrión nuevo, y abandonados, al de debajo, que vuelve a ofrecer el paso: un ejercicio
    // interrumpido no deja nada y se repite entero (docs/04 §8.1).
    composable<DrillRun> { entry ->
        val route = entry.toRoute<DrillRun>()
        DrillRunRoute(
            drillType = DrillType.valueOf(route.drillType),
            sessionId = route.sessionId,
            stepIndex = route.stepIndex,
            onExit = { navController.goBackFrom<DrillRun>() },
            onStepDone = backToHost,
        )
    }
    composable<Warmup> { entry ->
        val route = entry.toRoute<Warmup>()
        WarmupRoute(
            sessionId = route.sessionId,
            stepIndex = route.stepIndex,
            minutes = route.minutes,
            onExit = { navController.goBackFrom<Warmup>() },
            onStepDone = backToHost,
        )
    }
    composable<Stats> { entry ->
        val route = entry.toRoute<Stats>()
        StatsRoute(
            onBack = { navController.goBackFrom<Stats>() },
            initialTab = if (route.openSessions) StatsTab.SESSIONS else StatsTab.DASHBOARD,
        )
    }
    // Los tres destinos de la fase 8 (docs/08 §2–§3.2). La lista es de primer nivel y se abre desde el
    // inicio; el formulario y el informe cuelgan de ella.
    composable<Experiments> {
        ExperimentsRoute(
            onPreregister = { templateId -> navController.navigate(ExperimentSetup(templateId)) },
            onOpenRun = { runId -> navController.navigate(ExperimentRun(runId)) },
            // «Empezar la ronda» → el anfitrión de su sesión, como «Entrenar»: la lista se queda
            // debajo, y el resumen, al terminar, vuelve aquí, donde la tarjeta ya dice que la ronda
            // se hizo y cuándo vuelve la siguiente.
            onStartSession = navController::showSessionHost,
            onBack = { navController.goBackFrom<Experiments>() },
        )
    }
    // El experimento recién escrito **sustituye** al formulario: la fila nace bloqueada (docs/10 §129a),
    // así que atrás no puede volver a un formulario que ya escribió el suyo —volvería a ofrecer
    // «Empezar» sobre un experimento que existe, y la única respuesta posible sería la negativa de que
    // hay otro en curso—. Atrás desde el informe vuelve a la lista, que ya lo trae dentro.
    composable<ExperimentSetup> {
        SetupRoute(
            onPreregistered = { runId ->
                navController.navigate(ExperimentRun(runId)) { popUpTo<ExperimentSetup> { inclusive = true } }
            },
            onBack = { navController.goBackFrom<ExperimentSetup>() },
        )
    }
    // El experimento y su informe, en una sola pantalla (docs/09 §15). «Empezar la sesión N» → el
    // anfitrión de la sesión de la plaza, como «Entrenar»: el informe se queda debajo, y al terminar la
    // sesión se vuelve aquí, donde la plaza ya cuenta como hecha y la tabla la incluye.
    composable<ExperimentRun> {
        RunRoute(
            onStartSession = navController::showSessionHost,
            onBack = { navController.goBackFrom<ExperimentRun>() },
        )
    }
    // «Hacer la línea base» → el anfitrión de su sesión, como «Entrenar»: el perfil se queda debajo,
    // y el resumen, al terminar, vuelve aquí, donde la tarjeta ya dice lo que la sesión dejó.
    composable<Profile> {
        ProfileRoute(
            onBack = { navController.goBackFrom<Profile>() },
            onStartSession = navController::showSessionHost,
        )
    }
    // La fuerza (fase 12, StrengthNavigation.kt): dentro del grafo, para que LectioNavGraphTest vea sus rutas, y con
    // su enlace profundo solo si [debuggable] (G761).
    strengthGraph(navController, debuggable)
}

/*
 * Las entradas al lector y al modo 1 desde una pantalla de lista: el inicio, la ficha del texto y, al terminar
 * de importar o de pegar, la lectura de corrido. Viven aquí, fuera de las lambdas del grafo, por lo mismo que
 * las de SessionNavigation.kt: una lambda de un destino solo corre al pintar su pantalla, que pide Hilt, y
 * estas se prueban sin él sobre el grafo de verdad (`LectioNavGraphTest`).
 *
 * **Nunca hay dos lectores, ni con un doble toque** (docs/02 §4). Todas llevan `launchSingleTop`: el segundo
 * toque llega con el lector ya arriba —la pantalla de debajo sigue compuesta durante la transición— y
 * reutiliza esa entrada en vez de apilar otra, con su propio ViewModel y su propia sesión abierta. Es la
 * protección por construcción, no por temporización, como `showSessionHost` en el anfitrión y `goBackFrom`
 * hacia atrás. El ViewModel reutilizado no arranca dos veces: el `start` del lector y el del modo 1 salen si
 * ya arrancaron.
 *
 * **Dos toques distintos casi a la vez** —«Seguir leyendo» y «Retomar», o un trozo y su lectura guiada— caen
 * en el mismo caso: la entrada reutilizada se queda con los argumentos del **segundo**, pero el ViewModel ya
 * arrancó con los del primero, y es eso lo que se lee. Si el sistema mata el proceso, al restaurarlo la ruta
 * dice lo del segundo. Es un caso marginal, y se prefiere a dos lectores con dos sesiones abiertas. Entre el
 * lector y el modo 1, que son destinos distintos, `launchSingleTop` no protege: dos toques casi a la vez en
 * la ficha, uno para leer un trozo en el lector y otro para leerlo en el modo 1, dejarían uno encima del otro.
 *
 * El trozo siguiente desde el propio lector **no** pasa por aquí: tiene que ser una entrada nueva que sustituya
 * a la leída, sin `launchSingleTop` (el KDoc de `ReaderRoute` lo explica), y está en el grafo.
 */

/**
 * Un trozo concreto, trozo a trozo, con su resumen y sus preguntas al acabarlo: un trozo de la lista de la
 * ficha, «Repetir» y el «Seguir leyendo» de un curado. El lector encima, y atrás vuelve a donde se tocó.
 */
internal fun NavController.readChunk(
    textId: String,
    segmentId: String,
) {
    navigate(Reader(textId, segmentId)) { launchSingleTop = true }
}

/** «Retomar» una lectura libre desde el inicio; la de un texto propio sigue encadenando ([continuous]). */
internal fun NavController.resumeReading(
    sessionId: String,
    textId: String,
    continuous: Boolean,
) {
    navigate(Reader(textId, sessionId = sessionId, continuous = continuous)) { launchSingleTop = true }
}

/** La lectura guiada de un trozo desde la ficha: el lector con sus guías (docs/07 §2.2). */
internal fun NavController.readGuided(
    textId: String,
    segmentId: String,
) {
    navigate(Reader(textId, segmentId, guided = true)) { launchSingleTop = true }
}

/** El modo 1 libre sobre un trozo desde la ficha, con marcapasos o sin él (docs/07 §2.4, docs/10 §54d). */
internal fun NavController.readConventional(
    textId: String,
    segmentId: String,
    paced: Boolean,
) {
    navigate(Conventional(textId, segmentId, paced = paced)) { launchSingleTop = true }
}

/**
 * «Seguir leyendo» de corrido (fase 9) desde el inicio o la ficha: el lector encima, y atrás vuelve a donde se
 * tocó. Pide el lector **sin trozo**: de corrido lo elige el lector por el marcador del libro, y quien navega no
 * tiene que saber por dónde va.
 */
internal fun NavController.readContinuously(textId: String) {
    navigate(Reader(textId, continuous = true)) { launchSingleTop = true }
}

/**
 * Tras revisar un fichero importado (docs/05), a **leerlo de corrido**: es el recorrido del criterio 6 de
 * docs/08 §8 —importar un PDF y leerlo sin decidir a mano cuánto—. Lo importado es propio, y aun así quien
 * decide si encadena es el lector, que lo comprueba con el texto delante. Antes abría el primer trozo suelto,
 * con su resumen y sus preguntas al acabarlo, y el primer reparto de la fase no cambiaba esta llamada: el
 * recorrido que el criterio nombra se habría quedado sin hacer sin que nada fallara.
 *
 * La ficha del texto queda debajo y sustituye a las pantallas de importar: atrás desde el lector vuelve a
 * ella, donde están el lugar en el libro y los trozos, y desde ella al inicio.
 */
internal fun NavController.readImportedText(textId: String) {
    navigate(TextDetail(textId)) { popUpTo<Home>() }
    readContinuously(textId)
}

/**
 * Un texto recién pegado, **de corrido** como uno importado: el lector sustituye a la pantalla de pegar y
 * atrás vuelve al inicio. Si el texto ya estaba (mismo contenido), el marcador del libro dice por dónde sigue.
 */
internal fun NavController.readPastedText(textId: String) {
    navigate(Reader(textId, continuous = true)) { popUpTo<Home>() }
}

// La pantalla vacía de un destino sin módulo (`PendingScreen`) se fue con la fase 8: `Experiments` era el
// último que la usaba, y ya no queda ningún destino registrado sin su `:feature:*` (`NavHostWiringTest`,
// donde `WITHOUT_MODULE` está vacía). La cadena `common_screen_pending` sigue en :core:i18n, sin usar,
// para el próximo destino que se declare antes que su pantalla.

/**
 * El enlace del bloque de calibración (docs/timing-verification.md). **No tiene `<intent-filter>`** en el
 * manifiesto —solo lo tiene [RETENTION_PROBE_DEEP_LINK]—, así que el sistema no lo resuelve solo y un
 * `am start` sin componente no llega a ninguna parte: la orden nombra la Activity, y el NavHost lee el
 * enlace del Intent con que arranca. Para la compilación de publicación, la que se verifica:
 *
 * ```
 * adb shell am start -a android.intent.action.VIEW -d lectio://calibration \
 *     --activity-clear-task -n app.lectio.trainer/.MainActivity
 * ```
 *
 * La de depuración es otro paquete con la misma clase, así que `.MainActivity` no la encuentra: lleva
 * `-n app.lectio.trainer.debug/app.lectio.trainer.MainActivity`. Y `--activity-clear-task` no es opcional:
 * sin él, Navigation rearranca la Activity y el bloque empieza con un tirón.
 */
private const val CALIBRATION_DEEP_LINK = "lectio://calibration"

/**
 * La base del deep link de una sonda de retención diferida (docs/06 §7). Con el `probeId` obligatorio de
 * [RetentionProbe], la navegación tipada lo añade como segmento, así que la URI completa es
 * `lectio://retention-probe/<probeId>`.
 *
 * **La misma cadena vive en tres sitios, y ninguno puede leer la de otro:** aquí, en el
 * `<intent-filter>` del manifiesto de `app` —sin él el toque de la notificación no llega a la Activity,
 * porque una ruta tipada no tiene grafo XML que genere el filtro— y en `AndroidProbeNotifier.PROBE_DEEP_LINK`,
 * en `:data:sessions`, que construye el `PendingIntent` y está en otro módulo. Si cambia, cambia en los tres
 * o el aviso deja de abrir nada; lo que lo notaría es el deep link de `LectioNavGraphTest`.
 *
 * Es `internal` y no `private`, al contrario que el de la calibración, para que quien cablee algo dentro de
 * `:app` la use en vez de volver a escribirla.
 */
internal const val RETENTION_PROBE_DEEP_LINK = "lectio://retention-probe"
