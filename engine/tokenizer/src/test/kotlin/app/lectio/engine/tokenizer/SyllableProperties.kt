package app.lectio.engine.tokenizer

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.checkAll

class SyllableProperties : StringSpec({
    "casos canónicos del español (docs/04 §1.1, docs/08 §6.2)" {
        listOf(
            "país" to 2,
            "aéreo" to 4,
            "cuidado" to 3,
            "día" to 2,
            "ciudad" to 2,
            "pingüino" to 3,
            "concentración" to 4,
            "buitre" to 2,
            "ahí" to 2,
        ).forAll { (w, n) -> SpanishSyllables.count(w) shouldBe n }
    }

    "mayúsculas, triptongos y palabras sin vocal" {
        listOf(
            "PAÍS" to 2,
            "Averiguáis" to 4,
            "buey" to 1,
            "y" to 1,
            "muy" to 1,
            "leer" to 2,
            "cohete" to 3,
            "extraordinariamente" to 8,
        ).forAll { (w, n) -> SpanishSyllables.count(w) shouldBe n }
    }

    "RAE (2010): dos débiles son diptongo aunque lleven tilde, y la h intercalada no separa" {
        listOf(
            "cuídate" to 3,
            "destruí" to 2,
            "construí" to 2,
            "jesuítico" to 4,
            "huí" to 1,
            "prohibir" to 2,
            "ahumar" to 2,
            "rehusar" to 2,
            "ahijado" to 3,
            // la tilde sí separa una débil de una fuerte, con h o sin ella
            "prohíbo" to 3,
            "rehúso" to 3,
            "búho" to 2,
            "cohete" to 3,
            "alcohol" to 3,
        ).forAll { (w, n) -> SpanishSyllables.count(w) shouldBe n }
    }

    "división silábica (hueco G3: partir palabras que no caben)" {
        listOf(
            "país" to "pa-ís",
            "aéreo" to "a-é-re-o",
            "cuidado" to "cui-da-do",
            "buitre" to "bui-tre",
            "concentración" to "con-cen-tra-ción",
            "ciudad" to "ciu-dad",
            "pingüino" to "pin-güi-no",
            "ahí" to "a-hí",
            "extraordinariamente" to "ex-tra-or-di-na-ria-men-te",
            "perro" to "pe-rro",
            "calle" to "ca-lle",
            "coche" to "co-che",
            "instante" to "ins-tan-te",
            "inscribir" to "ins-cri-bir",
            "obstáculo" to "obs-tá-cu-lo",
            "atleta" to "at-le-ta",
            "examen" to "e-xa-men",
            "deshielo" to "des-hie-lo",
            "guitarra" to "gui-ta-rra",
            "queso" to "que-so",
            "prohibir" to "prohi-bir",
            "ahumar" to "ahu-mar",
            "cuídate" to "cuí-da-te",
            "rehúso" to "re-hú-so",
            "cohete" to "co-he-te",
        ).forAll { (w, expected) -> SpanishSyllables.syllabify(w).joinToString("-") shouldBe expected }
    }

    "el guion de unión es un punto de corte y se queda en la primera parte" {
        SpanishSyllables.syllabify("teórico-práctico") shouldBe listOf("te", "ó", "ri", "co-", "prác", "ti", "co")
    }

    "los puntos de corte no dejan trozos de una sola letra" {
        SpanishSyllables.hyphenationPoints("ahí").toList().shouldBeEmpty()
        SpanishSyllables.hyphenationPoints("aéreo").toList() shouldBe listOf(2)
        SpanishSyllables.hyphenationPoints("extraordinariamente").toList() shouldBe
            listOf(2, 5, 7, 9, 11, 14, 17)
    }

    "las sílabas reconstruyen la palabra y coinciden con el conteo" {
        checkAll(SpanishText.word) { w ->
            val parts = SpanishSyllables.syllabify(w)
            parts.joinToString("") shouldBe w
            if (w.none { it == '-' }) parts.size shouldBe SpanishSyllables.count(w)
        }
    }

    "cada punto de corte deja al menos dos caracteres a cada lado" {
        checkAll(SpanishText.word) { w ->
            SpanishSyllables.hyphenationPoints(w).forEach { cut ->
                (cut >= 2 && w.length - cut >= 2) shouldBe true
            }
        }
    }
})
