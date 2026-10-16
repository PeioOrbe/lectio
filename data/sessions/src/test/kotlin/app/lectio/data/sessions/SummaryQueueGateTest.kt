package app.lectio.data.sessions

import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.withRemoteModelConfirmed
import app.lectio.domain.BookSummaryEnqueuer
import app.lectio.domain.PresentationGate
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SummaryQueueScheduler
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
 * **La cola del modelo del PC obedece a los ajustes y a la puerta de la presentación** (fase 9, docs/10
 * §145–§148, arreglos 2 y 8). Es el test de lo que la puerta de la cola promete:
 *
 *  - **Encola lo leído sin que nadie llame a `enqueueRead`.** El lector no sabe que existe una cola, así que
 *    si la puerta no encontrara lo leído desde que se confirmó el aviso, el primer trozo de un libro nuevo no
 *    se encolaría nunca: `enqueueAllInPipeline` solo ve los textos que ya tienen filas.
 *  - **Sin instante de confirmación no se envía nada hacia atrás**: nunca `Instant.EPOCH`, que mandaría al PC
 *    todo lo leído en meses.
 *  - **Con alguien presentando no se despierta la cola**, y al soltar la puerta sí (regla 4).
 *  - **Nada sale sin el aviso confirmado** para ese servidor (docs/10 §147b).
 *  - **Apagar la función quita el trabajo**, y un ajuste que no es de la cola no la mueve.
 *  - **Un fallo en una pasada no la mata** (R5): se informa con su tipo y la siguiente emisión lo reintenta.
 *
 * Que la puerta encuentre de verdad el libro leído después de confirmar, y no el leído antes, lo prueba
 * `EnqueueBookSummariesTest` en `:domain` con las filas; aquí se prueba que la puerta **lo pide**, con qué
 * instante y en qué orden. **Sin Room y sin WorkManager**, como `RetentionQueueGateTest`: todo corre en el
 * reloj virtual del test. Que la cola de verdad no interrumpa una pasada en curso lo prueba
 * `WorkManagerSummarySchedulerTest`.
 *
 * Se espera a la puerta con [dejaCorrer] y **nunca** con `advanceUntilIdle`, por lo que explica
 * `RetentionQueueGateTest`: la puerta vive en `backgroundScope` y `advanceUntilIdle` no la arrancaría.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SummaryQueueGateTest {
    private val llamadas = mutableListOf<String>()
    private val informes = mutableListOf<SummaryQueueOutcome>()
    private val puerta = PresentationGate()

    @Test
    fun apagadaQuitaElTrabajoYNoEncolaNada() = runTest {
        arranca(Ajustes(UserPreferences()))

        llamadas shouldContainExactly listOf(CANCEL)
        informes shouldContainExactly listOf(SummaryQueueOutcome(RemoteModelAccess.OFF, false, 0, false))
    }

    @Test
    fun listaYSinNadiePresentandoEncolaLoLeidoDesdeQueSeConfirmoYDespiertaLaCola() = runTest {
        // El arreglo 8: primero lo leído desde la confirmación —lo único que ve el primer trozo de un libro
        // nuevo—, después lo que ya estaba en curso y después el kick. Con el kick antes, la pasada
        // arrancaría sin las filas que se acaban de encolar.
        arranca(Ajustes(lista()), leidas = 2, enCurso = 1)

        llamadas shouldContainExactly listOf(touched(CONFIRMADO), PIPELINE, KICK)
        withClue("las filas nuevas son las de las dos llamadas") {
            informes shouldContainExactly listOf(SummaryQueueOutcome(RemoteModelAccess.READY, false, 3, true))
        }
    }

    @Test
    fun sinInstanteDeConfirmacionNoSeEnviaNadaHaciaAtras() = runTest {
        // Unos ajustes listos sin `remoteLlmAcceptedAt`, guardados por una versión que no lo tenía: pedir lo
        // leído desde Instant.EPOCH mandaría al PC todo el historial. Lo que ya estaba en curso sí sigue.
        arranca(Ajustes(lista().copy(remoteLlmAcceptedAt = null)))

        llamadas shouldContainExactly listOf(PIPELINE, KICK)
    }

    @Test
    fun conAlguienPresentandoNoSeDespiertaLaColaYAlSoltarLaPuertaSi() = runTest {
        puerta.enter()
        arranca(Ajustes(lista()))

        withClue("regla 4: ni encolar ni despertar mientras alguien lee") { llamadas.shouldBeEmpty() }
        informes shouldContainExactly listOf(SummaryQueueOutcome(RemoteModelAccess.READY, true, 0, false))

        puerta.exit()
        dejaCorrer()

        llamadas shouldContainExactly listOf(touched(CONFIRMADO), PIPELINE, KICK)
        informes.last() shouldBe SummaryQueueOutcome(RemoteModelAccess.READY, false, 0, true)
    }

    @Test
    fun cadaLiberacionDeLaPuertaVuelveABuscarLoLeido() = runTest {
        // Es lo que encola el trozo que se acaba de terminar: el lector no llama a nadie al cerrarlo.
        arranca(Ajustes(lista()))
        llamadas.clear()

        puerta.enter()
        dejaCorrer()
        withClue("mientras se lee, nada") { llamadas.shouldBeEmpty() }
        puerta.exit()
        dejaCorrer()

        llamadas shouldContainExactly listOf(touched(CONFIRMADO), PIPELINE, KICK)
    }

    @Test
    fun sinElAvisoConfirmadoParaEseServidorNiSeEncolaNiSeDespiertaNada() = runTest {
        // Las tres formas de no poder enviar, cada una con su puerta: ni un kick, ni una fila, ni un cancel.
        val casos = mapOf(
            RemoteModelAccess.NOT_CONFIRMED to lista().copy(remoteLlmAcceptedHost = "192.168.1.30:11434"),
            RemoteModelAccess.NO_SERVER to lista().copy(remoteLlmServerUrl = ""),
            RemoteModelAccess.CLEARTEXT_REFUSED to lista().copy(
                remoteLlmServerUrl = "http://8.8.8.8:11434",
                remoteLlmAcceptedHost = "8.8.8.8:11434",
            ),
        )
        for ((acceso, ajustes) in casos) {
            val llamadasDelCaso = mutableListOf<String>()
            val informesDelCaso = mutableListOf<SummaryQueueOutcome>()
            val portero = SummaryQueueGate(
                Ajustes(ajustes),
                PresentationGate(),
                Encolador(llamadasDelCaso),
                Cola(llamadasDelCaso),
            )
            backgroundScope.launch { portero.keepInSync { informesDelCaso += it } }
            dejaCorrer()

            withClue(acceso) {
                llamadasDelCaso.shouldBeEmpty()
                informesDelCaso shouldContainExactly listOf(SummaryQueueOutcome(acceso, false, 0, false))
            }
        }
    }

    @Test
    fun confirmarElAvisoEnAjustesDespiertaLaColaDesdeEseInstante() = runTest {
        // El camino de Ajustes (A2-T12), con la misma función: de apagada a lista, y el instante que se
        // estampa al confirmar es el que la puerta pasa a enqueueTouchedSince.
        val ajustes = Ajustes(UserPreferences())
        arranca(ajustes)
        llamadas.clear()

        ajustes.update { it.withRemoteModelConfirmed(SERVIDOR, AUTORIDAD, CONFIRMADO).coherent() }
        dejaCorrer()

        llamadas shouldContainExactly listOf(touched(CONFIRMADO), PIPELINE, KICK)
    }

    @Test
    fun apagarLaFuncionQuitaElTrabajo() = runTest {
        val ajustes = Ajustes(lista())
        arranca(ajustes)
        llamadas.clear()

        ajustes.update { it.copy(remoteLlmEnabled = false) }
        dejaCorrer()

        llamadas shouldContainExactly listOf(CANCEL)
        informes.last().access shouldBe RemoteModelAccess.OFF
    }

    @Test
    fun unAjusteQueNoEsDeLaColaNoLaVuelveADespertar() = runTest {
        // Cada cambio de cualquier ajuste emite en el Flow, y la pantalla de Ajustes escribe en cada toque:
        // sin el distinctUntilChanged, subir la letra encolaría y despertaría la cola otra vez.
        val ajustes = Ajustes(lista())
        arranca(ajustes)
        llamadas.clear()

        ajustes.update { it.copy(fontSizeSp = it.fontSizeSp + 2f) }
        dejaCorrer()

        llamadas.shouldBeEmpty()
        withClue("y no hay un segundo informe de algo que no ha pasado") { informes shouldHaveSize 1 }
    }

    @Test
    fun cambiarDeModeloVuelveADespertarLaCola() = runTest {
        // Una pasada que paró porque lo que contesta no entiende la petición no reintenta sola
        // (QueueStop.SERVER_INCOMPATIBLE), y la del modelo ausente lo hace con backoff: la cola vuelve a arrancar
        // cuando cambian los ajustes, y cambiar de modelo no cambia el estado.
        val ajustes = Ajustes(lista())
        arranca(ajustes)
        llamadas.clear()

        ajustes.update { it.copy(remoteLlmModel = "llama3.1:8b") }
        dejaCorrer()

        llamadas shouldContainExactly listOf(touched(CONFIRMADO), PIPELINE, KICK)
    }

    @Test
    fun apagadaEntrarYSalirDelLectorNoTocaLaCola() = runTest {
        // Es como viene de fábrica: sin esto, cada lectura cancelaría dos veces un trabajo que no existe.
        arranca(Ajustes(UserPreferences()))
        llamadas.clear()

        puerta.enter()
        dejaCorrer()
        puerta.exit()
        dejaCorrer()

        llamadas.shouldBeEmpty()
        informes shouldHaveSize 1
    }

    @Test
    fun unFalloEnUnaPasadaSeInformaConSuTipoYLaPuertaSigueMirando() = runTest {
        // R5: sin esto la excepción terminaba keepInSync, y el resto del proceso ni se encolaba lo leído ni se
        // despertaba la cola, y apagar la función no quitaba el trabajo, sin que nada lo dijera.
        val portero = SummaryQueueGate(Ajustes(lista()), puerta, Encolador(llamadas, fallos = 1), Cola(llamadas))
        backgroundScope.launch { portero.keepInSync { informes += it } }
        dejaCorrer()

        withClue("solo el tipo, nunca el mensaje; y lo que no terminó no se cuenta a medias") {
            informes shouldContainExactly listOf(
                SummaryQueueOutcome(RemoteModelAccess.READY, false, 0, false, failure = "java.io.IOException"),
            )
        }
        withClue("con el fallo al encolar, la cola no se despierta") {
            llamadas shouldContainExactly listOf(touched(CONFIRMADO))
        }

        puerta.enter()
        dejaCorrer()
        puerta.exit()
        dejaCorrer()

        withClue("la liberación siguiente vuelve a encolar y a despertar la cola") {
            llamadas shouldContainExactly listOf(touched(CONFIRMADO), touched(CONFIRMADO), PIPELINE, KICK)
            informes.last() shouldBe SummaryQueueOutcome(RemoteModelAccess.READY, false, 0, true)
        }
    }

    /**
     * Lanza la puerta como lo hace `LectioApplication` —en un ámbito que nadie espera— y deja que dé su
     * primera pasada, que es la del arranque.
     */
    private fun TestScope.arranca(
        ajustes: Ajustes,
        leidas: Int = 0,
        enCurso: Int = 0,
    ) {
        val portero = SummaryQueueGate(ajustes, puerta, Encolador(llamadas, leidas, enCurso), Cola(llamadas))
        backgroundScope.launch { portero.keepInSync { informes += it } }
        dejaCorrer()
    }

    /**
     * `runCurrent()` y no `advanceUntilIdle()`: la puerta es lo único que corre y vive en `backgroundScope`, y
     * `advanceUntilIdle` no espera a lo que corre de fondo (el porqué entero, en `RetentionQueueGateTest`).
     */
    private fun TestScope.dejaCorrer() = runCurrent()

    /** Encendida, con un servidor de la red local y el aviso confirmado para él: [RemoteModelAccess.READY]. */
    private fun lista(): UserPreferences = UserPreferences().withRemoteModelConfirmed(SERVIDOR, AUTORIDAD, CONFIRMADO)

    /**
     * Quien encola, sustituido: apunta a qué se le pidió, en el mismo registro que la cola, para poder mirar
     * el orden. [enqueueRead] **falla**: la puerta no encola un texto suelto, y un doble que contestara a todo
     * dejaría pasar una puerta que llamara al método equivocado.
     */
    private class Encolador(
        private val registro: MutableList<String>,
        private val leidas: Int = 0,
        private val enCurso: Int = 0,
        private var fallos: Int = 0,
    ) : BookSummaryEnqueuer {
        override suspend fun enqueueRead(textId: String): Int = error("la puerta no encola un texto suelto")

        override suspend fun enqueueAllInPipeline(): Int {
            registro += PIPELINE
            return enCurso
        }

        /** Las primeras [fallos] llamadas fallan como falla una escritura con el almacenamiento lleno. */
        override suspend fun enqueueTouchedSince(since: Instant): Int {
            registro += touched(since)
            if (fallos > 0) {
                fallos--
                throw IOException("sin espacio")
            }
            return leidas
        }
    }

    /** La cola del sistema, sustituida: apunta cada kick y cada cancelación. La puerta nunca encadena pasadas. */
    private class Cola(private val registro: MutableList<String>) : SummaryQueueScheduler {
        override suspend fun kick() {
            registro += KICK
        }

        override suspend fun continueAfterCurrent() {
            error("encadenar pasadas es del trabajador, no de la puerta")
        }

        override suspend fun cancel() {
            registro += CANCEL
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
        const val SERVIDOR = "http://192.168.1.20:11434"
        const val AUTORIDAD = "192.168.1.20:11434"
        val CONFIRMADO: Instant = Instant.parse("2026-09-30T10:00:00Z")

        const val PIPELINE = "pipeline"
        const val KICK = "kick"
        const val CANCEL = "cancel"

        /** Lo que apunta una llamada a `enqueueTouchedSince`: el instante es lo que se comprueba. */
        fun touched(since: Instant) = "touched:$since"
    }
}
