package app.lectio.domain.strength

import app.lectio.core.model.RemoteEndpoint

/**
 * Si el PC emparejado responde, y qué responde (fase 12, contrato de la capa B, §4.5 y §8.2): es la tarjeta del PC de
 * la pantalla de Fuerza, y lo que decide si se graba con directo o sin él.
 *
 * Pregunta `GET /v1/hello` con el token guardado y traduce lo que contesta. **Antes de abrir nada** comprueba que la
 * dirección es `http` de la red local ([RemoteEndpoint.isLanHttp], G802): una que no lo es da [PcState.NotLocal] sin
 * ninguna conexión, aunque el enlace lo vuelva a mirar (regla 7).
 */
class PcStatus(
    private val pairings: PcPairingStore,
    private val link: StrengthPcLink,
) {
    suspend operator fun invoke(): PcState {
        val pairing = pairings.read() ?: return PcState.NotPaired
        return checkPc(link, pairing.endpoint, pairing.token)
    }

    companion object {
        /** La versión del protocolo que habla esta app (`protocol.md` §2.2). Otra es otra versión, y no se le habla. */
        const val PROTOCOL = 1
    }
}

/**
 * Lo que se sabe del PC, en el orden en que la pantalla lo dice (§4.5). **Solo con [Responds] se le sube y se le
 * ordena algo** (`UploadPendingRecording`, `TidyDefinitiveSessions`), y el directo se abre con [Responds] o con
 * [Replay] (L4-2, L4-4).
 */
sealed interface PcState {
    /** No hay ningún PC emparejado, o el emparejamiento guardado no se pudo leer (tras restaurar, por ejemplo). */
    data object NotPaired : PcState

    /** Es el servicio de Lectio, de esta versión, y el token vale: «El PC responde». */
    data object Responds : PcState

    /**
     * Es el servicio de Lectio, de esta versión, con el token bueno, y es **el modo de prueba** (`serve --replay`,
     * G814): cuenta lo que dice un guion y no mide nada (L4-2). Con él se graba con directo —es para lo que existe—,
     * pero nunca se le sube ni se le ordena ninguna sesión: sería dejar las de verdad en la carpeta del modo de prueba,
     * o borrar su grabación de la tableta con los clips cortados allí.
     */
    data object Replay : PcState

    /** Es el servicio de Lectio, pero el token no vale: «Token incorrecto». */
    data object WrongToken : PcState

    /** Contesta otra cosa (Ollama en el 11434, por ejemplo): «No es el servicio de Lectio». */
    data object NotLectio : PcState

    /** Es el servicio de Lectio, de otra versión del protocolo: «Es de otra versión». */
    data object OtherProtocol : PcState

    /** No contesta: «El PC no responde». */
    data object Unreachable : PcState

    /** La dirección no es `http` de la red local: «Esa dirección no es de tu red local». Lo decide la tableta. */
    data object NotLocal : PcState

    /**
     * Es el servicio de Lectio y no admite la red de la tableta (`403 forbidden`): se arregla en el PC, añadiéndola con
     * `LECTIO_FUERZA_ALLOW` (L4-3). No es [NotLocal]: esa la decide la tableta sin abrir nada, y de la dirección de
     * destino; esta la dice el PC, de la red de origen.
     */
    data object NetworkRejected : PcState
}

/**
 * `hello` a [endpoint] con [token], si la dirección es `http` de la red local; si no, [PcState.NotLocal] sin abrir
 * nada. Lo comparten [PcStatus], con el token guardado, y [PairPc.test], con el que se acaba de escribir o sin ninguno.
 */
internal suspend fun checkPc(
    link: StrengthPcLink,
    endpoint: RemoteEndpoint,
    token: String?,
): PcState = if (endpoint.isLanHttp) {
    stateOf(link.hello(endpoint, token), tokenSent = token != null)
} else {
    PcState.NotLocal
}

/**
 * Lo que dice cada respuesta de `hello`. La versión del protocolo va antes que el token: con otra versión, ni siquiera
 * se sabe qué significa `authorized`. Sin token, ser el servicio de Lectio basta para «responde»: `hello` sin token
 * solo dice si es Lectio (§4.5), y si el token vale lo dirá la prueba con él. **El modo de prueba va detrás del token**
 * (L4-2): un token que no vale es lo primero que hay que arreglar, sea el PC que sea; y con el bueno, o sin token, el
 * modo de prueba no es nunca [PcState.Responds].
 */
internal fun stateOf(
    hello: PcHello,
    tokenSent: Boolean,
): PcState = when (hello) {
    is PcHello.Lectio -> when {
        hello.protocol != PcStatus.PROTOCOL -> PcState.OtherProtocol
        tokenSent && !hello.authorized -> PcState.WrongToken
        hello.replay -> PcState.Replay
        else -> PcState.Responds
    }
    PcHello.NotLectio -> PcState.NotLectio
    PcHello.Unreachable -> PcState.Unreachable
    PcHello.NotLocal -> PcState.NotLocal
    PcHello.NetworkRejected -> PcState.NetworkRejected
}
