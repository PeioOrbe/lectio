package app.lectio.feature.strength

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de los discos y el peso corporal (destino `StrengthDiscs`; fase 12, capa E, G825, y capa C2a).
 * Cuelga de Fuerza, y atrás ([onBack]) vuelve a ella.
 *
 * **Atrás deshace primero lo abierto**: «Editar», y si no hay nada abierto, sale.
 *
 * Desde la capa C2a no pide la cámara ni pinta ningún encuadre: el PC lee la carga por el grosor de los discos, con sus
 * medidas, y el color ya no se fotografía. El permiso y el encuadre siguen siendo de Fuerza.
 */
@Composable
fun DiscsRoute(
    onBack: () -> Unit,
    viewModel: DiscsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val back = {
        val undo = state.undo
        if (undo != null) viewModel.onIntent(undo) else onBack()
    }
    BackHandler(enabled = state.undo != null) { back() }

    DiscsScreen(
        state = state,
        onIntent = { intent ->
            when (intent) {
                DiscsIntent.Back -> back()
                else -> viewModel.onIntent(intent)
            }
        },
    )
}
