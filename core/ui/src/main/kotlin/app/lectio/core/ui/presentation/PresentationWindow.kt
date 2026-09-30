package app.lectio.core.ui.presentation

import android.content.Context
import android.os.Build
import android.os.PowerManager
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
import app.lectio.domain.DeviceContext
import app.lectio.domain.PresentationGate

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
 */
@Composable
fun PresentationWindowEffects() {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val gate = PresentationGate.process
        gate.enter()
        val window = activity?.window ?: return@DisposableEffect onDispose { gate.exit() }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = WindowCompat.getInsetsController(window, view)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        val previousMode = window.attributes.preferredDisplayModeId
        window.attributes = window.attributes.also { it.preferredDisplayModeId = highestRefreshMode(activity) }
        onDispose {
            try {
                window.attributes = window.attributes.also { it.preferredDisplayModeId = previousMode }
                insets.show(WindowInsetsCompat.Type.systemBars())
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } finally {
                gate.exit()
            }
        }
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
 */
fun deviceContext(context: Context): DeviceContext {
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return DeviceContext(
        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
        appVersionCode = PackageInfoCompat.getLongVersionCode(info).toInt(),
        displayRefreshHz = ContextCompat.getDisplayOrDefault(context).mode.refreshRate,
        powerSaveActive = power.isPowerSaveMode,
    )
}
