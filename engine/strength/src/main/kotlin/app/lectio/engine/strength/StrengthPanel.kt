package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * El panel de la fuerza de un periodo (encargo §3, docs/07 §11, G766): por ejercicio, la mejor serie de cada día, el
 * tonelaje de cada sesión, el descanso medio, la duración media y el 1RM estimado. **No se guarda**: se deriva de las
 * sesiones cada vez, como los totales de los que sale ([StrengthTotals], G713).
 *
 * Qué entra, y por qué:
 * - **Nunca una sesión del PC de pega** (`analyzerId` con [StrengthDefinitions.REPLAY_ANALYZER_PREFIX]): lo que dio es
 *   un guion y no una medida (G757), aunque alguna llegara a ser definitiva.
 * - **La mejor serie, el 1RM, el descanso y la duración, solo de las definitivas**: el registro de una provisional
 *   todavía puede cambiar entero con la pasada del fichero (G714).
 * - **El tonelaje, de todas**, con su respuesta de [StrengthTotals.tonnage]: una provisional da «incompleto», nunca un
 *   número menor (docs/00 P1).
 * - Una sesión **sale** en un ejercicio si tiene alguna serie de ese ejercicio **con el ejercicio sabido** —seguro,
 *   confirmado o corregido, no «sin confirmar»—, **cuente o no**. Una sesión cuyas series de banca tienen todas las
 *   reps sin confirmar sale en la banca, con su tonelaje «incompleto» y su día sin mejor serie. Si saliera solo con
 *   una serie que cuenta, cuanto más dudosa fuera una sesión más invisible sería: el gráfico tendría una barra
 *   menos, la línea de la mejor serie uniría los dos días de al lado como si en medio no hubiera pasado nada, y el
 *   recuento de sesiones sería el total parcial que P1 prohíbe. Una serie con el ejercicio sin confirmar no hace salir
 *   a nadie, porque no se sabe de qué ejercicio es; y una que no era una serie no tiene ejercicio. En la que no sale no
 *   hay tonelaje de ese ejercicio, tampoco «incompleto»: no estaba.
 * - **Las dominadas, con el peso corporal vigente de cada sesión**: [BodyWeights.validFor] sobre todos los pesos
 *   apuntados y con los días que congeló la sesión, porque la validez llega días antes y después del periodo (G716).
 *   Sin peso vigente, esa serie no tiene carga.
 *
 * @property from el principio del periodo: [until] menos las semanas pedidas. Una sesión que empieza justo ahí entra.
 * @property until el final del periodo, el `now` con que se calculó. Una sesión que empieza después no entra, así que
 *   quien lo observe tiene que tomar `now` en cada cálculo y no una vez al empezar.
 * @property definitiveSessions las sesiones definitivas del periodo, de cualquier ejercicio y sin las del PC de pega.
 *   Sin ninguna no hay mejor serie, ni 1RM, ni descanso ni duración, y la pantalla dice por qué.
 * @property exercises uno por ejercicio, en el orden del enum, aunque no salga en ninguna sesión.
 */
data class StrengthPanel(
    val from: Instant,
    val until: Instant,
    val definitiveSessions: Int,
    val exercises: List<ExercisePanel>,
) {
    /** El panel de [exercise]. */
    operator fun get(exercise: StrengthExercise): ExercisePanel = exercises.first { it.exercise == exercise }

    companion object {
        /** Las semanas del panel de fábrica 🟦: unas veinte sesiones, a dos o tres por semana. */
        const val DEFAULT_WEEKS = 8

        /**
         * El panel de las [sessions] que empiezan en las últimas [weeks] semanas hasta [now], los dos extremos dentro,
         * con los días en [zone] y el peso corporal de cada sesión de entre [bodyWeights], que son todos los apuntados.
         * Un periodo es de una semana al menos.
         */
        fun of(
            sessions: List<SessionRecords>,
            bodyWeights: List<BodyWeightRecord>,
            zone: ZoneId,
            now: Instant,
            weeks: Int,
        ): StrengthPanel {
            require(weeks >= 1) { "un panel de $weeks semanas no tiene periodo" }
            val from = now.minus(Duration.ofDays(DAYS_PER_WEEK * weeks))
            val inPeriod = sessions
                .filter { it.session.startedAt in from..now && !isReplay(it.session) }
                .sortedBy { it.session.startedAt }
            val weights = inPeriod.associate { (session) ->
                session.id to BodyWeights.validFor(
                    session.startedAt,
                    bodyWeights,
                    session.config.bodyWeightValidityDays,
                )?.kg
            }
            val period = Period(inPeriod, zone, weights)
            return StrengthPanel(
                from = from,
                until = now,
                definitiveSessions = inPeriod.count { isDefinitive(it.session) },
                exercises = StrengthExercise.entries.map(period::panelOf),
            )
        }

        private fun isReplay(session: StrengthSessionRecord): Boolean =
            session.analyzerId?.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) == true

        private const val DAYS_PER_WEEK = 7L
    }
}

/**
 * El panel de un ejercicio en un periodo ([StrengthPanel]): lo que enseña su pestaña.
 *
 * @property bestByDay la mejor serie de cada día en que el ejercicio salió en alguna sesión definitiva, en orden de
 *   fecha y con el día en la zona del panel. Si ninguna de sus series de ese día puede ser la mejor
 *   ([StrengthTotals.bestSet]) —la carga sin medir, unas dominadas sin peso vigente, las reps sin confirmar o ninguna
 *   rep—, el día está con la mejor a null: se entrenó, y no hay ninguna serie suya que se pueda comparar.
 * @property tonnageBySession el tonelaje del ejercicio en cada sesión en que salió, definitiva o provisional, en orden
 *   de inicio.
 * @property meanRestMicros el descanso medio entre series de este ejercicio en las definitivas
 *   ([StrengthTotals.meanRestMicros]); null sin ninguno.
 * @property meanDurationMicros la duración media de las sesiones definitivas en que salió, en micros del vídeo y
 *   redondeada hacia abajo: de la sesión entera, no del ejercicio. null sin ninguna con duración.
 * @property oneRepMax el 1RM estimado desde la mejor serie del periodo, de las definitivas; null sin mejor serie.
 */
data class ExercisePanel(
    val exercise: StrengthExercise,
    val bestByDay: List<DayBest>,
    val tonnageBySession: List<SessionTonnage>,
    val meanRestMicros: Long?,
    val meanDurationMicros: Long?,
    val oneRepMax: OneRepMaxEstimate?,
)

/** La mejor serie de un día ([ExercisePanel.bestByDay]); null si ninguna de las de ese día puede serlo. */
data class DayBest(
    val date: LocalDate,
    val best: BestSet?,
)

/**
 * Una mejor serie con lo que hace falta para enseñarla: la fila, su carga —la apuntada, o en las dominadas el peso
 * corporal vigente de su sesión, que no está en la fila— y el día de su sesión en la zona del panel. Sus reps son las
 * de la fila ([StrengthSetRecord.repCount]).
 */
data class BestSet(
    val set: StrengthSetRecord,
    val loadKg: Double,
    val date: LocalDate,
)

/**
 * El tonelaje de un ejercicio en una sesión ([ExercisePanel.tonnageBySession]). Como la sesión sale en ese ejercicio,
 * es [Tonnage.Complete] o [Tonnage.Incomplete], y de una provisional siempre «incompleto».
 */
data class SessionTonnage(
    val sessionId: String,
    val startedAt: Instant,
    val date: LocalDate,
    val definitive: Boolean,
    val tonnage: Tonnage,
)

/**
 * El 1RM estimado de un ejercicio en el periodo ([OneRepMax]), con la fórmula que congeló la sesión de la mejor serie
 * ([formulaId]) y desde esa serie ([from]), que la pantalla enseña con él: es una estimación 🟦 y nunca una medida
 * (G717). [kg] es null si la fórmula no estima con esas reps —fuera de 1–12 con Epley— o si el motor no la conoce, y
 * entonces no se busca otra serie: ya no sería el de la mejor.
 */
data class OneRepMaxEstimate(
    val from: BestSet,
    val formulaId: String,
    val kg: Double?,
)

/**
 * Las sesiones de un periodo, ya sin las del PC de pega y en orden de inicio, con la zona de sus días y el peso
 * corporal vigente de cada una, por su id (null sin ninguno).
 */
private class Period(
    private val sessions: List<SessionRecords>,
    private val zone: ZoneId,
    private val bodyWeightKg: Map<String, Double?>,
) {
    private val bodyWeightOfSet: (StrengthSetRecord) -> Double? = { set -> bodyWeightKg[set.sessionId] }

    fun panelOf(exercise: StrengthExercise): ExercisePanel {
        val appears = sessions.filter { records -> records.sets.any { isKnownToBe(it, exercise) } }
        val definitive = appears.filter { isDefinitive(it.session) }
        return ExercisePanel(
            exercise = exercise,
            bestByDay = definitive
                .groupBy { dateOf(it.session) }
                .map { (date, day) -> DayBest(date = date, best = bestOf(day, exercise)) },
            tonnageBySession = appears.map { tonnageOf(it, exercise) },
            meanRestMicros = StrengthTotals.meanRestMicros(definitive.flatMap { it.sets }, exercise),
            meanDurationMicros = meanOf(definitive.mapNotNull { it.session.recordedDurationMicros }),
            oneRepMax = bestOf(definitive, exercise)?.let { best -> oneRepMaxOf(best, definitive) },
        )
    }

    /**
     * La mejor serie de [exercise] en [records] ([StrengthTotals.bestSet]), con su carga y su día. Las series van por
     * sesiones en orden de inicio y, dentro de cada una, por su orden: así un empate se lo queda siempre la misma.
     */
    private fun bestOf(
        records: List<SessionRecords>,
        exercise: StrengthExercise,
    ): BestSet? {
        val sets = records.flatMap { one ->
            one.sets.filter { it.exercise == exercise }.sortedBy { it.orderIndex }
        }
        val best = StrengthTotals.bestSet(sets, bodyWeightOfSet) ?: return null
        val load = checkNotNull(StrengthTotals.loadOf(best, bodyWeightOfSet(best))) { "la mejor serie tiene su carga" }
        return BestSet(set = best, loadKg = load, date = dateOf(sessionOf(best, records)))
    }

    private fun oneRepMaxOf(
        best: BestSet,
        records: List<SessionRecords>,
    ): OneRepMaxEstimate {
        val formula = sessionOf(best.set, records).config.oneRmFormulaId
        return OneRepMaxEstimate(
            from = best,
            formulaId = formula,
            kg = OneRepMax.estimate(formula, best.loadKg, best.set.repCount),
        )
    }

    private fun tonnageOf(
        records: SessionRecords,
        exercise: StrengthExercise,
    ): SessionTonnage {
        val session = records.session
        return SessionTonnage(
            sessionId = session.id,
            startedAt = session.startedAt,
            date = dateOf(session),
            definitive = isDefinitive(session),
            tonnage = StrengthTotals.tonnage(session, records.sets, exercise, bodyWeightKg[session.id]),
        )
    }

    /**
     * Si [set] es de [exercise] con el ejercicio sabido, cuente o no ([StrengthPanel]): lo que hace salir a su sesión
     * en ese ejercicio. Una «sin confirmar» no se sabe de cuál es; una que no era una serie no tiene ejercicio, así
     * que nunca lo es.
     */
    private fun isKnownToBe(
        set: StrengthSetRecord,
        exercise: StrengthExercise,
    ): Boolean = set.exercise == exercise && set.exerciseOrigin != FieldOrigin.UNCONFIRMED

    private fun sessionOf(
        set: StrengthSetRecord,
        records: List<SessionRecords>,
    ): StrengthSessionRecord = records.first { it.session.id == set.sessionId }.session

    private fun dateOf(session: StrengthSessionRecord): LocalDate = session.startedAt.atZone(zone).toLocalDate()

    /** La media redondeada hacia abajo, o null sin ningún valor. */
    private fun meanOf(values: List<Long>): Long? =
        if (values.isEmpty()) null else Math.floorDiv(values.sum(), values.size.toLong())
}

private fun isDefinitive(session: StrengthSessionRecord): Boolean =
    session.registryState == StrengthRegistryState.DEFINITIVE
