package app.lectio.trainer

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/**
 * **Los iconos de las barras del sistema siguen el tema de la app, no el del sistema** (docs/10 §108c).
 *
 * `enableEdgeToEdge()` sin argumentos decide si los iconos van claros u oscuros por el modo nocturno del
 * **sistema**, mientras que el tema fuera del lector lo decide `AppThemeMode` en Ajustes. Con «Oscuro» en
 * Ajustes y el sistema en claro, la barra de estado salía con iconos oscuros sobre el fondo oscuro de la
 * app, y al revés con «Claro» y el sistema en oscuro. Aquí se pasa la decisión de la app, [dark], a las
 * dos barras. Alto contraste cuenta como oscuro, igual que en [AppChrome].
 *
 * La barra de estado es transparente en los dos casos: la app dibuja detrás. La de navegación lleva los
 * mismos velos que pone androidx.activity por defecto ([LIGHT_SCRIM] y [DARK_SCRIM]), copiados porque los
 * suyos son privados; desde la API 29 el sistema impone su propio contraste y el velo no se ve.
 *
 * Se llama cada vez que cambia el tema (un `DisposableEffect` en [AppChrome]), y volver a llamar a
 * `enableEdgeToEdge` con lo mismo no cambia nada. El `enableEdgeToEdge()` de `onCreate` se queda para el
 * primer fotograma, antes de que Compose sepa qué tema toca.
 *
 * **Lo que no cubre**: en las pantallas que presentan —el lector, el modo 1, los ejercicios—,
 * `PresentationWindowEffects` (`:core:ui`) oculta las barras y al salir solo las vuelve a enseñar, sin
 * tocar su aspecto, así que reaparece el que fijó esto. Mientras tanto el aspecto sigue siendo el de la
 * app y no el del tema congelado del lector, y siempre que los dos no coincidan las barras que asoman al
 * deslizar llevan iconos que no contrastan. Lo normal es el caso de fábrica, el lector oscuro («oscuro
 * dentro») con la app en «Claro»: iconos oscuros sobre el fondo oscuro, que antes de este arreglo salían
 * bien por casualidad si el sistema estaba en oscuro. El otro sentido es el lector claro (el snapshot
 * congela LIGHT o SEPIA) con la app en oscuro. Las barras solo asoman un instante, y queda fuera de este
 * arreglo.
 */
internal fun ComponentActivity.applySystemBars(dark: Boolean) {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
        navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
    )
}

/** El velo claro de la barra de navegación que usa androidx.activity por defecto (ARGB e6FFFFFF). */
private const val LIGHT_SCRIM: Int = 0xE6FFFFFF.toInt()

/** El velo oscuro de la barra de navegación que usa androidx.activity por defecto (ARGB 801b1b1b). */
private const val DARK_SCRIM: Int = 0x801B1B1B.toInt()
