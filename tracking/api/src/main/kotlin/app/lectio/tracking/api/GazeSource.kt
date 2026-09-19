package app.lectio.tracking.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Un punto de la pantalla, en píxeles. Es Kotlin puro: no es el `Offset` de Compose. */
data class GazePoint(
    val x: Float,
    val y: Float,
)

/** Una muestra de mirada. */
data class GazeSample(
    /** Instante en el reloj de `System.nanoTime`. */
    val timestampNanos: Long,
    val point: GazePoint,
    /** 0..1; lo que la fuente sepa de sí misma. */
    val confidence: Float,
)

data class CalibrationResult(
    val succeeded: Boolean,
    /** Error medio de la calibración, en píxeles, si se pudo estimar. */
    val meanErrorPx: Float?,
)

/**
 * Fuente de mirada (docs/08 §5.1). Definirla ahora cuesta media hora y evita reescribir el lector
 * en la fase 10. Todo lo que salga de aquí se marca como experimental hasta que se demuestre lo
 * contrario (docs/08 §5.3).
 */
interface GazeSource {
    val id: String
    val isExperimental: Boolean
    val nominalHz: Float

    suspend fun calibrate(points: List<GazePoint>): CalibrationResult

    fun samples(): Flow<GazeSample>

    fun stop()
}

/** La que se usa hasta la fase 10: no mira nada. */
object NoOpGazeSource : GazeSource {
    override val id: String = "NONE"
    override val isExperimental: Boolean = false
    override val nominalHz: Float = 0f

    override suspend fun calibrate(points: List<GazePoint>): CalibrationResult = CalibrationResult(false, null)

    override fun samples(): Flow<GazeSample> = emptyFlow()

    override fun stop() = Unit
}
