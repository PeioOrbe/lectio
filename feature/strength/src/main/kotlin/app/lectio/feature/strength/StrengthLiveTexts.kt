package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthExercise
import app.lectio.engine.strength.LoadDoubt

/*
 * Las palabras de lo que se cuenta en vivo (fase 12, contrato de la capa D, §6; G760), en un solo sitio para que
 * «Grabando» y «Sesión terminada» digan lo mismo de lo mismo: el nombre de cada ejercicio, de dónde sale cada carga, lo
 * que vio el PC y por qué duda. Lo que se dice lo decide `LivePanels`; aquí solo se pone en palabras.
 */

/** «Banca», «Sentadilla», «Dominadas». */
@Composable
internal fun exerciseName(exercise: StrengthExercise): String = stringResource(
    when (exercise) {
        StrengthExercise.BENCH_PRESS -> R.string.strength_exercise_bench_press
        StrengthExercise.SQUAT -> R.string.strength_exercise_squat
        StrengthExercise.PULL_UP -> R.string.strength_exercise_pull_up
    },
)

/**
 * El ejercicio de una serie cerrada con lo que se sabe de él: «Sentadilla», «Sentadilla, sin confirmar» o «ejercicio
 * sin reconocer». Uno dudoso no se dice como si fuera seguro.
 */
@Composable
internal fun exerciseLabel(view: ExerciseView): String {
    val exercise = view.exercise ?: return stringResource(R.string.strength_exercise_unknown)
    val name = exerciseName(exercise)
    return if (view.unconfirmed) stringResource(R.string.strength_exercise_unconfirmed, name) else name
}

/** «Serie 3 · Sentadilla», o «Serie 7» si lo que se pregunta es el ejercicio; null sin número de serie. */
@Composable
internal fun setLabel(
    number: Int?,
    exercise: ExerciseView?,
): String? = when {
    number == null -> exercise?.let { exerciseLabel(it) }
    exercise == null -> stringResource(R.string.strength_set_number, number)
    else -> stringResource(R.string.strength_set_label, number, exerciseLabel(exercise))
}

/** La línea de debajo de una carga: de dónde sale. Null en las que ya lo dicen en su propia línea. */
@Composable
internal fun loadOrigin(load: LoadView): String? = when (load) {
    is LoadView.Read -> stringResource(R.string.strength_load_read)
    is LoadView.Confirmed -> stringResource(R.string.strength_load_confirmed)
    is LoadView.Corrected -> stringResource(R.string.strength_load_corrected)
    is LoadView.ToConfirm -> stringResource(R.string.strength_load_to_confirm)
    LoadView.Unmeasured, is LoadView.BodyWeight -> null
}

/**
 * La carga como cifra grande, si la tiene: la leída, la contestada o lo que vio el PC de una por confirmar. Las demás
 * se dicen en una sola línea ([loadLine]).
 */
internal fun loadKg(load: LoadView): Double? = when (load) {
    is LoadView.Read -> load.kg
    is LoadView.Confirmed -> load.kg
    is LoadView.Corrected -> load.kg
    is LoadView.ToConfirm -> load.seenKg
    LoadView.Unmeasured, is LoadView.BodyWeight -> null
}

/** La carga sin cifra grande, en una línea: «carga sin medir», «con tu peso, 72,5 kg», «carga por confirmar»… */
@Composable
internal fun loadLine(load: LoadView): String = when (load) {
    is LoadView.BodyWeight ->
        load.kg?.let { stringResource(R.string.strength_load_body_weight, kgText(it)) }
            ?: stringResource(R.string.strength_load_body_weight_unknown)
    LoadView.Unmeasured -> stringResource(R.string.strength_load_unmeasured)
    else -> loadOrigin(load).orEmpty()
}

/** «¿Cuántas repeticiones?», «¿Con qué carga?», «¿Qué ejercicio era?». */
@Composable
internal fun questionTitle(kind: DoubtKind): String = stringResource(
    when (kind) {
        DoubtKind.REPS -> R.string.strength_question_reps
        DoubtKind.LOAD -> R.string.strength_question_load
        DoubtKind.EXERCISE -> R.string.strength_question_exercise
    },
)

/**
 * Lo que vio el PC y por qué duda, como en la maqueta «La duda»: las reps que contó, la carga que vio con una frase por
 * cada razón de la duda (`LoadDoubt`), o el ejercicio que creyó ver.
 */
@Composable
internal fun seenText(question: Question.Doubt): String {
    val seen = when (val what = question.seen) {
        is Seen.Reps -> stringResource(R.string.strength_seen_reps, what.count)
        is Seen.Load -> stringResource(R.string.strength_seen_load, kgText(what.kg))
        is Seen.Exercise ->
            stringResource(R.string.strength_seen_exercise, exerciseName(what.exercise).lowercase(screenLocale()))
        Seen.Nothing -> when (question.kind) {
            DoubtKind.EXERCISE -> stringResource(R.string.strength_seen_exercise_nothing)
            DoubtKind.LOAD -> stringResource(R.string.strength_seen_load_nothing)
            DoubtKind.REPS -> ""
        }
    }
    val reasons = question.loadReasons.sortedBy { it.ordinal }.map { loadReason(it) }
    return (listOf(seen) + reasons).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Por qué es dudosa una carga, en una frase. */
@Composable
internal fun loadReason(reason: LoadDoubt): String = stringResource(
    when (reason) {
        LoadDoubt.NO_READING -> R.string.strength_load_doubt_no_reading
        LoadDoubt.SIDE_UNREADABLE -> R.string.strength_load_doubt_side_unreadable
        LoadDoubt.ASYMMETRIC -> R.string.strength_load_doubt_asymmetric
        LoadDoubt.NOT_IN_INVENTORY -> R.string.strength_load_doubt_not_in_inventory
        LoadDoubt.OUTER_HEAVIER -> R.string.strength_load_doubt_outer_heavier
        LoadDoubt.TOO_MANY_DISCS -> R.string.strength_load_doubt_too_many_discs
        LoadDoubt.CARD_NOT_VISIBLE -> R.string.strength_load_doubt_card_not_visible
        LoadDoubt.LOW_CONFIDENCE -> R.string.strength_load_doubt_low_confidence
    },
)

/** La primera letra en mayúscula, para una frase que empieza con lo que en medio va en minúscula. */
@Composable
internal fun String.capitalized(): String {
    val locale = screenLocale()
    return replaceFirstChar { it.titlecase(locale) }
}
