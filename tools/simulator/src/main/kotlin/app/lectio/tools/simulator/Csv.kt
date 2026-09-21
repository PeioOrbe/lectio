package app.lectio.tools.simulator

/**
 * Una fila por sesión simulada, para mirar una realización de cerca o dibujarla. Separador coma,
 * punto decimal, sin comillas: ningún campo las necesita.
 */
object Csv {
    val HEADER: String = listOf(
        "lector", "semilla", "escenario", "sesion", "wpm_leido", "sondeo", "objetivo_antes", "objetivo_despues",
        "sostenible_estimada", "error_estimada", "sostenible_verdadera", "comprension_bruta",
        "comprension_corregida", "motivo", "curva_activa", "meseta", "ajuste_a", "ajuste_w50", "ajuste_s", "cambio",
    ).joinToString(",")

    fun render(runs: List<Run>): String = buildString {
        appendLine(HEADER)
        runs.forEach { run -> run.rows.forEach { appendLine(row(run, it)) } }
    }

    private fun row(
        run: Run,
        r: SessionRow,
    ): String = listOf(
        run.profile.id,
        run.seed.toString(),
        run.scenario.id,
        r.session.toString(),
        r.wpmRead.toString(),
        r.probe.toString(),
        r.targetBefore.toString(),
        r.targetAfter.toString(),
        r.estimate.toString(),
        r.estimateError.toString(),
        Fmt.csv(r.truth, 1),
        Fmt.csv(r.comprehensionRaw),
        Fmt.csv(r.comprehensionCorrected),
        r.reason.name,
        r.curveActive.toString(),
        r.plateau.toString(),
        Fmt.csv(r.fittedAsymptote, ASYMPTOTE_DIGITS),
        Fmt.csv(r.fittedW50, 1),
        Fmt.csv(r.fittedSlope, 1),
        r.change?.name ?: "",
    ).joinToString(",")

    /** La asíntota se mueve en centésimas; tres decimales la enseñan sin ruido de más. */
    private const val ASYMPTOTE_DIGITS = 3
}
