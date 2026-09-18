package app.lectio.trainer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.trainer.navigation.LectioNavHost
import dagger.hilt.android.AndroidEntryPoint

/** La única Activity: todo lo demás son destinos de Navigation Compose (docs/02 §4). */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LectioTheme {
                LectioNavHost()
            }
        }
    }
}
