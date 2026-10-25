package app.lectio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.withDeferredRetentionProbes
import app.lectio.core.model.withRemoteModelConfirmed
import app.lectio.domain.ProbeRemoteModel
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SettingsRepository
import app.lectio.qgen.api.ConnectionProbe
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Los ajustes se guardan siempre coherentes ([coherent]): mínimo por debajo del máximo, el WPM
 * inicial entre los dos y el tope de velocidad por debajo de lo que deja el suelo de palabra.
 *
 * El [clock] es de la fase 7 y solo lo usa la retención diferida: encender o apagar sus sondas deja
 * escrito **cuándo** y, encendiéndolas, desde cuándo cuentan las omisiones de docs/10 §96d
 * ([withDeferredRetentionProbes]). Es el único ajuste que necesita saber qué hora es, y por eso el
 * interruptor tiene su propio intent en vez de ser un [SettingsIntent.Change] más: una pantalla no
 * debería inventarse el instante que se guarda. Desde la fase 9 lo usa también la confirmación del aviso
 * de docs/10 §147b, por lo mismo: estampa desde cuándo está encendido el modelo del PC.
 *
 * [data] es la sección 7 «Datos» (docs/07 §9, docs/03 §5), que no es un ajuste: son acciones sobre las
 * dos bases. Vive detrás de una interfaz porque necesita `ContentResolver`, y **no lanza nunca**: cada
 * operación devuelve su [DataResult], incluido el fallo. Eso no es cortesía, es que una excepción que
 * sube desde `viewModelScope` se lleva el proceso; por si alguna implementación futura lo olvidara, aquí
 * hay una segunda red que la convierte en [DataResult.Failed]. Por [data] se lee también el registro local
 * de fallos de Diagnóstico (docs/10 §30b), con su propia segunda red.
 *
 * [probeRemote] es «Probar conexión» de la sección 8 (fase 9). Tiene la misma segunda red: una excepción
 * del adaptador sale como [ConnectionProbe.Unreachable] con su mensaje, nunca sube.
 *
 * **La sección 8 no es un [SettingsIntent.Change] más** y tiene sus propios intents ([RemoteModelIntent]):
 * los campos guardan un borrador hasta «Guardar» —normalizar la dirección a cada tecla la reescribiría
 * mientras se escribe—, y encender la función no la enciende: abre el aviso, y solo confirmarlo la enciende
 * ([withRemoteModelConfirmed], que estampa `remoteLlmAcceptedAt`). Sin ese instante la cola no sabe desde
 * cuándo contar lo leído, y encender enviaría de golpe meses de lectura (decisiones de la fase 9).
 */
@HiltViewModel
class SettingsViewModel internal constructor(
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val data: SettingsData,
    private val probeRemote: ProbeRemoteModel,
) : ViewModel() {
    /**
     * El que usa Hilt. Pide la implementación concreta porque es la que el grafo sabe construir, y el
     * primario se queda con la interfaz para que el ViewModel se pueda probar con un doble.
     *
     * El ascenso a [SettingsData] no es decorativo: sin él, `this(settings, clock, data, probe)` vuelve a
     * resolver a **este mismo** constructor —`AndroidSettingsData` es el tipo estático del argumento y
     * es la sobrecarga más específica—, y el compilador lo rechaza con un ciclo de delegación.
     *
     * [ProbeRemoteModel] lo provee el módulo de la cola del modelo del PC (`SummaryModule`, en
     * `:data:sessions`), con el `BookQuestionModel` que trae `:qgen:remote` al grafo de `:app`.
     */
    @Inject
    internal constructor(
        settings: SettingsRepository,
        clock: Clock,
        data: AndroidSettingsData,
        probe: ProbeRemoteModel,
    ) : this(settings, clock, data as SettingsData, probe)

    private val expanded = MutableStateFlow<Set<SettingsSection>>(emptySet())
    private val dataState = MutableStateFlow(DataUiState())
    private val remote = MutableStateFlow(RemoteForm())

    /** El diálogo del registro de fallos de Diagnóstico, o null si está cerrado. */
    private val failureLog = MutableStateFlow<FailureLogView?>(null)

    /**
     * La prueba de conexión en marcha: editar un campo la cancela, porque su resultado ya no hablaría de lo
     * que hay escrito.
     */
    private var probeJob: Job? = null

    val uiState: StateFlow<SettingsUiState> =
        combine(settings.preferences, expanded, dataState, remote, failureLog) { prefs, open, datos, form, log ->
            SettingsUiState(
                loading = false,
                preferences = prefs,
                expanded = open,
                data = datos,
                advanced = form.shownWith(prefs.coherent()),
                failureLog = log,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState())

    init {
        // La marca de la copia diaria se lee una vez y al entrar: no cambia mientras Ajustes está
        // abierto, porque quien la mueve es el trabajador diario y no esta pantalla.
        viewModelScope.launch { dataState.update { it.copy(dailyBackup = data.dailyBackupStatus()) } }
    }

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.Change -> viewModelScope.launch { settings.update { intent.transform(it).coherent() } }
            is SettingsIntent.SetDeferredRetention -> viewModelScope.launch {
                settings.update { it.withDeferredRetentionProbes(intent.enabled, clock.instant()).coherent() }
            }
            is SettingsIntent.Reset -> restoreDefaults(intent.section)
            is SettingsIntent.ToggleSection -> expanded.update { open ->
                if (intent.section in open) open - intent.section else open + intent.section
            }
            is SettingsIntent.ExportTo -> perform(DataOperation.Exporting(intent.format)) {
                data.export(intent.format, intent.uri)
            }
            is SettingsIntent.RestoreFrom -> perform(DataOperation.Restoring) { data.restore(intent.uri) }
            SettingsIntent.DismissDataResult -> dataState.update { it.copy(lastResult = null) }
            is RemoteModelIntent -> onRemoteIntent(intent)
            is FailureLogIntent -> onFailureLogIntent(intent)
            // Los resuelve la navegación o la Route: abrir un selector del sistema, pedir un permiso o
            // llevar a los ajustes de la aplicación no son cosa del ViewModel, que no tiene actividad.
            SettingsIntent.Back,
            SettingsIntent.OpenTimingCheck,
            is SettingsIntent.ExportRequested,
            SettingsIntent.RestoreRequested,
            SettingsIntent.RequestNotificationAccess,
            SettingsIntent.OpenSystemNotificationSettings,
            -> Unit
        }
    }

    /**
     * «Avanzado / experimental» (docs/07 §9, sección 8; docs/10 §145–§147).
     *
     * Lo que se escribe en los ajustes pasa siempre por [coherent], y el encendido solo por
     * [withRemoteModelConfirmed]: no hay otro camino que ponga `remoteLlmEnabled` a `true`.
     */
    private fun onRemoteIntent(intent: RemoteModelIntent) {
        when (intent) {
            is SettingsIntent.EditRemoteUrl -> edit { it.copy(url = intent.text, problem = null) }
            is SettingsIntent.EditRemoteModel -> edit { it.copy(model = intent.text) }
            SettingsIntent.SaveRemote -> viewModelScope.launch { saveRemote() }
            is SettingsIntent.SetRemoteEnabled -> viewModelScope.launch { setRemoteEnabled(intent.enabled) }
            SettingsIntent.ReviewRemoteHost -> viewModelScope.launch {
                val saved = settings.preferences.first().coherent()
                remote.update {
                    it.copy(confirmation = RemoteConfirmation.of(saved.remoteLlmServerUrl, saved.remoteLlmModel))
                }
            }
            SettingsIntent.ConfirmRemoteHost -> viewModelScope.launch { confirmRemoteHost() }
            SettingsIntent.DismissRemoteDialog -> remote.update { it.copy(confirmation = null) }
            SettingsIntent.ProbeRemote -> startProbe()
        }
    }

    /**
     * El registro de fallos de Diagnóstico (docs/10 §30b). Se lee **cada vez que se abre**: crece mientras la
     * aplicación vive, y una copia leída al entrar en Ajustes enseñaría lo de entonces.
     *
     * La lectura tiene la misma segunda red que «Datos»: el contrato de [SettingsData] dice que no lanza, y si
     * lanzara, el diálogo se abre vacío en vez de llevarse el proceso desde `viewModelScope`. Compartir lo
     * resuelve la Route, que es quien tiene una actividad.
     */
    @Suppress("TooGenericExceptionCaught") // la segunda red del KDoc de la clase: nada puede subir
    private fun onFailureLogIntent(intent: FailureLogIntent) {
        when (intent) {
            SettingsIntent.OpenFailureLog -> viewModelScope.launch {
                val text = try {
                    data.failureLog()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    null
                }
                failureLog.value = FailureLogView.of(text)
            }
            SettingsIntent.DismissFailureLog -> failureLog.value = null
            is SettingsIntent.ShareFailureLog -> Unit
        }
    }

    /**
     * Un cambio en un campo. Lo que se probó con lo escrito antes deja de valer, y se quita de la pantalla
     * —y se cancela si estaba en marcha—: «Conectado» junto a una dirección que no es la que se probó diría
     * algo que nadie ha comprobado (docs/00 P1).
     */
    private fun edit(change: (RemoteForm) -> RemoteForm) {
        probeJob?.cancel()
        probeJob = null
        remote.update { change(it).copy(probe = ProbeUiState.Idle) }
    }

    /**
     * «Guardar»: los dos borradores a los ajustes, normalizados por [coherent], y los campos pasan a
     * enseñar lo guardado —la dirección tal como quedó: `192.168.1.20` se ve como
     * `http://192.168.1.20:11434`—.
     *
     * Una dirección que no sirve **se guarda igual**, y se dice por qué no sirve: es lo que `coherent()`
     * hace a propósito, guardar lo escrito para que Ajustes lo enseñe. Vacía no es un problema al guardar:
     * es como sale de fábrica, y con la función encendida lo dice la línea de estado.
     *
     * Con la función encendida y otra dirección, lo guardado queda sin confirmar
     * ([RemoteModelAccess.NOT_CONFIRMED]) —no se envía nada— y se abre el aviso de §147b para ella.
     *
     * **Bajar de `https` a `http` con el mismo `host:puerto` también lo deja sin confirmar** (G486, G488,
     * docs/10 §147b). El servidor aceptado es solo la autoridad, sin esquema, así que para [RemoteModelAccess]
     * los dos son el mismo servidor confirmado; pero el aviso que se confirmó para `https` no dijo que el texto
     * viajaría sin cifrar, y la cola empezaría a enviarlo en claro sin que el lector hubiera visto esa frase.
     * Por eso, en la misma escritura, se vacía el servidor aceptado: la función sigue encendida,
     * `remoteLlmAcceptedAt` no se mueve —lo conserva [coherent] mientras siga encendida—, y el aviso se abre
     * para la dirección nueva con su línea de `http`. Confirmarlo vuelve a pasar por
     * [withRemoteModelConfirmed], que tampoco mueve el instante.
     *
     * Subir de `http` a `https` no pide nada: el aviso confirmado ya decía más de lo que hace falta.
     *
     * Lo que esto deja, a propósito: si el lector baja a `http` y responde «No enviar», volver después a
     * `https` también le pedirá el aviso, porque el servidor aceptado quedó vacío. Es lo conservador. Un ajuste
     * que llegue con ese salto por otro camino —Auto Backup restaurando el proto— trae la dirección y el
     * aceptado juntos y no pasa por aquí, ni se corrige lo guardado antes de este arreglo.
     */
    private suspend fun saveRemote() {
        val form = remote.value
        settings.update { current ->
            val updated = current.copy(
                remoteLlmServerUrl = form.url ?: current.remoteLlmServerUrl,
                remoteLlmModel = form.model ?: current.remoteLlmModel,
            ).coherent()
            if (downgradedToCleartext(current.remoteLlmServerUrl, updated.remoteLlmServerUrl)) {
                updated.copy(remoteLlmAcceptedHost = "").coherent()
            } else {
                updated
            }
        }
        val saved = settings.preferences.first().coherent()
        val address = saved.remoteLlmServerUrl
        val unconfirmed = RemoteModelAccess.of(saved) == RemoteModelAccess.NOT_CONFIRMED
        remote.update {
            it.settledAgainst(saved).copy(
                problem = AddressProblem.of(address).takeUnless { address.isBlank() },
                confirmation = RemoteConfirmation.of(address, saved.remoteLlmModel).takeIf { unconfirmed },
            )
        }
    }

    /**
     * El interruptor. Encender comprueba la dirección **del campo**, que es la que el aviso nombraría y la
     * que se guardaría al confirmar; si no sirve, dice por qué y no abre nada. Apagar escribe `false` y
     * [coherent] borra el servidor aceptado y desde cuándo: volver a encender vuelve a pedir el aviso
     * aunque la dirección sea la misma (docs/10 §147b, «al activar»).
     */
    private suspend fun setRemoteEnabled(enabled: Boolean) {
        if (!enabled) {
            settings.update { it.copy(remoteLlmEnabled = false).coherent() }
            remote.update { it.copy(confirmation = null) }
            return
        }
        val saved = settings.preferences.first().coherent()
        remote.update { form ->
            val address = form.url ?: saved.remoteLlmServerUrl
            val problem = AddressProblem.of(address)
            form.copy(
                problem = problem,
                confirmation = RemoteConfirmation.of(address, form.model ?: saved.remoteLlmModel)
                    .takeIf { problem == null },
            )
        }
    }

    /**
     * «Enviar a host:puerto». Escribe lo que el aviso fijó al abrirse ([RemoteConfirmation]) por el único
     * camino que enciende la función, [withRemoteModelConfirmed]: si estaba apagada estampa desde cuándo
     * (`remoteLlmAcceptedAt`), y si solo cambiaba de dirección lo deja donde estaba.
     */
    private suspend fun confirmRemoteHost() {
        val confirmation = remote.value.confirmation ?: return
        settings.update {
            it.copy(remoteLlmModel = confirmation.model)
                .withRemoteModelConfirmed(confirmation.serverUrl, confirmation.host, clock.instant())
                .coherent()
        }
        val saved = settings.preferences.first().coherent()
        remote.update { it.settledAgainst(saved).copy(problem = null, confirmation = null) }
    }

    /**
     * «Probar conexión» con lo que hay escrito ([ProbeRemoteModel] usa lo guardado para el campo que no se
     * ha tocado). Una a la vez: un segundo toque mientras corre no es una segunda intención.
     */
    @Suppress("TooGenericExceptionCaught") // la segunda red del KDoc de la clase: nada puede subir
    private fun startProbe() {
        if (remote.value.probe == ProbeUiState.Running) return
        val form = remote.value
        remote.update { it.copy(probe = ProbeUiState.Running) }
        probeJob = viewModelScope.launch {
            val result = try {
                probeRemote(serverUrl = form.url, modelName = form.model)
            } catch (cancelled: CancellationException) {
                // Cancelar no es un fallo y no deja resultado: o se editó un campo o el ámbito se cierra.
                throw cancelled
            } catch (failure: Exception) {
                ConnectionProbe.Unreachable(failure.message.orEmpty())
            }
            remote.update { it.copy(probe = ProbeUiState.Done(result)) }
        }
    }

    /**
     * «Restaurar» de una sección. En «Avanzado» también se vacían los borradores, se cierra el aviso y se
     * olvida la prueba: lo que enseñaban era de los ajustes que se acaban de devolver a fábrica.
     */
    private fun restoreDefaults(section: SettingsSection) {
        if (section == SettingsSection.ADVANCED) {
            probeJob?.cancel()
            probeJob = null
            remote.value = RemoteForm()
        }
        viewModelScope.launch { settings.update { reset(it, section, clock.instant()).coherent() } }
    }

    /**
     * Una operación de «Datos» a la vez, con su resultado al acabar.
     *
     * **Con una en marcha, la siguiente se descarta**: dos exportaciones leerían las mismas bases dos
     * veces por nada y dos restauraciones competirían por la misma transacción. No se encola, porque un
     * segundo toque no es una segunda intención.
     *
     * El resultado anterior se borra **al empezar** y no al acabar: dejarlo en pantalla mientras corre la
     * siguiente haría leer el informe de la anterior como si fuera el de esta.
     */
    @Suppress("TooGenericExceptionCaught") // la red de la que habla el KDoc de la clase: nada puede subir
    private fun perform(
        operation: DataOperation,
        body: suspend () -> DataResult,
    ) {
        if (dataState.value.running != null) return
        dataState.update { it.copy(running = operation, lastResult = null) }
        viewModelScope.launch {
            val result = try {
                body()
            } catch (cancelled: CancellationException) {
                // Cancelar no es un fallo y no deja resultado: el ámbito se está cerrando.
                throw cancelled
            } catch (failure: Exception) {
                DataResult.Failed(operation, failure.message)
            }
            dataState.update { it.copy(running = null, lastResult = result) }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /**
         * Si pasar de [before] a [after] es bajar de `https` a `http` **con el mismo** `host:puerto`
         * ([RemoteEndpoint.authority]). Con otra autoridad no hace falta mirarlo: el servidor aceptado ya no
         * coincide y [RemoteModelAccess] da sin confirmar por sí solo. Una dirección que no se entiende no es
         * un cambio de esquema.
         */
        fun downgradedToCleartext(
            before: String,
            after: String,
        ): Boolean {
            val previous = RemoteEndpoint.parse(before)
            val next = RemoteEndpoint.parse(after)
            return previous != null &&
                next != null &&
                previous.authority == next.authority &&
                previous.scheme == RemoteEndpoint.HTTPS &&
                next.scheme == RemoteEndpoint.HTTP
        }

        /**
         * Vuelve a los valores por defecto de una sección y deja el resto como está. [at] es el instante
         * en que se tocó «Restaurar»: lo necesita la retención diferida de Entrenamiento, que al volver a
         * quedar encendida reinicia el recuento de omisiones desde ahí.
         */
        fun reset(
            current: UserPreferences,
            section: SettingsSection,
            at: Instant,
        ): UserPreferences {
            val d = UserPreferences()
            return when (section) {
                SettingsSection.SPEED -> current.copy(
                    minWpm = d.minWpm,
                    maxWpm = d.maxWpm,
                    wpmStep = d.wpmStep,
                    defaultWpm = d.defaultWpm,
                    volumeKeysAdjustWpm = d.volumeKeysAdjustWpm,
                    hapticsEnabled = d.hapticsEnabled,
                )
                SettingsSection.TIMING -> current.copy(
                    timingMode = d.timingMode, minWordMillis = d.minWordMillis, maxWordFactor = d.maxWordFactor,
                    lengthWeight = d.lengthWeight, referenceChars = d.referenceChars, syllableWeight = d.syllableWeight,
                    commaExtraMillis = d.commaExtraMillis, semicolonExtraMillis = d.semicolonExtraMillis,
                    periodExtraMillis = d.periodExtraMillis, paragraphExtraMillis = d.paragraphExtraMillis,
                    rareWordExtraMillis = d.rareWordExtraMillis, numberExtraMillis = d.numberExtraMillis,
                    sentenceInitialFactor = d.sentenceInitialFactor,
                )
                SettingsSection.ORP -> current.copy(
                    orpEnabled = d.orpEnabled,
                    orpStrategyId = d.orpStrategyId,
                    orpProportion = d.orpProportion,
                    orpCustomOffset = d.orpCustomOffset,
                    orpCustomMaxIndex = d.orpCustomMaxIndex,
                    orpAbStrategyA = d.orpAbStrategyA,
                    orpAbStrategyB = d.orpAbStrategyB,
                    centerGuideVisible = d.centerGuideVisible,
                )
                SettingsSection.GROUPING -> current.copy(
                    wordsPerFixation = d.wordsPerFixation,
                    chunkTimingId = d.chunkTimingId,
                    fixationsPerLine = d.fixationsPerLine,
                    guideLevel = d.guideLevel,
                )
                SettingsSection.APPEARANCE -> current.copy(
                    fontFamily = d.fontFamily,
                    fontSizeSp = d.fontSizeSp,
                    letterSpacingEm = d.letterSpacingEm,
                    horizontalMarginDp = d.horizontalMarginDp,
                    readerTheme = d.readerTheme,
                    appThemeMode = d.appThemeMode,
                )
                SettingsSection.TRAINING -> resetTraining(current, d, at)
                // «Datos» no tiene ningún ajuste: exportar y restaurar son acciones (docs/07 §9,
                // sección 7). La sección no enseña «Restaurar» —lo dice `SettingsSection.resettable`—,
                // así que aquí no se llega; la rama existe porque el compilador la pide, y devuelve lo
                // que había en vez de nada: restaurar la nada no puede borrar un ajuste de otra sección.
                SettingsSection.DATA -> current
                SettingsSection.ADVANCED -> resetAdvanced(current, d)
            }
        }

        /**
         * Entrenamiento: todo lo que la sección enseña (docs/07 §9, «Restaurar» restaura lo que la
         * sección tiene en pantalla) —el trozo, la comprensión, la sesión que se ofrece primero, la
         * distancia y, desde la fase 7, la retención diferida—.
         *
         * Las sondas vuelven a quedar como al instalar por el mismo camino que el interruptor de la
         * pantalla, y no por un `copy`: si estaban apagadas, encenderlas borra la constancia de quién
         * las apagó y reinicia el recuento de omisiones (docs/10 §96d). Si ya estaban encendidas no hay
         * omisiones que perdonar, y el «cuenta desde» se queda donde estaba: «Restaurar» no puede
         * inventarse que la racha empieza hoy.
         */
        fun resetTraining(
            current: UserPreferences,
            d: UserPreferences,
            at: Instant,
        ): UserPreferences {
            val restored = current.copy(
                chunkMinWords = d.chunkMinWords,
                chunkMaxWords = d.chunkMaxWords,
                scoreFormulaId = d.scoreFormulaId,
                questionsPerBlock = d.questionsPerBlock,
                confidenceRatingEnabled = d.confidenceRatingEnabled,
                defaultSessionKind = d.defaultSessionKind,
                trainingCorpusFirst = d.trainingCorpusFirst,
                eyeDistanceCm = d.eyeDistanceCm,
                deferredRetentionNotificationHour = d.deferredRetentionNotificationHour,
            )
            return if (current.deferredRetentionEnabled) {
                restored
            } else {
                restored.withDeferredRetentionProbes(enabled = true, at = at)
            }
        }

        /**
         * «Avanzado / experimental»: los cinco ajustes del modelo del PC a fábrica —apagado, sin
         * dirección, el modelo de partida, sin servidor aceptado y sin «desde cuándo»—. Apagado es como
         * sale de fábrica (docs/10 §145c), y volver a encenderlo pide otra vez el aviso.
         */
        fun resetAdvanced(
            current: UserPreferences,
            d: UserPreferences,
        ): UserPreferences = current.copy(
            remoteLlmEnabled = d.remoteLlmEnabled,
            remoteLlmServerUrl = d.remoteLlmServerUrl,
            remoteLlmModel = d.remoteLlmModel,
            remoteLlmAcceptedHost = d.remoteLlmAcceptedHost,
            remoteLlmAcceptedAt = d.remoteLlmAcceptedAt,
        )
    }
}

/**
 * Lo que la sección 8 tiene en pantalla y no está en los ajustes.
 *
 * Los dos borradores son **null mientras no se toquen**, y null es «lo guardado»: así no hay que copiar los
 * ajustes al formulario la primera vez —y no hay carrera entre esa copia y lo que el lector escriba antes
 * de que los ajustes lleguen—, y después de guardar basta con volver a null para que el campo enseñe lo que
 * quedó escrito, ya normalizado.
 */
private data class RemoteForm(
    val url: String? = null,
    val model: String? = null,
    val problem: AddressProblem? = null,
    val probe: ProbeUiState = ProbeUiState.Idle,
    val confirmation: RemoteConfirmation? = null,
) {
    /** El estado de la sección con los ajustes [saved], ya coherentes. */
    fun shownWith(saved: UserPreferences): AdvancedUiState = AdvancedUiState(
        urlDraft = url ?: saved.remoteLlmServerUrl,
        modelDraft = model ?: saved.remoteLlmModel,
        access = RemoteModelAccess.of(saved),
        savedHost = RemoteEndpoint.parse(saved.remoteLlmServerUrl)?.authority,
        addressProblem = problem,
        probe = probe,
        confirmation = confirmation,
    )

    /**
     * Los borradores que ya dicen lo mismo que [saved] se sueltan, y el campo pasa a enseñar lo guardado.
     * Lo mismo quiere decir **después de normalizar**, con el propio [coherent] y no con una copia de su
     * regla: `192.168.1.20` y `http://192.168.1.20:11434` son la misma dirección. Uno que ya no dice lo
     * mismo —porque el lector siguió escribiendo mientras se guardaba— se queda: soltarlo borraría lo que
     * acaba de escribir.
     */
    fun settledAgainst(saved: UserPreferences): RemoteForm = copy(
        url = url?.takeUnless { draft ->
            saved.copy(remoteLlmServerUrl = draft).coherent().remoteLlmServerUrl == saved.remoteLlmServerUrl
        },
        model = model?.takeUnless { draft ->
            saved.copy(remoteLlmModel = draft).coherent().remoteLlmModel == saved.remoteLlmModel
        },
    )
}
