package app.lectio.data.sessions

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ElapsedProbe
import app.lectio.domain.ProbeWriteOutcome
import app.lectio.domain.RescheduleRetention
import app.lectio.domain.RetentionCurvePoint
import app.lectio.domain.RetentionRepository
import app.lectio.domain.RetentionScheduler
import app.lectio.domain.SettingsRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * **La cola obedece al interruptor** (docs/06 §7, docs/10 §94b y §141b). Es el test del defecto que tenía
 * esta fase por las dos mitades:
 *
 *  - Apagar «Pruebas de retención diferidas» en Ajustes no cancelaba nada, así que el aviso de mañana a las
 *    9:00 llegaba igual. Un interruptor que no apaga es de las cosas que más confianza destruyen, y la
 *    sonda que se responde por un aviso que nadie quería se responde fuera de contexto: también ensucia la
 *    medida.
 *  - El arranque reponía las citas **sin mirar el interruptor**, de modo que aunque se cancelaran, el
 *    siguiente arranque las volvía a poner.
 *
 * Y del defecto menor que iba con ellas: cambiar la hora del aviso no reprogramaba lo ya encolado, así que
 * el aviso seguía llegando a la hora vieja hasta que algo más lo moviera.
 *
 * Y de un tercero, que es el de la puerta de la cola de la fase 9 (R5, docs/09 §16 G471) en esta puerta:
 * una excepción en una pasada terminaba `keepInSync` y dejaba la cola de sondas **sin vigilar** el resto
 * del proceso, sin que nada lo dijera.
 *
 * **Sin Room y sin WorkManager**, al contrario que `WorkManagerRetentionSchedulerTest`: lo que se prueba
 * aquí son las decisiones del portero —a quién se le pide encolar y a quién cancelar—, y con las filas y la
 * cola en memoria todo corre en el reloj virtual del test, sin un hilo de base de datos que devuelva el
 * control antes de tiempo. Que la cola de verdad cancele el trabajo lo prueba
 * `WorkManagerRetentionSchedulerTest`, y que `pending()` sean de verdad las sin responder,
 * `RoomRetentionRepositoryTest`.
 *
 * Se espera al portero con [dejaCorrerAlPortero] y **nunca** con `advanceUntilIdle`, por el motivo que ese
 * ayudante explica.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RetentionQueueGateTest {
    private val cita = Instant.parse("2026-09-26T18:00:00Z")
    private val informes = mutableListOf<RetentionQueueOutcome>()

    /** Dos sondas de la misma lectura sin responder: la de 24 h y la de 7 días, en orden de cita. */
    private val sondas = Sondas(
        sonda("p1", DelayBucket.HOURS_24, cita),
        sonda("p2", DelayBucket.DAYS_7, cita.plusSeconds(6 * DIA)),
    )

    @Test
    fun alArrancarConLasSondasEncendidasYSuHoraSeReponenLasCitas() = runTest {
        // La reposición de docs/03 §5.1: la base de WorkManager no se respalda, así que tras una
        // restauración las filas están y las citas no.
        val cola = arranca(ajustes(hora = 9))

        cola.puestas shouldContainExactly listOf("p1", "p2")
        cola.canceladas.shouldBeEmpty()
        informes shouldContainExactly listOf(RetentionQueueOutcome(RetentionAlertState.ALERTING, 2))
    }

    @Test
    fun alArrancarConLasSondasApagadasNoSeReponeNadaYSeVaciaLaCola() = runTest {
        // La segunda mitad del defecto. Si esto se rompiera, apagar el interruptor duraría hasta el
        // siguiente arranque y el lector no tendría forma de saber por qué le vuelven los avisos.
        val cola = arranca(ajustes(hora = 9, encendidas = false))

        cola.puestas.shouldBeEmpty()
        cola.canceladas shouldContainExactly listOf("p1", "p2")
        informes shouldContainExactly listOf(RetentionQueueOutcome(RetentionAlertState.OFF_BY_READER, 2))
    }

    @Test
    fun apagarElInterruptorCancelaLasCitasQueYaEstabanEncoladas() = runTest {
        // La primera mitad: apagarlas esta noche tiene que llevarse el aviso de mañana a las 9:00.
        val preferencias = ajustes(hora = 9)
        val cola = arranca(preferencias)
        withClue("las citas estaban puestas antes de apagar") {
            cola.puestas shouldContainExactly listOf("p1", "p2")
        }

        preferencias.update { it.copy(deferredRetentionEnabled = false) }
        dejaCorrerAlPortero()

        cola.canceladas shouldContainExactly listOf("p1", "p2")
        informes.last() shouldBe RetentionQueueOutcome(RetentionAlertState.OFF_BY_READER, 2)
    }

    @Test
    fun volverAEncenderlasDevuelveLasCitasALaCola() = runTest {
        val preferencias = ajustes(hora = 9, encendidas = false)
        val cola = arranca(preferencias)

        preferencias.update { it.copy(deferredRetentionEnabled = true) }
        dejaCorrerAlPortero()

        cola.puestas shouldContainExactly listOf("p1", "p2")
        informes.last() shouldBe RetentionQueueOutcome(RetentionAlertState.ALERTING, 2)
    }

    @Test
    fun siLasApagoLaAppElInformeNoDiceQueLasApagoElLector() = runTest {
        // docs/10 §96d pide que la desactivación automática no desaparezca en silencio, y decir el «no»
        // que no es hace creer que la app hizo algo que no hizo (docs/00 P1).
        val cola = arranca(ajustes(hora = 9, encendidas = false, apagadasPorLaApp = cita))

        cola.canceladas shouldContainExactly listOf("p1", "p2")
        informes shouldContainExactly listOf(RetentionQueueOutcome(RetentionAlertState.OFF_AFTER_MISSES, 2))
    }

    @Test
    fun cambiarLaHoraDelAvisoVuelveAProgramarLoEncolado() = runTest {
        // El defecto menor: con el aviso a las 20:00 la cita de mañana está puesta para las 20:00, y
        // pasarlo a las 9:00 tiene que mover el aviso. No mueve la cita: el instante del aviso se
        // recalcula de la fila, y el trabajo se reemplaza con el mismo objetivo absoluto.
        val preferencias = ajustes(hora = 20)
        val cola = arranca(preferencias)
        cola.puestas.clear()

        preferencias.update { it.copy(deferredRetentionNotificationHour = 9) }
        dejaCorrerAlPortero()

        cola.puestas shouldContainExactly listOf("p1", "p2")
    }

    @Test
    fun quitarLaHoraDelAvisoSacaLasCitasDeLaColaSinApagarLasSondas() = runTest {
        // Sin hora no hay aviso (docs/10 §141b), pero las sondas siguen puestas y se responden desde la
        // app: el informe dice eso y no «apagadas», que sería negar algo que sí pasa (docs/00 P1).
        val preferencias = ajustes(hora = 9)
        val cola = arranca(preferencias)

        preferencias.update { it.copy(deferredRetentionNotificationHour = null) }
        dejaCorrerAlPortero()

        cola.canceladas shouldContainExactly listOf("p1", "p2")
        informes.last() shouldBe RetentionQueueOutcome(RetentionAlertState.WAITING_FOR_APP, 2)
    }

    @Test
    fun unaHoraImposibleGuardadaPorOtraVersionNoInventaUnAviso() = runTest {
        // `SettingsStore` no pasa los ajustes por `UserPreferences.coherent` al leerlos, así que una hora
        // fuera del intervalo puede llegar. Avisar a las 23:00 porque alguien guardó un 30 sería avisar a
        // una hora que nadie eligió.
        val cola = arranca(ajustes(hora = 30))

        cola.puestas.shouldBeEmpty()
        informes shouldContainExactly listOf(RetentionQueueOutcome(RetentionAlertState.WAITING_FOR_APP, 2))
    }

    @Test
    fun unAjusteQueNoEsDeLasSondasNoMueveLaCola() = runTest {
        // Cada cambio de cualquier ajuste emite en el Flow. Sin el `distinctUntilChanged`, subir el WPM
        // objetivo reemplazaría las dos citas de la cola, y la pantalla de Ajustes escribe en cada toque.
        val preferencias = ajustes(hora = 9)
        val cola = arranca(preferencias)
        cola.puestas.clear()

        preferencias.update { it.copy(timingSampleRate = 10) }
        dejaCorrerAlPortero()

        cola.puestas.shouldBeEmpty()
        cola.canceladas.shouldBeEmpty()
        withClue("y no hay un segundo informe de algo que no ha pasado") { informes shouldHaveSize 1 }
    }

    @Test
    fun unFalloEnUnaPasadaSeInformaConSuTipoYLaPuertaSigueMirando() = runTest {
        // El mismo arreglo que R5 hizo en `SummaryQueueGate` y que dejó esta puerta sin tocar: sin él la
        // excepción terminaba `keepInSync`, y entonces apagar las pruebas diferidas no cancelaba lo encolado
        // y encenderlas o cambiar la hora no lo volvía a poner, hasta el siguiente arranque.
        val preferencias = ajustes(hora = 9)
        val cola = arranca(preferencias, cola = Cola(fallos = 1))

        withClue("solo el tipo, nunca el mensaje; y lo que no terminó no se cuenta a medias") {
            informes shouldContainExactly listOf(
                RetentionQueueOutcome(RetentionAlertState.ALERTING, 0, failure = "java.io.IOException"),
            )
        }

        preferencias.update { it.copy(deferredRetentionEnabled = false) }
        dejaCorrerAlPortero()

        withClue("la emisión siguiente sí se atiende: apagar el interruptor cancela las citas") {
            cola.canceladas shouldContainExactly listOf("p1", "p2")
            informes.last() shouldBe RetentionQueueOutcome(RetentionAlertState.OFF_BY_READER, 2)
        }
    }

    @Test
    fun unaSondaYaRespondidaNoVuelveALaCola() = runTest {
        // Se mira lo que está sin responder y no la tabla entera: una sonda respondida no se reabre, y
        // avisar de ella preguntaría otra vez por lo que el lector ya contestó.
        val unaRespondida = Sondas(
            sonda("p1", DelayBucket.HOURS_24, cita),
            sonda("p2", DelayBucket.DAYS_7, cita.plusSeconds(6 * DIA), respondidaEn = cita.plusSeconds(60)),
        )
        val cola = arranca(ajustes(hora = 9), unaRespondida)

        cola.puestas shouldContainExactly listOf("p1")
        informes shouldContainExactly listOf(RetentionQueueOutcome(RetentionAlertState.ALERTING, 1))
    }

    /**
     * Lanza el portero como lo hace `LectioApplication` —en un ámbito que nadie espera— y deja que dé su
     * primera pasada, que es la del arranque. Devuelve la cola para mirar qué se le pidió.
     */
    private fun TestScope.arranca(
        preferencias: Ajustes,
        filas: RetentionRepository = sondas,
        cola: Cola = Cola(),
    ): Cola {
        val portero = RetentionQueueGate(preferencias, filas, cola, RescheduleRetention(filas, cola))
        backgroundScope.launch { portero.keepInSync { informes += it } }
        dejaCorrerAlPortero()
        return cola
    }

    /**
     * Deja que el portero atienda lo que tenga pendiente: la pasada del arranque, o la emisión que acaba
     * de provocar un cambio de ajuste.
     *
     * Es `runCurrent()` y **no** `advanceUntilIdle()`, que es lo que rompía este test entero. En
     * kotlinx-coroutines-test 1.11, `advanceUntilIdle` para en cuanto no queda trabajo **en primer plano**,
     * y lo comprueba **antes** de ejecutar nada; el portero es lo único que corre aquí y vive en
     * `backgroundScope`, así que no había ni una tarea en primer plano de la que colgarse y la llamada
     * volvía sin haber arrancado la corrutina. Resultado: la cola salía vacía en las **dos** ramas —ni
     * citas puestas ni citas canceladas— y `informes` también, como si el portero no hiciera nada, con la
     * lógica del portero intacta. `runCurrent()` ejecuta todo lo que haya para el instante virtual de
     * ahora, de fondo incluido, que es exactamente lo que hace falta: el portero no usa `delay`.
     *
     * Los tests de los `:feature:*` no se tropiezan con esto porque su `stateIn` corre en el
     * `viewModelScope`, que sí cuenta como primer plano, o porque lanzan el recolector con un
     * `UnconfinedTestDispatcher` que arranca solo.
     */
    private fun TestScope.dejaCorrerAlPortero() = runCurrent()

    private fun ajustes(
        hora: Int?,
        encendidas: Boolean = true,
        apagadasPorLaApp: Instant? = null,
    ) = Ajustes(
        UserPreferences(
            deferredRetentionEnabled = encendidas,
            deferredRetentionNotificationHour = hora,
            deferredRetentionAutoDisabledAt = apagadasPorLaApp,
        ),
    )

    private fun sonda(
        id: String,
        bucket: DelayBucket,
        cuando: Instant,
        respondidaEn: Instant? = null,
    ) = RetentionProbeRecord(
        id = id,
        originSessionId = "s1",
        originBlockId = null,
        scheduledFor = cuando,
        completedAt = respondidaEn,
        delayBucket = bucket,
        score = null,
        questionSetId = "qs-1",
        notifiedAt = null,
    )

    /**
     * La cola del sistema, sustituida: apunta a quién se le puso cita y a quién se le quitó.
     *
     * Las primeras [fallos] citas fallan **después** de apuntarse, como falla WorkManager con la base del
     * sistema llena: la pasada se interrumpe a medias, que es el caso que la guarda de la puerta tiene que
     * cubrir.
     */
    private class Cola(private var fallos: Int = 0) : RetentionScheduler {
        val puestas = mutableListOf<String>()
        val canceladas = mutableListOf<String>()

        override suspend fun schedule(
            probeId: String,
            bucket: DelayBucket,
            at: Instant,
        ) {
            puestas += probeId
            if (fallos > 0) {
                fallos--
                throw IOException("sin espacio")
            }
        }

        override suspend fun cancel(probeId: String) {
            canceladas += probeId
        }
    }

    /**
     * Las filas en memoria. Solo implementa lo que el portero usa —las pendientes, en orden de cita, como
     * la consulta de Room— y **falla en lo demás** en vez de devolver una lista vacía: un doble que
     * contesta a lo que no le toca deja pasar un portero que mira la consulta equivocada.
     */
    private class Sondas(vararg iniciales: RetentionProbeRecord) : RetentionRepository {
        private val filas = iniciales.toList()

        override suspend fun pending(): List<RetentionProbeRecord> =
            filas.filter { it.completedAt == null }.sortedBy { it.scheduledFor }

        override suspend fun save(probe: RetentionProbeRecord) {
            error(NO_TOCA)
        }

        override suspend fun get(id: String): RetentionProbeRecord? = error(NO_TOCA)

        override suspend fun probesOf(sessionId: String): List<RetentionProbeRecord> = error(NO_TOCA)

        override suspend fun due(now: Instant): List<RetentionProbeRecord> = error(NO_TOCA)

        override fun observePending(): Flow<List<RetentionProbeRecord>> = error(NO_TOCA)

        override fun observeCurvePoints(): Flow<List<RetentionCurvePoint>> = error(NO_TOCA)

        override suspend fun elapsedProbes(
            asOf: Instant,
            since: Instant?,
            limit: Int,
        ): List<ElapsedProbe> = error(NO_TOCA)

        override suspend fun markNotified(
            id: String,
            at: Instant,
        ): ProbeWriteOutcome = error(NO_TOCA)

        override suspend fun markCompleted(
            id: String,
            at: Instant,
            score: Double?,
        ): ProbeWriteOutcome = error(NO_TOCA)

        private companion object {
            const val NO_TOCA = "el portero de la cola solo lee las sondas pendientes"
        }
    }

    /** Los ajustes en memoria, con la misma forma que los de verdad: un `Flow` que emite en cada cambio. */
    private class Ajustes(inicial: UserPreferences) : SettingsRepository {
        private val estado = MutableStateFlow(inicial)

        override val preferences: Flow<UserPreferences> = estado

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
            estado.value = transform(estado.value)
        }
    }

    private companion object {
        /** Un día en segundos, para separar las dos citas de una misma lectura. */
        const val DIA = 86_400L
    }
}
