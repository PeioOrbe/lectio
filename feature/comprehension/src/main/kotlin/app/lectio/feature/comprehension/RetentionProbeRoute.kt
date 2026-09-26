package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta la pantalla de una sonda de retención diferida con su ViewModel. El `probeId` viaja en la ruta
 * `RetentionProbe` y lo lee el ViewModel del `SavedStateHandle`, que es lo que hace que sobreviva a que el
 * sistema mate el proceso a mitad de la prueba —lo normal en una sonda, que se abre desde un aviso y puede
 * quedarse abierta un rato—.
 *
 * [onDone] es «Terminar» desde cualquiera de los finales: la corrección, «sin medir», «ya la respondiste»,
 * «falta una fila» y un fallo. Los cinco vuelven al mismo sitio, porque una sonda no es un paso de nada: no
 * abre ninguna sesión, no cierra ninguna y no tiene anfitrión al que volver.
 *
 * Atrás no necesita nada propio. Salir sin responder **no escribe nada** y la sonda se queda pendiente, con
 * su `completedAt` nulo, que es lo que dice que nadie la ha respondido (docs/06 §7); se puede volver a
 * abrir, y al hacerlo sirve exactamente las mismas preguntas, porque resolverlas es determinista y guardar
 * el conjunto es idempotente.
 */
@Composable
fun RetentionProbeRoute(
    onDone: () -> Unit,
    viewModel: RetentionProbeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RetentionProbeScreen(state = state, onIntent = viewModel::onIntent, onDone = onDone)
}
