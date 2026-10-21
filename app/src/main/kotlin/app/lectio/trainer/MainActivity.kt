package app.lectio.trainer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.AppThemeMode
import app.lectio.trainer.navigation.LectioNavHost
import dagger.hilt.android.AndroidEntryPoint

/** La única Activity: todo lo demás son destinos de Navigation Compose (docs/02 §4). */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // para el primer fotograma, antes de Compose; luego manda applySystemBars con el tema de la app
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // lo compartido llega una vez: al recrear la Activity ya se abrió
        if (savedInstanceState == null) viewModel.offer(SharedContent.from(intent))
        setContent {
            val mode by viewModel.appThemeMode.collectAsStateWithLifecycle()
            val shared by viewModel.shared.collectAsStateWithLifecycle()
            AppChrome(activity = this@MainActivity, mode = mode) {
                LectioNavHost(
                    shared = shared,
                    onSharedOpened = viewModel::consumeShared,
                    sharedText = { viewModel.sharedText },
                    onSharedTextTaken = viewModel::clearSharedText,
                )
            }
        }
    }

    /** Compartir con Lectio mientras ya está abierta (docs/05 §2.4). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        viewModel.offer(SharedContent.from(intent))
    }
}

/**
 * **El tema de la app fuera del lector y el aspecto de las barras del sistema, con una sola decisión**
 * (docs/10 §108c): [mode] dice si la app va en oscuro, y eso mismo va a [LectioTheme] y a [applySystemBars],
 * así que los iconos de la barra de estado siguen al tema de Ajustes y no al modo nocturno del sistema.
 * Siempre con la paleta de las maquetas y nunca con los colores dinámicos del sistema (G638, docs/10 §113c).
 * Alto contraste cuenta como oscuro para las barras y lleva su propio esquema, blanco sobre negro.
 *
 * Sale de `setContent` para que se pueda probar sin Hilt ni la navegación (SystemBarsTest): si las barras
 * volvieran a decidirse por el sistema, o alto contraste dejara de contar como oscuro, el test lo ve.
 */
@Composable
internal fun AppChrome(
    activity: ComponentActivity,
    mode: AppThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = mode.isDark()
    DisposableEffect(activity, dark) {
        activity.applySystemBars(dark)
        onDispose {}
    }
    LectioTheme(
        darkTheme = dark,
        dynamicColor = false,
        highContrast = mode == AppThemeMode.HIGH_CONTRAST,
        content = content,
    )
}

/** El tema fuera del lector (docs/10 §108c): el del sistema por defecto; dentro del lector manda el snapshot. */
@Composable
private fun AppThemeMode.isDark(): Boolean = when (this) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK, AppThemeMode.HIGH_CONTRAST -> true
}
