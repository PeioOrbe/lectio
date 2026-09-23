package app.lectio.feature.drills

import app.lectio.core.model.DrillType

/** La lista de ejercicios (docs/07 §4–§5): los ocho con su nivel y su último umbral, y el calentamiento. */
sealed interface DrillsUiState {
    data object Loading : DrillsUiState

    /** El historial no se pudo leer: se dice, no se deja cargando (docs/07 §8). */
    data object Failed : DrillsUiState

    data class Ready(
        val field: List<DrillItem>,
        val processing: List<DrillItem>,
    ) : DrillsUiState
}

/**
 * Un ejercicio de la lista.
 *
 * @property levelName el nivel de su próxima pasada: A–G en el campo visual, el número en los demás.
 * @property last la última pasada que midió lo pedido, con el nivel en que se hizo: los umbrales de niveles
 *   distintos no se comparan, así que el número va con el suyo.
 * @property hasPasses hay alguna pasada, aunque ninguna cuente: entonces no es «sin pasadas».
 */
data class DrillItem(
    val type: DrillType,
    val levelName: String,
    val levelCount: Int,
    val stalled: Boolean,
    val last: LastPass?,
    val hasPasses: Boolean = last != null,
)

data class LastPass(
    val levelName: String,
    val threshold: ThresholdView,
)

sealed interface DrillsIntent {
    data class Open(val type: DrillType) : DrillsIntent

    data object OpenWarmup : DrillsIntent

    data object Back : DrillsIntent
}
