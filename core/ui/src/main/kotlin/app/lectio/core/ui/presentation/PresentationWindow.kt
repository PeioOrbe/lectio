package app.lectio.core.ui.presentation

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.lectio.core.model.DeviceModel
import app.lectio.domain.DeviceContext
import app.lectio.domain.PresentationGate
import java.util.WeakHashMap

/**
 * Lo que la ventana tiene que hacer mientras se presenta y se mide (docs/02 §2.3): pantalla encendida,
 * barras ocultas —que una barra de navegación no desplace el ancla— y el modo de pantalla de mayor
 * refresco entre los de la misma resolución (hueco G8), que se devuelve al salir. Lo llevan el lector,
 * el modo 1 y la calibración mientras están en pantalla, y los ejercicios, que también miden un tiempo.
 *
 * Y sostiene la puerta de la presentación (fase 9, [PresentationGate]): mientras está compuesto,
 * [PresentationGate.process] cuenta una pantalla más que presenta, y la cola del modelo de lenguaje no
 * empieza ninguna llamada hasta que sale la última (docs/08 §8, criterio 3). Se sostiene aquí y no en
 * los ViewModels porque esto ya lo llevan **todas** las pantallas que miden un tiempo —el lector con su
 * calibración y su resumen, el de la tanda incluido, el modo 1, los ejercicios y el calentamiento—: así
 * ninguna puede olvidarse de tomarla, y el lector no sabe que hay una cola. El cuestionario inmediato
 * no presenta y no la toma.
 *
 * [PresentationGate.enter] va **antes** de mirar la ventana: sin actividad no hay nada que hacerle a la
 * ventana, pero se sigue presentando y midiendo, y lo que el modelo le quitara a la línea temporal se
 * anotaría igual como un fallo de timing. [PresentationGate.exit] va en las dos salidas, y en la de la
 * ventana dentro de un `finally`: una puerta que se queda ocupada deja la cola parada para siempre sin
 * que nada falle.
 *
 * **La ventana cuenta como la puerta** ([PresentingWindows], R7): dos pantallas que presentan pueden estar
 * compuestas a la vez en la misma ventana —«Siguiente trozo» navega de un lector a otro, y el fundido de
 * la navegación deja los dos en pantalla—, y el efecto del que entra corre **antes** que la salida del que
 * se va. Si cada una guardara y repusiera la ventana por su cuenta, la que sale le quitaría a la que sigue
 * la pantalla encendida, las barras ocultas y el modo de más refresco en plena cuenta atrás, y la que entra
 * guardaría como «el de antes» el modo alto de la otra y lo dejaría pedido fuera del lector. Por eso lo
 * hace la **primera** que entra en una ventana —guarda el modo que había, oculta las barras, enciende la
 * pantalla y pide el modo alto— y lo deshace la **última** que sale; las de en medio no la tocan.
 */
@Composable
fun PresentationWindowEffects() {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val gate = PresentationGate.process
        gate.enter()
        val window = activity?.window ?: return@DisposableEffect onDispose { gate.exit() }
        PresentingWindows.enter(window, view, activity)
        onDispose {
            try {
                PresentingWindows.exit(window, view)
            } finally {
                gate.exit()
            }
        }
    }
}

/**
 * Cuántas pantallas que presentan tiene compuestas cada ventana, y el modo de pantalla que la ventana
 * tenía antes de la primera: lo que [PresentationWindowEffects] repone al salir la última (R7). Solo lo
 * tocan los efectos de Compose, que corren en el hilo principal, así que no lleva cerrojo.
 *
 * Las claves son débiles: una ventana que se destruye con una cuenta pendiente —no debería pasar, porque
 * la composición se desecha antes y cada salida baja la cuenta— no se queda retenida aquí. Un cambio de
 * configuración recrea la actividad y trae otra ventana, que empieza su propia cuenta.
 */
private object PresentingWindows {
    /** Lo de una ventana: el modo que tenía antes de la primera pantalla y cuántas presentan ahora. */
    private class Held(val previousMode: Int) {
        var count = 1
    }

    private val held = WeakHashMap<Window, Held>()

    /** Una pantalla más que presenta en [window]; solo la primera le hace algo a la ventana. */
    fun enter(
        window: Window,
        view: View,
        context: Context,
    ) {
        val already = held[window]
        if (already != null) {
            already.count += 1
            return
        }
        held[window] = Held(previousMode = window.attributes.preferredDisplayModeId)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = WindowCompat.getInsetsController(window, view)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        window.attributes = window.attributes.also { it.preferredDisplayModeId = highestRefreshMode(context) }
    }

    /** Una menos en [window]; la última repone el modo de antes, enseña las barras y deja apagarse la pantalla. */
    fun exit(
        window: Window,
        view: View,
    ) {
        val h = held[window] ?: return
        h.count -= 1
        if (h.count > 0) return
        held.remove(window)
        window.attributes = window.attributes.also { it.preferredDisplayModeId = h.previousMode }
        WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

/** El modo con más refresco entre los de la misma resolución que el actual; 0 si no hay otro. */
private fun highestRefreshMode(context: Context): Int {
    val display = ContextCompat.getDisplayOrDefault(context)
    val current = display.mode
    return display.supportedModes
        .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        .maxByOrNull { it.refreshRate }
        ?.takeIf { it.refreshRate > current.refreshRate }
        ?.modeId ?: 0
}

/**
 * El dispositivo tal como está ahora (docs/03 §2.3). Lo comparten todo lo que abre una sesión o guarda
 * una medida —el lector, el modo 1, los ejercicios—: todas las filas tienen que describir la misma
 * máquina de la misma manera, y el refresco es el que da el periodo de fotograma (`frameNanosOf`).
 *
 * El modelo sale de [DeviceModel.of], la misma función con la que el importador nombra este móvil al
 * restaurar: con dos formatos, restaurar en el mismo móvil avisaba de otro dispositivo (docs/10 §25d).
 */
fun deviceContext(context: Context): DeviceContext {
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return DeviceContext(
        deviceModel = DeviceModel.of(Build.MANUFACTURER, Build.MODEL),
        appVersionCode = installedVersionCode(context),
        displayRefreshHz = ContextCompat.getDisplayOrDefault(context).mode.refreshRate,
        powerSaveActive = power.isPowerSaveMode,
    )
}

/**
 * El `versionCode` de la app que corre (docs/02 §7.2): el que [deviceContext] da a cada sesión que se abre
 * y con el que `SessionLifecycle` decide que una sesión abierta con otro ya no se retoma. Las dos leen de
 * aquí para que no puedan discrepar.
 */
fun installedVersionCode(context: Context): Int {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return PackageInfoCompat.getLongVersionCode(info).toInt()
}
