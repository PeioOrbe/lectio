package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta la pantalla con su ViewModel. Los argumentos —`sessionId`, `blockId`, `purpose` y
 * `stepIndex`— los lee el ViewModel del `SavedStateHandle`, que es lo que hace que sobrevivan a que el
 * sistema mate el proceso a mitad de un cuestionario.
 *
 * [onDone] recibe el `sessionId` porque lo que sigue es la fatiga y después el resumen de esa
 * sesión (docs/02 §4), tanto desde la corrección como desde «sin medir»: una sesión sin comprensión
 * también rellena la fatiga y pasa por el ajuste, que dirá que no había base para mover nada.
 *
 * Con un paso es el cuestionario de un paso de una sesión con plan (docs/fase-6-diseno.md §4), y al
 * terminar, desde la corrección, desde «sin medir» o desde un fallo, llama a [onStepDone] y no a [onDone]:
 * la sesión sigue abierta y el anfitrión sigue con el paso siguiente, o vuelve a ofrecer este si falló.
 * **Lo decide el `stepIndex` del ViewModel**, que es el que hace que trabaje sobre el paso; [stepIndex], el
 * de la ruta, es el mismo, y basta con que uno de los dos lo diga para volver al anfitrión: si la navegación
 * dejara de pasarlo, las preguntas de un paso irían a la fatiga con la sesión abierta. Volver al anfitrión
 * siempre es seguro, porque pregunta a la base. Atrás no necesita nada propio: debajo está el anfitrión, que
 * vuelve a preguntar a la base qué paso toca, y la lectura por la que se pregunta ya no está en la pila.
 */
@Composable
fun ComprehensionRoute(
    onDone: (sessionId: String) -> Unit,
    stepIndex: Int? = null,
    onStepDone: (sessionId: String) -> Unit = {},
    viewModel: ComprehensionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val step = viewModel.stepIndex ?: stepIndex
    ComprehensionScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onDone = { if (step != null) onStepDone(viewModel.sessionId) else onDone(viewModel.sessionId) },
    )
}
