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
 * [StrengthSessionRepository], porque la subida escribe la misma sesión a la vez y la pasada de las definitivas, los
 * clips de las mismas series. **Durante la grabación solo escribe aquí el actor de la sesión** (`LiveSession`), que es
 * quien ordena las respuestas y los eventos.
 */
@Suppress("TooManyFunctions") // un puerto por agregado: lo que la sesión en vivo escribe y lee de su sesión
interface StrengthLiveStore {
    /**
     * El analizador de la sesión, **en cuanto llega el primero** y aunque todavía no tenga ninguna serie; con uno ya
     * puesto, nada (L2-9, G722). Así una sesión analizada sin series no se toma por una sin analizar, y una del modo de
     * prueba sin series se sabe que lo es. Uno en conflicto (G762) no cambia lo escrito.
     */
    suspend fun setAnalyzerIfNone(
        sessionId: String,
        analyzerId: String,
        analyzerThresholdsHash: String,
    )

    /**
     * Una serie cerrada, sus reps y sus dudas, en **una transacción**; y, si la sesión todavía no tiene analizador, el
     * de esta serie, que es el que dio todas las que tiene (G722): normalmente ya lo tiene, desde que llegó
     * ([setAnalyzerIfNone]), y esto queda por si aquella escritura falló.
     */
    suspend fun closeSet(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>,
        doubts: List<StrengthDoubtRecord>,
        analyzerId: String,
        analyzerThresholdsHash: String,
    )

    /**
     * Una respuesta aplicada a una serie que ya existe: **solo lo que una respuesta puede cambiar** (`AnswerRules`) —el
     * ejercicio, las reps y la carga con sus orígenes, y lo leído de la carga—, sacado de [set] (L1-1). **Nunca toca
     * `clipName` ni `clipSha256`**, que los escribe a la vez la pasada de las definitivas, **ni sus instantes**, lo que
     * detectó el PC de las reps o sus confianzas, aunque [set] los traiga distintos: la serie que trae una respuesta es
     * la copia en memoria de la sesión en vivo, que nació sin clip, y escribirla entera borraría el que se guardó
     * después. Sobre una serie que no está no hace nada.
     */
    suspend fun updateSet(set: StrengthSetRecord)

    /**
     * Una respuesta aplicada a una serie y a su tramo arrastrado (capa C2a, `AnswerRules`): cada una como [updateSet],
     * **todas a la vez** —el adaptador de Room, en una transacción—, para que la carga de una serie y la de las que
     * llevan sus mismos discos no se separen si algo falla a mitad. Por defecto, una a una: así compila cualquier doble
     * que no la necesite.
     */
    suspend fun updateSets(sets: List<StrengthSetRecord>) {
        sets.forEach { updateSet(it) }
    }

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

    /**
     * La pasada del fichero (capa C, [FilePassWrite]), **entera o nada**. La escribe `ApplyFilePass`, nunca con la
     * sesión grabándose ni preguntando en vivo: entonces la sesión en vivo es la única que escribe la suya.
     */
    suspend fun applyFilePass(pass: FilePassWrite)
}

/**
 * Lo que escribe la pasada del fichero de una sesión (capa C, contrato de la capa C1 §3.3; `ApplyFilePass`), **todo en
 * una transacción**: las series y sus reps sustituidas enteras (`StrengthDao.replaceSets`), las dudas que quedaban
 * pendientes de las series de antes cerradas como `MOOT` —solo si siguen pendientes: una respuesta que llegó mientras
 * tanto no se pisa—, las dudas nuevas, el analizador que dio las series nuevas —este, aunque la sesión tuviera otro—,
 * «poco fiable» si toca, y el registro definitivo si [definitiveAt] no es null.
 *
 * @property supersededDoubtIds las dudas pendientes de la sesión al leerla, que la pasada deja sin sentido: lo que
 *   preguntaban es de unas series que ya no son las de la sesión, y lo que haya que preguntar de las nuevas son
 *   [newDoubts]. No se reescriben de otra forma: lo que se contestó no se toca (G714).
 * @property unreliable las dudas del detector de la pasada pasan del tope: «poco fiable». Si no, no se quita la marca
 *   que pudiera tener: se dijo en vivo, y se dijo.
 */
data class FilePassWrite(
    val sessionId: String,
    val sets: List<StrengthSetRecord>,
    val reps: List<StrengthRepRecord>,
    val supersededDoubtIds: List<String>,
    val newDoubts: List<StrengthDoubtRecord>,
    val analyzerId: String,
    val analyzerThresholdsHash: String,
    val unreliable: Boolean,
    val definitiveAt: Instant?,
)

/** Los pesos corporales apuntados (`body_weight`), para la carga de las dominadas (G716). */
fun interface BodyWeightSource {
    suspend fun entries(): List<BodyWeightRecord>
}
