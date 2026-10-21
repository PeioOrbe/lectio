package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.engine.metrics.RetentionGroup
import app.lectio.engine.metrics.RetentionWindows
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * La curva de olvido con su denominador (docs/07 §8.2).
 *
 * El caso que da nombre a esta tarjeta es el de las siete días: **una sonda de 7 días respondida puntual
 * tiene que valer 7 días**. Si alguien pusiera en el eje `completedAt − scheduledFor` —lo que docs/10 §95b
 * llama «retraso real»— daría 0, y todos los puntos diferidos se apilarían en el origen con una curva de
 * olvido perfecta. Los demás casos protegen el denominador: sin él, una media de los supervivientes se lee
 * como la media de todas.
 *
 * Y el último grupo protege **los dos errores de P1, que son el mismo error**: que una ventana vacía no pase
 * por una que aún no tiene datos cuando lo que pasa es que no puede tenerlos, **y que ninguna ventana se
 * declare incapaz de medir cuando sí puede** —lo que le pasaba a la inmediata de quien solo hubiera hecho
 * una sesión completa, porque un paso del par enseña 3 de 6 ítems a propósito—. Y que el denominador no se
 * infle con pruebas que nadie llegó a pedir (docs/07 §8.3, docs/00 P1).
 */
class DashboardRetentionTest : StringSpec({

    "la inmediata pone en el eje answeredAt menos el completedAt de la lectura" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            world.answers("a", DelayBucket.IMMEDIATE, correct = 4, answeredAtMillis = READ_END + 30_000)

            val window = world.card().window(DelayBucket.IMMEDIATE)
            window.points.single().effectiveDelay shouldBe Duration.ofSeconds(30)
            window.points.single().comprehensionRaw shouldBe 0.8
            // la inmediata no se avisa: no hay notificación de la que hablar
            window.census.notified.shouldBeNull()
            window.census.requested shouldBe 1
            // sin consulta acotada detrás, el censo es todo lo que hay
            window.census.reach shouldBe CensusReach.Complete
        }
    }

    "los diez minutos se puntúan de sus respuestas, porque no hay columna que los guarde" {
        // Con cuatro ítems declarados por el plan la ventana llega al suelo de G51 y mide; con los tres del
        // reparto por defecto no llegaría, y eso es el caso de más abajo.
        runTest {
            val world = RetentionWorld()
            world.withSteps(PLAN_SESSION, listOf(planReading(), retentionStep(items = FLOOR)))
            world.answers(PLAN_SESSION, DelayBucket.MIN_10, correct = 3, wrong = 1, answeredAtMillis = TEN_MINUTES)

            val window = world.card().window(DelayBucket.MIN_10)
            window.points.single().comprehensionRaw shouldBe 0.75
            window.points.single().effectiveDelay shouldBe Duration.ofMinutes(10)
        }
    }

    "una ventana no puede medir por su reparto, y nunca por lo que se haya respondido" {
        // El hallazgo que da nombre al arreglo: el único historial es **una sesión completa**, cuyos dos
        // pasos del par enseñan 3 de 6 ítems a propósito (docs/06 §7). Leer esos tres como el techo de la
        // ventana inmediata la declaraba incapaz de medir, y es falso: una lectura normal le da seis.
        runTest {
            val world = RetentionWorld()
            world.withSteps(PAIR_SESSION, pairPlan())
            world.answers(PAIR_SESSION, DelayBucket.IMMEDIATE, correct = 2, wrong = 1, answeredAtMillis = ANSWERED_AT)
            world.answers(
                PAIR_SESSION,
                DelayBucket.IMMEDIATE,
                correct = 3,
                answeredAtMillis = ANSWERED_AT,
                stepIndex = SECOND_READING,
            )
            world.answers(PAIR_SESSION, DelayBucket.MIN_10, correct = 2, wrong = 1, answeredAtMillis = TEN_MINUTES)

            val inmediata = world.card().window(DelayBucket.IMMEDIATE)
            // las dos mitades del par están contadas, y como **recuento**: se respondieron, no son «sin medir»
            inmediata.census.requested shouldBe 2
            inmediata.census.answered shouldBe 2
            inmediata.census.inCount shouldBe 2
            inmediata.census.unscored shouldBe 0
            inmediata.points.shouldBeEmpty()
            // la de diez minutos sí tiene tope, y es el del reparto: tres ítems por debajo del suelo de cuatro
            val diezMinutos = world.card().belowFloor(DelayBucket.MIN_10)
            diezMinutos.mostItemsPossible shouldBe StepQuestionSplit.DEFAULT_KEPT
            diezMinutos.floor shouldBe StepQuestionSplit.MIN_SCORING_ITEMS
        }
    }

    "la ventana inmediata no sale nunca por debajo del suelo, responda lo que responda" {
        // La guarda de mutación del caso de arriba: no es que con tres ítems no salga, es que **no hay
        // ningún número de ítems respondidos** con el que la inmediata pueda salir BelowFloor.
        runTest {
            checkAll(PropTestConfig(seed = 20_260_926L, iterations = 60), Arb.int(1..MAX_ITEMS)) { items ->
                val world = RetentionWorld()
                world.withSteps(PLAN_SESSION, listOf(planReading(), immediateStep(items = items)))
                world.answers(PLAN_SESSION, DelayBucket.IMMEDIATE, correct = items, answeredAtMillis = ANSWERED_AT)

                world.card().series(DelayBucket.IMMEDIATE).shouldBeInstanceOf<RetentionWindowSeries.Measurable>()
            }
        }
    }

    "una retención de tres ítems se cuenta como recuento, no como «sin medir»" {
        // El suelo de cuatro de G51: el reparto 3 + 3 deja tres, así que la ventana no puede dar un punto, y
        // lo que se respondió **es el dato** y se enseña como recuento («2 de 3»), como DashboardReading.Counted.
        runTest {
            val world = RetentionWorld()
            world.withSteps(PLAN_SESSION, listOf(planReading(), retentionStep(items = StepQuestionSplit.DEFAULT_KEPT)))
            world.answers(PLAN_SESSION, DelayBucket.MIN_10, correct = 3, answeredAtMillis = TEN_MINUTES)

            val window = world.card().belowFloor(DelayBucket.MIN_10)
            window.mostItemsPossible shouldBe StepQuestionSplit.DEFAULT_KEPT
            // Con algo respondido el censo existe: `null` es solo «no se ha pedido nada todavía».
            val census = window.census.shouldNotBeNull()
            census.answered shouldBe 1
            census.inCount shouldBe 1
            census.unscored shouldBe 0
        }
    }

    "un reparto que llega al suelo no se enseña como incapaz de medir, ni sin nada respondido todavía" {
        // El error simétrico del anterior, y es el mismo error: «esta ventana no puede medir» de una que sí
        // puede. Con cuatro ítems declarados la ventana es medible y lo que le falta son datos, que no es un 0.
        runTest {
            val world = RetentionWorld()
            val pedida = retentionStep(items = FLOOR, status = StepStatus.PENDING, shown = true)
            world.withSteps(PLAN_SESSION, listOf(planReading(), pedida))

            val window = world.card().window(DelayBucket.MIN_10)
            window.points.shouldBeEmpty()
            window.mean.shouldBeNull()
            window.census.requested shouldBe 1
            window.census.answered shouldBe 0
        }
    }

    "un paso pendiente que la sesión no alcanzó no está en el denominador; uno que se puso delante, sí" {
        // `AbandonTrainingSession` cierra la sesión y **deja los pendientes como están**: un paso al que
        // nadie llegó no se le pidió a nadie. Lo que distingue los dos casos es su `startedAt`, que escribe
        // `PrepareStepQuestions` al llegar al paso.
        runTest {
            val sinLlegar = RetentionWorld()
            sinLlegar.withSteps(
                PLAN_SESSION,
                listOf(planReading(), immediateStep(status = StepStatus.PENDING, shown = false)),
            )
            sinLlegar.card().series(DelayBucket.IMMEDIATE).shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()

            val delante = RetentionWorld()
            delante.withSteps(
                PLAN_SESSION,
                listOf(planReading(), immediateStep(status = StepStatus.PENDING, shown = true)),
            )
            val window = delante.card().window(DelayBucket.IMMEDIATE)
            window.census.requested shouldBe 1
            window.census.answered shouldBe 0
            window.points.shouldBeEmpty()
        }
    }

    "una respuesta sin answeredAt no va al 0 del eje: se cuenta sin plazo conocido" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            world.answers("a", DelayBucket.IMMEDIATE, correct = 4, answeredAtMillis = null)

            val window = world.card().window(DelayBucket.IMMEDIATE)
            window.points.shouldBeEmpty()
            window.census.withoutKnownDelay shouldBe 1
        }
    }

    "una lectura fuera del análisis se cuenta y no entra en la curva" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0, excluded = true)
            world.answers("a", DelayBucket.IMMEDIATE, correct = 4, answeredAtMillis = READ_END + 1_000)

            val window = world.card().window(DelayBucket.IMMEDIATE)
            window.points.shouldBeEmpty()
            window.census.excludedFromAnalysis shouldBe 1
        }
    }

    "la prueba que la app no llegó a preguntar no está en el denominador; la que el lector se saltó, sí" {
        // `NOT_ENOUGH_ITEMS` lo pone la propia app cuando al reparto no le quedaban ítems (StepQuestions):
        // contarla como pedida y no respondida empeora la tasa de respuesta con casos sin pregunta alguna.
        runTest {
            val saltadaPorLaApp = RetentionWorld()
            saltadaPorLaApp.withSteps(PLAN_SESSION, listOf(planReading(), skippedStep(StepSkipReason.NOT_ENOUGH_ITEMS)))
            saltadaPorLaApp.card().series(DelayBucket.IMMEDIATE)
                .shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()

            val saltadaPorElLector = RetentionWorld()
            saltadaPorElLector.withSteps(
                PLAN_SESSION,
                listOf(planReading(), skippedStep(StepSkipReason.SKIPPED_BY_READER)),
            )
            val window = saltadaPorElLector.card().window(DelayBucket.IMMEDIATE)
            window.census.requested shouldBe 1
            window.census.answered shouldBe 0
            window.points.shouldBeEmpty()
        }
    }

    "de los cuatro motivos de salto, solo el del lector cuenta como prueba pedida" {
        runTest {
            checkAll(PropTestConfig(seed = 20_260_926L), Arb.enum<StepSkipReason>()) { reason ->
                val world = RetentionWorld()
                world.withSteps(PLAN_SESSION, listOf(planReading(), skippedStep(reason)))

                val ventana = world.card().series(DelayBucket.IMMEDIATE)
                if (reason == StepSkipReason.SKIPPED_BY_READER) {
                    measurableOrFail(ventana).census.requested shouldBe 1
                } else {
                    ventana.shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
                }
            }
        }
    }

    "una sonda de 7 días respondida puntual vale 7 días, no 0" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            val cita = READ_END + SEVEN_DAYS_MILLIS
            world.probe(
                id = "s1",
                sessionId = "a",
                bucket = DelayBucket.DAYS_7,
                scheduledForMillis = cita,
                completedAtMillis = cita,
                score = 0.5,
            )

            val window = world.card(asOfMillis = cita + 1_000).window(DelayBucket.DAYS_7)
            window.points.single().effectiveDelay shouldBe Duration.ofDays(7)
            window.points.single().comprehensionRaw shouldBe 0.5
        }
    }

    "una sonda de 24 h respondida a las 40 h se agrupa aparte, y cada fila lleva el censo de lo suyo" {
        // El censo era de la ventana y se pasaba igual a las dos filas: la de «fuera de plazo» enseñaba su
        // media con un `answered` que incluía las de dentro, es decir con el denominador de otro conjunto.
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            world.reading("b", readAtMillis = 0)
            val cita = READ_END + DAY_MILLIS
            world.probe(
                id = "tarde",
                sessionId = "a",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                completedAtMillis = cita + 16 * HOUR_MILLIS,
                score = 0.4,
            )
            world.probe(
                id = "dentro",
                sessionId = "b",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                completedAtMillis = cita,
                score = 0.6,
            )

            val card = world.card(asOfMillis = cita + 2 * DAY_MILLIS)
            val dentro = card.window(DelayBucket.HOURS_24)
            dentro.points.single().comprehensionRaw shouldBe 0.6
            dentro.census.answered shouldBe 1
            dentro.census.late shouldBe 0
            val tarde = card.window(DelayBucket.HOURS_24, late = true)
            tarde.points.single().effectiveDelay shouldBe Duration.ofHours(40)
            tarde.census.answered shouldBe 1
            tarde.census.late shouldBe 1
            // las citas no son de la fila —una cita no llega tarde—, así que las dos llevan las dos
            dentro.census.requested shouldBe 2
            tarde.census.requested shouldBe 2
        }
    }

    "dentro de la gracia del 25 % sigue contando como la ventana que era" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            val cita = READ_END + DAY_MILLIS
            world.probe(
                id = "s1",
                sessionId = "a",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                completedAtMillis = cita + 6 * HOUR_MILLIS,
                score = 0.6,
            )

            val card = world.card(asOfMillis = cita + 2 * DAY_MILLIS)
            card.window(DelayBucket.HOURS_24).points.single().effectiveDelay shouldBe Duration.ofHours(30)
            card.window(DelayBucket.HOURS_24, late = true).points.shouldBeEmpty()
        }
    }

    "una sonda respondida sin nada que puntuar no desaparece: cuenta en el censo" {
        // Es el fallo de P1 que tenía la consulta (G303): sin esto, la sonda se caía de la curva y del
        // recuento de las no respondidas, porque sí se respondió.
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            val cita = READ_END + DAY_MILLIS
            world.probe(
                id = "s1",
                sessionId = "a",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                completedAtMillis = cita,
            )

            val window = world.card(asOfMillis = cita + 1_000).window(DelayBucket.HOURS_24)
            window.points.shouldBeEmpty()
            window.census.answered shouldBe 1
            window.census.unscored shouldBe 1
        }
    }

    "una sonda avisada y sin responder no es un cero: está en el denominador y no en la curva" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            val cita = READ_END + DAY_MILLIS
            world.probe(
                id = "s1",
                sessionId = "a",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                notifiedAtMillis = cita,
            )

            val window = world.card(asOfMillis = cita + DAY_MILLIS).window(DelayBucket.HOURS_24)
            window.points.shouldBeEmpty()
            window.census.requested shouldBe 1
            window.census.notified shouldBe 1
            window.census.answered shouldBe 0
            window.census.elapsedWithoutNotice shouldBe 0
            window.mean.shouldBeNull()
        }
    }

    "una cita que venció sin que nadie avisara no se le pidió a nadie, y se dice cuántas" {
        // G302: de fábrica no hay hora de aviso (docs/10 §141b), así que hoy **ninguna** sonda se avisa.
        // Contarlas como pedidas y no respondidas culpa al lector de lo que no hizo la app.
        runTest {
            val soloSinAviso = RetentionWorld()
            soloSinAviso.reading("a", readAtMillis = 0)
            val cita = READ_END + DAY_MILLIS
            soloSinAviso.probe(id = "s1", sessionId = "a", bucket = DelayBucket.HOURS_24, scheduledForMillis = cita)

            val ventana = soloSinAviso.card(asOfMillis = cita + DAY_MILLIS).series(DelayBucket.HOURS_24)
            val sinPedir = ventana.shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
            sinPedir.elapsedWithoutNotice shouldBe 1

            // y con una avisada al lado, la que nadie avisó sigue fuera del denominador
            soloSinAviso.probe(
                id = "s2",
                sessionId = "b",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                notifiedAtMillis = cita,
            )
            val censo = soloSinAviso.card(asOfMillis = cita + DAY_MILLIS).window(DelayBucket.HOURS_24).census
            censo.requested shouldBe 1
            censo.notified shouldBe 1
            censo.elapsedWithoutNotice shouldBe 1
        }
    }

    "una ventana diferida sin ninguna sonda no se enseña como una medida vacía" {
        // Hoy `retention_probe` está vacía —nada programa sondas todavía—, y cuatro series vacías en la
        // pantalla se leerían como cuatro medidas que salieron sin datos. No es lo mismo que la de arriba.
        runTest {
            val card = RetentionWorld().card()

            card.series(DelayBucket.HOURS_24).shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
            card.series(DelayBucket.HOURS_24, late = true).shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
            card.series(DelayBucket.DAYS_7).shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
            card.series(DelayBucket.DAYS_7, late = true).shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
        }
    }

    "una cita que todavía no ha llegado no es una omisión" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            val cita = READ_END + SEVEN_DAYS_MILLIS
            world.probe(id = "s1", sessionId = "a", bucket = DelayBucket.DAYS_7, scheduledForMillis = cita)

            // ni una pedida sin responder: la ventana está sin pedir, que es lo que hay que decir
            val ventana = world.card(asOfMillis = READ_END).series(DelayBucket.DAYS_7)
            val sinPedir = ventana.shouldBeInstanceOf<RetentionWindowSeries.NeverAsked>()
            // y tampoco es una cita que venciera sin aviso: no ha vencido
            sinPedir.elapsedWithoutNotice shouldBe 0
        }
    }

    "un censo cortado dice desde cuándo cuenta, y sus puntos son los del mismo periodo" {
        // Dos cosas juntas, porque son la misma: el recuento acotado presentado como el total infla la tasa
        // de respuesta, y una media dibujada con puntos que ese recuento no cuenta describe otro conjunto.
        runTest {
            val world = RetentionWorld()
            val cita = READ_END + DAY_MILLIS
            // Cada una con su retraso, para que el orden del eje no dependa de un empate: la cita va a
            // `cita + offset` y la respuesta a `cita + 2 · offset`, así que se tarda `offset` de más —por
            // debajo de la gracia de 6 h— y el retraso efectivo es 24 h + offset.
            listOf("vieja" to 0L, "media" to HOUR_MILLIS, "nueva" to 2 * HOUR_MILLIS).forEach { (id, offset) ->
                world.reading(id, readAtMillis = 0)
                world.probe(
                    id = id,
                    sessionId = id,
                    bucket = DelayBucket.HOURS_24,
                    scheduledForMillis = cita + offset,
                    completedAtMillis = cita + 2 * offset,
                    score = 0.5,
                )
            }

            val window = world.card(asOfMillis = cita + DAY_MILLIS, censusLimit = 2).window(DelayBucket.HOURS_24)
            window.census.reach shouldBe CensusReach.Capped(2, Instant.ofEpochMilli(cita + HOUR_MILLIS))
            window.census.requested shouldBe 2
            // los puntos son los de esas dos citas: la más antigua no está ni en el censo ni en la curva
            window.points.map { it.probeId } shouldBe listOf("media", "nueva")
            window.census.answered shouldBe window.points.size + window.census.unscored

            val entero = world.card(asOfMillis = cita + DAY_MILLIS, censusLimit = 10).window(DelayBucket.HOURS_24)
            entero.census.requested shouldBe 3
            entero.census.reach shouldBe CensusReach.Complete
        }
    }

    "la media de una ventana no se puede tener sin su censo" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0)
            world.reading("b", readAtMillis = 0)
            val cita = READ_END + DAY_MILLIS
            world.probe(
                id = "s1",
                sessionId = "a",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                completedAtMillis = cita,
                score = 0.6,
            )
            // la otra lectura recibió su aviso y nadie la respondió: es la que hace falta en el denominador
            world.probe(
                id = "s2",
                sessionId = "b",
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                notifiedAtMillis = cita,
            )

            val mean = world.card(asOfMillis = cita + DAY_MILLIS).window(DelayBucket.HOURS_24).mean.shouldNotBeNull()
            mean.comprehensionRaw shouldBe 0.6
            mean.points shouldBe 1
            // la media es de una de dos: sin el censo, un 60 % se leería como el 60 % de todas
            mean.census.requested shouldBe 2
            mean.census.answered shouldBe 1
        }
    }

    "un censo sin denominador no se puede construir, y ningún recuento pasa de él" {
        // Era el agujero del tipo: con todos los campos por defecto se podía construir una ventana
        // «medible» con el censo a ceros, que es la media sin denominador que el tipo existe para impedir.
        runTest {
            runCatching { RetentionCensus(requested = 0) }.isFailure shouldBe true
            runCatching { RetentionCensus(requested = 1, answered = 2) }.isFailure shouldBe true
            runCatching { RetentionCensus(requested = 2, notified = 3) }.isFailure shouldBe true
            runCatching { RetentionCensus(requested = 2, answered = 1, unscored = 2) }.isFailure shouldBe true
            runCatching { RetentionCensus(requested = 1, answered = 1, late = 1) }.isFailure shouldBe false
        }
    }

    "las cuatro ventanas están siempre, aunque no se haya medido nada" {
        runTest {
            val card = RetentionWorld().card()

            card.windows.map { it.group } shouldBe listOf(
                RetentionGroup(DelayBucket.IMMEDIATE, late = false),
                RetentionGroup(DelayBucket.MIN_10, late = false),
                RetentionGroup(DelayBucket.HOURS_24, late = false),
                RetentionGroup(DelayBucket.HOURS_24, late = true),
                RetentionGroup(DelayBucket.DAYS_7, late = false),
                RetentionGroup(DelayBucket.DAYS_7, late = true),
            )
            card.deferredOnOwnTextsOnly shouldBe true
        }
    }

    "una ventana es de las que tienen cita si tiene nominal, y ninguna lista lo decide aparte" {
        // El invariante sobre **todas** las ventanas que existen, no sobre tres ejemplos: quien reparte es
        // `RetentionWindows.nominals` (:engine:metrics), y una ventana con cita lleva sus dos filas —dentro y
        // fuera de plazo— mientras una sin cita lleva una sola. Una ventana nueva entra aquí sola.
        runTest {
            val card = RetentionWorld().card()

            DelayBucket.entries.forEach { bucket ->
                val filas = card.windows.filter { it.group.bucket == bucket }
                val conCita = RetentionWindows.nominalOf(bucket) != null
                val esperadas = if (conCita) listOf(false, true) else listOf(false)
                filas.map { it.group.late } shouldBe esperadas
            }
        }
    }

    "una sonda respondida tras releer su trozo en páginas no es un punto, y el censo la cuenta aparte (G596)" {
        runTest {
            val world = RetentionWorld()
            world.reading("a", readAtMillis = 0, segmentId = "s-a")
            world.reading("b", readAtMillis = 0, segmentId = "s-b")
            world.reading("c", readAtMillis = 0, segmentId = "s-c", excluded = true)
            val cita = READ_END + DAY_MILLIS
            listOf("a" to 0.9, "b" to 0.4, "c" to 0.7).forEach { (session, score) ->
                world.probe(
                    id = "sonda-$session",
                    sessionId = session,
                    bucket = DelayBucket.HOURS_24,
                    scheduledForMillis = cita,
                    completedAtMillis = cita,
                    score = score,
                )
            }
            val asOf = cita + DAY_MILLIS

            withClue("control: sin relecturas, la tarjeta no dice ninguna") {
                world.card(asOfMillis = asOf).window(DelayBucket.HOURS_24).census.rereadInPages shouldBe 0
            }
            withClue("ni con una lectura en páginas de su trozo abierta sin ninguna palabra guardada") {
                world.comfortRead("pag-vacia", segmentId = "s-b", atMillis = READ_END + HOUR_MILLIS, savedWords = false)
                world.card(asOfMillis = asOf).window(DelayBucket.HOURS_24).census.rereadInPages shouldBe 0
            }
            // los trozos de a y de c se releen en páginas entre la lectura y la respuesta; el de b, no
            world.comfortRead("pag-a", segmentId = "s-a", atMillis = READ_END + HOUR_MILLIS)
            world.comfortRead("pag-c", segmentId = "s-c", atMillis = READ_END + HOUR_MILLIS)
            // y uno del trozo de b, pero después de responder: ese ya no ensucia nada
            world.comfortRead("pag-tarde", segmentId = "s-b", atMillis = cita + HOUR_MILLIS)

            val window = world.card(asOfMillis = asOf).window(DelayBucket.HOURS_24)
            withClue("la de a sale de la curva; la de c ya no estaba en el análisis") {
                window.points.map { it.probeId } shouldBe listOf("sonda-b")
            }
            window.census.requested shouldBe 3
            window.census.answered shouldBe 1
            window.census.excludedFromAnalysis shouldBe 1
            withClue("se cuenta solo la que estaba en el análisis: una sonda no sale dos veces") {
                window.census.rereadInPages shouldBe 1
            }
        }
    }

    // G596 en el caso normal en producción: las sondas que escriben el cuestionario libre y los pasos de una
    // sesión con plan nombran su fragmento, y la tarjeta tiene que ir a buscarlo para saber qué trozo se leyó.
    "una sonda que nombra su fragmento también sale de la curva si su trozo se releyó en páginas (G596)" {
        runTest {
            val world = RetentionWorld()
            // la lectura medida es la del paso 1, sobre s1; el paso 0 lee s0
            world.planWithFragment(PLAN_SESSION, fragmentId = "frag", stepIndex = 1)
            val cita = READ_END + DAY_MILLIS
            world.probe(
                id = "sonda-plan",
                sessionId = PLAN_SESSION,
                bucket = DelayBucket.HOURS_24,
                scheduledForMillis = cita,
                completedAtMillis = cita,
                score = 0.9,
                blockId = "frag",
            )
            val asOf = cita + DAY_MILLIS

            withClue("control: releer en páginas el trozo del paso 0, que no es el de su fragmento, no la saca") {
                world.comfortRead("pag-s0", segmentId = "s0", atMillis = READ_END + HOUR_MILLIS)
                val points = world.card(asOfMillis = asOf).window(DelayBucket.HOURS_24).points
                points.map { it.probeId } shouldBe listOf("sonda-plan")
            }
            world.comfortRead("pag-s1", segmentId = "s1", atMillis = READ_END + HOUR_MILLIS)

            val window = world.card(asOfMillis = asOf).window(DelayBucket.HOURS_24)
            withClue("releído el trozo de su fragmento, sale de la curva y el censo lo dice") {
                window.points.shouldBeEmpty()
                window.census.requested shouldBe 1
                window.census.rereadInPages shouldBe 1
            }
        }
    }

    "un censo pedido sin límite positivo no se sirve" {
        runTest {
            val world = RetentionWorld()
            runCatching { world.card(censusLimit = 0) }.isFailure shouldBe true
        }
    }
})

private const val READ_END = 60_000L
private const val HOUR_MILLIS = 3_600_000L
private const val DAY_MILLIS = 24 * HOUR_MILLIS
private const val SEVEN_DAYS_MILLIS = 7 * DAY_MILLIS

/** Cuando se entregó un cuestionario inmediato, y cuando se entregó su retención. */
private const val ANSWERED_AT = READ_END + 30_000L
private val TEN_MINUTES = READ_END + Duration.ofMinutes(10).toMillis()

/** El suelo de G51, y un conjunto entero: los dos números con los que se cruza el reparto. */
private val FLOOR = StepQuestionSplit.MIN_SCORING_ITEMS
private val MAX_ITEMS = StepQuestionSplit.MIN_REQUEST

/** La ventana, sea del caso que sea: los tres se distinguen mirándola. */
private fun RetentionCard.series(
    bucket: DelayBucket,
    late: Boolean = false,
): RetentionWindowSeries = windows.single { it.group == RetentionGroup(bucket, late) }

/** La ventana que **puede** puntuar; falla si el panel la dio por no pedida o por corta de ítems. */
private fun RetentionCard.window(
    bucket: DelayBucket,
    late: Boolean = false,
): RetentionWindowSeries.Measurable = measurableOrFail(series(bucket, late))

/** La ventana que se pide y cuyo reparto no llega al suelo de G51. */
private fun RetentionCard.belowFloor(
    bucket: DelayBucket,
    late: Boolean = false,
): RetentionWindowSeries.BelowFloor {
    val ventana = series(bucket, late)
    return ventana as? RetentionWindowSeries.BelowFloor
        ?: error("esa ventana salió como ${ventana::class.simpleName}, no como una que no llega al suelo")
}

private fun measurableOrFail(ventana: RetentionWindowSeries): RetentionWindowSeries.Measurable =
    ventana as? RetentionWindowSeries.Measurable
        ?: error("esa ventana salió como ${ventana::class.simpleName}, no como una que pueda puntuar")

/** La lectura del paso 0 de una sesión con plan: el origen del retraso de sus dos ventanas sin cita. */
private fun planReading(): SessionStepRecord =
    DashboardFixtures.readingStep(PLAN_SESSION, stepIndex = READING_STEP, atMillis = 0)

/**
 * Un paso de preguntas de la retención a diez minutos. [shown] pone su `startedAt`, que es lo que marca
 * `PrepareStepQuestions` cuando las preguntas se ponen delante del lector.
 */
private fun retentionStep(
    items: Int,
    status: StepStatus = StepStatus.DONE,
    shown: Boolean = true,
): SessionStepRecord = testStep(items, DelayBucket.MIN_10, status, shown)

/** Un paso de preguntas inmediatas. */
private fun immediateStep(
    items: Int = PLAN_ITEMS,
    status: StepStatus = StepStatus.DONE,
    shown: Boolean = true,
): SessionStepRecord = testStep(items, DelayBucket.IMMEDIATE, status, shown)

/** Un paso de preguntas inmediatas saltado con [skipReason]. */
private fun skippedStep(skipReason: StepSkipReason): SessionStepRecord =
    immediateStep(status = StepStatus.SKIPPED, shown = false).copy(skipReason = skipReason)

private fun testStep(
    items: Int,
    bucket: DelayBucket,
    status: StepStatus,
    shown: Boolean,
): SessionStepRecord = DashboardFixtures.testStep(
    sessionId = PLAN_SESSION,
    stepIndex = TEST_STEP,
    about = READING_STEP,
    items = items,
    bucket = bucket,
    status = status,
).copy(startedAt = if (shown) Instant.ofEpochMilli(READ_END) else null)

/**
 * Los cinco pasos de la parte medida de una sesión completa: los dos del par con sus preguntas —tres
 * ítems cada uno, la mitad de un conjunto de seis (docs/06 §7)— y la retención del primero.
 */
private fun pairPlan(): List<SessionStepRecord> {
    val half = StepQuestionSplit.DEFAULT_KEPT
    return listOf(
        DashboardFixtures.readingStep(PAIR_SESSION, stepIndex = READING_STEP, atMillis = 0),
        pairTest(stepIndex = 1, about = READING_STEP, items = half, bucket = DelayBucket.IMMEDIATE),
        DashboardFixtures.readingStep(PAIR_SESSION, stepIndex = SECOND_READING, atMillis = 0),
        pairTest(stepIndex = 3, about = SECOND_READING, items = half, bucket = DelayBucket.IMMEDIATE),
        pairTest(stepIndex = 4, about = READING_STEP, items = half, bucket = DelayBucket.MIN_10),
    )
}

private fun pairTest(
    stepIndex: Int,
    about: Int,
    items: Int,
    bucket: DelayBucket,
): SessionStepRecord = DashboardFixtures.testStep(
    sessionId = PAIR_SESSION,
    stepIndex = stepIndex,
    about = about,
    items = items,
    bucket = bucket,
).copy(startedAt = Instant.ofEpochMilli(READ_END))

/** Las sesiones con plan de los ayudantes de arriba: la de un texto y la del par. */
private const val PLAN_SESSION = "p"
private const val PAIR_SESSION = "par"

/** Los pasos de esas sesiones, que van de 0 a n-1 sin huecos. */
private const val READING_STEP = 0
private const val TEST_STEP = 1
private const val SECOND_READING = 2

/** Seis ítems, los de un conjunto entero: así el suelo de G51 no se cruza con lo que se está probando. */
private const val PLAN_ITEMS = 6

/** El mundo de la retención: lecturas de un texto con su espejo, sus respuestas y sus sondas. */
private class RetentionWorld {
    private val dashboard = FakeDashboardRepository()
    private val profiles = FakeProfileRepository()
    private val sessions = FakeSessionRepository(profiles = profiles)
    private val probes = mutableListOf<RetentionProbeRecord>()
    private val steps = mutableListOf<SessionStepRecord>()
    private val answers = mutableListOf<TimedScoringAnswer>()

    suspend fun card(
        asOfMillis: Long = SEVEN_DAYS_MILLIS * 2,
        censusLimit: Int = LoadRetentionCard.DEFAULT_CENSUS_LIMIT,
    ): RetentionCard {
        dashboard.setSteps(steps.toList())
        dashboard.setAnswers(answers.toList())
        val load = LoadRetentionCard(dashboard, sessions, FakeRetentionRepository(probes.toList()))
        return load(asOf = Instant.ofEpochMilli(asOfMillis), censusLimit = censusLimit)
    }

    /** Una lectura de un texto cerrada: su paso 0 es el espejo, con su `completedAt`. */
    suspend fun reading(
        id: String,
        readAtMillis: Long,
        excluded: Boolean = false,
        segmentId: String = "s1",
    ) {
        val session = DashboardFixtures.freeSession(id, atMillis = readAtMillis, excluded = excluded)
            .copy(segmentId = segmentId)
        sessions.create(session)
        steps += SessionStepRecord.mirrorOf(session)
    }

    /**
     * Una lectura en páginas de [segmentId] que empezó en [atMillis] (G596): su paso 0 —el espejo de una
     * sesión del lector cómodo— y, si [savedWords], un fragmento con palabras guardado en ese instante, que es
     * todo lo que la tarjeta mira de ella. Abierta, porque una relectura que se quedó a medias también se leyó;
     * sin fragmento es la que dejó un proceso que murió antes del primer guardado, que no leyó nada.
     */
    fun comfortRead(
        id: String,
        segmentId: String,
        atMillis: Long,
        savedWords: Boolean = true,
    ) {
        val session = DashboardFixtures.freeSession(id, atMillis = atMillis, mode = ReadingMode.COMFORT)
            .copy(segmentId = segmentId, endedAt = null, completed = false)
        steps += SessionStepRecord.mirrorOf(session)
        if (savedWords) {
            sessions.blocks += fragmentOf("b-$id", sessionId = id, stepIndex = SessionStepRecord.MIRROR_STEP).copy(
                kind = BlockKind.REAL_TEXT,
                mode = ReadingMode.COMFORT,
                startedAt = Instant.ofEpochMilli(atMillis),
                endedAt = Instant.ofEpochMilli(atMillis),
                nominalWpm = 0,
            )
        }
    }

    /**
     * Una sesión con plan cerrada con estos [plan] pasos, que son los que pueblan el denominador de una
     * ventana. Van por `createWithSteps`, que es lo que exige `SessionWriteRules`: de 0 a n-1.
     */
    suspend fun withSteps(
        id: String,
        plan: List<SessionStepRecord>,
    ) {
        sessions.createWithSteps(DashboardFixtures.planSession(id, atMillis = 0), plan)
        steps += plan
    }

    /** [correct] aciertos y [wrong] fallos que puntúan, todos de la misma ventana y de la misma lectura. */
    @Suppress("LongParameterList") // lo que una respuesta cambia en esta tarjeta, cada cosa con su nombre
    fun answers(
        sessionId: String,
        bucket: DelayBucket,
        correct: Int,
        wrong: Int = 0,
        answeredAtMillis: Long?,
        stepIndex: Int = SessionStepRecord.MIRROR_STEP,
    ) {
        repeat(correct) {
            answers += DashboardFixtures.answer(
                sessionId = sessionId,
                stepIndex = stepIndex,
                bucket = bucket,
                correct = true,
                answeredAtMillis = answeredAtMillis,
            )
        }
        repeat(wrong) {
            answers += DashboardFixtures.answer(
                sessionId = sessionId,
                stepIndex = stepIndex,
                bucket = bucket,
                correct = false,
                answeredAtMillis = answeredAtMillis,
            )
        }
    }

    /**
     * Una sesión con plan cerrada cuyos pasos 0 y 1 leen `s0` y `s1` (`DashboardFixtures.readingStep` nombra
     * el trozo por el paso), con un fragmento [fragmentId] del paso [stepIndex] guardado en las sesiones, que
     * es donde la tarjeta lo busca: lo que nombra una sonda de una sesión con plan (`ProbeOrigin.blockId`).
     */
    suspend fun planWithFragment(
        id: String,
        fragmentId: String,
        stepIndex: Int,
    ) {
        withSteps(id, listOf(0, 1).map { DashboardFixtures.readingStep(id, stepIndex = it, atMillis = 0) })
        sessions.blocks += fragmentOf(fragmentId, sessionId = id, stepIndex = stepIndex)
    }

    /** [blockId] es el fragmento que nombra la sonda; null, una de una sesión de un texto que no lo nombra. */
    @Suppress("LongParameterList") // los campos de la sonda que el censo mira, cada uno con su nombre
    fun probe(
        id: String,
        sessionId: String,
        bucket: DelayBucket,
        scheduledForMillis: Long,
        completedAtMillis: Long? = null,
        score: Double? = null,
        notifiedAtMillis: Long? = null,
        blockId: String? = null,
    ) {
        probes += DashboardFixtures.probe(
            id = id,
            sessionId = sessionId,
            bucket = bucket,
            scheduledForMillis = scheduledForMillis,
            completedAtMillis = completedAtMillis,
            score = score,
            notifiedAtMillis = notifiedAtMillis,
        ).copy(originBlockId = blockId)
    }
}

/** Un fragmento del paso [stepIndex] de [sessionId], terminado en el fin de la lectura de estas pruebas. */
private fun fragmentOf(
    id: String,
    sessionId: String,
    stepIndex: Int,
): BlockRecord = BlockRecord(
    id = id, sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
    startedAt = Instant.ofEpochMilli(0), endedAt = Instant.ofEpochMilli(READ_END),
    nominalWpm = 400, achievedWpm = 400.0, wordsPresented = 10, charsPresented = 50,
    syllablesPresented = 20, itemsPresented = 10, activeMillis = READ_END, nominalMillis = READ_END,
    backtrackCount = 0, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
    timingErrorSignedNanos = 0, timingEventCount = 9, comprehension = null, comprehensionCorrected = null,
    accuracy = null, startWordIndex = 0, endWordIndex = 9, stepIndex = stepIndex,
)
