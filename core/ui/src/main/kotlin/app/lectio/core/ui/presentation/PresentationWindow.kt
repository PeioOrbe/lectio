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

/**
 * Lo que la ventana tiene que hacer mientras se presenta y se mide (docs/02 §2.3): pantalla encendida,
 * barras ocultas —que una barra de navegación no desplace el ancla— y el modo de pantalla de mayor
 * refresco entre los de la misma resolución (hueco G8), que se devuelve al salir. Lo llevan el lector,
 * el modo 1 y la calibración mientras están en pantalla, y los ejercicios, que también miden un tiempo.
 */
@Composable
fun PresentationWindowEffects() {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val window = activity?.window ?: return@DisposableEffect onDispose {}
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = WindowCompat.getInsetsController(window, view)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        val previousMode = window.attributes.preferredDisplayModeId
        window.attributes = window.attributes.also { it.preferredDisplayModeId = highestRefreshMode(activity) }
        onDispose {
            window.attributes = window.attributes.also { it.preferredDisplayModeId = previousMode }
            insets.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
