package app.lectio.feature.home

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.cover.BookCover
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.icons.LineIcons
import app.lectio.core.ui.layout.WIDE_TWO_COLUMN_MAX_WIDTH
import app.lectio.core.ui.layout.WideGrid
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.layout.isWideWindow
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.bookPlaceText
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.genreLabel
import app.lectio.core.ui.text.levelLabel
import app.lectio.engine.adaptive.LevelTable

/**
 * El inicio (docs/07 §8), sin estado: recibe el estado y devuelve intents (docs/02 §3.1).
 *
 * Arriba «Entrenar», con el nivel vigente y su palanca (fase 5); después la sesión sin terminar —una
 * lectura de un texto o una sesión con plan, con el paso por el que va—, el libro propio con el que seguir,
 * con su portada, el lugar por el que va y sus dos botones, como la ficha (G658); las
 * entradas —biblioteca, ejercicios, **experimentos** (desde la fase 8), importar un archivo, pegar un
 * texto— y los textos más recientes, con su portada pequeña, que
 * abren su ficha. En la barra, el perfil, las **estadísticas** (el panel de §8.1–8.3, desde la fase 7) y los
 * ajustes, recogidos en «⋮» cuando no caben junto al nombre, que es lo que pasa con la letra grande
 * ([HomeTopBar]). Ningún WPM **aquí**: un WPM de resultado sin su comprensión no se enseña (CLAUDE.md,
 * regla 2), y el inicio no enseña ninguno en absoluto; los que hay viven en el panel, con su comprensión
 * al lado, y se llega a él desde esta barra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onIntent: (HomeIntent) -> Unit,
) {
    val wide = isWideWindow()
    Scaffold(
        topBar = { HomeTopBar(onIntent) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                horizontal = contentSideMargin(16.dp, WIDE_TWO_COLUMN_MAX_WIDTH),
                vertical = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (wide) {
                // En la tableta (G899), lo que se hace hoy a la izquierda y las entradas a la derecha: las tarjetas
                // son las del móvil, con el ancho de un móvil.
                item(key = "columns") {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            HomeActions(state, onIntent)
                        }
                        Box(Modifier.weight(1f)) { HomeEntries(onIntent) }
                    }
                }
            } else {
                item(key = "train") {
                    TrainEntry(state.train, onClick = { onIntent(HomeIntent.Train) })
                }
                state.resume?.let { session ->
                    item(key = "resume") {
                        ResumeCardView(session, onResume = { onIntent(HomeIntent.Resume) })
                    }
                }
                state.resumePlan?.let { session ->
                    item(key = "resume-plan") {
                        PlanResumeCardView(session, onResume = { onIntent(HomeIntent.ResumePlan) })
                    }
                }
                state.continueReading?.let { next ->
                    item(key = "continue") { HomeContinue(next, onIntent) }
                }
                item(key = "entries") { HomeEntries(onIntent) }
            }
            if (state.empty) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.home_empty_body),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            if (state.recent.isNotEmpty()) {
                item(key = "recent-title") {
                    Text(
                        stringResource(R.string.home_recent_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            if (wide) {
                // los recientes, de dos en dos
                items(state.recent.chunked(2), key = { pair -> pair.first().textId }) { pair ->
                    WideGrid(pair, wide = true, spacing = 16.dp) { text ->
                        TextCard(text, onClick = { onIntent(HomeIntent.OpenText(text.textId)) })
                    }
                }
            } else {
                items(state.recent, key = { it.textId }) { text ->
                    TextCard(text, onClick = { onIntent(HomeIntent.OpenText(text.textId)) })
                }
            }
        }
    }
}

/** La columna de la izquierda en la tableta: «Entrenar», lo que se puede retomar y el libro con el que seguir. */
@Composable
private fun HomeActions(
    state: HomeUiState,
    onIntent: (HomeIntent) -> Unit,
) {
    TrainEntry(state.train, onClick = { onIntent(HomeIntent.Train) })
    state.resume?.let { session ->
        ResumeCardView(session, onResume = { onIntent(HomeIntent.Resume) })
    }
    state.resumePlan?.let { session ->
        PlanResumeCardView(session, onResume = { onIntent(HomeIntent.ResumePlan) })
    }
    state.continueReading?.let { next -> HomeContinue(next, onIntent) }
}

@Composable
private fun HomeContinue(
    next: ContinueCard,
    onIntent: (HomeIntent) -> Unit,
) {
    ContinueCardView(
        next,
        onReadInPages = { onIntent(HomeIntent.ContinueReading) },
        onTrain = { onIntent(HomeIntent.TrainContinuing) },
    )
}

/** Las entradas: biblioteca, ejercicios, experimentos, fuerza, importar un archivo y pegar un texto. */
@Composable
private fun HomeEntries(onIntent: (HomeIntent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EntryCard(
            title = stringResource(R.string.home_library),
            onClick = { onIntent(HomeIntent.OpenLibrary) },
        )
        EntryCard(
            title = stringResource(I18nR.string.nav_drills),
            subtitle = stringResource(R.string.home_drills_subtitle),
            onClick = { onIntent(HomeIntent.OpenDrills) },
        )
        // Experimentos (docs/08 §2–§3): la entrada va aquí y no en la barra superior, que con
        // la letra al 200 % ya no tiene sitio para una cuarta acción. El subtítulo **describe la
        // pantalla** y no dice si hoy se puede preregistrar: eso depende del corpus y lo calcula
        // la lista con la negativa del caso de uso, y copiarlo aquí sería una segunda versión del
        // mismo hecho, que es como se contradicen dos sitios (G309).
        EntryCard(
            title = stringResource(I18nR.string.nav_experiments),
            subtitle = stringResource(R.string.home_experiments_subtitle),
            onClick = { onIntent(HomeIntent.OpenExperiments) },
        )
        // La fuerza (fase 12): el otro instrumento de la app. El subtítulo describe la sección y no
        // promete nada de lo que mide (docs/00 §4, las frases de la fuerza).
        EntryCard(
            title = stringResource(R.string.home_strength),
            subtitle = stringResource(R.string.home_strength_subtitle),
            onClick = { onIntent(HomeIntent.OpenStrength) },
        )
        EntryCard(
            title = stringResource(R.string.home_import_file),
            subtitle = stringResource(R.string.home_import_file_formats),
            onClick = { onIntent(HomeIntent.ImportFile) },
        )
        EntryCard(
            title = stringResource(I18nR.string.home_paste_text),
            onClick = { onIntent(HomeIntent.PasteText) },
        )
    }
}

/**
 * La barra del inicio: el nombre de la app y las tres entradas de primer nivel —el perfil, las estadísticas
 * y los ajustes—, en ese orden.
 *
 * **Si las tres no caben junto al nombre, se recogen en «⋮»**, que abre un menú con las tres en el mismo
 * orden: con la letra al 200 % no caben en el ancho de un teléfono, y antes la barra cortaba el nombre
 * hasta dejarlo en nada, partía «Ajustes» sílaba a sílaba y crecía hasta meterse en la barra de estado.
 * Se mide con [rememberTextMeasurer], con la misma letra que dibuja la barra (`titleLarge` el nombre,
 * `labelLarge` cada botón), los 24 dp de relleno de cada botón de texto —o su ancho mínimo— y los márgenes
 * de la barra, 16 dp delante del nombre y 4 dp detrás de las acciones. Con la letra normal en un teléfono
 * caben y no cambia nada. Ninguna etiqueta se parte: todas son de una línea, sin ajuste de línea.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTopBar(onIntent: (HomeIntent) -> Unit) {
    val title = stringResource(I18nR.string.app_name)
    val actions = listOf(
        TopAction(stringResource(R.string.home_profile), HomeIntent.OpenProfile),
        TopAction(stringResource(I18nR.string.nav_stats), HomeIntent.OpenStats),
        TopAction(stringResource(I18nR.string.nav_settings), HomeIntent.OpenSettings),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inline = barWidth(title, actions.map { it.label }) <= maxWidth
        TopAppBar(
            title = { Text(title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
            actions = {
                if (inline) {
                    actions.forEach { action ->
                        TextButton(onClick = { onIntent(action.intent) }) {
                            Text(action.label, maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    OverflowActions(actions, onIntent)
                }
            },
        )
    }
}

/** Una entrada de la barra: su etiqueta y lo que emite. */
private data class TopAction(
    val label: String,
    val intent: HomeIntent,
)

/**
 * Lo que ocupa la barra con el nombre y las tres acciones a la vista, con la escala de letra vigente: el
 * medidor toma la densidad de la composición, la misma con la que se dibuja.
 */
@Composable
private fun barWidth(
    title: String,
    labels: List<String>,
): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val typography = MaterialTheme.typography

    fun widthOf(
        text: String,
        style: TextStyle,
    ): Dp = with(density) {
        measurer.measure(text, style = style, softWrap = false, maxLines = 1).size.width.toDp()
    }

    val buttons = labels.fold(0.dp) { sum, label ->
        sum + maxOf(widthOf(label, typography.labelLarge) + TEXT_BUTTON_PADDING_DP.dp, ButtonDefaults.MinWidth)
    }
    return BAR_START_DP.dp + widthOf(title, typography.titleLarge) + buttons + BAR_END_DP.dp
}

/**
 * Las tres entradas recogidas en «⋮». El glifo no se lee en voz alta: el botón lleva su descripción
 * («Más opciones»), y cada elemento del menú, su etiqueta de una línea.
 */
@Composable
private fun OverflowActions(
    actions: List<TopAction>,
    onIntent: (HomeIntent) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val description = stringResource(R.string.home_more_actions)
    Box {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Text(
                stringResource(R.string.home_more_actions_glyph),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, maxLines = 1, softWrap = false) },
                    onClick = {
                        open = false
                        onIntent(action.intent)
                    },
                )
            }
        }
    }
}

/**
 * «Entrenar», la primera tarjeta: el programa de niveles (docs/07 §6), con «Nivel 3 · Guía 2» de
 * subtítulo. Sin perfil todavía, la entrada sale sin subtítulo; la tarjeta está siempre, porque el
 * programa está siempre.
 */
@Composable
private fun TrainEntry(
    train: TrainCard?,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(I18nR.string.nav_train), style = MaterialTheme.typography.titleMedium)
            train?.let { Text(levelLabel(it.level), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/**
 * Una lectura de un texto sin terminar: su título y las palabras leídas. La ventana de 30 minutos
 * cuenta desde la última actividad guardada (docs/10 §103), y la tarjeta lo dice así.
 */
@Composable
private fun ResumeCardView(
    session: ResumeCard,
    onResume: () -> Unit,
) {
    ResumeFrame(onResume) {
        Text(
            pluralStringResource(
                R.plurals.home_resume_reading,
                session.wordsRead,
                session.wordsRead,
                session.title ?: stringResource(I18nR.string.home_untitled),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Una sesión con plan sin terminar: «Sesión completa · paso 5 de 11», que se retoma por su anfitrión. */
@Composable
private fun PlanResumeCardView(
    session: PlanResumeCard,
    onResume: () -> Unit,
) {
    val kind = stringResource(planKindLabel(session.kind))
    val next = session.nextStep
    val total = session.stepCount
    ResumeFrame(onResume) {
        Text(
            if (next != null && total != null) {
                stringResource(R.string.home_resume_plan, kind, next, total)
            } else {
                stringResource(R.string.home_resume_plan_done, kind)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * El nombre de una sesión con plan, uno por clase: la línea base no es una «sesión completa» (la ficha del
 * texto la llama igual, `library_reading_plan_baseline`). Una lectura de un texto no tiene tarjeta con plan
 * ([PlanResumeCard] no la admite).
 */
internal fun planKindLabel(kind: SessionPlanKind): Int = when (kind) {
    SessionPlanKind.FULL -> R.string.home_plan_full
    SessionPlanKind.SHORT -> R.string.home_plan_short
    SessionPlanKind.BASELINE -> R.string.home_plan_baseline
    // Las dos de la fase 8 se retoman como cualquier sesión con plan: quedan abiertas igual, y no
    // ofrecerlas dejaría una lectura de un experimento a medias sin forma de volver a ella dentro de su
    // ventana, que es justo lo que la tarjeta existe para evitar.
    SessionPlanKind.EXPERIMENT -> R.string.home_plan_experiment
    SessionPlanKind.TRANSFER -> R.string.home_plan_transfer
    SessionPlanKind.READING -> error("una lectura de un texto no tiene tarjeta con plan")
}

/** El marco común de las dos tarjetas de retomar: el título, lo que es, la ventana y el botón. */
@Composable
private fun ResumeFrame(
    onResume: () -> Unit,
    body: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(I18nR.string.home_resume_title), style = MaterialTheme.typography.titleMedium)
            body()
            // El color de la tarjeta y no `onSurfaceVariant`: desde G638 `secondaryContainer` es tinta en el claro
            // y casi blanco en el oscuro y en alto contraste, y el gris de la superficie no se leía encima.
            Text(
                stringResource(R.string.home_resume_window),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onResume, modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp)) {
                Text(stringResource(I18nR.string.home_resume_action))
            }
        }
    }
}

/**
 * El libro propio con el que seguir (docs/10 §70d, G658): la portada a la izquierda, y el título, el autor y dónde
 * se quedó, que es un lugar en el libro —«La memoria · página 132 de 300 · 44 %»— porque los dos botones aterrizan
 * en la palabra del marcador y no al principio de un trozo. Un lugar, no un resultado: ningún WPM.
 *
 * Los dos botones son los de la ficha: «Seguir leyendo» abre las páginas y «Entrenar en RSVP», con su icono, el RSVP
 * de corrido —«en RSVP» porque «Entrenar» a secas es también la tarjeta del programa, dos tarjetas más arriba, y
 * llevan a sitios distintos (G903)—. Van en un [FlowRow] (G672): con la letra grande no caben uno al lado del otro
 * y el segundo baja.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContinueCardView(
    next: ContinueCard,
    onReadInPages: () -> Unit,
    onTrain: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // la portada no se lee aparte: el título y el autor ya están al lado
                BookCover(next.cover, Modifier.width(CONTINUE_COVER_WIDTH_DP.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.home_continue_title), style = MaterialTheme.typography.titleMedium)
                    Text(next.title, style = MaterialTheme.typography.bodyLarge)
                    next.author?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        whereText(next),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onReadInPages, modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp)) {
                    Text(stringResource(R.string.home_continue_pages))
                }
                OutlinedButton(onClick = onTrain, modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp)) {
                    Icon(LineIcons.train, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.home_continue_train))
                }
            }
        }
    }
}

/**
 * Dónde se quedó, con las palabras de la ficha (G643): lo leído si el lugar del marcador no lo es —«3 de 5 trozos
 * leídos», o leído entero antes de los trozos—; si no, el lugar; y sin lugar, el trozo.
 */
@Composable
private fun whereText(next: ContinueCard): String = when (val read = next.readSoFar) {
    is ReadSoFar.Chunks -> pluralStringResource(R.plurals.home_continue_chunks_read, read.of, read.read, read.of)
    ReadSoFar.BeforeChunks -> stringResource(R.string.home_continue_read_before_chunks)
    null -> next.place?.let { bookPlaceText(it) } ?: chunkLabel(next)
}

/** «Capítulo 3 · trozo 2 de 5», o «Trozo 2 de 12» si el texto no tiene títulos (docs/10 §65b). */
@Composable
private fun chunkLabel(next: ContinueCard): String = if (next.chapter.isBlank()) {
    stringResource(R.string.home_continue_chunk, next.chunkNumber, next.chunkCount)
} else {
    stringResource(R.string.home_continue_chunk_chapter, next.chapter, next.chunkNumber, next.chunkCount)
}

/** Una entrada del inicio: biblioteca, ejercicios, importar o pegar. */
@Composable
private fun EntryCard(
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Un texto reciente, con su portada pequeña a la izquierda (G658), que no se lee aparte: la tarjeta ya dice el
 * título. El género, las palabras y la dificultad van en un [FlowRow]: con la letra grande, bajan de renglón en vez
 * de estrujarse.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextCard(
    text: RecentText,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BookCover(text.cover, Modifier.width(RECENT_COVER_WIDTH_DP.dp))
            Column(Modifier.weight(1f)) {
                Text(text.title, style = MaterialTheme.typography.titleMedium)
                text.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(genreLabel(text.genre)), style = MaterialTheme.typography.labelMedium)
                    Text(
                        pluralStringResource(I18nR.plurals.common_words, text.words, text.words),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        stringResource(difficultyLabel(text.difficulty)),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

/** Tamaño táctil mínimo (docs/07 §10). */
private const val TOUCH_TARGET_DP = 48

/** El ancho de la portada de la tarjeta de seguir (64 × 96, como la fila de la biblioteca; G658). */
private const val CONTINUE_COVER_WIDTH_DP = 64

/** El de la portada de un texto reciente (40 × 60, G658). */
private const val RECENT_COVER_WIDTH_DP = 40

/** El relleno horizontal de un botón de texto de Material 3: 12 dp a cada lado de la etiqueta. */
private const val TEXT_BUTTON_PADDING_DP = 24

/** Los márgenes de la barra superior sin icono de navegación: delante del nombre y detrás de las acciones. */
private const val BAR_START_DP = 16
private const val BAR_END_DP = 4

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun HomeScreenPreview() {
    LectioTheme(dynamicColor = false) {
        HomeScreen(
            state = HomeUiState(
                loading = false,
                train = TrainCard(LevelTable()[3]),
                continueReading = ContinueCard(
                    textId = "1",
                    segmentId = "s2",
                    title = "El aprendizaje rápido",
                    author = "Autor",
                    chapter = "Capítulo 3",
                    chunkNumber = 2,
                    chunkCount = 5,
                    place = BookPlaceLabel("Capítulo 3", page = 41, pageCount = 180, percent = 22, finished = false),
                    cover = CoverUi("El aprendizaje rápido", caption = "Autor", imagePath = null),
                ),
                recent = listOf(
                    sampleText("1", "El aprendizaje rápido", 1_240, 0.35),
                    sampleText("2", "Sobre la memoria", 4_800, 0.7),
                ),
            ),
            onIntent = {},
        )
    }
}

private fun sampleText(
    id: String,
    title: String,
    words: Int,
    difficulty: Double,
) = RecentText(
    textId = id,
    title = title,
    author = "Autor",
    genre = TextGenre.DIVULGACION,
    words = words,
    difficulty = difficulty,
    cover = CoverUi(title, caption = "Autor", imagePath = null),
)
