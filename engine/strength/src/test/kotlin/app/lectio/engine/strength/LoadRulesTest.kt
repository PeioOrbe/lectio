package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthPreferences
import app.lectio.engine.strength.StrengthFixtures.disc
import app.lectio.engine.strength.StrengthFixtures.reading
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * La carga desde los discos leídos, regla a regla, con el inventario de fábrica del usuario —dos de cada, de 5, 10, 15
 * y 20 kg— y su barra de 20 kg (encargo §2): cada razón de duda con su fila, y la carga que se propone en cada caso.
 */
class LoadRulesTest : StringSpec({
    val inventory = StrengthPreferences.DEFAULT_DISCS

    fun verdict(
        reading: LoadReading?,
        threshold: Double = 0.8,
        discs: List<DiscSpec> = inventory,
    ): LoadVerdict = LoadRules.verdict(reading, discs, barKg = 20.0, threshold = threshold)

    fun doubtful(
        bestGuessKg: Double?,
        vararg reasons: LoadDoubt,
    ): LoadVerdict = LoadVerdict.Doubtful(bestGuessKg = bestGuessKg, reasons = reasons.toSet())

    "dos lados iguales: la barra más dos veces un lado" {
        verdict(reading(listOf(20.0, 10.0), confidence = 0.9)) shouldBe LoadVerdict.Read(kg = 80.0, confidence = 0.9)
    }

    "la barra sola es la barra: una serie con la barra vacía es de 20 kg" {
        verdict(reading(emptyList())) shouldBe LoadVerdict.Read(kg = 20.0, confidence = 0.9)
    }

    "con el inventario del usuario el tope es 120 kg: cuatro discos por lado, de mayor a menor" {
        verdict(reading(listOf(20.0, 15.0, 10.0, 5.0))) shouldBe LoadVerdict.Read(kg = 120.0, confidence = 0.9)
    }

    "sin lectura: dudosa, y nada que proponer" {
        verdict(null) shouldBe doubtful(null, LoadDoubt.NO_READING)
    }

    "un lado ilegible: dudosa, y se propone el otro" {
        verdict(reading(left = listOf(20.0), right = null)) shouldBe doubtful(60.0, LoadDoubt.SIDE_UNREADABLE)
        verdict(reading(left = null, right = listOf(15.0))) shouldBe doubtful(50.0, LoadDoubt.SIDE_UNREADABLE)
    }

    "los dos lados ilegibles: nada que proponer" {
        verdict(reading(left = null, right = null)) shouldBe doubtful(null, LoadDoubt.SIDE_UNREADABLE)
    }

    "dos lados distintos: asimétrica, y no se propone ninguno de los dos" {
        verdict(reading(left = listOf(20.0, 10.0), right = listOf(20.0, 5.0))) shouldBe
            doubtful(null, LoadDoubt.ASYMMETRIC)
    }

    "un peso que no está en el inventario: dudosa, y se propone lo leído" {
        verdict(reading(listOf(25.0))) shouldBe doubtful(70.0, LoadDoubt.NOT_IN_INVENTORY)
    }

    "más discos de un peso de los que caben por lado: con dos de 20 en total, uno por lado" {
        verdict(reading(listOf(20.0, 20.0))) shouldBe doubtful(100.0, LoadDoubt.NOT_IN_INVENTORY)
        // un disco suelto no cabe en ningún lado: la carga es simétrica. Y con él solo, el inventario no da ni un disco
        // por lado (Σ count / 2 = 0), así que uno por lado son también demasiados: llegan las dos razones juntas
        verdict(reading(listOf(2.5)), discs = listOf(disc(2.5, 1))) shouldBe
            doubtful(25.0, LoadDoubt.NOT_IN_INVENTORY, LoadDoubt.TOO_MANY_DISCS)
    }

    "dos entradas del mismo peso suman sus discos" {
        val doubled = listOf(disc(20.0, 2), disc(20.0, 2))
        verdict(reading(listOf(20.0, 20.0)), discs = doubled) shouldBe LoadVerdict.Read(kg = 100.0, confidence = 0.9)
    }

    "un disco más pesado fuera de uno más ligero: dudosa; dos del mismo peso seguidos, no" {
        verdict(reading(listOf(10.0, 20.0))) shouldBe doubtful(80.0, LoadDoubt.OUTER_HEAVIER)
        verdict(reading(listOf(20.0, 20.0)), discs = listOf(disc(20.0, 4))) shouldBe
            LoadVerdict.Read(kg = 100.0, confidence = 0.9)
    }

    "con el inventario del usuario no caben cinco discos por lado: demasiados, y alguno repetido de más" {
        verdict(reading(listOf(20.0, 15.0, 10.0, 5.0, 5.0))) shouldBe
            doubtful(130.0, LoadDoubt.TOO_MANY_DISCS, LoadDoubt.NOT_IN_INVENTORY)
    }

    "el tope de discos por lado sale del inventario y no de un número fijo: con más discos, caben más" {
        // 5 kg × 8 y 2,5 kg × 2: cuatro y uno por lado, cinco en total
        val discs = listOf(disc(5.0, 8), disc(2.5, 2))
        verdict(reading(listOf(5.0, 5.0, 5.0, 5.0, 2.5)), discs = discs) shouldBe
            LoadVerdict.Read(kg = 65.0, confidence = 0.9)
        verdict(reading(listOf(5.0, 5.0, 5.0, 5.0, 2.5, 2.5)), discs = discs) shouldBe
            doubtful(70.0, LoadDoubt.TOO_MANY_DISCS, LoadDoubt.NOT_IN_INVENTORY)
    }

    "sin la tarjeta de referencia el color no está calibrado: dudosa" {
        verdict(reading(listOf(20.0, 10.0), cardVisible = false)) shouldBe doubtful(80.0, LoadDoubt.CARD_NOT_VISIBLE)
    }

    "con la confianza por debajo del umbral, dudosa; justo en el umbral, se lee" {
        verdict(reading(listOf(20.0, 10.0), confidence = 0.5)) shouldBe doubtful(80.0, LoadDoubt.LOW_CONFIDENCE)
        verdict(reading(listOf(20.0, 10.0), confidence = 0.75), threshold = 0.75) shouldBe
            LoadVerdict.Read(kg = 80.0, confidence = 0.75)
    }

    "todas las razones a la vez, no solo la primera" {
        // de dentro afuera: el 20 fuera del 10 y el 25 fuera del 20, el 25 no existe, dos de 5 y cinco discos
        val left = listOf(10.0, 20.0, 25.0, 5.0, 5.0)
        verdict(reading(left = left, right = null, confidence = 0.1, cardVisible = false)) shouldBe doubtful(
            150.0,
            LoadDoubt.CARD_NOT_VISIBLE,
            LoadDoubt.LOW_CONFIDENCE,
            LoadDoubt.SIDE_UNREADABLE,
            LoadDoubt.TOO_MANY_DISCS,
            LoadDoubt.NOT_IN_INVENTORY,
            LoadDoubt.OUTER_HEAVIER,
        )
    }

    "una carga dudosa dice por qué" {
        shouldThrow<IllegalArgumentException> { LoadVerdict.Doubtful(bestGuessKg = 80.0, reasons = emptySet()) }
    }

    "una lectura imposible no se construye: un disco que no pesa, o una confianza fuera de 0..1" {
        shouldThrow<IllegalArgumentException> { reading(listOf(20.0), confidence = 1.5) }
        shouldThrow<IllegalArgumentException> { reading(listOf(20.0), confidence = Double.NaN) }
        shouldThrow<IllegalArgumentException> { reading(listOf(0.0)) }
        shouldThrow<IllegalArgumentException> { reading(left = listOf(20.0), right = listOf(-20.0)) }
        shouldThrow<IllegalArgumentException> { reading(listOf(Double.NaN)) }
    }

    "una barra, un umbral o un inventario imposibles se rechazan" {
        val ok = reading(listOf(20.0))
        shouldThrow<IllegalArgumentException> { LoadRules.verdict(ok, inventory, barKg = Double.NaN, threshold = 0.8) }
        shouldThrow<IllegalArgumentException> { LoadRules.verdict(ok, inventory, barKg = -20.0, threshold = 0.8) }
        shouldThrow<IllegalArgumentException> { LoadRules.verdict(ok, inventory, barKg = 20.0, threshold = 1.2) }
        shouldThrow<IllegalArgumentException> { verdict(ok, discs = listOf(disc(20.0, -2))) }
        shouldThrow<IllegalArgumentException> { verdict(ok, discs = listOf(disc(0.0, 2))) }
    }
})
