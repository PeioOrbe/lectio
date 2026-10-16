package app.lectio.feature.settings

import app.lectio.core.model.UserPreferences
import app.lectio.domain.ExportFormat
import app.lectio.domain.ProbeRemoteModel
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SettingsRepository
import app.lectio.qgen.api.BookQuestionModel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.ConnectionProbe
import app.lectio.qgen.api.DigestRequest
import app.lectio.qgen.api.ModelOutcome
import app.lectio.qgen.api.RemoteModelTarget
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** El instante del reloj fijo: lo que se comprueba es qué se estampa, no que el reloj avance. */
private val NOW: Instant = Instant.parse("2026-09-30T10:15:30Z")

/** Desde cuándo estaba encendida la función en los casos que parten de encendida. */
private val SINCE: Instant = Instant.parse("2026-09-29T08:00:00Z")

/** El modelo de partida según docs/10 §146, escrito a mano: el test se ajusta al documento, no a la constante. */
private const val FACTORY_MODEL = "qwen3.5:9b"

/** La función encendida, confirmada para el PC de casa y lista para enviar. */
private val READY = UserPreferences(
    remoteLlmEnabled = true,
    remoteLlmServerUrl = "http://192.168.1.20:11434",
    remoteLlmModel = "llama3.1:8b",
    remoteLlmAcceptedHost = "192.168.1.20:11434",
    remoteLlmAcceptedAt = SINCE,
)

/** La función encendida y confirmada para un servidor por `https`, en la red local para poder bajar a `http`. */
private val SECURE_READY = UserPreferences(
    remoteLlmEnabled = true,
    remoteLlmServerUrl = "https://pc.local:443",
    remoteLlmModel = "llama3.1:8b",
    remoteLlmAcceptedHost = "pc.local:443",
    remoteLlmAcceptedAt = SINCE,
)

/**
 * La sección 8 «Avanzado / experimental» de Ajustes (docs/07 §9; fase 9): el modelo del PC que escribe las
 * preguntas del libro (docs/10 §145–§148), a través del ViewModel y con los ajustes de verdad.
 *
 * Lo que vigila, por orden de lo que costaría fallarlo:
 *  - **encender no enciende**: abre el aviso de §147b con `host:puerto`, y solo confirmarlo escribe
 *    `remoteLlmEnabled`, el servidor aceptado y **desde cuándo** (`remoteLlmAcceptedAt`), que es lo que dice
 *    a la cola qué libros enviar. «No enviar» no escribe nada;
 *  - cambiar la dirección con la función encendida deja el envío **sin confirmar** —no se envía nada— y
 *    vuelve a pedir el aviso, sin mover el «desde cuándo»; también bajar de `https` a `http` con el mismo
 *    `host:puerto`, porque el aviso confirmado no dijo que el texto viajaría sin cifrar;
 *  - una dirección que no sirve no deja encender, y se dice por qué: vacía, que no se entiende o `http`
 *    fuera de la red local (regla 7);
 *  - «Probar conexión» prueba lo escrito y no lo guardado, enseña lo que dijo el servidor y **nunca**
 *    deja subir una excepción;
 *  - «Restaurar» de la sección apaga la función y devuelve el modelo de partida.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AdvancedSettingsTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    // --- Encender: el aviso de docs/10 §147b ---

    "encender con una dirección válida abre el aviso con host:puerto y no enciende hasta confirmar" {
        val rig = Rig()
        val state = rig.after(SettingsIntent.EditRemoteUrl("192.168.1.20"), SettingsIntent.SetRemoteEnabled(true))
        state.confirmation.shouldNotBeNull().host shouldBe "192.168.1.20:11434"
        withClue("hasta confirmar no se escribe nada: ni el interruptor, ni la dirección, ni el consentimiento") {
            rig.saved shouldBe UserPreferences()
        }
        state.enabled shouldBe false
    }

    "confirmar enciende con el servidor aceptado y estampa desde cuándo" {
        val rig = Rig()
        val state = rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.20"),
            SettingsIntent.SetRemoteEnabled(true),
            SettingsIntent.ConfirmRemoteHost,
        )
        rig.saved.remoteLlmEnabled shouldBe true
        rig.saved.remoteLlmServerUrl shouldBe "http://192.168.1.20:11434"
        rig.saved.remoteLlmAcceptedHost shouldBe "192.168.1.20:11434"
        withClue("sin el instante, la cola no sabe desde cuándo contar lo leído y no enviaría nada") {
            rig.saved.remoteLlmAcceptedAt shouldBe NOW
        }
        state.access shouldBe RemoteModelAccess.READY
        state.confirmation.shouldBeNull()
        withClue("el campo pasa a enseñar la dirección tal como quedó guardada") {
            state.urlDraft shouldBe "http://192.168.1.20:11434"
        }
    }

    "«No enviar» lo deja apagado y no escribe nada" {
        val rig = Rig()
        val state = rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.20"),
            SettingsIntent.SetRemoteEnabled(true),
            SettingsIntent.DismissRemoteDialog,
        )
        rig.saved shouldBe UserPreferences()
        state.confirmation.shouldBeNull()
        state.access shouldBe RemoteModelAccess.OFF
    }

    "confirmar guarda también el modelo escrito: la pantalla no enseña uno mientras la cola usa otro" {
        val rig = Rig()
        rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.20"),
            SettingsIntent.EditRemoteModel("llama3.1:8b"),
            SettingsIntent.SetRemoteEnabled(true),
            SettingsIntent.ConfirmRemoteHost,
        )
        rig.saved.remoteLlmModel shouldBe "llama3.1:8b"
    }

    "https admite cualquier servidor, y el aviso no dice «sin cifrar»" {
        val state = Rig().after(
            SettingsIntent.EditRemoteUrl("https://ollama.example.org"),
            SettingsIntent.SetRemoteEnabled(true),
        )
        val confirmation = state.confirmation.shouldNotBeNull()
        confirmation.host shouldBe "ollama.example.org:443"
        confirmation.cleartext shouldBe false
    }

    "con http dentro de la red local el aviso sí dice que viaja sin cifrar" {
        val state = Rig().after(SettingsIntent.EditRemoteUrl("192.168.1.20"), SettingsIntent.SetRemoteEnabled(true))
        state.confirmation.shouldNotBeNull().cleartext shouldBe true
    }

    // --- Direcciones que no sirven ---

    "http a una IP pública no deja encender y dice que es por el cifrado" {
        val rig = Rig()
        val state = rig.after(
            SettingsIntent.EditRemoteUrl("http://8.8.8.8:11434"),
            SettingsIntent.SetRemoteEnabled(true),
        )
        state.addressProblem shouldBe AddressProblem.CLEARTEXT
        state.confirmation.shouldBeNull()
        rig.saved shouldBe UserPreferences()
    }

    "una dirección vacía o que no se entiende tampoco deja encender, cada una con su motivo" {
        listOf(
            "" to AddressProblem.EMPTY,
            "   " to AddressProblem.EMPTY,
            "http://192.168.1.20:11434/api" to AddressProblem.MALFORMED,
            "ftp://192.168.1.20" to AddressProblem.MALFORMED,
            "mi pc" to AddressProblem.MALFORMED,
        ).forEach { (address, problem) ->
            val rig = Rig()
            val state = rig.after(SettingsIntent.EditRemoteUrl(address), SettingsIntent.SetRemoteEnabled(true))
            withClue("«$address»") {
                state.addressProblem shouldBe problem
                state.confirmation.shouldBeNull()
                rig.saved shouldBe UserPreferences()
            }
        }
    }

    "editar la dirección quita el error, que era de lo escrito antes" {
        val state = Rig().after(
            SettingsIntent.EditRemoteUrl("http://8.8.8.8"),
            SettingsIntent.SetRemoteEnabled(true),
            SettingsIntent.EditRemoteUrl("http://192.168.1.20"),
        )
        state.addressProblem.shouldBeNull()
    }

    "la regla de las direcciones es la de RemoteEndpoint: red local en claro, cualquier sitio con https" {
        AddressProblem.of("192.168.1.20") shouldBe null
        AddressProblem.of("http://10.0.2.2:11434") shouldBe null
        AddressProblem.of("http://mipc.local") shouldBe null
        AddressProblem.of("https://8.8.8.8") shouldBe null
        AddressProblem.of("http://8.8.8.8") shouldBe AddressProblem.CLEARTEXT
        AddressProblem.of("http://10.0.0.1.nip.io") shouldBe AddressProblem.CLEARTEXT
    }

    // --- Guardar ---

    "guardar escribe los dos borradores normalizados, y los campos enseñan lo guardado" {
        val rig = Rig()
        val state = rig.after(
            SettingsIntent.EditRemoteUrl(" 192.168.1.20 "),
            SettingsIntent.EditRemoteModel("  llama3.1:8b "),
            SettingsIntent.SaveRemote,
        )
        rig.saved.remoteLlmServerUrl shouldBe "http://192.168.1.20:11434"
        rig.saved.remoteLlmModel shouldBe "llama3.1:8b"
        state.urlDraft shouldBe "http://192.168.1.20:11434"
        state.modelDraft shouldBe "llama3.1:8b"
        withClue("con la función apagada, guardar no pide confirmar nada ni la enciende") {
            state.confirmation.shouldBeNull()
            rig.saved.remoteLlmEnabled shouldBe false
        }
    }

    "un modelo en blanco se guarda como el de partida" {
        val rig = Rig(READY)
        rig.after(SettingsIntent.EditRemoteModel("   "), SettingsIntent.SaveRemote)
        rig.saved.remoteLlmModel shouldBe FACTORY_MODEL
    }

    "una dirección que no sirve se guarda igual, y se dice por qué no sirve" {
        val rig = Rig()
        val state = rig.after(SettingsIntent.EditRemoteUrl("http://8.8.8.8"), SettingsIntent.SaveRemote)
        rig.saved.remoteLlmServerUrl shouldBe "http://8.8.8.8:11434"
        state.addressProblem shouldBe AddressProblem.CLEARTEXT
    }

    "guardar la dirección vacía no es un error: es como sale de fábrica" {
        val state = Rig(UserPreferences(remoteLlmServerUrl = "http://192.168.1.20:11434"))
            .after(SettingsIntent.EditRemoteUrl(""), SettingsIntent.SaveRemote)
        state.addressProblem.shouldBeNull()
    }

    // --- Cambiar de dirección con la función encendida ---

    "cambiar la dirección con la función encendida la deja sin confirmar y vuelve a ofrecer el aviso" {
        val rig = Rig(READY)
        val state = rig.after(SettingsIntent.EditRemoteUrl("192.168.1.30"), SettingsIntent.SaveRemote)
        rig.saved.remoteLlmServerUrl shouldBe "http://192.168.1.30:11434"
        rig.saved.remoteLlmEnabled shouldBe true
        withClue("el consentimiento es de un servidor y no de cualquiera: a este no se envía nada") {
            state.access shouldBe RemoteModelAccess.NOT_CONFIRMED
        }
        state.savedHost shouldBe "192.168.1.30:11434"
        state.confirmation.shouldNotBeNull().host shouldBe "192.168.1.30:11434"
    }

    "confirmar el cambio acepta el servidor nuevo y no mueve desde cuándo" {
        val rig = Rig(READY)
        rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.30"),
            SettingsIntent.SaveRemote,
            SettingsIntent.ConfirmRemoteHost,
        )
        rig.saved.remoteLlmAcceptedHost shouldBe "192.168.1.30:11434"
        withClue("lo leído desde entonces se leyó encendido: moverlo dejaría fuera de la cola lo de entre medias") {
            rig.saved.remoteLlmAcceptedAt shouldBe SINCE
        }
    }

    "«No enviar» tras cambiar la dirección la deja sin confirmar, y «Confirmar» vuelve a abrir el aviso" {
        val rig = Rig(READY)
        val dismissed = rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.30"),
            SettingsIntent.SaveRemote,
            SettingsIntent.DismissRemoteDialog,
        )
        dismissed.access shouldBe RemoteModelAccess.NOT_CONFIRMED
        dismissed.confirmation.shouldBeNull()
        rig.saved.remoteLlmAcceptedHost shouldBe "192.168.1.20:11434"
        val reviewed = rig.after(SettingsIntent.ReviewRemoteHost)
        reviewed.confirmation.shouldNotBeNull().host shouldBe "192.168.1.30:11434"
    }

    "guardar la misma dirección con la función encendida no pide confirmar otra vez" {
        val rig = Rig(READY)
        val state = rig.after(SettingsIntent.EditRemoteModel("qwen3:8b"), SettingsIntent.SaveRemote)
        state.confirmation.shouldBeNull()
        state.access shouldBe RemoteModelAccess.READY
        rig.saved.remoteLlmModel shouldBe "qwen3:8b"
    }

    // --- Bajar a http con el mismo host:puerto (docs/10 §147b, G486, G488) ---

    "bajar de https a http con el mismo host:puerto deja el envío sin confirmar y el aviso dice «sin cifrar»" {
        val rig = Rig(SECURE_READY)
        val state = rig.after(SettingsIntent.EditRemoteUrl("http://pc.local:443"), SettingsIntent.SaveRemote)
        rig.saved.remoteLlmServerUrl shouldBe "http://pc.local:443"
        withClue("la función sigue encendida: lo que cambia es que hay que volver a confirmar") {
            rig.saved.remoteLlmEnabled shouldBe true
        }
        withClue("el aviso confirmado para https no dijo que el texto viajaría en claro: hasta confirmar, nada sale") {
            state.access shouldBe RemoteModelAccess.NOT_CONFIRMED
        }
        val confirmation = state.confirmation.shouldNotBeNull()
        confirmation.host shouldBe "pc.local:443"
        confirmation.cleartext shouldBe true
        withClue("lo leído desde entonces se leyó encendido: el «desde cuándo» no se mueve") {
            rig.saved.remoteLlmAcceptedAt shouldBe SINCE
        }
    }

    "confirmar el aviso tras bajar a http vuelve a READY sin mover desde cuándo" {
        val rig = Rig(SECURE_READY)
        val state = rig.after(
            SettingsIntent.EditRemoteUrl("http://pc.local:443"),
            SettingsIntent.SaveRemote,
            SettingsIntent.ConfirmRemoteHost,
        )
        state.access shouldBe RemoteModelAccess.READY
        state.confirmation.shouldBeNull()
        rig.saved.remoteLlmAcceptedHost shouldBe "pc.local:443"
        rig.saved.remoteLlmAcceptedAt shouldBe SINCE
    }

    "subir de http a https con el mismo host:puerto sigue confirmado y no abre el aviso" {
        val rig = Rig(READY)
        val state = rig.after(SettingsIntent.EditRemoteUrl("https://192.168.1.20:11434"), SettingsIntent.SaveRemote)
        rig.saved.remoteLlmServerUrl shouldBe "https://192.168.1.20:11434"
        withClue("el aviso confirmado para http ya decía más de lo que hace falta") {
            state.access shouldBe RemoteModelAccess.READY
            state.confirmation.shouldBeNull()
        }
        rig.saved.remoteLlmAcceptedAt shouldBe SINCE
    }

    // --- Apagar ---

    "apagar borra el servidor aceptado y desde cuándo, y volver a encender pide el aviso con la misma dirección" {
        val rig = Rig(READY)
        rig.after(SettingsIntent.SetRemoteEnabled(false))
        rig.saved.remoteLlmEnabled shouldBe false
        rig.saved.remoteLlmAcceptedHost shouldBe ""
        rig.saved.remoteLlmAcceptedAt.shouldBeNull()
        rig.saved.remoteLlmServerUrl shouldBe "http://192.168.1.20:11434"
        val again = rig.after(SettingsIntent.SetRemoteEnabled(true))
        again.confirmation.shouldNotBeNull().host shouldBe "192.168.1.20:11434"
        rig.saved.remoteLlmEnabled shouldBe false
    }

    // --- «Probar conexión» ---

    "«Probar conexión» usa lo escrito y no lo guardado" {
        val rig = Rig(READY)
        val state = rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.30"),
            SettingsIntent.EditRemoteModel("qwen3:8b"),
            SettingsIntent.ProbeRemote,
        )
        rig.model.probed shouldBe listOf(RemoteModelTarget("http://192.168.1.30:11434", "qwen3:8b"))
        state.probe shouldBe ProbeUiState.Done(ConnectionProbe.Ready("0.12.3", "qwen3:8b"))
        withClue("probar no guarda nada ni pide el aviso: no envía texto (docs/10 §147b)") {
            rig.saved shouldBe READY
            state.confirmation.shouldBeNull()
        }
    }

    "«Probar conexión» sin tocar los campos prueba lo guardado" {
        val rig = Rig(READY)
        rig.after(SettingsIntent.ProbeRemote)
        rig.model.probed shouldBe listOf(RemoteModelTarget("http://192.168.1.20:11434", "llama3.1:8b"))
    }

    "«Probar conexión» enseña lo que dijo el servidor: listo, sin el modelo o sin respuesta" {
        listOf(
            ConnectionProbe.Ready("0.12.3", "llama3.1:8b"),
            ConnectionProbe.ModelMissing("0.12.3", "llama3.1:8b", listOf("qwen3.5:9b")),
            ConnectionProbe.Unreachable("connect timed out"),
            ConnectionProbe.NotOllama("404"),
        ).forEach { reply ->
            val rig = Rig(READY, FakeBookQuestionModel(answer = { reply }))
            rig.after(SettingsIntent.ProbeRemote).probe shouldBe ProbeUiState.Done(reply)
        }
    }

    "una dirección rechazada no llega al adaptador: no se abre ninguna conexión" {
        val rig = Rig()
        val state = rig.after(SettingsIntent.EditRemoteUrl("http://8.8.8.8"), SettingsIntent.ProbeRemote)
        state.probe shouldBe ProbeUiState.Done(ConnectionProbe.NotAllowed("8.8.8.8"))
        rig.model.probed.shouldBeEmpty()
    }

    "una excepción del adaptador sale como «no responde» con su mensaje, y la pantalla sigue viva" {
        val rig = Rig(READY, FakeBookQuestionModel(answer = { error("el socket se cerró") }))
        rig.after(SettingsIntent.ProbeRemote).probe shouldBe
            ProbeUiState.Done(ConnectionProbe.Unreachable("el socket se cerró"))
    }

    "con una prueba en marcha, un segundo toque no lanza otra" {
        val gate = CompletableDeferred<Unit>()
        val rig = Rig(READY, FakeBookQuestionModel(gate = gate))
        val state = rig.after(SettingsIntent.ProbeRemote, SettingsIntent.ProbeRemote)
        state.probe shouldBe ProbeUiState.Running
        rig.model.probed.size shouldBe 1
        gate.complete(Unit)
    }

    "editar un campo con una prueba en marcha la cancela: su resultado ya no hablaría de lo escrito" {
        val gate = CompletableDeferred<Unit>()
        val rig = Rig(READY, FakeBookQuestionModel(gate = gate))
        rig.after(SettingsIntent.ProbeRemote, SettingsIntent.EditRemoteUrl("192.168.1.30")).probe shouldBe
            ProbeUiState.Idle
        gate.complete(Unit)
        rig.after().probe shouldBe ProbeUiState.Idle
    }

    "editar un campo quita el resultado de la prueba anterior" {
        val state = Rig(READY).after(SettingsIntent.ProbeRemote, SettingsIntent.EditRemoteModel("qwen3:8b"))
        state.probe shouldBe ProbeUiState.Idle
    }

    // --- Lo que la sección enseña de los ajustes guardados ---

    "el estado habla de lo guardado y no de lo escrito" {
        val state = Rig(READY).after(SettingsIntent.EditRemoteUrl("http://8.8.8.8"))
        state.access shouldBe RemoteModelAccess.READY
        state.savedHost shouldBe "192.168.1.20:11434"
        state.urlDraft shouldBe "http://8.8.8.8"
    }

    "sin tocar los campos enseñan lo guardado, con el modelo en blanco como el de partida" {
        val state = Rig(UserPreferences(remoteLlmServerUrl = "http://192.168.1.20:11434", remoteLlmModel = ""))
            .after()
        state.urlDraft shouldBe "http://192.168.1.20:11434"
        state.modelDraft shouldBe FACTORY_MODEL
    }

    // --- «Restaurar» ---

    "«Restaurar» de Avanzado apaga la función, vacía la dirección y devuelve qwen3.5:9b" {
        val rig = Rig(READY)
        val state = rig.after(
            SettingsIntent.EditRemoteUrl("192.168.1.30"),
            SettingsIntent.Reset(SettingsSection.ADVANCED),
        )
        rig.saved.remoteLlmEnabled shouldBe false
        rig.saved.remoteLlmServerUrl shouldBe ""
        rig.saved.remoteLlmModel shouldBe FACTORY_MODEL
        rig.saved.remoteLlmAcceptedHost shouldBe ""
        rig.saved.remoteLlmAcceptedAt.shouldBeNull()
        withClue("los borradores eran de los ajustes que se acaban de restaurar") {
            state.urlDraft shouldBe ""
            state.modelDraft shouldBe FACTORY_MODEL
        }
    }

    "«Restaurar» de Avanzado no toca las demás secciones" {
        val rig = Rig(READY.copy(defaultWpm = 425, chunkMinWords = 900))
        rig.after(SettingsIntent.Reset(SettingsSection.ADVANCED))
        rig.saved.defaultWpm shouldBe 425
        rig.saved.chunkMinWords shouldBe 900
    }

    "«Restaurar» de otra sección no toca el modelo del PC" {
        listOf(SettingsSection.SPEED, SettingsSection.TRAINING, SettingsSection.DATA).forEach { section ->
            val rig = Rig(READY)
            rig.after(SettingsIntent.Reset(section))
            withClue("$section") {
                rig.saved.remoteLlmEnabled shouldBe true
                rig.saved.remoteLlmServerUrl shouldBe READY.remoteLlmServerUrl
                rig.saved.remoteLlmModel shouldBe READY.remoteLlmModel
                rig.saved.remoteLlmAcceptedHost shouldBe READY.remoteLlmAcceptedHost
                rig.saved.remoteLlmAcceptedAt shouldBe SINCE
            }
        }
    }

    "«Avanzado» tiene «Restaurar»: tiene ajustes que restaurar" {
        SettingsSection.ADVANCED.resettable shouldBe true
    }
})

/**
 * El adaptador de `:qgen:remote`, doblado: apunta a qué se le pidió probar y contesta [answer]. [gate] deja
 * la prueba **a medias** mientras nadie lo complete, que es lo que hace comprobable qué pasa con una prueba
 * en marcha. Ajustes no resume nada: pedírselo es un error del test.
 *
 * Interno y no privado porque `SettingsViewModelTest` construye el ViewModel con él.
 */
internal class FakeBookQuestionModel(
    private val gate: CompletableDeferred<Unit>? = null,
    private val answer: (RemoteModelTarget) -> ConnectionProbe = { ConnectionProbe.Ready("0.12.3", it.model) },
) : BookQuestionModel {
    val probed = mutableListOf<RemoteModelTarget>()

    override suspend fun digestChunk(
        target: RemoteModelTarget,
        request: ChunkDigestRequest,
    ): ModelOutcome = error("Ajustes no resume nada: solo prueba la conexión")

    override suspend fun digest(
        target: RemoteModelTarget,
        request: DigestRequest,
    ): ModelOutcome = error("Ajustes no resume nada: solo prueba la conexión")

    override suspend fun probe(target: RemoteModelTarget): ConnectionProbe {
        probed += target
        gate?.await()
        return answer(target)
    }
}

/** El ViewModel de Ajustes con unos ajustes en memoria, un reloj fijo y el adaptador doblado. */
private class Rig(
    initial: UserPreferences = UserPreferences(),
    val model: FakeBookQuestionModel = FakeBookQuestionModel(),
) {
    private val settings = MemorySettings(initial)
    private val viewModel = SettingsViewModel(
        settings,
        Clock.fixed(NOW, ZoneOffset.UTC),
        NoData,
        ProbeRemoteModel(settings, model),
    )

    /** Lo que hay guardado ahora. */
    val saved: UserPreferences get() = settings.current

    /**
     * Lo que la sección enseña después de [intents], **con un suscriptor puesto**: sin él `stateIn` no
     * compone nada y se comprobaría el estado inicial creyendo comprobar el resultado. Suscriptor sin
     * confinar, como el `Dispatchers.Main` del test: lo lanzado corre al lanzarse.
     */
    fun after(vararg intents: SettingsIntent): AdvancedUiState {
        val job = viewModel.uiState.launchIn(CoroutineScope(Dispatchers.Unconfined))
        return try {
            intents.forEach(viewModel::onIntent)
            viewModel.uiState.value.advanced
        } finally {
            job.cancel()
        }
    }
}

private class MemorySettings(initial: UserPreferences) : SettingsRepository {
    private val state = MutableStateFlow(initial)

    override val preferences: Flow<UserPreferences> = state

    val current: UserPreferences get() = state.value

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        state.value = transform(state.value)
    }
}

/** «Datos» no interviene en esta sección: si alguien exporta o restaura aquí, el test está mal. */
private object NoData : SettingsData {
    override suspend fun dailyBackupStatus(): DailyBackupStatus = DailyBackupStatus.Unknown

    override suspend fun export(
        format: ExportFormat,
        uri: String,
    ): DataResult = error("«Avanzado» no exporta nada")

    override suspend fun restore(uri: String): DataResult = error("«Avanzado» no restaura nada")

    override suspend fun failureLog(): String? = null
}
