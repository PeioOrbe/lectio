package app.lectio.domain

import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.qgen.api.RemoteModelTarget

/**
 * Si los ajustes dejan **enviar texto** al modelo del PC ahora mismo (docs/10 §145–§147), y si no, por
 * qué. Lo miran la pasada de la cola antes de cada unidad, la puerta que la arranca, Ajustes para decir
 * qué falta y la ficha para no decir que un libro espera a tu PC cuando espera a Ajustes (P1).
 *
 * Solo [READY] envía. Los demás estados son razones distintas y se arreglan en sitios distintos, y por
 * eso no es un `Boolean`: «no se envía» no dice si falta encender la función, escribir la dirección,
 * cambiarla por una de la red local o confirmar el aviso.
 */
enum class RemoteModelAccess {
    /** La función está apagada. */
    OFF,

    /** Encendida, sin una dirección que se entienda ([RemoteEndpoint.parse] da `null`); de fábrica está vacía. */
    NO_SERVER,

    /**
     * Una dirección `http` fuera de la red local ([RemoteEndpoint.isAllowed]): se entiende y no se usa,
     * porque enviaría el texto en claro a Internet (regla 7).
     */
    CLEARTEXT_REFUSED,

    /**
     * La dirección vale, pero el aviso de docs/10 §147b no se confirmó **para ese servidor**: el
     * consentimiento vale para un `host:puerto` y no para cualquiera, así que cambiar de dirección —o
     * solo de puerto— lo vuelve a pedir.
     */
    NOT_CONFIRMED,

    /** Encendida, con una dirección admitida y el aviso confirmado para ella: se puede enviar. */
    READY,
    ;

    /** Si se puede enviar texto al PC. Solo en [READY]. */
    val sends: Boolean
        get() = this == READY

    companion object {
        /**
         * El estado de [preferences], comprobado **en este orden**, que es el de lo que hay que arreglar
         * primero: apagada ([OFF]), sin dirección ([NO_SERVER]), dirección no admitida
         * ([CLEARTEXT_REFUSED]) y aviso sin confirmar para ella ([NOT_CONFIRMED]).
         *
         * Los ajustes pasan antes por `coherent()`, porque quien lee `SettingsRepository.preferences` no
         * los recibe normalizados: una dirección escrita a mano, un servidor aceptado con espacios o un
         * modelo en blanco solo se corrigen ahí. Después, el servidor aceptado se compara con
         * [RemoteEndpoint.authority] **letra a letra y sin más**: los dos salen en minúsculas y con el
         * puerto siempre explícito, así que no hay nada que deducir, y un aceptado sin puerto
         * (`192.168.1.20`) no es el de `192.168.1.20:11434`. Deducirlo sería dar por confirmado un
         * servidor que el aviso no nombró.
         */
        fun of(preferences: UserPreferences): RemoteModelAccess {
            val coherent = preferences.coherent()
            val endpoint = RemoteEndpoint.parse(coherent.remoteLlmServerUrl)
            return when {
                !coherent.remoteLlmEnabled -> OFF
                endpoint == null -> NO_SERVER
                !endpoint.isAllowed -> CLEARTEXT_REFUSED
                coherent.remoteLlmAcceptedHost != endpoint.authority -> NOT_CONFIRMED
                else -> READY
            }
        }

        /**
         * A qué servidor y a qué modelo se envía, **solo en [READY]**; `null` en cualquier otro estado.
         * Es la única forma de construir un [RemoteModelTarget] desde los ajustes: quien tenga uno ya sabe
         * que el envío está permitido, y el modelo ya viene sin blancos —en blanco vuelve al de fábrica,
         * `RemoteModelDefaults.MODEL`—.
         */
        fun targetOf(preferences: UserPreferences): RemoteModelTarget? {
            val coherent = preferences.coherent()
            return RemoteEndpoint.parse(coherent.remoteLlmServerUrl)
                ?.takeIf { of(coherent) == READY }
                ?.let { RemoteModelTarget(serverUrl = it.baseUrl, model = coherent.remoteLlmModel) }
        }
    }
}
