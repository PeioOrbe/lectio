package app.lectio.qgen.local

import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/** La forma gramatical de una palabra por su terminación (docs/06 §3.1, G910): lo que empareja los distractores. */
class GrammaticalShapeTest : StringSpec({

    "las terminaciones con nombre, y el plural o la última letra para el resto" {
        listOf(
            "casa" to "-a",
            "casas" to "-as",
            "aviso" to "-o",
            "avisos" to "-os",
            "importante" to "-e",
            "importantes" to "-es",
            "ciudad" to "dad",
            "ciudades" to "dades",
            "libertad" to "tad",
            "actitud" to "tud",
            "nación" to "ción",
            "naciones" to "ciones",
            "decisión" to "sión",
            "movimiento" to "miento",
            "movimientos" to "mientos",
            "registró" to "ó",
            "cedió" to "ió",
            "subieron" to "ieron",
            "llegaron" to "aron",
            "dirigía" to "ía",
            "hablaban" to "aban",
            "comería" to "ería",
            "comerían" to "erían",
            "llegará" to "ará",
            "vivirán" to "irán",
            "lentamente" to "mente",
            "medir" to "ir",
            "lugar" to "ar",
            "mujer" to "er",
            "formando" to "ando",
            "cediendo" to "iendo",
            "hermoso" to "oso",
            "hermosas" to "osas",
            "activa" to "iva",
            "amable" to "able",
            "posibles" to "ibles",
            "crecida" to "ida",
            "crecidas" to "idas",
            "depositado" to "ado",
            "corazón" to "ón",
            "corazones" to "ones",
            "animal" to "al",
            "animales" to "ales",
            "turismo" to "ismo",
            "artista" to "ista",
            "papel" to "-l",
            "luz" to "-z",
            "tren" to "-n",
            "café" to "-é",
            "mes" to "-s",
            "gas" to "-s",
            "tribu" to "-?",
            "" to "-?",
        ).forAll { (word, shape) ->
            GrammaticalShape.of(word) shouldBe shape
        }
    }

    "un stem demasiado corto no hace terminación: «dado» no es un participio, es una palabra en -o" {
        GrammaticalShape.of("dado") shouldBe "-o"
        GrammaticalShape.of("tomado") shouldBe "ado"
        GrammaticalShape.of("ida") shouldBe "-a"
        GrammaticalShape.of("salida") shouldBe "ida"
    }

    "la caja no cuenta: «Marta» y «marta» tienen la misma forma" {
        checkAll(Arb.string(1..12)) { word ->
            GrammaticalShape.of(word) shouldBe GrammaticalShape.of(word.lowercase())
            GrammaticalShape.of(word) shouldBe GrammaticalShape.of(word.uppercase())
        }
    }
})
