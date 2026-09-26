package app.lectio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.withDeferredRetentionProbes
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
 * debería inventarse el instante que se guarda.
 *
 * [data] es la sección 7 «Datos» (docs/07 §9, docs/03 §5), que no es un ajuste: son acciones sobre las
 * dos bases. Vive detrás de una interfaz porque necesita `ContentResolver`, y **no lanza nunca**: cada
 * operación devuelve su [DataResult], incluido el fallo. Eso no es cortesía, es que una excepción que
 * sube desde `viewModelScope` se lleva el proceso; por si alguna implementación futura lo olvidara, aquí
 * hay una segunda red que la convierte en [DataResult.Failed].
 */
@HiltViewModel
class SettingsViewModel internal constructor(
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val data: SettingsData,
) : ViewModel() {
    /**
     * El que usa Hilt. Pide la implementación concreta porque es la que el grafo sabe construir, y el
     * primario se queda con la interfaz para que el ViewModel se pueda probar con un doble.
     *
     * El ascenso a [SettingsData] no es decorativo: sin él, `this(settings, clock, data)` vuelve a
     * resolver a **este mismo** constructor —`AndroidSettingsData` es el tipo estático del argumento y
     * es la sobrecarga más específica—, y el compilador lo rechaza con un ciclo de delegación.
     */
    @Inject
    internal constructor(
        settings: SettingsRepository,
        clock: Clock,
        data: AndroidSettingsData,
    ) : this(settings, clock, data as SettingsData)

    private val expanded = MutableStateFlow<Set<SettingsSection>>(emptySet())
    private val dataState = MutableStateFlow(DataUiState())

    val uiState: StateFlow<SettingsUiState> =
        combine(settings.preferences, expanded, dataState) { prefs, open, datos ->
            SettingsUiState(loading = false, preferences = prefs, expanded = open, data = datos)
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
            is SettingsIntent.Reset -> viewModelScope.launch {
                settings.update { reset(it, intent.section, clock.instant()).coherent() }
            }
            is SettingsIntent.ToggleSection -> expanded.update { open ->
                if (intent.section in open) open - intent.section else open + intent.section
            }
            is SettingsIntent.ExportTo -> perform(DataOperation.Exporting(intent.format)) {
                data.export(intent.format, intent.uri)
            }
            is SettingsIntent.RestoreFrom -> perform(DataOperation.Restoring) { data.restore(intent.uri) }
            SettingsIntent.DismissDataResult -> dataState.update { it.copy(lastResult = null) }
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
                eyeDistanceCm = d.eyeDistanceCm,
                deferredRetentionNotificationHour = d.deferredRetentionNotificationHour,
            )
            return if (current.deferredRetentionEnabled) {
                restored
            } else {
                restored.withDeferredRetentionProbes(enabled = true, at = at)
            }
        }
    }
}
