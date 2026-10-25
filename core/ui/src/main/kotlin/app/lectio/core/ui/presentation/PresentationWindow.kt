package app.lectio.core.ui.presentation

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.Display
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
 *
 * Desde la fase 11 son **tres cuentas** por ventana y no una (G619): las barras, la pantalla encendida y el
 * modo de más refresco. Esta toma las tres, con la misma firma y la misma conducta de antes, y es la única
 * que toma la puerta; el lector cómodo ([ReadingWindowEffects]) toma solo las dos primeras. Con una sola
 * cuenta, o el RSVP que entra encima del lector cómodo («Entrenar desde aquí») se quedaba sin el modo alto
 * (G8), o el lector cómodo lo pedía sin presentar nada.
 */
@Composable
fun PresentationWindowEffects() {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val gate = PresentationGate.process
        gate.enter()
        val window = activity?.window ?: return@DisposableEffect onDispose { gate.exit() }
        PresentingWindows.holdScreenOn(window)
        PresentingWindows.holdImmersive(window, view)
        PresentingWindows.holdHighRefresh(window, activity)
        onDispose {
            try {
                PresentingWindows.releaseHighRefresh(window)
                PresentingWindows.releaseImmersive(window, view)
                PresentingWindows.releaseScreenOn(window)
            } finally {
                gate.exit()
            }
        }
    }
}

/**
 * La ventana del lector cómodo (G587, G619): las barras del sistema ocultas mientras está compuesto y, con
 * [keepScreenOn], la pantalla encendida. Quien lo lleva decide cuándo soltar la pantalla —el lector cómodo,
 * tras un rato sin tocar nada (G620)—, y entonces la apaga el sistema como a cualquier otra app.
 *
 * **No** toma la puerta de la presentación ([PresentationGate]) ni pide el modo de más refresco: leer en
 * páginas no presenta con la línea temporal ni mide con ella, así que la cola del PC puede trabajar mientras
 * (G606) y la pantalla se queda en el modo que tuviera. [PresentationWindowEffects] no cambia por esto (G587).
 *
 * Son **dos efectos** y no uno (ajuste 10): el de las barras, con clave en la ventana, y el de la pantalla,
 * con clave en [keepScreenOn]. Con uno solo con las dos claves, soltar la pantalla desharía y reharía
 * también el inmersivo, y la salida de la última que lo tenía enseñaría las barras un instante.
 *
 * Cuenta con las mismas cuentas por ventana que [PresentationWindowEffects] ([PresentingWindows]): si el
 * RSVP entra encima o sale, cada cosa la deshace la última pantalla que la tenía, sea cual sea.
 */
@Composable
fun ReadingWindowEffects(keepScreenOn: Boolean) {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val window = activity?.window ?: return@DisposableEffect onDispose {}
        PresentingWindows.holdImmersive(window, view)
        onDispose { PresentingWindows.releaseImmersive(window, view) }
    }
    DisposableEffect(activity, keepScreenOn) {
        val window = activity?.window?.takeIf { keepScreenOn } ?: return@DisposableEffect onDispose {}
        PresentingWindows.holdScreenOn(window)
        onDispose { PresentingWindows.releaseScreenOn(window) }
    }
}

/**
 * Cuántas pantallas tienen pedida cada cosa de la ventana —las barras ocultas, la pantalla encendida y el
 * modo de más refresco (G619)—, y el modo que la ventana tenía antes de que lo pidiera la primera: lo que
 * se repone al soltarlo la última (R7). Cada cuenta va por su lado: la primera que la sube le hace a la
 * ventana lo suyo y la última que la baja lo deshace, sin tocar las otras dos. Solo lo tocan los efectos
 * de Compose, que corren en el hilo principal, así que no lleva cerrojo.
 *
 * Las claves son débiles: una ventana que se destruye con una cuenta pendiente —no debería pasar, porque
 * la composición se desecha antes y cada salida baja la cuenta— no se queda retenida aquí. Un cambio de
 * configuración recrea la actividad y trae otra ventana, que empieza sus propias cuentas.
 */
internal object PresentingWindows {
    /** Lo de una ventana: sus tres cuentas y el modo que tenía antes de la primera que pidió el alto. */
    private class Held {
        var immersive = 0
        var screenOn = 0
        var highRefresh = 0
        var previousMode = 0

        val idle: Boolean get() = immersive == 0 && screenOn == 0 && highRefresh == 0
    }

    private val held = WeakHashMap<Window, Held>()

    /**
     * Lo que se le hace a la ventana. Solo lo cambia un test (`ReadingWindowEffectsTest`), por uno que
     * además apunta qué se hizo y en qué orden: en Robolectric no hay forma fiable de leer si las barras
     * están a la vista, y lo que hay que ver es que soltar la pantalla no las enseña ni un instante, que el
     * estado final no diría.
     */
    var actions: WindowActions = AndroidWindowActions

    /** Una pantalla más que quiere las barras ocultas en [window]; solo la primera las oculta. */
    fun holdImmersive(
        window: Window,
        view: View,
    ) {
        val h = heldBy(window)
        h.immersive += 1
        if (h.immersive == 1) actions.hideBars(window, view)
    }

    /** Una menos; la última las enseña. */
    fun releaseImmersive(
        window: Window,
        view: View,
    ) {
        val h = held[window]?.takeIf { it.immersive > 0 } ?: return
        h.immersive -= 1
        if (h.immersive == 0) actions.showBars(window, view)
        forgetIfIdle(window, h)
    }

    /** Una pantalla más que quiere la pantalla encendida; solo la primera la enciende. */
    fun holdScreenOn(window: Window) {
        val h = heldBy(window)
        h.screenOn += 1
        if (h.screenOn == 1) actions.keepScreenOn(window, on = true)
    }

    /** Una menos; la última deja que se apague. */
    fun releaseScreenOn(window: Window) {
        val h = held[window]?.takeIf { it.screenOn > 0 } ?: return
        h.screenOn -= 1
        if (h.screenOn == 0) actions.keepScreenOn(window, on = false)
        forgetIfIdle(window, h)
    }

    /** Una pantalla más que presenta y quiere el modo alto; la primera guarda el de antes y lo pide. */
    fun holdHighRefresh(
        window: Window,
        context: Context,
    ) {
        val h = heldBy(window)
        h.highRefresh += 1
        if (h.highRefresh == 1) {
            h.previousMode = window.attributes.preferredDisplayModeId
            actions.preferMode(window, highestRefreshMode(context))
        }
    }

    /** Una menos; la última repone el modo que había antes de la primera. */
    fun releaseHighRefresh(window: Window) {
        val h = held[window]?.takeIf { it.highRefresh > 0 } ?: return
        h.highRefresh -= 1
        if (h.highRefresh == 0) actions.preferMode(window, h.previousMode)
        forgetIfIdle(window, h)
    }

    private fun heldBy(window: Window): Held = held.getOrPut(window) { Held() }

    private fun forgetIfIdle(
        window: Window,
        h: Held,
    ) {
        if (h.idle) held.remove(window)
    }
}

/** Lo que [PresentingWindows] le hace a una ventana, una cosa por llamada. */
internal interface WindowActions {
    fun hideBars(
        window: Window,
        view: View,
    )

    fun showBars(
        window: Window,
        view: View,
    )

    fun keepScreenOn(
        window: Window,
        on: Boolean,
    )

    fun preferMode(
        window: Window,
        modeId: Int,
    )
}

/** Lo de verdad: las barras por `WindowInsetsControllerCompat`, la pantalla por su bandera y el modo preferido. */
internal object AndroidWindowActions : WindowActions {
    override fun hideBars(
        window: Window,
        view: View,
    ) {
        val insets = WindowCompat.getInsetsController(window, view)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun showBars(
        window: Window,
        view: View,
    ) {
        WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
    }

    override fun keepScreenOn(
        window: Window,
        on: Boolean,
    ) {
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun preferMode(
        window: Window,
        modeId: Int,
    ) {
        window.attributes = window.attributes.also { it.preferredDisplayModeId = modeId }
    }
}

/** El modo de más refresco de la pantalla de [context], elegido por [highestRefreshModeId]. */
private fun highestRefreshMode(context: Context): Int {
    val display = ContextCompat.getDisplayOrDefault(context)
    fun Display.Mode.spec() = DisplayModeSpec(modeId, physicalWidth, physicalHeight, refreshRate)
    return highestRefreshModeId(display.mode.spec(), display.supportedModes.map { it.spec() })
}

/** Lo que [highestRefreshModeId] mira de un `Display.Mode`, que no se puede construir fuera de Android. */
internal data class DisplayModeSpec(
    val id: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
)

/**
 * El modo con más refresco entre los de la misma resolución que [current]; 0 si no hay ninguno.
 *
 * **Se pide aunque ya sea el actual** (G933). `Display.getMode()` dice el modo base, no el que pinta el
 * panel: en una pantalla de refresco variable (la SM-X620: 90, 60, 48 y 30 Hz) el modo «actual» es el de
 * 90 mientras el panel baja a 30 con la imagen quieta, que es lo que hace una palabra entre dos cambios.
 * Sin modo pedido, la ventana deja al sistema el rango entero y el reloj de fotogramas va a 30 Hz con
 * `frameNanos` de 90: todas las lecturas salían de 2 a 3 fotogramas tarde y fuera del análisis.
 */
internal fun highestRefreshModeId(
    current: DisplayModeSpec,
    supported: List<DisplayModeSpec>,
): Int = supported
    .filter { it.width == current.width && it.height == current.height }
    .maxByOrNull { it.refreshRate }
    ?.id ?: 0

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
