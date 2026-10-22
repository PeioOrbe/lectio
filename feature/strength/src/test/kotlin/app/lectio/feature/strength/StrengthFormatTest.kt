package app.lectio.feature.strength

import app.lectio.domain.strength.StrengthPreflight
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.util.Locale

/**
 * Cómo dicen las pantallas de la fuerza las duraciones, el tiempo que corre y los tamaños (`StrengthFormat.kt`): hacia
 * abajo siempre —nunca más de lo que se grabó ni de lo que se subió— y con la unidad que toca.
 */
class StrengthFormatTest : StringSpec({

    "las duraciones van en segundos, en minutos o en horas con minutos, hacia abajo" {
        val rows = listOf(
            0L to DurationParts.Seconds(0),
            59_999_999L to DurationParts.Seconds(59),
            60_000_000L to DurationParts.Minutes(1),
            (41 * 60 + 59) * 1_000_000L to DurationParts.Minutes(41),
            3_600_000_000L to DurationParts.Hours(1, 0),
            (3_600 + 5 * 60 + 59) * 1_000_000L to DurationParts.Hours(1, 5),
            -5L to DurationParts.Seconds(0),
        )
        rows.forEach { (micros, expected) -> withClue(micros) { durationParts(micros) shouldBe expected } }
    }

    "el tiempo que corre: m:ss y, desde la hora, h:mm:ss; 0:00 antes del primer fotograma" {
        elapsedClock(null) shouldBe "0:00"
        elapsedClock(999_999L) shouldBe "0:00"
        elapsedClock(23L * 60_000_000 + 15_000_000) shouldBe "23:15"
        elapsedClock(3_600_000_000L + 2 * 60_000_000 + 3_000_000) shouldBe "1:02:03"
    }

    "el reloj no dice nunca más de lo que dice la duración" {
        checkAll(Arb.long(0L..20_000_000_000L)) { micros ->
            val shown = elapsedClock(micros).split(':').map { it.toLong() }.fold(0L) { acc, part -> acc * 60 + part }
            withClue(micros) { (shown * 1_000_000 <= micros) shouldBe true }
        }
    }

    "la velocidad y el recorrido, enteros y hacia abajo" {
        wholeAmount(41.9, Locale.forLanguageTag("es-ES")) shouldBe "41"
        wholeAmount(52.9, Locale.forLanguageTag("es-ES")) shouldBe "52"
        wholeAmount(1234.5, Locale.ENGLISH) shouldBe "1,234"
    }

    "los tamaños, en unidades decimales: megas con un decimal por debajo de 10, enteros hasta el giga, gigas con uno" {
        val spanish = Locale.forLanguageTag("es-ES")
        withClue("una grabación corta no se lee como la mitad: 1,98 MB es «1,9», no «1»") {
            sizeParts(1_976_551L, spanish) shouldBe SizeParts("1,9", SizeUnit.MB)
        }
        sizeParts(0L, spanish) shouldBe SizeParts("0,0", SizeUnit.MB)
        sizeParts(9_999_999L, spanish) shouldBe SizeParts("9,9", SizeUnit.MB)
        sizeParts(10_000_000L, spanish) shouldBe SizeParts("10", SizeUnit.MB)
        sizeParts(60_000_000L, spanish) shouldBe SizeParts("60", SizeUnit.MB)
        sizeParts(999_999_999L, spanish) shouldBe SizeParts("999", SizeUnit.MB)
        sizeParts(1_000_000_000L, spanish) shouldBe SizeParts("1,0", SizeUnit.GB)
        withClue("3,49 GB subidos no son «3,5»: una subida a medias no dice más de lo que lleva") {
            sizeParts(3_499_999_999L, spanish) shouldBe SizeParts("3,4", SizeUnit.GB)
        }
        sizeParts(3_400_000_000L, Locale.ENGLISH) shouldBe SizeParts("3.4", SizeUnit.GB)
    }

    "los kilos, sin ceros de más y con el separador del idioma; la pausa, en segundos y hacia abajo" {
        val spanish = Locale.forLanguageTag("es-ES")
        kgAmount(100.0, spanish) shouldBe "100"
        kgAmount(72.5, spanish) shouldBe "72,5"
        kgAmount(22.25, spanish) shouldBe "22,25"
        kgAmount(72.5, Locale.ENGLISH) shouldBe "72.5"
        secondsAmount(15_000, spanish) shouldBe "15"
        secondsAmount(12_500, spanish) shouldBe "12,5"
        withClue("12,59 s no son «12,6»: la pausa no se dice más larga de lo que fue") {
            secondsAmount(12_590, spanish) shouldBe "12,5"
        }
    }

    "el umbral del espacio se dice en gigas enteros: el de StrengthPreflight son 4" {
        wholeGigabytes(StrengthPreflight.MIN_FREE_BYTES) shouldBe 4L
    }
})
