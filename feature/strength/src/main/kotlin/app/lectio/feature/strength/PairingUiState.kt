package app.lectio.feature.strength

import app.lectio.domain.strength.PairingSave
import app.lectio.domain.strength.PairingTest
import app.lectio.domain.strength.PcState

/*
 * «El PC» (fase 12, G807; contrato de la capa B §4.5 y §6.1): la dirección del servicio de la fuerza —con el puerto,
 * 11435 si falta— y su token, «Probar conexión», «Guardar» y dónde se ven las dos cosas en el PC. Lo que decide qué
 * vale es `PairPc`; dónde y cómo se guarda —el token cifrado, fuera del respaldo— es del almacén (G805).
 */

/** Lo que dicen «Probar conexión» y «Guardar» (§4.5), en el orden en que lo comprueba `PairPc`. */
enum class PairingResult {
    /** Es el servicio de Lectio, de esta versión, y el token vale. */
    RESPONDS,

    /** Es el servicio de Lectio; sin token escrito, `hello` no dice si el que se guarde valdrá. */
    RESPONDS_WITHOUT_TOKEN,

    /**
     * Es el servicio de Lectio, de esta versión, el token vale y es **el modo de prueba** (L4-2): cuenta un guion, y
     * con él no se sube ni se ordena nada.
     */
    REPLAY,

    /** El modo de prueba, sin token escrito: no se sabe si el que se guarde valdrá. */
    REPLAY_WITHOUT_TOKEN,
    WRONG_TOKEN,
    NOT_LECTIO,
    OTHER_PROTOCOL,
    UNREACHABLE,
    NOT_LOCAL,

    /** El PC no admite la red de la tableta (`403 forbidden`, L4-3): se arregla en el PC, no en la dirección. */
    NETWORK_REJECTED,

    /** Lo escrito no es una dirección. */
    INVALID_ADDRESS,
    MISSING_TOKEN,

    /** El almacén no lo guardó (el Keystore, el disco). */
    SAVE_FAILED,
}

/**
 * @property tokenVisible si el token se enseña en claro. Oculto de fábrica, para que abrir «El PC» no lo deje a la
 *   vista de cualquiera; se enseña con «Mostrar» para copiarlo sin errores.
 * @property testing «Probar conexión» está preguntando: un `hello`, que con el PC apagado tarda lo que el plazo del
 *   enlace en dar por perdido el intento.
 * @property result lo último que dijeron «Probar conexión» o «Guardar»; se borra al editar, porque ya no hablaría de lo
 *   que hay escrito.
 */
data class PairingUiState(
    val address: String = "",
    val token: String = "",
    val tokenVisible: Boolean = false,
    val testing: Boolean = false,
    val saving: Boolean = false,
    val result: PairingResult? = null,
)

sealed interface PairingIntent {
    data class ChangeAddress(val text: String) : PairingIntent

    data class ChangeToken(val text: String) : PairingIntent

    /** «Mostrar» u «Ocultar» el token. No borra el resultado: no cambia lo que hay escrito. */
    data object ToggleTokenVisible : PairingIntent

    data object Test : PairingIntent

    data object Save : PairingIntent

    data object Back : PairingIntent
}

internal object PairingMapping {
    /**
     * Lo que dijo «Probar conexión». Sin token escrito, que el servicio sea el de Lectio no dice nada del token
     * (`PairPc.test`), y se dice así en vez de «El PC responde»; lo mismo del modo de prueba. `NotPaired` no sale nunca
     * de una prueba —es lo que dice `PcStatus` sin nada guardado— y, si saliera, no es una respuesta del PC: «no
     * responde».
     */
    fun tested(
        test: PairingTest,
        tokenWritten: Boolean,
    ): PairingResult = when (test) {
        PairingTest.InvalidAddress -> PairingResult.INVALID_ADDRESS
        is PairingTest.Answered -> when (test.state) {
            PcState.Responds -> if (tokenWritten) PairingResult.RESPONDS else PairingResult.RESPONDS_WITHOUT_TOKEN
            PcState.Replay -> if (tokenWritten) PairingResult.REPLAY else PairingResult.REPLAY_WITHOUT_TOKEN
            PcState.WrongToken -> PairingResult.WRONG_TOKEN
            PcState.NotLectio -> PairingResult.NOT_LECTIO
            PcState.OtherProtocol -> PairingResult.OTHER_PROTOCOL
            PcState.NotLocal -> PairingResult.NOT_LOCAL
            PcState.NetworkRejected -> PairingResult.NETWORK_REJECTED
            PcState.Unreachable, PcState.NotPaired -> PairingResult.UNREACHABLE
        }
    }

    /** Lo que dijo «Guardar»; null si se guardó, que no se dice aquí: se vuelve a Fuerza, que pregunta al PC. */
    fun saved(save: PairingSave): PairingResult? = when (save) {
        is PairingSave.Saved -> null
        PairingSave.InvalidAddress -> PairingResult.INVALID_ADDRESS
        PairingSave.NotLocal -> PairingResult.NOT_LOCAL
        PairingSave.MissingToken -> PairingResult.MISSING_TOKEN
    }
}
