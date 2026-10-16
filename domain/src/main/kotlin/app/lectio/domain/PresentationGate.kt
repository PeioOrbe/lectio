package app.lectio.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * La puerta de la presentación (fase 9): cuántas pantallas que miden tiempo están ahora en pantalla.
 * Es **la única** de la fase —la cola del modelo no tiene cerrojo propio— y es lo que hace que «ninguna
 * llamada al modelo con un bloque en curso» (docs/08 §8, criterio 3) se cumpla por construcción, sin
 * que el lector sepa que existe una cola.
 *
 * **Quién la sostiene.** `PresentationWindowEffects` (`:core:ui`): [enter] al entrar en la composición
 * y [exit] al salir. Lo llevan el lector con su calibración y su resumen —el de la tanda incluido: la
 * cola corre al salir de él, no entre dos trozos—, el modo 1, los ejercicios y el calentamiento. El
 * cuestionario inmediato no presenta y no la toma. Ningún ViewModel la toma a mano.
 *
 * **Quién la mira.** Siempre por constructor, y nadie lee [process] salvo `PresentationWindowEffects` y
 * el enlace de Hilt que la entrega (`SummaryModule`):
 *
 * - el área 2: la cola (`ProcessSummaryQueue`), quien la despierta (`SummaryQueueGate`) y quien encola
 *   (`EnqueueBookSummaries`);
 * - la copia diaria (`RunDailyExport`), que vuelca las dos bases enteras y escribe megabytes: hace
 *   [awaitIdle] después de decidir que toca y justo antes de escribir, y si no toca no espera.
 *
 * El contrato, para quien llama al modelo:
 *
 * - no empezar ninguna petición con [presenting] a true: [awaitIdle] antes de cada una;
 * - y otra vez antes de **tratar** cada respuesta, que también es CPU mientras alguien mide;
 * - si la puerta se ocupa durante una llamada, cancelarla y no gastar intento.
 *
 * La copia diaria solo cumple el primero: una pasada ya empezada no se interrumpe si después se abre
 * una lectura, porque es breve y cortarla dejaría un fichero a medias sin anotar.
 *
 * Es la regla 4 vista desde fuera del lector: el trabajo del modelo no temporiza nada, pero le quita
 * CPU y memoria a una línea temporal que se mide con `System.nanoTime`, y un fotograma perdido por eso
 * se anotaría como un fallo de timing de la presentación (docs/02 §2.3).
 *
 * Cuenta, no alterna: dos pantallas que presentan a la vez —la del lector y la de su calibración en
 * una transición— son dos [enter] y hacen falta dos [exit] para liberarla. Un [exit] de más no baja
 * de cero ni libera nada. `PresentationWindowEffects` tiene como clave la actividad y la vista, así
 * que un cambio de configuración da un exit/enter y un [released] espurio; es inocuo porque quien
 * trabaja vuelve a mirar la puerta antes de cada llamada.
 *
 * El constructor es público para los tests: cada uno se construye la suya y no comparte [process].
 */
class PresentationGate {
    /** Las dos formas del mismo estado cambian juntas: nadie ve un recuento de 0 con [presenting] a true. */
    private val lock = Any()
    private val count = MutableStateFlow(0)
    private val busy = MutableStateFlow(false)

    /** Cuántas pantallas que presentan están compuestas ahora. */
    val holders: StateFlow<Int> = count.asStateFlow()

    /** Si alguna presenta ([holders] > 0). Es lo que combina quien despierta la cola del modelo. */
    val presenting: StateFlow<Boolean> = busy.asStateFlow()

    /** [presenting], leído ahora. */
    val isPresenting: Boolean get() = presenting.value

    /**
     * Emite cada vez que sale la última pantalla que presentaba (de más de cero a cero), también a un
     * colector que empezó mientras se presentaba. No emite al suscribirse con la puerta ya libre: el
     * estado de ahora lo da [presenting]. Conflado como todo `StateFlow`: un enter/exit que cae entero
     * entre dos lecturas de un colector lento no se ve, y por eso nadie se fía de él para saber si
     * puede llamar al modelo, sino de [awaitIdle].
     */
    val released: Flow<Unit> = presenting.drop(1).filter { !it }.map { }

    /** Una pantalla más que presenta. */
    fun enter() {
        synchronized(lock) {
            count.value += 1
            busy.value = true
        }
    }

    /** Una menos; con ninguna dentro no hace nada. */
    fun exit() {
        synchronized(lock) {
            val holding = count.value
            if (holding == 0) return
            count.value = holding - 1
            if (holding == 1) busy.value = false
        }
    }

    /** Vuelve en cuanto no presenta nadie; al momento si ya es así. */
    suspend fun awaitIdle() {
        presenting.first { !it }
    }

    companion object {
        /**
         * La del proceso: la sostienen las pantallas (`PresentationWindowEffects`) y la entrega Hilt a
         * quien la mira. Nadie más la lee directamente.
         */
        val process: PresentationGate = PresentationGate()
    }
}
