package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant

/** El fin de la lectura del que cuelgan las dos citas. */
private val FIN = Instant.parse("2026-09-26T10:00:00Z")

/** Una lectura de texto propio con su prueba inmediata ya corregida: la que gana citas. */
private val LECTURA = ClosedReading(
    sessionId = "s1",
    blockId = "b1",
    questionSetId = "qs1",
    curatedText = false,
    readEndedAt = FIN,
)

/**
 * `ScheduleRetention` con el interruptor de Ajustes ya leído.
 *
 * Lo que se vigila es **el sentido de las dos banderas del apagado** (docs/10 §96d): con
 * `deferredRetentionEnabled` y `deferredRetentionAutoDisabledAt` leídas al revés, el apagado que hizo la app
 * se contaría como una decisión del lector, y el resumen de la sesión en la que se cruza el umbral de tres
 * omisiones lo diría en voz alta. Es un error de una línea y de los que no rompen nada más, así que tiene
 * que romper aquí.
 *
 * Y que con las sondas puestas la lectura gana **sus dos citas**, que es lo que hasta el grupo 3 de la fase 7
 * no ocurría en la app: `ScheduleRetention` estaba escrito y probado, esto también, y **nadie lo llamaba**.
 * Que ahora lo llamen los dos caminos que puntúan una comprensión inmediata lo vigilan los tests de
 * `:feature:comprehension`, cada uno sobre el suyo; aquí solo se comprueba la pieza.
 */
class ScheduleRetentionOnCloseTest : StringSpec({

    "con las sondas puestas la lectura gana sus dos citas, colgadas del fin de la lectura" {
        val probes = FakeRetentionRepository()
        val cola = RecordingScheduler()
        val onClose = onCloseWith(UserPreferences(), probes, cola)

        val plan = onClose(LECTURA).shouldBeInstanceOf<RetentionPlan.Scheduled>()

        plan.probes.map { it.delayBucket } shouldContainExactly listOf(DelayBucket.HOURS_24, DelayBucket.DAYS_7)
        withClue("las dos citas cuelgan del fin de la lectura, no del reloj de quien programa") {
            plan.probes.map { it.scheduledFor } shouldContainExactly
                listOf(FIN.plus(Duration.ofHours(24)), FIN.plus(Duration.ofDays(7)))
        }
        withClue("y las dos van a la cola del sistema, cada una con su ventana") {
            val esperadas = plan.probes.map { ScheduledProbe(it.id, it.delayBucket, it.scheduledFor) }
            cola.scheduled shouldContainExactly esperadas
        }
        probes.saved.size shouldBe 2
    }

    "apagadas por el lector se dice que fue el lector" {
        val cola = RecordingScheduler()
        val onClose = onCloseWith(UserPreferences(deferredRetentionEnabled = false), scheduler = cola)

        onClose(LECTURA) shouldBe RetentionPlan.DisabledByReader
        cola.scheduled.shouldBeEmpty()
    }

    "apagadas por la app tras tres omisiones no se cuentan como decisión del lector" {
        // La bandera que distingue los dos apagados es la fecha, y solo vale cuando `enabled` es false:
        // leerlas al revés convertiría un acto de la app en uno del lector (docs/00 P1).
        val cola = RecordingScheduler()
        val onClose = onCloseWith(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T08:00:00Z"),
            ),
            scheduler = cola,
        )

        onClose(LECTURA) shouldBe RetentionPlan.DisabledAfterMisses
        cola.scheduled.shouldBeEmpty()
    }

    "con las sondas puestas, la fecha del apagado no se lee antes que el interruptor" {
        // `UserPreferences.coherent` borra la fecha al encenderlas, pero una copia restaurada puede traer
        // las dos cosas: con la fecha leída primero, unas sondas encendidas saldrían apagadas.
        val onClose = onCloseWith(
            UserPreferences(
                deferredRetentionEnabled = true,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T08:00:00Z"),
            ),
        )

        onClose(LECTURA).shouldBeInstanceOf<RetentionPlan.Scheduled>()
    }
})

/** El caso de uso sobre unas preferencias, con la cola y las filas que quiera ver cada test. */
private fun onCloseWith(
    preferences: UserPreferences,
    probes: FakeRetentionRepository = FakeRetentionRepository(),
    scheduler: RecordingScheduler = RecordingScheduler(),
) = ScheduleRetentionOnClose(
    settings = FakeSettingsRepository(preferences),
    schedule = ScheduleRetention(probes, scheduler, CountingIds("p")),
)
