package app.lectio.feature.strength

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.DiscSpec
import app.lectio.engine.strength.ConfusableLoads
import app.lectio.engine.strength.DiscWidthCheck
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDateTime
import java.util.Locale

/**
 * Los discos y el peso corporal, sin estado (fase 12, capa E, G768, y capa C2a; maqueta «Discos»): qué mide el PC y qué
 * necesita; cada disco con cuántos hay, su diámetro y su grosor, y «Editar»; la barra; lo que el ancho de los discos no
 * separa con esas medidas; y el peso corporal con «Apuntar».
 *
 * Lo que dice cada cosa, y por qué así (docs/00 P1):
 * - **El PC lee la carga por el grosor** de los discos de cada lado, con el diámetro común como regla (capa C2a): por
 *   eso pide el diámetro —con «El mismo en todos», porque solo lee con discos del mismo diámetro— y el grosor en el
 *   canto, medidos una vez.
 * - **Lo que el ancho no separa** es una cuenta con las medidas (`DiscWidths.check`): qué falta para que el PC lea la
 *   carga, o qué cargas ocupan casi lo mismo en la barra y se preguntarían si no se ve la junta entre dos discos. Se
 *   dice que es una cuenta y no una garantía de lo que lea el PC.
 * - **El peso corporal** dice desde cuándo vale y para qué sesiones —las que empiezan a tantos días de él o menos,
 *   antes o después (G716)—, y con un peso fuera de rango, que no se ha apuntado nada y entre qué valores.
 *
 * Lo que la maqueta enseñaba y aquí **no**: el papel de color de cada disco, su foto y la tarjeta de referencia, de la
 * lectura por color de la capa E, que la C2a sustituye; el «dos discos de cada peso» del texto de arriba, que es el
 * inventario del usuario y no una regla —aquí cada disco dice cuántos tiene—; y la barra «la misma en banca y
 * sentadilla», que dice lo que hace la app con ella y no lo que tiene el usuario en el rack.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscsScreen(
    state: DiscsUiState,
    onIntent: (DiscsIntent) -> Unit,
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
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.strength_discs_intro), style = MaterialTheme.typography.bodyLarge)
            DiscsCard(state, onIntent)
            state.widths?.let { WidthsCard(it) }
            BodyWeightCard(state, onIntent)
        }
    }
}

/** Los discos del inventario, cada uno en su fila —o abierto para editarlo—, y la barra al final. */
@Composable
private fun DiscsCard(
    state: DiscsUiState,
    onIntent: (DiscsIntent) -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CARD_CORNER_DP.dp)) {
        state.discs.forEachIndexed { index, disc ->
            if (index > 0) HorizontalDivider()
            val editor = state.editing?.takeIf { it.weightKg == disc.weightKg }
            if (editor == null) {
                DiscRowItem(disc, onIntent)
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

/** Un disco: su peso, cuántos hay y sus medidas, con «sin medir» en lo que falta, y «Editar». */
@Composable
private fun DiscRowItem(
    disc: DiscSpec,
    onIntent: (DiscsIntent) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(kgText(disc.weightKg), style = weightStyle(), modifier = Modifier.width(weightWidth()))
        Text(sizeLine(disc), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onIntent(DiscsIntent.Edit(disc.weightKg)) },
            modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.strength_discs_edit))
        }
    }
}

/**
 * Un disco abierto: su diámetro, con «El mismo en todos», y su grosor, con dónde se mide; «Guardar» y «Cancelar», y por
 * qué no se guardó.
 */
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MeasureField(
                value = editor.diameter,
                label = stringResource(R.string.strength_discs_diameter_label),
                onChange = { onIntent(DiscsIntent.EditDiameter(it)) },
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { onIntent(DiscsIntent.SameDiameterForAll) },
                enabled = !editor.saving && editor.diameter.isNotBlank(),
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_discs_same_diameter))
            }
        }
        MeasureField(
            value = editor.thickness,
            label = stringResource(R.string.strength_discs_thickness_label),
            onChange = { onIntent(DiscsIntent.EditThickness(it)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Secondary(stringResource(R.string.strength_discs_thickness_hint))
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
 * Lo que el ancho no separa (`DiscWidths.check`): lo que falta para que el PC lea la carga —el diámetro, el grosor de
 * algún peso, o un mismo diámetro para todos—; si no falta nada, las parejas de cargas que ocupan casi lo mismo en la
 * barra, o que no hay ninguna. Y que es una cuenta con las medidas, no una garantía.
 */
@Composable
private fun WidthsCard(check: DiscWidthCheck) {
    CardColumn {
        Text(
            stringResource(R.string.strength_discs_confusable_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        )
        val missing = listOfNotNull(
            stringResource(R.string.strength_discs_missing_diameter).takeIf { check.diameterMissing },
            check.thicknessMissingKg.takeIf { it.isNotEmpty() }?.let { kgs ->
                stringResource(R.string.strength_discs_missing_thickness, listText(kgs.map { kgText(it) }))
            },
            stringResource(R.string.strength_discs_diameters_differ).takeIf { check.diametersDiffer },
        )
        when {
            missing.isNotEmpty() -> missing.forEach { Body(it) }
            check.confusable.isEmpty() -> Body(stringResource(R.string.strength_discs_confusable_none))
            else -> {
                Body(stringResource(R.string.strength_discs_confusable_intro))
                check.confusable.forEach { ConfusableRow(it) }
            }
        }
        Secondary(stringResource(R.string.strength_discs_check_note))
    }
}

/** «50 kg y 60 kg: un lado ocupa 6,25 y 6,1 cm». */
@Composable
private fun ConfusableRow(pair: ConfusableLoads) {
    val locale = screenLocale()
    Text(
        stringResource(
            R.string.strength_discs_confusable,
            kgText(pair.lighterKg),
            kgText(pair.heavierKg),
            sideCentimetres(pair.lighterSideMm, locale),
            sideCentimetres(pair.heavierSideMm, locale),
        ),
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
    )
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

/** Una tarjeta con su columna: la de lo que el ancho no separa y la del peso corporal. */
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
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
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
 * Lo que ocupa un lado de la barra (`ConfusableLoads`), de milímetros a centímetros, con los decimales que tenga y
 * ninguno de más: 62,5 mm son «6,25», y 61 mm, «6,1». Es una cuenta con las medidas: no se redondea nada.
 */
private fun sideCentimetres(
    mm: Double,
    locale: Locale,
): String = NumberFormat.getNumberInstance(locale).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = SIDE_CM_DECIMALS
}.format(BigDecimal.valueOf(mm).movePointLeft(1))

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

/** El ancho de la columna del peso, que crece con la letra del sistema para que «20 kg» no se parta en dos líneas. */
@Composable
private fun weightWidth(): Dp = WEIGHT_WIDTH_DP.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)

@Composable
private fun weightStyle() = MaterialTheme.typography.headlineSmall.copy(
    fontWeight = FontWeight.Bold,
    fontFeatureSettings = "tnum",
)

private const val SEPARATOR = " · "
private const val CARD_CORNER_DP = 16
private const val WEIGHT_WIDTH_DP = 88

/** Los decimales de un lado en centímetros: los milímetros de las medidas, y el medio de los huecos entre discos. */
private const val SIDE_CM_DECIMALS = 2
