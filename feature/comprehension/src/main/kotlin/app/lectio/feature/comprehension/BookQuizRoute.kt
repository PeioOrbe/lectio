package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta el cuestionario del libro con su ViewModel. El `textId` viaja en la ruta `BookQuiz` y lo lee el
 * ViewModel del `SavedStateHandle`, como el `chapterSegmentId` del cuestionario de un capítulo (fase 11, G595),
 * que no cambia nada aquí: la pantalla recibe de qué es ([BookQuizSubject]) junto con su estado.
 *
 * [onDone] es salir desde cualquier estado: la corrección, la espera, «no disponible» y un fallo. Los cuatro
 * vuelven al mismo sitio, porque el cuestionario no es un paso de nada: no abre ni cierra ninguna sesión.
 * [onOpenSettings] lleva a Ajustes cuando lo que falta se arregla allí —la función apagada, sin dirección,
 * con una dirección que no se admite o con el aviso sin confirmar— o con lo que se escribe allí: una dirección
 * que no responde como Ollama, o un modelo que tu PC no tiene y se puede cambiar por otro (R1).
 *
 * Atrás no necesita nada propio. Salir sin entregar **no escribe nada**: el cuestionario se queda empezado,
 * con su `completedAt` nulo, y al volver con el mismo alcance se retoma con las mismas preguntas.
 */
@Composable
fun BookQuizRoute(
    onDone: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: BookQuizViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val subject by viewModel.subject.collectAsStateWithLifecycle()
    BookQuizScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onDone = onDone,
        onOpenSettings = onOpenSettings,
        subject = subject,
    )
}
