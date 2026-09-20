package app.lectio.trainer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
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
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // lo compartido llega una vez: al recrear la Activity ya se abrió
        if (savedInstanceState == null) viewModel.offer(SharedContent.from(intent))
        setContent {
            val mode by viewModel.appThemeMode.collectAsStateWithLifecycle()
            val shared by viewModel.shared.collectAsStateWithLifecycle()
            // alto contraste fuera del lector: el esquema oscuro fijo, sin colores dinámicos del sistema
            LectioTheme(darkTheme = mode.isDark(), dynamicColor = mode != AppThemeMode.HIGH_CONTRAST) {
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

/** El tema fuera del lector (docs/10 §108c): el del sistema por defecto; dentro del lector manda el snapshot. */
@Composable
private fun AppThemeMode.isDark(): Boolean = when (this) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK, AppThemeMode.HIGH_CONTRAST -> true
}
