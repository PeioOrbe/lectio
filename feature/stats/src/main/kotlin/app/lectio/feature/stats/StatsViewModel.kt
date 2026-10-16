package app.lectio.feature.stats

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.ComprehensionChartRequest
import app.lectio.domain.DrillRepository
import app.lectio.domain.LoadRetentionCard
import app.lectio.domain.ObserveComprehensionChart
import app.lectio.domain.ObserveDrillCards
import app.lectio.domain.ObserveGenreHeatMap
import app.lectio.domain.ObserveReadingCards
import app.lectio.domain.ObserveSustainableSeries
import app.lectio.domain.RetentionCard
import app.lectio.domain.SessionRepository
import app.lectio.domain.SustainableSeriesCard
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * El cableado de la pantalla: las dos mitades de [StatsUiState].
 *
 * **Las estadísticas por sesión**, como desde la fase 6. Las sesiones y sus lecturas tal como se enseñan,
 * y los ejercicios. Los títulos salen de la biblioteca y no de la sesión porque la sesión guarda el
 * identificador del texto y no su título: si el texto se renombra, la lista dice el nombre de hoy. **Las
 * medias salen de los pasos** (docs/03 §2.4 y docs/04 §6.6). Los de una sesión de un texto no se leen de
 * la base: su paso 0 es el espejo de la sesión ([SessionStepRecord.mirrorOf]), el mismo que el repositorio
 * escribe en la misma transacción, y leer un paso por cada sesión de meses de historial sería leer la base
 * cientos de veces para obtener lo mismo. Los de una sesión con plan sí, una vez por sesión cerrada: una
 * cerrada ya no cambia sus pasos, y se recuerdan mientras viva el ViewModel.
 *
 * **El panel** (docs/07 §8.1–8.2) son los seis casos de uso del dominio, cada uno en su sección
 * ([DashboardSection]). Aquí no se agrega nada: los tipos que devuelven ya dicen lo que hay que enseñar y
 * lo que hay que callar, y este fichero solo decide **qué se pide** y **qué se dice cuando algo falla**.
 *
 * Lo que este ViewModel **no** hace, y conviene que siga sin hacer:
 *
 * - **No junta las seis secciones en un solo éxito o fracaso.** Cada `Flow` lleva su `catch`, así que un
 *   fallo en la curva de olvido no borra el mapa de calor. Un único `try` alrededor de todo habría dejado
 *   la pantalla en blanco por la tarjeta más frágil, que es lo contrario de lo que docs/07 §8 pide.
 * - **No recalcula ninguna curva ni ninguna media.** Todo lo que se dibuja sale de `:domain`.
 * - **No deja subir ninguna excepción desde `viewModelScope`**: una excepción sin absorber en un hijo del
 *   ámbito no la para su `SupervisorJob` y se lleva el proceso. Los flujos, con `catch`; la única carga
 *   `suspend` —la retención—, con `runCatching` **y con el reloj leído dentro** de él, porque los
 *   argumentos de una llamada se evalúan antes de entrar en ella.
 *
 * El gráfico se comparte con [stateIn] y no se colecciona dos veces: su ajuste psicométrico es iterativo,
 * y la serie de la sostenible necesita **el bucket que el gráfico eligió** (el selector puede no haber
 * elegido ninguno, y entonces lo elige el dominio con su criterio determinista, G308).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
@Suppress("LongParameterList") // un caso de uso por tarjeta del panel, cada uno con su nombre
class StatsViewModel @Inject constructor(
    private val sessions: SessionRepository,
    texts: TextRepository,
    drills: DrillRepository,
    chart: ObserveComprehensionChart,
    private val sustainableSeries: ObserveSustainableSeries,
    genreHeatMap: ObserveGenreHeatMap,
    readingCards: ObserveReadingCards,
    drillCards: ObserveDrillCards,
    private val retentionCard: LoadRetentionCard,
    private val clock: Clock,
) : ViewModel() {

    /** Los pasos de las sesiones con plan ya cerradas, por sesión. */
    private val closedSteps = HashMap<String, List<SessionStepRecord>>()

    /** Qué pestaña está abierta y qué se le pide al gráfico: lo único que esta pantalla decide. */
    private val tab = MutableStateFlow(StatsTab.DASHBOARD)
    private val request = MutableStateFlow(ComprehensionChartRequest())

    /** La pestaña de partida ya se puso: [openAt] no vuelve a tocarla. */
    private var opened = false

    /**
     * La curva de olvido. No es un flujo (`LoadRetentionCard` lo explica: su censo cuenta citas ya
     * vencidas y eso necesita un instante), así que vive en un estado propio que [refreshRetention]
     * rellena cada vez que la pantalla pasa a primer plano.
     */
    private val retention = MutableStateFlow<DashboardSection<RetentionCard>>(DashboardSection.Loading)

    /**
     * El gráfico del bucket pedido, compartido: lo miran la tarjeta del gráfico y —por su bucket elegido—
     * la serie de la sostenible, y ajustar la curva dos veces por cada escritura no tendría sentido.
     */
    private val chartSection: StateFlow<DashboardSection<ComprehensionChart>> = request
        .flatMapLatest { chart(it) }
        .asSection("no se pudo leer el gráfico de comprensión")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DashboardSection.Loading)

    /**
     * El bucket que el gráfico tiene elegido —el del selector, o el que abrió el dominio—, **sin perder que
     * el gráfico todavía no se ha leído** ([DashboardSection.map]): `Ready(null)` es «no hay ninguno» y
     * `Loading` es «no se sabe», y la serie de la sostenible dice cosas distintas en cada caso.
     */
    private val selectedBucket: Flow<DashboardSection<AdaptiveBucket?>> = chartSection
        .map { section -> section.map { it.selected } }
        .distinctUntilChanged()

    /**
     * El panel, menos la retención: cinco flujos que emiten con cada escritura que les toca.
     *
     * **Empieza emitiendo el panel entero sin leer** ([onStart]), y no es cosmética: un `combine` no emite
     * hasta que **todas** sus fuentes han emitido, y una de estas cinco ajusta una curva psicométrica
     * iterativa. Sin esa primera emisión, el `combine` de [uiState] tampoco emitía, y la pestaña de sesiones
     * —que está lista mucho antes— se quedaba en blanco esperando al panel. Lo que se emite dice la verdad:
     * seis secciones sin leer, que es exactamente lo que hay.
     */
    private val panel: Flow<DashboardUiState> = combine(
        chartSection,
        selectedBucket.flatMapLatest(::seriesOf),
        genreHeatMap().asSection("no se pudo leer el mapa de calor por género"),
        readingCards().asSection("no se pudieron leer las tarjetas de lecturas"),
        drillCards().asSection("no se pudieron leer las tarjetas de ejercicios"),
    ) { graph, series, heatMap, cards, byDrill ->
        DashboardUiState(
            chart = graph,
            sustainable = series,
            heatMap = heatMap,
            cards = cards,
            drills = byDrill,
        )
    }.onStart { emit(DashboardUiState()) }

    /** Las sesiones y sus lecturas: la mitad de la fase 3, intacta. */
    private val bySession: Flow<StatsUiState> = combine(
        sessions.observeAll(),
        texts.observeAll().map { list -> list.associate { it.id to it.title } },
        histories(drills),
    ) { records, titles, byType ->
        // Solo las cerradas: una sesión abierta no tiene ni WPM real ni comprensión, y enseñarla
        // con ceros sería enseñar una medida que nadie hizo. Y sin las del lector cómodo (G578): leer en
        // páginas no es una medida ni un entrenamiento, y cada trozo leído a gusto sería una fila «sin
        // medir» más y una sesión más en el recuento. Se quitan aquí, antes de la lista y del recuento.
        val closed = records.filter { !it.isOpen && it.mode != ReadingMode.COMFORT }
        val withSteps = closed.map { it to stepsOf(it) }
        StatsUiState(
            loading = false,
            sessions = withSteps.map { (session, steps) -> sessionRowOf(session, steps, titles) },
            summary = summaryOf(
                readings = withSteps.flatMap { (session, steps) -> readingsOf(session, steps) },
                sessions = closed.size,
                hasPlans = closed.any { it.planKind != SessionPlanKind.READING },
            ),
            drills = drillStatsOf(byType),
        )
    }.catch {
        // Una lectura de Room que falla se dice (docs/07 §8), y no se lleva el proceso. **Solo esta
        // mitad**: el panel se sigue viendo, porque lo lee otro puerto y con otras consultas.
        if (it is CancellationException) throw it
        Log.w(TAG, "no se pudieron leer las estadísticas por sesión", it)
        emit(StatsUiState(loading = false, failed = true))
    }

    val uiState: StateFlow<StatsUiState> = combine(
        bySession,
        panel,
        retention,
        request,
        tab,
    ) { half, dashboard, curve, asked, openTab ->
        half.copy(
            tab = openTab,
            dashboard = dashboard.copy(retention = curve, previousObservations = asked.previousObservations),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), StatsUiState())

    /**
     * Vuelve a leer la curva de olvido con el reloj de ahora. La llama la ruta al pasar la pantalla a
     * primer plano: el censo de las dos ventanas diferidas cuenta **citas ya vencidas**, y un instante
     * fijado al suscribirse envejecería sin que la consulta se volviera a ejecutar, así que las citas de
     * hoy aparecerían como omitidas tarde.
     *
     * Un fallo deja la sección en [DashboardSection.Failed] —que no es «no hay retención»— y va al
     * registro; la cancelación sigue su camino. El reloj se lee **dentro** del `runCatching`: los
     * argumentos de una llamada se evalúan antes de entrar en ella.
     */
    fun refreshRetention() {
        viewModelScope.launch {
            runCatching { retentionCard(clock.instant()) }
                .onSuccess { retention.value = DashboardSection.Ready(it) }
                .onFailure {
                    if (it is CancellationException) throw it
                    Log.w(TAG, "no se pudo leer la curva de olvido", it)
                    retention.value = DashboardSection.Failed
                }
        }
    }

    /**
     * La pestaña con la que **el destino** abre la pantalla (docs/07 §8): el panel desde el inicio, la de
     * sesiones desde «Ver detalle» del resumen, que pide el detalle de **esa** sesión y no el agregado del
     * grupo con más observaciones.
     *
     * **Solo la primera vez.** La llama la ruta, y una rotación vuelve a entrar en composición con este
     * mismo ViewModel: sin la guarda, cambiar de pestaña y girar el móvil devolvería al lector a la mitad de
     * la que vino, que es justo lo que la pestaña vive aquí para evitar.
     */
    fun openAt(initial: StatsTab) {
        if (opened) return
        opened = true
        tab.value = initial
    }

    fun onIntent(intent: StatsIntent) {
        when (intent) {
            is StatsIntent.SelectTab -> tab.value = intent.tab
            // El `when` es exhaustivo a propósito: un control nuevo del selector no compila hasta que
            // diga si cambia la petición del gráfico o solo la pestaña.
            is StatsIntent.SelectBucket, is StatsIntent.ShowPreviousCurve -> request.update { it.after(intent) }
        }
    }

    /**
     * La serie de la sostenible del bucket que el gráfico eligió (docs/07 §8.2: «del bucket que diga el
     * selector de §8.1»).
     *
     * Las tres ramas dicen tres cosas distintas y por eso están escritas: sin gráfico leído **no se sabe**
     * si habrá bucket; con el gráfico leído y sin ninguno, no hay bucket del que enseñar una serie, que no
     * es lo mismo que [SustainableSeriesCard.NoData] —eso afirma de **un** bucket que ningún cierre suyo
     * dejó sostenible—; y con bucket, su serie.
     */
    private fun seriesOf(selected: DashboardSection<AdaptiveBucket?>): Flow<DashboardSection<SustainableSeriesCard?>> =
        when (selected) {
            is DashboardSection.Ready -> {
                val bucket = selected.value
                if (bucket == null) {
                    flowOf(DashboardSection.Ready<SustainableSeriesCard?>(null))
                } else {
                    sustainableSeries(bucket).asSection("no se pudo leer la serie de la velocidad sostenible")
                }
            }

            DashboardSection.Loading -> flowOf(DashboardSection.Loading)
            DashboardSection.Failed -> flowOf(DashboardSection.Failed)
        }

    private suspend fun stepsOf(session: SessionRecord): List<SessionStepRecord> =
        if (session.planKind == SessionPlanKind.READING) {
            emptyList()
        } else {
            closedSteps.getOrPut(session.id) { sessions.stepsOf(session.id) }
        }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

private const val TAG = "Lectio"

/**
 * El mismo flujo como sección del panel: cada emisión es [DashboardSection.Ready] y un fallo de lectura se
 * convierte en [DashboardSection.Failed] con [what] en el registro.
 *
 * **No emite `Ready` de nada vacío por su cuenta**, que es la distinción que P1 pide: mientras no llegue la
 * primera emisión la sección sigue en [DashboardSection.Loading], y eso no se lee como «no hay datos».
 * La cancelación sigue su camino: no es un fallo de lectura.
 */
private fun <T> Flow<T>.asSection(what: String): Flow<DashboardSection<T>> =
    map<T, DashboardSection<T>> { DashboardSection.Ready(it) }
        .catch {
            if (it is CancellationException) throw it
            Log.w(TAG, what, it)
            emit(DashboardSection.Failed)
        }

/** El historial de cada ejercicio, al día: vuelve a emitir con cada pasada guardada. */
private fun histories(drills: DrillRepository): Flow<Map<DrillType, List<DrillResultRecord>>> =
    combine(DRILL_ORDER.map { type -> drills.observeHistory(type).map { type to it } }) { it.toMap() }
