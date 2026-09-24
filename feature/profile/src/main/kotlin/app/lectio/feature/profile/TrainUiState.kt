package app.lectio.feature.profile

import app.lectio.core.model.TextGenre
import app.lectio.domain.TextRequirement
import app.lectio.engine.adaptive.LevelDefinition

/*
 * «Entrenar» (docs/02 §4, el «SessionPlan»; docs/07 §6 y §7): el plan de la próxima sesión del
 * programa en valores de presentación. Hasta la capa F es un solo bloque en el modo 5.
 */

/** «Capítulo 3 · trozo 2 de 5» o «Trozo 2 de 12» (docs/05 §5), como en el lector y en el inicio. */
data class ChunkLabel(
    /** El título del capítulo; vacío en un texto sin títulos (docs/10 §65b). */
    val chapter: String,
    /** Desde 1. */
    val number: Int,
    val of: Int,
)

sealed interface TrainUiState {
    data object Loading : TrainUiState

    /**
     * Hay texto: el nivel y su palanca, el modo 5 con la guía del nivel y las fijaciones por renglón
     * de las preferencias, el texto y su trozo (o el texto completo, de un solo trozo, con sus
     * palabras), y el WPM de partida con su procedencia. El WPM es una consigna, no un resultado
     * (docs/10 §179a).
     *
     * @property segmentId el trozo que abre «Empezar»: en un texto completo, su único trozo.
     * @property chunk la posición del trozo; null en un texto completo, que se enseña como tal.
     * @property groupsPending la palanca del nivel son los grupos, y esta sesión no la aplica
     *   (`programAppliesLever`): se dice, con lo que sí aplica.
     * @property startFromAdaptive lo fijó el adaptativo del bucket; si no, es el WPM inicial de los ajustes.
     * @property probe la sesión es un sondeo (docs/04 §6.5): por encima de la velocidad sostenible, a propósito.
     */
    @Suppress("LongParameterList") // es un contenedor: todo lo que la pantalla enseña del plan, de una vez
    data class Ready(
        val level: LevelDefinition,
        val textId: String,
        val title: String,
        val genre: TextGenre,
        val segmentId: String,
        val chunk: ChunkLabel?,
        val wordCount: Int,
        val fixationsPerLine: Int,
        val startWpm: Int,
        val startFromAdaptive: Boolean,
        val probe: Boolean,
        val groupsPending: Boolean = false,
    ) : TrainUiState

    /** No hay texto que cumpla: el requisito y las salidas para conseguirlo. */
    data class NoText(
        val level: LevelDefinition,
        val requirement: TextRequirement,
        val groupsPending: Boolean = false,
    ) : TrainUiState

    /**
     * No se pudo preparar el plan: se dice en lugar de quedarse cargando (docs/07 §8). Sin el
     * mensaje de la excepción, que va al registro: no está traducido ni es para quien lee.
     */
    data object Failed : TrainUiState
}

sealed interface TrainIntent {
    /** «Empezar»: abre el lector con el nivel (`Reader(levelId)`). */
    data object Start : TrainIntent

    data object OpenLibrary : TrainIntent

    data object ImportFile : TrainIntent

    data object Back : TrainIntent
}
