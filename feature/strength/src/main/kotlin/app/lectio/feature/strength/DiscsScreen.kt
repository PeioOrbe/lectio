package app.lectio.feature.strength

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthPreferences
import app.lectio.engine.strength.DiscColorCheck
import java.time.LocalDateTime

/**
 * Los discos, sus colores y el peso corporal, sin estado (fase 12, capa E, G768; maqueta «Discos»): cada disco con su
 * color, su nombre, sus medidas y si su color se distingue de los otros, con «Fotografiar» o «Repetir foto» y
 * «Editar»; la barra; la tarjeta de referencia; y el peso corporal con «Apuntar».
 *
 * Lo que dice cada cosa, y por qué así (docs/00 P1, G305):
 * - **Que un color se distingue** es una comparación de las fotos entre sí, una ayuda para elegirlo (`DiscColors`), y
 *   se dice que no es una garantía.
 * - **La tarjeta de referencia, en condicional**: el detector de discos del PC la usaría, y ese detector todavía no
 *   existe. Lo que haría se dice en condicional, y detrás, en indicativo, que hoy el PC no lee los discos.
 * - **El peso corporal** dice desde cuándo vale y para qué sesiones —las que empiezan a tantos días de él o menos,
 *   antes o después (G716)—, y con un peso fuera de rango, que no se ha apuntado nada y entre qué valores.
 *
 * Lo que la maqueta enseñaba y aquí **no**: el «dos discos de cada peso» del texto de arriba, que es el inventario del
 * usuario y no una regla —aquí cada disco dice cuántos tiene—; y la barra «la misma en banca y sentadilla», que dice
 * lo que hace la app con ella y no lo que tiene el usuario en el rack.
 *
 * Con «Fotografiar» abierto, el encuadre de la frontal ocupa la pantalla con el recuadro donde se lee el color, que es
 * el mismo que lee la cámara ([ControllerViewfinder.COLOR_BOX_SIDE_FRACTION]). [viewfinder] lo pinta la ruta con
 * `CameraXViewfinder`; en las capturas, nada. [frameAspect] es el lado corto entre el largo del fotograma, para
 * dibujar el recuadro sobre lo que se ve; sin él, el de lo que se pide grabar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscsScreen(
    state: DiscsUiState,
    onIntent: (DiscsIntent) -> Unit,
    viewfinder: @Composable (Modifier) -> Unit,
    frameAspect: Float? = null,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.strength_discs_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(DiscsIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        val photo = state.photo
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (photo != null) {
                PhotoPaneContent(photo, onIntent, viewfinder, frameAspect ?: DEFAULT_FRAME_ASPECT)
            } else {
                DiscsContent(state, onIntent)
            }
        }
    }
}

@Composable
private fun DiscsContent(
    state: DiscsUiState,
    onIntent: (DiscsIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.strength_discs_intro), style = MaterialTheme.typography.bodyLarge)
        DiscsCard(state, onIntent)
        Secondary(stringResource(R.string.strength_discs_check_note))
        ReferenceCard(state.discs)
        BodyWeightCard(state, onIntent)
    }
}

/** Los discos del inventario, cada uno en su fila —o abierto para editarlo—, y la barra al final. */
@Composable
private fun DiscsCard(
    state: DiscsUiState,
    onIntent: (DiscsIntent) -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CARD_CORNER_DP.dp)) {
        state.discs.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            val editor = state.editing?.takeIf { it.weightKg == row.disc.weightKg }
            if (editor == null) {
                DiscRowItem(row, onIntent)
            } else {
                DiscEditorItem(editor, onIntent)
            }
        }
        state.barKg?.let { bar ->
            HorizontalDivider()
            BarRow(bar)
        }
    }
}

/** La barra: su peso y lo que es para la app, la que se suma a los discos en banca y en sentadilla. */
@Composable
private fun BarRow(kg: Double) {
    Row(
        Modifier
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .heightIn(min = TOUCH_TARGET_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(kgText(kg), style = weightStyle(), modifier = Modifier.width(weightWidth()))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.strength_discs_bar_title), style = MaterialTheme.typography.titleMedium)
            Secondary(stringResource(R.string.strength_discs_bar_detail))
        }
    }
}

/** Un disco: su peso, su color, su nombre, cuántos y sus medidas, lo que se dice de su color, y sus botones. */
@Composable
private fun DiscRowItem(
    row: DiscRow,
    onIntent: (DiscsIntent) -> Unit,
) {
    val disc = row.disc
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(kgText(disc.weightKg), style = weightStyle(), modifier = Modifier.width(weightWidth()))
        Swatch(disc.colorArgb, SWATCH_DP, CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                disc.colorName.ifBlank { stringResource(R.string.strength_discs_unnamed) },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            )
            Secondary(sizeLine(disc))
            Text(checkText(row.check), style = MaterialTheme.typography.bodyMedium)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val photo = if (disc.colorArgb ==
                null
            ) {
                R.string.strength_discs_photo
            } else {
                R.string.strength_discs_photo_again
            }
            OutlinedButton(
                onClick = { onIntent(DiscsIntent.TakePhoto(disc.weightKg)) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(photo))
            }
            TextButton(
                onClick = { onIntent(DiscsIntent.Edit(disc.weightKg)) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_discs_edit))
            }
        }
    }
}

/** Un disco abierto: su nombre y sus medidas en centímetros, «Guardar» y «Cancelar», y por qué no se guardó. */
@Composable
private fun DiscEditorItem(
    editor: DiscEditor,
    onIntent: (DiscsIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.strength_discs_editing, kgText(editor.weightKg)),
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            value = editor.name,
            onValueChange = { onIntent(DiscsIntent.EditName(it)) },
            label = { Text(stringResource(R.string.strength_discs_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MeasureField(
                value = editor.diameter,
                label = stringResource(R.string.strength_discs_diameter_label),
                onChange = { onIntent(DiscsIntent.EditDiameter(it)) },
                modifier = Modifier.weight(1f),
            )
            MeasureField(
                value = editor.thickness,
                label = stringResource(R.string.strength_discs_thickness_label),
                onChange = { onIntent(DiscsIntent.EditThickness(it)) },
                modifier = Modifier.weight(1f),
            )
        }
        editor.problem?.let { Problem(editProblemText(it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { onIntent(DiscsIntent.SaveEdit) },
                enabled = !editor.saving,
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_discs_save))
            }
            OutlinedButton(
                onClick = { onIntent(DiscsIntent.CancelEdit) },
                enabled = !editor.saving,
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_discs_cancel))
            }
        }
    }
}

@Composable
private fun MeasureField(
    value: String,
    label: String,
    onChange: (String) -> Unit,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        supportingText = { Text(stringResource(R.string.strength_discs_empty_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = modifier,
    )
}

/**
 * La tarjeta de referencia, **en condicional**: los colores fotografiados —y un hueco por los que faltan—, y lo que el
 * detector de discos haría con ella, que todavía no existe.
 */
@Composable
private fun ReferenceCard(discs: List<DiscRow>) {
    CardColumn {
        Text(
            stringResource(R.string.strength_discs_card_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            discs.forEach { row ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Swatch(row.disc.colorArgb, CARD_SWATCH_DP, RoundedCornerShape(SWATCH_CORNER_DP.dp))
                    Text(kgText(row.disc.weightKg), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Text(stringResource(R.string.strength_discs_card_text), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * El peso corporal: el que vale hoy con desde cuándo y para qué sesiones, o el último que ya no vale, o ninguno; el
 * campo con «Apuntar», y por qué no se apuntó.
 */
@Composable
private fun BodyWeightCard(
    state: DiscsUiState,
    onIntent: (DiscsIntent) -> Unit,
) {
    CardColumn {
        BodyWeightText(state.bodyWeight)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = state.weightInput,
                onValueChange = { onIntent(DiscsIntent.WeightInput(it)) },
                label = { Text(stringResource(R.string.strength_weight_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { onIntent(DiscsIntent.RecordWeight) },
                enabled = !state.savingWeight,
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_weight_record))
            }
        }
        state.weightProblem?.let { Problem(weightProblemText(it)) }
        Secondary(stringResource(R.string.strength_weight_never_rewrites))
    }
}

/**
 * El peso corporal: cuánto, cuándo se apuntó y **entre qué dos instantes empiezan las sesiones para las que vale**
 * (L2-10), o que no hay ninguno. Los extremos son los de `BodyWeights.validFor`, que compara instantes: decirlos en
 * días prometería una tarde que ya no entra.
 */
@Composable
private fun BodyWeightText(view: BodyWeightView) {
    val (title, detail) = when (view) {
        BodyWeightView.Loading -> return
        is BodyWeightView.None ->
            stringResource(R.string.strength_weight_title_none) to stringResource(R.string.strength_weight_none_detail)
        is BodyWeightView.Current -> stringResource(R.string.strength_weight_title, kgText(view.kg)) to
            stringResource(
                R.string.strength_weight_current,
                momentText(view.recordedAt),
                momentText(view.validFrom),
                momentText(view.validUntil),
            )
        is BodyWeightView.Stale -> stringResource(R.string.strength_weight_title_stale) to
            stringResource(
                R.string.strength_weight_stale,
                kgText(view.kg),
                momentText(view.recordedAt),
                momentText(view.validFrom),
                momentText(view.validUntil),
            )
    }
    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
    Secondary(detail)
}

/**
 * Un instante del peso corporal con su día y su hora: «el 12 oct 2026 a las 8:00», «Oct 12, 2026 at 8:00 AM». Es un
 * plural por la hora, que en español es «a la 1:00» y «a las 13:00».
 */
@Composable
private fun momentText(at: LocalDateTime): String =
    pluralStringResource(R.plurals.strength_weight_moment, at.hour, dateText(at.toLocalDate()), timeText(at))

/**
 * «Fotografiar»: el encuadre de la frontal con el recuadro del color encima, lo que hay que hacer, «Leer el color» y
 * «Cancelar». Sin permiso o sin cámara, lo que falta en lugar del encuadre.
 */
@Composable
private fun PhotoPaneContent(
    photo: PhotoPane,
    onIntent: (DiscsIntent) -> Unit,
    viewfinder: @Composable (Modifier) -> Unit,
    frameAspect: Float,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.strength_discs_photo_title, kgText(photo.weightKg)),
            style = MaterialTheme.typography.titleLarge,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(CARD_CORNER_DP.dp))
                .background(MaterialTheme.colorScheme.inverseSurface),
        ) {
            if (photo.viewfinder == ViewfinderState.SHOWING) {
                viewfinder(Modifier.fillMaxSize())
                ColorBox(frameAspect, Modifier.fillMaxSize())
            } else {
                PhotoViewfinderMessage(photo.viewfinder, onIntent, Modifier.align(Alignment.Center))
            }
        }
        Text(stringResource(R.string.strength_discs_photo_hint), style = MaterialTheme.typography.bodyLarge)
        photo.problem?.let { Problem(photoProblemText(it)) }
        PhotoButtons(photo, onIntent)
    }
}

@Composable
private fun PhotoButtons(
    photo: PhotoPane,
    onIntent: (DiscsIntent) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val read = if (photo.reading) R.string.strength_discs_reading else R.string.strength_discs_read
        Button(
            onClick = { onIntent(DiscsIntent.ReadColor) },
            enabled = photo.viewfinder == ViewfinderState.SHOWING && !photo.reading,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = PHOTO_BUTTON_DP.dp),
        ) {
            Text(stringResource(read), style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(
            onClick = { onIntent(DiscsIntent.CancelPhoto) },
            enabled = !photo.reading,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = PHOTO_BUTTON_DP.dp),
        ) {
            Text(stringResource(R.string.strength_discs_cancel), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * El recuadro donde se lee el color, sobre el fotograma **tal como se ve**: entero y centrado en su caja
 * (`ContentScale.Fit`), de pie con la tableta en vertical, y un cuadrado centrado de lado
 * [ControllerViewfinder.COLOR_BOX_SIDE_FRACTION] × su lado corto, que es el que lee la cámara (`ColorSampleBox`).
 * [aspect] es el lado corto del fotograma entre el largo. Blanco de trazos sobre negro, para que se vea con cualquier
 * fondo.
 */
@Composable
private fun ColorBox(
    aspect: Float,
    modifier: Modifier,
) {
    val description = stringResource(R.string.strength_discs_box_description)
    Canvas(modifier.semantics { contentDescription = description }) {
        // El fotograma de pie, ajustado a la caja: lo más ancho que quepa sin pasarse de alto.
        val frameWidth = minOf(size.width, size.height * aspect)
        val side = (frameWidth * ControllerViewfinder.COLOR_BOX_SIDE_FRACTION).toFloat()
        val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f)
        val width = BOX_OUTLINE_DP.dp.toPx()
        drawRect(Color.Black, topLeft, Size(side, side), style = Stroke(width = width * 2))
        val dash = PathEffect.dashPathEffect(floatArrayOf(BOX_DASH_DP.dp.toPx(), BOX_DASH_DP.dp.toPx()))
        drawRect(Color.White, topLeft, Size(side, side), style = Stroke(width = width, pathEffect = dash))
    }
}

/** Lo que falta para tener el encuadre: el permiso, que lo dé Android en sus ajustes, o una cámara que no se abrió. */
@Composable
private fun PhotoViewfinderMessage(
    state: ViewfinderState,
    onIntent: (DiscsIntent) -> Unit,
    modifier: Modifier,
) {
    val message = when (state) {
        ViewfinderState.PERMISSION_NEEDED -> R.string.strength_discs_camera_denied
        ViewfinderState.BLOCKED -> R.string.strength_camera_blocked
        ViewfinderState.UNAVAILABLE -> R.string.strength_viewfinder_unavailable
        ViewfinderState.OPENING, ViewfinderState.SHOWING -> R.string.strength_viewfinder_opening
    }
    val action = when (state) {
        ViewfinderState.PERMISSION_NEEDED -> R.string.strength_camera_allow to DiscsIntent.AllowCamera
        ViewfinderState.BLOCKED -> R.string.strength_camera_open_settings to DiscsIntent.OpenAppSettings
        ViewfinderState.UNAVAILABLE -> R.string.strength_retry to DiscsIntent.RetryViewfinder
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

/** El color de una foto, o un hueco con el borde de trazos si el disco está sin fotografiar: no es un color. */
@Composable
private fun Swatch(
    argb: Int?,
    sizeDp: Int,
    shape: RoundedCornerShape,
) {
    val outline = MaterialTheme.colorScheme.onSurface
    if (argb != null) {
        Box(
            Modifier
                .size(sizeDp.dp)
                .clip(shape)
                .background(Color(argb))
                .border(BorderStroke(2.dp, outline), shape),
        )
    } else {
        val round = shape == CircleShape
        Canvas(Modifier.size(sizeDp.dp)) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(DASH_DP.dp.toPx(), DASH_DP.dp.toPx()))
            val stroke = Stroke(width = 2.dp.toPx(), pathEffect = dash)
            val inset = stroke.width / 2f
            val corner = if (round) size.minDimension / 2f else SWATCH_CORNER_DP.dp.toPx()
            drawRoundRect(
                outline.copy(alpha = EMPTY_SWATCH_ALPHA),
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke.width, size.height - stroke.width),
                cornerRadius = CornerRadius(corner),
                style = stroke,
            )
        }
    }
}

/** Una tarjeta con su columna: la de la tarjeta de referencia y la del peso corporal. */
@Composable
private fun CardColumn(content: @Composable () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CARD_CORNER_DP.dp)) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Problem(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/** «2 discos · 45 cm de diámetro · 5 cm de grosor», con «sin medir» en lo que falta. */
@Composable
private fun sizeLine(disc: DiscSpec): String {
    val locale = screenLocale()
    val diameter = disc.diameterMm
        ?.let { stringResource(R.string.strength_discs_diameter, centimetresAmount(it, locale)) }
        ?: stringResource(R.string.strength_discs_diameter_unknown)
    val thickness = disc.thicknessMm
        ?.let { stringResource(R.string.strength_discs_thickness, centimetresAmount(it, locale)) }
        ?: stringResource(R.string.strength_discs_thickness_unknown)
    val count = pluralStringResource(R.plurals.strength_discs_count, disc.count, disc.count)
    return listOf(count, diameter, thickness).joinToString(SEPARATOR)
}

/**
 * Lo que se dice del color de un disco (`DiscColorCheck`): sin fotografiar; sin otro fotografiado con que compararlo;
 * con cuáles se confunde, con la luz de la foto y con poca luz; o que se distingue de los otros fotografiados.
 */
@Composable
private fun checkText(check: DiscColorCheck): String = when (check) {
    is DiscColorCheck.NotPhotographed -> stringResource(R.string.strength_discs_not_photographed)
    is DiscColorCheck.Photographed -> {
        val confused = check.confusedWithKg
        val lowLight = check.confusedInLowLightWithKg
        val compared = check.comparedWithKg.size
        when {
            compared == 0 -> stringResource(R.string.strength_discs_alone)
            confused.isNotEmpty() && lowLight.isNotEmpty() -> stringResource(
                R.string.strength_discs_confused_both,
                weightList(confused),
                weightList(lowLight),
            )
            confused.isNotEmpty() -> stringResource(R.string.strength_discs_confused, weightList(confused))
            lowLight.isNotEmpty() -> stringResource(R.string.strength_discs_confused_low_light, weightList(lowLight))
            else -> pluralStringResource(R.plurals.strength_discs_distinct, compared, compared)
        }
    }
}

/** «20 kg», «20 kg y 15 kg», «20 kg, 15 kg y 10 kg». */
@Composable
private fun weightList(kgs: List<Double>): String {
    val names = kgs.map { kgText(it) }
    return if (names.size == 1) {
        names.single()
    } else {
        stringResource(R.string.strength_list_last, names.dropLast(1).joinToString(", "), names.last())
    }
}

@Composable
private fun editProblemText(problem: EditProblem): String {
    val locale = screenLocale()
    return when (problem) {
        EditProblem.NotCentimetres -> stringResource(R.string.strength_discs_not_cm)
        is EditProblem.DiameterOutOfRange -> stringResource(
            R.string.strength_discs_diameter_range,
            centimetresAmount(problem.allowedMm.first, locale),
            centimetresAmount(problem.allowedMm.last, locale),
        )
        is EditProblem.ThicknessOutOfRange -> stringResource(
            R.string.strength_discs_thickness_range,
            centimetresAmount(problem.allowedMm.first, locale),
            centimetresAmount(problem.allowedMm.last, locale),
        )
        EditProblem.NoSuchDisc -> stringResource(R.string.strength_discs_no_such)
        EditProblem.Failed -> stringResource(R.string.strength_discs_save_failed)
    }
}

@Composable
private fun weightProblemText(problem: WeightProblem): String {
    val locale = screenLocale()
    return when (problem) {
        WeightProblem.NotANumber -> stringResource(R.string.strength_weight_not_a_number)
        is WeightProblem.OutOfRange -> stringResource(
            R.string.strength_weight_out_of_range,
            kgAmount(problem.allowedKg.start, locale),
            kgAmount(problem.allowedKg.endInclusive, locale),
        )
        WeightProblem.Failed -> stringResource(R.string.strength_weight_failed)
    }
}

@Composable
private fun photoProblemText(problem: PhotoProblem): String = stringResource(
    when (problem) {
        PhotoProblem.NO_IMAGE -> R.string.strength_discs_no_image
        PhotoProblem.NO_SUCH_DISC -> R.string.strength_discs_no_such
        PhotoProblem.FAILED -> R.string.strength_discs_save_failed
    },
)

/** El ancho de la columna del peso, que crece con la letra del sistema para que «20 kg» no se parta en dos líneas. */
@Composable
private fun weightWidth(): Dp = WEIGHT_WIDTH_DP.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)

@Composable
private fun weightStyle() = MaterialTheme.typography.headlineSmall.copy(
    fontWeight = FontWeight.Bold,
    fontFeatureSettings = "tnum",
)

/**
 * El lado corto entre el largo del fotograma mientras la cámara no da el suyo: el de lo que se pide grabar con los
 * ajustes de fábrica, que es la proporción con que se pide también el encuadre.
 */
private val DEFAULT_FRAME_ASPECT: Float =
    StrengthPreferences().let { it.videoShortSidePx.toFloat() / it.videoLongSidePx }

private const val SEPARATOR = " · "
private const val CARD_CORNER_DP = 16
private const val WEIGHT_WIDTH_DP = 88
private const val SWATCH_DP = 52
private const val CARD_SWATCH_DP = 64
private const val SWATCH_CORNER_DP = 8
private const val PHOTO_BUTTON_DP = 64
private const val BOX_OUTLINE_DP = 3
private const val BOX_DASH_DP = 10
private const val DASH_DP = 4
private const val EMPTY_SWATCH_ALPHA = 0.6f
