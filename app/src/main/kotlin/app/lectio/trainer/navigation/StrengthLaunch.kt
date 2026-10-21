package app.lectio.trainer.navigation

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavController
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.receiveAsFlow

/*
 * Cómo se llega a la sección de la fuerza **con la actividad ya viva** (fase 12, G704): lo que `MainActivity` hace con
 * un `Intent` que no la crea, en un fichero de la fuerza para que lo provisional se quite junto con la capa G (G707).
 *
 * El primer enlace, el que crea la actividad, lo resuelve el `NavHost` solo (`handleDeepLink`, con el enlace profundo
 * de [strengthGraph]). Los de después llegan por `onNewIntent` —el acceso directo lleva `FLAG_ACTIVITY_SINGLE_TOP`
 * (`StrengthShortcut`)— y la navegación no los mira: los pasa [StrengthLinks], y nunca con `handleDeepLink`, que con
 * `FLAG_ACTIVITY_NEW_TASK` rehace la tarea y destruye la actividad, y con ella las preguntas abiertas de «Sesión
 * terminada» (L6-2).
 */

/**
 * Si [intent] es el enlace de la sección: `ACTION_VIEW` con [STRENGTH_DEEP_LINK], el del acceso directo «Fuerza» y el
 * de `adb`. Quien llama mira además que la app sea depurable, como el enlace del grafo (G704).
 */
internal fun isStrengthLink(intent: Intent?): Boolean =
    intent != null && intent.action == Intent.ACTION_VIEW && intent.data?.toString() == STRENGTH_DEEP_LINK

/**
 * Si esta actividad la ha apilado el lanzador **encima de su propia tarea** (L6-3): no es la raíz de la tarea y llega
 * con `ACTION_MAIN` y `CATEGORY_LAUNCHER`. Pasa cuando la raíz de la tarea de Lectio es otro `Intent` —el enlace de la
 * sección, que la navegación convierte en la raíz al abrirla por el acceso directo—: Android no reconoce la tarea por
 * el icono y apila otra `MainActivity`, con su navegación desde el inicio, que tapa la de debajo. Con una grabación en
 * marcha, «Grabando» quedaría debajo, sin «Mantén pulsado para parar» y sin la pantalla encendida, y al apagarse la
 * pantalla Android le quitaría la cámara. La de encima se va sin pintar nada (`finish`), y se ve la de debajo como
 * estaba.
 */
internal fun isLauncherDuplicate(
    intent: Intent?,
    isTaskRoot: Boolean,
): Boolean = !isTaskRoot &&
    intent != null &&
    intent.action == Intent.ACTION_MAIN &&
    intent.hasCategory(Intent.CATEGORY_LAUNCHER)

/**
 * Fuerza, para un enlace que llega con la actividad viva (L6-2): encima de lo que haya y una sola
 * (`launchSingleTop`). Fuerza, al pasar a primer plano, ya lleva a «Grabando» si hay una grabación en curso.
 *
 * **Con la sección abierta no hace nada**: si Fuerza está en la pila, lo de arriba es de la sección —todo lo de la
 * sección cuelga de ella, y nada de ella lleva fuera—, y es lo que se ve al traer la tarea al frente. Navegar a Fuerza
 * con `launchSingleTop` no bastaría: solo mira la entrada de arriba, así que encima de «Grabando» apilaría otra Fuerza,
 * que al reanudarse apilaría otra «Grabando»; y desapilar hasta ella cerraría «Sesión terminada» con sus preguntas.
 */
internal fun NavController.openStrength() {
    // `getBackStackEntry` lanza si no está en la pila: es la forma pública de preguntarlo
    if (runCatching { getBackStackEntry<Strength>() }.isSuccess) return
    navigate(Strength) { launchSingleTop = true }
}

/**
 * Los enlaces de la sección que llegan con la actividad viva ([links], de `MainActivity.onNewIntent`), uno a uno a la
 * navegación, con [openStrength]. El canal es de la actividad: no se cierra al salir de la composición.
 */
@Composable
internal fun StrengthLinks(
    navController: NavController,
    links: ReceiveChannel<Unit>,
) {
    LaunchedEffect(navController, links) {
        links.receiveAsFlow().collect { navController.openStrength() }
    }
}
