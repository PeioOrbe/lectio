package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.RepObservation
import java.time.Instant

/*
 * Los puertos de la sesión en vivo (fase 12, capa D, G759): lo que el PC cuenta por el directo mientras se graba y
 * dónde se escriben las series que salen de ahí. Los implementan `:data:strength-remote` ([PcEvent], por
 * `LiveChannel.events`) y `:data:strength` ([StrengthLiveStore], [BodyWeightSource]). **Las decisiones son de
 * `:domain`**: cuándo se cierra una serie, qué es dudoso, cuándo se pregunta y si el registro queda definitivo; el PC
 * solo detecta (G723), y los adaptadores traducen y escriben lo que se les pide.
 */

/**
 * Lo que el PC manda por una conexión del directo, además de los `ack` periódicos (`pc/fuerza/protocol.md` §3.4), **en
 * el orden en que llegó**. Un PC sin detector —el de la capa B— no manda ninguno de los cuatro primeros, y la tableta
 * graba y transmite como entonces.
 */
sealed interface PcEvent {
    /** Qué análisis da lo que viene detrás: el primero de cada conexión que analiza. Los dos, texto no vacío. */
    data class Analyzer(
        val id: String,
        val thresholdsHash: String,
    ) : PcEvent

    /** Una rep, mandada cuando el PC vio su `endMicros`; las de una sesión, con `startMicros` no decreciente. */
    data class Rep(val rep: RepObservation) : PcEvent

    /** Una lectura de los discos de la barra quieta. */
    data class Load(val reading: LoadReading) : PcEvent

    /**
     * Una promesa: después de esto, el PC no manda en esta sesión ninguna rep con `startMicros` menor ni ninguna
     * lectura con `atMicros` menor. Es lo que deja cerrar una serie sin esperar a que empiece la siguiente.
     */
    data class Progress(val analyzedUpToMicros: Long) : PcEvent

    /**
     * Un mensaje de un `type` conocido que no se entiende —le falta un campo, lo trae con otro tipo o fuera de rango—:
     * [type] es cuál. No se usa, y la sesión ya no puede quedar definitiva con lo que se vio en vivo.
     */
    data class Malformed(val type: String) : PcEvent

    /** El `ack` final, detrás de todo lo que el PC mandó antes por esta conexión: la marca de que no queda nada. */
    data class FinalAck(val ack: LiveAck) : PcEvent
}

/**
 * `strength.db` vista por la sesión en vivo (docs/03 §7): las series, sus reps y sus dudas. Escrituras puntuales, como
 * [StrengthSessionRepository], porque la subida escribe la misma sesión a la vez. **Durante la grabación solo escribe
 * aquí el actor de la sesión** (`LiveSession`), que es quien ordena las respuestas y los eventos.
 */
@Suppress("TooManyFunctions") // un puerto por agregado: lo que la sesión en vivo escribe y lee de su sesión
interface StrengthLiveStore {
    /**
     * Una serie cerrada, sus reps y sus dudas, en **una transacción**; y, si la sesión todavía no tiene analizador, el
     * de esta serie, que es el que dio todas las que tiene (G722).
     */
    suspend fun closeSet(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>,
        doubts: List<StrengthDoubtRecord>,
        analyzerId: String,
        analyzerThresholdsHash: String,
    )

    /** La fila entera de una serie que ya existe, con una respuesta aplicada. */
    suspend fun updateSet(set: StrengthSetRecord)

    suspend fun insertDoubt(doubt: StrengthDoubtRecord)

    /** La fila entera de una duda que ya existe. */
    suspend fun updateDoubt(doubt: StrengthDoubtRecord)

    /** Las series de la sesión, por `orderIndex`. */
    suspend fun setsOf(sessionId: String): List<StrengthSetRecord>

    /** Las reps de una serie, por `repIndex`. */
    suspend fun repsOf(setId: String): List<StrengthRepRecord>

    /** Las dudas de la sesión con `outcome = PENDING`. */
    suspend fun pendingDoubts(sessionId: String): List<StrengthDoubtRecord>

    /**
     * Las dudas de la sesión, **todas**: las pendientes, las contestadas y las cerradas. Las lee quien contesta una
     * duda sin la sesión en vivo —el proceso murió— para saber cuántas del detector tiene ya la sesión, que es lo que
     * decide «poco fiable» si la respuesta abre otra (`AnswerStrengthDoubt`).
     */
    suspend fun doubtsOf(sessionId: String): List<StrengthDoubtRecord>

    /** Las pendientes de la sesión, cerradas como `UNANSWERED` con `answeredAt` nulo; devuelve cuántas. */
    suspend fun closePendingDoubts(sessionId: String): Int

    /** Las sesiones que tienen alguna duda `PENDING`, sin repetir. */
    suspend fun sessionsWithPendingDoubts(): List<String>

    /** `unreliable = true`: hubo más dudas que el tope (docs/04 §9.2). */
    suspend fun setUnreliable(sessionId: String)

    /**
     * `registryState = DEFINITIVE` y `definitiveAt`; y el analizador, si la sesión no tiene ninguno —una sesión
     * definitiva sin series también dice qué análisis dijo que no había ninguna—.
     */
    suspend fun markDefinitive(
        sessionId: String,
        at: Instant,
        analyzerId: String,
        analyzerThresholdsHash: String,
    )
}

/** Los pesos corporales apuntados (`body_weight`), para la carga de las dominadas (G716). */
fun interface BodyWeightSource {
    suspend fun entries(): List<BodyWeightRecord>
}
