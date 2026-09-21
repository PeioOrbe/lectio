package app.lectio.tools.simulator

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
            "  (a) converge: error relativo medio de la sostenible estimada en las sesiones " +
                "${c.convergeBy}–${c.convergenceUntil} ≤ $pctTolerance, en ≥ ${Fmt.pct(c.convergenceQuota, 0)} " +
                "de las realizaciones de cada lector",
        )
        appendLine(
            "  (b) no oscila: ningún salto de la sostenible estimada entre sesiones consecutivas desde la " +
                "${c.jumpsFrom} pasa de ${Fmt.pct(c.maxJump, 0)}, en todas las realizaciones",
        )
        appendLine(
            "  (c) sigue la deriva: escalón del +15 % en w50 en la sesión ${Scenarios.STEP_AT}; retraso = sesiones " +
                "hasta quedar dentro del $pctTolerance de la verdad nueva ${c.holdSessions} sesiones seguidas; " +
                "< ${c.maxLag} en ≥ ${Fmt.pct(c.trackingQuota, 0)} de las realizaciones de cada lector",
        )
        appendLine()
        evaluation.verdicts.forEach { verdict ->
            append(profileBlock(verdict, evaluation))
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
        appendLine("Rejilla ventana × vida media — $seeds semillas por lector")
        appendLine("Holgura = lo que le sobra al peor lector, como fracción del umbral; negativa, no cumple.")
        appendLine()
        val header = listOf(
            "configuración", "(a) err. al 90 %", "(b) salto máx.", "(c) retraso al 90 %", "rampa: retraso mediano",
            "holgura a", "b", "c", "pares que cumplen",
        )
        appendLine(header.joinToString(" | "))
        rows.forEach { row -> appendLine(gridLine(row)) }
        appendLine()
        appendLine(
            "Por lector y configuración (error de (a) al 90 % / salto máximo de (b) / retraso de (c) al 90 % / " +
                "rampa: retraso mediano durante la rampa):",
        )
        rows.forEach { row ->
            appendLine("  ${row.point.label}")
            row.verdicts.forEach { v -> appendLine("    " + gridProfileLine(v)) }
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

    private fun gridProfileLine(v: ProfileVerdict): String {
        val lag = v.lagAtQuota?.toString() ?: "nunca"
        val ramp = v.gradualLagMedian?.let { Fmt.n(it, 1) } ?: "-"
        return "${Fmt.pad(v.profile.id, PROFILE_WIDTH)} ${Fmt.pct(v.convergenceAtQuota)} / ${Fmt.pct(v.worstJump)} / " +
            "$lag / $ramp · cumple ${passes(v.convergencePass, v.oscillationPass, v.trackingPass)}"
    }

    private fun gridLine(row: GridRow): String {
        val lags = row.verdicts.map { it.lagAtQuota }
        val worstLag = if (lags.any { it == null }) "nunca" else lags.maxOf { it!! }.toString()
        val ramp = row.verdicts.mapNotNull { it.gradualLagMedian }.maxOrNull()?.let { Fmt.n(it, 1) } ?: "-"
        return listOf(
            Fmt.pad(row.point.label, LABEL_WIDTH),
            Fmt.pct(row.verdicts.maxOf { it.convergenceAtQuota }),
            Fmt.pct(row.verdicts.maxOf { it.worstJump }),
            worstLag,
            ramp,
            Fmt.n(row.convergenceSlack),
            Fmt.n(row.oscillationSlack),
            Fmt.n(row.trackingSlack),
            "${row.passes}/${row.verdicts.size * CRITERIA}",
        ).joinToString(" | ")
    }

    private fun passes(
        a: Boolean,
        b: Boolean,
        c: Boolean,
    ): String = listOf("a" to a, "b" to b, "c" to c).joinToString("") { (name, pass) -> if (pass) name else "-" }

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
        return "Configuración: ventana ${a.window} · vida media $halfLife · prior $prior · " +
            "peso del prior ${Fmt.n(a.priorWeight, 1)} · curva desde ${a.minObservationsForCurve} observaciones · " +
            "tope ${Fmt.pct(a.maxStepFraction, 0)} por sesión · $runs · objetivo $target · " +
            "línea base al ${Fmt.pct(sim.baselineFraction, 0)} de la sostenible verdadera"
    }

    private fun profileBlock(
        v: ProfileVerdict,
        evaluation: Evaluation,
    ): String = buildString {
        val sim = evaluation.sim
        val truth = TrueCurve.sustainableWpm(v.profile.curve, sim.targetCorrected)
        val baseline = (truth * sim.baselineFraction).roundToInt().coerceAtLeast(sim.adaptive.minTargetWpm)
        val windowItems = sim.adaptive.window * sim.items
        val options = sim.snapshot.optionCount
        val bound = TrueCurve.crossingStandardError(v.profile.curve, sim.targetCorrected, windowItems, options)
        appendLine(
            "Lector ${v.profile.id} (${v.profile.description}): sostenible verdadera ${truth.roundToInt()} WPM, " +
                "línea base $baseline",
        )
        val itemsRead = "${sim.adaptive.window} sesiones × ${sim.items} ítems"
        appendLine(
            "  cota de información: con $itemsRead leídos en la sostenible, ningún estimador baja de un " +
                "error típico de ${Fmt.n(bound, 1)} WPM (${Fmt.pct(bound / truth)})",
        )
        val converged = v.convergenceErrors.count { it <= v.criteria.tolerance }
        val errors = v.convergenceErrors.joinToString(" ") { Fmt.pct(it) }
        appendLine(
            "  (a) converge      ${mark(v.convergencePass)}  ${passCount(converged, v.convergenceErrors.size)}" +
                " · al 90 %: ${Fmt.pct(v.convergenceAtQuota)} · por semilla: $errors",
        )
        val jumps = v.maxJumps.joinToString(" ") { Fmt.pct(it) }
        appendLine(
            "  (b) no oscila     ${mark(v.oscillationPass)}  salto máximo ${Fmt.pct(v.worstJump)}" +
                " · por semilla: $jumps",
        )
        val tracked = v.lags.count { it != null && it < v.criteria.maxLag }
        val lags = v.lags.joinToString(" ") { it?.toString() ?: "nunca" }
        appendLine(
            "  (c) escalón +15 % ${mark(v.trackingPass)}  ${passCount(tracked, v.lags.size)}" +
                " · al 90 %: ${v.lagAtQuota?.toString() ?: "nunca"} · por semilla: $lags",
        )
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

    private fun mark(pass: Boolean): String = if (pass) "CUMPLE   " else "NO CUMPLE"

    private fun passCount(
        pass: Int,
        total: Int,
    ): String = "$pass/$total realizaciones"

    private fun verdictLine(evaluation: Evaluation): String {
        if (evaluation.allPass) return "Veredicto: los tres criterios se cumplen en los tres lectores."
        val failing = evaluation.verdicts.flatMap { v ->
            listOfNotNull(
                "(a) en ${v.profile.id}".takeUnless { v.convergencePass },
                "(b) en ${v.profile.id}".takeUnless { v.oscillationPass },
                "(c) en ${v.profile.id}".takeUnless { v.trackingPass },
            )
        }
        return "Veredicto: NO se cumple ${failing.joinToString(", ")}. " +
            "Con este resultado el algoritmo no entra en la app (docs/04 §6.5)."
    }

    private const val CRITERIA = 3
    private const val PROFILE_WIDTH = 11
    private const val LABEL_WIDTH = 30
}
