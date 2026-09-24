package app.lectio.engine.drills

import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.stimulus.AnswerFormat
import app.lectio.engine.drills.stimulus.AnswerSpec
import app.lectio.engine.drills.stimulus.WordPool
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.engine.drills.trial.TrialTiming
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/** Lo que comparten los tests del motor de ejercicios. */
object Fixtures {
    /**
     * Palabras corrientes del español, de 3 a 10 letras, con tildes y eñes: un conjunto pequeño como
     * los que dará la lista de frecuencias. Lleva a propósito formas que el conjunto descarta —con
     * mayúscula, con cifra, con guion, repetidas— para comprobar que no llegan a los estímulos.
     */
    val SPANISH: List<String> = (
        "sol mar luz pan voz red pez paz ley rey mes fin gas sal tos sur col mil cal bar " +
            "té ojo oro uva ave año día río tía mío pie sed " +
            "casa mesa silla perro gato libro mano lado vida agua tren nube hoja rosa lago " +
            "piso roca pato lobo nido caja vaso copa mapa nota idea cena hilo foco dedo " +
            "cama boca paso nave peso vino baño niño leña caña " +
            "árbol mujer calle papel noche playa campo fuego tarde carta plaza verde cielo " +
            "fruta perla pluma silla barco ruido suelo madre padre tigre joven fecha banco " +
            "puerta camino jardín ventana ciudad bosque tiempo cuerpo pueblo sonido orilla " +
            "música lámpara montaña ciencia escuela familia palabra camisa pájaro espejo " +
            "cuchara pintura teatro mañana brújula página número " +
            "hermano ventana caballo tortuga sombrero pequeño armario mercado bandera " +
            "pantalla invierno escalera mariposa elefante zapatero montañas " +
            "biblioteca naturaleza " +
            "Madrid 2026 medio-día casa perro árbol"
        ).split(" ").filter { it.isNotBlank() }

    val POOL = WordPool("es-prueba-v1", SPANISH)

    /** Un móvil corriente: 1080 px a 420 ppp (65 mm), a 35 cm, con 24 px de margen y 40 px por carácter. */
    val PHONE = FieldGeometry(
        pxPerMm = FieldGeometry.pxPerMmFromDpi(420.0),
        eyeDistanceCm = 35.0,
        widthPx = 1_080,
        marginPx = 24,
        charWidthPx = 40.0,
    )

    const val START = 5_000_000_000L

    fun frameNanosOf(hz: Int): Long = 1_000_000_000L / hz

    /**
     * Presenta [trial] en un display simulado cuyo fotograma k llega en [frameTime] y devuelve lo
     * que midió; con vsync perfecto por defecto.
     */
    fun present(
        trial: DrillTrial,
        frameTime: (Long) -> Long = { k -> START + k * trial.timeline.frameNanos },
    ): Pair<TrialRun, TrialTiming> {
        val run = trial.newRun()
        var k = 0L
        while (run.onFrame(frameTime(k)) >= 0) k++
        return run to run.evaluate()
    }

    /** Una respuesta equivocada a [answer], la que daría quien se confunde. */
    fun wrongAnswer(answer: AnswerSpec): String = when (answer.format) {
        AnswerFormat.CHOICE, AnswerFormat.POSITION -> answer.options.first { it != answer.expected }
        AnswerFormat.TYPED -> answer.expected.dropLast(1) + if (answer.expected.last() == '0') "1" else "0"
        AnswerFormat.MULTI_CHOICE -> {
            val chosen = answer.expected.split(AnswerSpec.SEPARATOR)
            val swapped = chosen.drop(1) + answer.options.first { it !in chosen }
            answer.encodeSelection(swapped)
        }
    }
}

/**
 * Un observador simulado de curva conocida: `P(x) = γ + (1 − γ − λ)·F(x)`, con el azar γ de cada
 * pregunta (1/4 con cuatro opciones, 0 al teclear…) y un lapsus λ. [F] crece con la facilidad.
 */
class Observer(
    private val lapse: Double = 0.03,
    private val random: Random,
    private val ease: (Double) -> Double,
) {
    fun probability(
        parameter: Double,
        guess: Double,
    ): Double = guess + (1 - guess - lapse) * ease(parameter)

    /** La respuesta a [trial]: la correcta con probabilidad P, si no una equivocada. */
    fun answer(trial: DrillTrial): String {
        val p = probability(trial.parameterValue, trial.answer.guessRate)
        return if (random.nextDouble() < p) trial.answer.expected else Fixtures.wrongAnswer(trial.answer)
    }

    companion object {
        /**
         * Una Weibull sobre la exposición en ms: `F(t) = 1 − exp(−(t/α)^β)`; el parámetro son
         * fotogramas de [frameNanos].
         */
        fun weibullFrames(
            alphaMillis: Double,
            beta: Double,
            frameNanos: Long,
        ): (Double) -> Double = { frames ->
            val millis = frames * frameNanos / 1e6
            1 - exp(-(millis / alphaMillis).pow(beta))
        }

        /** Una logística que baja con el parámetro (más cifras, más grados…): `1/(1 + e^((x − μ)/σ))`. */
        fun decreasing(
            mu: Double,
            sigma: Double,
        ): (Double) -> Double = { x -> 1 / (1 + exp((x - mu) / sigma)) }

        /** El valor de F que da una tasa de 0,80 con azar γ y lapsus λ. */
        fun easeAt80(
            guess: Double,
            lapse: Double,
        ): Double = (0.8 - guess) / (1 - guess - lapse)

        /** Los fotogramas en que la Weibull da la tasa de 0,80. */
        fun weibullThresholdFrames(
            alphaMillis: Double,
            beta: Double,
            frameNanos: Long,
            guess: Double,
            lapse: Double,
        ): Double {
            val f = easeAt80(guess, lapse)
            return alphaMillis * (-ln(1 - f)).pow(1 / beta) * 1e6 / frameNanos
        }

        /** Dónde la logística decreciente da la tasa de 0,80. */
        fun decreasingThreshold(
            mu: Double,
            sigma: Double,
            guess: Double,
            lapse: Double,
        ): Double = mu + sigma * ln(1 / easeAt80(guess, lapse) - 1)

        /** Una logística decreciente cuyo 80 % cae en [x80], con azar [guess] y lapsus [lapse]. */
        fun decreasingAt(
            x80: Double,
            sigma: Double,
            guess: Double,
            lapse: Double = 0.03,
        ): (Double) -> Double = decreasing(x80 - decreasingThreshold(0.0, sigma, guess, lapse), sigma)

        /** Una Weibull sobre los ms cuyo 80 % cae en [x80Frames] fotogramas de [frameNanos]. */
        fun weibullAtFrames(
            x80Frames: Double,
            beta: Double,
            frameNanos: Long,
            guess: Double,
            lapse: Double = 0.03,
        ): (Double) -> Double =
            weibullFrames(x80Frames / weibullThresholdFrames(1.0, beta, frameNanos, guess, lapse), beta, frameNanos)
    }
}
