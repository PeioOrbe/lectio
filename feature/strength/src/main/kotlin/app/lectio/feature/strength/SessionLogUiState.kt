package app.lectio.feature.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.engine.strength.DiscsNote
import app.lectio.engine.strength.DoubtValue
import app.lectio.engine.strength.LoadAuditResult
import app.lectio.engine.strength.LoadRuns
import app.lectio.engine.strength.LoggedAnswer
import app.lectio.engine.strength.LoggedGroup
import app.lectio.engine.strength.LoggedLoad
import app.lectio.engine.strength.LoggedSet
import app.lectio.engine.strength.SessionLog
import app.lectio.engine.strength.Tempo
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * El registro de una sesión de fuerza (fase 12, capa E, G825; contrato de la capa E §5; maqueta «Registro»), **ya
 * decidido**: lo arma el motor (`SessionLog`) y aquí solo se traduce a lo que pinta la pantalla, con funciones puras.
 *
 * Tres reglas mandan sobre todo lo de aquí (CLAUDE.md regla 2, docs/00 P1):
 *  - **Cada serie dice de dónde sale**: leída por el PC, o confirmada o corregida —en el descanso, al terminar o en el
 *    registro, con lo que había y lo que quedó—, o sin confirmar, o con la carga sin medir.
 *  - **Lo que no entra en el panel se ve distinto**: sin confirmar, sin reconocer o «no era una serie», atenuado.
 *  - **Lo que no se midió no se dice**: el tempo, la velocidad y «N completas» salen del motor, que los da a null en
 *    cuanto no son de la serie; de una carga sin medir se dice lo que dicen los discos leídos, nunca una razón que no
 *    se guarda (G823).
 */

/** Lo que se sabe del registro. */
sealed interface LogContent {
    data object Loading : LogContent

    /** No hay ninguna sesión con ese id. */
    data object NotFound : LogContent

    /**
     * La sesión está y su registro no se puede armar con lo escrito (`SessionLogState.Unreadable`), o no se pudo leer:
     * se dice, sin la razón, que es para el registro de fallos.
     */
    data object Unreadable : LogContent

    data class Ready(val view: LogView) : LogContent
}

/**
 * El registro de una sesión, como se pinta.
 *
 * @property endedAt la hora en que se paró; null si no se sabe: sin cerrar, o cerrada al descubrir que el proceso
 *   murió, cuya hora de cierre es la del descubrimiento y no la del final de la grabación.
 * @property sets las que eran series, sin las que el usuario dijo que no lo eran.
 * @property replay lo contó el modo de prueba del PC: un guion, no una medida (G814).
 * @property doubts las dudas del detector de la sesión, con cuántas quedaron sin contestar.
 * @property videoDeleted la grabación entera ya se borró de la tableta (`videoDeletedAt`).
 * @property uploadLost su subida está `LOST`: la grabación ya no está en la tableta. En una definitiva sin clips es que
 *   el PC no tenía de dónde cortarlos y ya no se le pueden pedir (`TidyDefinitiveSessions`, G830).
 * @property otherAnswers lo que se contestó de series que ya no están (`SessionLog.otherAnswers`): no se pierde.
 * @property uncalibrated la analizó un detector todavía sin calibrar (capa C1): su registro no se hace definitivo nunca
 *   y su grabación no se borra. Sus series, en cambio, son del detector, y no se atenúan por esto.
 */
data class LogView(
    val startedAt: LocalDateTime,
    val endedAt: LocalDateTime?,
    val durationMicros: Long?,
    val endReason: StrengthEndReason?,
    val sets: Int,
    val registry: RowRegistry,
    val replay: Boolean,
    val unreliable: Boolean,
    val maxRestDoubts: Int,
    val doubts: DoubtTally,
    val videoDeleted: Boolean,
    val groups: List<GroupView>,
    val otherAnswers: List<OriginLine.Answered>,
    val uploadLost: Boolean = false,
    val uncalibrated: Boolean = false,
) {
    /** Alguna serie tiene su clip en el PC. */
    val anyClip: Boolean
        get() = groups.any { group -> group.sets.any { it.hasClip } }
}

/** Las dudas que abrió el detector: cuántas, cuántas se cerraron sin contestar y cuántas siguen por contestar. */
data class DoubtTally(
    val total: Int,
    val unanswered: Int,
    val pending: Int,
)

/**
 * Series seguidas del mismo ejercicio ([LoggedGroup]), con lo que vale para todas en la cabecera: la barra, o el peso
 * corporal de las dominadas.
 *
 * @property exercise el del grupo, «sin confirmar» si lo está en todas sus series; null sin reconocer.
 * @property onlyNotASets el grupo solo tiene series que el usuario dijo que no lo eran: no tiene ejercicio que decir.
 */
data class GroupView(
    val exercise: ExerciseView?,
    val onlyNotASets: Boolean,
    val note: GroupNote,
    val sets: List<SetLine>,
)

/** Lo que dice la cabecera de un grupo, como en la maqueta: «barra de 20 kg» o «con tu peso, 72,5 kg (…)». */
sealed interface GroupNote {
    /** Banca y sentadilla: la barra congelada de la sesión. */
    data class Bar(val kg: Double) : GroupNote

    /** Dominadas, con el peso corporal vigente de la sesión, que es su carga (G773), y el día en que se apuntó. */
    data class BodyWeight(
        val kg: Double,
        val recordedOn: LocalDate,
    ) : GroupNote

    /** Dominadas sin ningún peso corporal en plazo: su carga dice «sin introducir». */
    data object NoBodyWeight : GroupNote

    /** Sin ejercicio reconocido: no hay nada que decir de su carga en la cabecera. */
    data object None : GroupNote
}

/**
 * Una serie en el registro.
 *
 * @property tempo la bajada y la subida medias, y [velocityCmPerS], [rangeOfMotionCm], [fullRange], [topReachedCount] y
 *   [bottomReachedCount], **los del motor** (`LoggedSet`): null en cuanto no se pueden decir de esta serie.
 * @property reps sus reps, una línea cada una, para desplegarlas (la C2, segunda entrega): vacía en una serie sin reps.
 * @property dimmed no entra en el panel —sin confirmar, sin reconocer o «no era una serie»—: se pinta atenuada.
 * @property restAfterMicros el descanso que la sigue; null en la última y en las que no eran una serie.
 * @property hasClip tiene su clip en el PC, con su nombre y su SHA-256: «Ver clip».
 */
data class SetLine(
    val setId: String,
    val number: Int,
    val result: SetResult,
    val tempo: Tempo?,
    val velocityCmPerS: Double?,
    val rangeOfMotionCm: Double?,
    val fullRange: Int?,
    val topReachedCount: Int?,
    val bottomReachedCount: Int?,
    val reps: List<RepLine>,
    val origins: List<OriginLine>,
    val dimmed: Boolean,
    val restAfterMicros: Long?,
    val hasClip: Boolean,
)

/**
 * Una rep de una serie desplegada (`LoggedRep`): su número, su tempo, su velocidad y su recorrido —null, sin medir:
 * sin la escala de la sesión no hay centímetros— y sus dos marcas, null donde el plano frontal no deja medir. La
 * pantalla dice «sin medir» en cada null, y nunca lo rellena.
 */
data class RepLine(
    val number: Int,
    val tempo: Tempo?,
    val velocityCmPerS: Double?,
    val rangeOfMotionCm: Double?,
    val topReached: Boolean?,
    val bottomReached: Boolean?,
)

/** El resultado de una serie, como lo dice la maqueta. */
sealed interface SetResult {
    /** «60 kg × 5». */
    data class Load(
        val kg: Double,
        val reps: Int,
    ) : SetResult

    /** «sin medir × 7»: la carga no se sabe, y sus reps cuentan igual. */
    data class Unmeasured(val reps: Int) : SetResult

    /** «8 reps»: dominadas, con su carga —el peso corporal— en la cabecera del grupo. */
    data class Reps(val reps: Int) : SetResult

    /** «No era una serie»: no cuenta en nada. */
    data object NotASet : SetResult
}

/** De dónde sale lo que dice una serie: una línea cada cosa. */
sealed interface OriginLine {
    /** Todo lo que dice lo dio el PC por seguro, y nadie lo tocó. */
    data object ReadByPc : OriginLine

    /**
     * Una pregunta contestada: [corrected] si la respuesta no es lo que había detectado el PC, y si no, confirmada. Las
     * que nadie contestó no tienen línea propia: lo que preguntaban dice «sin confirmar» o «sin medir».
     */
    data class Answered(
        val kind: DoubtKind,
        val corrected: Boolean,
        val moment: AnswerMoment,
        val detected: DoubtValue?,
        val answer: DoubtValue?,
    ) : OriginLine

    /** El ejercicio o las reps están «sin confirmar»: la serie no entra en ninguna cifra del panel. */
    data class Unconfirmed(
        val exercise: Boolean,
        val reps: Boolean,
    ) : OriginLine

    /** El PC no reconoció el ejercicio, y nadie lo dijo: no entra en ninguna cifra del panel. */
    data object UnknownExercise : OriginLine

    /** La carga, sin medir: sus reps cuentan, y se dice lo que dicen los discos leídos ([discs]). */
    data class LoadUnmeasured(val discs: DiscsNote) : OriginLine

    /**
     * La carga arrastrada (`LoggedLoad.Carried`, capa C2a): los mismos discos que la serie [fromSetNumber], con su
     * carga si la tiene ([known]); si no, por confirmar si esa serie tiene su pregunta pendiente ([rootPending]), y sin
     * medir si no.
     */
    data class Carried(
        val fromSetNumber: Int?,
        val known: Boolean,
        val rootPending: Boolean,
    ) : OriginLine

    /** El usuario dijo que no era una serie. */
    data object NotASet : OriginLine
}

/**
 * Dónde se contestó: en el descanso, al terminar —en «Sesión terminada», las del detector— o en el registro —las que
 * abrió el usuario al corregir la serie después de grabar, que es el único sitio donde se corrige al terminar, y las
 * que abre una de esas correcciones, que sin la sesión en vivo también son suyas: la carga, al pasar unas dominadas a
 * una barra (L2-3)—. No hay un `DoubtMoment` del registro: lo que las distingue es que las abrió el usuario.
 */
enum class AnswerMoment {
    REST,
    END,
    LOG,
}

/** El ejercicio de la serie del clip, para su rótulo. */
data class SetLabel(
    val number: Int,
    val exercise: ExerciseView,
)

/** «Ver clip» de una serie: nada, pidiéndolo, enseñándolo o por qué no. Uno a la vez. */
sealed interface ClipState {
    data object Idle : ClipState

    /** Se está pidiendo al PC el clip de [setId]: ningún «Ver clip» se puede volver a tocar. */
    data class Fetching(val setId: String) : ClipState

    /** El clip de la serie [label], en [file], de la caché: se borra al cerrarlo. */
    data class Showing(
        val setId: String,
        val label: SetLabel,
        val file: File,
    ) : ClipState

    /** El de [setId] no se pudo ver, y [problem] dice por qué. */
    data class Problem(
        val setId: String,
        val problem: ClipProblem,
    ) : ClipState
}

/** Por qué no se ve un clip, uno por cada resultado de `FetchClip`, más un fallo que no se esperaba. */
enum class ClipProblem {
    NO_CLIP,
    NOT_ON_PC,
    UNAUTHORIZED,
    PC_UNREACHABLE,
    CORRUPT,
    NOT_PAIRED,
    FAILED,
}

/**
 * @property question «Corregir esta serie», abierta: la misma pregunta que en el descanso (`Question.Correction`).
 * @property answering se está guardando una respuesta, de una corrección o de una pregunta pendiente.
 * @property answerFailed la última respuesta no se pudo guardar: la pregunta sigue ahí.
 * @property pending las preguntas que quedan por contestar de las series del registro —las de la pasada del fichero,
 *   capa C, y las que abre una corrección—, que se contestan aquí con «Contestarlas ahora».
 * @property doubt la pregunta pendiente que se está contestando, con los mismos botones que en «Sesión terminada».
 * @property review «Las cargas de esta sesión» (capa C2a): la misma tarjeta que «Las cargas de hoy» de «Sesión
 *   terminada», porque una sesión grabada sin PC o con huecos recibe sus series después, cuando ya no hay «Sesión
 *   terminada»; null sin ninguna serie de barra.
 * @property audit la cuenta de esta sesión para el criterio 1 (`SessionLog.loadAudit`): cuántas cargas dio el detector
 *   por seguras, cuántas revisó el usuario y cuántas no eran; null si no dio ninguna por segura o si la contó el modo
 *   de prueba ([LoadReviews.audit]).
 * @property reviewSaving «Están bien» se está guardando; [reviewFailed], la última vez no se pudo.
 * @property expanded las series con sus reps desplegadas, por su id (la C2, segunda entrega).
 */
data class SessionLogUiState(
    val content: LogContent = LogContent.Loading,
    val clip: ClipState = ClipState.Idle,
    val question: Question.Correction? = null,
    val answering: Boolean = false,
    val answerFailed: Boolean = false,
    val pending: Int = 0,
    val doubt: Question.Doubt? = null,
    val review: LoadReview? = null,
    val audit: LoadAuditResult? = null,
    val reviewSaving: Boolean = false,
    val reviewFailed: Boolean = false,
    val expanded: Set<String> = emptySet(),
)

sealed interface LogIntent {
    data object Back : LogIntent

    /** «Ver clip» de [setId]. */
    data class ShowClip(val setId: String) : LogIntent

    /** Cerrar el clip: se borra de la tableta. */
    data object CloseClip : LogIntent

    /** «Corregir esta serie» de [setId]. */
    data class Correct(val setId: String) : LogIntent

    /**
     * Lo que se hace con la pregunta abierta —la corrección o la pendiente que se contesta—, con los mismos gestos que
     * en el descanso.
     */
    data class Ask(val intent: QuestionIntent) : LogIntent

    /** «Contestarlas ahora»: las pendientes, una a una. */
    data object AnswerPending : LogIntent

    /** «Volver al registro»: deja de preguntar, y las que queden siguen pendientes. */
    data object StopAnswering : LogIntent

    /** «Están bien» de «Las cargas de esta sesión»: confirma las de [LoadReview.confirmable]. */
    data object ConfirmLoads : LogIntent

    /** «Corregir» o «Poner la carga» de una fila de «Las cargas de esta sesión»: el selector de cargas de [setId]. */
    data class FixLoad(val setId: String) : LogIntent

    /** «Reps» de [setId]: desplegar sus reps, o plegarlas si ya lo están. */
    data class ToggleReps(val setId: String) : LogIntent
}

/**
 * Una pregunta pendiente de una serie del registro: la serie, para su rótulo y para lo que se puede contestar, y la
 * duda.
 */
data class PendingDoubt(
    val set: StrengthSetRecord,
    val doubt: StrengthDoubtRecord,
)

/** Del registro del motor a lo que pinta la pantalla. Funciones puras: se prueban sin ViewModel ni Compose. */
internal object SessionLogMapping {
    /** El registro de [log], con las horas de pared pasadas a [zone] aquí y no en la pantalla (como en Fuerza). */
    fun view(
        log: SessionLog,
        zone: ZoneId,
    ): LogView {
        val session = log.session
        val sets = log.groups.flatMap { it.sets }
        val answers = sets.flatMap { it.answers } + log.otherAnswers
        val detector = answers.filter { it.doubt.raisedBy == DoubtRaisedBy.DETECTOR }
        return LogView(
            startedAt = LocalDateTime.ofInstant(session.startedAt, zone),
            endedAt = session.endedAt
                ?.takeIf { session.endReason != StrengthEndReason.INTERRUPTED_PROCESS }
                ?.let { LocalDateTime.ofInstant(it, zone) },
            durationMicros = session.recordedDurationMicros,
            endReason = session.endReason,
            sets = sets.count { !it.notASet },
            registry = when {
                session.registryState == StrengthRegistryState.DEFINITIVE -> RowRegistry.DEFINITIVE
                session.analyzerId != null -> RowRegistry.PROVISIONAL
                else -> RowRegistry.NOT_ANALYZED
            },
            replay = session.analyzerId?.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) == true,
            unreliable = session.unreliable,
            maxRestDoubts = session.config.maxRestDoubts,
            doubts = DoubtTally(
                total = detector.size,
                unanswered = detector.count { it.doubt.outcome == DoubtOutcome.UNANSWERED },
                pending = detector.count { it.doubt.outcome == DoubtOutcome.PENDING },
            ),
            videoDeleted = session.videoDeletedAt != null,
            groups = log.groups.map { group(it, log, zone) },
            otherAnswers = log.otherAnswers.mapNotNull(::answered),
            uploadLost = session.uploadState == StrengthUploadState.LOST,
            uncalibrated = session.analyzerId?.startsWith(StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX) == true,
        )
    }

    /** Un grupo con su cabecera: la barra congelada de la sesión, o el peso corporal de sus dominadas. */
    fun group(
        group: LoggedGroup,
        log: SessionLog,
        zone: ZoneId,
    ): GroupView {
        val real = group.sets.filterNot { it.notASet }
        val exercise = group.exercise
        val bodyWeight = log.bodyWeight
        return GroupView(
            exercise = exercise?.let {
                ExerciseView(it, unconfirmed = real.all { set -> set.set.exerciseOrigin == FieldOrigin.UNCONFIRMED })
            },
            onlyNotASets = real.isEmpty(),
            note = when {
                exercise == null -> GroupNote.None
                exercise != StrengthExercise.PULL_UP -> GroupNote.Bar(log.session.config.barWeightKg)
                bodyWeight == null -> GroupNote.NoBodyWeight
                else -> GroupNote.BodyWeight(bodyWeight.kg, bodyWeight.recordedAt.atZone(zone).toLocalDate())
            },
            sets = group.sets.map(::line),
        )
    }

    /** Una serie: su resultado, lo que se resume de sus reps (lo del motor), de dónde sale y su descanso. */
    fun line(logged: LoggedSet): SetLine {
        val set = logged.set
        return SetLine(
            setId = set.id,
            number = set.orderIndex + 1,
            result = if (logged.notASet) {
                SetResult.NotASet
            } else {
                when (val load = logged.load) {
                    is LoggedLoad.Known -> SetResult.Load(load.kg, set.repCount)
                    is LoggedLoad.Carried ->
                        load.kg?.let { SetResult.Load(it, set.repCount) } ?: SetResult.Unmeasured(set.repCount)
                    is LoggedLoad.Unmeasured -> SetResult.Unmeasured(set.repCount)
                    is LoggedLoad.BodyWeight, LoggedLoad.NoBodyWeight -> SetResult.Reps(set.repCount)
                }
            },
            tempo = logged.meanTempo,
            velocityCmPerS = logged.meanVelocityCmPerS,
            rangeOfMotionCm = logged.meanRangeOfMotionCm,
            fullRange = logged.fullRangeCount,
            topReachedCount = logged.topReachedCount,
            bottomReachedCount = logged.bottomReachedCount,
            reps = logged.reps.map { rep ->
                RepLine(
                    number = rep.rep.repIndex + 1,
                    tempo = rep.tempo,
                    velocityCmPerS = rep.velocityCmPerS,
                    rangeOfMotionCm = rep.rangeOfMotionCm,
                    topReached = rep.rep.topReached,
                    bottomReached = rep.rep.bottomReached,
                )
            },
            origins = origins(logged),
            dimmed = !logged.counts,
            restAfterMicros = logged.restAfterMicros,
            hasClip = set.clipName != null && set.clipSha256 != null,
        )
    }

    /**
     * De dónde sale lo que dice [logged], en este orden: «no era una serie»; lo que se contestó, en el orden en que
     * llegó; lo que sigue sin confirmar o sin reconocer; la carga sin medir, o arrastrada de otra serie. Si no hay nada
     * de eso, lo leyó el PC.
     */
    fun origins(logged: LoggedSet): List<OriginLine> {
        val set = logged.set
        val lines = ArrayList<OriginLine>()
        if (logged.notASet) lines += OriginLine.NotASet
        lines += logged.answers.mapNotNull(::answered)
        if (!logged.notASet) {
            val exerciseUnconfirmed = set.exerciseOrigin == FieldOrigin.UNCONFIRMED
            val repsUnconfirmed = set.repCountOrigin == FieldOrigin.UNCONFIRMED
            when {
                set.exercise == null -> lines += OriginLine.UnknownExercise
                exerciseUnconfirmed || repsUnconfirmed ->
                    lines += OriginLine.Unconfirmed(exercise = exerciseUnconfirmed, reps = repsUnconfirmed)
            }
            when (val load = logged.load) {
                is LoggedLoad.Unmeasured -> lines += OriginLine.LoadUnmeasured(load.discs)
                is LoggedLoad.Carried ->
                    lines += OriginLine.Carried(load.fromSetNumber, known = load.kg != null, load.rootPending)
                is LoggedLoad.Known, is LoggedLoad.BodyWeight, LoggedLoad.NoBodyWeight -> Unit
            }
        }
        return lines.ifEmpty { listOf(OriginLine.ReadByPc) }
    }

    /** Una pregunta contestada; null si no lo está: pendiente, sin contestar o inútil por otra respuesta. */
    fun answered(answer: LoggedAnswer): OriginLine.Answered? {
        val doubt = answer.doubt
        val corrected = when (doubt.outcome) {
            DoubtOutcome.CORRECTED -> true
            DoubtOutcome.CONFIRMED -> false
            DoubtOutcome.PENDING, DoubtOutcome.UNANSWERED, DoubtOutcome.MOOT -> return null
        }
        return OriginLine.Answered(
            kind = doubt.kind,
            corrected = corrected,
            moment = when {
                doubt.moment == DoubtMoment.REST -> AnswerMoment.REST
                doubt.raisedBy == DoubtRaisedBy.USER -> AnswerMoment.LOG
                else -> AnswerMoment.END
            },
            detected = answer.detected,
            answer = answer.answer,
        )
    }

    /**
     * Las preguntas pendientes de las series de [log], en el orden en que se preguntan: por serie y, en cada una, el
     * ejercicio, las reps y la carga, como al terminar una sesión. Las de series que ya no están no se pueden
     * contestar: no hay serie a la que aplicarlas.
     */
    fun pending(log: SessionLog): List<PendingDoubt> = log.groups
        .flatMap { it.sets }
        .sortedBy { it.set.orderIndex }
        .flatMap { logged ->
            logged.answers
                .map { it.doubt }
                .filter { it.outcome == DoubtOutcome.PENDING }
                .sortedBy { ASKING_ORDER.indexOf(it.kind) }
                .map { PendingDoubt(logged.set, it) }
        }

    /** El orden en que se pregunta lo de una serie: el ejercicio, las reps y la carga. */
    private val ASKING_ORDER = listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD)

    /** La serie [setId] de [log], esté en el grupo que esté; null si ya no está. */
    fun setOf(
        log: SessionLog,
        setId: String,
    ): StrengthSetRecord? = log.groups.asSequence().flatMap { it.sets }.map { it.set }.firstOrNull { it.id == setId }

    /** Todas las series de [log], por su orden: con ellas se sabe qué series arrastradas cuelgan de una. */
    fun setsOf(log: SessionLog): List<StrengthSetRecord> =
        log.groups.flatMap { it.sets }.map { it.set }.sortedBy { it.orderIndex }
}

/**
 * «Las cargas de hoy» —en «Sesión terminada»— y «Las cargas de esta sesión» —en el registro— (contrato C2a §6.4): una
 * fila por serie de barra (`LoadRuns.isBarSet`), con su carga y de dónde sale, para confirmarlas todas de un toque o
 * corregir una. Es lo que hace medible el criterio 1 de la fase (`LoadAudit`). **La misma en las dos pantallas**, y
 * sale del registro escrito (`SessionLog`), que es también lo que cuenta la auditoría.
 *
 * @property confirmable lo que confirma «Están bien»: las series con número que dio el detector o que arrastran su
 *   carga (`DETECTED` o `CARRIED`), sin ninguna duda de la carga pendiente —esas se contestan como pregunta— y que el
 *   usuario no haya confirmado ya. Vacía, no hay botón.
 * @property replay la contó el modo de prueba del PC (`StrengthDefinitions.REPLAY_ANALYZER_PREFIX`): sus cargas salen
 *   de un guion y no del detector, así que la tarjeta no pide revisarlas para comprobarlo, y el registro no enseña la
 *   cuenta del criterio 1, que no cuenta esa sesión ([LoadReviews.audit]).
 */
data class LoadReview(
    val rows: List<ReviewRow>,
    val confirmable: List<String>,
    val replay: Boolean = false,
)

/**
 * Una serie de barra en [LoadReview].
 *
 * @property load la carga con su origen; sin número, «por confirmar» o «sin medir».
 * @property confirmedByYou la confirmó el usuario: su origen es `CONFIRMED`, o arrastra (`CARRIED`) y tiene una duda de
 *   la carga **del usuario** confirmada con la carga que lleva ahora. Confirmar una arrastrada no le cambia el origen
 *   (contrato C2a §5.5), y si después cambia la carga de la serie de la que viene, la confirmación ya no es de esta.
 */
data class ReviewRow(
    val setId: String,
    val number: Int,
    val exercise: ExerciseView,
    val load: LoadView,
    val confirmedByYou: Boolean,
) {
    /** Con número: «Corregir»; sin él, «Poner la carga». */
    val hasLoad: Boolean
        get() = when (load) {
            is LoadView.Read, is LoadView.Confirmed, is LoadView.Corrected, is LoadView.Carried -> true
            is LoadView.ToConfirm, LoadView.Unmeasured, is LoadView.BodyWeight, is LoadView.CarriedWithoutLoad -> false
        }
}

/** De un registro a [LoadReview]. Funciones puras. */
internal object LoadReviews {
    /** Las series de barra de [log], en su orden, y las que «Están bien» confirmaría. */
    fun of(log: SessionLog): LoadReview {
        val bar = log.groups
            .flatMap { it.sets }
            .filter { LoadRuns.isBarSet(it.set) }
            .sortedBy { it.set.orderIndex }
        val rows = ArrayList<ReviewRow>()
        val confirmable = ArrayList<String>()
        for (logged in bar) {
            val set = logged.set
            val pending = logged.answers.any { it.doubt.isPendingLoad() }
            val row = ReviewRow(
                setId = set.id,
                number = set.orderIndex + 1,
                exercise = LivePanels.exerciseOf(set),
                load = loadOf(logged, pending),
                confirmedByYou = confirmedByYou(logged),
            )
            rows += row
            // con número, del detector o arrastrada, sin pregunta pendiente —esa se contesta— y sin confirmar ya
            val fromDetector = set.loadOrigin == LoadOrigin.DETECTED || set.loadOrigin == LoadOrigin.CARRIED
            val stillOpen = !pending && !row.confirmedByYou
            if (row.hasLoad && fromDetector && stillOpen) confirmable += set.id
        }
        return LoadReview(rows, confirmable, replay = isReplay(log))
    }

    /**
     * La cuenta del criterio 1 de [log] como la enseña el registro: null si el detector no dio ninguna carga por
     * segura, y también si la sesión la contó el modo de prueba del PC. Sus cargas «seguras» salen de un guion, no del
     * detector, y el criterio no cuenta esa sesión, como la exportación: `LoadAudit` la cuenta igual, a propósito, y
     * decidir qué sesiones entran no es suyo.
     */
    fun audit(log: SessionLog): LoadAuditResult? = log.loadAudit.takeIf { it.safe > 0 && !isReplay(log) }

    private fun isReplay(log: SessionLog): Boolean =
        log.session.analyzerId?.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) == true

    /** La carga de una serie de barra como la dice la tarjeta: la del registro, y sin número, por qué. */
    private fun loadOf(
        logged: LoggedSet,
        pending: Boolean,
    ): LoadView = when (val load = logged.load) {
        is LoggedLoad.Known -> when (load.origin) {
            LoadOrigin.DETECTED -> LoadView.Read(load.kg)
            LoadOrigin.CONFIRMED -> LoadView.Confirmed(load.kg)
            LoadOrigin.CORRECTED -> LoadView.Corrected(load.kg)
            LoadOrigin.CARRIED -> LoadView.Carried(load.kg, fromSetNumber = null)
            // el motor no da una carga sabida con estos orígenes; si llegara, no se dice leída
            LoadOrigin.UNMEASURED, LoadOrigin.BODY_WEIGHT -> LoadView.Unmeasured
        }
        is LoggedLoad.Carried -> load.kg?.let { LoadView.Carried(it, load.fromSetNumber) }
            ?: LoadView.CarriedWithoutLoad(load.fromSetNumber, final = !load.rootPending)
        // por confirmar si su pregunta sigue pendiente; sin ella, sin medir. Lo que vio el PC no se enseña como carga
        is LoggedLoad.Unmeasured -> if (pending) LoadView.ToConfirm(seenKg = null) else LoadView.Unmeasured
        // una serie de barra no lleva el peso corporal: no llega aquí
        is LoggedLoad.BodyWeight, LoggedLoad.NoBodyWeight -> LoadView.Unmeasured
    }

    private fun StrengthDoubtRecord.isPendingLoad(): Boolean = kind == DoubtKind.LOAD && outcome == DoubtOutcome.PENDING

    /** Ver [ReviewRow.confirmedByYou]. */
    private fun confirmedByYou(logged: LoggedSet): Boolean {
        val set = logged.set
        val kg = set.loadKg
        return when {
            set.loadOrigin == LoadOrigin.CONFIRMED -> true
            set.loadOrigin != LoadOrigin.CARRIED || kg == null -> false
            else -> logged.answers.any { answer ->
                val doubt = answer.doubt
                doubt.kind == DoubtKind.LOAD &&
                    doubt.raisedBy == DoubtRaisedBy.USER &&
                    doubt.outcome == DoubtOutcome.CONFIRMED &&
                    (answer.answer as? DoubtValue.Load)?.let { LoadChoices.same(it.kg, kg) } == true
            }
        }
    }
}
