package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.ExerciseAnswer
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord

/**
 * El registro de una sesión, para su pantalla (docs/07 §11, G823), y **sin texto**: las series en orden, agrupadas por
 * ejercicio consecutivo, cada una con sus valores y de dónde salen, cómo se contestó lo que se preguntó de ella, el
 * tempo de cada rep, lo que se resume de sus reps y el descanso que la sigue. Las frases las pone la pantalla. No se
 * guarda nada: todo se deriva de la sesión, de sus dudas y de los pesos apuntados.
 *
 * @property session la sesión.
 * @property bodyWeight el peso corporal vigente de la sesión ([BodyWeights.validFor] sobre todos los pesos, con los
 *   días que congeló): la carga de sus dominadas, con la fecha en que se apuntó; null sin ninguno en plazo.
 * @property groups las series, en su orden y partidas por ejercicio consecutivo.
 * @property otherAnswers las dudas de la sesión que no son de ninguna de sus series —la serie por la que preguntaban ya
 *   no está, o no la dicen—, en el orden en que llegan: lo que se contestó no se pierde aunque su serie sí (G771).
 * @property loadAudit la cuenta del criterio 1 de la fase en esta sesión ([LoadAudit]): cuántas cargas dio el detector
 *   por seguras, cuántas revisó el usuario y cuántas no eran la que dio. El registro es su dueño: la enseña en una
 *   línea, y la exportación escribe la misma cuenta sobre los CSV.
 */
data class SessionLog(
    val session: StrengthSessionRecord,
    val bodyWeight: BodyWeightRecord?,
    val groups: List<LoggedGroup>,
    val otherAnswers: List<LoggedAnswer>,
    val loadAudit: LoadAuditResult,
) {
    companion object {
        /**
         * El registro de [records] con sus [doubts] —las de esta sesión: las de otra se rechazan— y el peso corporal
         * vigente de entre [bodyWeights], que son todos los apuntados.
         *
         * Las series van por su `orderIndex`, que tiene que ser también el orden de su inicio: si no, el descanso de
         * cada una sería el de otra, y se rechaza, como dos series que se solapan ([Rests]).
         */
        fun of(
            records: SessionRecords,
            doubts: List<StrengthDoubtRecord>,
            bodyWeights: List<BodyWeightRecord>,
        ): SessionLog {
            val session = records.session
            require(doubts.all { it.sessionId == session.id }) { "las dudas de otra sesión no son de ${session.id}" }
            val bodyWeight = BodyWeights.validFor(session.startedAt, bodyWeights, session.config.bodyWeightValidityDays)
            val scaled = hasVelocityScale(session.config)
            val ordered = records.sets.sortedBy { it.orderIndex }
            val rests = restsAfter(ordered)
            val repsBySet = records.reps.groupBy { it.setId }
            val doubtsBySet = doubts.groupBy { it.setId }
            val logged = ordered.map { set ->
                loggedSet(
                    set = set,
                    reps = repsBySet[set.id].orEmpty().sortedBy { it.repIndex },
                    doubts = doubtsBySet[set.id].orEmpty(),
                    load = loadOf(set, bodyWeight, ordered, doubts),
                    restAfterMicros = rests[set.id],
                    velocityScaled = scaled,
                )
            }
            val setIds = ordered.mapTo(HashSet()) { it.id }
            return SessionLog(
                session = session,
                bodyWeight = bodyWeight,
                groups = groupsOf(logged),
                otherAnswers = doubts.filter { it.setId !in setIds }.map(::answerOf),
                loadAudit = LoadAudit.of(ordered, doubts),
            )
        }

        /**
         * Si la sesión congeló **con qué escalar la velocidad**: el disco de [VELOCITY_SCALE_DISC_KG] de su inventario
         * con su diámetro medido (`DiscSpec.diameterMm`, encargo §3). Es la escala de la velocidad de la barra: los
         * cm/s salen de cuántos píxeles mide en la imagen un disco de diámetro conocido. Sin él la escala no existe, y
         * una velocidad «en cm/s» sería un número sin unidad (docs/00 P1): el inventario de fábrica no tiene ningún
         * diámetro, porque un diámetro inventado daría una escala inventada.
         *
         * **Es condición necesaria, no suficiente.** La cifra la calcula el PC con ese diámetro, que le llega en la
         * cabecera `LFZ1` desde la capa C1; desde la C2 (segunda entrega) el detector la mide con él, sobre la barra
         * quieta en los soportes, y lo mismo el recorrido de cada rep. Lo que esto garantiza es que la tableta, que es
         * la que decide qué se enseña, no enseñe una velocidad —ni un recorrido— de una sesión que no tenía escala con
         * la que medirlos, como la del PC de pega con el inventario de fábrica.
         */
        private fun hasVelocityScale(config: StrengthConfigSnapshot): Boolean =
            config.discs.any { it.weightKg == VELOCITY_SCALE_DISC_KG && it.diameterMm != null }

        /** El disco cuyo diámetro es la escala de la velocidad (encargo §3): el de 20 kg. */
        private const val VELOCITY_SCALE_DISC_KG = 20.0
    }
}

/**
 * Series seguidas del mismo ejercicio: el [exercise] de sus filas, sea seguro o esté sin confirmar —cada serie dice el
 * suyo—, o null, el de las de ejercicio desconocido. Una que no era una serie no parte el grupo en el que cae, como no
 * corta un descanso: va en el de la serie de antes, o en el de la primera si va delante de todas. Una sesión sin
 * ninguna serie de verdad da un solo grupo, sin ejercicio, con las que no lo eran.
 */
data class LoggedGroup(
    val exercise: StrengthExercise?,
    val sets: List<LoggedSet>,
)

/**
 * Una serie en el registro de su sesión ([SessionLog]).
 *
 * Lo que se resume de sus reps —[meanTempo], [meanVelocityCmPerS] y [fullRangeCount]— solo se da si sus reps son la
 * serie: en una que sí lo era, con su número de reps seguro o contestado, y con tantas reps como dice. De una corregida
 * de 5 a 6 con las reps de 5 no se puede decir cómo fueron sus 6, ni de una con el número sin confirmar (docs/00 P1).
 * Y la velocidad, además, solo si su sesión congeló la escala: el diámetro del disco de 20 kg.
 *
 * @property set la fila, con sus valores y sus orígenes: el ejercicio, las reps y las detectadas, lo leído y el clip.
 * @property notASet si el usuario dijo que no era una serie ([StrengthTotals.isNotASet]): no cuenta en nada, no parte
 *   su grupo y no tiene descanso detrás.
 * @property counts si entra en los totales y en el panel ([StrengthTotals.counts]). Una sin confirmar no entra, y no
 *   se enseña igual que una que sí.
 * @property load la carga y de dónde sale.
 * @property answers cómo se contestó cada duda de esta serie, en el orden en que llegan: las del detector, en el
 *   descanso o al terminar, y las que abrió el usuario al corregirla.
 * @property reps sus reps en orden, cada una con su tempo y, con la escala, su velocidad y su recorrido.
 * @property meanTempo la bajada y la subida medias de sus reps, redondeadas hacia abajo; null también si alguna rep no
 *   tiene tempo.
 * @property meanVelocityCmPerS la media de la velocidad de sus reps, en cm/s; null también si alguna no la tiene,
 *   porque la media de las demás no sería la de la serie, y siempre que la sesión no congeló el diámetro del disco de
 *   20 kg, que es la escala: sin él no hay cm/s que enseñar.
 * @property meanRangeOfMotionCm la media del recorrido de sus reps, en cm, con las mismas reglas que la velocidad: la
 *   escala es la misma (la C2, segunda entrega).
 * @property fullRangeCount cuántas fueron completas ([StrengthTotals.fullRangeCount]): «N completas». Solo con las dos
 *   marcas medidas en todas sus reps, así que en banca y sentadilla, donde abajo no se mide de frente, no se da nunca.
 * @property topReachedCount cuántas llegaron arriba, si todas sus reps tienen esa marca medida; null si alguna no, o
 *   si sus reps no son la serie. [bottomReachedCount], lo mismo con abajo. Son lo que se puede decir de las marcas
 *   cuando «N completas» no se puede: «arriba 5 de 5», con abajo sin medir.
 * @property restAfterMicros el descanso que la sigue, hasta la siguiente que sí era una serie ([Rests]), en micros del
 *   vídeo; null en la última y en las que no lo eran.
 */
data class LoggedSet(
    val set: StrengthSetRecord,
    val notASet: Boolean,
    val counts: Boolean,
    val load: LoggedLoad,
    val answers: List<LoggedAnswer>,
    val reps: List<LoggedRep>,
    val meanTempo: Tempo?,
    val meanVelocityCmPerS: Double?,
    val meanRangeOfMotionCm: Double?,
    val fullRangeCount: Int?,
    val topReachedCount: Int?,
    val bottomReachedCount: Int?,
    val restAfterMicros: Long?,
)

/** La carga de una serie en su registro, con de dónde sale. */
sealed interface LoggedLoad {
    /**
     * Arrastrada (`LoadOrigin.CARRIED`): los mismos discos que la serie de barra anterior, según el PC, con su carga.
     *
     * @property kg la carga de su raíz; null mientras esa está por confirmar o si quedó sin medir.
     * @property fromSetNumber el número de la serie de barra anterior en la sesión —«los mismos discos que en la serie
     *   N»—; null si no se encuentra.
     * @property rootPending la raíz de su tramo ([LoadRuns.rootOf]) tiene una duda de la carga pendiente: sin [kg], es
     *   «por confirmar» y no «sin medir». Sale de las dudas y no de la pantalla, así que dice lo mismo en vivo y en el
     *   registro.
     */
    data class Carried(
        val kg: Double?,
        val fromSetNumber: Int?,
        val rootPending: Boolean,
    ) : LoggedLoad

    /** Con su número: leída por el detector, confirmada o corregida, que es [origin]. */
    data class Known(
        val kg: Double,
        val origin: LoadOrigin,
    ) : LoggedLoad

    /** Las dominadas, con el peso corporal vigente de la sesión, que es su carga (G773). */
    data class BodyWeight(val entry: BodyWeightRecord) : LoggedLoad

    /** Las dominadas sin ningún peso corporal en plazo: «sin introducir». */
    data object NoBodyWeight : LoggedLoad

    /**
     * «Sin medir»: no se pudo leer y nadie la confirmó, o se contestó «no lo sé», y la serie cuenta sus reps igual.
     * [discs] es lo que dicen los discos leídos; lo que se propuso, si algo, está en `detectedLoadKg` de la fila.
     * También una que dice estar apuntada y no lo está: no se sabe, como en los totales.
     */
    data class Unmeasured(val discs: DiscsNote) : LoggedLoad
}

/**
 * Lo que se puede decir de una carga sin medir **desde los discos leídos** (`discsRead`), y nada más: las razones de la
 * duda ([LoadDoubt]) no se guardan, así que de la tarjeta o de la confianza no se dice nada (G823). Una razón que no se
 * guarda, dicha después, sería una inventada.
 */
sealed interface DiscsNote {
    /** No hubo ninguna lectura de los discos para esta serie. */
    data object NoReading : DiscsNote

    /** Ningún lado se pudo leer. */
    data object NoSideRead : DiscsNote

    /** Un lado no se pudo leer; el otro llevaba [readKg], de dentro afuera. */
    data class OneSideUnread(val readKg: List<Double>) : DiscsNote

    /** Los dos lados se leyeron y no suman lo mismo: la carga es siempre simétrica. */
    data class SidesDiffer(
        val leftKg: List<Double>,
        val rightKg: List<Double>,
    ) : DiscsNote

    /**
     * Los dos lados se leyeron y suman lo mismo; [sideKg] es el izquierdo. Los discos solos no dicen por qué no se dio
     * por buena.
     */
    data class SidesMatch(val sideKg: List<Double>) : DiscsNote

    /** `discsRead` no está escrito en su forma: no se puede decir nada de él. */
    data object Unreadable : DiscsNote
}

/**
 * Cómo se contestó una duda: la fila —quién la abrió, cuándo se preguntó, cómo acabó y si vuelve a preguntar otra
 * (`reaskOf`)— con lo detectado y lo respondido ya leídos ([DoubtValue.decode]): null si no hay, o si no está escrito
 * en su forma canónica.
 */
data class LoggedAnswer(
    val doubt: StrengthDoubtRecord,
    val detected: DoubtValue?,
    val answer: DoubtValue?,
)

/** Un valor de una duda leído de su forma canónica ([StrengthDoubtValues]), para que la pantalla no lea cadenas. */
sealed interface DoubtValue {
    data class Reps(val count: Int) : DoubtValue

    data class Load(val kg: Double) : DoubtValue

    /** «No lo sé»: la carga queda sin medir. */
    data object LoadUnmeasured : DoubtValue

    data class Exercise(val exercise: StrengthExercise) : DoubtValue

    /** «No era una serie». */
    data object NotASet : DoubtValue

    companion object {
        /** [text] como valor de una duda de [kind], o null si no está escrito en su forma canónica. */
        fun decode(
            kind: DoubtKind,
            text: String,
        ): DoubtValue? = text.takeIf { StrengthDoubtValues.isCanonical(kind, it) }?.let { canonical ->
            when (kind) {
                DoubtKind.REPS -> Reps(checkNotNull(StrengthDoubtValues.decodeReps(canonical)))
                DoubtKind.LOAD -> StrengthDoubtValues.decodeLoad(canonical)?.let { Load(it) } ?: LoadUnmeasured
                DoubtKind.EXERCISE -> when (val answer = checkNotNull(StrengthDoubtValues.decodeExercise(canonical))) {
                    is ExerciseAnswer.Is -> Exercise(answer.exercise)
                    ExerciseAnswer.NotASet -> NotASet
                }
            }
        }
    }
}

/**
 * Una rep con su tempo —null si no se sabe cuál de sus dos fases es la bajada: sin ejercicio, o con el ejercicio sin
 * confirmar, porque en dominadas va al revés— y, desde la C2 (segunda entrega), su velocidad y su recorrido en cm, que
 * son los de la fila **solo si la sesión congeló la escala** (el diámetro del disco de 20 kg) y son un número; si no,
 * null, como la media de la serie. Sus dos marcas se leen de la fila: abajo y arriba, null donde el plano frontal no
 * deja medir.
 */
data class LoggedRep(
    val rep: StrengthRepRecord,
    val tempo: Tempo?,
    val velocityCmPerS: Double?,
    val rangeOfMotionCm: Double?,
)

/**
 * La bajada y la subida de una rep, de sus tres instantes y en micros del vídeo (docs/04 §9.1): en banca y sentadilla
 * el giro es abajo, así que se baja del inicio al giro y se sube del giro al fin; en dominadas es arriba, y al revés.
 */
data class Tempo(
    val descentMicros: Long,
    val ascentMicros: Long,
)

/**
 * El descanso que sigue a cada serie de verdad, por su id: hasta la siguiente que también lo era ([Rests]); la última,
 * ninguno. Las que no eran una serie no están: no tienen descanso detrás ni cortan el de nadie.
 */
private fun restsAfter(ordered: List<StrengthSetRecord>): Map<String, Long> {
    val real = ordered.filterNot { StrengthTotals.isNotASet(it) }
    require(real.zipWithNext().all { (previous, next) -> previous.startMicros <= next.startMicros }) {
        "las series de una sesión empiezan en el orden de su orderIndex: ${real.map { it.id }}"
    }
    val rests = Rests.between(real.map { SetSpan(it.startMicros, it.endMicros) })
    return real.zip(rests) { set, rest -> set.id to rest }.toMap()
}

/** Una serie en su registro, con su [load] ya decidida; [velocityScaled], si su sesión congeló la escala. */
@Suppress("LongParameterList") // la serie, lo suyo y lo de su sesión que cambia lo que se puede decir de ella
private fun loggedSet(
    set: StrengthSetRecord,
    reps: List<StrengthRepRecord>,
    doubts: List<StrengthDoubtRecord>,
    load: LoggedLoad,
    restAfterMicros: Long?,
    velocityScaled: Boolean,
): LoggedSet {
    val notASet = StrengthTotals.isNotASet(set)
    val repsAreTheSet = !notASet && set.repCountOrigin != FieldOrigin.UNCONFIRMED && reps.size == set.repCount
    val phases = set.exercise.takeIf { set.exerciseOrigin != FieldOrigin.UNCONFIRMED }
    val logged = reps.map { rep ->
        LoggedRep(
            rep = rep,
            tempo = tempoOf(rep, phases),
            velocityCmPerS = if (velocityScaled) rep.meanConcentricVelocityCmPerS?.takeIf { it.isFinite() } else null,
            rangeOfMotionCm = if (velocityScaled) rep.rangeOfMotionCm?.takeIf { it.isFinite() } else null,
        )
    }
    return LoggedSet(
        set = set,
        notASet = notASet,
        counts = StrengthTotals.counts(set),
        load = load,
        answers = doubts.map(::answerOf),
        reps = logged,
        meanTempo = if (repsAreTheSet) meanTempo(logged) else null,
        meanVelocityCmPerS =
        if (repsAreTheSet && velocityScaled) meanOf(reps) { it.meanConcentricVelocityCmPerS } else null,
        meanRangeOfMotionCm = if (repsAreTheSet && velocityScaled) meanOf(reps) { it.rangeOfMotionCm } else null,
        fullRangeCount = if (repsAreTheSet) StrengthTotals.fullRangeCount(set, reps) else null,
        topReachedCount = if (repsAreTheSet) markCount(reps) { it.topReached } else null,
        bottomReachedCount = if (repsAreTheSet) markCount(reps) { it.bottomReached } else null,
        restAfterMicros = restAfterMicros,
    )
}

/**
 * La carga de [set]: la de su origen, con el peso corporal de la sesión en las dominadas y, en una arrastrada, la serie
 * de la que sale y si su raíz espera respuesta, de entre las series de la sesión, [sets], y sus dudas, [doubts].
 */
private fun loadOf(
    set: StrengthSetRecord,
    bodyWeight: BodyWeightRecord?,
    sets: List<StrengthSetRecord>,
    doubts: List<StrengthDoubtRecord>,
): LoggedLoad = when (set.loadOrigin) {
    LoadOrigin.BODY_WEIGHT -> bodyWeight?.let { LoggedLoad.BodyWeight(it) } ?: LoggedLoad.NoBodyWeight
    LoadOrigin.UNMEASURED -> LoggedLoad.Unmeasured(discsNote(set.discsRead))
    LoadOrigin.DETECTED, LoadOrigin.CONFIRMED, LoadOrigin.CORRECTED ->
        StrengthTotals.loadOf(set, bodyWeightKg = null)?.let { LoggedLoad.Known(kg = it, origin = set.loadOrigin) }
            ?: LoggedLoad.Unmeasured(discsNote(set.discsRead))
    LoadOrigin.CARRIED -> {
        val root = LoadRuns.rootOf(set, sets)
        LoggedLoad.Carried(
            kg = StrengthTotals.loadOf(set, bodyWeightKg = null),
            fromSetNumber = LoadRuns.previousBarSet(set.orderIndex, sets)?.let { it.orderIndex + 1 },
            rootPending = root != null &&
                doubts.any { doubt ->
                    doubt.kind == DoubtKind.LOAD && doubt.outcome == DoubtOutcome.PENDING && doubt.isOf(root)
                },
        )
    }
}

/** Lo que dice [discsRead] de una carga sin medir ([DiscsNote]); los dos lados, por sus sumas. */
private fun discsNote(discsRead: String?): DiscsNote {
    val discs = discsRead?.let(StrengthDoubtValues::decodeDiscs)
    val left = discs?.leftKg
    val right = discs?.rightKg
    return when {
        discsRead == null -> DiscsNote.NoReading
        discs == null -> DiscsNote.Unreadable
        left == null && right == null -> DiscsNote.NoSideRead
        left == null -> DiscsNote.OneSideUnread(readKg = checkNotNull(right))
        right == null -> DiscsNote.OneSideUnread(readKg = left)
        gramsOf(left) != gramsOf(right) -> DiscsNote.SidesDiffer(leftKg = left, rightKg = right)
        else -> DiscsNote.SidesMatch(sideKg = left)
    }
}

/**
 * Las series partidas por ejercicio consecutivo ([LoggedGroup]): las que no eran una serie no cuentan para partir, y
 * van en el grupo de la de antes o, delante de todas, en el de la primera.
 */
private fun groupsOf(sets: List<LoggedSet>): List<LoggedGroup> {
    val groups = ArrayList<Pair<StrengthExercise?, MutableList<LoggedSet>>>()
    val leading = ArrayList<LoggedSet>()
    for (logged in sets) {
        val current = groups.lastOrNull()
        if (logged.notASet) {
            (current?.second ?: leading).add(logged)
        } else if (current != null && current.first == logged.set.exercise) {
            current.second.add(logged)
        } else {
            groups.add(logged.set.exercise to (leading + logged).toMutableList())
            leading.clear()
        }
    }
    if (leading.isNotEmpty()) groups.add(null to leading)
    return groups.map { (exercise, members) -> LoggedGroup(exercise = exercise, sets = members.toList()) }
}

private fun answerOf(doubt: StrengthDoubtRecord): LoggedAnswer = LoggedAnswer(
    doubt = doubt,
    detected = doubt.detected?.let { DoubtValue.decode(doubt.kind, it) },
    answer = doubt.answer?.let { DoubtValue.decode(doubt.kind, it) },
)

/** El tempo de [rep] con las fases de [exercise], o null sin él. */
private fun tempoOf(
    rep: StrengthRepRecord,
    exercise: StrengthExercise?,
): Tempo? {
    val toTurn = rep.turnMicros - rep.startMicros
    val fromTurn = rep.endMicros - rep.turnMicros
    return when (exercise) {
        null -> null
        StrengthExercise.PULL_UP -> Tempo(descentMicros = fromTurn, ascentMicros = toTurn)
        StrengthExercise.BENCH_PRESS, StrengthExercise.SQUAT -> Tempo(descentMicros = toTurn, ascentMicros = fromTurn)
    }
}

/** La media de los tempos de [reps], si todas lo tienen y hay alguna. */
private fun meanTempo(reps: List<LoggedRep>): Tempo? {
    val tempos = reps.mapNotNull { it.tempo }
    return if (tempos.isEmpty() || tempos.size < reps.size) {
        null
    } else {
        Tempo(
            descentMicros = Math.floorDiv(tempos.sumOf { it.descentMicros }, tempos.size.toLong()),
            ascentMicros = Math.floorDiv(tempos.sumOf { it.ascentMicros }, tempos.size.toLong()),
        )
    }
}

/** La media de lo que [value] da de cada rep de [reps], si todas lo tienen —y es un número— y hay alguna. */
private fun meanOf(
    reps: List<StrengthRepRecord>,
    value: (StrengthRepRecord) -> Double?,
): Double? {
    val values = reps.mapNotNull { rep -> value(rep)?.takeIf { it.isFinite() } }
    return if (values.isEmpty() || values.size < reps.size) null else values.average()
}

/** Cuántas reps de [reps] llevan [mark] en verdadero, si todas la tienen medida y hay alguna; null si alguna no. */
private fun markCount(
    reps: List<StrengthRepRecord>,
    mark: (StrengthRepRecord) -> Boolean?,
): Int? {
    val marks = reps.mapNotNull(mark)
    return if (marks.isEmpty() || marks.size < reps.size) null else marks.count { it }
}
