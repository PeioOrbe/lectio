package app.lectio.trainer.navigation

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import app.lectio.feature.strength.DiscsRoute
import app.lectio.feature.strength.PairingRoute
import app.lectio.feature.strength.RecordingRoute
import app.lectio.feature.strength.SessionLogRoute
import app.lectio.feature.strength.SessionsRoute
import app.lectio.feature.strength.StoppedRoute
import app.lectio.feature.strength.StrengthPanelRoute
import app.lectio.feature.strength.StrengthRoute

/**
 * Los destinos de la fuerza (fase 12: los cuatro de la capa B, contrato de la capa B §6.2, G807, y los cuatro de la
 * capa E, G825), en un fichero propio al que `lectioGraph` llama: lo de la fuerza no se mezcla con LectioNavHost.kt,
 * que la fase 11 también toca (G763).
 *
 * - **Fuerza** se abre por su enlace profundo [STRENGTH_DEEP_LINK] **solo si [debuggable]** (G761). Sin la bandera el
 *   destino queda registrado y sin camino, que no importa: la de publicación no sale de esta rama antes de la capa G
 *   (G762), que quita esto y pone la entrada del inicio. `deepLinks` va el **primer** argumento de
 *   `composable<Strength>`, que es lo que `ReachableDestinationsTest` lee para darlo por alcanzable.
 * - **Grabando** va encima de Fuerza, una sola aunque «Grabar» llegue dos veces ([showRecording]); al acabar,
 *   **Sesión terminada la sustituye** ([recordingToStopped]): atrás no vuelve a una grabación que ya no graba.
 * - **Volver a Fuerza** desde Sesión terminada desapila hasta ella ([backToStrength]).
 * - **El PC** cuelga de Fuerza: atrás y «Guardar» vuelven a ella, que al pasar a primer plano pregunta al PC.
 * - **Lo que queda de las sesiones** (capa E): el panel, «Todas las sesiones» y los discos cuelgan de Fuerza, y el
 *   registro de una sesión, de la pantalla de su fila —Fuerza o «Todas las sesiones»—. Todos con `launchSingleTop`:
 *   un doble toque no apila dos, y el registro de otra sesión sustituye al de arriba en lugar de duplicarse
 *   ([showSessionLog]). Atrás vuelve a la de debajo.
 *
 * Por `adb`, nombrando la actividad, como la calibración:
 * `adb shell am start -a android.intent.action.VIEW -d lectio://strength --activity-clear-task
 * -n app.lectio.trainer.debug/app.lectio.trainer.MainActivity`. El manifiesto no declara el esquema.
 */
internal fun NavGraphBuilder.strengthGraph(
    navController: NavHostController,
    debuggable: Boolean,
) {
    composable<Strength>(
        deepLinks = if (debuggable) listOf(navDeepLink { uriPattern = STRENGTH_DEEP_LINK }) else emptyList(),
    ) {
        StrengthRoute(
            onBack = { navController.goBackFrom<Strength>() },
            onOpenPairing = { navController.navigate(StrengthPairing) { launchSingleTop = true } },
            onRecording = navController::showRecording,
            onOpenPanel = { navController.navigate(StrengthPanel) { launchSingleTop = true } },
            onOpenSessions = { navController.navigate(StrengthSessions) { launchSingleTop = true } },
            onOpenSession = navController::showSessionLog,
            onOpenDiscs = { navController.navigate(StrengthDiscs) { launchSingleTop = true } },
        )
    }
    composable<StrengthRecording> { entry ->
        RecordingRoute(
            sessionId = entry.toRoute<StrengthRecording>().sessionId,
            onEnded = navController::recordingToStopped,
        )
    }
    composable<StrengthStopped> { entry ->
        StoppedRoute(
            sessionId = entry.toRoute<StrengthStopped>().sessionId,
            onBackToStrength = navController::backToStrength,
        )
    }
    composable<StrengthPairing> {
        PairingRoute(
            onBack = { navController.goBackFrom<StrengthPairing>() },
            onSaved = { navController.goBackFrom<StrengthPairing>() },
        )
    }
    composable<StrengthSessions> {
        SessionsRoute(
            onBack = { navController.goBackFrom<StrengthSessions>() },
            onOpenSession = navController::showSessionLog,
        )
    }
    composable<StrengthSessionLog> { entry ->
        SessionLogRoute(
            sessionId = entry.toRoute<StrengthSessionLog>().sessionId,
            onBack = { navController.goBackFrom<StrengthSessionLog>() },
        )
    }
    composable<StrengthPanel> {
        StrengthPanelRoute(onBack = { navController.goBackFrom<StrengthPanel>() })
    }
    composable<StrengthDiscs> {
        DiscsRoute(onBack = { navController.goBackFrom<StrengthDiscs>() })
    }
}

/**
 * Al registro de [sessionId], encima de la pantalla de su fila. Si arriba ya hay uno —el mismo por un doble toque, u
 * otro abierto un instante antes—, **se quita y se abre uno nuevo**, y no se reutiliza: `launchSingleTop` solo
 * reutilizaría la entrada de arriba con los argumentos nuevos y su mismo ViewModel, que se ata a su sesión una sola vez
 * (`SessionLogViewModel.bind`) y seguiría enseñando la de antes.
 */
internal fun NavController.showSessionLog(sessionId: String) {
    navigate(StrengthSessionLog(sessionId)) {
        popUpTo<StrengthSessionLog> { inclusive = true }
        launchSingleTop = true
    }
}

/** A la grabación de [sessionId], encima de Fuerza; un segundo aviso de la misma reutiliza la entrada de arriba. */
internal fun NavController.showRecording(sessionId: String) {
    navigate(StrengthRecording(sessionId)) { launchSingleTop = true }
}

/**
 * «Sesión terminada» **sustituye** a la grabación: atrás desde ella vuelve a Fuerza. Un segundo aviso no apila otra:
 * la grabación ya no está que quitar, y la de arriba se reutiliza.
 */
internal fun NavController.recordingToStopped(sessionId: String) {
    navigate(StrengthStopped(sessionId)) {
        popUpTo<StrengthRecording> { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * «Volver a Fuerza»: desapila hasta ella. Si no hubiera nada que desapilar —ya está arriba, o no está en la pila, que
 * en una pila restaurada no debería pasar—, va a ella en lugar de Sesión terminada, sin apilar otra. Un doble toque cae
 * en el primer caso.
 */
internal fun NavController.backToStrength() {
    if (!popBackStack<Strength>(inclusive = false)) {
        navigate(Strength) {
            popUpTo<StrengthStopped> { inclusive = true }
            launchSingleTop = true
        }
    }
}

/** Si esta compilación es depurable: Lectio dev sí, la de publicación no (G761, docs/02 §7.3). */
internal val Context.isDebuggable: Boolean
    get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

/**
 * El enlace profundo de la sección, provisional (G761). Lo nombran el destino y el acceso directo
 * (`StrengthShortcut`), los dos de este paquete; el manifiesto no lo declara, porque el acceso directo apunta a la
 * propia actividad y `adb` la nombra.
 */
internal const val STRENGTH_DEEP_LINK = "lectio://strength"
