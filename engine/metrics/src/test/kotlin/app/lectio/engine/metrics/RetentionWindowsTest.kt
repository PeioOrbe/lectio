package app.lectio.engine.metrics

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant

/**
 * **El plazo de las ventanas de retención y qué cuenta como una respuesta a tiempo** (docs/06 §7,
 * docs/10 §95b).
 *
 * Lo que se vigila no es la aritmética —esa es una resta— sino las dos cosas que la hacen honesta: que
 * el retraso se cuente **desde el fin de la lectura** y no desde la cita, que es el contrato del que
 * depende poder derivarlo sin columna (`RetentionProbeEntity.scheduledFor`), y que **ninguna
 * clasificación pueda perderlo**, ni la de dentro ni la de fuera.
 */
class RetentionWindowsTest : StringSpec({

    // El fin de la lectura del que cuelgan los dos plazos. Todas las citas se construyen sobre él,
    // como manda el contrato: nunca con el reloj de quien programa.
    val fin = Instant.parse("2026-09-24T18:00:00Z")

    val citas = Arb.element(DelayBucket.HOURS_24, DelayBucket.DAYS_7)

    // De dos días antes de la cita a treinta después: cubre lo puntual, la gracia de las dos ventanas
    // y un olvido largo, y deja pasar el caso imposible de responder antes de tiempo, que no se
    // recorta a cero (ver el KDoc de WithinWindow).
    val desviaciones = Arb.long(-2_880L, 43_200L)

    fun nominal(bucket: DelayBucket): Duration = checkNotNull(RetentionWindows.nominalOf(bucket))

    fun gracia(bucket: DelayBucket): Duration = checkNotNull(RetentionWindows.graceLimit(bucket))

    fun cita(bucket: DelayBucket): Instant = fin.plus(nominal(bucket))

    "las ventanas con cita son las dos largas, con su plazo y en orden de plazo" {
        // El orden es contrato: quien programa las sondas de una lectura las escribe recorriendo esto.
        // Va por `toList()` a propósito: comparar el `keys` pelado lo rechaza kotest —un `Set` no promete
        // orden de iteración—, y aquí el orden es justo lo que se está afirmando.
        RetentionWindows.nominals.keys.toList() shouldContainExactly
            listOf(DelayBucket.HOURS_24, DelayBucket.DAYS_7)
        RetentionWindows.nominalOf(DelayBucket.HOURS_24) shouldBe Duration.ofHours(24)
        RetentionWindows.nominalOf(DelayBucket.DAYS_7) shouldBe Duration.ofDays(7)
    }

    "la inmediata y la de diez minutos no son citas: no tienen plazo ni gracia" {
        // No es que falte el dato: no son citas que espere nadie. La inmediata la responde el lector
        // al terminar el paso y la de diez minutos la sirve la propia sesión (docs/06 §7).
        RetentionWindows.nominalOf(DelayBucket.IMMEDIATE).shouldBeNull()
        RetentionWindows.nominalOf(DelayBucket.MIN_10).shouldBeNull()
        RetentionWindows.graceLimit(DelayBucket.IMMEDIATE).shouldBeNull()
        RetentionWindows.graceLimit(DelayBucket.MIN_10).shouldBeNull()
    }

    "pedir el retraso de una ventana sin cita falla, no devuelve la diferencia pelada" {
        // Devolver `completedAt − scheduledFor` para MIN_10 daría un número plausible que no es el
        // retraso efectivo de nada: el de esa ventana sale de `answer.answeredAt` menos el fin de la
        // lectura, no de una cita que no existe.
        shouldThrow<IllegalArgumentException> {
            RetentionWindows.effectiveDelay(fin, fin.plus(Duration.ofMinutes(12)), DelayBucket.MIN_10)
        }
        shouldThrow<IllegalArgumentException> {
            RetentionWindows.classify(fin, fin, DelayBucket.IMMEDIATE)
        }
    }

    "la gracia es el 25 % del plazo: 6 h en la de 24 h y 1 día y 18 h en la de 7" {
        gracia(DelayBucket.HOURS_24) shouldBe Duration.ofHours(6)
        gracia(DelayBucket.DAYS_7) shouldBe Duration.ofHours(42)
        withClue("es decir, se acepta como medida de su ventana hasta las 30 h y hasta 8,75 días") {
            nominal(DelayBucket.HOURS_24) + gracia(DelayBucket.HOURS_24) shouldBe Duration.ofHours(30)
            nominal(DelayBucket.DAYS_7) + gracia(DelayBucket.DAYS_7) shouldBe Duration.ofHours(210)
        }
    }

    "la proporción es la misma en las dos ventanas, que es lo que hace que un solo criterio valga" {
        checkAll(citas) { bucket ->
            gracia(bucket).multipliedBy(4L) shouldBe nominal(bucket)
        }
    }

    "el caso del documento: una de 24 h respondida a las 40 h se agrupa aparte con su retraso real" {
        // docs/06 §7, literal: «Una prueba de 24 h respondida a las 40 h se registra con su retraso
        // real y se agrupa aparte». Con la gracia en 30 h, las 40 h caen fuera.
        val timing = RetentionWindows.classify(
            scheduledFor = cita(DelayBucket.HOURS_24),
            completedAt = fin.plus(Duration.ofHours(40)),
            bucket = DelayBucket.HOURS_24,
        )

        timing.shouldBeInstanceOf<RetentionTiming.Late>()
        timing.effectiveDelay shouldBe Duration.ofHours(40)
        timing.overshoot shouldBe Duration.ofHours(16)
        timing.graceLimit shouldBe Duration.ofHours(6)
        withClue("y el grupo no puede dar la ventana sin decir que llegó fuera") {
            timing.group shouldBe RetentionGroup(DelayBucket.HOURS_24, late = true)
        }
    }

    "justo en el límite cuenta como dentro, y un nanosegundo después ya no" {
        val enPunto = RetentionWindows.classify(
            scheduledFor = cita(DelayBucket.HOURS_24),
            completedAt = fin.plus(Duration.ofHours(30)),
            bucket = DelayBucket.HOURS_24,
        )
        val unNano = RetentionWindows.classify(
            scheduledFor = cita(DelayBucket.HOURS_24),
            completedAt = fin.plus(Duration.ofHours(30)).plusNanos(1),
            bucket = DelayBucket.HOURS_24,
        )

        enPunto.shouldBeInstanceOf<RetentionTiming.WithinWindow>()
        unNano.shouldBeInstanceOf<RetentionTiming.Late>()
        withClue("el empate está dentro, pero las dos siguen trayendo el retraso real") {
            enPunto.effectiveDelay shouldBe Duration.ofHours(30)
            unNano.effectiveDelay shouldBe Duration.ofHours(30).plusNanos(1)
        }
    }

    "el retraso cuenta desde el fin de la lectura, no desde la cita" {
        // Es el contrato de `RetentionProbeEntity.scheduledFor`: si esta propiedad se rompiera, una
        // sonda de 7 días respondida puntual diría «0» en vez de «7 días», y la curva de olvido
        // pondría todos sus puntos en el origen.
        checkAll(citas, desviaciones) { bucket, minutos ->
            val completada = cita(bucket).plus(Duration.ofMinutes(minutos))

            RetentionWindows.effectiveDelay(cita(bucket), completada, bucket) shouldBe
                Duration.between(fin, completada)
        }
    }

    "clasificar no toca el retraso: los dos casos traen el mismo que la fórmula" {
        // Lo que el tipo existe para garantizar. Si la rama de fuera de plazo se quedara con el
        // nominal, o con la diferencia sobre la cita, aquí se vería.
        checkAll(citas, desviaciones) { bucket, minutos ->
            val completada = cita(bucket).plus(Duration.ofMinutes(minutos))
            val timing = RetentionWindows.classify(cita(bucket), completada, bucket)

            timing.effectiveDelay shouldBe RetentionWindows.effectiveDelay(cita(bucket), completada, bucket)
            timing.overshoot shouldBe Duration.ofMinutes(minutos)
            timing.effectiveDelay shouldBe timing.overshoot + nominal(bucket)
        }
    }

    "el grupo lleva siempre la ventana pegada al dentro/fuera, y los dos concuerdan con el caso" {
        checkAll(citas, desviaciones) { bucket, minutos ->
            val completada = cita(bucket).plus(Duration.ofMinutes(minutos))
            val timing = RetentionWindows.classify(cita(bucket), completada, bucket)
            val fuera = when (timing) {
                is RetentionTiming.Late -> true
                is RetentionTiming.WithinWindow -> false
            }

            timing.group.bucket shouldBe bucket
            timing.group.late shouldBe fuera
            withClue("y el corte es el de la gracia, no otro") {
                fuera shouldBe (timing.overshoot > gracia(bucket))
            }
        }
    }

    "responder más tarde nunca da un retraso menor" {
        checkAll(citas, desviaciones, desviaciones) { bucket, unos, otros ->
            val antes = cita(bucket).plus(Duration.ofMinutes(minOf(unos, otros)))
            val despues = cita(bucket).plus(Duration.ofMinutes(maxOf(unos, otros)))

            val primero = RetentionWindows.effectiveDelay(cita(bucket), antes, bucket)
            val segundo = RetentionWindows.effectiveDelay(cita(bucket), despues, bucket)

            (segundo >= primero) shouldBe true
        }
    }

    "una sonda sin responder no tiene retraso: null, que no es un cero" {
        // Saltarse una sonda no cuenta como fallo (docs/06 §7). Un cero aquí sería una medida
        // inventada, y además la más engañosa: «la contestó al instante».
        RetentionWindows.classify(sonda(completedAt = null)).shouldBeNull()
    }

    "una sonda respondida sin puntuación tiene su retraso igual" {
        // `score = null` con `completedAt` puesto es «sin medir» y no una incoherencia: la sonda se
        // respondió y no salió nada que puntuar. El retraso es del reloj, no de la puntuación.
        val timing = RetentionWindows.classify(
            sonda(completedAt = fin.plus(Duration.ofHours(25)), score = null),
        ).shouldNotBeNull()

        timing.shouldBeInstanceOf<RetentionTiming.WithinWindow>()
        timing.effectiveDelay shouldBe Duration.ofHours(25)
    }
})

/** Una fila de `retention_probe` con su cita puesta sobre el fin de la lectura, como manda el contrato. */
private fun sonda(
    completedAt: Instant?,
    score: Double? = null,
    bucket: DelayBucket = DelayBucket.HOURS_24,
) = RetentionProbeRecord(
    id = "p1",
    originSessionId = "s1",
    originBlockId = "b1",
    scheduledFor = Instant.parse("2026-09-24T18:00:00Z").plus(checkNotNull(RetentionWindows.nominalOf(bucket))),
    completedAt = completedAt,
    delayBucket = bucket,
    score = score,
    questionSetId = "qs1",
    notifiedAt = null,
)
