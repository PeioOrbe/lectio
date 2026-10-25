package app.lectio.feature.settings

import app.lectio.core.model.ChunkSizeLimits
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ExportFormat
import app.lectio.domain.ProbeRemoteModel
import app.lectio.domain.RestoreNotice
import app.lectio.domain.RestoreReport
import app.lectio.domain.SettingsRepository
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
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

/**
 * El instante que el ViewModel guardaría: con un reloj fijo, lo que se comprueba es **qué** se escribe y
 * no que el reloj avance.
 */
private val NOW: Instant = Instant.parse("2026-09-25T10:15:30Z")

/**
 * El ViewModel con los ajustes y «Datos» que se le pasen. «Probar conexión» (fase 9) lleva el adaptador del
 * modelo del PC doblado ([FakeBookQuestionModel]): estos tests no lo tocan, y lo que hace se comprueba en
 * `AdvancedSettingsTest`.
 */
private fun viewModel(
    settings: SettingsRepository,
    data: SettingsData = FakeData(),
) = SettingsViewModel(
    settings,
    Clock.fixed(NOW, ZoneOffset.UTC),
    data,
    ProbeRemoteModel(settings, FakeBookQuestionModel()),
)

/**
 * Lo que la sección «Datos» tiene en pantalla después de [act], **con un suscriptor puesto**:
 * `stateIn(WhileSubscribed)` no compone nada sin suscriptor, y sin él `uiState.value` se quedaría en el
 * estado inicial y el test comprobaría un valor por defecto creyendo que comprueba el resultado.
 *
 * Suscriptor sin confinar, como el `Dispatchers.Main` del test: lo que el ViewModel lanza corre al
 * lanzarse, así que al volver de [act] no queda nada a medias más que lo que esté esperando a propósito.
 */
private fun observed(
    viewModel: SettingsViewModel,
    act: () -> Unit,
): DataUiState = shown(viewModel, act).data

/** Como [observed], pero la pantalla entera: el registro de fallos no es de «Datos». */
private fun shown(
    viewModel: SettingsViewModel,
    act: () -> Unit,
): SettingsUiState {
    val job = viewModel.uiState.launchIn(CoroutineScope(Dispatchers.Unconfined))
    return try {
        act()
        viewModel.uiState.value
    } finally {
        job.cancel()
    }
}

/** Un informe sin nada dentro, para los casos en que lo que se comprueba no es su contenido. */
private val NOTHING_RESTORED = RestoreReport(written = emptyMap(), skipped = emptyMap(), notices = emptyList())

/**
 * La mitad de Android de «Datos», doblada: apunta con qué se la llamó y devuelve lo que se le diga.
 *
 * [gate] deja una operación **a medias** mientras nadie lo complete, que es lo que hace comprobable que
 * dos operaciones a la vez no ocurren. [onFailureLog] es lo que devuelve el registro de fallos cada vez que
 * se lee, y [failureLogReads] cuántas veces se leyó.
 */
private class FakeData(
    private val status: DailyBackupStatus = DailyBackupStatus.Unknown,
    private val gate: CompletableDeferred<Unit>? = null,
    private val onExport: (ExportFormat) -> DataResult = { DataResult.Exported(it) },
    private val onRestore: () -> DataResult = { DataResult.Restored(NOTHING_RESTORED) },
    private val onFailureLog: () -> String? = { null },
) : SettingsData {
    val exported = mutableListOf<Pair<ExportFormat, String>>()
    val restored = mutableListOf<String>()
    var failureLogReads = 0
        private set

    override suspend fun dailyBackupStatus(): DailyBackupStatus = status

    override suspend fun export(
        format: ExportFormat,
        uri: String,
    ): DataResult {
        exported += format to uri
        gate?.await()
        return onExport(format)
    }

    override suspend fun restore(uri: String): DataResult {
        restored += uri
        gate?.await()
        return onRestore()
    }

    override suspend fun failureLog(): String? {
        failureLogReads++
        return onFailureLog()
    }
}

/**
 * La sección de Entrenamiento (docs/07 §9): el tamaño del trozo (docs/10 §68d), la sesión que
 * «Entrenar» ofrece primero y la distancia a la pantalla (fase 6) se guardan coherentes, y «Restaurar»
 * devuelve todo lo que la sección enseña sin tocar el resto. De la fase 7, las sondas diferidas, que no
 * son un ajuste suelto: el interruptor deja escrito quién las apagó y desde cuándo cuentan las omisiones
 * de docs/10 §96d.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "el mínimo del trozo se guarda tal cual mientras quepa por debajo del máximo" {
        val settings = FakeSettings()
        viewModel(settings).onIntent(SettingsIntent.Change { it.copy(chunkMinWords = 300) })
        settings.current.chunkMinWords shouldBe 300
        settings.current.chunkMaxWords shouldBe UserPreferences().chunkMaxWords
    }

    "un mínimo por encima del máximo no se guarda: el máximo sube para dejar la separación mínima" {
        val settings = FakeSettings()
        viewModel(settings).onIntent(SettingsIntent.Change { it.copy(chunkMinWords = 1_200) })
        settings.current.chunkMinWords shouldBe 1_200
        settings.current.chunkMaxWords shouldBeGreaterThanOrEqual 1_200 + ChunkSizeLimits.MIN_SPAN
    }

    "«Restaurar» en Entrenamiento devuelve el tamaño del trozo y deja los demás ajustes como estaban" {
        val settings = FakeSettings(UserPreferences(chunkMinWords = 900, chunkMaxWords = 1_500, defaultWpm = 425))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        val defaults = UserPreferences()
        settings.current.chunkMinWords shouldBe defaults.chunkMinWords
        settings.current.chunkMaxWords shouldBe defaults.chunkMaxWords
        settings.current.defaultWpm shouldBe 425
    }

    "«Restaurar» en Entrenamiento devuelve todo lo que la sección enseña, no solo el trozo (docs/07 §9)" {
        val touched = UserPreferences(
            chunkMinWords = 900,
            chunkMaxWords = 1_500,
            scoreFormulaId = "thresholded_v1",
            questionsPerBlock = 8,
            confidenceRatingEnabled = false,
            defaultSessionKind = SessionPlanKind.SHORT,
            trainingCorpusFirst = true,
            eyeDistanceCm = 42,
            defaultWpm = 425,
        )
        val settings = FakeSettings(touched)
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        val defaults = UserPreferences()
        settings.current shouldBe defaults.copy(defaultWpm = 425)
        withClue("la distancia vuelve a «sin introducir», que es su valor por defecto: no hay una inventada") {
            settings.current.eyeDistanceCm shouldBe EyeDistanceLimits.NOT_ENTERED
        }
    }

    "la sesión que «Entrenar» ofrece primero se guarda, y solo puede ser la completa o la corta" {
        val settings = FakeSettings()
        val viewModel = viewModel(settings)
        viewModel.onIntent(SettingsIntent.Change { it.copy(defaultSessionKind = SessionPlanKind.SHORT) })
        settings.current.defaultSessionKind shouldBe SessionPlanKind.SHORT
        viewModel.onIntent(SettingsIntent.Change { it.copy(defaultSessionKind = SessionPlanKind.BASELINE) })
        settings.current.defaultSessionKind shouldBe UserPreferences().defaultSessionKind
    }

    "la distancia a la pantalla se guarda acotada a 20–80 cm, y 0 es «sin introducir»" {
        val settings = FakeSettings()
        val viewModel = viewModel(settings)
        viewModel.onIntent(SettingsIntent.Change { it.copy(eyeDistanceCm = 38) })
        settings.current.eyeDistanceCm shouldBe 38
        viewModel.onIntent(SettingsIntent.Change { it.copy(eyeDistanceCm = 200) })
        settings.current.eyeDistanceCm shouldBe EyeDistanceLimits.MAX_CM
        viewModel.onIntent(SettingsIntent.Change { it.copy(eyeDistanceCm = EyeDistanceLimits.NOT_ENTERED) })
        settings.current.eyeDistanceCm shouldBe EyeDistanceLimits.NOT_ENTERED
    }

    // Fase 7 (docs/10 §96d): el apagado automático tiene que ser reversible y la constancia, veraz.
    "encender las sondas borra la constancia del apagado automático y reinicia el recuento" {
        val settings = FakeSettings(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T07:00:00Z"),
            ),
        )
        viewModel(settings).onIntent(SettingsIntent.SetDeferredRetention(enabled = true))
        settings.current.deferredRetentionEnabled shouldBe true
        settings.current.deferredRetentionAutoDisabledAt shouldBe null
        withClue("sin reiniciar el recuento, las tres omisiones de antes las volverían a apagar") {
            settings.current.deferredRetentionSkipsCountedFrom shouldBe NOW
        }
    }

    "apagarlas a mano no deja dicho que las apagó la aplicación, y no perdona omisiones" {
        val settings = FakeSettings()
        viewModel(settings).onIntent(SettingsIntent.SetDeferredRetention(enabled = false))
        settings.current.deferredRetentionEnabled shouldBe false
        settings.current.deferredRetentionAutoDisabledAt shouldBe null
        settings.current.deferredRetentionSkipsCountedFrom shouldBe null
    }

    "una hora de aviso imposible no se guarda: queda sin aviso" {
        val settings = FakeSettings()
        val viewModel = viewModel(settings)
        viewModel.onIntent(SettingsIntent.Change { it.copy(deferredRetentionNotificationHour = 9) })
        settings.current.deferredRetentionNotificationHour shouldBe 9
        viewModel.onIntent(SettingsIntent.Change { it.copy(deferredRetentionNotificationHour = 24) })
        settings.current.deferredRetentionNotificationHour shouldBe null
    }

    "«Restaurar» en Entrenamiento deja las sondas encendidas, sin aviso y sin constancia de la app" {
        val settings = FakeSettings(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionNotificationHour = 21,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T07:00:00Z"),
            ),
        )
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        settings.current.deferredRetentionEnabled shouldBe true
        settings.current.deferredRetentionNotificationHour shouldBe null
        settings.current.deferredRetentionAutoDisabledAt shouldBe null
        settings.current.deferredRetentionSkipsCountedFrom shouldBe NOW
    }

    "«Restaurar» con las sondas ya encendidas no mueve el «cuenta desde»" {
        val countedFrom = Instant.parse("2026-09-01T00:00:00Z")
        val settings = FakeSettings(UserPreferences(deferredRetentionSkipsCountedFrom = countedFrom))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        settings.current.deferredRetentionSkipsCountedFrom shouldBe countedFrom
    }

    "«Restaurar» en otra sección no toca el tamaño del trozo" {
        val settings = FakeSettings(UserPreferences(chunkMinWords = 900, chunkMaxWords = 1_500))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.SPEED))
        settings.current.chunkMinWords shouldBe 900
        settings.current.chunkMaxWords shouldBe 1_500
    }

    // --- Fase 7: la sección «Datos» (docs/07 §9 sección 7, docs/03 §5) ---

    "exportar manda el formato y el destino que eligió el lector, y no restaura nada" {
        val data = FakeData()
        viewModel(FakeSettings(), data)
            .onIntent(SettingsIntent.ExportTo(ExportFormat.RESEARCH_BUNDLE, "content://destino"))
        data.exported shouldBe listOf(ExportFormat.RESEARCH_BUNDLE to "content://destino")
        data.restored.shouldBeEmpty()
    }

    /**
     * docs/03 §5: una restauración que dice «listo» sin decir qué no entró es peor que una que falla. El
     * informe llega **entero** a la pantalla, avisos incluidos, y no resumido en un recuento.
     */
    "el informe de una restauración llega entero a la pantalla, con lo que se dejó fuera" {
        val report = RestoreReport(
            written = mapOf("sessions" to 3),
            skipped = mapOf("texts" to 1),
            notices = listOf(RestoreNotice.DuplicateTexts(1)),
        )
        val viewModel = viewModel(FakeSettings(), FakeData(onRestore = { DataResult.Restored(report) }))
        val state = observed(viewModel) { viewModel.onIntent(SettingsIntent.RestoreFrom("content://copia")) }
        state.lastResult shouldBe DataResult.Restored(report)
        state.running shouldBe null
    }

    "la marca de la copia diaria se lee al entrar y llega tal cual a la pantalla" {
        val known = DailyBackupStatus.Known(folder = "Documents/Lectio", writable = true, lastAt = NOW)
        val viewModel = viewModel(FakeSettings(), FakeData(status = known))
        observed(viewModel) { }.dailyBackup shouldBe known
    }

    /**
     * Sin leerla, la pantalla no dice nada: [DailyBackupStatus.Unknown] no es «nunca se ha copiado»
     * (docs/00 P1), y lo que impide confundirlos es que son dos casos del tipo y no un `null`.
     */
    "una marca que no se pudo leer no se convierte en «nunca se ha copiado»" {
        val viewModel = viewModel(FakeSettings(), FakeData(status = DailyBackupStatus.Unknown))
        observed(viewModel) { }.dailyBackup shouldBe DailyBackupStatus.Unknown
    }

    "con una operación en curso, la siguiente se descarta: no se exporta dos veces a la vez" {
        val gate = CompletableDeferred<Unit>()
        val data = FakeData(gate = gate)
        val viewModel = viewModel(FakeSettings(), data)
        val state = observed(viewModel) {
            viewModel.onIntent(SettingsIntent.ExportTo(ExportFormat.FULL_JSON, "content://a"))
            viewModel.onIntent(SettingsIntent.ExportTo(ExportFormat.FULL_JSON, "content://b"))
            viewModel.onIntent(SettingsIntent.RestoreFrom("content://c"))
        }
        data.exported shouldBe listOf(ExportFormat.FULL_JSON to "content://a")
        withClue("una restauración en medio de una exportación competiría por la misma transacción") {
            data.restored.shouldBeEmpty()
        }
        state.running shouldBe DataOperation.Exporting(ExportFormat.FULL_JSON)
        gate.complete(Unit)
    }

    /**
     * El contrato dice que la implementación no lanza; esta comprobación es de la **segunda red** del
     * ViewModel, porque una excepción que sube desde `viewModelScope` se lleva el proceso.
     */
    "si la implementación lanza, sale un fallo con su motivo y la pantalla sigue viva" {
        val viewModel = viewModel(FakeSettings(), FakeData(onExport = { error("el proveedor se cayó") }))
        val state = observed(viewModel) {
            viewModel.onIntent(SettingsIntent.ExportTo(ExportFormat.SESSIONS_CSV, "content://x"))
        }
        val failed = state.lastResult.shouldBeInstanceOf<DataResult.Failed>()
        failed.operation shouldBe DataOperation.Exporting(ExportFormat.SESSIONS_CSV)
        failed.detail shouldBe "el proveedor se cayó"
        state.running shouldBe null
    }

    "cerrar el resultado lo quita de la pantalla y no deshace nada" {
        val data = FakeData()
        val viewModel = viewModel(FakeSettings(), data)
        val state = observed(viewModel) {
            viewModel.onIntent(SettingsIntent.ExportTo(ExportFormat.FULL_JSON, "content://x"))
            viewModel.onIntent(SettingsIntent.DismissDataResult)
        }
        state.lastResult shouldBe null
        data.exported shouldBe listOf(ExportFormat.FULL_JSON to "content://x")
    }

    /**
     * Un invariante sobre el enum entero y no tres ejemplos: si dos formatos compartieran nombre sugerido
     * o tipo MIME, el selector ofrecería escribir un `.zip` con el nombre del volcado —o al revés— y el
     * fichero pasaría por lo que no es. Es el fallo que docs/03 §5 evita dándoles tres nombres.
     */
    "los tres formatos se ofrecen con nombre y tipo propios, sin repetir ninguno" {
        val formatos = ExportFormat.entries
        formatos.map { ExportFiles.suggestedName(it) }.toSet() shouldHaveSize formatos.size
        formatos.map { ExportFiles.mimeType(it) }.toSet() shouldHaveSize formatos.size
    }

    "«Datos» es la única sección sin «Restaurar»: no tiene ningún ajuste" {
        SettingsSection.entries.filterNot { it.resettable } shouldBe listOf(SettingsSection.DATA)
    }

    // --- Diagnóstico: el registro local de fallos (docs/10 §30b) ---

    "abrir el registro de fallos enseña en su diálogo el texto que devuelve el registro" {
        val log = "2026-10-01T09:12:03.412Z · uncaught · java.lang.IllegalStateException\n  at a.B.c:12"
        val viewModel = viewModel(FakeSettings(), FakeData(onFailureLog = { log }))
        val state = shown(viewModel) { viewModel.onIntent(SettingsIntent.OpenFailureLog) }
        state.failureLog shouldBe FailureLogView.Recorded(log)
    }

    "sin registro, el diálogo dice que no hay nada y no enseña un texto vacío" {
        listOf<String?>(null, "", "  \n ").forEach { read ->
            val viewModel = viewModel(FakeSettings(), FakeData(onFailureLog = { read }))
            val state = shown(viewModel) { viewModel.onIntent(SettingsIntent.OpenFailureLog) }
            withClue("«$read»") { state.failureLog shouldBe FailureLogView.Empty }
        }
    }

    "el registro no se lee hasta que se pide, y se vuelve a leer cada vez que se abre" {
        var text = "primero"
        val data = FakeData(onFailureLog = { text })
        val viewModel = viewModel(FakeSettings(), data)
        val closed = shown(viewModel) { }
        closed.failureLog shouldBe null
        data.failureLogReads shouldBe 0
        val reopened = shown(viewModel) {
            viewModel.onIntent(SettingsIntent.OpenFailureLog)
            viewModel.onIntent(SettingsIntent.DismissFailureLog)
            text = "segundo"
            viewModel.onIntent(SettingsIntent.OpenFailureLog)
        }
        withClue("el registro crece mientras la aplicación vive: lo que se enseña es lo que había al abrirlo") {
            reopened.failureLog shouldBe FailureLogView.Recorded("segundo")
        }
        data.failureLogReads shouldBe 2
    }

    "cerrar el registro lo quita de la pantalla" {
        val viewModel = viewModel(FakeSettings(), FakeData(onFailureLog = { "algo" }))
        val state = shown(viewModel) {
            viewModel.onIntent(SettingsIntent.OpenFailureLog)
            viewModel.onIntent(SettingsIntent.DismissFailureLog)
        }
        state.failureLog shouldBe null
    }

    "si leer el registro lanza, el diálogo se abre vacío y la pantalla sigue viva" {
        val viewModel = viewModel(FakeSettings(), FakeData(onFailureLog = { error("el disco se cayó") }))
        val state = shown(viewModel) { viewModel.onIntent(SettingsIntent.OpenFailureLog) }
        state.failureLog shouldBe FailureLogView.Empty
    }

    "compartir el registro es cosa de la Route: el ViewModel no cambia nada ni vuelve a leer" {
        val data = FakeData(onFailureLog = { "algo" })
        val viewModel = viewModel(FakeSettings(), data)
        val state = shown(viewModel) {
            viewModel.onIntent(SettingsIntent.OpenFailureLog)
            viewModel.onIntent(SettingsIntent.ShareFailureLog("algo"))
        }
        state.failureLog shouldBe FailureLogView.Recorded("algo")
        data.failureLogReads shouldBe 1
    }

    "«Restaurar» en Datos no cambia ningún ajuste" {
        val settings = FakeSettings(UserPreferences(chunkMinWords = 900, defaultWpm = 425))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.DATA))
        settings.current.chunkMinWords shouldBe 900
        settings.current.defaultWpm shouldBe 425
    }
}) {
    private class FakeSettings(initial: UserPreferences = UserPreferences()) : SettingsRepository {
        private val state = MutableStateFlow(initial)

        override val preferences: Flow<UserPreferences> = state

        val current: UserPreferences get() = state.value

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
            state.value = transform(state.value)
        }
    }
}
