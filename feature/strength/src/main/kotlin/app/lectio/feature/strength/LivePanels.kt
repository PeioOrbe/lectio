package app.lectio.feature.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.ExerciseAnswer
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord
import app.lectio.domain.strength.LiveDoubt
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveSet
import app.lectio.domain.strength.LiveView
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.StrengthTotals
import java.util.TreeSet
import kotlin.math.roundToLong

/*
 * La sesión en vivo como la pintan «Grabando» y «Sesión terminada» (fase 12, contrato de la capa D, §6; G760; maquetas
 * «En serie, B», «Entre series, A» y «La duda»), **ya decidida**: las pantallas solo ponen las palabras. Sale de lo que
 * el dominio dice que se enseña (`LiveView`) con funciones puras, que se prueban sin Compose.
 *
 * Tres reglas mandan sobre todo lo de aquí (CLAUDE.md regla 2, docs/00 P1):
 *  - **Ningún número sin su origen.** Una carga leída dice que se leyó en los discos; una dudosa, que está por
 *    confirmar —nunca «leído en los discos»—; una contestada, quién la dio; la de las dominadas, el peso corporal.
 *  - **Lo dudoso que nadie contestó es «sin confirmar»**, y de unas reps sin confirmar no se dice cuántas fueron
 *    completas: saldría de las mismas reps de las que se duda.
 *  - **Lo que no se midió no se dice**: «N completas» solo con `StrengthTotals.fullRangeCount`, que es null en cuanto
 *    una marca está sin medir.
 *
 * El recuento de una serie abierta es **en curso**, como el WPM del lector, y no un resultado (G726): se enseña solo.
 */

/** El ejercicio de una serie como se dice: cuál —null sin reconocer— y si está «sin confirmar». */
data class ExerciseView(
    val exercise: StrengthExercise?,
    val unconfirmed: Boolean,
)

/** La carga de una serie como se dice, siempre con su origen al lado. */
sealed interface LoadView {
    /** Leída en los discos antes de empezar la serie (`DETECTED`). */
    data class Read(val kg: Double) : LoadView

    /** Se preguntó y el usuario la dio por buena (`CONFIRMED`). */
    data class Confirmed(val kg: Double) : LoadView

    /** La dijo el usuario (`CORRECTED`). */
    data class Corrected(val kg: Double) : LoadView

    /**
     * La de una serie abierta que no se leyó con seguridad: «carga por confirmar», nunca «leído en los discos».
     * [seenKg] es lo que vio el PC, si vio algo que proponer.
     */
    data class ToConfirm(val seenKg: Double?) : LoadView

    /** La de una serie cerrada sin carga (`UNMEASURED`): dudosa todavía sin contestar, o «no lo sé». */
    data object Unmeasured : LoadView

    /** Dominadas: el peso corporal vigente al empezar; null, «peso corporal sin introducir». */
    data class BodyWeight(val kg: Double?) : LoadView
}

/** Una serie cerrada, como se enseña arriba en el descanso. */
data class SetView(
    /** 1 la primera. */
    val number: Int,
    val exercise: ExerciseView,
    val reps: Int,
    val repsUnconfirmed: Boolean,
    /** Cuántas fueron completas; null si no se midió, o si las reps están sin confirmar: entonces no se dice nada. */
    val fullRange: Int?,
    val load: LoadView,
)

/** Lo que pinta «Grabando» de la sesión en vivo, por fase (`LivePhase`). */
sealed interface LivePanel {
    /**
     * Sin recuento en vivo. [pcConnected]: hay enlace con el PC y no ha mandado ningún análisis —guarda la grabación y
     * todavía no cuenta—; si no, sin PC.
     */
    data class NoCount(val pcConnected: Boolean) : LivePanel

    /** El PC analiza y todavía no hay ninguna serie. */
    data object Waiting : LivePanel

    /** Una serie abierta (maqueta «En serie, B»): el recuento en curso, y el ejercicio y la carga provisionales. */
    data class InSet(
        val number: Int,
        val exercise: ExerciseView,
        val reps: Int,
        val load: LoadView,
    ) : LivePanel

    /**
     * Un descanso (maqueta «Entre series, A»): la serie cerrada arriba y el descanso corriendo, o una pregunta sobre
     * ella —la duda que toca, o «Corregir esta serie»— con el descanso en la cabecera (maqueta «La duda»).
     *
     * @property restMicros lo que lleva el descanso, con el reloj monótono de la grabación; null antes del primer
     *   fotograma, que no puede pasar con una serie cerrada.
     * @property pauseMillis la pausa congelada de la sesión: «la serie se cerró tras N s sin repeticiones».
     */
    data class Rest(
        val set: SetView,
        val restMicros: Long?,
        val pauseMillis: Int,
        val question: Question?,
    ) : LivePanel
}

/** Una pregunta sobre una serie, con las mismas opciones en el descanso, al terminar y al corregir. */
sealed interface Question {
    /** El número de la serie por la que se pregunta; null si no se encuentra, que no debería pasar. */
    val number: Int?

    /**
     * A qué van sus respuestas (`QuestionIntent.Answer.target`, L6-1): la duda, o lo que se corrige de la serie; null
     * mientras «Corregir esta serie» no sabe todavía qué se corrige, que no tiene respuesta que dar.
     */
    val target: AnswerTarget?

    /**
     * Una duda del detector.
     *
     * @property exercise el de la serie, para el rótulo; null si es lo que se pregunta.
     * @property seen lo que detectó el PC en lo que se pregunta.
     * @property loadReasons por qué es dudosa la carga, una frase cada una; vacía en las que no son de la carga.
     * @property picker «Otra», abierto.
     * @property ordinal su puesto entre las preguntadas en los descansos, para «pregunta k de N en esta sesión»; null
     *   en las del final.
     * @property maxRestDoubts el tope congelado de dudas en los descansos: la N de «pregunta k de N» y de «más de N
     *   dudas», que es lo que hace la sesión «poco fiable».
     */
    data class Doubt(
        val doubtId: String,
        override val number: Int?,
        val exercise: ExerciseView?,
        val kind: DoubtKind,
        val seen: Seen,
        val loadReasons: Set<LoadDoubt>,
        val options: List<AnswerOption>,
        val picker: Picker?,
        val ordinal: Int?,
        val maxRestDoubts: Int,
        val unreliable: Boolean,
    ) : Question {
        override val target: AnswerTarget
            get() = AnswerTarget.Doubt(doubtId)
    }

    /**
     * «Corregir esta serie»: primero qué ([kind] null, entre [kinds]) y después el valor, con los mismos selectores.
     */
    data class Correction(
        val setId: String,
        override val number: Int,
        val exercise: ExerciseView,
        val kinds: List<DoubtKind>,
        val kind: DoubtKind?,
        val options: List<AnswerOption>,
        val picker: Picker?,
    ) : Question {
        override val target: AnswerTarget?
            get() = kind?.let { AnswerTarget.Correction(setId, it) }
    }
}

/** Lo que detectó el PC en lo que se pregunta. */
sealed interface Seen {
    data class Reps(val count: Int) : Seen

    data class Load(val kg: Double) : Seen

    data class Exercise(val exercise: StrengthExercise) : Seen

    /** Nada que proponer: una carga sin lectura o ilegible, o un ejercicio sin ganador. */
    data object Nothing : Seen
}

/**
 * Un botón de respuesta.
 *
 * @property answer la respuesta en su forma canónica (`StrengthDoubtValues`); null en «Otra», que abre el selector.
 * @property mark lo que dice debajo de la respuesta que viene del PC, o de la que tiene ahora la serie al corregirla.
 */
data class AnswerOption(
    val answer: String?,
    val label: OptionLabel,
    val mark: OptionMark? = null,
)

sealed interface OptionLabel {
    data class Reps(val count: Int) : OptionLabel

    data class Load(val kg: Double) : OptionLabel

    data class Exercise(val exercise: StrengthExercise) : OptionLabel

    /** «Ninguno: no era una serie». */
    data object NotASet : OptionLabel

    /** «Sin medir: no lo sé». */
    data object Unmeasured : OptionLabel

    /** «Otra»; [withUnmeasured], con «sin medir» dentro del selector. */
    data class Other(val withUnmeasured: Boolean) : OptionLabel

    /** «Elegir entre las posibles»: el selector de la carga, cuando el PC no vio ninguna que proponer. */
    data object Choose : OptionLabel
}

enum class OptionMark {
    /** «lo que contó el PC». */
    COUNTED,

    /** «lo que vio el PC». */
    SEEN,

    /** «lo de ahora», al corregir. */
    CURRENT,
}

/** Un selector abierto: el de «Otra», o el valor de «Corregir esta serie». */
sealed interface Picker {
    /** Las reps, de 0 a [MAX_REPS], con «una menos» y «una más». */
    data class Reps(val value: Int) : Picker

    /** Las cargas que permite el inventario congelado (`LoadChoices`) y «sin medir»; [marked], la que se señala. */
    data class Loads(
        val loads: List<Double>,
        val marked: Double?,
    ) : Picker
}

/** Lo que el usuario abrió encima de una pregunta o del descanso: lo guarda el ViewModel de la pantalla. */
internal sealed interface Overlay {
    /** «Otra» de la duda [doubtId]; [reps], lo que marca el selector de reps. */
    data class Other(
        val doubtId: String,
        val reps: Int,
    ) : Overlay

    /** «Corregir esta serie» de [setId]: [kind] null mientras se elige qué; [reps], lo que marca su selector. */
    data class Correction(
        val setId: String,
        val kind: DoubtKind?,
        val reps: Int,
    ) : Overlay
}

/** Las reps más altas que se pueden contestar con el selector 🟦 (encargo de la capa D: «reps 0–99»). */
internal const val MAX_REPS = 99

internal object LivePanels {
    /** Lo que pinta «Grabando» de [view]; null al terminar, cuando la pantalla se va a «Sesión terminada». */
    fun panel(
        view: LiveView,
        elapsedMicros: Long?,
        overlay: Overlay?,
    ): LivePanel? = when (val phase = view.phase) {
        LivePhase.NoDetection -> LivePanel.NoCount(pcConnected = !view.linkDown)
        LivePhase.Waiting -> LivePanel.Waiting
        is LivePhase.InSet -> LivePanel.InSet(
            number = phase.orderIndex + 1,
            exercise = exerciseOf(phase.provisional),
            reps = phase.reps.size,
            load = LiveLoads.provisional(phase.provisional, view.bodyWeight),
        )
        is LivePhase.Rest -> LivePanel.Rest(
            set = setView(phase.set, view.bodyWeight),
            restMicros = elapsedMicros?.let { (it - phase.restStartMicros).coerceAtLeast(0) },
            pauseMillis = view.config.setClosingPauseMillis,
            question = restQuestion(view, phase, overlay),
        )
        is LivePhase.Ended -> null
    }

    /**
     * Lo abierto que todavía tiene a qué pegarse en [view]: «Otra» mientras su duda sea la que se pregunta, y «Corregir
     * esta serie» mientras corra el descanso de su serie sin ninguna duda delante. Lo demás se cierra: la duda se
     * contestó, o empezó la serie siguiente.
     */
    fun keep(
        overlay: Overlay?,
        view: LiveView,
    ): Overlay? {
        val rest = view.phase as? LivePhase.Rest
        return when (overlay) {
            is Overlay.Other -> overlay.takeIf { rest?.doubt?.doubt?.id == it.doubtId }
            is Overlay.Correction -> overlay.takeIf { rest?.doubt == null && rest?.set?.set?.id == it.setId }
            null -> null
        }
    }

    /**
     * La duda [live] como se pregunta, de la serie [set] —null si no se encuentra—, con «Otra» abierto si [other] es
     * suyo. La misma en el descanso y al terminar.
     */
    fun doubt(
        live: LiveDoubt,
        set: StrengthSetRecord?,
        config: StrengthConfigSnapshot,
        unreliable: Boolean,
        other: Overlay.Other?,
    ): Question.Doubt {
        val doubt = live.doubt
        val seen = seenOf(doubt)
        return Question.Doubt(
            doubtId = doubt.id,
            number = set?.let { it.orderIndex + 1 },
            exercise = set?.takeIf { doubt.kind != DoubtKind.EXERCISE }?.let(::exerciseOf),
            kind = doubt.kind,
            seen = seen,
            loadReasons = live.loadReasons,
            options = AnswerOptions.forDoubt(doubt.kind, seen, config),
            picker = other?.takeIf { it.doubtId == doubt.id }?.let {
                AnswerOptions.picker(doubt.kind, it.reps, config, (seen as? Seen.Load)?.kg)
            },
            ordinal = live.restOrdinal,
            maxRestDoubts = config.maxRestDoubts,
            unreliable = unreliable,
        )
    }

    /** Lo que se puede corregir de [set]: el ejercicio, las reps y la carga, que en dominadas es el peso corporal. */
    fun correctable(set: StrengthSetRecord): List<DoubtKind> = listOfNotNull(
        DoubtKind.EXERCISE,
        DoubtKind.REPS,
        DoubtKind.LOAD.takeIf { set.loadOrigin != LoadOrigin.BODY_WEIGHT },
    )

    /** «Otra» de [question], con el selector de reps en lo que contó el PC (o en 0 si no contó nada). */
    fun other(question: Question.Doubt): Overlay.Other =
        Overlay.Other(question.doubtId, reps = (question.seen as? Seen.Reps)?.count ?: 0)

    fun setView(
        live: LiveSet,
        bodyWeight: BodyWeightRecord?,
    ): SetView {
        val set = live.set
        val repsUnconfirmed = set.repCountOrigin == FieldOrigin.UNCONFIRMED
        return SetView(
            number = set.orderIndex + 1,
            exercise = exerciseOf(set),
            reps = set.repCount,
            repsUnconfirmed = repsUnconfirmed,
            fullRange = if (repsUnconfirmed) null else StrengthTotals.fullRangeCount(set, live.reps),
            load = LiveLoads.closed(set, bodyWeight),
        )
    }

    fun exerciseOf(set: StrengthSetRecord): ExerciseView =
        ExerciseView(set.exercise, unconfirmed = set.exerciseOrigin == FieldOrigin.UNCONFIRMED)

    /** Lo que detectó el PC en lo que pregunta [doubt]; [Seen.Nothing] si no propone nada o no se entiende. */
    fun seenOf(doubt: StrengthDoubtRecord): Seen {
        val detected = doubt.detected ?: return Seen.Nothing
        val seen = when (doubt.kind) {
            DoubtKind.REPS -> StrengthDoubtValues.decodeReps(detected)?.let(Seen::Reps)
            DoubtKind.LOAD -> StrengthDoubtValues.decodeLoad(detected)?.let(Seen::Load)
            DoubtKind.EXERCISE ->
                (StrengthDoubtValues.decodeExercise(detected) as? ExerciseAnswer.Is)?.let { Seen.Exercise(it.exercise) }
        }
        return seen ?: Seen.Nothing
    }

    /** La pregunta del descanso: la duda que toca o, sin ninguna, «Corregir esta serie» si está abierto. */
    private fun restQuestion(
        view: LiveView,
        phase: LivePhase.Rest,
        overlay: Overlay?,
    ): Question? {
        val set = phase.set.set
        val doubt = phase.doubt
        return when {
            doubt != null -> doubt(doubt, set, view.config, view.unreliable, overlay as? Overlay.Other)
            overlay is Overlay.Correction && overlay.setId == set.id -> correction(set, overlay, view.config)
            else -> null
        }
    }

    /**
     * «Corregir esta serie» de [set], con lo que está abierto ([open]): la misma pregunta en el descanso y en el
     * registro de la sesión (capa E), con las cargas del inventario **congelado** de su sesión ([config]).
     */
    fun correction(
        set: StrengthSetRecord,
        open: Overlay.Correction,
        config: StrengthConfigSnapshot,
    ): Question.Correction {
        val kinds = correctable(set)
        val kind = open.kind?.takeIf { it in kinds }
        val current = set.exercise?.takeIf { set.exerciseOrigin != FieldOrigin.UNCONFIRMED }
        val exercises = AnswerOptions.exercises(current, OptionMark.CURRENT)
        return Question.Correction(
            setId = set.id,
            number = set.orderIndex + 1,
            exercise = exerciseOf(set),
            kinds = kinds,
            kind = kind,
            options = if (kind == DoubtKind.EXERCISE) exercises else emptyList(),
            picker = kind?.let { AnswerOptions.picker(it, open.reps, config, set.loadKg) },
        )
    }
}

/** La carga de una serie como se dice: siempre con su origen, y sin carga, «por confirmar» o «sin medir». */
internal object LiveLoads {
    /**
     * La de una serie abierta (`SetJudge` sin escribir nada): una que no se dio por leída es «por confirmar», con lo
     * que vio el PC si vio algo.
     */
    fun provisional(
        set: StrengthSetRecord,
        bodyWeight: BodyWeightRecord?,
    ): LoadView = when (set.loadOrigin) {
        LoadOrigin.BODY_WEIGHT -> LoadView.BodyWeight(bodyWeight?.kg)
        LoadOrigin.DETECTED -> set.loadKg?.let(LoadView::Read) ?: LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.CONFIRMED -> set.loadKg?.let(LoadView::Confirmed) ?: LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.CORRECTED -> set.loadKg?.let(LoadView::Corrected) ?: LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.UNMEASURED -> LoadView.ToConfirm(set.detectedLoadKg)
    }

    /** La de una serie cerrada, tal como está escrita. Sin carga es «sin medir», y no un número. */
    fun closed(
        set: StrengthSetRecord,
        bodyWeight: BodyWeightRecord?,
    ): LoadView = when (set.loadOrigin) {
        LoadOrigin.BODY_WEIGHT -> LoadView.BodyWeight(bodyWeight?.kg)
        LoadOrigin.DETECTED -> set.loadKg?.let(LoadView::Read) ?: LoadView.Unmeasured
        LoadOrigin.CONFIRMED -> set.loadKg?.let(LoadView::Confirmed) ?: LoadView.Unmeasured
        LoadOrigin.CORRECTED -> set.loadKg?.let(LoadView::Corrected) ?: LoadView.Unmeasured
        LoadOrigin.UNMEASURED -> LoadView.Unmeasured
    }
}

/** Las respuestas de cada duda, como en la maqueta «La duda». */
internal object AnswerOptions {
    fun forDoubt(
        kind: DoubtKind,
        seen: Seen,
        config: StrengthConfigSnapshot,
    ): List<AnswerOption> = when (kind) {
        DoubtKind.REPS -> reps((seen as? Seen.Reps)?.count)
        DoubtKind.LOAD -> loads((seen as? Seen.Load)?.kg, config)
        DoubtKind.EXERCISE -> exercises((seen as? Seen.Exercise)?.exercise, OptionMark.SEEN)
    }

    /** El selector de [kind]: las reps en [reps], o las cargas posibles con [marked] señalada. Sin él, el ejercicio. */
    fun picker(
        kind: DoubtKind,
        reps: Int,
        config: StrengthConfigSnapshot,
        marked: Double?,
    ): Picker? = when (kind) {
        DoubtKind.REPS -> Picker.Reps(reps.coerceIn(0, MAX_REPS))
        DoubtKind.LOAD -> Picker.Loads(LoadChoices.achievable(config), marked)
        DoubtKind.EXERCISE -> null
    }

    /** Los tres ejercicios, con [marked] señalado, y «Ninguno: no era una serie». */
    fun exercises(
        marked: StrengthExercise?,
        mark: OptionMark,
    ): List<AnswerOption> = StrengthExercise.entries.map { exercise ->
        AnswerOption(
            answer = StrengthDoubtValues.encodeExercise(exercise),
            label = OptionLabel.Exercise(exercise),
            mark = mark.takeIf { exercise == marked },
        )
    } + AnswerOption(answer = StrengthDoubtValues.NONE, label = OptionLabel.NotASet)

    /** Una menos, lo que contó el PC y una más, y «Otra». */
    private fun reps(counted: Int?): List<AnswerOption> {
        val around = counted?.let { count ->
            listOfNotNull(
                (count - 1).takeIf { it >= 0 }?.let(::repsOption),
                repsOption(count).copy(mark = OptionMark.COUNTED),
                (count + 1).takeIf { it <= MAX_REPS }?.let(::repsOption),
            )
        }
        return around.orEmpty() + AnswerOption(answer = null, label = OptionLabel.Other(withUnmeasured = false))
    }

    /**
     * Lo que vio el PC, la carga posible justo por debajo y justo por encima con los discos congelados —con los del
     * usuario, 10 kg menos y 10 kg más—, y «Otra», con «sin medir» dentro. Sin nada que proponer, elegirla o «sin
     * medir».
     */
    private fun loads(
        seen: Double?,
        config: StrengthConfigSnapshot,
    ): List<AnswerOption> {
        if (seen == null) {
            return listOf(
                AnswerOption(answer = null, label = OptionLabel.Choose),
                AnswerOption(answer = StrengthDoubtValues.UNMEASURED, label = OptionLabel.Unmeasured),
            )
        }
        val (below, above) = LoadChoices.around(seen, LoadChoices.achievable(config))
        return listOfNotNull(
            loadOption(seen).copy(mark = OptionMark.SEEN),
            below?.let(::loadOption),
            above?.let(::loadOption),
            AnswerOption(answer = null, label = OptionLabel.Other(withUnmeasured = true)),
        )
    }

    private fun repsOption(count: Int): AnswerOption =
        AnswerOption(answer = StrengthDoubtValues.encodeReps(count), label = OptionLabel.Reps(count))

    private fun loadOption(kg: Double): AnswerOption =
        AnswerOption(answer = StrengthDoubtValues.encodeLoad(kg), label = OptionLabel.Load(kg))
}

/**
 * Las cargas que se pueden poner en la barra con el inventario **congelado** de la sesión: la barra más dos veces lo
 * de un lado, con cada peso como mucho `count / 2` veces por lado, porque la carga es simétrica (la regla de
 * `LoadRules`). Con los discos del usuario —dos de 5, 10, 15 y 20 kg y la barra de 20—, de 20 a 120 kg de 10 en 10.
 *
 * Se cuenta en gramos para que sumar discos de 1,25 kg no deje restos de coma flotante.
 */
internal object LoadChoices {
    fun achievable(config: StrengthConfigSnapshot): List<Double> = achievable(config.barWeightKg, config.discs)

    fun achievable(
        barKg: Double,
        discs: List<DiscSpec>,
    ): List<Double> {
        var sides: Set<Long> = setOf(0L)
        discs.groupBy { grams(it.weightKg) }.forEach { (weight, specs) ->
            val perSide = specs.sumOf { it.count / 2 }
            sides = sides.flatMapTo(TreeSet()) { side -> (0..perSide).map { side + it * weight } }
        }
        val bar = grams(barKg)
        return sides.sorted().map { (bar + 2 * it).toDouble() / GRAMS_PER_KG }
    }

    /** La de [loads] justo por debajo de [kg] y la de justo por encima; null la que no haya. */
    fun around(
        kg: Double,
        loads: List<Double>,
    ): Pair<Double?, Double?> {
        val target = grams(kg)
        return loads.lastOrNull { grams(it) < target } to loads.firstOrNull { grams(it) > target }
    }

    private fun grams(kg: Double): Long = (kg * GRAMS_PER_KG).roundToLong()

    private const val GRAMS_PER_KG = 1_000.0
}
