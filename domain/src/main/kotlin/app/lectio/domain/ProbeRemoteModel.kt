package app.lectio.domain

import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.RemoteModelDefaults
import app.lectio.core.model.coherent
import app.lectio.qgen.api.BookQuestionModel
import app.lectio.qgen.api.ConnectionProbe
import app.lectio.qgen.api.RemoteModelTarget
import kotlinx.coroutines.flow.first

/**
 * «Probar conexión» en Ajustes (fase 9, docs/10 §146): si en esa dirección hay un Ollama y si tiene el
 * modelo. Pide solo la versión del servidor y la lista de sus modelos, **no envía texto**, y por eso no
 * pasa por el aviso de docs/10 §147b: se puede probar un servidor antes de confirmar el envío.
 *
 * Sí pasa por la **política de red** (regla 7, `RemoteEndpoint`), antes de llamar al adaptador, que la
 * vuelve a aplicar: una dirección que no se entiende da [ConnectionProbe.InvalidAddress] y una `http`
 * fuera de la red local da [ConnectionProbe.NotAllowed], las dos **sin abrir ninguna conexión**.
 *
 * Prueba lo que hay escrito en la pantalla, no lo guardado: los borradores de Ajustes mandan, y solo si
 * no llega alguno se usa el ajuste. Un modelo en blanco es el de fábrica, igual que al guardarlo
 * (`coherent()`), porque se prueba lo que se guardaría.
 */
class ProbeRemoteModel(
    private val settings: SettingsRepository,
    private val model: BookQuestionModel,
) {
    suspend operator fun invoke(
        serverUrl: String? = null,
        modelName: String? = null,
    ): ConnectionProbe {
        val saved = settings.preferences.first().coherent()
        val endpoint = RemoteEndpoint.parse(serverUrl ?: saved.remoteLlmServerUrl)
        val name = modelName?.trim()?.ifBlank { RemoteModelDefaults.MODEL } ?: saved.remoteLlmModel
        return when {
            endpoint == null -> ConnectionProbe.InvalidAddress
            !endpoint.isAllowed -> ConnectionProbe.NotAllowed(endpoint.host)
            else -> model.probe(RemoteModelTarget(serverUrl = endpoint.baseUrl, model = name))
        }
    }
}
