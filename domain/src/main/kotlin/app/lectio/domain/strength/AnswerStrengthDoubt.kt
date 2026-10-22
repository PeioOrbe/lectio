package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind

/**
 * Contestar una duda de una sesión de fuerza, o corregir una de sus series sin que se pregunte (fase 12, contrato de la
 * capa D, §4.1 y §4.3; G816): en el descanso, al terminar o después. **La misma regla en los tres sitios**
 * (`AnswerRules`), para que una serie no valga distinto según dónde se contestó.
 *
 * - **Con la sesión en vivo**, la de la grabación en curso ([StrengthRecorder.active]) o la de la última parada que
 *   todavía pregunta ([StrengthRecorder.lastStopped]), va por ella: es la única que escribe esa sesión mientras exista,
 *   y la que ordena una respuesta frente a la rep que llega a la vez. Tiene las lecturas de los discos en memoria.
 * - **Sin ella** —el proceso murió, o ya se salió de «Sesión terminada»—, directamente contra `StrengthLiveStore`, con
 *   las series y las dudas que haya escritas y **sin lecturas**: pasar unas dominadas a una barra deja entonces una
 *   duda de la carga sin nada que proponer, y al final, porque ya no hay descanso. **Esa duda es del usuario** (L2-3):
 *   no la abrió el detector, que sí tenía lecturas, sino la corrección sin ellas, así que no cuenta para el tope, ni
 *   para «poco fiable», ni entre las dudas del PC, y el registro no la tiene por una de las del final.
 *
 * Una respuesta a una duda que ya no está pendiente no hace nada ([DoubtAnswer.NotPending]): dos toques contestan una
 * vez. Una respuesta que no está en la forma canónica de su duda es un fallo de quien llama
 * (`IllegalArgumentException`), como contestar la carga de unas dominadas, que es el peso corporal.
 */
class AnswerStrengthDoubt(private val recorder: StrengthRecorder) {
    /**
     * [answer], en la forma canónica de su duda (`StrengthDoubtValues`), a la duda [doubtId] de la sesión [sessionId].
     */
    suspend operator fun invoke(
        sessionId: String,
        doubtId: String,
        answer: String,
    ): DoubtAnswer = liveOf(sessionId)?.answer(doubtId, answer)
        ?: storedOf(sessionId)?.answer(doubtId, answer, restSetId = null)
        ?: DoubtAnswer.NotPending

    /**
     * «Corregir esta serie»: [answer] para el campo [kind] de la serie [setId]. Si tiene una duda pendiente de ese
     * campo, la contesta; si no, abre una del usuario y la contesta en el acto, que queda como su intervención (G771).
     */
    suspend fun correct(
        sessionId: String,
        setId: String,
        kind: DoubtKind,
        answer: String,
    ): DoubtAnswer = liveOf(sessionId)?.correct(setId, kind, answer)
        ?: storedOf(sessionId)?.correct(setId, kind, answer, restSetId = null)
        ?: DoubtAnswer.NoSuchSet

    /**
     * «Las cargas de hoy» (capa C2a): «Están bien» sobre las series [setIds] de [sessionId], las que el usuario dio por
     * revisadas. De cada una con carga detectada o arrastrada, sin duda de la carga pendiente y sin confirmar ya con
     * esa carga, una duda del usuario `CONFIRMED` (`LiveCore.confirmLoads`). **Igual con la sesión en vivo que contra
     * lo escrito**: «Sesión terminada» y el registro de la sesión, donde se revisan las que deja la pasada del fichero.
     * Devuelve lo que hizo cada confirmación; vacía si la sesión no existe.
     */
    suspend fun confirmLoads(
        sessionId: String,
        setIds: List<String>,
    ): List<DoubtAnswer> = liveOf(sessionId)?.confirmLoads(setIds)
        ?: storedOf(sessionId)?.confirmLoads(setIds)
        ?: emptyList()

    /**
     * La duda [doubtId] de [sessionId] se enseña: su `askedAt`, la primera vez y solo si sigue pendiente. Con la sesión
     * en vivo, por ella; sin ella —en el registro, las que dejó la pasada del fichero—, contra lo escrito.
     */
    suspend fun shown(
        sessionId: String,
        doubtId: String,
    ) {
        val live = liveOf(sessionId)
        if (live != null) live.shown(doubtId) else storedOf(sessionId)?.shown(doubtId)
    }

    /** La sesión en vivo de [sessionId] que todavía contesta: la de la grabación en curso o la de la última parada. */
    private fun liveOf(sessionId: String): LiveSession? =
        recorder.active.value?.live?.takeIf { it.sessionId == sessionId }
            ?: recorder.lastStopped.value?.takeIf { it.sessionId == sessionId }

    /**
     * Lo escrito de [sessionId], para contestar sin sesión en vivo: ya terminada y sin lecturas, así que lo que abra
     * una respuesta es del usuario (`LiveCore`, L2-3). null si no existe.
     */
    private suspend fun storedOf(sessionId: String): LiveCore? {
        val session = recorder.sessions.session(sessionId) ?: return null
        val store = recorder.liveStore
        val ledger = LiveLedger(
            sets = store.setsOf(sessionId),
            doubts = store.doubtsOf(sessionId),
            unreliable = session.unreliable,
            finished = true,
        )
        return LiveCore(
            sessionId = sessionId,
            config = session.config,
            ledger = ledger,
            store = store,
            clock = recorder.clock,
            ids = recorder.ids,
            live = false,
        )
    }
}
