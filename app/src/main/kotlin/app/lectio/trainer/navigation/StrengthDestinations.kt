package app.lectio.trainer.navigation

import kotlinx.serialization.Serializable

// Los destinos de la fuerza (fase 12, capa B; contrato de la capa B §6.2, G750), en un fichero propio y no en
// Destinations.kt, que la fase 11 también toca (docs/09 G706). Los pinta :feature:strength (NavHostWiringTest) y los
// registra `strengthGraph` dentro de `lectioGraph` (LectioNavGraphTest).
//
// **Hasta la capa G, a la sección se llega solo en Lectio dev** (G704): por el enlace profundo `lectio://strength` y
// por el acceso directo «Fuerza» del icono, los dos solo con la app depurable (`StrengthShortcut`,
// StrengthNavigation.kt). La entrada del inicio, con su comprobación por nombre en ReachableDestinationsTest, es de la
// capa G (G707).

/**
 * La sección de la fuerza: el encuadre, el PC, la batería, «Grabar» y las últimas sesiones. Es la raíz de la sección:
 * «Grabando», «Sesión terminada» y «El PC» van encima de ella.
 */
@Serializable
data object Strength

/**
 * La grabación de [sessionId], en curso. `RecordingRoute` lo recibe como argumento: renombrar la propiedad no compila,
 * en vez de dejar la pantalla sin saber qué sesión mirar.
 */
@Serializable
data class StrengthRecording(val sessionId: String)

/** «Sesión terminada» de [sessionId]: **sustituye** a la grabación en la pila, así que atrás vuelve a Fuerza. */
@Serializable
data class StrengthStopped(val sessionId: String)

/** «El PC»: la dirección y el token del servicio de la fuerza (contrato §4.5). Cuelga de Fuerza. */
@Serializable
data object StrengthPairing
