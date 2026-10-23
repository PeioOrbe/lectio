package app.lectio.qgen.local

import app.lectio.engine.tokenizer.Token
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** La clase de hueco que deja lo que hay a la izquierda de una palabra (docs/06 §3.1, G921). */
class SlotContextTest : StringSpec({

    /** La clase del hueco de la última palabra de [text], y lo que exige el determinante que la precede. */
    fun lastSlot(text: String): Pair<SlotKind, DeterminerAgreement?> {
        val tokens = tokensOf(text).filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        val left = tokens.getOrNull(tokens.lastIndex - 1)
        return SlotContext.kindOf(left, text) to SlotContext.agreementOf(left, text)
    }

    "tras un determinante o una preposición, un nombre; el determinante dice su género y su número" {
        lastSlot("llegó a la casa") shouldBe (SlotKind.NOMINAL to DeterminerAgreement('f', plural = false))
        lastSlot("llegó al canal") shouldBe (SlotKind.NOMINAL to DeterminerAgreement('m', plural = false))
        lastSlot("vio unos barcos") shouldBe (SlotKind.NOMINAL to DeterminerAgreement('m', plural = true))
        lastSlot("vio sus barcos") shouldBe (SlotKind.NOMINAL to DeterminerAgreement(null, plural = true))
        lastSlot("vio cada barco") shouldBe (SlotKind.NOMINAL to DeterminerAgreement(null, plural = false))
        lastSlot("vino de madera") shouldBe (SlotKind.NOMINAL to null)
        lastSlot("Las barras") shouldBe (SlotKind.NOMINAL to DeterminerAgreement('f', plural = true))
    }

    "tras un pronombre átono, un verbo; tras un adverbio de grado, un adjetivo o un adverbio" {
        lastSlot("el agua se desbordó") shouldBe (SlotKind.VERBAL to null)
        lastSlot("nadie le respondió") shouldBe (SlotKind.VERBAL to null)
        lastSlot("el agua no llegó") shouldBe (SlotKind.VERBAL to null)
        lastSlot("ya sabía") shouldBe (SlotKind.VERBAL to null)
        lastSlot("nunca vuelve") shouldBe (SlotKind.VERBAL to null)
        lastSlot("siempre quiso") shouldBe (SlotKind.VERBAL to null)
        lastSlot("una crecida muy alta") shouldBe (SlotKind.DEGREE to null)
        lastSlot("la cota más baja") shouldBe (SlotKind.DEGREE to null)
    }

    "tras otra palabra de contenido, cualquier cosa; y al empezar, tras una conjunción, una cifra o «lo», nada" {
        lastSlot("una casa blanca") shouldBe (SlotKind.AFTER_CONTENT to null)
        lastSlot("Marta") shouldBe (SlotKind.FREE to null)
        lastSlot("dijo que llovía") shouldBe (SlotKind.FREE to null)
        lastSlot("eran 42 horas") shouldBe (SlotKind.FREE to null)
        lastSlot("lo hizo") shouldBe (SlotKind.FREE to null)
        lastSlot("agua, limo") shouldBe (SlotKind.AFTER_CONTENT to null)
    }

    "un nombre visto tras «la» cabe tras «una» y tras «su», y no tras «el» ni tras «las»" {
        val feminine = DeterminerAgreement('f', plural = false)
        feminine.compatibleWith(DeterminerAgreement('f', plural = false)).shouldBeTrue()
        feminine.compatibleWith(DeterminerAgreement(null, plural = false)).shouldBeTrue()
        feminine.compatibleWith(DeterminerAgreement('m', plural = false)).shouldBeFalse()
        feminine.compatibleWith(DeterminerAgreement('f', plural = true)).shouldBeFalse()
        DeterminerAgreement(null, plural = true).compatibleWith(DeterminerAgreement('m', plural = true)).shouldBeTrue()
    }

    "el perfil de una palabra: la clase que deja adivinar, si vuelve, y tras qué determinantes se vio" {
        val noun = SlotProfile()
        noun.add(SlotKind.NOMINAL, DeterminerAgreement('f', plural = false), sentence = 0)
        noun.category shouldBe WordCategory.NOUN
        noun.recurs.shouldBeFalse()
        noun.add(SlotKind.AFTER_CONTENT, null, sentence = 3)
        noun.category shouldBe WordCategory.NOUN
        noun.recurs.shouldBeTrue()
        noun.fitsDeterminer(DeterminerAgreement('f', plural = false)) shouldBe true
        noun.fitsDeterminer(DeterminerAgreement('m', plural = false)) shouldBe false

        val verb = SlotProfile()
        verb.add(SlotKind.VERBAL, null, sentence = 1)
        verb.category shouldBe WordCategory.VERB
        verb.fitsDeterminer(DeterminerAgreement('m', plural = false)).shouldBeNull()

        val modifier = SlotProfile()
        modifier.add(SlotKind.DEGREE, null, sentence = 1)
        modifier.category shouldBe WordCategory.MODIFIER

        // sin pruebas, o con pruebas que se contradicen, no se sabe
        val unknown = SlotProfile()
        unknown.add(SlotKind.AFTER_CONTENT, null, sentence = 2)
        unknown.category shouldBe WordCategory.UNKNOWN
        unknown.add(SlotKind.NOMINAL, DeterminerAgreement('m', plural = false), sentence = 2)
        unknown.add(SlotKind.VERBAL, null, sentence = 4)
        unknown.category shouldBe WordCategory.UNKNOWN
    }

    "una palabra vista dos veces o más y nunca tras determinante ni preposición no parece un nombre" {
        val bare = SlotProfile()
        bare.add(SlotKind.AFTER_CONTENT, null, sentence = 0)
        bare.unlikelyNoun.shouldBeFalse()
        bare.add(SlotKind.FREE, null, sentence = 2)
        bare.unlikelyNoun.shouldBeTrue()
        // con un determinante delante alguna vez, sí puede serlo
        val noun = SlotProfile()
        noun.add(SlotKind.AFTER_CONTENT, null, sentence = 0)
        noun.add(SlotKind.NOMINAL, DeterminerAgreement('f', plural = false), sentence = 1)
        noun.add(SlotKind.AFTER_CONTENT, null, sentence = 3)
        noun.unlikelyNoun.shouldBeFalse()
    }

    "la clase que pide cada hueco" {
        SlotContext.categoryFor(SlotKind.NOMINAL) shouldBe WordCategory.NOUN
        SlotContext.categoryFor(SlotKind.VERBAL) shouldBe WordCategory.VERB
        SlotContext.categoryFor(SlotKind.DEGREE) shouldBe WordCategory.MODIFIER
        SlotContext.categoryFor(SlotKind.AFTER_CONTENT) shouldBe WordCategory.UNKNOWN
        SlotContext.categoryFor(SlotKind.FREE) shouldBe WordCategory.UNKNOWN
    }
})
