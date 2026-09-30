package app.lectio.feature.experiments

import app.lectio.core.model.ExperimentAvailability
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.ReadingMode
import app.lectio.domain.DoneTransferTest
import app.lectio.domain.ExperimentRunner
import app.lectio.domain.TRANSFER_EVERY_MAIN
import app.lectio.domain.TransferPlan
import app.lectio.domain.TransferRequirement
import app.lectio.domain.TransferSchedule

/*
 * La lista de experimentos (docs/02 §4, docs/08 §2–§4): los cinco del catálogo, los que ya se
 * preregistraron y la ronda de pruebas de transferencia, en valores de presentación. Lo que decide
 * cada cosa vive en `:core:model` y en `:domain` —`ExperimentCatalog`, `TransferSchedule`,
 * `PlanTransferSession`—; aquí solo se traduce a lo que se pinta.
 *
 * **Ningún WPM de resultado** (CLAUDE.md regla 2): de un experimento preregistrado esta pantalla
 * enseña su nombre, sus condiciones y cuántas plazas lleva cumplidas, y ninguna medida. Los números
 * medidos son de la pantalla del informe, que los pinta por filas con su comprensión al lado.
 */

/**
 * Uno de los cinco de `ExperimentCatalog.ALL`, como se enseña en la lista.
 *
 * @property arms las condiciones que compara, en el orden del catálogo; una sola en la línea base.
 * @property sessionsPerArm las que se proponen al preregistrar; null en la línea base, que no se
 *   preregistra y no tiene dos condiciones que repartir.
 * @property segmentsNeeded los trozos curados que pide el reparto (`ExperimentRunner.segmentsNeeded`):
 *   dos por sesión de condición. null por lo mismo que [sessionsPerArm].
 */
data class CatalogRow(
    val id: ExperimentId,
    val arms: List<ReadingMode>,
    val availability: ExperimentAvailability,
    val sessionsPerArm: Int?,
    val segmentsNeeded: Int?,
)

/**
 * Un experimento ya preregistrado. Lo que se enseña de él es lo que no es una medida: cómo se llama,
 * qué compara, cuántas plazas lleva cumplidas de las que planificó y si sigue en curso.
 *
 * @property arms los **nombres** que congeló el preregistro, no [ReadingMode]: una fila de hace un año
 *   puede nombrar un modo que esta versión ya no conozca, y entonces se dice el nombre tal cual.
 * @property sessionsDone las plazas con sesión (`ExperimentSlotRecord.sessionId` no nulo).
 * @property sessionsPlanned todas las plazas del reparto: dos condiciones por sesiones por condición.
 */
data class RunRow(
    val id: String,
    val name: String,
    val arms: List<String>,
    val sessionsDone: Int,
    val sessionsPlanned: Int,
    val closed: Boolean,
)

/**
 * Por qué le falta texto a una ronda de transferencia, separado por causa, porque las dos se arreglan
 * de manera distinta (`TransferRequirement.unread`).
 *
 * @property unsigned lecturas para las que hay texto curado sin leer y **sin revisar**: lo que falta es
 *   la firma de quien lee.
 * @property noText lecturas para las que no hay ningún texto que cumpla lo que piden: lo que falta es
 *   ampliar el corpus.
 */
data class TransferMissing(
    val unsigned: Int,
    val noText: Int,
)

/**
 * La tarjeta de la prueba de transferencia (docs/08 §4).
 *
 * **Ninguno de sus estados dice qué prueba es cada lectura** (docs/10 §134c): cuenta cuántas trae la
 * ronda y cuántas se quedan fuera, y nada más. Saber cuál se está haciendo cambiaría cómo se lee, que
 * es justo lo que la prueba mide.
 *
 * **Solo [Due] se puede empezar**, porque es el único estado en el que hay lecturas que hacer: los
 * otros dos dicen qué falta y no llevan botón.
 */
sealed interface TransferCard {
    /** No toca ronda: faltan [sessionsLeft] sesiones de entrenamiento cerradas para la siguiente. */
    data class NotDue(val sessionsLeft: Int) : TransferCard

    /**
     * Toca ronda y hay texto para [readings] de sus lecturas. [missing] no es null cuando alguna se
     * queda fuera: la ronda se hace igual con las que se pueden hacer, y las demás vuelven en su turno.
     */
    data class Due(
        val readings: Int,
        val missing: TransferMissing?,
    ) : TransferCard

    /** Toca ronda y no se puede hacer ninguna de sus lecturas: se dice qué falta y por qué. */
    data class Missing(val missing: TransferMissing) : TransferCard
}

/** El contenido de la lista: lo que hay, o por qué no se pudo leer. */
sealed interface ExperimentsContent {
    data object Loading : ExperimentsContent

    /**
     * @property running el experimento en curso, si lo hay: mientras dure, ningún otro se puede
     *   preregistrar, y la pantalla lo dice con su nombre en lugar de ofrecer un botón que va a decir
     *   que no.
     */
    data class Ready(
        val catalog: List<CatalogRow>,
        val runs: List<RunRow>,
        val running: RunRow?,
        val transfer: TransferCard,
    ) : ExperimentsContent

    /** No se pudo leer: se dice en lugar de quedarse cargando, y se puede volver a intentar. */
    data object Failed : ExperimentsContent
}

/**
 * @property startingRound la sesión de la ronda se está escribiendo: no se puede volver a tocar.
 * @property roundFailed no se pudo escribir; se dice y se puede volver a intentar. Una ronda no tiene la
 *   negativa que tiene una plaza de experimento: lo que se escribe es una sesión nueva con sus filas de
 *   `transfer_test`, y no hay nada que otra lectura pueda haber ocupado (`StartTransferRound`).
 */
data class ExperimentsUiState(
    val content: ExperimentsContent = ExperimentsContent.Loading,
    val startingRound: Boolean = false,
    val roundFailed: Boolean = false,
)

sealed interface ExperimentsIntent {
    /** Abre el preregistro de esa plantilla (`ExperimentSetup`, docs/08 §2). */
    data class Preregister(val id: ExperimentId) : ExperimentsIntent

    /** Abre un experimento preregistrado con su informe (`ExperimentRun`, docs/08 §3.2). */
    data class OpenRun(val runId: String) : ExperimentsIntent

    /**
     * «Empezar la ronda»: escribe su sesión con todos sus pasos y una fila de `transfer_test` por prueba
     * (`StartTransferRound`), y la navegación va a su anfitrión. **La resuelve la ruta**, que es quien
     * puede leer el dispositivo del momento (`deviceContext`).
     */
    data object StartRound : ExperimentsIntent

    data object Retry : ExperimentsIntent

    data object Back : ExperimentsIntent
}

/**
 * De los datos del catálogo y del dominio a lo que pinta la lista. Son funciones puras: se prueban sin
 * dominio ni Compose, y el ViewModel solo les pasa lo que ya ha leído.
 */
internal object ExperimentsMapping {
    /** Los cinco, en el orden de `ExperimentCatalog.ALL`, que es el de docs/08 §3. */
    fun catalog(): List<CatalogRow> = ExperimentCatalog.ALL.map { template ->
        CatalogRow(
            id = template.id,
            arms = template.arms,
            availability = template.availability,
            sessionsPerArm = template.defaultSessionsPerArm,
            segmentsNeeded = template.defaultSessionsPerArm?.let { ExperimentRunner.segmentsNeeded(it) },
        )
    }

    /**
     * Un experimento con sus plazas. Las planificadas salen de **las plazas que hay**, no de
     * `plannedSessionsPerArm`: el reparto las escribe todas en la misma transacción que la fila, así que
     * son el mismo número, y contar las que existen no puede decir que faltan sesiones que nadie repartió.
     */
    fun run(
        record: ExperimentRunRecord,
        slots: List<ExperimentSlotRecord>,
    ): RunRow = RunRow(
        id = record.id,
        name = record.name,
        arms = record.arms,
        sessionsDone = slots.count { it.sessionId != null },
        sessionsPlanned = slots.size,
        closed = record.endedAt != null,
    )

    /** La ronda que toca, con lo que se puede hacer de ella y lo que se queda fuera. */
    fun transfer(plan: TransferPlan): TransferCard = when (plan) {
        is TransferPlan.Ready -> TransferCard.Due(plan.tests.size, missing(plan.missing))
        is TransferPlan.Missing -> TransferCard.Missing(
            checkNotNull(missing(plan.missing)) { "un plan que falta dice qué le falta" },
        )
    }

    /**
     * Cuántas sesiones de entrenamiento cerradas faltan para que toque la siguiente ronda, preguntándoselo
     * a [TransferSchedule] en vez de volver a escribir su regla: así el número no puede contradecir a la
     * tarjeta que lo dispara.
     *
     * El tope del bucle es [TRANSFER_EVERY_MAIN] porque con él basta: en el siguiente múltiplo de ese
     * periodo la prueba que lo tiene vence, y ninguna prueba ya hecha puede haberse contado a partir de un
     * recuento mayor que el de ahora. El valor de reserva no se alcanza; está para no tener que estallar.
     */
    fun sessionsUntilNextRound(
        trainingSessions: Int,
        done: List<DoneTransferTest>,
    ): Int = (1..TRANSFER_EVERY_MAIN)
        .firstOrNull { TransferSchedule.due(trainingSessions + it, done) != null }
        ?: TRANSFER_EVERY_MAIN

    /** Lo que falta, contado por causa; null cuando no falta nada. */
    private fun missing(requirements: List<TransferRequirement>): TransferMissing? = requirements
        .takeIf { it.isNotEmpty() }
        ?.let { list ->
            TransferMissing(
                unsigned = list.count { it.unread > 0 },
                noText = list.count { it.unread == 0 },
            )
        }
}
