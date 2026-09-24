package app.lectio.trainer.navigation

import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.domain.StepDestination
import kotlin.math.roundToInt

/**
 * De un paso pendiente de una sesión con plan a la ruta de la pantalla que lo hace (docs/fase-6-diseno.md
 * §4). Sin estado: lo prueba `StepRoutesTest`. Todas llevan la sesión y el paso, que es lo que hace que la
 * pantalla trabaje sobre ese paso y, al terminar, no cierre la sesión sino que vuelva al anfitrión.
 *
 * - **El calentamiento**, con sus minutos del plan: 2 en la completa, 1 en la corta (docs/10 §120 b+d).
 * - **Un ejercicio**, por su tipo.
 * - **Unas preguntas**, el cuestionario sobre ese paso: el paso decide para qué se pregunta, así que
 *   `purpose` se queda en el de siempre.
 * - **Una lectura**, por el modo del paso, que es el que se presenta (sale de su configuración congelada):
 *   el modo 1, con o sin marcapasos, y en dos columnas si el paso es de columnas, en `Conventional`; los
 *   demás en el lector, con el modo 5 como `guided`. El texto y el trozo van en la ruta porque la ruta los
 *   pide, pero con el paso los vuelve a leer la pantalla: manda lo guardado.
 */
internal object StepRoutes {
    /** La ruta de [destination]. */
    fun of(destination: StepDestination): Any {
        val step = destination.step
        return when (destination) {
            is StepDestination.Warmup -> Warmup(
                sessionId = step.sessionId,
                stepIndex = step.stepIndex,
                minutes = warmupMinutes(step.plannedMillis),
            )

            is StepDestination.Drill -> DrillRun(
                drillType = destination.drillType.name,
                sessionId = step.sessionId,
                stepIndex = step.stepIndex,
            )

            is StepDestination.Questions -> Comprehension(sessionId = step.sessionId, stepIndex = step.stepIndex)

            is StepDestination.Reading -> reading(destination)
        }
    }

    private fun reading(destination: StepDestination.Reading): Any {
        val step = destination.step
        return when (destination.mode) {
            ReadingMode.CONVENTIONAL, ReadingMode.CONVENTIONAL_PACED -> Conventional(
                textId = destination.textId,
                segmentId = destination.segmentId,
                paced = destination.mode == ReadingMode.CONVENTIONAL_PACED,
                sessionId = step.sessionId,
                stepIndex = step.stepIndex,
                columns = if (step.kind == BlockKind.COLUMNS) TWO_COLUMNS else 1,
            )

            else -> Reader(
                textId = destination.textId,
                segmentId = destination.segmentId,
                sessionId = step.sessionId,
                guided = destination.mode == ReadingMode.GUIDED_FIXATIONS,
                stepIndex = step.stepIndex,
            )
        }
    }

    /**
     * Los minutos del calentamiento, los del plan redondeados y nunca menos de uno: `Warmup` no admite un
     * calentamiento sin minutos, y un paso migrado o sin minutos (0) hace el de un minuto.
     */
    fun warmupMinutes(plannedMillis: Long): Int = (plannedMillis / MILLIS_PER_MINUTE).roundToInt().coerceAtLeast(1)

    /** El texto continuo en dos columnas (docs/10 §119c). */
    const val TWO_COLUMNS = 2

    private const val MILLIS_PER_MINUTE = 60_000.0
}
