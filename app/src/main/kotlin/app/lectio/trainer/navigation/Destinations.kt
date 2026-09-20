package app.lectio.trainer.navigation

import kotlinx.serialization.Serializable

// Destinos de docs/02 §4, con rutas tipadas (docs/10 §22a). Los que ya tienen módulo :feature:*
// son pantallas de verdad; el resto son pantallas vacías hasta la fase que los estrena.

@Serializable
data object Home

/**
 * Pegar un texto (docs/08 §8, fase 1). Con [shared], el texto que otra app compartió con Lectio
 * (docs/05 §2.4), que espera en `MainViewModel`: no viaja en la ruta.
 */
@Serializable
data class Import(val shared: Boolean = false)

/**
 * Importar un fichero (docs/05, fase 2): PDF, TXT o Markdown, con su revisión. Sin [uri] se abre el
 * selector del sistema; con ella, el fichero que otra app compartió.
 */
@Serializable
data class ImportFile(val uri: String? = null)

/** La ficha de un texto: capítulos, trozos, seguir o repetir (docs/10 §70d). */
@Serializable
data class TextDetail(val textId: String)

/**
 * El lector, sobre un trozo de un texto (fase 2: se lee por trozos, docs/05 §5); con [sessionId]
 * retoma una sesión abierta (docs/10 §103d), con su trozo.
 */
@Serializable
data class Reader(
    val textId: String,
    val segmentId: String? = null,
    val sessionId: String? = null,
)

/**
 * El cuestionario de comprensión de una sesión ya cerrada (docs/07 §5).
 *
 * [purpose] es el de docs/06 §1 por su nombre, y decide qué generadores son admisibles: entrenar
 * acepta lo que haya, y una línea base o un experimento **solo** corpus curado sin usar. Viaja por
 * la navegación y no por un ajuste para que no se pueda cambiar a mitad de una medida.
 */
@Serializable
data class Comprehension(
    val sessionId: String,
    val blockId: String? = null,
    val purpose: String = "TRAINING",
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
