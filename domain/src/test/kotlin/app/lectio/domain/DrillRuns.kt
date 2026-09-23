package app.lectio.domain

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.DrillPassResult
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.stimulus.AnswerFormat
import app.lectio.engine.drills.stimulus.AnswerSpec
import app.lectio.engine.drills.stimulus.WordPool
import app.lectio.engine.drills.trial.TrialRun

/** Pasadas de verdad del motor de ejercicios, presentadas con vsync perfecto, para los tests del dominio. */
object DrillRuns {
    const val FRAME_NANOS = 16_666_666L
    private const val START = 7_000_000_000L

    val WORDS = WordPool(
        "es-prueba-dominio-v1",
        (
            "sol mar luz pan voz red pez paz ley rey mes fin gas sal sur col mil cal bar ojo oro uva ave " +
                "casa mesa silla perro gato libro mano lado vida agua tren nube hoja rosa lago piso roca pato " +
                "lobo nido caja vaso copa mapa nota idea cena hilo foco dedo cama boca paso nave peso vino " +
                "árbol mujer calle papel noche playa campo fuego tarde carta plaza verde cielo fruta perla " +
                "pluma barco ruido suelo madre padre tigre joven fecha banco puerta camino jardín ventana " +
                "ciudad bosque tiempo cuerpo pueblo sonido orilla música montaña escuela familia palabra"
            ).split(" "),
    )

    /** Un móvil corriente: 1080 px a 420 ppp, a 35 cm. */
    val PHONE = FieldGeometry(
        pxPerMm = FieldGeometry.pxPerMmFromDpi(420.0),
        eyeDistanceCm = 35.0,
        widthPx = 1_080,
        marginPx = 24,
        charWidthPx = 40.0,
    )

    /**
     * Una pasada de [type] en el nivel 1 contestada por [answer] hasta que la escalera para, con cada ensayo
     * presentado por [present]: fotograma a fotograma con el periodo declarado, salvo que se diga otra cosa.
     */
    fun run(
        type: DrillType,
        seed: Long = 20_260_923L,
        geometry: FieldGeometry? = PHONE,
        present: (TrialRun) -> Unit = presentedAt(FRAME_NANOS),
        answer: (DrillTrial) -> String? = { it.answer.expected },
    ): DrillPassResult {
        val pass = DrillPass(DrillConfig.defaultFor(type, 1, geometry), seed, WORDS, FRAME_NANOS)
        while (true) {
            val trial = pass.nextTrial() ?: break
            val run = trial.newRun()
            present(run)
            pass.submit(trial, run.evaluate(), answer(trial), RESPONSE_MILLIS)
        }
        return pass.result()
    }

    /**
     * Cada ensayo, fotograma a fotograma hasta el final de la máscara, con fotogramas de [frameNanos]: el
     * periodo declarado, o el de un display que no va al ritmo que dice.
     */
    fun presentedAt(frameNanos: Long): (TrialRun) -> Unit = { run ->
        var k = 0L
        while (run.onFrame(START + k * frameNanos) >= 0) k++
    }

    /** Cada ensayo, con una fijación entera, se detiene al llegar su estímulo, como con un diálogo encima. */
    val PAUSED_AT_STIMULUS: (TrialRun) -> Unit = { run ->
        var k = 0L
        while (run.onFrame(START + k * FRAME_NANOS) == 0) k++
        run.pause()
    }

    /** Una respuesta equivocada: la que daría quien se confunde. */
    fun wrong(answer: AnswerSpec): String = when (answer.format) {
        AnswerFormat.CHOICE, AnswerFormat.POSITION -> answer.options.first { it != answer.expected }
        AnswerFormat.TYPED -> answer.expected.dropLast(1)
        AnswerFormat.MULTI_CHOICE -> answer.options.first { it !in answer.expected.split(AnswerSpec.SEPARATOR) }
    }

    private const val RESPONSE_MILLIS = 640L
}
