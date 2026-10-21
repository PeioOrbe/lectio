package app.lectio.feature.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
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
import app.lectio.engine.strength.LoadHints
import app.lectio.engine.strength.LoadRuns
import app.lectio.engine.strength.StrengthTotals
import java.util.TreeSet
import kotlin.math.roundToLong

/*
 * La sesión en vivo como la pintan «Grabando» y «Sesión terminada» (fase 12, contrato de la capa D, §6; G817; maquetas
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
 * El recuento de una serie abierta es **en curso**, como el WPM del lector, y no un resultado (G783): se enseña solo.
 *
 * Desde la capa C2a, una carga puede venir **arrastrada** (`LoadOrigin.CARRIED`): el PC dijo que eran los mismos discos
 * que en la serie de barra anterior, y la serie lleva la carga de aquella. Lo dice siempre —«los mismos discos que en
 * la serie 2»—, y sin carga dice por qué: por confirmar si la serie de la que viene tiene su pregunta pendiente, sin
 * medir si quedó sin medir. Eso lo decide la duda de esa serie, no la pantalla en la que se mira.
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

    /**
     * Los mismos discos que la serie de barra anterior, según el PC (`CARRIED`), con la carga de esa serie: [kg].
     * [fromSetNumber] es el número de esa serie; null si no está entre las series que se tienen a mano, y entonces se
     * dice «los mismos discos que antes».
     */
    data class Carried(
        val kg: Double,
        val fromSetNumber: Int?,
    ) : LoadView

    /**
     * Arrastrada y sin carga, porque la serie de la que viene (la raíz del tramo, `LoadRuns.rootOf`) no la tiene:
     * [final] false si la raíz tiene una duda de la carga pendiente —«carga por confirmar»—, y true si no —«carga sin
     * medir», porque quedó sin medir—. Lo decide la duda de la raíz, no la pantalla.
     */
    data class CarriedWithoutLoad(
        val fromSetNumber: Int?,
        val final: Boolean,
    ) : LoadView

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
     * @property loadHints lo que el PC propone además de lo que vio (`LoadHints`, capa C2a): sus otras cargas posibles
     *   y la de la serie de barra anterior. Solo en memoria: sin ellas —tras la pasada del fichero, o con la sesión
     *   leída de la base— los botones son los de antes.
     * @property alsoForSetNumbers las series arrastradas sin carga que cuelgan de la de esta duda (`LiveDoubt`): la
     *   respuesta les llega también, y la cabecera dice «Series 2 y 3».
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
        val loadHints: LoadHints? = null,
        val alsoForSetNumbers: List<Int> = emptyList(),
    ) : Question {
        override val target: AnswerTarget
            get() = AnswerTarget.Doubt(doubtId)
    }

    /**
     * «Corregir esta serie»: primero qué ([kind] null, entre [kinds]) y después el valor, con los mismos selectores.
     *
     * @property carriedNumbers con la carga elegida, los números de las series arrastradas que la siguen
     *   (`LoadRuns.followers`): la corrección les llega también, y la pregunta lo dice («También cambia la serie 2»).
     */
    data class Correction(
        val setId: String,
        override val number: Int,
        val exercise: ExerciseView,
        val kinds: List<DoubtKind>,
        val kind: DoubtKind?,
        val options: List<AnswerOption>,
        val picker: Picker?,
        val carriedNumbers: List<Int> = emptyList(),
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

    /** «como en la serie N»: la carga de la serie de barra anterior (`LoadHints.previousSetKg`). */
    PREVIOUS,

    /** «también posible»: otra carga que el PC ve posible (`LoadHints.alternativesKg`). */
    ALTERNATIVE,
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
        // La vista en vivo no trae las demás series de la sesión mientras se graba: la serie de la que viene una carga
        // arrastrada no se encuentra, y se dice «los mismos discos que antes» (ver `LiveLoads`).
        is LivePhase.InSet -> LivePanel.InSet(
            number = phase.orderIndex + 1,
            exercise = exerciseOf(phase.provisional),
            reps = phase.reps.size,
            load = LiveLoads.provisional(
                phase.provisional,
                view.bodyWeight,
                sets = emptyList(),
                pendingLoadSetIds = emptySet(),
            ),
        )
        is LivePhase.Rest -> LivePanel.Rest(
            set = setView(
                phase.set,
                view.bodyWeight,
                sets = listOf(phase.set.set),
                pendingLoadSetIds = LiveLoads.pendingLoadSetIds(listOfNotNull(phase.doubt)),
            ),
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
     * suyo. La misma en el descanso y al terminar. Las pistas del PC y las series arrastradas que cuelgan de la suya
     * vienen de la sesión en vivo (`LiveDoubt`); sin ellas, los botones de antes.
     *
     * [exerciseFallback] es el ejercicio del rótulo cuando su serie no se tiene a mano: en el descanso, la de una raíz
     * que se vuelve a preguntar (`LiveViews.rest`) no es la del descanso, que sí lleva sus mismos discos.
     */
    @Suppress("LongParameterList") // la duda, su serie, el congelado y lo abierto, cada uno con su nombre
    fun doubt(
        live: LiveDoubt,
        set: StrengthSetRecord?,
        config: StrengthConfigSnapshot,
        unreliable: Boolean,
        other: Overlay.Other?,
        exerciseFallback: ExerciseView? = null,
    ): Question.Doubt {
        val doubt = live.doubt
        val seen = seenOf(doubt)
        val hints = live.loadHints?.takeIf { doubt.kind == DoubtKind.LOAD }
        return Question.Doubt(
            doubtId = doubt.id,
            number = set?.let { it.orderIndex + 1 } ?: live.setNumber,
            exercise = if (doubt.kind == DoubtKind.EXERCISE) null else set?.let(::exerciseOf) ?: exerciseFallback,
            kind = doubt.kind,
            seen = seen,
            loadReasons = live.loadReasons,
            options = AnswerOptions.forDoubt(doubt.kind, seen, config, hints),
            picker = other?.takeIf { it.doubtId == doubt.id }?.let {
                AnswerOptions.picker(doubt.kind, it.reps, config, (seen as? Seen.Load)?.kg)
            },
            ordinal = live.restOrdinal,
            maxRestDoubts = config.maxRestDoubts,
            unreliable = unreliable,
            loadHints = hints,
            alsoForSetNumbers = live.alsoForSetNumbers.takeIf { doubt.kind == DoubtKind.LOAD }.orEmpty(),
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

    /**
     * Una serie cerrada como se enseña arriba en el descanso. [sets] y [pendingLoadSetIds] son lo que se tiene de la
     * sesión para decir de dónde viene una carga arrastrada ([LiveLoads]).
     */
    fun setView(
        live: LiveSet,
        bodyWeight: BodyWeightRecord?,
        sets: List<StrengthSetRecord>,
        pendingLoadSetIds: Set<String>,
    ): SetView {
        val set = live.set
        val repsUnconfirmed = set.repCountOrigin == FieldOrigin.UNCONFIRMED
        return SetView(
            number = set.orderIndex + 1,
            exercise = exerciseOf(set),
            reps = set.repCount,
            repsUnconfirmed = repsUnconfirmed,
            fullRange = if (repsUnconfirmed) null else StrengthTotals.fullRangeCount(set, live.reps),
            load = LiveLoads.closed(set, bodyWeight, sets, pendingLoadSetIds),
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

    /**
     * La pregunta del descanso: la duda que toca o, sin ninguna, «Corregir esta serie» si está abierto. La duda puede
     * no ser de la serie del descanso: la de la raíz de su tramo, que se vuelve a preguntar mientras la serie del
     * descanso arrastra sus discos sin carga (`LiveViews.rest`, capa C2a). Entonces su número lo trae la propia duda
     * (`LiveDoubt.setNumber`), y el rótulo dice el suyo y el de las series que cuelgan de ella: «Series 1 y 2».
     */
    private fun restQuestion(
        view: LiveView,
        phase: LivePhase.Rest,
        overlay: Overlay?,
    ): Question? {
        val set = phase.set.set
        val doubt = phase.doubt
        return when {
            doubt != null -> doubt(
                live = doubt,
                set = set.takeIf { it.id == doubt.doubt.setId },
                config = view.config,
                unreliable = view.unreliable,
                other = overlay as? Overlay.Other,
                exerciseFallback = exerciseOf(set),
            )
            overlay is Overlay.Correction && overlay.setId == set.id -> correction(set, overlay, view.config)
            else -> null
        }
    }

    /**
     * «Corregir esta serie» de [set], con lo que está abierto ([open]): la misma pregunta en el descanso, al terminar
     * («Las cargas de hoy», capa C2a) y en el registro de la sesión (capa E), con las cargas del inventario
     * **congelado** de su sesión ([config]). Con la carga elegida, dice qué series arrastradas de [sets] cambian con
     * ella.
     */
    fun correction(
        set: StrengthSetRecord,
        open: Overlay.Correction,
        config: StrengthConfigSnapshot,
        sets: List<StrengthSetRecord> = emptyList(),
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
            carriedNumbers = if (kind == DoubtKind.LOAD) {
                LoadRuns.followers(set, sets).map { it.orderIndex + 1 }
            } else {
                emptyList()
            },
        )
    }
}

/**
 * La carga de una serie como se dice: siempre con su origen, y sin carga, «por confirmar» o «sin medir».
 *
 * Una arrastrada (`CARRIED`) se dice con lo que se tiene de la sesión: [sets] para el número de la serie de la que
 * viene (`LoadRuns.previousBarSet`), y [pendingLoadSetIds] —las series con una duda de la carga pendiente— para saber
 * si su raíz (`LoadRuns.rootOf`) está por confirmar. Si la raíz no está en [sets], no se sabe si tiene la pregunta
 * pendiente, y se dice lo único que es seguro: que la carga está sin medir, sin prometer que se preguntará.
 */
internal object LiveLoads {
    /**
     * La de una serie abierta (`SetJudge` sin escribir nada): una que no se dio por leída es «por confirmar», con lo
     * que vio el PC si vio algo.
     */
    fun provisional(
        set: StrengthSetRecord,
        bodyWeight: BodyWeightRecord?,
        sets: List<StrengthSetRecord>,
        pendingLoadSetIds: Set<String>,
    ): LoadView = when (set.loadOrigin) {
        LoadOrigin.BODY_WEIGHT -> LoadView.BodyWeight(bodyWeight?.kg)
        LoadOrigin.DETECTED -> set.loadKg?.let(LoadView::Read) ?: LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.CONFIRMED -> set.loadKg?.let(LoadView::Confirmed) ?: LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.CORRECTED -> set.loadKg?.let(LoadView::Corrected) ?: LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.UNMEASURED -> LoadView.ToConfirm(set.detectedLoadKg)
        LoadOrigin.CARRIED -> carried(set, sets, pendingLoadSetIds)
    }

    /** La de una serie cerrada, tal como está escrita. Sin carga es «sin medir», y no un número. */
    fun closed(
        set: StrengthSetRecord,
        bodyWeight: BodyWeightRecord?,
        sets: List<StrengthSetRecord>,
        pendingLoadSetIds: Set<String>,
    ): LoadView = when (set.loadOrigin) {
        LoadOrigin.BODY_WEIGHT -> LoadView.BodyWeight(bodyWeight?.kg)
        LoadOrigin.DETECTED -> set.loadKg?.let(LoadView::Read) ?: LoadView.Unmeasured
        LoadOrigin.CONFIRMED -> set.loadKg?.let(LoadView::Confirmed) ?: LoadView.Unmeasured
        LoadOrigin.CORRECTED -> set.loadKg?.let(LoadView::Corrected) ?: LoadView.Unmeasured
        LoadOrigin.UNMEASURED -> LoadView.Unmeasured
        LoadOrigin.CARRIED -> carried(set, sets, pendingLoadSetIds)
    }

    /**
     * Una arrastrada: con la carga de la serie de la que viene, o sin ella, por confirmar si su raíz tiene la pregunta
     * pendiente y sin medir si no. Es igual abierta que cerrada: la carga no la leyó ella, la trae.
     */
    private fun carried(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
        pendingLoadSetIds: Set<String>,
    ): LoadView {
        val from = LoadRuns.previousBarSet(set.orderIndex, sets)?.let { it.orderIndex + 1 }
        val kg = set.loadKg
        if (kg != null) return LoadView.Carried(kg, from)
        val root = LoadRuns.rootOf(set, sets)
        return LoadView.CarriedWithoutLoad(fromSetNumber = from, final = root == null || root.id !in pendingLoadSetIds)
    }

    /** Las series con una duda de la carga pendiente entre [doubts]: las que hacen «por confirmar» a su tramo. */
    fun pendingLoadSetIds(doubts: List<LiveDoubt>): Set<String> = doubts
        .map { it.doubt }
        .filter { it.kind == DoubtKind.LOAD && it.outcome == DoubtOutcome.PENDING }
        .mapNotNullTo(HashSet()) { it.setId }
}

/** Las respuestas de cada duda, como en la maqueta «La duda». */
internal object AnswerOptions {
    /**
     * Las respuestas de una duda de [kind], con lo que vio el PC ([seen]) y, en la carga, sus pistas ([hints], capa
     * C2a). **Sin pistas, las de antes**: tras la pasada del fichero, con la sesión leída de la base o con una duda
     * escrita sin ellas.
     */
    fun forDoubt(
        kind: DoubtKind,
        seen: Seen,
        config: StrengthConfigSnapshot,
        hints: LoadHints? = null,
    ): List<AnswerOption> = when (kind) {
        DoubtKind.REPS -> reps((seen as? Seen.Reps)?.count)
        DoubtKind.LOAD -> {
            val seenKg = (seen as? Seen.Load)?.kg
            if (hints == null) loads(seenKg, config) else hintedLoads(seenKg, config, hints)
        }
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

    /**
     * La carga con las pistas del PC (contrato C2a §6.2): **hasta tres cargas** y «Otra». Lo que vio el PC primero
     * («lo que vio el PC»), y para las otras dos, en este orden de preferencia: la primera alternativa del PC distinta
     * («también posible»), la de la serie de barra anterior si se sabe y no está ya («como en la serie N»), la segunda
     * alternativa, y las vecinas con los discos congelados, la de debajo y la de encima. Las dos que entran van por kg,
     * de menor a mayor. Sin nada visto: la de la serie anterior si se sabe, «Elegir» y «Sin medir».
     */
    private fun hintedLoads(
        seen: Double?,
        config: StrengthConfigSnapshot,
        hints: LoadHints,
    ): List<AnswerOption> {
        val previous = hints.previousSetKg?.takeIf { hints.previousSetNumber != null }
        if (seen == null) {
            return listOfNotNull(
                previous?.let { loadOption(it).copy(mark = OptionMark.PREVIOUS) },
                AnswerOption(answer = null, label = OptionLabel.Choose),
                AnswerOption(answer = StrengthDoubtValues.UNMEASURED, label = OptionLabel.Unmeasured),
            )
        }
        val alternatives = hints.alternativesKg.filterNot { LoadChoices.same(it, seen) }
        val (below, above) = LoadChoices.around(seen, LoadChoices.achievable(config))
        val wanted = listOfNotNull(
            alternatives.getOrNull(0)?.let { it to OptionMark.ALTERNATIVE },
            previous?.let { it to OptionMark.PREVIOUS },
            alternatives.getOrNull(1)?.let { it to OptionMark.ALTERNATIVE },
            below?.let { it to null },
            above?.let { it to null },
        )
        val others = ArrayList<Pair<Double, OptionMark?>>()
        for (candidate in wanted) {
            if (others.size == HINTED_LOADS - 1) break
            val taken = LoadChoices.same(candidate.first, seen) ||
                others.any { LoadChoices.same(it.first, candidate.first) }
            if (!taken) others += candidate
        }
        return listOf(loadOption(seen).copy(mark = OptionMark.SEEN)) +
            others.sortedBy { it.first }.map { (kg, mark) -> loadOption(kg).copy(mark = mark) } +
            AnswerOption(answer = null, label = OptionLabel.Other(withUnmeasured = true))
    }

    private fun repsOption(count: Int): AnswerOption =
        AnswerOption(answer = StrengthDoubtValues.encodeReps(count), label = OptionLabel.Reps(count))

    private fun loadOption(kg: Double): AnswerOption =
        AnswerOption(answer = StrengthDoubtValues.encodeLoad(kg), label = OptionLabel.Load(kg))

    /** Cuántas cargas se proponen con las pistas del PC, la vista incluida: tres, como en la maqueta, y «Otra». */
    private const val HINTED_LOADS = 3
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

    /** Si [a] y [b] son la misma carga, en gramos: 60,0 y 59,9999 lo son, y no se proponen dos veces. */
    fun same(
        a: Double,
        b: Double,
    ): Boolean = grams(a) == grams(b)

    private fun grams(kg: Double): Long = (kg * GRAMS_PER_KG).roundToLong()

    private const val GRAMS_PER_KG = 1_000.0
}
