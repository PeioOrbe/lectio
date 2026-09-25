package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.random.Random

/**
 * La curva de docs/04 §6.2: el golden del documento en las dos escalas, la robustez del ajuste y
 * la recuperación de una logística conocida con el ruido de seis ítems por bloque.
 */
class PsychometricFitTest : StringSpec({

    val config = AdaptiveConfig()

    // El golden de docs/04 §6.2 es el ajuste por mínimos cuadrados a secas: sin prior y con las
    // cinco sesiones pesando igual. La vida media es un parámetro del motor, no del documento, y
    // aquí se apaga explícitamente para que el golden no dependa del valor por defecto.
    val sinPrior = config.copy(priorWeight = 0.0, recencyHalfLife = null)
    val items = 6.0

    /** La tabla de docs/04 §6.2, en la escala que se pida. */
    fun tabla(vararg comprensiones: Double): List<Observation> =
        listOf(350.0, 370.0, 390.0, 410.0, 430.0).zip(comprensiones.toList()) { w, c -> Observation(w, c, items) }

    val corregida = tabla(0.92, 0.9067, 0.88, 0.84, 0.7467)
    val bruta = tabla(0.94, 0.93, 0.91, 0.88, 0.81)

    "el golden del documento sobre la corregida: A = 0,927, w50 = 466, s = 25,2" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        fit.asymptote shouldBe (0.927 plusOrMinus 0.003)
        fit.w50 shouldBe (465.9 plusOrMinus 1.0)
        fit.slope shouldBe (25.18 plusOrMinus 0.3)
    }

    "y sus predicciones: 0,918 · 0,907 · 0,884 · 0,836 · 0,748" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        listOf(0.918, 0.907, 0.884, 0.836, 0.748).forEachIndexed { i, esperada ->
            fit.predict(corregida[i].wpm) shouldBe (esperada plusOrMinus 0.002)
        }
    }

    "objetivo 0,85 bruto (0,80 corregido) → 420 WPM sostenibles; 0,80 bruto (0,733) → 432" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        fit.sustainableWpm(corrected(0.85, 4)) shouldBe (420.0 plusOrMinus 1.0)
        fit.sustainableWpm(corrected(0.80, 4)) shouldBe (432.0 plusOrMinus 1.0)
    }

    "sobre la bruta salen otros parámetros y la misma velocidad sostenible" {
        // La transformación por azar es afín y la logística la absorbe casi entera (docs/04 §6.2):
        // lo que cambia es la interpretación de A, no la velocidad.
        val fit = PsychometricFit.fit(bruta, config.prior, sinPrior)

        fit.asymptote shouldBe (0.946 plusOrMinus 0.003)
        fit.w50 shouldBe (477.1 plusOrMinus 1.0)
        fit.slope shouldBe (26.4 plusOrMinus 0.3)
        fit.sustainableWpm(0.85) shouldBe (420.0 plusOrMinus 1.0)
    }

    "el resultado no depende del peso común de las observaciones" {
        val conPesoUno = PsychometricFit.fit(corregida.map { it.copy(weight = 1.0) }, config.prior, sinPrior)
        val conPesoSeis = PsychometricFit.fit(corregida, config.prior, sinPrior)

        conPesoUno.w50 shouldBe (conPesoSeis.w50 plusOrMinus 0.01)
        conPesoUno.slope shouldBe (conPesoSeis.slope plusOrMinus 0.01)
    }

    "sin observaciones, la curva es el prior" {
        val fit = PsychometricFit.fit(emptyList(), config.prior, config)

        fit.params shouldBe config.prior
        fit.observationCount shouldBe 0
        fit.fitConfidence shouldBe 0.0
    }

    "con todas las observaciones al mismo WPM, el prior sostiene w50 y s" {
        // Los datos solo dicen cuánto se entiende a 400: eso fija una combinación de los tres
        // parámetros, y las otras dos direcciones las sujeta el prior, cada una dentro de su escala.
        val mismoWpm = List(10) { Observation(400.0, 0.7 + 0.02 * (it % 3), items) }

        val fit = PsychometricFit.fit(mismoWpm, config.prior, config)
        fit.predict(400.0) shouldBe (0.72 plusOrMinus 0.05)
        fit.w50 shouldBe (config.prior.w50 plusOrMinus config.priorScale.w50)
        fit.slope shouldBe (config.prior.slope plusOrMinus config.priorScale.slope)
        fit.sustainableWpmError(corrected(0.85, 4)) shouldBeLessThan PsychometricFit.MAX_ERROR
    }

    "sin prior y con datos degenerados no hay NaN ni infinito, y el error sale al tope" {
        val mismoWpm = List(6) { Observation(400.0, 0.8, items) }

        val fit = PsychometricFit.fit(mismoWpm, config.prior, sinPrior)
        fit.params.let { (it.asymptote.isFinite() && it.w50.isFinite() && it.slope.isFinite()) shouldBe true }
        fit.sustainableWpm(0.5).isFinite() shouldBe true
        withClue("sin prior, una sola velocidad no determina la curva: el error no puede fingir que sí") {
            fit.sustainableWpmError(0.5) shouldBe PsychometricFit.MAX_ERROR
        }
    }

    "un objetivo por encima de la asíntota no se sostiene a ninguna velocidad: 0, y sin error" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        fit.sustainableWpm(0.95) shouldBe 0.0
        fit.sustainableWpmError(0.95) shouldBe 0.0
    }

    "una velocidad sostenible negativa es 0, con la misma lectura: no hay velocidad" {
        // A apenas por encima del objetivo y una transición ancha: con A = 0,81, w50 = 300 y
        // s = 100, `300 + 100 · ln(0,81/0,80 − 1)` son −138 WPM. La curva se recupera de once
        // lecturas sin ruido entre 100 y 600: el 0 tiene que salir de un ajuste y no de unos
        // parámetros puestos a mano, que es lo que `curveOnly` admitiría.
        val ancha = CurveParams(0.81, 300.0, 100.0)
        val obs = List(11) { 100.0 + 50.0 * it }.map { Observation(it, CurveSolver.predict(ancha, it), items) }

        val fit = PsychometricFit.fit(obs, config.prior, sinPrior)
        withClue("recuperada ${fit.params}") {
            fit.asymptote shouldBe (0.81 plusOrMinus 0.005)
            fit.w50 shouldBe (300.0 plusOrMinus 3.0)
            fit.slope shouldBe (100.0 plusOrMinus 3.0)
        }
        fit.sustainableWpm(0.80) shouldBe 0.0
        fit.sustainableWpmError(0.80) shouldBe 0.0
    }

    "el error típico de la velocidad sostenible es finito, positivo y del orden de decenas de WPM" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        val error = fit.sustainableWpmError(corrected(0.85, 4))
        withClue("con cinco sesiones sintéticas, sin el suelo de ruido saldría «±2», que es mentira") {
            error shouldBeGreaterThan 5.0
            error shouldBeLessThan 200.0
        }
    }

    "la confianza sube con las observaciones y vale 0,5 cuando la curva empieza a gobernar" {
        val ocho = List(8) { Observation(300.0 + 20 * it, 0.9 - 0.03 * it, items) }

        PsychometricFit.fit(ocho, config.prior, config).fitConfidence shouldBe (0.5 plusOrMinus 1e-9)
        PsychometricFit.fit(ocho.take(4), config.prior, config).fitConfidence shouldBeLessThan 0.5
        PsychometricFit.fit(ocho + ocho, config.prior, config).fitConfidence shouldBeGreaterThan 0.5
    }

    "los parámetros nunca salen de sus recortes, se le dé lo que se le dé" {
        checkAll(
            PropTestConfig(iterations = 60),
            Arb.int(1..12),
            Arb.double(0.0, 1.0),
        ) { n, level ->
            val obs = List(n) { Observation(50.0 + 300.0 * it, level, items) }
            val fit = PsychometricFit.fit(obs, config.prior, sinPrior)
            (fit.asymptote in CurveSolver.BOUNDS[0]) shouldBe true
            (fit.w50 in CurveSolver.BOUNDS[1]) shouldBe true
            (fit.slope in CurveSolver.BOUNDS[2]) shouldBe true
            fit.sustainableWpmError(0.8).isFinite() shouldBe true
        }
    }

    "la curva recupera w50 dentro del 8 % en la mayoría de las tiradas, no en todas" {
        // Cada observación es un bloque de seis ítems: se acierta cada uno con la probabilidad bruta
        // 0,25 + 0,75·C(w) y se corrige por azar, que es el ruido real de la app (docs/04 §6.1).
        // Los parámetros verdaderos salen de enteros: el reductor de `Arb.double` se sale del rango.
        //
        // **Por qué esto cuenta fallos en vez de exigir que no haya ninguno.** La semilla de los
        // tests de propiedad la fija el proyecto entero, no este fichero: `lectio.jvm.engine` pone
        // `kotest.proptest.default.seed = 20260918`, así que estas cuarenta curvas son siempre las
        // mismas y con ellas la afirmación «dentro del 8 %» se cumple. **Con otra semilla no.** Se
        // comprobó en la fase 7 sorteando otra tanda: aparecen tiradas cuyo w50 no se recupera al
        // 8 %, sobre todo con la transición ancha (`s` cerca de 80), donde la curva es plana y w50
        // queda mal determinado.
        //
        // Es decir: el 8 % **no es una propiedad del ajuste, es una propiedad de estas cuarenta
        // curvas**. Lo que hay debajo es el límite de información que docs/04 §6.5 ya escribió al
        // aceptar tres pares de nueve criterios: con seis ítems por observación no da para más. Un
        // test que lo exigiera de todas las tiradas prometería algo que el ajuste no cumple, y
        // subir el umbral hasta que pasara sería ajustar el test al código, que
        // `.claude/rules/tests.md` prohíbe. Así que se cuenta y se acota.
        //
        // El tope es una **cota, no una medida**: con la semilla del proyecto puede que no falle
        // ninguna. Por eso el mensaje imprime la cifra real, que es de donde tiene que salir el
        // número la próxima vez que se toque.
        val errores = mutableListOf<Double>()
        checkAll(
            PropTestConfig(iterations = 40),
            Arb.int(85..98).map { it / 100.0 },
            Arb.int(380..620).map { it.toDouble() },
            Arb.int(30..80).map { it.toDouble() },
            Arb.int(25..40),
            Arb.int(1..100_000),
        ) { a, w50, s, n, seed ->
            val verdadera = CurveParams(a, w50, s)
            val random = Random(seed)
            val obs = List(n) {
                val wpm = w50 - 3 * s + random.nextDouble() * 4.5 * s
                val p = 0.25 + 0.75 * CurveSolver.predict(verdadera, wpm)
                val aciertos = (1..items.toInt()).count { random.nextDouble() < p }
                Observation(wpm, corrected(aciertos / items, 4), items)
            }
            val fit = PsychometricFit.fit(obs, config.prior, config)
            errores += abs(fit.w50 - w50) / w50
        }

        val fallan = errores.count { it >= 0.08 }
        val peor = errores.maxOrNull() ?: 0.0
        withClue("de ${errores.size} tiradas fallan $fallan; el peor error relativo es $peor") {
            (fallan <= MAX_TIRADAS_SIN_RECUPERAR) shouldBe true
        }
    }

    "el ajuste es determinista: las mismas observaciones dan los mismos parámetros" {
        val a = PsychometricFit.fit(corregida, config.prior, config)
        val b = PsychometricFit.fit(corregida, config.prior, config)

        a.params shouldBe b.params
        a.sustainableWpmError(0.8) shouldBe b.sustainableWpmError(0.8)
        a.predictError(400.0) shouldBe b.predictError(400.0)
    }

    "sin vida media, todos los factores valen 1 y el orden de las observaciones no cambia el ajuste" {
        PsychometricFit.recencyFactors(5, null).toList() shouldBe List(5) { 1.0 }

        val sinVidaMedia = config.copy(recencyHalfLife = null)
        val enOrden = PsychometricFit.fit(corregida, config.prior, sinVidaMedia)
        val alReves = PsychometricFit.fit(corregida.reversed(), config.prior, sinVidaMedia)
        enOrden.w50 shouldBe (alReves.w50 plusOrMinus 1e-6)

        // Con vida media el orden sí importa: la última observación es la que más pesa.
        val conVidaMedia = config.copy(recencyHalfLife = 2)
        val ultimaLenta = PsychometricFit.fit(corregida.reversed(), config.prior, conVidaMedia)
        val ultimaRapida = PsychometricFit.fit(corregida, config.prior, conVidaMedia)
        abs(ultimaLenta.w50 - ultimaRapida.w50) shouldBeGreaterThan 1e-3
    }

    "los factores de recencia: la última pesa 1, a una vida media la mitad, a dos un cuarto" {
        val factores = PsychometricFit.recencyFactors(9, 4)

        factores[8] shouldBe 1.0
        factores[4] shouldBe (0.5 plusOrMinus 1e-12)
        factores[0] shouldBe (0.25 plusOrMinus 1e-12)
    }

    "los factores están en (0, 1] y nunca decrecen hacia la observación más reciente" {
        checkAll(PropTestConfig(iterations = 60), Arb.int(1..60), Arb.int(1..40)) { n, halfLife ->
            val factores = PsychometricFit.recencyFactors(n, halfLife)
            factores.all { it > 0.0 && it <= 1.0 } shouldBe true
            factores.toList().zipWithNext().all { (older, newer) -> newer >= older } shouldBe true
            factores.last() shouldBe 1.0
        }
    }

    "con vida media, tras un cambio de curva el ajuste se acerca a la nueva más que con pesos iguales" {
        // Veinte lecturas de una curva y veinte de la misma con el codo 70 WPM más arriba, sin
        // ruido: con pesos iguales el ajuste se queda entre las dos; con vida media de seis, las
        // últimas mandan y el codo ajustado está más cerca del nuevo. Es lo que el criterio (c) de
        // docs/04 §6.5 le pide al motor.
        val antes = CurveParams(0.92, 450.0, 40.0)
        val despues = antes.copy(w50 = 520.0)
        val wpms = List(20) { 330.0 + 10.0 * it }
        val obs = wpms.map { Observation(it, CurveSolver.predict(antes, it), items) } +
            wpms.map { Observation(it, CurveSolver.predict(despues, it), items) }

        val iguales = PsychometricFit.fit(obs, config.prior, config.copy(recencyHalfLife = null))
        val recientes = PsychometricFit.fit(obs, config.prior, config.copy(recencyHalfLife = 6))

        withClue("pesos iguales ${iguales.params}, vida media 6 ${recientes.params}") {
            abs(recientes.w50 - despues.w50) shouldBeLessThan abs(iguales.w50 - despues.w50)
            abs(recientes.w50 - despues.w50) shouldBeLessThan 20.0
        }
    }

    "con vida media la banda de error no se estrecha: olvidar es tener menos información" {
        val curva = CurveParams(0.92, 450.0, 40.0)
        val obs = List(30) { 330.0 + 6.0 * it }.map { Observation(it, CurveSolver.predict(curva, it), items) }

        val iguales = PsychometricFit.fit(obs, config.prior, config.copy(recencyHalfLife = null))
        val recientes = PsychometricFit.fit(obs, config.prior, config.copy(recencyHalfLife = 8))

        recientes.sustainableWpmError(0.8) shouldBeGreaterThan iguales.sustainableWpmError(0.8) - 1e-9
        recientes.observationCount shouldBe iguales.observationCount
    }

    // La banda de confianza de la curva (docs/07 §8.1, docs/10 §125b): `predictError`, el método
    // delta sobre la misma covarianza que el «±» de la velocidad sostenible, pero en vertical.

    "la banda del documento: ±0,092 donde la nube pesa más y ±0,156 en la última sesión" {
        // Los cinco valores salen del ajuste golden de docs/04 §6.2 (A = 0,9274, w50 = 465,9,
        // s = 25,19) con σ² en su suelo de ruido, 0,15. No se mueven ni 0,0005 aunque los
        // parámetros se desplacen todo lo que la tolerancia del golden de arriba permite
        // (w50 ±1, s ±0,3), así que el literal es del ajuste y no del último dígito del solver.
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        listOf(0.1301, 0.0917, 0.0999, 0.1240, 0.1560).forEachIndexed { i, esperado ->
            withClue("a ${corregida[i].wpm} WPM") {
                fit.predictError(corregida[i].wpm) shouldBe (esperado plusOrMinus 0.002)
            }
        }
    }

    "la banda es finita y positiva en todo el rango del lector, de 60 a 900 WPM" {
        // El rango entero: el mínimo se puede bajar a 60 en Ajustes y el tope del lector es 900.
        // Fuera de la franja donde el tope muerde —unos 463–520 WPM, el test de abajo—, la banda es
        // un número y no «no se sabe», así que aquí se comprueba estricta contra el tope: con la
        // holgura de antes, un `coerceAtMost` que siempre devuelve el tope pasaría igual.
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        listOf(60.0, 150.0, 250.0, 350.0, 450.0, 550.0, 600.0, 700.0, 900.0).forEach { wpm ->
            val error = fit.predictError(wpm)
            withClue("a $wpm WPM la banda es $error") {
                error.isFinite() shouldBe true
                error shouldBeGreaterThan 0.0
                error shouldBeLessThan PsychometricFit.MAX_PREDICT_ERROR
            }
        }
    }

    "la banda se ensancha al alejarse de la nube de observaciones, a los dos lados" {
        // Las cinco sesiones van de 350 a 430 y la banda es más estrecha hacia 378, donde la nube
        // pesa más; hacia fuera crece, en las dos direcciones.
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        val haciaLaIzquierda = listOf(370.0, 330.0, 280.0, 200.0).map(fit::predictError)
        val haciaLaDerecha = listOf(390.0, 410.0, 430.0, 450.0).map(fit::predictError)

        withClue("hacia la izquierda $haciaLaIzquierda") {
            haciaLaIzquierda.zipWithNext().all { (dentro, fuera) -> fuera > dentro } shouldBe true
        }
        withClue("hacia la derecha $haciaLaDerecha") {
            haciaLaDerecha.zipWithNext().all { (dentro, fuera) -> fuera > dentro } shouldBe true
        }
    }

    "unas decenas de WPM por encima de la última sesión la banda ya ocupa la escala entera" {
        // Se lee «no se sabe», que es lo que hay a velocidades donde no se ha leído: el codo
        // ajustado cae en 466 y la última observación es de 430.
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        fit.predictError(430.0) shouldBeLessThan 0.2
        fit.predictError(470.0) shouldBe PsychometricFit.MAX_PREDICT_ERROR
        fit.predictError(500.0) shouldBe PsychometricFit.MAX_PREDICT_ERROR
    }

    "muy por encima del codo la banda se cierra sola, y eso es el modelo, no una medida" {
        // `C(w) → 0` para cualquier terna, así que el gradiente se anula y la banda con él. Queda
        // como test para que esa estrechez no se lea nunca como precisión: a 800 WPM no ha leído
        // nadie. El KDoc de `predictError` lo dice, y el gráfico no dibuja hasta ahí.
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        fit.predict(800.0) shouldBeLessThan 0.001
        withClue("la banda a 800 no es más fiable que la de 390: es la rigidez de la logística") {
            fit.predictError(800.0) shouldBeLessThan fit.predictError(390.0)
        }
    }

    "la banda vertical es la horizontal por la pendiente: las dos salen de la misma covarianza" {
        // En la velocidad sostenible de un objetivo, el gradiente de `C(w)` y el de `w(objetivo)`
        // respecto a (A, w50, s) son proporcionales con factor `|C'(w)| = A·g(1−g)/s`, porque
        // `g(w*) = objetivo/A` y `u(w*) = ln(A/objetivo − 1)`. Es una identidad, no una
        // aproximación: `predictError(w*) = |C'(w*)| · sustainableWpmError(objetivo)`.
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)

        listOf(corrected(0.85, 4), corrected(0.80, 4)).forEach { objetivo ->
            val sostenible = fit.sustainableWpm(objetivo)
            val g = CurveSolver.logistic((sostenible - fit.w50) / fit.slope)
            val pendiente = fit.asymptote * g * (1.0 - g) / fit.slope
            val esperado = pendiente * fit.sustainableWpmError(objetivo)

            withClue("objetivo $objetivo, sostenible $sostenible, pendiente $pendiente") {
                fit.predict(sostenible) shouldBe (objetivo plusOrMinus 1e-9)
                fit.predictError(sostenible) shouldBe (esperado plusOrMinus 1e-9)
            }
        }
    }

    "sin prior y con datos degenerados la banda de la curva también sale al tope" {
        val mismoWpm = List(6) { Observation(400.0, 0.8, items) }

        val fit = PsychometricFit.fit(mismoWpm, config.prior, sinPrior)
        withClue("una sola velocidad no determina la curva: la banda no puede fingir que sí") {
            fit.predictError(400.0) shouldBe PsychometricFit.MAX_PREDICT_ERROR
            fit.predictError(600.0) shouldBe PsychometricFit.MAX_PREDICT_ERROR
        }
    }

    "sin observaciones la banda es la del prior: ancha, y desde luego no ±0" {
        val fit = PsychometricFit.fit(emptyList(), config.prior, config)

        withClue("el prior es una creencia, no una medida, y la banda tiene que decirlo") {
            fit.predictError(config.prior.w50) shouldBeGreaterThan 0.1
        }
    }

    "con más observaciones la banda se estrecha en la zona donde se leyó" {
        val curva = CurveParams(0.92, 450.0, 40.0)
        val wpms = listOf(380.0, 400.0, 420.0, 440.0, 460.0)
        fun bloques(velocidades: List<Double>) =
            velocidades.map { Observation(it, CurveSolver.predict(curva, it), items) }

        val pocas = PsychometricFit.fit(bloques(wpms), config.prior, config)
        val muchas = PsychometricFit.fit(bloques(List(20) { 380.0 + 5.0 * it }), config.prior, config)

        wpms.forEach { wpm ->
            withClue("a $wpm WPM: cinco bloques ${pocas.predictError(wpm)}, veinte ${muchas.predictError(wpm)}") {
                muchas.predictError(wpm) shouldBeLessThan pocas.predictError(wpm)
            }
        }
    }

    // Reconstruir desde el estado guardado (docs/10 §125b): `adaptive_state` congela la terna y no
    // la covarianza, así que la curva se recupera entera y la banda no existe.

    "la curva reconstruida desde el estado predice lo mismo que el ajuste del que salió" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)
        val guardada = PsychometricFit.curveOnly(fit.params, fit.observationCount, fit.fitConfidence)

        guardada.params shouldBe fit.params
        guardada.observationCount shouldBe fit.observationCount
        guardada.fitConfidence shouldBe fit.fitConfidence
        listOf(60.0, 350.0, 430.0, 466.0, 900.0).forEach { wpm ->
            withClue("a $wpm WPM") { guardada.predict(wpm) shouldBe fit.predict(wpm) }
        }
        guardada.sustainableWpm(corrected(0.85, 4)) shouldBe fit.sustainableWpm(corrected(0.85, 4))
    }

    "la curva reconstruida no trae banda y lo dice, en vez de fingir una" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)
        val guardada = PsychometricFit.curveOnly(fit.params, fit.observationCount, fit.fitConfidence)

        fit.hasErrorBand shouldBe true
        guardada.hasErrorBand shouldBe false
        withClue("sin la covarianza guardada no hay banda: el tope es «no se sabe», no un ± estrecho") {
            guardada.predictError(390.0) shouldBe PsychometricFit.MAX_PREDICT_ERROR
            guardada.sustainableWpmError(corrected(0.85, 4)) shouldBe PsychometricFit.MAX_ERROR
        }
    }

    "pero sin banda tampoco inventa una donde no hay velocidad: el objetivo inalcanzable sigue en 0" {
        val fit = PsychometricFit.fit(corregida, config.prior, sinPrior)
        val guardada = PsychometricFit.curveOnly(fit.params, fit.observationCount, fit.fitConfidence)

        // 0,95 queda por encima de la asíntota (0,927), así que no hay velocidad de la que dar el
        // error y el 0 sale antes de mirar la covarianza, la haya o no. `hasErrorBand` en `false`
        // no significa que `sustainableWpmError` valga siempre el tope, y ese 0 no es un «±0».
        guardada.sustainableWpm(0.95) shouldBe 0.0
        guardada.sustainableWpmError(0.95) shouldBe 0.0
        guardada.sustainableWpmError(0.95) shouldBe fit.sustainableWpmError(0.95)
    }

    "un ajuste singular tampoco tiene banda, y se pregunta por el mismo sitio" {
        val mismoWpm = List(6) { Observation(400.0, 0.8, items) }

        PsychometricFit.fit(mismoWpm, config.prior, sinPrior).hasErrorBand shouldBe false
    }

    "la curva reconstruida rechaza un recuento negativo o una confianza fuera de 0..1" {
        val params = CurveParams(0.92, 450.0, 90.0)

        shouldThrow<IllegalArgumentException> { PsychometricFit.curveOnly(params, -1, 0.5) }
        shouldThrow<IllegalArgumentException> { PsychometricFit.curveOnly(params, 3, 1.5) }
    }

    "la banda nunca es negativa, ni NaN, ni más ancha que la escala de comprensión" {
        checkAll(
            PropTestConfig(iterations = 60),
            Arb.int(1..12),
            Arb.double(0.0, 1.0),
            Arb.int(60..900),
        ) { n, level, wpm ->
            val obs = List(n) { Observation(50.0 + 300.0 * it, level, items) }
            val fit = PsychometricFit.fit(obs, config.prior, sinPrior)
            val error = fit.predictError(wpm.toDouble())
            error.isFinite() shouldBe true
            (error >= 0.0 && error <= PsychometricFit.MAX_PREDICT_ERROR) shouldBe true
        }
    }
})

/**
 * Cuántas de las cuarenta tiradas pueden no recuperar w50 dentro del 8 %.
 *
 * Una décima parte. Es una **cota puesta a mano**, no una tasa medida: con la semilla que fija el
 * proyecto (`kotest.proptest.default.seed`) puede que no falle ninguna, y lo que se sabe es que con
 * otra semilla sí fallan. El recuento sale **solo cuando el test falla**, que es cuando hace falta:
 * va en el `withClue` del aserto, así que una pasada verde no lo imprime. Si alguna vez hay que
 * afinar el número sin esperar a un fallo, hay que sacarlo a un `println` a propósito.
 */
private const val MAX_TIRADAS_SIN_RECUPERAR = 4
