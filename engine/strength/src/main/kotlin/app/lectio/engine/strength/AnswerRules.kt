package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.ExerciseAnswer
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord

/**
 * Lo que una respuesta hace con su serie y con su tramo arrastrado ([AnswerRules]).
 *
 * @property set la serie con la respuesta aplicada.
 * @property outcome cómo acaba la duda: [DoubtOutcome.CONFIRMED] si la respuesta es lo detectado, y si no,
 *   [DoubtOutcome.CORRECTED].
 * @property moot las otras dudas de esta serie que dejan de tener sentido ([DoubtOutcome.MOOT]): las reps y la carga
 *   de lo que «no era una serie», y la carga de lo que resultó ser de dominadas.
 * @property newDoubts la de la carga, si el cambio de ejercicio obliga a leerla y sale dudosa: de dominadas a barra.
 * @property followers las series de barra que siguen a [set] y cambian con la respuesta, tal como quedan: las del tramo
 *   arrastrado ([LoadRuns.followers]) con la carga respondida, o juzgadas otra vez —con las lecturas, las que juzgó el
 *   detector detrás de una respuesta de la carga, y el tramo detrás de un ejercicio que cambia si [set] es de barra—.
 *   Vacía si la respuesta no las toca.
 * @property followerDrafts las dudas que abre volver a juzgarlas, por el `id` de cada serie: las de las que salen
 *   dudosas. Las abre quien escribe, como cualquier duda que abre una respuesta.
 */
data class AnswerOutcome(
    val set: StrengthSetRecord,
    val outcome: DoubtOutcome,
    val moot: Set<DoubtKind>,
    val newDoubts: List<DoubtDraft>,
    val followers: List<StrengthSetRecord> = emptyList(),
    val followerDrafts: Map<String, List<DoubtDraft>> = emptyMap(),
)

/**
 * Lo que hace una respuesta del usuario con su serie (G758): **la misma regla** en el descanso, al terminar y en
 * «Corregir esta serie», para que una serie no valga distinto según dónde se contestó.
 *
 * El origen del campo y el resultado de la duda salen de la misma comparación de cadenas, las dos en su forma
 * canónica (G715): la respuesta igual a lo detectado es una confirmación, y distinta, una corrección. Dos respuestas
 * dicen del campo algo que la comparación no dice: «no lo sé» deja la carga «sin medir», y «no era una serie» deja el
 * ejercicio corregido aunque se confirmara, porque es lo que la distingue de una serie sin clasificar (G734).
 *
 * **Una respuesta solo cambia su serie y, la de carga, las que juzgó el detector con ella** (capa C2a): las series de
 * barra que la siguen mientras lleven sus mismos discos ([LoadOrigin.CARRIED], [LoadRuns.followers]) toman la carga
 * respondida y **siguen siendo arrastradas** —el usuario no las vio; lo que el PC dijo es que eran los mismos discos—.
 * Con las lecturas en memoria, además, la serie de barra siguiente y las que dependen de ella se **vuelven a juzgar**
 * como en [SetJudge.judge] mientras las haya decidido el detector —leídas o arrastradas— y cambien: una que se juzgó
 * con esta por confirmar no buscó la contradicción ni pasó la puerta, y una arrastrada no puede tomar una carga que
 * su propia lectura descarta. Así una serie vale lo mismo contestada al cerrarla que al final (G758). Una respuesta
 * del ejercicio que cambia si la serie es de barra —de barra a dominadas o a «no era una serie», o de dominadas a
 * barra— vuelve a juzgar el tramo, en orden, con la serie de barra anterior que le queda: su carga venía de una raíz
 * que ya no lo es, o de una cadena que ahora pasa por otra serie de barra.
 *
 * **Sin las lecturas** —en el registro, o tras morir el proceso— no se puede volver a leer nada: la carga respondida
 * pasa al tramo como está, y lo que leyó el PC de cada serie (`discsRead`, `detectedLoadKg`) no se toca.
 *
 * Lo que **no** hace: no escribe la duda —eso es de `:domain`, con lo que esto devuelve— y no toca las demás series.
 * Que una pase a «no era una serie» agranda la ventana de la lectura de la siguiente, y la carga de esa no se vuelve
 * a juzgar aquí si no es del tramo. Tampoco vuelve a juzgar una que ya pregunta por su carga, ni una que el usuario
 * contestó: lo que dijo él no lo deshace el detector.
 */
object AnswerRules {
    /**
     * [answer] a la duda [kind] de [set], que proponía [detected] —null si no proponía nada—; las dos en la forma
     * canónica de [kind], o [IllegalArgumentException].
     *
     * - **Reps**: las respondidas.
     * - **Carga**: el peso respondido, o «sin medir» con [StrengthDoubtValues.UNMEASURED]. Una serie de dominadas no
     *   tiene carga que contestar —es el peso corporal—, y se rechaza. Confirmar una [LoadOrigin.CARRIED] no le
     *   cambia el origen: sigue arrastrada, y que el usuario la miró lo dice su duda; si pasara a confirmada, el tramo
     *   se cortaría ahí y corregir después su raíz ya no llegaría a las que la siguen. Corregirla la deja corregida, y
     *   «sin medir», sin medir, y las dos **sin confianza**: la que tenía era la del arrastre, no la de su lectura,
     *   que no se guarda. El tramo que la sigue toma la carga respondida, y «sin medir» lo deja sin número; con
     *   [readings], las series de barra que siguen se vuelven a juzgar (arriba).
     * - **Ejercicio**: el respondido, y la carga sigue su camino. A dominadas, el peso corporal, sin nada leído, y la
     *   duda de la carga deja de tener sentido; de dominadas a una barra, la carga se juzga como en [SetJudge.judge],
     *   con [readings], [previousSets] y [config], y si sale dudosa, una duda nueva. Entre dos barras, o de ningún
     *   ejercicio a una barra, la carga no cambia. «No era una serie» deja la serie sin ejercicio, y sus reps y su
     *   carga, que ya no cuentan, como estaban y sin nada que preguntar.
     *
     * El camino de la carga de [set] es el que dice su origen: el peso corporal con [LoadOrigin.BODY_WEIGHT], y la
     * barra con cualquier otro. [previousSets] son **todas** las series de la sesión: las de antes deciden la ventana
     * de la lectura y la serie de barra anterior, como en [SetJudge.judge], y las de después, solo lo que la respuesta
     * vuelve a juzgar. En la pasada del fichero están las que ya se cerraron: las de después se juzgan luego, con esta
     * ya contestada.
     */
    @Suppress("LongParameterList") // la serie, la duda, su respuesta y lo que hace falta para volver a leer la carga
    fun apply(
        set: StrengthSetRecord,
        kind: DoubtKind,
        detected: String?,
        answer: String,
        readings: List<LoadReading>,
        previousSets: List<StrengthSetRecord>,
        config: StrengthConfigSnapshot,
    ): AnswerOutcome {
        require(StrengthDoubtValues.isCanonical(kind, answer)) { "«$answer» no es un valor de $kind en su forma" }
        require(detected == null || StrengthDoubtValues.isCanonical(kind, detected)) {
            "lo detectado va en su forma canónica: «$detected» no es un valor de $kind"
        }
        val previousEnd = SetJudge.previousSetEnd(set.sessionId, set.orderIndex, previousSets)
        val confirmed = answer == detected
        val origin = if (confirmed) FieldOrigin.CONFIRMED else FieldOrigin.CORRECTED
        val change = when (kind) {
            DoubtKind.REPS -> {
                val reps = checkNotNull(StrengthDoubtValues.decodeReps(answer))
                Change(set.copy(repCount = reps, repCountOrigin = origin))
            }
            DoubtKind.LOAD -> {
                val answered = answerLoad(set, answer, confirmed)
                when {
                    // Lo que sigue a una que no es de barra —lo que «no era una serie»— no salió de ella, sino de otra.
                    !LoadRuns.isBarSet(set) -> Change(answered)
                    readings.isEmpty() -> {
                        val run = LoadRuns.followers(set, previousSets)
                        Change(answered, followers = run.map { it.copy(loadKg = answered.loadKg) })
                    }
                    else -> rejudgeAfterLoad(answered, readings, previousSets, config)
                }
            }
            DoubtKind.EXERCISE -> {
                val exercise = checkNotNull(StrengthDoubtValues.decodeExercise(answer))
                val chosen = answerExercise(set, exercise, origin) {
                    val previousBar = LoadRuns.previousBarSet(set.orderIndex, previousSets)
                    SetJudge.judgeBarLoad(set.startMicros, previousEnd, readings, config, previousBar, previousSets)
                }
                if (LoadRuns.isBarSet(set) == LoadRuns.isBarSet(chosen.set)) {
                    chosen
                } else {
                    rejudgeRun(set, chosen, readings, previousSets, config)
                }
            }
        }
        return AnswerOutcome(
            set = change.set,
            outcome = if (confirmed) DoubtOutcome.CONFIRMED else DoubtOutcome.CORRECTED,
            moot = change.moot,
            newDoubts = change.newDoubts,
            followers = change.followers,
            followerDrafts = change.followerDrafts,
        )
    }

    private fun answerLoad(
        set: StrengthSetRecord,
        answer: String,
        confirmed: Boolean,
    ): StrengthSetRecord {
        require(set.exercise != StrengthExercise.PULL_UP && set.loadOrigin != LoadOrigin.BODY_WEIGHT) {
            "la carga de unas dominadas es el peso corporal, y no se contesta: ${set.id}"
        }
        val unmeasured = StrengthDoubtValues.isUnmeasured(answer)
        val kg = if (unmeasured) null else checkNotNull(StrengthDoubtValues.decodeLoad(answer))
        val origin = when {
            kg == null -> LoadOrigin.UNMEASURED
            !confirmed -> LoadOrigin.CORRECTED
            set.loadOrigin == LoadOrigin.CARRIED -> LoadOrigin.CARRIED
            else -> LoadOrigin.CONFIRMED
        }
        // La de una arrastrada era la del arrastre —«los discos de la raíz, y su carga, la buena»— y no la de su
        // lectura: fuera del tramo no dice nada de lo que se leyó, y la de la lectura no se guardó.
        val leavesRun = set.loadOrigin == LoadOrigin.CARRIED && origin != LoadOrigin.CARRIED
        return set.copy(loadKg = kg, loadOrigin = origin, loadConfidence = set.loadConfidence.takeUnless { leavesRun })
    }

    /**
     * [answered] —la serie con la respuesta de la carga aplicada— y las series de barra que la siguen juzgadas otra
     * vez con [readings], en orden y con la lista ya actualizada: la siguiente, y detrás de ella la otra siguiente
     * mientras la anterior haya cambiado. Se para en la primera que no juzgó el detector —sin medir, que ya pregunta, o
     * contestada por el usuario— y en la primera que no cambia, porque las de detrás solo dependen de ella. Las que
     * salen dudosas llevan su duda en [Change.followerDrafts].
     */
    private fun rejudgeAfterLoad(
        answered: StrengthSetRecord,
        readings: List<LoadReading>,
        previousSets: List<StrengthSetRecord>,
        config: StrengthConfigSnapshot,
    ): Change {
        val current = previousSets.associateByTo(LinkedHashMap()) { it.id }
        current[answered.id] = answered
        val followers = ArrayList<StrengthSetRecord>()
        val drafts = LinkedHashMap<String, List<DoubtDraft>>()
        var next = LoadRuns.nextBarSet(answered, current.values.toList())
        while (next != null && next.loadOrigin in DETECTOR_LOADS) {
            val load = judgeAgain(next, current.values.toList(), readings, config)
            val judged = next.withLoad(load)
            if (judged == next) break
            current[judged.id] = judged
            followers += judged
            load.doubt?.let { drafts[judged.id] = listOf(it) }
            next = LoadRuns.nextBarSet(judged, current.values.toList())
        }
        return Change(answered, followers = followers, followerDrafts = drafts)
    }

    /**
     * [change] con el tramo arrastrado que seguía a [before] juzgado otra vez, en orden: cada una con la serie de barra
     * anterior que le queda en la lista ya actualizada —con [change] y con las del tramo ya juzgadas— y con [readings].
     * Con la sesión en vivo, que tiene las lecturas, puede volver a salir arrastrada de la anterior nueva. Sin ellas
     * ([unreadable]), «sin medir»: su carga venía de una raíz que ya no lo es y no se puede volver a leer, pero lo que
     * leyó el PC de ella se queda en la fila y se propone. Su duda va en [Change.followerDrafts].
     */
    private fun rejudgeRun(
        before: StrengthSetRecord,
        change: Change,
        readings: List<LoadReading>,
        previousSets: List<StrengthSetRecord>,
        config: StrengthConfigSnapshot,
    ): Change {
        val run = LoadRuns.followers(before, previousSets)
        val current = previousSets.associateByTo(LinkedHashMap()) { it.id }
        current[change.set.id] = change.set
        val followers = ArrayList<StrengthSetRecord>()
        val drafts = LinkedHashMap<String, List<DoubtDraft>>()
        for (follower in run) {
            val sets = current.values.toList()
            val load = if (readings.isEmpty()) {
                unreadable(follower, sets)
            } else {
                judgeAgain(follower, sets, readings, config)
            }
            val judged = follower.withLoad(load)
            current[judged.id] = judged
            followers += judged
            load.doubt?.let { drafts[judged.id] = listOf(it) }
        }
        return Change(change.set, change.moot, change.newDoubts, followers, drafts)
    }

    /** La carga de la serie de barra [set] juzgada otra vez como en [SetJudge.judge], con [sets] tal como están. */
    private fun judgeAgain(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
        readings: List<LoadReading>,
        config: StrengthConfigSnapshot,
    ): LoadJudgement = SetJudge.judgeBarLoad(
        setStartMicros = set.startMicros,
        previousSetEndMicros = SetJudge.previousSetEnd(set.sessionId, set.orderIndex, sets),
        readings = readings,
        config = config,
        previousBar = LoadRuns.previousBarSet(set.orderIndex, sets),
        sets = sets,
    )

    /**
     * Una serie del tramo que hay que volver a juzgar sin las lecturas, que solo viven en memoria: «sin medir» y sin
     * confianza —la del arrastre ya no vale, y la de su lectura no se guardó—, con lo que leyó el PC tal como lo
     * escribió (`discsRead` y `detectedLoadKg`) y una duda que lo propone. La razón es [LoadDoubt.NO_READING]: no hay
     * ninguna lectura con que juzgarla. No se guarda, como ninguna razón.
     */
    private fun unreadable(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
    ): LoadJudgement {
        val previousBar = LoadRuns.previousBarSet(set.orderIndex, sets)
        val proposed = set.detectedLoadKg?.takeIf { it.isFinite() }
        return LoadJudgement(
            loadKg = null,
            origin = LoadOrigin.UNMEASURED,
            detectedKg = set.detectedLoadKg,
            confidence = null,
            discsRead = set.discsRead,
            doubt = DoubtDraft(
                kind = DoubtKind.LOAD,
                confidence = null,
                detected = proposed?.let(StrengthDoubtValues::encodeLoad),
                loadReasons = setOf(LoadDoubt.NO_READING),
                loadHints = LoadHints(
                    alternativesKg = emptyList(),
                    previousSetKg = previousBar?.let(LoadRuns::knownLoadKg),
                    previousSetNumber = previousBar?.let { it.orderIndex + 1 },
                ),
            ),
        )
    }

    /** [barLoad] solo se juzga si hace falta: al pasar de dominadas a una barra. */
    private fun answerExercise(
        set: StrengthSetRecord,
        answer: ExerciseAnswer,
        origin: FieldOrigin,
        barLoad: () -> LoadJudgement,
    ): Change = when (answer) {
        ExerciseAnswer.NotASet -> Change(
            set = set.copy(exercise = null, exerciseOrigin = FieldOrigin.CORRECTED),
            moot = setOf(DoubtKind.REPS, DoubtKind.LOAD),
        )
        is ExerciseAnswer.Is -> {
            val chosen = set.copy(exercise = answer.exercise, exerciseOrigin = origin)
            val wasBodyWeight = set.loadOrigin == LoadOrigin.BODY_WEIGHT
            val isBodyWeight = answer.exercise == StrengthExercise.PULL_UP
            when {
                isBodyWeight && !wasBodyWeight -> Change(
                    set = chosen.withLoad(LoadJudgement.BODY_WEIGHT),
                    moot = setOf(DoubtKind.LOAD),
                )
                wasBodyWeight && !isBodyWeight -> barLoad().let { load ->
                    Change(set = chosen.withLoad(load), newDoubts = listOfNotNull(load.doubt))
                }
                else -> Change(set = chosen)
            }
        }
    }

    /** La serie con los cinco campos de su carga sustituidos por los de [load]. */
    private fun StrengthSetRecord.withLoad(load: LoadJudgement): StrengthSetRecord = copy(
        loadKg = load.loadKg,
        loadOrigin = load.origin,
        detectedLoadKg = load.detectedKg,
        loadConfidence = load.confidence,
        discsRead = load.discsRead,
    )

    /**
     * Las cargas que decidió el detector sin preguntar: leída o arrastrada. Son las únicas que una respuesta de la
     * carga vuelve a juzgar; las demás las contestó el usuario o ya preguntan por sí mismas.
     */
    private val DETECTOR_LOADS = setOf(LoadOrigin.DETECTED, LoadOrigin.CARRIED)

    /** Lo que una respuesta cambia, sin cómo acaba su duda, que es la misma cuenta para las tres. */
    private class Change(
        val set: StrengthSetRecord,
        val moot: Set<DoubtKind> = emptySet(),
        val newDoubts: List<DoubtDraft> = emptyList(),
        val followers: List<StrengthSetRecord> = emptyList(),
        val followerDrafts: Map<String, List<DoubtDraft>> = emptyMap(),
    )
}
