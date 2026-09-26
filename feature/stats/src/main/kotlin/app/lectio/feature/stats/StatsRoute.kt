package app.lectio.feature.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación del panel y de las estadísticas (destino `Stats`, docs/02 §4).
 *
 * **La curva de olvido se vuelve a pedir cada vez que la pantalla pasa a primer plano**, como la línea base
 * del perfil y el plan de «Entrenar». No es una elección de estilo: el censo de las dos ventanas diferidas
 * cuenta **citas ya vencidas** (`LoadRetentionCard`), así que un instante fijado al suscribirse envejecería
 * sin que la consulta se volviera a ejecutar y las citas de hoy aparecerían como omitidas tarde. Todo lo
 * demás del panel es un `Flow` y está al día por su cuenta.
 *
 * @param initialTab **con qué mitad se abre, que lo dice el destino y no la pantalla**: la pantalla tiene dos
 *   entradas y no preguntan lo mismo. «Ver detalle» del resumen (docs/07 §7.4) pide el detalle de **esa**
 *   sesión y abre [StatsTab.SESSIONS]; la entrada del inicio abre el panel, que es el agregado. Mientras el
 *   destino no lo dijera, «Ver detalle» contestaba con el panel del grupo con más observaciones, que no es la
 *   sesión por la que se preguntó. Se pasa **una vez** ([StatsViewModel.openAt]): después manda la pestaña
 *   que toque el lector, y una rotación no lo devuelve a la de partida.
 */
@Composable
fun StatsRoute(
    onBack: () -> Unit,
    initialTab: StatsTab = StatsTab.DASHBOARD,
    viewModel: StatsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel, initialTab) { viewModel.openAt(initialTab) }
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshRetention()
        onPauseOrDispose { }
    }
    StatsScreen(state = state, onIntent = viewModel::onIntent, onBack = onBack)
}
