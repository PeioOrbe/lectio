package app.lectio.data.sessions

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import java.time.ZoneId

/**
 * Cuándo sale el aviso de una sonda (docs/10 §94b).
 *
 * Lo que se vigila es lo que haría falso el significado del retraso: **que el aviso no se ponga nunca
 * antes de la cita** —si se pusiera, el lector abriría una sonda que `RetentionRepository.due` todavía no
 * devuelve, y el `overshoot` negativo que `RetentionTiming` describe como imposible dejaría de serlo— y
 * que «sin hora» sea de verdad «sin aviso» y no las 00:00, que es una hora válida.
 *
 * La zona es Madrid en todos los casos: el aviso es de reloj de pared, y con UTC no se distinguiría una
 * hora local de un instante.
 */
class RetentionAlertTimeTest : StringSpec({

    val madrid = ZoneId.of("Europe/Madrid")

    "sin hora elegida no hay aviso" {
        // El valor de fábrica (docs/10 §141b): la sonda espera a que el lector abra la app.
        RetentionAlertTime.alertAt(Instant.parse("2026-09-26T12:00:00Z"), hour = null, zone = madrid) shouldBe null
    }

    "una hora fuera del reloj de 24 horas tampoco avisa, y no se recorta al borde" {
        // `UserPreferences.coherent` ya la deja en null, así que aquí no debería llegar; si llega, quedarse
        // sin aviso es honesto y avisar a las 23:00 porque alguien guardó un 30 no lo sería.
        val cita = Instant.parse("2026-09-26T12:00:00Z")
        RetentionAlertTime.alertAt(cita, hour = 24, zone = madrid) shouldBe null
        RetentionAlertTime.alertAt(cita, hour = -1, zone = madrid) shouldBe null
    }

    "si la hora elegida aún no ha pasado el día de la cita, avisa ese mismo día" {
        // Cita a las 10:00 de Madrid (08:00Z en verano), aviso a las 21:00 locales.
        val cita = Instant.parse("2026-09-26T08:00:00Z")

        val aviso = RetentionAlertTime.alertAt(cita, hour = 21, zone = madrid)

        aviso shouldBe Instant.parse("2026-09-26T19:00:00Z")
    }

    "si la hora elegida ya pasó, el aviso salta al día siguiente" {
        // Cita a las 22:00 de Madrid, aviso a las 9:00: no se avisa a las 9:00 de esa mañana, que fue
        // antes de que la sonda existiera, sino a las 9:00 de la mañana siguiente.
        val cita = Instant.parse("2026-09-26T20:00:00Z")

        val aviso = RetentionAlertTime.alertAt(cita, hour = 9, zone = madrid)

        aviso shouldBe Instant.parse("2026-09-27T07:00:00Z")
        withClue("y el retraso sobre la cita pasa la gracia del 25 % de la ventana de 24 h: se agrupará aparte") {
            aviso!!.epochSecond - cita.epochSecond shouldBeGreaterThanOrEqualTo 6 * 3_600L
        }
    }

    "una cita que cae justo en la hora elegida avisa en ese instante" {
        // El empate cuenta como «no ha pasado»: esperar un día por un segundo sería absurdo.
        val cita = Instant.parse("2026-09-26T07:00:00Z") // 09:00 en Madrid

        RetentionAlertTime.alertAt(cita, hour = 9, zone = madrid) shouldBe cita
    }

    "el aviso nunca se pone antes de la cita, sea la hora que sea" {
        // Es el invariante del que depende que el retraso signifique algo: avisar antes de la cita
        // ofrecería una sonda que `due` no devuelve, y la pantalla no tendría nada que servir.
        // Semilla fija: un test que falla una vez de cada cien no se puede depurar
        // (`.claude/rules/tests.md`).
        checkAll(
            PropTestConfig(seed = 20_260_926L, iterations = 300),
            Arb.long(min = 0L, max = 5L * 365 * 24 * 3_600),
            Arb.int(min = 0, max = 23),
        ) { segundos, hora ->
            val cita = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(segundos)
            val aviso = RetentionAlertTime.alertAt(cita, hour = hora, zone = madrid)!!

            withClue("cita $cita, hora $hora, aviso $aviso") {
                aviso shouldBeGreaterThanOrEqualTo cita
                // Y nunca más de un día de pared por delante: si lo fuera, una sonda podría quedarse
                // esperando su aviso mucho después de haber vencido.
                (aviso.epochSecond - cita.epochSecond) shouldBeLessThanOrEqualTo 25 * 3_600L
            }
        }
    }
})
