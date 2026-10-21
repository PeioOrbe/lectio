package app.lectio.feature.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * El peso corporal de la tarjeta de los discos (capa E, G825; L2-10): **entre qué dos instantes vale**, que son los que
 * compara `BodyWeights.validFor` —su hora menos y más los días de los ajustes, de 24 h—, y no días de calendario. Un
 * peso apuntado el lunes 12 a las 8:00 no vale para una sesión del lunes 19 a las 19:00, aunque esté «a 7 días de esa
 * fecha»: lo que se enseña tiene que decir el 19 a las 8:00.
 */
class DiscsMappingTest : StringSpec({

    "el que vale ahora dice cuándo se apuntó y los dos instantes entre los que empiezan sus sesiones" {
        val view = DiscsMapping.bodyWeight(listOf(WEIGHT), StrengthPreferences(), at("2026-10-16T18:00:00Z"), UTC)

        view shouldBe BodyWeightView.Current(
            kg = 72.5,
            recordedAt = LocalDateTime.of(2026, 10, 12, 8, 0),
            validFrom = LocalDateTime.of(2026, 10, 5, 8, 0),
            validUntil = LocalDateTime.of(2026, 10, 19, 8, 0),
        )
    }

    "el último, cuando ya no vale, con sus mismos dos instantes: el 19 a las 19:00 queda fuera" {
        val view = DiscsMapping.bodyWeight(listOf(WEIGHT), StrengthPreferences(), at("2026-10-19T19:00:00Z"), UTC)

        withClue("a 7 días de su fecha, pero a más de 7 × 24 h de su hora: el motor no lo usa, y la tarjeta tampoco") {
            view.shouldBeInstanceOf<BodyWeightView.Stale>()
        }
        view.validUntil shouldBe LocalDateTime.of(2026, 10, 19, 8, 0)
    }

    "los extremos son los del motor: justo en el último instante todavía vale" {
        val view = DiscsMapping.bodyWeight(listOf(WEIGHT), StrengthPreferences(), at("2026-10-19T08:00:00Z"), UTC)

        view.shouldBeInstanceOf<BodyWeightView.Current>().validUntil shouldBe LocalDateTime.of(2026, 10, 19, 8, 0)
    }

    "con los días de los ajustes, que son los que congelará la próxima sesión" {
        val view = DiscsMapping.bodyWeight(
            listOf(WEIGHT),
            StrengthPreferences(bodyWeightValidityDays = 3),
            at("2026-10-13T08:00:00Z"),
            UTC,
        )

        view.shouldBeInstanceOf<BodyWeightView.Current>().validUntil shouldBe LocalDateTime.of(2026, 10, 15, 8, 0)
    }

    "cada extremo en la hora de su día: con un cambio de hora en medio no cae a la hora del apunte" {
        // Apuntado el miércoles 28 de octubre a las 8:00 en Madrid (7:00 en UTC, ya en invierno): el extremo de
        // atrás es el 21 a las 7:00 en UTC, que en Madrid, todavía en verano, son las 9:00.
        val weight = WEIGHT.copy(recordedAt = at("2026-10-28T07:00:00Z"))
        val view = DiscsMapping.bodyWeight(listOf(weight), StrengthPreferences(), at("2026-10-28T08:00:00Z"), MADRID)

        val current = view.shouldBeInstanceOf<BodyWeightView.Current>()
        current.recordedAt shouldBe LocalDateTime.of(2026, 10, 28, 8, 0)
        withClue("7 × 24 h antes del apunte, en la hora de Madrid de aquel día") {
            current.validFrom shouldBe LocalDateTime.of(2026, 10, 21, 9, 0)
        }
    }

    "sin ninguno apuntado, ninguno, con los días de los ajustes" {
        DiscsMapping.bodyWeight(emptyList(), StrengthPreferences(), at("2026-10-16T18:00:00Z"), UTC) shouldBe
            BodyWeightView.None(validityDays = 7)
    }
})

/** El peso de la maqueta: 72,5 kg, apuntado el lunes 12 de octubre a las 8:00 en UTC. */
private val WEIGHT = BodyWeightRecord(id = "peso", recordedAt = Instant.parse("2026-10-12T08:00:00Z"), kg = 72.5)

private val UTC: ZoneId = ZoneOffset.UTC
private val MADRID: ZoneId = ZoneId.of("Europe/Madrid")

private fun at(iso: String): Instant = Instant.parse(iso)

/** El extremo de atrás de lo que diga la tarjeta, sea el que vale o el último. */
private val BodyWeightView.validUntil: LocalDateTime?
    get() = when (this) {
        is BodyWeightView.Current -> validUntil
        is BodyWeightView.Stale -> validUntil
        else -> null
    }
