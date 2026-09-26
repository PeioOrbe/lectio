package app.lectio.feature.comprehension

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant

/** Semilla fija: un test de propiedad que falla una vez de cada cien no se puede depurar. */
private const val SEED = 20260926L

/** Hasta un año de retraso: cualquier sonda que alguien responda tarde cabe ahí. */
private const val DAYS_IN_A_YEAR = 365L

/**
 * El retraso de una sonda de retención diferida (docs/06 §7, docs/07 §8.2): **de dónde se deriva** y **cómo
 * se dice**, que son las dos decisiones de esa pantalla.
 *
 * La segunda está aquí porque equivocarla es el error concreto que docs/07 §8.2 nombra: un retraso que se
 * redondea o que se confunde con lo que se tardó de más sobre la cita apila todos los puntos diferidos en el
 * origen de la curva de olvido.
 *
 * La primera, por **la guarda del nominal** ([probeTimingOf], [probeTimingSoFar]): una sonda guardada con una
 * ventana que no es una cita no tiene plazo que deshacer, y sin guarda `RetentionWindows.classify` **lanza**,
 * y la excepción se enseñaba como «no se pudieron preparar las preguntas» de una sonda que sí está ahí.
 */
class ProbeDelayTest : StringSpec({

    "un retraso demasiado corto se dice, no se cuenta como cero minutos" {
        // Un «0 minutos» se leería como una medida; lo que hay es un retraso más corto que su unidad
        // (docs/00 P1).
        listOf(Duration.ZERO, Duration.ofSeconds(59), Duration.ofMillis(1)).forEach { delay ->
            withClue("$delay") {
                delayAmountOf(delay) shouldBe DelayAmount.Fixed(R.string.retention_probe_delay_under_a_minute)
            }
        }
    }

    "un retraso negativo no enseña un número negativo" {
        // `RetentionTiming.WithinWindow` documenta que el overshoot puede salir negativo, así que un
        // retraso algo menor que el nominal es aritméticamente posible aunque hoy no pueda llegar.
        delayAmountOf(Duration.ofHours(-3)) shouldBe
            DelayAmount.Fixed(R.string.retention_probe_delay_under_a_minute)
    }

    "cada caso de la especificación, con su unidad y su número" {
        // El de las 40 horas es el que importa: docs/06 §7 manda agrupar aparte una sonda de 24 h
        // respondida a las 40 h, y decir «1 día» esconde justo las dieciséis horas que la separan.
        listOf(
            Duration.ofMinutes(1) to DelayAmount.Plural(R.plurals.retention_probe_minutes, 1),
            Duration.ofMinutes(13).plusSeconds(40) to DelayAmount.Plural(R.plurals.retention_probe_minutes, 13),
            Duration.ofMinutes(59) to DelayAmount.Plural(R.plurals.retention_probe_minutes, 59),
            Duration.ofHours(1) to DelayAmount.Plural(R.plurals.retention_probe_hours, 1),
            Duration.ofHours(24) to DelayAmount.Plural(R.plurals.retention_probe_hours, 24),
            Duration.ofHours(40) to DelayAmount.Plural(R.plurals.retention_probe_hours, 40),
            Duration.ofHours(47).plusMinutes(59) to DelayAmount.Plural(R.plurals.retention_probe_hours, 47),
            Duration.ofHours(48) to DelayAmount.Plural(R.plurals.retention_probe_days, 2),
            Duration.ofDays(7) to DelayAmount.Plural(R.plurals.retention_probe_days, 7),
            Duration.ofDays(7).plusHours(23) to DelayAmount.Plural(R.plurals.retention_probe_days, 7),
        ).forEach { (delay, expected) ->
            withClue("$delay") { delayAmountOf(delay) shouldBe expected }
        }
    }

    "nunca redondea hacia arriba: la cantidad es la unidad entera que cabe" {
        // La propiedad, sobre cualquier retraso de hasta un año: el número que se enseña nunca es mayor que
        // el que cabe de verdad. Si alguien cambiara un `toHours()` por un redondeo, una sonda de 7 días
        // respondida a los 7 días y 23 horas diría «8 días».
        checkAll(
            PropTestConfig(seed = SEED),
            Arb.long(0L, Duration.ofDays(DAYS_IN_A_YEAR).toMinutes()),
        ) { totalMinutes ->
            val delay = Duration.ofMinutes(totalMinutes)
            when (val amount = delayAmountOf(delay)) {
                is DelayAmount.Fixed -> delay.toMinutes() shouldBe 0L
                is DelayAmount.Plural -> {
                    val fits = when (amount.res) {
                        R.plurals.retention_probe_minutes -> delay.toMinutes()
                        R.plurals.retention_probe_hours -> delay.toHours()
                        else -> delay.toDays()
                    }
                    amount.quantity.toLong() shouldBe fits
                }
            }
        }
    }

    "una ventana que no es una cita no revienta y no dice un retraso falso" {
        // `RetentionWindows.classify` **lanza** con una ventana sin plazo, y `OpenRetentionProbe` las
        // rechaza después de mirar si está respondida: una fila con MIN_10 y `completedAt` puesto llegaba a
        // la pantalla y su excepción se enseñaba como «no se pudieron preparar las preguntas», que es falso.
        // Con la guarda no hay retraso que enseñar, y eso se dice (docs/00 P1).
        listOf(DelayBucket.IMMEDIATE, DelayBucket.MIN_10).forEach { ventana ->
            withClue("$ventana") {
                probeTimingOf(probe(ventana, completedAt = CITA.plusSeconds(3_600))).shouldBeNull()
                probeTimingSoFar(probe(ventana), now = CITA.plusSeconds(3_600)).shouldBeNull()
            }
        }
    }

    "en las dos ventanas con cita, el retraso se deriva y lleva su dentro/fuera" {
        val puntual = probeTimingOf(probe(DelayBucket.HOURS_24, completedAt = CITA)).shouldNotBeNull()
        puntual.effectiveDelay shouldBe Duration.ofHours(24)
        puntual.group.late shouldBe false

        // 40 h de retraso efectivo: pasada la gracia del 25 %, se agrupa aparte y no se descarta (§95b)
        val tarde = probeTimingOf(probe(DelayBucket.HOURS_24, completedAt = CITA.plusSeconds(16 * 3_600)))
            .shouldNotBeNull()
        tarde.effectiveDelay shouldBe Duration.ofHours(40)
        tarde.group.late shouldBe true

        withClue("sin responder, lo que se deriva es la cuenta hasta ahora, con la misma aritmética") {
            probeTimingSoFar(probe(DelayBucket.DAYS_7), now = CITA).shouldNotBeNull()
                .effectiveDelay shouldBe Duration.ofDays(7)
        }
    }
})

/** La cita de la sonda: el fin de la lectura más el nominal de su ventana. */
private val CITA: Instant = Instant.parse("2026-09-26T10:00:00Z")

/** Una fila de `retention_probe` con su ventana y, si se responde, cuándo. */
private fun probe(
    bucket: DelayBucket,
    completedAt: Instant? = null,
) = RetentionProbeRecord(
    id = "p1",
    originSessionId = "s1",
    originBlockId = null,
    scheduledFor = CITA,
    completedAt = completedAt,
    delayBucket = bucket,
    score = null,
    questionSetId = "qs1",
    notifiedAt = null,
)
