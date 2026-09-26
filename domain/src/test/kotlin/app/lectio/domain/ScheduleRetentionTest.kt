package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant

/**
 * **Qué pruebas diferidas gana una lectura al cerrarse** (docs/06 §7), y **cómo se lee después una
 * sonda**: las dos mitades del mismo puerto, así que van en el mismo spec.
 *
 * Lo que se vigila de la primera no es que se programe, sino **cuándo no se programa y por qué**: los
 * cuatro «no» se dicen distinto en el resumen, y decir el que no es hace creer que la app midió algo que
 * no midió (docs/00 P1). De la segunda se vigilan las dos fábricas de `RetentionPorts` —
 * [ElapsedProbe.of] y [RetentionCurvePoint.of]—, que son las guardas que dejan el puerto a prueba del
 * caso de uso que contará omisiones (docs/10 §96d) y de quien pinte la curva (docs/07 §8.2), los dos de
 * la oleada siguiente.
 */
class ScheduleRetentionTest : StringSpec({

    val fin = Instant.parse("2026-09-24T18:00:00Z")

    fun schedule(
        probes: FakeRetentionRepository = FakeRetentionRepository(),
        scheduler: RecordingScheduler = RecordingScheduler(),
    ) = Triple(
        ScheduleRetention(probes, scheduler, CountingIds("probe-")),
        probes,
        scheduler,
    )

    "una lectura de texto propio gana las dos ventanas largas, y solo esas" {
        // La inmediata la responde el lector al terminar, y la de diez minutos la sirve la propia
        // sesión con el reparto 3 + 3 de la fase 6: ninguna sobrevive a la sesión ni necesita cola.
        val (programar, probes, scheduler) = schedule()

        val plan = programar(
            ClosedReading(
                sessionId = "s1",
                blockId = "b1",
                questionSetId = "qs1",
                curatedText = false,
                readEndedAt = fin,
            ),
            switch = RetentionSwitch.ON,
        )

        plan.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        plan.probes.map { it.delayBucket } shouldContainExactly
            listOf(DelayBucket.HOURS_24, DelayBucket.DAYS_7)
        withClue("la cola recibe las mismas dos, con la misma ventana y el mismo instante que la fila") {
            scheduler.scheduled shouldContainExactly plan.probes.map {
                ScheduledProbe(it.id, it.delayBucket, it.scheduledFor)
            }
        }
        probes.saved.size shouldBe 2
    }

    "cada cita se encola bajo su ventana, no solo con su hora" {
        // La ventana es parte de la identidad del trabajo: es lo que dirá el aviso y lo que decide qué
        // conjunto se sirve al abrirlo. Cruzarlas encolaría a siete días una prueba que se llama de 24 h,
        // y hasta la fase 7 el doble de la cola tiraba el bucket, así que ese cruce salía en verde.
        val (programar, _, scheduler) = schedule()

        programar(
            ClosedReading("s1", "b1", "qs1", curatedText = false, readEndedAt = fin),
            switch = RetentionSwitch.ON,
        )

        scheduler.scheduled shouldContainExactly listOf(
            ScheduledProbe("probe-1", DelayBucket.HOURS_24, fin.plus(Duration.ofHours(24))),
            ScheduledProbe("probe-2", DelayBucket.DAYS_7, fin.plus(Duration.ofDays(7))),
        )
    }

    "el plazo cuenta desde el fin de la lectura, no desde el reloj de ahora" {
        // Es el contrato del que depende que el retraso efectivo de docs/06 §7 se pueda derivar sin
        // guardarlo: si el origen fuera otro, la resta dejaría de significar lo que dice
        // (el contrato: KDoc de `RetentionProbeEntity.scheduledFor`, y docs/06 §7). El
        // plazo lo pone RetentionWindows, y aquí se comprueba con los números de docs/06 §7.
        val (programar, _, _) = schedule()

        val plan = programar(
            ClosedReading("s1", "b1", "qs1", curatedText = false, readEndedAt = fin),
            switch = RetentionSwitch.ON,
        )

        plan.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        plan.probes.map { it.scheduledFor } shouldContainExactly
            listOf(fin.plus(Duration.ofHours(24)), fin.plus(Duration.ofDays(7)))
    }

    "sobre un texto del corpus no se programa nada: la variante C no existe" {
        // Programar la cita igualmente sería peor que no programarla: el lector recibiría un aviso
        // para una prueba que al abrirse solo puede decir «sin medir» (docs/06 §7 y §2.4).
        val (programar, probes, scheduler) = schedule()

        val plan = programar(
            ClosedReading("s1", "b1", "qs1", curatedText = true, readEndedAt = fin),
            switch = RetentionSwitch.ON,
        )

        plan shouldBe RetentionPlan.CuratedWithoutVariant
        probes.saved.shouldBeEmpty()
        scheduler.scheduled.shouldBeEmpty()
    }

    "apagadas por el lector y apagadas tras tres omisiones no son el mismo plan" {
        // Es un P1: hasta la fase 7 los dos hechos compartían un solo `Disabled`, así que el resumen
        // de la sesión en la que se cruza el umbral de §96d habría dicho que fue el lector.
        val (programar, probes, _) = schedule()
        val lectura = ClosedReading("s1", "b1", "qs1", curatedText = false, readEndedAt = fin)

        val porElLector = programar(lectura, switch = RetentionSwitch.OFF_BY_READER)
        val porOmisiones = programar(lectura, switch = RetentionSwitch.OFF_AFTER_MISSES)

        porElLector shouldBe RetentionPlan.DisabledByReader
        porOmisiones shouldBe RetentionPlan.DisabledAfterMisses
        withClue("y no son el mismo valor: quien los enseñe no puede confundirlos sin querer") {
            porElLector shouldNotBe porOmisiones
        }
        withClue("ni una ni otra escriben nada") {
            probes.saved.shouldBeEmpty()
        }
    }

    "el interruptor sale de los ajustes, y distingue quién apagó" {
        // Con las sondas apagadas, la fecha del apagado automático es lo único que separa los dos
        // motivos. Leerla al revés haría del apagado de §96d una decisión del lector.
        RetentionSwitch.of(enabled = true, autoDisabledAt = null) shouldBe RetentionSwitch.ON
        RetentionSwitch.of(enabled = false, autoDisabledAt = null) shouldBe RetentionSwitch.OFF_BY_READER
        RetentionSwitch.of(enabled = false, autoDisabledAt = fin) shouldBe RetentionSwitch.OFF_AFTER_MISSES
        withClue("encendidas manda el interruptor: una fecha que quedara suelta no las apaga") {
            // `UserPreferences.coherent` no deja esa combinación, y aquí no se finge lo contrario:
            // si llegara, lo honesto es que las sondas estén puestas, que es lo que dice el ajuste.
            RetentionSwitch.of(enabled = true, autoDisabledAt = fin) shouldBe RetentionSwitch.ON
        }
    }

    "sin conjunto de preguntas no hay nada que diferir, y tampoco es lo mismo" {
        val (programar, probes, _) = schedule()

        programar(
            ClosedReading("s1", "b1", null, curatedText = false, readEndedAt = fin),
            switch = RetentionSwitch.ON,
        ) shouldBe RetentionPlan.NothingToAsk
        probes.saved.shouldBeEmpty()
    }

    "cerrar dos veces la misma sesión no duplica las citas" {
        // El cierre se repite de verdad: la app puede morir entre escribir la fila y volver. Dos
        // citas darían dos avisos por una sola lectura.
        val (programar, probes, scheduler) = schedule()

        val lectura = ClosedReading("s1", "b1", "qs1", curatedText = false, readEndedAt = fin)
        val primera = programar(lectura, switch = RetentionSwitch.ON)
        val segunda = programar(lectura, switch = RetentionSwitch.ON)

        primera.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        segunda.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        segunda.probes.map { it.id } shouldContainExactly primera.probes.map { it.id }
        withClue("y no se vuelven a escribir ni a encolar") {
            probes.saved.size shouldBe 2
            scheduler.scheduled.size shouldBe 2
        }
    }

    "un cierre que murió a medias completa la ventana que falta, no la da por puesta" {
        // Mirar solo «¿hay alguna sonda?» dejaría la de 7 días sin crear para siempre.
        val aMedias = probeRecord("p1", DelayBucket.HOURS_24, fin.plus(Duration.ofHours(24)))
        val (programar, probes, scheduler) = schedule(probes = FakeRetentionRepository(listOf(aMedias)))

        val plan = programar(
            ClosedReading("s1", "b1", "qs1", curatedText = false, readEndedAt = fin),
            switch = RetentionSwitch.ON,
        )

        plan.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        plan.probes.map { it.delayBucket } shouldContainExactly
            listOf(DelayBucket.HOURS_24, DelayBucket.DAYS_7)
        withClue("solo se escribe y se encola la que faltaba, y bajo su ventana") {
            probes.saved.map { it.delayBucket } shouldContainExactly listOf(DelayBucket.DAYS_7)
            scheduler.scheduled.map { it.bucket } shouldContainExactly listOf(DelayBucket.DAYS_7)
        }
    }

    "reponer la cola vuelve a encolar lo pendiente con su hora original" {
        // La base de WorkManager no se respalda, así que al restaurar llegan las filas sin cita.
        // No se adelanta la hora para que parezca puntual: el retraso real es el dato (docs/06 §7).
        val vencida = probeRecord("p1", DelayBucket.HOURS_24, fin.minus(Duration.ofDays(3)))
        val futura = probeRecord("p2", DelayBucket.DAYS_7, fin.plus(Duration.ofDays(4)))
        val probes = FakeRetentionRepository(listOf(vencida, futura))
        val scheduler = RecordingScheduler()

        RescheduleRetention(probes, scheduler)() shouldBe 2

        scheduler.scheduled shouldContainExactly listOf(
            ScheduledProbe("p1", DelayBucket.HOURS_24, vencida.scheduledFor),
            ScheduledProbe("p2", DelayBucket.DAYS_7, futura.scheduledFor),
        )
    }

    // --- cómo se lee una sonda después: las dos fábricas del puerto ---

    "una cita que todavía no ha llegado no se puede clasificar, y menos como omisión" {
        // Es la guarda del fallo que tenía esta fase: el historial no filtraba por tiempo, así que las
        // tres citas que una tarde de lectura acaba de programar salían como las tres últimas, sin
        // responder, y con eso se apagaban las pruebas diferidas el mismo día (docs/10 §96d).
        val manana = probeRecord("p1", DelayBucket.HOURS_24, fin.plus(Duration.ofHours(24)))

        shouldThrow<IllegalArgumentException> { ElapsedProbe.of(manana, asOf = fin) }
        withClue("y en el borde sí: la cita del instante exacto ya ha llegado") {
            ElapsedProbe.of(manana, asOf = manana.scheduledFor) shouldBe ElapsedProbe.NeverNotified(manana)
        }
    }

    "de las citas cumplidas, la omisión del lector es solo la que se avisó y no se respondió" {
        // Los tres casos son tres hechos distintos, y hoy el tercero es el único que existe: de fábrica
        // no hay hora de aviso (docs/10 §141b), así que ninguna fila lleva `notifiedAt` y un contador
        // que no distinguiera apagaría el sistema antes de la primera notificación.
        val cita = fin.plus(Duration.ofHours(24))
        val ahora = cita.plus(Duration.ofHours(2))
        val sinAvisar = probeRecord("p1", DelayBucket.HOURS_24, cita)
        val avisada = sinAvisar.copy(id = "p2", notifiedAt = cita)
        val respondidaSinMedir = avisada.copy(id = "p3", completedAt = ahora, score = null)

        ElapsedProbe.of(sinAvisar, ahora) shouldBe ElapsedProbe.NeverNotified(sinAvisar)
        ElapsedProbe.of(avisada, ahora) shouldBe ElapsedProbe.Skipped(avisada)
        withClue("responder sin puntuar sigue siendo responder: rompe la racha igual (docs/00 P1)") {
            ElapsedProbe.of(respondidaSinMedir, ahora) shouldBe ElapsedProbe.Answered(respondidaSinMedir)
        }
    }

    "una sonda respondida sin nada que puntuar es un punto «sin medir», no un punto que falta" {
        // El fallo que arregla: la consulta de la curva descartaba `score IS NULL`, así que esta sonda no
        // estaba en la curva ni en el recuento de las no respondidas —porque sí se respondió— y se caía
        // de la tarjeta sin que nadie dijera «sin medir». Es exactamente lo que vigila P1.
        val cita = fin.plus(Duration.ofHours(24))
        val medida = probeRecord("p1", DelayBucket.HOURS_24, cita).copy(completedAt = cita, score = 0.5)
        val sinMedir = medida.copy(id = "p2", score = null)
        val sinResponder = medida.copy(id = "p3", completedAt = null, score = null)

        RetentionCurvePoint.of(medida) shouldBe RetentionCurvePoint.Measured(medida, 0.5)
        RetentionCurvePoint.of(sinMedir) shouldBe RetentionCurvePoint.Unscored(sinMedir)
        withClue("y una cita a la que nadie acudió no es ninguno de los dos: no es un punto") {
            shouldThrow<IllegalArgumentException> { RetentionCurvePoint.of(sinResponder) }
        }
    }
})

private fun probeRecord(
    id: String,
    bucket: DelayBucket,
    at: Instant,
) = RetentionProbeRecord(
    id = id,
    originSessionId = "s1",
    originBlockId = "b1",
    scheduledFor = at,
    completedAt = null,
    delayBucket = bucket,
    score = null,
    questionSetId = "qs1",
    notifiedAt = null,
)
