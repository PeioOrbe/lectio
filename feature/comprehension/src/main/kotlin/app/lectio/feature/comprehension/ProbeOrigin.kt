package app.lectio.feature.comprehension

import android.util.Log
import app.lectio.domain.ClosedReading
import app.lectio.domain.RetentionPlan
import app.lectio.domain.ScheduleRetentionOnClose
import app.lectio.domain.TextRepository
import java.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * Las pruebas de retención diferidas de una lectura que **acaba de recibir su comprensión inmediata**
 * (docs/06 §7), puesto en un solo sitio para los dos caminos que la escriben: el cuestionario de una sesión
 * de un texto ([ComprehensionViewModel]) y el de un paso de una sesión con plan ([StepQuestionnaire]).
 *
 * Está aquí y no dentro de cada pantalla porque los dos cierres tienen que armar el **mismo**
 * [ClosedReading], y el KDoc de sus campos explica qué cuesta equivocar cada uno. En particular
 * [readEndedAt]: es el origen del que cuelgan las dos citas y del que se deriva después el retraso efectivo
 * de las respuestas (el contrato está en el KDoc de `RetentionProbeEntity.scheduledFor`), así que un
 * instante mal puesto no rompe nada visible y estropea en silencio todos los puntos de la curva de olvido
 * de esa lectura.
 *
 * **Sin él no hay cita, y eso es preferible a una cita mal puesta**: si falta el fin de la lectura, o si no
 * se puede saber si el texto era del corpus, no se programa nada y el fallo va al registro. Poner la cita
 * con `Instant.now()` daría un número igual de plausible y mal (el mismo KDoc lo prohíbe), y dar el texto
 * por propio cuando no se sabe programaría una sonda a la que le tocaría la variante C, que no existe.
 *
 * **Absorbe su fallo** y devuelve null: cuando esto se llama, la comprensión ya está escrita y la corrección
 * ya se puede enseñar, así que una excepción de la base al anotar la cita no puede tirar la pantalla ni —en
 * un hijo de `viewModelScope`— llevarse el proceso (docs/07 §8). Lo que se pierde es la sonda, y eso queda
 * en el registro. El valor devuelto hoy no lo mira nadie: está para que un test pueda decir qué se decidió,
 * y para el día en que el resumen cuente que la lectura ganó sus citas.
 *
 * @param texts de donde sale si el texto del trozo es del corpus curado.
 * @param origin quién es la lectura, con lo que cuesta equivocar cada campo en el KDoc de [ProbeOrigin].
 */
internal data class ProbeOrigin(
    val sessionId: String,
    /**
     * Por dónde `OpenRetentionProbe.readingOf` **encuentra** el paso de lectura. Su único respaldo —el
     * espejo del paso 0— solo vale en una sesión de un texto, así que en una con plan una sonda sin
     * bloque se escribe y **no se puede abrir nunca**, y encima ocupa la única plaza que el índice único
     * `(originSessionId, delayBucket)` da a la sesión.
     */
    val blockId: String?,
    /**
     * El conjunto que gastó la prueba **inmediata**, que es lo que esa columna guarda como procedencia
     * (docs/09 G311). Null si la lectura no tuvo preguntas, y entonces no hay nada que diferir.
     */
    val questionSetId: String?,
    /** El trozo que se leyó; null cuando la lectura no llegó a tener uno. */
    val segmentId: String?,
    /**
     * El fin de la lectura por la que se pregunta: `session.endedAt` en una sesión de un texto y el
     * `completedAt` del paso de lectura en una con plan. **Nunca el reloj de ahora.**
     */
    val readEndedAt: Instant?,
)

internal suspend fun ScheduleRetentionOnClose.scheduleDeferredProbes(
    texts: TextRepository,
    origin: ProbeOrigin,
): RetentionPlan? {
    // El caso de uso ligado a un local: así la llamada de abajo es su `invoke` y no una función sin receptor
    // que hubiera que ir a buscar.
    val close = this
    val sessionId = origin.sessionId
    return runCatching {
        val ended = requireNotNull(origin.readEndedAt) {
            "la lectura de $sessionId no dice cuándo terminó: sin ese instante la cita de una sonda no se " +
                "puede poner sobre el fin de la lectura (docs/03 §2.5)"
        }
        val curated = origin.segmentId?.let { id ->
            val text = texts.segment(id)?.let { texts.get(it.textId) }
            requireNotNull(text) {
                "no se puede saber si el texto del trozo $id es del corpus, y sin eso la sonda podría pedir " +
                    "una variante que no existe (docs/06 §7)"
            }.isCurated
        } ?: false
        close(
            ClosedReading(
                sessionId = sessionId,
                blockId = origin.blockId,
                questionSetId = origin.questionSetId,
                curatedText = curated,
                readEndedAt = ended,
            ),
        )
    }
        .onFailure { if (it is CancellationException) throw it }
        .onFailure {
            Log.w(PROBES_TAG, "no se pudieron anotar las pruebas diferidas de la lectura de $sessionId", it)
        }
        .getOrNull()
}

private const val PROBES_TAG = "Lectio"
