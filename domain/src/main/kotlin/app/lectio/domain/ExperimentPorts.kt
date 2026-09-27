package app.lectio.domain

import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.TransferTestRecord
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Qué pasó al intentar escribir sobre una fila que ya podía estar escrita. Como
 * [ProbeWriteOutcome]: la diferencia entre «lo hice» y «ya estaba» no es un error y quien llama la
 * necesita, porque de ella depende si hay algo que contar.
 */
enum class ExperimentWriteOutcome {
    /** La escritura cambió la fila. */
    APPLIED,

    /** No había nada que cambiar: ya estaba así. No es un fallo. */
    ALREADY_DONE,

    ;

    companion object {
        /** `APPLIED` si la sentencia tocó alguna fila. El DAO devuelve las filas tocadas a propósito. */
        fun ofChangedRows(rows: Int): ExperimentWriteOutcome = if (rows > 0) APPLIED else ALREADY_DONE
    }
}

/**
 * Los experimentos preregistrados y sus plazas (docs/08 §2 y §3; las tablas, en docs/03 §2.9).
 *
 * **Este puerto no tiene nada que reescriba lo preregistrado**, y no por olvido: la hipótesis y la
 * predicción se escriben antes de la primera sesión y quedan bloqueadas (docs/10 §129a), así que el
 * único camino que las escribe es [preregister] y no hay ninguno que las cambie. Lo que cambia de un
 * experimento ya empezado son tres cosas y solo tres: cumplir una plaza ([linkSession]), cerrarlo
 * ([finish]) y la conclusión que escribe el lector ([setConclusion]).
 */
interface ExperimentRepository {
    /**
     * Escribe el experimento y **todas** sus plazas en una transacción. Devuelve false, **sin escribir
     * nada**, si ya hay otro en curso: dos a la vez intercalarían condiciones y arruinarían los dos, y
     * eso no lo puede garantizar el esquema —SQLite tiene índices parciales y Room no los declara—, así
     * que lo garantiza esta llamada y nadie más.
     *
     * Un `run` cuyo `id` ya exista **no** devuelve false: la inserción es `ABORT` y falla, que es lo que
     * protege la fila original.
     */
    suspend fun preregister(
        run: ExperimentRunRecord,
        slots: List<ExperimentSlotRecord>,
    ): Boolean

    suspend fun run(id: String): ExperimentRunRecord?

    /** El que está en curso (`endedAt` nulo), o null si no hay ninguno. Como mucho hay uno. */
    suspend fun runInProgress(): ExperimentRunRecord?

    /** Todos, del más reciente al más antiguo: la lista de la pantalla de experimentos. */
    fun observeRuns(): Flow<List<ExperimentRunRecord>>

    /** Las plazas de un experimento, en el orden del contrapeso. */
    suspend fun slotsOf(runId: String): List<ExperimentSlotRecord>

    /** La primera plaza sin cumplir, que es la que toca leer; null si están todas. */
    suspend fun nextSlot(runId: String): ExperimentSlotRecord?

    /**
     * Ata la sesión que cumplió una plaza. `ALREADY_DONE` si la plaza ya tenía sesión: **no se
     * reasigna**, porque lo que se leyó se leyó, y quien llama tiene que saber que su sesión no cuenta
     * en esa plaza en vez de creer que sí.
     */
    suspend fun linkSession(
        slotId: String,
        sessionId: String,
    ): ExperimentWriteOutcome

    /**
     * Los trozos que un experimento en curso tiene **reservados y sin leer**: ninguna sesión de
     * entrenamiento los puede gastar, porque una medida comparable necesita el texto virgen (docs/06
     * §1). Ni uno más: la plaza ya cumplida no hace falta excluirla —su trozo está leído y el plan de
     * entrenamiento ya no lo propone— y un experimento cerrado no reserva nada para siempre.
     */
    suspend fun reservedSegmentIds(): List<String>

    /**
     * Cierra el experimento. `ALREADY_DONE` si ya estaba cerrado: no se le mueve la fecha, que es la
     * del cierre de verdad.
     */
    suspend fun finish(
        runId: String,
        endedAt: Instant,
    ): ExperimentWriteOutcome

    /**
     * Guarda la conclusión del lector, que **sí** se puede reescribir (docs/10 §132b): es una
     * interpretación y no una medida. La app no escribe aquí nunca por su cuenta —no declara ganador—.
     */
    suspend fun setConclusion(
        runId: String,
        text: String,
    ): ExperimentWriteOutcome
}

/**
 * Las pruebas de transferencia hechas (docs/08 §4; la tabla, en docs/03 §2.9).
 *
 * La fila dice **qué prueba fue y contra qué se equiparó**, no cómo salió: el resultado es el de su
 * paso, en `session_step`. Por eso aquí no hay ninguna consulta que devuelva una comprensión ni un
 * WPM, y quien quiera la serie de docs/08 §4.3 cruza estas filas con las lecturas del panel.
 */
interface TransferRepository {
    /**
     * Anota una prueba. Falla si ya había una para ese paso —el índice único es `(sessionId,
     * stepIndex)`—, que es lo que impide contar dos veces la misma lectura.
     */
    suspend fun save(test: TransferTestRecord)

    /** Las pruebas de una sesión, en el orden de sus pasos: una ronda puede llevar varias. */
    suspend fun of(sessionId: String): List<TransferTestRecord>

    /**
     * La última prueba de ese número, por la fecha de **su sesión**: es el texto contra el que se
     * equipara la siguiente (docs/08 §4.2). La tabla no guarda fecha propia a propósito, así que quien
     * implemente esto ordena cruzando con `session`.
     */
    suspend fun latestOf(probe: Int): TransferTestRecord?

    /** Todas, para el calendario de §4.1 y para la regla del nivel 7 (docs/07 §6). */
    suspend fun all(): List<TransferTestRecord>

    fun observeAll(): Flow<List<TransferTestRecord>>
}
