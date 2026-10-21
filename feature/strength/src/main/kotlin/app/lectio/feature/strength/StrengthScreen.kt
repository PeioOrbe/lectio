package app.lectio.feature.strength

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.StrengthPreflight

/**
 * La sección de la fuerza antes de grabar, sin estado (fase 12, G807; maquetas «La sección» y «Sin PC»): arriba el
 * encuadre, debajo el PC y la batería, «Grabar» y las últimas sesiones, y al final las entradas a «Discos y peso
 * corporal» y a «El PC». [viewfinder] pinta la cámara dentro de su caja: la ruta le pasa `CameraXViewfinder`, y las
 * capturas, nada.
 *
 * Desde la capa E (G825), lo que queda de las sesiones: «Panel» en la barra de arriba, como en la maqueta; «Ver todas»
 * junto a las últimas sesiones; cada fila lleva a su registro; y la entrada a los discos, sus medidas y el peso
 * corporal. La maqueta los separaba en dos tarjetas —«Peso corporal» y «Discos y colores»—, y aquí es una sola, porque
 * los dos están en la misma pantalla (maqueta «Discos»): dos entradas al mismo sitio dirían que son dos.
 *
 * Lo que la maqueta enseñaba y esta pantalla **no**, porque todavía no existe y decirlo sería afirmar lo que no se mide
 * (docs/00 P1): el recuento en vivo, los pitidos y las preguntas del descanso que prometía «El PC responde»; la tarjeta
 * de colores en el encuadre; y el ejercicio y las series de cada sesión de la lista —están en su registro, a un toque—.
 *
 * Los avisos de la batería y del espacio **no impiden grabar** (§4.1): dicen lo que pasará, con las cifras de
 * `StrengthPreflight` y de `BatteryGuard` y no con copias. Tampoco el de los discos (capa C2a): sin sus medidas, el PC
 * no lee la carga y la preguntará.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrengthScreen(
    state: StrengthUiState,
    onIntent: (StrengthIntent) -> Unit,
    viewfinder: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.strength_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(StrengthIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
                actions = {
                    TextButton(
                        onClick = { onIntent(StrengthIntent.OpenPanel) },
                        modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
                    ) {
                        Text(stringResource(R.string.strength_open_panel))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ViewfinderBox(state.viewfinder, onIntent, viewfinder)
            StatusCards(state, onIntent)
            RecordBlock(state, onIntent)
            RecentBlock(state.recent, onIntent)
            Entries(state.pc, onIntent)
        }
    }
}

/**
 * El encuadre, o lo que falta para tenerlo: el permiso, que Android lo dé desde sus ajustes, o una cámara que no se
 * dejó abrir. La etiqueta dice de qué cámara es y que lo que se ve es lo que se graba.
 */
@Composable
private fun ViewfinderBox(
    state: ViewfinderState,
    onIntent: (StrengthIntent) -> Unit,
    viewfinder: @Composable (Modifier) -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(VIEWFINDER_HEIGHT_DP.dp)
            .clip(RoundedCornerShape(CORNER_DP.dp))
            .background(MaterialTheme.colorScheme.inverseSurface),
    ) {
        if (state == ViewfinderState.SHOWING) {
            viewfinder(Modifier.fillMaxSize())
        } else {
            ViewfinderMessage(state, onIntent, Modifier.align(Alignment.Center))
        }
        if (state == ViewfinderState.SHOWING || state == ViewfinderState.OPENING) {
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = RoundedCornerShape(CORNER_DP.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp),
            ) {
                Text(
                    stringResource(R.string.strength_viewfinder_label),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ViewfinderMessage(
    state: ViewfinderState,
    onIntent: (StrengthIntent) -> Unit,
    modifier: Modifier,
) {
    val message = when (state) {
        ViewfinderState.PERMISSION_NEEDED -> R.string.strength_camera_denied
        ViewfinderState.BLOCKED -> R.string.strength_camera_blocked
        ViewfinderState.UNAVAILABLE -> R.string.strength_viewfinder_unavailable
        ViewfinderState.OPENING, ViewfinderState.SHOWING -> R.string.strength_viewfinder_opening
    }
    val action = when (state) {
        ViewfinderState.PERMISSION_NEEDED -> R.string.strength_camera_allow to StrengthIntent.AllowCamera
        ViewfinderState.BLOCKED -> R.string.strength_camera_open_settings to StrengthIntent.OpenAppSettings
        ViewfinderState.UNAVAILABLE -> R.string.strength_retry to StrengthIntent.RetryViewfinder
        ViewfinderState.OPENING, ViewfinderState.SHOWING -> null
    }
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(message),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.inverseOnSurface,
            textAlign = TextAlign.Center,
        )
        action?.let { (label, intent) ->
            Button(onClick = { onIntent(intent) }, modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp)) {
                Text(stringResource(label))
            }
        }
    }
}

/** El PC y la batería: lado a lado en la tableta, como la maqueta, y uno debajo del otro si no caben. */
@Composable
private fun StatusCards(
    state: StrengthUiState,
    onIntent: (StrengthIntent) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= TWO_COLUMNS_DP.dp) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PcCard(state.pc, onIntent, Modifier.weight(1f).fillMaxHeight())
                BatteryCard(state.battery, state.lowStorage, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PcCard(state.pc, onIntent, Modifier.fillMaxWidth())
                BatteryCard(state.battery, state.lowStorage, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Lo que respondió el PC, con lo que significa **en esta capa**: que la sesión le llegue en directo y nada más, porque
 * todavía no cuenta ni analiza nada. Sin respuesta, «se grabará igual». El modo de prueba se destaca como un aviso
 * (L4-2): responde, pero con él no se sube ni se ordena nada, y emparejado a él por descuido las sesiones de verdad se
 * quedarían sin subir.
 */
@Composable
private fun PcCard(
    pc: PcState?,
    onIntent: (StrengthIntent) -> Unit,
    modifier: Modifier,
) {
    val calm = pc == null || pc == PcState.Responds || pc == PcState.NotPaired
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (calm) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.tertiaryContainer
            },
        ),
        modifier = modifier,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(pcTitle(pc)), style = MaterialTheme.typography.titleMedium)
            pcDetail(pc)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            when (pc) {
                null, PcState.Responds -> Unit
                PcState.NotPaired -> Button(
                    onClick = { onIntent(StrengthIntent.OpenPairing) },
                    modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
                ) {
                    Text(stringResource(R.string.strength_pc_pair))
                }
                else -> {
                    OutlinedButton(
                        onClick = { onIntent(StrengthIntent.RetryPc) },
                        modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
                    ) {
                        Text(stringResource(R.string.strength_retry))
                    }
                    TextButton(
                        onClick = { onIntent(StrengthIntent.OpenPairing) },
                        modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
                    ) {
                        Text(stringResource(R.string.strength_pc_review))
                    }
                }
            }
        }
    }
}

/** La batería y el espacio: avisos, con las cifras de `StrengthPreflight` y de `BatteryGuard`. */
@Composable
private fun BatteryCard(
    battery: BatteryView,
    lowStorage: Boolean,
    modifier: Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (battery.low || lowStorage) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = modifier,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(batteryTitle(battery), style = MaterialTheme.typography.titleMedium)
            Text(
                if (battery.low) {
                    stringResource(
                        R.string.strength_battery_low_detail,
                        StrengthPreflight.LOW_BATTERY_PERCENT,
                        BatteryGuard.CRITICAL_PERCENT,
                    )
                } else {
                    stringResource(R.string.strength_battery_detail)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (lowStorage) {
                Text(
                    stringResource(R.string.strength_storage_low, wholeGigabytes(StrengthPreflight.MIN_FREE_BYTES)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** «Grabar» o «Grabar sin PC», con lo que hace y lo que falta si no se puede. */
@Composable
private fun RecordBlock(
    state: StrengthUiState,
    onIntent: (StrengthIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = { onIntent(StrengthIntent.Record) },
            enabled = state.canRecord,
            shape = RoundedCornerShape(percent = 50),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RECORD_HEIGHT_DP.dp),
        ) {
            if (!state.starting) {
                Box(
                    Modifier
                        .size(RECORD_DOT_DP.dp)
                        .background(LocalContentColor.current, CircleShape),
                )
                Spacer(Modifier.width(12.dp))
            }
            Text(
                stringResource(
                    when {
                        state.starting -> R.string.strength_record_starting
                        state.withoutPc -> R.string.strength_record_without_pc
                        else -> R.string.strength_record
                    },
                ),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        Text(
            stringResource(R.string.strength_record_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.viewfinder == ViewfinderState.PERMISSION_NEEDED || state.viewfinder == ViewfinderState.BLOCKED) {
            Text(stringResource(R.string.strength_record_no_camera), style = MaterialTheme.typography.bodyMedium)
        }
        // avisa y no impide nada: sin las medidas de los discos, o con diámetros distintos, el PC no lee la carga y la
        // pregunta (capa C2a). Cada caso con su frase: con todas las medidas puestas no se dice que falta alguna
        state.discsWarning?.let { warning ->
            Text(
                stringResource(
                    when (warning) {
                        DiscsWarning.MISSING -> R.string.strength_start_discs_missing
                        DiscsWarning.DIAMETERS_DIFFER -> R.string.strength_start_discs_diameters_differ
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        state.startFailure?.let {
            Text(
                stringResource(startFailureText(it)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Las últimas sesiones: cuándo, lo que duró el vídeo con su registro, y dónde está la grabación. Cada fila lleva a su
 * registro, y «Ver todas», a la lista entera.
 */
@Composable
private fun RecentBlock(
    recent: RecentSessions,
    onIntent: (StrengthIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.strength_recent_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onIntent(StrengthIntent.OpenSessions) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_recent_all))
            }
        }
        SessionList(recent, onOpen = { onIntent(StrengthIntent.OpenSession(it)) })
    }
}

/**
 * Una lista de sesiones —las últimas de Fuerza, o todas—: cargando no dice nada, si no se pudo leer lo dice, vacía lo
 * dice, y con filas, cada una lleva a su registro ([onOpen]).
 */
@Composable
internal fun SessionList(
    sessions: RecentSessions,
    onOpen: (sessionId: String) -> Unit,
) {
    when (sessions) {
        RecentSessions.Loading -> Unit
        RecentSessions.Failed -> Text(
            stringResource(R.string.strength_recent_error),
            style = MaterialTheme.typography.bodyMedium,
        )
        is RecentSessions.Ready -> if (sessions.rows.isEmpty()) {
            Text(
                stringResource(R.string.strength_recent_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            sessions.rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider()
                SessionRowItem(row, onOpen)
            }
        }
    }
}

@Composable
private fun SessionRowItem(
    row: SessionRow,
    onOpen: (sessionId: String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.strength_row_open)) { onOpen(row.id) }
            .heightIn(min = TOUCH_TARGET_DP.dp)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(startedText(row.startedAt), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(
                when (row.registry) {
                    RowRegistry.NOT_ANALYZED -> R.string.strength_row_not_analyzed
                    RowRegistry.PROVISIONAL -> R.string.strength_row_provisional
                    RowRegistry.DEFINITIVE -> R.string.strength_row_definitive
                },
                durationText(row.durationMicros),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            rowStatusText(row),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Las entradas de abajo: los discos con el peso corporal, y «El PC». Lado a lado en la tableta. */
@Composable
private fun Entries(
    pc: PcState?,
    onIntent: (StrengthIntent) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= TWO_COLUMNS_DP.dp) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DiscsEntry(onIntent, Modifier.weight(1f).fillMaxHeight())
                PairingEntry(pc, onIntent, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DiscsEntry(onIntent, Modifier.fillMaxWidth())
                PairingEntry(pc, onIntent, Modifier.fillMaxWidth())
            }
        }
    }
}

/** «Discos y peso corporal»: las medidas de los discos, con las que el PC lee la carga, y el peso corporal apuntado. */
@Composable
private fun DiscsEntry(
    onIntent: (StrengthIntent) -> Unit,
    modifier: Modifier,
) {
    EntryCard(
        title = stringResource(R.string.strength_discs_entry),
        detail = stringResource(R.string.strength_discs_entry_detail),
        onClick = { onIntent(StrengthIntent.OpenDiscs) },
        modifier = modifier,
    )
}

/** «El PC»: la dirección y el token, y si hay uno emparejado. */
@Composable
private fun PairingEntry(
    pc: PcState?,
    onIntent: (StrengthIntent) -> Unit,
    modifier: Modifier,
) {
    EntryCard(
        title = stringResource(R.string.strength_pc_entry),
        detail = stringResource(
            when (pc) {
                null -> R.string.strength_pc_entry_detail
                PcState.NotPaired -> R.string.strength_pc_entry_not_paired
                else -> R.string.strength_pc_entry_paired
            },
        ),
        onClick = { onIntent(StrengthIntent.OpenPairing) },
        modifier = modifier,
    )
}

@Composable
private fun EntryCard(
    title: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    OutlinedCard(onClick = onClick, modifier = modifier) {
        Column(
            Modifier
                .padding(16.dp)
                .heightIn(min = TOUCH_TARGET_DP.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** «Batería al 78 %», «…, cargando», o que el sistema no lo dice. */
@Composable
private fun batteryTitle(battery: BatteryView): String {
    val percent = battery.percent
    return when {
        percent == null -> stringResource(R.string.strength_battery_unknown)
        battery.charging -> stringResource(R.string.strength_battery_charging, percent)
        else -> stringResource(R.string.strength_battery, percent)
    }
}

/** Dónde está la grabación, con «Interrumpida» delante si no se paró a mano. */
@Composable
private fun rowStatusText(row: SessionRow): String {
    val where = when (val status = row.status) {
        RowStatus.Recording -> stringResource(R.string.strength_state_recording)
        RowStatus.Open -> stringResource(R.string.strength_state_open)
        RowStatus.Received -> stringResource(R.string.strength_state_received)
        RowStatus.NothingRecorded -> stringResource(R.string.strength_state_nothing_recorded)
        RowStatus.Lost -> stringResource(R.string.strength_state_lost)
        RowStatus.VideoDeleted -> stringResource(R.string.strength_state_video_deleted)
        is RowStatus.Pending ->
            status.totalBytes
                ?.let { stringResource(R.string.strength_state_pending, sizeText(it)) }
                ?: stringResource(R.string.strength_state_pending_no_size)
        is RowStatus.Uploading -> stringResource(
            R.string.strength_state_uploading,
            sizeText(status.sentBytes),
            sizeText(status.totalBytes),
        )
    }
    return if (row.interrupted) stringResource(R.string.strength_state_interrupted, where) else where
}

/**
 * El título de la tarjeta del PC: el mismo texto que da «Probar conexión» en «El PC» (§4.5). El modo de prueba y la red
 * que el PC no admite tienen el suyo (L4-2, L4-3): el primero responde y no es el de verdad, y la segunda se arregla en
 * el PC, no en la dirección, que es lo que diría «no es de tu red local».
 */
internal fun pcTitle(pc: PcState?): Int = when (pc) {
    null -> R.string.strength_pc_checking
    PcState.Responds -> R.string.strength_pc_responds
    PcState.Replay -> R.string.strength_pc_replay
    PcState.Unreachable -> R.string.strength_pc_unreachable
    PcState.NotPaired -> R.string.strength_pc_not_paired
    PcState.WrongToken -> R.string.strength_pc_wrong_token
    PcState.NotLectio -> R.string.strength_pc_not_lectio
    PcState.OtherProtocol -> R.string.strength_pc_other_protocol
    PcState.NotLocal -> R.string.strength_pc_not_local
    PcState.NetworkRejected -> R.string.strength_pc_network_rejected
}

/** Lo que significa para la sesión que va a empezar; null mientras se pregunta. La versión, la de `PcStatus`. */
@Composable
private fun pcDetail(pc: PcState?): String? = when (pc) {
    null -> null
    PcState.Responds -> stringResource(R.string.strength_pc_responds_detail)
    PcState.Replay -> stringResource(R.string.strength_pc_replay_detail)
    PcState.Unreachable -> stringResource(R.string.strength_pc_unreachable_detail)
    PcState.NotPaired -> stringResource(R.string.strength_pc_not_paired_detail)
    PcState.WrongToken -> stringResource(R.string.strength_pc_wrong_token_detail)
    PcState.NotLectio -> stringResource(R.string.strength_pc_not_lectio_detail)
    PcState.OtherProtocol -> stringResource(R.string.strength_pc_other_protocol_detail, PcStatus.PROTOCOL)
    PcState.NotLocal -> stringResource(R.string.strength_pc_not_local_detail)
    PcState.NetworkRejected -> stringResource(R.string.strength_pc_network_rejected_detail)
}

private fun startFailureText(failure: StartFailure): Int = when (failure) {
    StartFailure.CAMERA -> R.string.strength_start_failed_camera
    StartFailure.STORAGE -> R.string.strength_start_failed_storage
    StartFailure.OTHER -> R.string.strength_start_failed
}

/** La altura de la caja del encuadre 🟦: en la tableta en vertical, sitio para ver el rack entero sin desplazar. */
private const val VIEWFINDER_HEIGHT_DP = 420

/** Desde este ancho, el PC y la batería van lado a lado, como en la maqueta de la tableta. */
private const val TWO_COLUMNS_DP = 600

private const val RECORD_HEIGHT_DP = 80
private const val RECORD_DOT_DP = 20
private const val CORNER_DP = 16

/** Tamaño táctil mínimo (docs/07 §10). */
internal const val TOUCH_TARGET_DP = 48
