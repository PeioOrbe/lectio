package app.lectio.engine.metrics

import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.checkAll

/** El redondeo del coma flotante, que no es una diferencia de medida. */
private const val TOLERANCIA = 1e-9

/** Lo que se pierde al escribir a mano una raíz con seis decimales. */
private const val REDONDEO_A_MANO = 1e-6

/**
 * **La comparación entre los dos brazos de un experimento** (docs/08 §3.2).
 *
 * Lo que se vigila no es la aritmética —una resta y una raíz— sino las cuatro cosas que la hacen
 * legible: que la dispersión sea la de **dentro** de cada condición y no la de las 24 sesiones juntas,
 * que con un brazo corto sea **null y no cero**, que el veredicto de la predicción y el «no distinguen»
 * **no se puedan colapsar** en una sola bandera, y que una predicción que no se puede comprobar salga
 * como «no se puede decir» y nunca como «no se cumple».
 *
 * Los valores esperados de las dispersiones están calculados a mano en el comentario de cada caso, no
 * leídos de una pasada del código.
 */
class ExperimentComparisonTest : StringSpec({

    // Los brazos del experimento B (docs/08 §3): el modo 2 contra el modo 1, en el orden en que los
    // nombra el catálogo, que es el que congela el preregistro y el de las dos columnas del informe.
    val modo2 = ReadingMode.RSVP.name
    val modo1 = ReadingMode.CONVENTIONAL.name

    fun rsvp(vararg values: Double) = ArmSeries(modo2, values.toList())

    fun convencional(vararg values: Double) = ArmSeries(modo1, values.toList())

    fun sinDiferencia(minimumDifference: Double) = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = minimumDifference,
    )

    fun aFavorDe(
        arm: String?,
        minimumDifference: Double,
    ) = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.FAVORS_ARM,
        favoredArm = arm,
        minimumDifference = minimumDifference,
    )

    "la dispersión agrupada, con el caso calculado a mano" {
        // primero: 400, 440, 420, 460 → media 430; desviaciones −30, +10, −10, +30
        //          cuadrados 900 + 100 + 100 + 900 = 2.000
        // segundo: 380, 420, 400      → media 400; desviaciones −20, +20, 0
        //          cuadrados 400 + 400 + 0 = 800
        // agrupada: (2.000 + 800) / (4 + 3 − 2) = 2.800 / 5 = 560 → √560 = 23,664319…
        val primero = rsvp(400.0, 440.0, 420.0, 460.0)
        val segundo = convencional(380.0, 420.0, 400.0)

        primero.mean.shouldBeAbout(430.0)
        segundo.mean.shouldBeAbout(400.0)
        pooledWithinArmSd(primero, segundo).shouldBeAbout(23.664319, REDONDEO_A_MANO)
        differenceOf(primero, segundo).shouldBeAbout(30.0)
        withClue("y con esos dos números la diferencia sí llega a la dispersión: 30 ≥ 23,66") {
            distinguishes(30.0, 23.664319) shouldBe true
        }
    }

    "la dispersión es de muestra: divide por n₁ + n₂ − 2 y no por el número de sesiones" {
        // [380, 420, 400] contra sí mismo: cuadrados 800 + 800 = 1.600, grados de libertad
        // 3 + 3 − 2 = 4, varianza 400 → 20 exacto. Dividiendo por las seis sesiones saldría 16,33,
        // que es la desviación de población: subestima la variación del lector justo cuando hay pocas
        // sesiones, que es el caso de un experimento de 12 por condición.
        val primero = rsvp(380.0, 420.0, 400.0)
        val segundo = convencional(380.0, 420.0, 400.0)

        pooledWithinArmSd(primero, segundo).shouldBeAbout(20.0)
    }

    "la dispersión es la de dentro de cada brazo, no la de las sesiones juntas" {
        // Dos brazos constantes y separados: dentro de cada condición este lector no varió nada, así
        // que su variación normal es 0. La desviación de las seis juntas sería ±54,8 —media 450,
        // cuadrados 6 × 2.500 = 15.000, dividido por 5 son 3.000—, y ese número **incluye el efecto
        // que el experimento busca**: taparía justo lo que se mide (docs/08 §3.2).
        val primero = rsvp(400.0, 400.0, 400.0)
        val segundo = convencional(500.0, 500.0, 500.0)

        pooledWithinArmSd(primero, segundo).shouldBeAbout(0.0)
        differenceOf(primero, segundo).shouldBeAbout(-100.0)
    }

    "con exactamente dos valores en cada brazo ya hay dispersión" {
        // El borde de «menos de dos, no hay»: 410, 450 → media 430, cuadrados 400 + 400 = 800;
        // 390, 410 → media 400, cuadrados 100 + 100 = 200. (800 + 200) / (2 + 2 − 2) = 500,
        // y √500 = 22,360680…
        val primero = rsvp(410.0, 450.0)
        val segundo = convencional(390.0, 410.0)

        pooledWithinArmSd(primero, segundo).shouldBeAbout(22.360680, REDONDEO_A_MANO)
    }

    "con menos de dos valores en un brazo no hay dispersión: null y no cero" {
        // Un cero diría «este lector no varía», que es una medida, y aquí no se midió ninguna
        // variación. Y la fórmula agrupada con n₁ = 1 devolvería la desviación del **otro** brazo:
        // presentaría la dispersión de una condición como si fuera la de las dos.
        val uno = rsvp(430.0)
        val tres = convencional(380.0, 420.0, 400.0)

        pooledWithinArmSd(uno, tres).shouldBeNull()
        pooledWithinArmSd(tres, uno).shouldBeNull()
        pooledWithinArmSd(uno, rsvp(430.0)).shouldBeNull()
    }

    "un brazo vacío no tiene media ni diferencia, y nada de eso es un cero" {
        val vacio = ArmSeries(modo2, emptyList())
        val lleno = convencional(380.0, 420.0, 400.0)

        vacio.mean.shouldBeNull()
        differenceOf(vacio, lleno).shouldBeNull()
        differenceOf(lleno, vacio).shouldBeNull()
        pooledWithinArmSd(vacio, lleno).shouldBeNull()
        withClue("y sin uno de los dos números no se puede decir si distinguen") {
            distinguishes(null, 20.0).shouldBeNull()
            distinguishes(30.0, null).shouldBeNull()
        }
    }

    "un brazo vacío es «no se puede decir» por falta de datos, no una predicción incumplida" {
        // Es el estado normal de un experimento recién preregistrado, y se arregla leyendo.
        val comparison = ExperimentComparison.of(
            sinDiferencia(minimumDifference = 20.0),
            ArmSeries(modo2, emptyList()),
            convencional(420.0, 420.0),
        )

        comparison.verdict shouldBe PredictionVerdict.CannotSay(CannotSayReason.ARM_WITHOUT_DATA)
        comparison.difference.shouldBeNull()
        comparison.dispersion.shouldBeNull()
        comparison.distinguishes.shouldBeNull()
    }

    "el mismo borde exacto: 20 cumple la predicción a favor y hace fallar la de sin diferencia" {
        // Medias 440 y 420, diferencia +20 exacta (las dos sumas son exactas en coma flotante), y el
        // mínimo de las dos predicciones es 20. A favor se comprueba con `>=`, así que el empate se
        // cumple; «sin diferencia» se comprueba con `<`, así que el mismo empate falla. Los dos bordes
        // son la misma línea leída desde cada lado.
        val primero = rsvp(440.0, 440.0)
        val segundo = convencional(420.0, 420.0)

        ExperimentComparison.of(aFavorDe(modo2, 20.0), primero, segundo).verdict shouldBe
            PredictionVerdict.Holds
        ExperimentComparison.of(sinDiferencia(20.0), primero, segundo).verdict shouldBe
            PredictionVerdict.Fails
    }

    "a favor de un brazo: justo por debajo del mínimo, no se cumple" {
        // Medias 439 y 420: la diferencia es +19 y la predicción pedía 20.
        val comparison = ExperimentComparison.of(
            aFavorDe(modo2, 20.0),
            rsvp(439.0, 439.0),
            convencional(420.0, 420.0),
        )

        comparison.verdict shouldBe PredictionVerdict.Fails
        comparison.difference.shouldBeAbout(19.0)
    }

    "a favor de un brazo: la misma diferencia en contra tampoco se cumple, y sigue siendo un resultado" {
        // El signo importa. La predicción nombraba el modo 1 y la diferencia de +20 fue a favor del
        // modo 2: la predicción **no se cumple**, que es un resultado del experimento, y no «no se
        // puede decir», que sería negarle el resultado a unos datos que lo tienen.
        val comparison = ExperimentComparison.of(
            aFavorDe(modo1, 20.0),
            rsvp(440.0, 440.0),
            convencional(420.0, 420.0),
        )

        comparison.verdict shouldBe PredictionVerdict.Fails
    }

    "sin diferencia: se cumple por debajo del mínimo, y en las dos direcciones" {
        val aLaDerecha = ExperimentComparison.of(
            sinDiferencia(20.0),
            rsvp(430.0, 430.0),
            convencional(420.0, 420.0),
        )
        val aLaIzquierda = ExperimentComparison.of(
            sinDiferencia(20.0),
            rsvp(410.0, 410.0),
            convencional(420.0, 420.0),
        )

        aLaDerecha.difference.shouldBeAbout(10.0)
        aLaIzquierda.difference.shouldBeAbout(-10.0)
        withClue("«sin diferencia» habla del tamaño, no del lado: las dos la cumplen") {
            aLaDerecha.verdict shouldBe PredictionVerdict.Holds
            aLaIzquierda.verdict shouldBe PredictionVerdict.Holds
        }
    }

    "el veredicto y «no distinguen» son independientes: los cuatro cuadrantes" {
        // Es el punto de docs/08 §3.2, y por eso son dos campos y no una bandera. Dos pares de series,
        // dos predicciones y las cuatro combinaciones salen todas.
        //
        // Series estrechas: 425, 435 → media 430, cuadrados 25 + 25 = 50; 395, 405 → media 400,
        // cuadrados 50. (50 + 50) / 2 = 50 → dispersión √50 = 7,07 y diferencia +30.
        val estrechaPrimero = rsvp(425.0, 435.0)
        val estrechaSegundo = convencional(395.0, 405.0)
        // Series anchas: 400, 460 → media 430, cuadrados 900 + 900 = 1.800; el otro brazo igual de
        // ancho. (1.800 + 1.800) / 2 = 1.800 → dispersión √1.800 = 42,43.
        val anchaPrimero = rsvp(400.0, 460.0)
        val anchaCerca = convencional(390.0, 450.0) // media 420 → diferencia +10
        val anchaLejos = convencional(420.0, 480.0) // media 450 → diferencia −20

        val cumpleYDistingue = ExperimentComparison.of(aFavorDe(modo2, 20.0), estrechaPrimero, estrechaSegundo)
        val fallaYDistingue = ExperimentComparison.of(sinDiferencia(20.0), estrechaPrimero, estrechaSegundo)
        val cumpleYNoDistingue = ExperimentComparison.of(sinDiferencia(20.0), anchaPrimero, anchaCerca)
        val fallaYNoDistingue = ExperimentComparison.of(aFavorDe(modo2, 20.0), anchaPrimero, anchaLejos)

        withClue("los mismos datos, dos predicciones: el «distinguen» no se mueve y el veredicto sí") {
            cumpleYDistingue.verdict shouldBe PredictionVerdict.Holds
            cumpleYDistingue.distinguishes shouldBe true
            fallaYDistingue.verdict shouldBe PredictionVerdict.Fails
            fallaYDistingue.distinguishes shouldBe true
        }
        withClue("y una predicción se puede cumplir con una diferencia más chica que la variación normal") {
            cumpleYNoDistingue.verdict shouldBe PredictionVerdict.Holds
            cumpleYNoDistingue.distinguishes shouldBe false
            fallaYNoDistingue.verdict shouldBe PredictionVerdict.Fails
            fallaYNoDistingue.distinguishes shouldBe false
        }
    }

    "series de un elemento: hay diferencia y hay veredicto, y no hay dispersión" {
        // La independencia en su forma más cruda: con una sesión por brazo la predicción se puede
        // comprobar y el «distinguen» no se puede contestar. Colapsarlos obligaría a inventar uno.
        val comparison = ExperimentComparison.of(
            aFavorDe(modo2, 20.0),
            rsvp(450.0),
            convencional(420.0),
        )

        comparison.difference.shouldBeAbout(30.0)
        comparison.verdict shouldBe PredictionVerdict.Holds
        comparison.dispersion.shouldBeNull()
        comparison.distinguishes.shouldBeNull()
    }

    "la medida de la comparación es la de la predicción, y no se puede pedir otra" {
        // No es un parámetro propio a propósito: juzgar una comparación de una medida con una
        // predicción sobre otra serían dos casas para el mismo hecho (docs/09 G309). La comprensión va
        // en 0..1, que es la escala en la que se guarda y en la que se escribe el mínimo.
        val comparison = ExperimentComparison.of(
            PredictedOutcome(
                metric = ExperimentMetric.COMPREHENSION_RAW,
                direction = PredictionDirection.NO_DIFFERENCE,
                favoredArm = null,
                minimumDifference = 0.05,
            ),
            rsvp(0.80, 0.90),
            convencional(0.85, 0.85),
        )

        comparison.metric shouldBe ExperimentMetric.COMPREHENSION_RAW
        comparison.difference.shouldBeAbout(0.0)
        withClue("cuadrados 0,0025 + 0,0025 = 0,005, dividido por 2 son 0,0025 → dispersión 0,05") {
            comparison.dispersion.shouldBeAbout(0.05)
        }
        comparison.verdict shouldBe PredictionVerdict.Holds
        comparison.distinguishes shouldBe false
    }

    "una predicción incoherente con los brazos no se puede comprobar, y nunca se incumple" {
        // Los dos brazos traen datos y la diferencia es de +10, así que una predicción comprobable
        // habría dado un veredicto: lo que hace «no se puede decir» es la predicción, no los datos.
        val primero = rsvp(430.0, 430.0)
        val segundo = convencional(420.0, 420.0)
        val incoherentes = listOf(
            "a favor de un brazo que no compite en este experimento" to
                aFavorDe(ReadingMode.CHUNKED.name, 20.0),
            "a favor de un brazo sin decir de cuál" to aFavorDe(null, 20.0),
            "sin diferencia pero nombrando un brazo favorecido" to
                PredictedOutcome(
                    metric = ExperimentMetric.EFFECTIVE_WPM,
                    direction = PredictionDirection.NO_DIFFERENCE,
                    favoredArm = modo2,
                    minimumDifference = 20.0,
                ),
            "una diferencia mínima negativa, que no es un tamaño" to sinDiferencia(-1.0),
            "una diferencia mínima que no es un número" to sinDiferencia(Double.NaN),
        )

        incoherentes.forEach { (caso, prediccion) ->
            withClue(caso) {
                ExperimentComparison.of(prediccion, primero, segundo).verdict shouldBe
                    PredictionVerdict.CannotSay(CannotSayReason.PREDICTION_NOT_COMPARABLE)
            }
        }
    }

    "los retrocesos contra el modo 1 no comparan nada, así que tampoco se pueden incumplir" {
        // El modo 1 no cuenta retrocesos: guarda marcas de relectura (docs/03 §2.4, nota de la fase 4
        // en docs/08 §3.2). Una predicción sobre esa fila en el experimento B tiene un veredicto que
        // no puede existir, y por eso el preregistro no la admite y el informe no la incumple.
        val prediccion = PredictedOutcome(
            metric = ExperimentMetric.BACKTRACKS_PER_100_WORDS,
            direction = PredictionDirection.FAVORS_ARM,
            favoredArm = modo2,
            minimumDifference = 0.5,
        )
        val comparison = ExperimentComparison.of(prediccion, rsvp(1.2, 1.2), convencional(1.0, 1.0))

        comparison.verdict shouldBe PredictionVerdict.CannotSay(CannotSayReason.PREDICTION_NOT_COMPARABLE)
        withClue("los números se calculan igual: lo que no hay es veredicto") {
            comparison.difference.shouldBeAbout(0.2)
        }
    }

    "un brazo favorecido que nombra a los dos no se puede comprobar" {
        // `coherentWith` solo pregunta si el brazo favorecido **está entre** los brazos, así que dos
        // brazos con el mismo nombre —de un preregistro no salen, de un volcado restaurado sí pueden—
        // pasan su comprobación. Aquí no: sin saber a cuál de los dos favorece, no hay ninguna
        // diferencia «a favor» que mirar.
        val comparison = ExperimentComparison.of(
            aFavorDe(modo2, 20.0),
            rsvp(440.0, 440.0),
            ArmSeries(modo2, listOf(420.0, 420.0)),
        )

        comparison.verdict shouldBe PredictionVerdict.CannotSay(CannotSayReason.PREDICTION_NOT_COMPARABLE)
    }

    "la incoherencia manda sobre la falta de datos: es la que no se arregla leyendo más" {
        val comparison = ExperimentComparison.of(
            sinDiferencia(Double.NaN),
            ArmSeries(modo2, emptyList()),
            convencional(420.0, 420.0),
        )

        comparison.verdict shouldBe PredictionVerdict.CannotSay(CannotSayReason.PREDICTION_NOT_COMPARABLE)
    }

    "un NaN o un infinito en una serie se rechazan al construirla" {
        // Un NaN pasaría por la media, por la dispersión y por el veredicto y saldría como un «no se
        // cumple» que nadie midió (docs/00 P1). Estos valores vienen de lecturas ya medidas, así que
        // solo puede ser un fallo de quien las juntó.
        shouldThrow<IllegalArgumentException> { ArmSeries(modo2, listOf(400.0, Double.NaN)) }
        shouldThrow<IllegalArgumentException> { ArmSeries(modo2, listOf(Double.POSITIVE_INFINITY)) }
    }

    "con dispersión 0 y diferencia 0 la regla dice que distinguen, y es lo único que dice" {
        // |0| ≥ 0 es cierto. Pasa cuando los valores de cada brazo son idénticos —posible con la
        // comprensión bruta: doce sesiones a 1,0—, y la bandera no está afirmando que las condiciones
        // difieran: responde «la diferencia llega a la dispersión» y nada más. Quien la enseñe enseña
        // la dispersión al lado. El contrato de la fase no cubre este caso: va en el informe de la
        // tarea en vez de inventarle aquí una excepción.
        val comparison = ExperimentComparison.of(
            sinDiferencia(20.0),
            rsvp(1.0, 1.0),
            convencional(1.0, 1.0),
        )

        comparison.dispersion.shouldBeAbout(0.0)
        comparison.difference.shouldBeAbout(0.0)
        comparison.distinguishes shouldBe true
        withClue("y el veredicto sí dice lo que se espera: sin diferencia, se cumple") {
            comparison.verdict shouldBe PredictionVerdict.Holds
        }
    }

    "un mínimo infinito hace que «sin diferencia» se cumpla siempre" {
        // `coherentWith` acepta un infinito, y su KDoc lo justifica diciendo que es «una predicción que
        // no se cumple nunca». Con FAVORS_ARM es verdad —ninguna diferencia llega al infinito—, pero
        // con NO_DIFFERENCE, que es la dirección de la predicción sugerida de B y de C, pasa lo
        // contrario: |diferencia| < infinito siempre. Aquí queda escrita la regla del contrato; la
        // contradicción va en el informe de la tarea, porque arreglarla toca :core:model.
        val primero = rsvp(900.0, 900.0)
        val segundo = convencional(100.0, 100.0)

        ExperimentComparison.of(sinDiferencia(Double.POSITIVE_INFINITY), primero, segundo).verdict shouldBe
            PredictionVerdict.Holds
        withClue("a favor de un brazo, en cambio, el infinito sí hace que no se cumpla nunca") {
            ExperimentComparison.of(aFavorDe(modo2, Double.POSITIVE_INFINITY), primero, segundo).verdict shouldBe
                PredictionVerdict.Fails
        }
    }

    // Series de dos a doce sesiones, que es el tamaño de un brazo de verdad (docs/10 §130b), en el
    // rango de WPM efectivos que puede dar este lector.
    val series = Arb.list(Arb.numericDouble(100.0, 900.0), 2..12)

    "reordenar las sesiones de un brazo no cambia ningún número ni el veredicto" {
        // Es lo que hace que el orden de una consulta no pueda mover un resultado. La comparación va
        // con tolerancia porque sumar en otro orden redondea distinto, no porque el número cambie.
        checkAll(series, series) { unos, otros ->
            val directo = ExperimentComparison.of(
                sinDiferencia(50.0),
                ArmSeries(modo2, unos),
                ArmSeries(modo1, otros),
            )
            val revuelto = ExperimentComparison.of(
                sinDiferencia(50.0),
                ArmSeries(modo2, unos.sorted()),
                ArmSeries(modo1, otros.reversed()),
            )

            revuelto.difference.shouldBeAbout(directo.difference.shouldNotBeNull(), REDONDEO_A_MANO)
            revuelto.dispersion.shouldBeAbout(directo.dispersion.shouldNotBeNull(), REDONDEO_A_MANO)
            revuelto.verdict shouldBe directo.verdict
        }
    }

    "sumar lo mismo a los dos brazos no mueve la diferencia ni la dispersión" {
        // La dispersión es una variación y la diferencia es una resta: las dos son ciegas a dónde esté
        // el cero. Si alguna no lo fuera, un lector más rápido tendría una «variación normal» distinta
        // por serlo.
        checkAll(series, series, Arb.numericDouble(-90.0, 90.0)) { unos, otros, desplazamiento ->
            val antes = ExperimentComparison.of(
                sinDiferencia(50.0),
                ArmSeries(modo2, unos),
                ArmSeries(modo1, otros),
            )
            val despues = ExperimentComparison.of(
                sinDiferencia(50.0),
                ArmSeries(modo2, unos.map { it + desplazamiento }),
                ArmSeries(modo1, otros.map { it + desplazamiento }),
            )

            despues.difference.shouldBeAbout(antes.difference.shouldNotBeNull(), REDONDEO_A_MANO)
            despues.dispersion.shouldBeAbout(antes.dispersion.shouldNotBeNull(), REDONDEO_A_MANO)
        }
    }

    "intercambiar los brazos cambia el signo de la diferencia y deja igual todo lo demás" {
        // El orden de los brazos es el del preregistro y solo pone el signo: la dispersión es de los
        // dos juntos y «sin diferencia» habla del tamaño.
        checkAll(series, series) { unos, otros ->
            val ida = ExperimentComparison.of(
                sinDiferencia(50.0),
                ArmSeries(modo2, unos),
                ArmSeries(modo1, otros),
            )
            val vuelta = ExperimentComparison.of(
                sinDiferencia(50.0),
                ArmSeries(modo1, otros),
                ArmSeries(modo2, unos),
            )

            vuelta.difference.shouldBeAbout(-ida.difference.shouldNotBeNull(), TOLERANCIA)
            vuelta.dispersion.shouldBeAbout(ida.dispersion.shouldNotBeNull(), TOLERANCIA)
            vuelta.verdict shouldBe ida.verdict
            vuelta.distinguishes shouldBe ida.distinguishes
        }
    }

    "la dispersión es null exactamente cuando algún brazo tiene menos de dos valores, y nunca negativa" {
        val cortas = Arb.list(Arb.numericDouble(100.0, 900.0), 0..5)
        checkAll(cortas, cortas) { unos, otros ->
            val sd = pooledWithinArmSd(ArmSeries(modo2, unos), ArmSeries(modo1, otros))

            (sd == null) shouldBe (unos.size < 2 || otros.size < 2)
            if (sd != null) (sd >= 0.0) shouldBe true
        }
    }
})

/**
 * Compara un número que la pieza promete no nulo con el valor calculado a mano en el comentario del
 * caso. Falla antes con `shouldNotBeNull` para que un null no se lea como «el valor no cuadra».
 */
private fun Double?.shouldBeAbout(
    expected: Double,
    tolerance: Double = TOLERANCIA,
) {
    shouldNotBeNull() shouldBe (expected plusOrMinus tolerance)
}
