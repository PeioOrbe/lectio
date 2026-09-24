package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant

/**
 * **Qué pruebas diferidas gana una lectura al cerrarse** (docs/06 §7).
 *
 * Lo que se vigila aquí no es que se programe, sino **cuándo no se programa y por qué**: los tres
 * «no» se dicen distinto en el resumen, y decir el que no es hace creer que la app midió algo que no
 * midió (docs/00 P1).
 */
class ScheduleRetentionTest : StringSpec({

    val fin = Instant.parse("2026-09-24T18:00:00Z")

    fun schedule(
        probes: FakeRetentionRepository = FakeRetentionRepository(),
        scheduler: RecordingScheduler = RecordingScheduler(),
    ) = Triple(
        ScheduleRetention(probes, scheduler, CountingIds()),
        probes,
        scheduler,
    )

    "una lectura de texto propio gana las dos ventanas largas, y solo esas" {
        // La inmediata la responde el lector al terminar, y la de diez minutos la sirve la propia
        // sesión con el reparto 3 + 3 de la fase 6: ninguna sobrevive a la sesión ni necesita cola.
        val (programar, probes, scheduler) = schedule()

        val plan = programar(
            sessionId = "s1",
            blockId = "b1",
            questionSetId = "qs1",
            curatedText = false,
            readEndedAt = fin,
            enabled = true,
        )

        plan.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        plan.probes.map { it.delayBucket } shouldContainExactly
            listOf(DelayBucket.HOURS_24, DelayBucket.DAYS_7)
        withClue("la cola recibe las mismas dos, con el mismo instante que la fila") {
            scheduler.puestas shouldContainExactly plan.probes.map { it.id to it.scheduledFor }
        }
        probes.guardadas.size shouldBe 2
    }

    "el plazo cuenta desde el fin de la lectura, no desde el reloj de ahora" {
        // Es el contrato del que depende que el retraso efectivo de docs/06 §7 se pueda derivar sin
        // guardarlo: si el origen fuera otro, la resta dejaría de significar lo que dice (G229).
        val (programar, _, _) = schedule()

        val plan = programar("s1", "b1", "qs1", curatedText = false, readEndedAt = fin, enabled = true)

        plan.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        plan.probes.map { it.scheduledFor } shouldContainExactly
            listOf(fin.plus(Duration.ofHours(24)), fin.plus(Duration.ofDays(7)))
    }

    "sobre un texto del corpus no se programa nada: la variante C no existe" {
        // Programar la cita igualmente sería peor que no programarla: el lector recibiría un aviso
        // para una prueba que al abrirse solo puede decir «sin medir» (docs/06 §7 y §2.4).
        val (programar, probes, scheduler) = schedule()

        val plan = programar("s1", "b1", "qs1", curatedText = true, readEndedAt = fin, enabled = true)

        plan shouldBe RetentionPlan.CuratedWithoutVariant
        probes.guardadas.shouldBeEmpty()
        scheduler.puestas.shouldBeEmpty()
    }

    "con las diferidas apagadas no se programa nada, y se dice que es eso" {
        val (programar, probes, _) = schedule()

        programar("s1", "b1", "qs1", curatedText = false, readEndedAt = fin, enabled = false) shouldBe
            RetentionPlan.Disabled
        probes.guardadas.shouldBeEmpty()
    }

    "sin conjunto de preguntas no hay nada que diferir, y tampoco es lo mismo" {
        val (programar, probes, _) = schedule()

        programar("s1", "b1", null, curatedText = false, readEndedAt = fin, enabled = true) shouldBe
            RetentionPlan.NothingToAsk
        probes.guardadas.shouldBeEmpty()
    }

    "cerrar dos veces la misma sesión no duplica las citas" {
        // El cierre se repite de verdad: la app puede morir entre escribir la fila y volver. Dos
        // citas darían dos avisos por una sola lectura.
        val (programar, probes, scheduler) = schedule()

        val primera = programar("s1", "b1", "qs1", curatedText = false, readEndedAt = fin, enabled = true)
        val segunda = programar("s1", "b1", "qs1", curatedText = false, readEndedAt = fin, enabled = true)

        primera.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        segunda.shouldBeInstanceOf<RetentionPlan.Scheduled>()
        segunda.probes.map { it.id } shouldContainExactly primera.probes.map { it.id }
        withClue("y no se vuelven a escribir ni a encolar") {
            probes.guardadas.size shouldBe 2
            scheduler.puestas.size shouldBe 2
        }
    }

    "reponer la cola vuelve a encolar lo pendiente con su hora original" {
        // La base de WorkManager no se respalda, así que al restaurar llegan las filas sin cita.
        // No se adelanta la hora para que parezca puntual: el retraso real es el dato (docs/06 §7).
        val vencida = probeRecord("p1", DelayBucket.HOURS_24, fin.minus(Duration.ofDays(3)))
        val futura = probeRecord("p2", DelayBucket.DAYS_7, fin.plus(Duration.ofDays(4)))
        val probes = FakeRetentionRepository(pendientes = listOf(vencida, futura))
        val scheduler = RecordingScheduler()

        RescheduleRetention(probes, scheduler)() shouldBe 2

        scheduler.puestas shouldContainExactly listOf(
            "p1" to vencida.scheduledFor,
            "p2" to futura.scheduledFor,
        )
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

private fun <T> List<T>.shouldBeEmpty() {
    size shouldBe 0
}

private class CountingIds : IdSource {
    private var n = 0

    override fun newId(): String = "probe-${++n}"
}

private class RecordingScheduler : RetentionScheduler {
    val puestas = mutableListOf<Pair<String, Instant>>()
    val canceladas = mutableListOf<String>()

    override suspend fun schedule(
        probeId: String,
        bucket: DelayBucket,
        at: Instant,
    ) {
        puestas += probeId to at
    }

    override suspend fun cancel(probeId: String) {
        canceladas += probeId
    }
}

private class FakeRetentionRepository(
    private val pendientes: List<RetentionProbeRecord> = emptyList(),
) : RetentionRepository {
    val guardadas = mutableListOf<RetentionProbeRecord>()

    override suspend fun save(probe: RetentionProbeRecord) {
        guardadas += probe
    }

    override suspend fun get(id: String): RetentionProbeRecord? =
        (guardadas + pendientes).firstOrNull { it.id == id }

    override suspend fun probesOf(sessionId: String): List<RetentionProbeRecord> =
        guardadas.filter { it.originSessionId == sessionId }

    override suspend fun due(now: Instant): List<RetentionProbeRecord> =
        pendientes.filter { it.scheduledFor <= now }

    override suspend fun pending(): List<RetentionProbeRecord> = pendientes

    override suspend fun markNotified(
        id: String,
        at: Instant,
    ) = Unit

    override suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ) = Unit
}
