package app.lectio.tools.simulator

import app.lectio.engine.adaptive.ChangeDetection
import app.lectio.engine.adaptive.ChangePrior
import kotlin.math.roundToInt

/** El informe en texto: los tres criterios por lector, la rampa, el veredicto y los niveles. */
object Report {

    fun render(evaluation: Evaluation): String = buildString {
        val sim = evaluation.sim
        val c = evaluation.criteria
        val pctTolerance = Fmt.pct(c.tolerance, 0)
        appendLine("Simulador del adaptativo — docs/04 §6.5")
        appendLine(configLine(sim, evaluation.profiles.size, evaluation.steady.first().scenario.sessions))
        appendLine()
        appendLine("Criterios (docs/04 §6.5, operacionalizados en CriteriaConfig):")
        appendLine(
            "  (a) converge: sesión de convergencia (la primera desde la que el error relativo de la sostenible " +
                "estimada queda ≤ $pctTolerance durante ${c.holdSessions} sesiones seguidas) ≤ ${c.convergeBy}, y " +
                "error medio en las sesiones ${c.convergeBy}–${c.convergenceUntil} ≤ $pctTolerance; las dos, en " +
                "≥ ${Fmt.pct(c.convergenceQuota, 0)} de las realizaciones de cada lector",
        )
        appendLine(
            "  (b) no oscila: ningún salto de la sostenible estimada entre sesiones consecutivas desde la " +
                "${c.jumpsFrom} pasa de ${Fmt.pct(c.maxJump, 0)}, en todas las realizaciones; el mismo salto sobre " +
                "el objetivo que ve el lector se informa al lado, sin ser criterio",
        )
        appendLine(
            "  (c) sigue la deriva: escalón del +15 % en la sostenible verdadera en la sesión ${Scenarios.STEP_AT} " +
                "(w50 desplazado 0,15 · sostenible); retraso = sesiones hasta quedar dentro del $pctTolerance de la " +
                "verdad nueva ${c.holdSessions} sesiones seguidas; < ${c.maxLag} en ≥ ${Fmt.pct(c.trackingQuota, 0)} " +
                "de las realizaciones de cada lector",
        )
        appendLine(
            "      El escalón es más duro que la «deriva lenta» del documento, a propósito: con la rampa del " +
                "+15 % en ${Scenarios.GRADUAL_SESSIONS} sesiones la banda del $pctTolerance tapa " +
                "${rampSessionsHiddenByBand(c)} sesiones de retraso, y el retraso en sesiones convierte cada 1 % " +
                "de sesgo en ${Fmt.n(sessionsPerPercent(), 1)} sesiones. La rampa se mide y se informa al lado.",
        )
        appendLine()
        evaluation.verdicts.forEach { verdict ->
            append(ProfileBlock.render(verdict, evaluation))
            appendLine()
        }
        appendLine(verdictLine(evaluation))
        appendLine()
        append(LevelReport.render(evaluation))
    }

    fun renderGrid(
        rows: List<GridRow>,
        best: GridRow,
        sim: SimulationConfig,
    ): String = buildString {
        val seeds = rows.first().verdicts.first().convergenceErrors.size
        appendLine(
            "Rejilla ventana × vida media × exploración por racha × sondeo por racha, y el detector de cambio — " +
                "$seeds semillas por lector",
        )
        appendLine("Holgura = lo que le sobra al peor lector, como fracción del umbral; negativa, no cumple.")
        appendLine(
            "Peso del prior del ajuste: el de la configuración en toda la rejilla; con vida media pesa más en " +
                "relación. El «peso» de un detector de cambio es el del prior de su reajuste tras un cambio.",
        )
        appendLine(
            "Sin ser criterio: el salto máximo del objetivo que ve el lector, la suma de las medianas de " +
                "sesiones por nivel desde la sesión 1 («no llega» si algún nivel no se alcanza en la mitad de las " +
                "realizaciones) y, con detector, sus arranques de falsa alarma por 100 sesiones estables (peor " +
                "realización) y la primera alarma hacia arriba tras el escalón, al 90 %, que cuenta también las " +
                "falsas: entre paréntesis, en qué fracción de las realizaciones sin escalón salta una en el " +
                "mismo plazo.",
        )
        appendLine()
        val header = listOf(
            "configuración", "(a) err. al 90 % · sesión al 90 %", "(b) salto máx.", "objetivo: salto máx.",
            "(c) retraso al 90 %", "rampa: retraso mediano", "niveles: suma de medianas", "falsas alarmas /100",
            "detección al 90 % (sin escalón)", "holgura a", "b", "c", "pares que cumplen",
        )
        appendLine(header.joinToString(" | "))
        rows.forEach { row -> appendLine(GridLines.row(row)) }
        appendLine()
        appendLine(
            "Por lector y configuración (error de (a) al 90 % · sesión de convergencia al 90 % / salto máximo de " +
                "(b), y entre paréntesis el del objetivo / retraso de (c) al 90 % / rampa: retraso mediano durante " +
                "la rampa · niveles: suma de medianas):",
        )
        rows.forEach { row ->
            appendLine("  ${row.point.label}")
            row.verdicts.forEach { v ->
                appendLine("    " + GridLines.profile(v, row.levelMediansByProfile[v.profile]))
            }
        }
        appendLine()
        val pairs = best.verdicts.size * CRITERIA
        val caveat = if (best.allPass) "" else " (ninguna cumple los tres criterios en todos los lectores)"
        appendLine(
            "Elegida: ${best.point.label} — cumple ${best.passes} de $pairs pares lector × criterio" +
                " con holgura mínima ${Fmt.n(best.margin)}$caveat",
        )
        appendLine("Configuración base: ${configLine(sim, ReaderProfiles.STANDARD.size, Scenarios.SESSIONS)}")
    }

    /** Con la rampa por defecto, cuántas sesiones de retraso caben dentro de la banda de la tolerancia. */
    private fun rampSessionsHiddenByBand(c: CriteriaConfig): Int =
        (c.tolerance * PERCENT * sessionsPerPercent()).roundToInt()

    /** Sesiones de rampa por cada 1 % de subida de la sostenible: `40 / 15`. */
    private fun sessionsPerPercent(): Double = Scenarios.GRADUAL_SESSIONS / (Drift.DEFAULT_FRACTION * PERCENT)

    private fun configLine(
        sim: SimulationConfig,
        profiles: Int,
        sessions: Int,
    ): String {
        val a = sim.adaptive
        val p = a.prior
        val halfLife = a.recencyHalfLife?.toString() ?: "ninguna"
        val prior = "(A ${Fmt.n(p.asymptote)}, w50 ${p.w50.roundToInt()}, s ${p.slope.roundToInt()})"
        val targetRaw = Fmt.pct(sim.snapshot.comprehensionTarget, 0)
        val target = "$targetRaw bruto (${Fmt.n(sim.targetCorrected, 2)} corregido)"
        val runs = "$profiles lectores × ${sim.seeds.count()} semillas × $sessions sesiones"
        val snap = sim.snapshot
        val explore = "explora por racha ${yesNo(a.exploreOnHighStreak)} · sondea por racha " +
            "${yesNo(a.probeOnHighStreak)} (racha: ${snap.sessionsBeforeIncrease} sesiones ≥ " +
            "${Fmt.pct(snap.comprehensionIncreaseThreshold, 0)} bruto)"
        return "Configuración: ventana ${a.window} · vida media $halfLife · $explore · " +
            "detector de cambio ${changeLabel(a.changeDetection)} · prior de la configuración " +
            "$prior, con el codo en línea base + 2·s en cada lector · peso del prior ${Fmt.n(a.priorWeight, 1)} · " +
            "curva desde ${a.minObservationsForCurve} observaciones · tope ${Fmt.pct(a.maxStepFraction, 0)} por " +
            "sesión · $runs · objetivo $target · línea base al ${Fmt.pct(sim.baselineFraction, 0)} de la sostenible " +
            "verdadera"
    }

    internal fun yesNo(flag: Boolean): String = if (flag) "sí" else "no"

    /** El detector de cambio en una línea: «no», o h, m, κ, el prior del reajuste y su peso. */
    internal fun changeLabel(detection: ChangeDetection?): String {
        if (detection == null) return "no"
        val prior = when (detection.prior) {
            ChangePrior.PRE_CHANGE_FIT -> "previo"
            ChangePrior.BUCKET_PRIOR -> "bucket"
        }
        val weight = detection.priorWeight?.let { " · peso ${Fmt.n(it, 1)}" } ?: ""
        return "h ${Fmt.n(detection.threshold, 1)} · m ${detection.minObservations} · " +
            "κ ${Fmt.n(detection.reference)} · prior $prior$weight"
    }

    /**
     * El veredicto, con la decisión que lo gobierna: desde el 23-09-2026 (docs/10 §159) el algoritmo
     * entra aunque no se cumplan los nueve pares, y la línea lo dice con el recuento de **esta**
     * pasada, que depende de las semillas y las opciones. Antes decía «no entra en la app», que era
     * la regla de §159a antes de decidir.
     */
    private fun verdictLine(evaluation: Evaluation): String {
        if (evaluation.allPass) return "Veredicto: los tres criterios se cumplen en los tres lectores."
        val failing = evaluation.verdicts.flatMap { v ->
            listOfNotNull(
                "(a) en ${v.profile.id}".takeUnless { v.convergencePass },
                "(b) en ${v.profile.id}".takeUnless { v.oscillationPass },
                "(c) en ${v.profile.id}".takeUnless { v.trackingPass },
            )
        }
        val pairs = evaluation.verdicts.size * CRITERIA
        return "Veredicto: NO se cumple ${failing.joinToString(", ")}. " +
            "Por docs/10 §159 (23-09-2026) el algoritmo entra; se cumplen ${pairs - failing.size} de $pairs " +
            "pares, y lo que no se cumple está en docs/04 §6.5."
    }

    internal fun mark(pass: Boolean): String = if (pass) "CUMPLE   " else "NO CUMPLE"

    internal fun passes(
        a: Boolean,
        b: Boolean,
        c: Boolean,
    ): String = listOf("a" to a, "b" to b, "c" to c).joinToString("") { (name, pass) -> if (pass) name else "-" }

    internal const val CRITERIA = 3
    private const val PERCENT = 100.0
}

/** El bloque de un lector: su verdad, su prior efectivo, la cota de información y las tres medidas. */
private object ProfileBlock {

    fun render(
        v: ProfileVerdict,
        evaluation: Evaluation,
    ): String = buildString {
        val sim = evaluation.sim
        val loop = ClosedLoop(sim)
        val truth = TrueCurve.sustainableWpm(v.profile.curve, sim.targetCorrected)
        val prior = loop.effectivePrior(v.profile)
        appendLine(
            "Lector ${v.profile.id} (${v.profile.description}): sostenible verdadera ${truth.roundToInt()} WPM, " +
                "línea base ${loop.baselineFor(v.profile)}, prior efectivo (A ${Fmt.n(prior.asymptote)}, " +
                "w50 ${prior.w50.roundToInt()}, s ${prior.slope.roundToInt()})",
        )
        appendLine(informationBound(v, sim, truth))
        appendLine(convergence(v))
        appendLine(oscillation(v))
        appendLine(tracking(v))
        if (sim.adaptive.changeDetection != null) appendLine(changeDetector(v))
        val gradual = v.gradualLags
        if (gradual.isNotEmpty()) {
            val during = Fmt.n(Criteria.median(gradual.map { it.duringRamp }), 1)
            val after = gradual.joinToString(" ") { it.afterRamp?.toString() ?: "nunca" }
            appendLine(
                "  rampa +15 % en ${Scenarios.GRADUAL_SESSIONS} sesiones (informativo): retraso mediano durante la " +
                    "rampa $during sesiones · tras la rampa, por semilla: $after",
            )
        }
    }

    /** La cota de Cramér-Rao con los ítems de una ventana, leídos en la sostenible —lo que este lazo hace— y en w50. */
    private fun informationBound(
        v: ProfileVerdict,
        sim: SimulationConfig,
        truth: Double,
    ): String {
        val windowItems = sim.adaptive.window * sim.items
        val options = sim.snapshot.optionCount
        val atCrossing = TrueCurve.crossingStandardError(v.profile.curve, sim.targetCorrected, windowItems, options)
        val atW50 = TrueCurve.crossingStandardError(
            curve = v.profile.curve,
            targetCorrected = sim.targetCorrected,
            items = windowItems,
            optionCount = options,
            readingAtWpm = v.profile.curve.w50,
        )
        val itemsRead = "${sim.adaptive.window} sesiones × ${sim.items} ítems"
        return "  cota de información: con $itemsRead leídos en la sostenible, que es lo que este lazo hace, ningún " +
            "estimador baja de un error típico de ${Fmt.n(atCrossing, 1)} WPM (${Fmt.pct(atCrossing / truth)}); los " +
            "mismos leídos en w50, ${Fmt.n(atW50, 1)} WPM (${Fmt.pct(atW50 / truth)}): la diferencia es el diseño de " +
            "lecturas, no la información"
    }

    private fun convergence(v: ProfileVerdict): String {
        val n = v.convergenceErrors.size
        val inTime = v.convergenceErrors.indices.count { v.convergedInTime(it) }
        val withinError = v.convergenceErrors.count { it <= v.criteria.tolerance }
        val both = v.convergenceErrors.indices.count { v.convergencePassAt(it) }
        val sessions = v.convergenceSessions.joinToString(" ") { it?.toString() ?: "nunca" }
        val errors = v.convergenceErrors.joinToString(" ") { Fmt.pct(it) }
        val sessionAtQuota = v.convergenceSessionAtQuota ?: "nunca"
        return "  (a) converge      ${Report.mark(v.convergencePass)}  $both/$n realizaciones (a tiempo $inTime/$n, " +
            "error dentro $withinError/$n) · al 90 %: sesión $sessionAtQuota, error " +
            "${Fmt.pct(v.convergenceAtQuota)} · por semilla, sesión: $sessions · error: $errors"
    }

    private fun oscillation(v: ProfileVerdict): String {
        val jumps = v.maxJumps.joinToString(" ") { Fmt.pct(it) }
        val target = v.worstTargetJump?.let { " · sobre el objetivo (informativo): ${Fmt.pct(it)}" } ?: ""
        return "  (b) no oscila     ${Report.mark(v.oscillationPass)}  salto máximo ${Fmt.pct(v.worstJump)}" +
            " · por semilla: $jumps$target"
    }

    /** El detector de cambio, informativo: falsas alarmas en el estable y la detección tras el escalón. */
    private fun changeDetector(v: ProfileVerdict): String {
        val rates = v.falseAlarmRates.joinToString(" ") { Fmt.n(it, 1) }
        val delays = v.detectionDelays.joinToString(" ") { it?.toString() ?: "nunca" }
        val steadyDelays = v.steadyUpAlarmDelays.joinToString(" ") { it?.toString() ?: "nunca" }
        val worstRate = v.worstFalseAlarmRate?.let { Fmt.n(it, 1) } ?: "-"
        val worstShare = v.worstAlarmShare?.let { Fmt.pct(it) } ?: "-"
        val steadyShare = v.steadyUpAlarmShareAtQuota?.let {
            " (sin escalón, salta una en ese plazo en el ${Fmt.pct(it, 0)} de las realizaciones: la cifra cuenta " +
                "también las falsas)"
        } ?: ""
        return "  detector (informativo): en el estable, $worstRate falsas alarmas por 100 sesiones y $worstShare de " +
            "sesiones con alarma en la peor realización · por semilla: $rates · tras el escalón, primera alarma " +
            "hacia arriba al 90 %: ${v.detectionDelayAtQuota ?: "nunca"}$steadyShare · por semilla: $delays · " +
            "sin escalón, desde la misma sesión: $steadyDelays"
    }

    private fun tracking(v: ProfileVerdict): String {
        val tracked = v.lags.count { it != null && it < v.criteria.maxLag }
        val lags = v.lags.joinToString(" ") { it?.toString() ?: "nunca" }
        return "  (c) escalón +15 % ${Report.mark(v.trackingPass)}  $tracked/${v.lags.size} realizaciones" +
            " · al 90 %: ${v.lagAtQuota?.toString() ?: "nunca"} · por semilla: $lags"
    }
}

/** Las líneas de la tabla de la rejilla. */
private object GridLines {

    fun profile(
        v: ProfileVerdict,
        levels: List<LevelMedian>?,
    ): String {
        val lag = v.lagAtQuota?.toString() ?: "nunca"
        val ramp = v.gradualLagMedian?.let { Fmt.n(it, 1) } ?: "-"
        val session = v.convergenceSessionAtQuota?.toString() ?: "nunca"
        val target = v.worstTargetJump?.let { " (objetivo ${Fmt.pct(it)})" } ?: ""
        val levelSum = levels?.let { levelSumText(it) } ?: "-"
        val detector = v.worstFalseAlarmRate?.takeIf { v.detectionDelays.any { it != null } || it > 0.0 }?.let {
            " · falsas alarmas ${Fmt.n(it, 1)} · detección ${detectionText(v)}"
        } ?: ""
        return "${Fmt.pad(v.profile.id, PROFILE_WIDTH)} ${Fmt.pct(v.convergenceAtQuota)} · $session / " +
            "${Fmt.pct(v.worstJump)}$target / $lag / $ramp · niveles $levelSum$detector · cumple " +
            Report.passes(v.convergencePass, v.oscillationPass, v.trackingPass)
    }

    fun row(row: GridRow): String {
        val lags = row.verdicts.map { it.lagAtQuota }
        val worstLag = if (lags.any { it == null }) "nunca" else lags.maxOf { it!! }.toString()
        val sessions = row.verdicts.map { it.convergenceSessionAtQuota }
        val worstSession = if (sessions.any { it == null }) "nunca" else sessions.maxOf { it!! }.toString()
        val ramp = row.verdicts.mapNotNull { it.gradualLagMedian }.maxOrNull()?.let { Fmt.n(it, 1) } ?: "-"
        return listOf(
            Fmt.pad(row.point.label, LABEL_WIDTH),
            "${Fmt.pct(row.verdicts.maxOf { it.convergenceAtQuota })} · $worstSession",
            Fmt.pct(row.verdicts.maxOf { it.worstJump }),
            row.worstTargetJump?.let { Fmt.pct(it) } ?: "-",
            worstLag,
            ramp,
            levelSumText(row.levelMedians),
            if (row.point.change == null) "-" else row.worstFalseAlarmRate?.let { Fmt.n(it, 1) } ?: "-",
            if (row.point.change == null) "-" else worstDetection(row),
            Fmt.n(row.convergenceSlack),
            Fmt.n(row.oscillationSlack),
            Fmt.n(row.trackingSlack),
            "${row.passes}/${row.verdicts.size * Report.CRITERIA}",
        ).joinToString(" | ")
    }

    /**
     * La peor primera alarma hacia arriba al 90 % entre los lectores, con la fracción de realizaciones
     * sin escalón de **ese** lector en las que salta una en el mismo plazo; o «nunca».
     */
    private fun worstDetection(row: GridRow): String {
        if (row.verdicts.any { it.detectionDelayAtQuota == null }) return "nunca"
        return detectionText(row.verdicts.maxBy { it.detectionDelayAtQuota ?: 0 })
    }

    /** «93 (sin escalón 80 %)»: la detección al 90 % y cuánto de ella daría el estable; «nunca» sin detección. */
    private fun detectionText(v: ProfileVerdict): String {
        val delay = v.detectionDelayAtQuota ?: return "nunca"
        val steady = v.steadyUpAlarmShareAtQuota?.let { " (sin escalón ${Fmt.pct(it, 0)})" } ?: ""
        return "$delay$steady"
    }

    /** La suma de medianas por nivel, o «no llega»; «-» si no se midieron. */
    private fun levelSumText(levels: List<LevelMedian>): String = when {
        levels.isEmpty() -> "-"
        else -> GridRow.sumOfMedians(levels)?.toString() ?: "no llega"
    }

    private const val PROFILE_WIDTH = 11
    private const val LABEL_WIDTH = 124
}
