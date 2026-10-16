package app.lectio.feature.settings

import app.lectio.core.model.RemoteEndpoint
import app.lectio.domain.RemoteModelAccess
import app.lectio.qgen.api.ConnectionProbe

/**
 * La sección 8 «Avanzado / experimental» de docs/07 §9, que llega con la fase 9: el modelo que corre en
 * el PC del lector con Ollama y escribe **las preguntas del libro** (docs/10 §145–§148). Es lo único de
 * la sección en esta fase: el LLM en el dispositivo se descartó (§149c) y el seguimiento de la mirada es
 * de la fase 10.
 *
 * Dos cosas por separado, porque cada una responde a una pregunta distinta:
 *  - lo que hay **escrito** en los campos ([urlDraft], [modelDraft]), que solo llega a los ajustes al
 *    pulsar «Guardar» o al confirmar el aviso —así la dirección no se normaliza a cada tecla—;
 *  - lo que dicen los ajustes **guardados** ([access], [savedHost]), que es lo único que decide si se
 *    envía algo. Una pantalla que dijera «se envía a» con la dirección del campo diría lo que el lector
 *    escribió, no lo que la cola usa (docs/00 P1).
 */
data class AdvancedUiState(
    /** La dirección del campo: la guardada mientras no se toque, y lo escrito desde entonces. */
    val urlDraft: String = "",
    /** El modelo del campo, con la misma regla que [urlDraft]. */
    val modelDraft: String = "",
    /** Si los ajustes guardados dejan enviar ahora mismo y, si no, por qué ([RemoteModelAccess.of]). */
    val access: RemoteModelAccess = RemoteModelAccess.OFF,
    /**
     * El `host:puerto` de la dirección **guardada** ([RemoteEndpoint.authority]), o null si no se
     * entiende. Lo nombran las líneas de estado: el aviso sin confirmar y el confirmado.
     */
    val savedHost: String? = null,
    /**
     * Por qué la dirección no sirvió la última vez que se intentó encender la función o guardarla.
     * Null mientras no se intente, y otra vez null en cuanto se edita: el error era de lo escrito
     * entonces, no de lo que hay ahora en el campo.
     */
    val addressProblem: AddressProblem? = null,
    /** «Probar conexión» y lo que salió. */
    val probe: ProbeUiState = ProbeUiState.Idle,
    /** El aviso de docs/10 §147b, abierto, o null si no hay ninguno en pantalla. */
    val confirmation: RemoteConfirmation? = null,
) {
    /** El interruptor: encendido es cualquier estado menos [RemoteModelAccess.OFF], envíe o no. */
    val enabled: Boolean
        get() = access != RemoteModelAccess.OFF
}

/**
 * Por qué una dirección no sirve para encender la función, cada una con su frase: se arreglan distinto
 * —escribirla, corregirla o cambiarla por una de la red local o por `https`—, y «no se puede» a secas no
 * diría cuál de las tres.
 */
enum class AddressProblem {
    /** No hay nada escrito. */
    EMPTY,

    /** Lo escrito no se entiende como dirección ([RemoteEndpoint.parse] da null). */
    MALFORMED,

    /** Se entiende, pero es `http` fuera de la red local: enviaría el texto sin cifrar a Internet (regla 7). */
    CLEARTEXT,
    ;

    companion object {
        /**
         * El problema de [address], o null si sirve. La regla es la de [RemoteEndpoint] y no otra: la
         * misma que aplican `RemoteModelAccess` antes de cada pasada de la cola y el transporte antes de
         * cada conexión, así que lo que Ajustes deja encender es lo que después se puede usar.
         */
        fun of(address: String): AddressProblem? {
            val endpoint = RemoteEndpoint.parse(address)
            return when {
                address.isBlank() -> EMPTY
                endpoint == null -> MALFORMED
                !endpoint.isAllowed -> CLEARTEXT
                else -> null
            }
        }
    }
}

/**
 * «Probar conexión» (docs/10 §146, `ProbeRemoteModel`). No envía texto: pregunta al servidor su versión y
 * sus modelos, y por eso no pasa por el aviso de §147b.
 */
sealed interface ProbeUiState {
    /** No se ha probado, o se editó un campo después y el resultado ya no hablaría de lo escrito. */
    data object Idle : ProbeUiState

    data object Running : ProbeUiState

    data class Done(val result: ConnectionProbe) : ProbeUiState
}

/**
 * El aviso de docs/10 §147b, con lo que se guardará si se confirma. Se fija **al abrirlo** y no al
 * confirmar: lo que el lector confirma es el servidor que el aviso nombra, y nada de lo que se escriba
 * mientras está abierto puede cambiar ese servidor por otro.
 *
 * @property serverUrl la dirección que se guarda, ya como [RemoteEndpoint.baseUrl].
 * @property model el modelo que se guarda con ella: lo que hay en el campo al abrir el aviso, para que la
 *  pantalla no enseñe un modelo y la cola use otro.
 * @property host el [RemoteEndpoint.authority] que nombra el aviso y que queda como servidor aceptado.
 * @property cleartext si la dirección es `http`: el texto viajaría sin cifrar por la red local, y el aviso
 *  lo dice.
 */
data class RemoteConfirmation(
    val serverUrl: String,
    val model: String,
    val host: String,
    val cleartext: Boolean,
) {
    companion object {
        /**
         * El aviso para [address], o null si no sirve ([AddressProblem.of]): no se pide confirmar un
         * servidor que después no se podría usar.
         */
        fun of(
            address: String,
            model: String,
        ): RemoteConfirmation? = RemoteEndpoint.parse(address)
            ?.takeIf { it.isAllowed }
            ?.let { endpoint ->
                RemoteConfirmation(
                    serverUrl = endpoint.baseUrl,
                    model = model,
                    host = endpoint.authority,
                    cleartext = endpoint.scheme == RemoteEndpoint.HTTP,
                )
            }
    }
}
