package app.lectio.feature.strength

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthDoubtValues

/**
 * Una pregunta sobre una serie (fase 12, contrato de la capa D, §6; G817; maqueta «La duda»), **la misma** en el
 * descanso, en «Corregir esta serie» y al terminar, para que una serie no se conteste distinto según dónde: de qué
 * serie es, qué se pregunta, qué vio el PC y por qué duda, y las respuestas grandes, para tocarlas a dos metros con las
 * manos ocupadas. «Otra» abre su selector en el mismo sitio: las reps de 0 a 99, o las cargas que permite el inventario
 * congelado y «sin medir».
 *
 * Desde la capa C2a, la de la carga puede valer para varias series —«Series 2 y 3 · Banca», las que llevaban los mismos
 * discos—, sus botones pueden llevar «también posible» y «como en la serie N», y al corregir la carga de una serie de
 * la que cuelgan otras se dice cuáles cambian con ella.
 *
 * Al enseñar una duda lo dice una vez ([QuestionIntent.Shown]): es cuando se apunta que se preguntó.
 *
 * **Un doble toque no contesta la pregunta que aparece debajo** (L6-1). Las preguntas de una serie salen una detrás de
 * otra en el mismo sitio y con botones del mismo tamaño, y elegir qué se corrige o tocar «Otra» cambia los botones sin
 * escribir nada: el segundo toque de un doble toque —el rebote de un dedo sudado, o repetir porque el primero no dio
 * ninguna señal— caería en lo nuevo. Así que:
 * - Sus botones **no aceptan toques hasta [CHOICE_ARM_MILLIS] 🟦 después de que aparezca lo que se elige**
 *   ([choiceKey]: otra pregunta, «Otra» abierto o cerrado, o qué se corrige; no una rep más en el selector, que se toca
 *   seguida a propósito). No se atenúan mientras: lo que se ve no cambia, solo se ignora el toque que llega demasiado
 *   pronto para haber leído nada.
 * - La pantalla los **desactiva mientras se guarda** una respuesta ([enabled]).
 * - Cada respuesta **dice a qué pregunta iba** ([QuestionIntent.Answer.target]), y el ViewModel la descarta si ya no
 *   es la que se enseña: es el toque que salió de lo viejo y llegó cuando ya estaba lo nuevo.
 */
@Composable
internal fun QuestionPanel(
    question: Question,
    enabled: Boolean,
    failed: Boolean,
    onIntent: (QuestionIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (question is Question.Doubt) {
        LaunchedEffect(question.doubtId) { onIntent(QuestionIntent.Shown(question.doubtId)) }
    }
    val armed = rememberArmed(choiceKey(question))
    val choose: (QuestionIntent) -> Unit = { intent -> if (armed) onIntent(intent) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val label = when (question) {
            is Question.Doubt -> doubtLabel(question)
            is Question.Correction -> setLabel(question.number, question.exercise)
        }
        label?.let { Text(it, style = labelStyle(), color = secondary()) }
        Text(questionText(question), style = questionStyle())
        if (question is Question.Doubt) DoubtDetail(question)
        if (question is Question.Correction) CarriedNote(question.carriedNumbers)
        Spacer(Modifier.size(12.dp))
        Answers(question, enabled, choose)
        if (failed) {
            Text(
                stringResource(R.string.strength_question_failed),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 24.sp),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Lo que se elige en una pregunta, para el bloqueo de sus botones ([rememberArmed], L6-1): **otra cosa que elegir** es
 * otra duda, «Otra» abierto o cerrado, u otra respuesta a «¿Qué corriges?»; «una menos» o «una más» del selector no lo
 * son, porque se tocan seguidas a propósito.
 */
internal sealed interface ChoiceKey {
    data class Doubt(
        val doubtId: String,
        val other: Boolean,
    ) : ChoiceKey

    data class Correction(
        val setId: String,
        val kind: DoubtKind?,
    ) : ChoiceKey
}

/** Lo que se elige ahora en [question] ([ChoiceKey]). */
internal fun choiceKey(question: Question): ChoiceKey = when (question) {
    is Question.Doubt -> ChoiceKey.Doubt(question.doubtId, other = question.picker != null)
    is Question.Correction -> ChoiceKey.Correction(question.setId, question.kind)
}

/**
 * Si lo que apareció con [key] ya acepta toques: no hasta [CHOICE_ARM_MILLIS] después, y otra vez desde cero en cuanto
 * [key] cambia (L6-1). Se cuenta en el reloj de fotogramas de Compose (`withFrameMillis`), como «Mantén pulsado para
 * parar», y no con `delay`: es la espera de un dedo, no la presentación de nada que se mida (CLAUDE.md, regla 4).
 */
@Composable
internal fun rememberArmed(key: Any): Boolean {
    var armed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        val shownAt = withFrameMillis { it }
        var now = shownAt
        while (now - shownAt < CHOICE_ARM_MILLIS) now = withFrameMillis { it }
        armed = true
    }
    return armed
}

/**
 * Lo que tarda en aceptar toques lo que acaba de aparecer en una pregunta 🟦 (L6-1): más que lo que separa los dos
 * toques de un doble toque o el rebote de un dedo, y menos de lo que se tarda en leer la pregunta y elegir.
 */
internal const val CHOICE_ARM_MILLIS = 400L

/** Lo que vio el PC, por qué duda y, si lo es, que la sesión es poco fiable. */
@Composable
private fun DoubtDetail(question: Question.Doubt) {
    val seen = seenText(question)
    if (seen.isNotEmpty()) {
        Text(seen, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 30.sp, lineHeight = 1.35.em))
    }
    if (question.unreliable) {
        Text(
            stringResource(R.string.strength_question_unreliable, question.maxRestDoubts),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 24.sp, lineHeight = 1.35.em),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * Al corregir la carga de una serie de la que cuelgan otras con los mismos discos (capa C2a): la corrección les llega
 * también, y se dice antes de elegir. Nada sin ninguna.
 */
@Composable
private fun CarriedNote(numbers: List<Int>) {
    if (numbers.isEmpty()) return
    Text(
        pluralStringResource(R.plurals.strength_carry_followers, numbers.size, numberList(numbers)),
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 26.sp, lineHeight = 1.35.em),
        color = MaterialTheme.colorScheme.primary,
    )
}

/**
 * Las respuestas: el selector abierto, qué se corrige, o los botones grandes de la duda. Cada respuesta va a la
 * pregunta de [Question.target], que solo falta mientras se elige qué se corrige, y entonces no hay respuestas.
 */
@Composable
private fun Answers(
    question: Question,
    enabled: Boolean,
    onIntent: (QuestionIntent) -> Unit,
) {
    val picker = when (question) {
        is Question.Doubt -> question.picker
        is Question.Correction -> question.picker
    }
    val target = question.target
    when {
        picker is Picker.Reps && target != null -> RepsPicker(picker, target, enabled, onIntent)
        picker is Picker.Loads && target != null -> LoadsPicker(picker, target, enabled, onIntent)
        question is Question.Correction && target == null -> {
            KindChoices(question.kinds, enabled, onIntent)
            BackButton(enabled, onIntent)
        }
        question is Question.Correction && target != null -> {
            OptionGrid(question.options, target, enabled, previousSetNumber = null, onIntent = onIntent)
            BackButton(enabled, onIntent)
        }
        question is Question.Doubt -> OptionGrid(
            options = question.options,
            target = question.target,
            enabled = enabled,
            previousSetNumber = question.loadHints?.previousSetNumber,
            onIntent = onIntent,
        )
    }
}

/**
 * Dos por fila, como en la maqueta: lo que vio el PC señalado y lo demás alrededor. [previousSetNumber] es la N de
 * «como en la serie N», si alguna respuesta la lleva.
 */
@Composable
private fun OptionGrid(
    options: List<AnswerOption>,
    target: AnswerTarget,
    enabled: Boolean,
    previousSetNumber: Int?,
    onIntent: (QuestionIntent) -> Unit,
) {
    // Igual de altos, como en la maqueta: la cifra o la palabra de cada uno, en una caja de la altura de la más grande,
    // y si alguno lleva nota, todos le guardan el sitio.
    val notes = options.map { optionNote(it, previousSetNumber) }
    val noteSlot = if (notes.any { it != null }) NO_NOTE else null
    val labelSp = options.maxOfOrNull { optionMaxSp(it.label) } ?: WORD_OPTION_SP
    val labelHeight = with(LocalDensity.current) { (labelSp * LABEL_BOX_EM).sp.toDp() }
    Column(verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
        options.indices.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                row.forEach { index ->
                    val option = options[index]
                    BigChoice(
                        label = optionLabel(option.label),
                        note = notes[index] ?: noteSlot,
                        maxSp = optionMaxSp(option.label),
                        marked = option.mark != null,
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        labelHeight = labelHeight,
                    ) {
                        onIntent(option.answer?.let { QuestionIntent.Answer(it, target) } ?: QuestionIntent.Other)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Qué se corrige de la serie: el ejercicio, las reps y, salvo en dominadas, la carga. */
@Composable
private fun KindChoices(
    kinds: List<DoubtKind>,
    enabled: Boolean,
    onIntent: (QuestionIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
        kinds.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
                row.forEach { kind ->
                    BigChoice(
                        label = kindLabel(kind),
                        note = null,
                        maxSp = KIND_SP,
                        marked = false,
                        enabled = enabled,
                        minHeight = KIND_HEIGHT_DP.dp,
                        modifier = Modifier.weight(1f),
                    ) { onIntent(QuestionIntent.Choose(kind)) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** «Otra» de las reps: el número grande con una menos y una más, y «Aceptar». */
@Composable
private fun RepsPicker(
    picker: Picker.Reps,
    target: AnswerTarget,
    enabled: Boolean,
    onIntent: (QuestionIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp, Alignment.CenterHorizontally),
        ) {
            StepButton("−", stringResource(R.string.strength_picker_less), enabled && picker.value > 0) {
                onIntent(QuestionIntent.Step(-1))
            }
            BasicText(
                text = picker.value.toString(),
                style = heroStyle(),
                color = { Color.Unspecified },
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 40.sp, maxFontSize = 120.sp),
                modifier = Modifier.widthIn(min = 180.dp, max = 260.dp),
            )
            StepButton("+", stringResource(R.string.strength_picker_more), enabled && picker.value < MAX_REPS) {
                onIntent(QuestionIntent.Step(1))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp)) {
            OutlinedButton(
                onClick = { onIntent(QuestionIntent.Back) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = BUTTON_HEIGHT_DP.dp),
            ) { Text(stringResource(R.string.strength_picker_back), style = buttonStyle()) }
            Button(
                onClick = { onIntent(QuestionIntent.Answer(StrengthDoubtValues.encodeReps(picker.value), target)) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = BUTTON_HEIGHT_DP.dp),
            ) { Text(stringResource(R.string.strength_picker_accept), style = buttonStyle()) }
        }
    }
}

/** «Otra» de la carga: las que permite el inventario congelado, tres por fila, y «sin medir». */
@Composable
private fun LoadsPicker(
    picker: Picker.Loads,
    target: AnswerTarget,
    enabled: Boolean,
    onIntent: (QuestionIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LOAD_GAP_DP.dp)) {
        picker.loads.chunked(LOADS_PER_ROW).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LOAD_GAP_DP.dp)) {
                row.forEach { kg ->
                    BigChoice(
                        label = kgText(kg),
                        note = null,
                        maxSp = LOAD_CHIP_SP,
                        marked = picker.marked == kg,
                        enabled = enabled,
                        minHeight = LOAD_CHIP_HEIGHT_DP.dp,
                        modifier = Modifier.weight(1f),
                    ) { onIntent(QuestionIntent.Answer(StrengthDoubtValues.encodeLoad(kg), target)) }
                }
                repeat(LOADS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LOAD_GAP_DP.dp)) {
            BigChoice(
                label = stringResource(R.string.strength_option_unmeasured),
                note = stringResource(R.string.strength_option_unmeasured_note),
                maxSp = LOAD_CHIP_SP,
                marked = false,
                enabled = enabled,
                minHeight = LOAD_CHIP_HEIGHT_DP.dp,
                modifier = Modifier.weight(1f),
            ) { onIntent(QuestionIntent.Answer(StrengthDoubtValues.UNMEASURED, target)) }
            OutlinedButton(
                onClick = { onIntent(QuestionIntent.Back) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = LOAD_CHIP_HEIGHT_DP.dp),
            ) { Text(stringResource(R.string.strength_picker_back), style = buttonStyle()) }
        }
    }
}

@Composable
private fun BackButton(
    enabled: Boolean,
    onIntent: (QuestionIntent) -> Unit,
) {
    OutlinedButton(
        onClick = { onIntent(QuestionIntent.Back) },
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = BUTTON_HEIGHT_DP.dp),
    ) { Text(stringResource(R.string.strength_picker_back), style = buttonStyle()) }
}

/**
 * Un botón grande de respuesta: la cifra o la palabra tan grande como quepa —hasta [maxSp]— y, debajo, su nota. El
 * señalado ([marked]) lleva el borde del acento, como en la maqueta.
 */
@Composable
private fun BigChoice(
    label: String,
    note: String?,
    maxSp: Int,
    marked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    minHeight: Dp = CHOICE_HEIGHT_DP.dp,
    labelHeight: Dp? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(CHOICE_CORNER_DP.dp)
    val onBackground = MaterialTheme.colorScheme.onBackground
    val border = if (marked) MaterialTheme.colorScheme.primary else onBackground.copy(alpha = OUTLINE_ALPHA)
    val content = if (enabled) onBackground else onBackground.copy(alpha = DISABLED_ALPHA)
    Column(
        modifier = modifier
            .heightIn(min = minHeight)
            .clip(shape)
            .background(onBackground.copy(alpha = CHOICE_FILL_ALPHA))
            .border(if (marked) 3.dp else 2.dp, border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .then(labelHeight?.let { Modifier.height(it) } ?: Modifier),
        ) {
            BasicText(
                text = label,
                style = MaterialTheme.typography.displayLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                    textAlign = TextAlign.Center,
                    lineHeight = LABEL_LINE_EM.em,
                ),
                color = { content },
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = maxSp.sp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        note?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp),
                color = content.copy(alpha = SECONDARY_ALPHA),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** «−» o «+»: un círculo grande, con su nombre para TalkBack. */
@Composable
private fun StepButton(
    symbol: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val onBackground = MaterialTheme.colorScheme.onBackground
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(STEP_DP.dp)
            .clip(RoundedCornerShape(percent = 50))
            .border(2.dp, onBackground.copy(alpha = OUTLINE_ALPHA), RoundedCornerShape(percent = 50))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        Text(
            symbol,
            style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold),
            color = if (enabled) onBackground else onBackground.copy(alpha = DISABLED_ALPHA),
        )
    }
}

@Composable
private fun questionText(question: Question): String = when (question) {
    is Question.Doubt -> questionTitle(question.kind)
    is Question.Correction ->
        question.kind?.let { questionTitle(it) } ?: stringResource(R.string.strength_correct_question, question.number)
}

@Composable
private fun optionLabel(label: OptionLabel): String = when (label) {
    is OptionLabel.Reps -> label.count.toString()
    is OptionLabel.Load -> kgText(label.kg)
    is OptionLabel.Exercise -> exerciseName(label.exercise)
    OptionLabel.NotASet -> stringResource(R.string.strength_option_none)
    OptionLabel.Unmeasured -> stringResource(R.string.strength_option_unmeasured)
    is OptionLabel.Other -> stringResource(R.string.strength_option_other)
    OptionLabel.Choose -> stringResource(R.string.strength_option_choose)
}

@Composable
private fun optionNote(
    option: AnswerOption,
    previousSetNumber: Int?,
): String? = when {
    option.mark == OptionMark.COUNTED -> stringResource(R.string.strength_option_counted)
    option.mark == OptionMark.SEEN -> stringResource(R.string.strength_option_seen)
    option.mark == OptionMark.CURRENT -> stringResource(R.string.strength_option_current)
    option.mark == OptionMark.ALTERNATIVE -> stringResource(R.string.strength_option_alternative)
    // sin número no se dice de qué serie: no se propone (`AnswerOptions`), y si llegara, sin nota
    option.mark == OptionMark.PREVIOUS ->
        previousSetNumber?.let { stringResource(R.string.strength_option_previous, it) }
    option.label == OptionLabel.NotASet -> stringResource(R.string.strength_option_none_note)
    option.label == OptionLabel.Unmeasured -> stringResource(R.string.strength_option_unmeasured_note)
    option.label == OptionLabel.Choose -> stringResource(R.string.strength_option_choose_note)
    option.label == OptionLabel.Other(withUnmeasured = true) ->
        stringResource(R.string.strength_option_other_unmeasured)
    else -> null
}

/** Las cifras de las reps, más grandes que las palabras, como en la maqueta. */
private fun optionMaxSp(label: OptionLabel): Int = when (label) {
    is OptionLabel.Reps -> REPS_OPTION_SP
    is OptionLabel.Load -> LOAD_OPTION_SP
    else -> WORD_OPTION_SP
}

@Composable
private fun kindLabel(kind: DoubtKind): String = stringResource(
    when (kind) {
        DoubtKind.EXERCISE -> R.string.strength_correct_exercise
        DoubtKind.REPS -> R.string.strength_correct_reps
        DoubtKind.LOAD -> R.string.strength_correct_load
    },
)

@Composable
private fun labelStyle() = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp, lineHeight = 1.25.em)

@Composable
private fun questionStyle() = MaterialTheme.typography.displayLarge.copy(
    fontSize = 76.sp,
    lineHeight = 1.1.em,
    fontWeight = FontWeight.Bold,
)

/** Las cifras grandes de la sesión en vivo: el recuento, el descanso, el selector de reps. */
@Composable
internal fun heroStyle() = MaterialTheme.typography.displayLarge.copy(
    fontWeight = FontWeight.Bold,
    fontFeatureSettings = "tnum",
    textAlign = TextAlign.Center,
    lineHeight = 1.05.em,
    color = MaterialTheme.colorScheme.onBackground,
)

@Composable
internal fun buttonStyle() = MaterialTheme.typography.titleMedium.copy(fontSize = 22.sp)

@Composable
internal fun secondary(): Color = MaterialTheme.colorScheme.onBackground.copy(alpha = SECONDARY_ALPHA)

/** La altura de la línea de la respuesta de un botón, en veces su letra. */
private const val LABEL_LINE_EM = 1.1f

/**
 * La de su caja, en veces la letra más grande de la rejilla: con algo de holgura sobre la línea, para que la cifra no
 * tenga que encogerse para caber.
 */
private const val LABEL_BOX_EM = 1.35f

/** La nota de un botón que no la tiene, cuando otro de la rejilla sí: un espacio que ocupa su línea. */
private const val NO_NOTE = " "

private const val GAP_DP = 22
private const val LOAD_GAP_DP = 16
private const val CHOICE_HEIGHT_DP = 200
private const val CHOICE_CORNER_DP = 28
private const val KIND_HEIGHT_DP = 140
private const val LOAD_CHIP_HEIGHT_DP = 104
private const val BUTTON_HEIGHT_DP = 80
private const val STEP_DP = 140
private const val LOADS_PER_ROW = 3

/** Como en la maqueta: las reps a 120, las cargas a 84 y las palabras a 64; se encogen si no caben. */
private const val REPS_OPTION_SP = 120
private const val LOAD_OPTION_SP = 84
private const val WORD_OPTION_SP = 64
private const val KIND_SP = 56
private const val LOAD_CHIP_SP = 44

internal const val SECONDARY_ALPHA = 0.8f
private const val OUTLINE_ALPHA = 0.45f
private const val DISABLED_ALPHA = 0.35f
private const val CHOICE_FILL_ALPHA = 0.06f
