package app.lectio.qgen.local

import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/** La forma gramatical de una palabra por su terminación (docs/06 §3.1, G910, G914): lo que empareja distractores. */
class GrammaticalShapeTest : StringSpec({

    "las terminaciones con nombre, y el plural o la última letra para el resto" {
        listOf(
            "casa" to "-a",
            "casas" to "-as",
            "aviso" to "-o",
            "avisos" to "-os",
            "importante" to "-e",
            "importantes" to "-es",
            "ciudad" to "N_DAD",
            "ciudades" to "N_DAD_PL",
            "libertad" to "N_DAD",
            "actitud" to "N_DAD",
            "nación" to "N_ION",
            "naciones" to "N_ION_PL",
            "decisión" to "N_ION",
            "movimiento" to "N_MIENTO",
            "movimientos" to "N_MIENTO_PL",
            "registró" to "PRET",
            "cedió" to "PRET",
            "subieron" to "PRET_PL",
            "llegaron" to "PRET_PL",
            "dirigía" to "IMPF",
            "hablaban" to "IMPF_PL",
            "hablabas" to "IMPF_2",
            "comería" to "COND",
            "comerían" to "COND_PL",
            "llegará" to "FUT",
            "vivirán" to "FUT_PL",
            "lentamente" to "ADV",
            "medir" to "INF",
            "lugar" to "INF",
            "mujer" to "INF",
            "formando" to "GER",
            "cediendo" to "GER",
            "hermoso" to "ADJ_O",
            "activo" to "ADJ_O",
            "hermosas" to "ADJ_AS",
            "activa" to "ADJ_A",
            "amable" to "ADJ_E",
            "posibles" to "ADJ_ES",
            "crecida" to "PART_A",
            "crecidas" to "PART_AS",
            "depositado" to "PART_O",
            "corazón" to "ON",
            "corazones" to "ON_PL",
            "animal" to "AL",
            "animales" to "AL_PL",
            "turismo" to "ISMO",
            "artista" to "ISTA",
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

    "los numerales con letras son una forma propia, y no la de su última letra" {
        listOf("cuatro", "treinta", "millones", "veintidós", "cien", "mil", "doscientas", "docena").forAll {
            GrammaticalShape.of(it) shouldBe GrammaticalShape.NUMERAL
        }
        // los ordinales son adjetivos, y van con su terminación
        GrammaticalShape.of("segunda") shouldBe "-a"
        GrammaticalShape.of("primero") shouldBe "-o"
    }

    "un infinitivo o un gerundio con pronombre pegado es el verbo que es" {
        // («verlo» no: con una letra de stem la regla no ve terminación, como en «dado»)
        listOf("alimentarse", "tenerlo", "decirles", "ponernos", "hacerse").forAll {
            GrammaticalShape.of(it) shouldBe "INF"
        }
        listOf("levantándose", "siéndolo", "diciéndole", "llevándome", "yéndose").forAll {
            GrammaticalShape.of(it) shouldBe "GER"
        }
        // y lo que acaba igual sin ser un verbo con pronombre no se confunde: «la» y «te» no se pegan
        GrammaticalShape.of("charla") shouldBe "-a"
        GrammaticalShape.of("perla") shouldBe "-a"
        GrammaticalShape.of("parte") shouldBe "-e"
        GrammaticalShape.of("muerte") shouldBe "-e"
    }

    "un stem demasiado corto no hace terminación: «dado» no es un participio, es una palabra en -o" {
        GrammaticalShape.of("dado") shouldBe "-o"
        GrammaticalShape.of("tomado") shouldBe "PART_O"
        GrammaticalShape.of("ida") shouldBe "-a"
        GrammaticalShape.of("salida") shouldBe "PART_A"
    }

    "la caja no cuenta: «Marta» y «marta» tienen la misma forma" {
        checkAll(Arb.string(1..12)) { word ->
            GrammaticalShape.of(word) shouldBe GrammaticalShape.of(word.lowercase())
            GrammaticalShape.of(word) shouldBe GrammaticalShape.of(word.uppercase())
        }
    }
})
