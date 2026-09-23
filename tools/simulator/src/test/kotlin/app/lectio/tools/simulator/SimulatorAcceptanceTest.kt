package app.lectio.tools.simulator

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/**
 * Los criterios de aceptación de docs/04 §6.5, que bloquean (docs/10 §159a), sobre el escenario
 * estándar: los tres lectores de [ReaderProfiles.STANDARD], diez semillas fijas y 200 sesiones,
 * con la configuración por defecto del motor. Cada lector × criterio es un test, con el umbral
 * **del documento** y la cuota de [CriteriaConfig]; los que no se cumplen quedan con
 * `enabled = false` y con lo que se midió, no con un umbral ajustado al código
 * (.claude/rules/tests.md). Lo que sí se cumple hoy es lo que este test defiende.
 *
 * Lo medido (21-09-2026, ventana 40, pesos iguales, prior de docs/04 §6.2 con el codo en línea
 * base + 2·s, diez semillas; con treinta cambia poco). (a) exige el plazo **y** el error: sesión
 * de convergencia ≤ 25 y error medio en las sesiones 25–50 ≤ 8 %. (c) se mide sobre un escalón
 * del +15 % de la **sostenible verdadera** en la sesión 60 —el mismo escalón en los tres
 * lectores—, que es más duro que la rampa del documento a propósito ([Drift.Step]); la rampa va
 * al lado:
 * - **estrecha** (s = 30): (a) 10/10, al 90 % sesión 15 y error 5,2 %; (b) salto máximo 4,7 %
 *   (el del objetivo, 4,7 %); (c) retraso al 90 % de 38 sesiones, 0/10 por debajo de 6; rampa:
 *   30 sesiones de retraso mediano.
 * - **ancha** (s = 90): (a) 5/10 (a tiempo 6/10, error dentro 6/10), al 90 % sesión 67 y 12,7 %.
 *   La cota de información con 240 ítems **leídos en la sostenible, que es lo que este lazo
 *   hace**, es un error típico de 27 WPM, el 8,1 % de 329: con ese diseño de lecturas ningún
 *   estimador llega al 8 % en nueve de diez; los mismos 240 ítems leídos en w50 darían 16,5 WPM,
 *   el 5 %, así que es el precio del diseño y no un límite del criterio. (b) 7,0 % (objetivo
 *   7,0 %); (c) 77 al 90 %, 2/10; rampa: 36.
 * - **techo bajo** (A = 0,85): (a) 1/10 (a tiempo 3/10, error dentro 2/10), al 90 % sesión 99 y
 *   27,6 % (cota en la sostenible: 26 WPM, el 14 % de 189; en w50, 8 WPM, el 4 %); (b) 18,1 %
 *   (objetivo 14,2 %); (c) 72 al 90 %, 3/10; rampa: 63.
 *
 * Por qué (c) no se cumple con ningún ajuste de la rejilla ventana × vida media (21–43 sesiones al
 * 90 % en el estrecho): el lazo lee a la velocidad sostenible estimada, y tras el escalón esa
 * velocidad cae en la meseta de la curva nueva, donde seis ítems por sesión dicen «casi todo bien»
 * y muy poco sobre dónde está ahora el cruce con el objetivo. La información llega con los
 * sondeos —uno de cada cinco— y con la subida del objetivo, que a su vez espera a la estimación.
 * Ponderar por recencia no cambia lo que se observa, solo cuánto pesa, y por eso deja el retraso
 * donde estaba y ensancha (b); aligerar el prior a la vez lo recorta hasta 22 y rompe (b)
 * (`AdaptiveConfig.recencyHalfLife`).
 *
 * Tampoco lo arregla hacer que el lazo explore (encargo 2b, 21-09-2026): la exploración y el
 * sondeo por racha alta de `AdaptiveConfig` (`exploreOnHighStreak`, `probeOnHighStreak`), medidos
 * con la rejilla de `GridSearch` sobre ventana 40 y vida media {ninguna, 16}, dejan (c) al 90 % en
 * 44 / 50 / 72 (explorar) y 44 / 71 / 73 (sondear) frente a 38 / 77 / 72 sin nada, y explorar sube
 * el salto de (b) en el estrecho al 10,2 %; con los dos, el sondeo devuelve el objetivo a la
 * sostenible y borra la exploración. Con el disparador en cada sesión ≥ 5/6 (`--sesiones-racha 1
 * --umbral-subida 0.83`) el retraso se queda en 35 / 36 / 41. 🟦 La hipótesis es la memoria de la
 * ventana, que tarda ~40 sesiones en olvidar las observaciones de antes del escalón, y lo medido
 * no la confirma: con el mismo disparador y vida media 16, 37 / 38 / 121. La vida media arrastra el
 * confundido del prior de peso fijo, que con menos peso efectivo pesa más en relación
 * (`AdaptiveConfig.recencyHalfLife`); sin él, con el prior a 1,5, la ventana 20 baja a 15 / 23 / 44
 * rompiendo (b) en los tres lectores y la vida media 16 se queda en 34 / 37 / 72. Los dos
 * mecanismos quedan apagados por la regla de la rejilla, y este test mide el motor de siempre; la
 * tabla entera está en el KDoc de `AdaptiveConfig.exploreOnHighStreak`.
 *
 * Ni «olvidar con motivo» (encargo 2c, 21-09-2026): el detector de cambio de
 * `AdaptiveConfig.changeDetection` —un CUSUM sobre los residuos de la ventana que, si pasa del
 * umbral, reajusta solo con lo posterior al cambio— no cumple ningún par más que el motor sin él en
 * la rejilla de `GridSearch` (*h* ∈ {3, 5, 8} × *m* ∈ {5, 10} × prior del reajuste × su peso, diez
 * y treinta semillas). Lo mejor que da en (c) es el estrecho con *h* = 3: 12 sesiones al 90 %, 6/10
 * por debajo de 6, rompiendo (b) en los tres lectores (30,9 / 39,4 / 300 %) con 7–8 falsas alarmas
 * por 100 sesiones estables; con un prior del reajuste más pesado y *h* = 8, (b) se salva y (c)
 * vuelve a donde estaba. Con las lecturas de este lazo, lo que frena la detección es la información
 * y no la memoria: leyendo a la sostenible, seis ítems distinguen el techo de antes del de después
 * del escalón con 0,161 / 0,031 / 0,008 nats por sesión en los tres lectores, y con este diseño de
 * lecturas —cuatro sesiones a la sostenible y, como mucho, un sondeo al 115 %— la aproximación
 * asintótica de Lorden para el retraso de **detección** da, con una falsa alarma cada 100 sesiones,
 * 14 / 129 / 396 sesiones. No es un límite de cualquier detector ni de (c): leyendo siempre al
 * 115 %, el estrecho bajaría a 4,6, a costa de leer al 58 % bruto (una de las salidas que docs/04
 * §6.5 deja abiertas tras la decisión del 23-09-2026), y (c) se mide sobre una banda, no sobre la
 * detección —sin detector, el techo bajo tiene semillas con retraso 0, 0 y 3—. Y la «detección»
 * que el detector consigue en el ancho
 * y el de techo bajo es sobre todo falsas alarmas: sin escalón salta una en el mismo plazo en el
 * 70–100 % de las realizaciones. El detector queda apagado; la tabla y las cuentas, en su KDoc.
 */
class SimulatorAcceptanceTest : StringSpec({

    val (evaluation, elapsed) = measureTimedValue {
        Evaluation.run(SimulationConfig(), CriteriaConfig(), ReaderProfiles.STANDARD, Scenarios.SESSIONS)
    }
    val verdicts = evaluation.verdicts.associateBy { it.profile.id }
    val criteria = evaluation.criteria

    fun convergence(v: ProfileVerdict) {
        val share = Fmt.pct(v.convergenceShare, 0)
        val quota = Fmt.pct(criteria.convergenceQuota, 0)
        val sessions = v.convergenceSessions.joinToString(" ") { it?.toString() ?: "nunca" }
        val errors = v.convergenceErrors.joinToString(" ") { Fmt.pct(it) }
        val sessionAtQuota = v.convergenceSessionAtQuota ?: "nunca"
        withClue(
            "(a) ${v.profile.id}: $share de las realizaciones con sesión de convergencia ≤ ${criteria.convergeBy} y " +
                "error ≤ ${Fmt.pct(criteria.tolerance, 0)} (al $quota: sesión $sessionAtQuota, " +
                "error ${Fmt.pct(v.convergenceAtQuota)}); por semilla, sesión $sessions · error $errors",
        ) {
            v.convergenceShare shouldBeGreaterThanOrEqual criteria.convergenceQuota
        }
    }

    fun oscillation(v: ProfileVerdict) = withClue(
        "(b) ${v.profile.id}: salto máximo ${Fmt.pct(v.worstJump)} > ${Fmt.pct(criteria.maxJump, 0)}; por semilla " +
            v.maxJumps.joinToString(" ") { Fmt.pct(it) },
    ) {
        v.worstJump shouldBeLessThanOrEqual criteria.maxJump
    }

    fun tracking(v: ProfileVerdict) = withClue(
        "(c) ${v.profile.id}: ${Fmt.pct(v.trackingShare, 0)} de las realizaciones con retraso < ${criteria.maxLag}" +
            " (al ${Fmt.pct(criteria.trackingQuota, 0)}: ${v.lagAtQuota ?: "nunca"}); por semilla " +
            v.lags.joinToString(" ") { it?.toString() ?: "nunca" },
    ) {
        v.trackingShare shouldBeGreaterThanOrEqual criteria.trackingQuota
    }

    "el escenario estándar corre en menos de 60 s" {
        withClue("3 lectores × 10 semillas × 3 escenarios × 200 sesiones tardaron $elapsed") {
            (elapsed < 60.seconds) shouldBe true
        }
    }

    "(a) estrecha: la sostenible converge a menos del 8 % en 25 sesiones" { convergence(verdicts.getValue("estrecha")) }

    "(b) estrecha: la sostenible no oscila más del 10 % entre sesiones consecutivas" {
        oscillation(verdicts.getValue("estrecha"))
    }

    // NO SE CUMPLE: 0/10 con retraso < 6; al 90 %, 38 sesiones. Se cumpliría con un tope de 72
    // sesiones de retraso al 90 % (la peor semilla), o con 21–23 con ventana 20 y sin vida media o
    // con vida media ≥ 8. Sobre la rampa del documento, informativo: 30 sesiones de retraso mediano.
    // Explorando por racha, 44; sondeando por racha, 44; con el disparador en cada sesión ≥ 5/6, 35.
    // Con el detector de cambio, 12 en el mejor caso (h = 3, m = 5), rompiendo (b) con un salto del
    // 30,9 %. Con estas lecturas, la aproximación de Lorden para la detección da 14 sesiones con una
    // falsa alarma cada 100, y 4,6 leyendo siempre al 115 %: aquí el límite lo pone la forma de leer.
    "(c) estrecha: sigue una deriva del +15 % con menos de 6 sesiones de retraso, medida sobre un escalón".config(
        enabled = false,
    ) {
        tracking(verdicts.getValue("estrecha"))
    }

    // NO SE CUMPLE: 5/10 (a tiempo 6/10, error dentro 6/10); al 90 %, sesión 67 y 12,7 %. Se
    // cumpliría con una tolerancia del 13 % y el plazo en la 67, o con el 8 % y las 25 sesiones en
    // el 50 % de las realizaciones. Está en la cota de información **para las lecturas que este
    // lazo hace**: 27 WPM de error típico con 240 ítems leídos en la sostenible, el 8,1 % de 329;
    // los mismos ítems leídos en w50 darían 16,5 WPM, el 5 %.
    "(a) ancha: la sostenible converge a menos del 8 % en 25 sesiones".config(enabled = false) {
        convergence(verdicts.getValue("ancha"))
    }

    "(b) ancha: la sostenible no oscila más del 10 % entre sesiones consecutivas" {
        oscillation(verdicts.getValue("ancha"))
    }

    // NO SE CUMPLE: 2/10; al 90 %, 77 sesiones. Rampa: 36 de retraso mediano. Explorando por racha,
    // 50; sondeando, 71; con el disparador en cada sesión ≥ 5/6, 36; con el detector de cambio, 62 en
    // el mejor caso, rompiendo (b). Con estas lecturas, la aproximación de Lorden para la detección
    // da 129 sesiones con una falsa alarma cada 100 (84 leyendo siempre al 115 %).
    "(c) ancha: sigue una deriva del +15 % con menos de 6 sesiones de retraso, medida sobre un escalón".config(
        enabled = false,
    ) {
        tracking(verdicts.getValue("ancha"))
    }

    // NO SE CUMPLE: 1/10 (a tiempo 3/10, error dentro 2/10); al 90 %, sesión 99 y 27,6 %. Cota de
    // información leyendo en la sostenible: 26 WPM, el 14 % de 189, porque con el objetivo a 0,05
    // de la asíntota la curva es casi plana en el cruce; en w50 serían 8 WPM, el 4 %.
    "(a) techo bajo: la sostenible converge a menos del 8 % en 25 sesiones".config(enabled = false) {
        convergence(verdicts.getValue("techo-bajo"))
    }

    // NO SE CUMPLE: salto máximo 18,1 %. Se cumpliría con un tope del 19 %.
    "(b) techo bajo: la sostenible no oscila más del 10 % entre sesiones consecutivas".config(enabled = false) {
        oscillation(verdicts.getValue("techo-bajo"))
    }

    // NO SE CUMPLE: 3/10; al 90 %, 72 sesiones. Rampa: 63 de retraso mediano. Explorando o sondeando
    // por racha, 72–73; con el disparador en cada sesión ≥ 5/6, 41; con el detector de cambio, 51 en
    // el mejor caso, sin arreglar (b). Con estas lecturas, la aproximación de Lorden para la detección
    // da 396 sesiones con una falsa alarma cada 100 (186 leyendo siempre al 115 %), y aun así hay
    // semillas con retraso 0, 0 y 3: (c) se mide sobre una banda, no sobre la detección.
    "(c) techo bajo: sigue una deriva del +15 % con menos de 6 sesiones de retraso, medida sobre un escalón".config(
        enabled = false,
    ) {
        tracking(verdicts.getValue("techo-bajo"))
    }

    "el escalón de (c) es el mismo en los tres lectores: la sostenible verdadera sube justo el 15 %" {
        // Es la precondición de comparar retrasos entre lectores: antes w50 × 1,15 daba escalones
        // del 17 %, 23 % y 24 %.
        evaluation.step.forEach { run ->
            val before = run.rows[Scenarios.STEP_AT - 2].truth
            val after = run.rows[Scenarios.STEP_AT - 1].truth
            withClue("${run.profile.id}, semilla ${run.seed}: $before → $after") {
                (after / before) shouldBe (1.15 plusOrMinus 1e-9)
            }
        }
    }

    "los niveles se desbloquean todos en 200 sesiones, en todas las realizaciones" {
        // El informe secundario (docs/07 §6): el choque de diseño no bloquea a nadie, solo tarda.
        evaluation.levelMedians.forEach { m ->
            withClue("nivel ${m.level}: ${m.reached} de ${m.total} realizaciones lo desbloquean") {
                m.reached shouldBe m.total
            }
        }
    }
})
