package app.lectio.engine.metrics

import app.lectio.core.model.QuestionType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.checkAll

/**
 * La medida de la comprensión (docs/04 §7.1, docs/06 §6). Las dos escalas, los pesos por tipo y la
 * trampa fuera del porcentaje.
 */
class ComprehensionTest : StringSpec({

    fun item(
        type: QuestionType,
        ok: Boolean,
        trap: Boolean = false,
    ) = ScoredItem(type, ok, trap)

    "el caso del documento: un 60 % bruto con cuatro opciones es un 47 % corregido" {
        corrected(0.60, 4) shouldBe (0.4667 plusOrMinus 0.0001)
    }

    "el objetivo del 85 % bruto son 80 puntos corregidos" {
        // Es la conversión que hace docs/10 §175a: el umbral se fija en bruto, que es lo que se ve,
        // y el ajuste psicométrico lo convierte cuando lo necesita.
        corrected(0.85, 4) shouldBe (0.80 plusOrMinus 0.0001)
    }

    "acertar justo el azar es cero, y por debajo no baja de cero" {
        corrected(0.25, 4) shouldBe 0.0
        corrected(0.0, 4) shouldBe 0.0
        corrected(0.10, 4) shouldBe 0.0
    }

    "con menos opciones el azar pesa más y la corrección muerde más" {
        val cuatro = corrected(0.60, 4)
        val tres = corrected(0.60, 3)
        withClue("con tres opciones el azar es el 33 %, así que el mismo bruto vale menos") {
            cuatro shouldBeGreaterThan tres
        }
    }

    "la corregida nunca sale del intervalo, sea cual sea la entrada" {
        checkAll(Arb.numericDouble(0.0, 1.0), Arb.int(2, 10)) { raw, k ->
            val c = corrected(raw, k)
            (c in 0.0..1.0) shouldBe true
        }
    }

    "una comprensión que no es un número se rechaza, no se recorta a cero" {
        // Un NaN aquí solo puede venir de un fallo de quien lo calculó. Recortarlo a cero sería
        // guardar un cero que nadie midió, y un cero significa «no entendió nada».
        shouldThrow<IllegalArgumentException> { corrected(Double.NaN, 4) }
        shouldThrow<IllegalArgumentException> { corrected(Double.POSITIVE_INFINITY, 4) }
    }

    "los pesos de docs/06 §6: fallar la idea principal cuesta más que fallar un detalle" {
        val fallaIdea = Comprehension.of(
            listOf(
                item(QuestionType.MAIN_IDEA, false),
                item(QuestionType.DETAIL, true),
            ),
            optionCount = 4,
        )!!
        val fallaDetalle = Comprehension.of(
            listOf(
                item(QuestionType.MAIN_IDEA, true),
                item(QuestionType.DETAIL, false),
            ),
            optionCount = 4,
        )!!

        withClue("1,5 frente a 0,8: es deliberado, para que no se mantenga el 90 % reconociendo vocabulario") {
            fallaDetalle.raw shouldBeGreaterThan fallaIdea.raw
        }
        fallaIdea.raw shouldBe (0.8 / 2.3 plusOrMinus 0.0001)
    }

    "los seis tipos, uno de cada, suman 7,3 y aciertarlos todos es un 100 %" {
        val todos = QuestionType.entries.map { item(it, ok = true) }

        val c = Comprehension.of(todos, optionCount = 4)!!
        c.raw shouldBe 1.0
        c.corrected shouldBe 1.0
        c.scoredItems shouldBe 6
    }

    "la trampa no entra en el porcentaje, ni acertada ni fallada" {
        val seis = QuestionType.entries.map { item(it, ok = true) }
        val conTrampaFallada = Comprehension.of(
            seis + item(QuestionType.LITERAL, ok = false, trap = true),
            optionCount = 4,
        )!!

        withClue("acertar los seis que puntúan es un 100 % aunque la trampa se falle (docs/06 §3.1)") {
            conTrampaFallada.raw shouldBe 1.0
            conTrampaFallada.scoredItems shouldBe 6
        }
        withClue("pero se dice, porque es el aviso de que puede estar adivinando") {
            conTrampaFallada.trapFailed shouldBe true
        }
    }

    "si la trampa contara, un 100 % se leería como un 88 %" {
        // El número que da el informe del piloto: con la trampa dentro como LITERAL de peso 1,0,
        // el denominador pasa de 7,3 a 8,3. Este test es la razón de que `isTrap` exista.
        val comoSiContara = 7.3 / 8.3

        comoSiContara shouldBe (0.88 plusOrMinus 0.005)
    }

    "sin ítems que puntúen no hay medida, y eso no es un cero" {
        // docs/10 §80b: una sesión sin medida es honesta; una con medida falsa envenena el modelo
        // adaptativo durante semanas.
        Comprehension.of(emptyList(), optionCount = 4).shouldBeNull()
        Comprehension.of(listOf(item(QuestionType.LITERAL, true, trap = true)), optionCount = 4).shouldBeNull()
    }

    "unos pesos a medida mandan sobre los de por defecto" {
        val soloIdea = mapOf(QuestionType.MAIN_IDEA to 1.0, QuestionType.DETAIL to 0.0)

        val c = Comprehension.of(
            listOf(item(QuestionType.MAIN_IDEA, true), item(QuestionType.DETAIL, false)),
            optionCount = 4,
            weights = soloIdea,
        )!!
        c.raw shouldBe 1.0
    }
})
