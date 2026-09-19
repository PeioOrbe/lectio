package app.lectio.trainer.navigation

import kotlinx.serialization.Serializable

// Destinos de docs/02 §4, con rutas tipadas (docs/10 §22a). Los que ya tienen módulo :feature:*
// son pantallas de verdad; el resto son pantallas vacías hasta la fase que los estrena.

@Serializable
data object Home

/** Importar texto: en la fase 1, pegarlo (docs/08 §8). */
@Serializable
data object Import

/** El lector, sobre un texto; con [sessionId] retoma una sesión abierta (docs/10 §103d). */
@Serializable
data class Reader(
    val textId: String,
    val sessionId: String? = null,
)

/** El bloque de calibración de docs/08 §7; también por el deep link `lectio://calibration`, que usa `/timing`. */
@Serializable
data object Calibration

@Serializable
data object Settings

@Serializable
data object Library

@Serializable
data object Train

@Serializable
data object Drills

@Serializable
data object Stats

@Serializable
data object Experiments

@Serializable
data object Profile
