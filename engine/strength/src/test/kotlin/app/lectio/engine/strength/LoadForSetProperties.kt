package app.lectio.engine.strength

import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.reading
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

/**
 * La lectura de la carga de una serie (encargo §3): la última que hizo el detector entre el final de la serie anterior
 * y el inicio de esta, con los dos extremos dentro; sin serie anterior, sin límite por abajo.
 */
class LoadForSetProperties : StringSpec({
    // Lecturas a lo largo de un minuto, de segundo en segundo para que caigan varias en el mismo instante, y cada una
    // con su confianza, para saber cuál se eligió.
    val batches = arbitrary { rs ->
        List(rs.random.nextInt(0, 16)) { index ->
            reading(listOf(20.0), confidence = index / 16.0, atMicros = rs.random.nextLong(0, 61) * SECOND)
        }
    }
    val instants = Arb.long(0L..60L).map { it * SECOND }

    "la elegida es la última de la ventana, y entre varias del mismo instante, la que llegó después" {
        checkAll(batches, instants, instants.orNull()) { readings, setStart, previousEnd ->
            val chosen = LoadForSet.readingFor(readings, setStart, previousEnd)
            val floor = previousEnd ?: Long.MIN_VALUE
            val inWindow = readings.filter { it.atMicros in floor..setStart }
            val latest = inWindow.maxOfOrNull { it.atMicros }
            if (latest == null) {
                chosen.shouldBeNull()
            } else {
                chosen shouldBeSameInstanceAs inWindow.last { it.atMicros == latest }
            }
        }
    }

    "sin serie anterior no hay límite por abajo: vale la última de antes de la primera rep" {
        val early = reading(listOf(20.0), atMicros = 2 * SECOND)
        val later = reading(listOf(15.0), atMicros = 8 * SECOND)
        LoadForSet.readingFor(listOf(later, early), 10 * SECOND, null) shouldBeSameInstanceAs later
    }

    "una lectura de durante la serie anterior o de después del inicio no vale, y los dos extremos cuentan" {
        val during = reading(listOf(20.0), atMicros = 20 * SECOND)
        val atEnd = reading(listOf(15.0), atMicros = 30 * SECOND)
        val atStart = reading(listOf(10.0), atMicros = 90 * SECOND)
        val afterStart = reading(listOf(5.0), atMicros = 91 * SECOND)
        LoadForSet.readingFor(listOf(during, atEnd), 90 * SECOND, 30 * SECOND) shouldBeSameInstanceAs atEnd
        val all = listOf(afterStart, atStart, atEnd, during)
        LoadForSet.readingFor(all, 90 * SECOND, 30 * SECOND) shouldBeSameInstanceAs atStart
        LoadForSet.readingFor(listOf(during, afterStart), 90 * SECOND, 30 * SECOND).shouldBeNull()
    }

    "sin ninguna en la ventana, ninguna; tampoco si la serie anterior acaba después de que empiece esta" {
        LoadForSet.readingFor(emptyList(), 10 * SECOND, null).shouldBeNull()
        val between = reading(listOf(20.0), atMicros = 5 * SECOND)
        LoadForSet.readingFor(listOf(between), 4 * SECOND, 6 * SECOND).shouldBeNull()
    }

    "dos en el mismo instante: la que llegó después" {
        val first = reading(listOf(20.0), confidence = 0.5, atMicros = 5 * SECOND)
        val second = reading(listOf(20.0), confidence = 0.625, atMicros = 5 * SECOND)
        LoadForSet.readingFor(listOf(first, second), 10 * SECOND, null) shouldBeSameInstanceAs second
    }
})
