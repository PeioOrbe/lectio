package app.lectio.domain.strength

import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthDefinitions

/**
 * «El PC» (fase 12, contrato de la capa B, §4.5; G805): la dirección del servicio de la fuerza y su token, probados y
 * guardados.
 *
 * La dirección se entiende con [RemoteEndpoint.parse] y el puerto del servicio, `StrengthDefinitions.PC_PORT`, si no
 * lleva ninguno, y **solo vale `http` de la red local** ([RemoteEndpoint.isLanHttp], G802). El token se guarda sin los
 * espacios de los extremos, que deja el copiar y pegar, y no puede quedar vacío. Dónde y cómo se guarda —cifrado, fuera
 * del respaldo— es del almacén ([PcPairingStore]).
 *
 * **Lo que no hace**: guardar no exige haber probado. El token se lee en la consola del PC, y se puede emparejar con el
 * PC apagado; la tarjeta de Fuerza dirá después si responde ([PcStatus]).
 */
class PairPc(
    private val pairings: PcPairingStore,
    private val link: StrengthPcLink,
) {
    /** El emparejamiento guardado, para rellenar la pantalla; null sin emparejar. */
    suspend fun current(): PcPairing? = pairings.read()

    /**
     * «Probar conexión»: `hello` a lo escrito. Con un token, si vale ([PcState.Responds] o [PcState.WrongToken]); sin
     * él, solo si es el servicio de Lectio, que es todo lo que `hello` sin token dice (§4.5).
     */
    suspend fun test(
        address: String,
        token: String,
    ): PairingTest {
        val endpoint = endpointOf(address) ?: return PairingTest.InvalidAddress
        return PairingTest.Answered(checkPc(link, endpoint, token.trim().ifEmpty { null }))
    }

    /**
     * «Guardar»: lo escrito, si se entiende, es de la red local y lleva token. Si no, no guarda nada y dice por qué.
     */
    suspend fun save(
        address: String,
        token: String,
    ): PairingSave {
        val endpoint = endpointOf(address)
        val trimmed = token.trim()
        return when {
            endpoint == null -> PairingSave.InvalidAddress
            !endpoint.isLanHttp -> PairingSave.NotLocal
            trimmed.isEmpty() -> PairingSave.MissingToken
            else -> PcPairing(endpoint, trimmed).also { pairings.save(it) }.let(PairingSave::Saved)
        }
    }

    /** Olvida el PC: sin emparejar, la sesión se graba sin directo. */
    suspend fun forget() = pairings.clear()

    private fun endpointOf(address: String): RemoteEndpoint? =
        RemoteEndpoint.parse(address, StrengthDefinitions.PC_PORT)
}

/** Lo que dice «Probar conexión». */
sealed interface PairingTest {
    /** Lo escrito no es una dirección ([RemoteEndpoint.parse] no la entiende). */
    data object InvalidAddress : PairingTest

    /** Lo que diría [PcStatus] con esa dirección y ese token. */
    data class Answered(val state: PcState) : PairingTest
}

/** Lo que dice «Guardar». */
sealed interface PairingSave {
    data class Saved(val pairing: PcPairing) : PairingSave

    data object InvalidAddress : PairingSave

    /** Se entiende, pero no es `http` de la red local: «Esa dirección no es de tu red local». */
    data object NotLocal : PairingSave

    data object MissingToken : PairingSave
}
