package app.lectio.feature.settings

import app.lectio.core.model.DeferredRetentionLimits
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.round

/** Los pasos decimales no acumulan error binario y no se salen del rango. */
class SettingsStepsTest : StringSpec({
    "diez pasos de 0,05 desde 0 dan exactamente 0,50, y diez hacia atrás vuelven a 0" {
        var v = 0.0
        repeat(10) { v = SettingsSteps.stepped(v, 0.05, +1, 0.0..1.0) }
        v shouldBe 0.5
        repeat(10) { v = SettingsSteps.stepped(v, 0.05, -1, 0.0..1.0) }
        v shouldBe 0.0
    }

    "cualquier secuencia de pasos deja dos decimales exactos y queda dentro del rango" {
        checkAll(
            Arb.double(0.0, 6.0, includeNaNs = false),
            Arb.element(0.01, 0.05, 0.5),
            Arb.int(-40, 40),
        ) { start, step, n ->
            var v = SettingsSteps.stepped(start, step, 0, 0.0..6.0) // el valor de partida también se cuantiza
            repeat(kotlin.math.abs(n)) { v = SettingsSteps.stepped(v, step, if (n < 0) -1 else 1, 0.0..6.0) }
            round(v * 100) / 100 shouldBe v
            v shouldBeGreaterThanOrEqual 0.0
            v shouldBeLessThanOrEqual 6.0
        }
    }

    "en Float también: el tamaño de letra sube de dos en dos sin restos" {
        var sp = 34f
        repeat(15) { sp = SettingsSteps.stepped(sp, 2f, +1, 18f..64f) }
        sp shouldBe 64f
        sp = SettingsSteps.stepped(sp, 2f, +1, 18f..64f)
        sp shouldBe 64f
    }

    "la distancia a la pantalla: «+» sin introducir da el mínimo y sube de uno en uno hasta el máximo" {
        SettingsSteps.eyeDistanceUp(EyeDistanceLimits.NOT_ENTERED) shouldBe 20
        SettingsSteps.eyeDistanceUp(20) shouldBe 21
        SettingsSteps.eyeDistanceUp(79) shouldBe 80
        SettingsSteps.eyeDistanceUp(80) shouldBe 80
    }

    "la distancia a la pantalla: «−» baja de uno en uno, y en el mínimo vuelve a «sin introducir»" {
        SettingsSteps.eyeDistanceDown(21) shouldBe 20
        SettingsSteps.eyeDistanceDown(80) shouldBe 79
        SettingsSteps.eyeDistanceDown(20) shouldBe EyeDistanceLimits.NOT_ENTERED
        SettingsSteps.eyeDistanceDown(EyeDistanceLimits.NOT_ENTERED) shouldBe EyeDistanceLimits.NOT_ENTERED
    }

    // Fase 7 (docs/10 §94b): la hora del aviso, con «sin aviso» debajo de la primera hora del día.
    "la hora del aviso: «+» sin aviso da la primera hora del día y sube hasta la última" {
        SettingsSteps.notificationHourUp(null) shouldBe DeferredRetentionLimits.MIN_HOUR
        SettingsSteps.notificationHourUp(0) shouldBe 1
        SettingsSteps.notificationHourUp(22) shouldBe DeferredRetentionLimits.MAX_HOUR
        SettingsSteps.notificationHourUp(23) shouldBe DeferredRetentionLimits.MAX_HOUR
    }

    "la hora del aviso: «−» baja de hora en hora, y en la primera vuelve a «sin aviso»" {
        SettingsSteps.notificationHourDown(23) shouldBe 22
        SettingsSteps.notificationHourDown(1) shouldBe 0
        SettingsSteps.notificationHourDown(0) shouldBe null
        SettingsSteps.notificationHourDown(null) shouldBe null
    }

    "lo que piden «+» y «−» en la hora sobrevive a los ajustes coherentes: «sin aviso» se guarda" {
        val hours: List<Int?> = listOf(null) + DeferredRetentionLimits.HOURS.toList()
        hours.forEach { hour ->
            val asked = listOf(SettingsSteps.notificationHourDown(hour), SettingsSteps.notificationHourUp(hour))
            asked.forEach { value ->
                UserPreferences(deferredRetentionNotificationHour = value)
                    .coherent().deferredRetentionNotificationHour shouldBe value
            }
        }
    }

    "lo que piden «+» y «−» sobrevive a los ajustes coherentes: «sin introducir» se alcanza y se guarda" {
        (EyeDistanceLimits.NOT_ENTERED..EyeDistanceLimits.MAX_CM)
            .filter { it == EyeDistanceLimits.NOT_ENTERED || it >= EyeDistanceLimits.MIN_CM }
            .forEach { cm ->
                listOf(SettingsSteps.eyeDistanceDown(cm), SettingsSteps.eyeDistanceUp(cm)).forEach { asked ->
                    UserPreferences(eyeDistanceCm = asked).coherent().eyeDistanceCm shouldBe asked
                }
            }
    }
})
