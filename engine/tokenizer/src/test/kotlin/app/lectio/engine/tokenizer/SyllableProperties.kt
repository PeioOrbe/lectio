package app.lectio.engine.tokenizer

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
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

    "un núcleo es una vocal, un diptongo o un triptongo, también con la h intercalada (RAE)" {
        listOf(
            // la débil entre dos vocales va con la de detrás: re-huir, no rehu-ir ni una sola sílaba
            "rehuir" to 2,
            "cacahuete" to 4,
            "ahuecar" to 3,
            "vihuela" to 3,
            "chihuahua" to 3,
            // lo que ya estaba bien sigue igual
            "prohibir" to 2,
            "ahumar" to 2,
            "rehusar" to 2,
            "ahijado" to 3,
            "buhardilla" to 3,
            "averiguáis" to 4,
            "averigüéis" to 4,
            "buey" to 1,
            "guau" to 1,
            "construía" to 3,
            // sin h, la débil entre dos vocales no abre núcleo, y el conteo es el mismo (pa-ra-noi-a)
            "paranoia" to 4,
            "hawaiano" to 4,
            "cambiáis" to 2,
            "miau" to 1,
            // la u muda de que, qui, gue y gui no hace triptongo
            "quiero" to 2,
            "siguiente" to 3,
            "guion" to 1,
            "guiar" to 1,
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
            "rehuir" to "re-huir",
            "cacahuete" to "ca-ca-hue-te",
            "ahuecar" to "a-hue-car",
            "vihuela" to "vi-hue-la",
            "chihuahua" to "chi-hua-hua",
            "buhardilla" to "buhar-di-lla",
            "averigüéis" to "a-ve-ri-güéis",
            "quiero" to "quie-ro",
            "siguiente" to "si-guien-te",
            // sin h delante, la débil se queda en el núcleo de antes, como en la RAE
            "paranoia" to "pa-ra-noi-a",
            "hawaiano" to "ha-wai-a-no",
            "cambiáis" to "cam-biáis",
            // cinco vocales sin h: hiato y dos diptongos; nunca un núcleo de cuatro o cinco
            "aeiou" to "a-ei-ou",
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

    "cada sílaba tiene un núcleo: una vocal, un diptongo o un triptongo (propiedad)" {
        checkAll(vowelClusters) { w ->
            val parts = SpanishSyllables.syllabify(w)
            parts.joinToString("") shouldBe w
            parts.size shouldBe SpanishSyllables.count(w)
            parts.filter { part -> part.any { it in VOWELS } }.forAll { part ->
                withClue("$w: $parts") { isNucleus(nucleusOf(part)) shouldBe true }
            }
        }
    }
})

private const val STRONG = "aáeéoó"
private const val WEAK = "iíuúü"
private const val VOWELS = STRONG + WEAK

/**
 * Palabras de 1 a 12 letras con muchas vocales seguidas, h entre ellas y los `qu` y `gu` de la u
 * muda: el terreno donde el núcleo puede pasarse de largo. Casi ninguna es española; la propiedad
 * no mira si lo son, solo la forma de cada núcleo.
 */
private val vowelClusters: Arb<String> = arbitrary { rs ->
    val r = rs.random
    val pieces = listOf("a", "e", "o", "i", "u", "á", "é", "í", "ó", "ú", "ü", "h", "r", "n", "qu", "gu", "gü")
    buildString {
        repeat(r.nextInt(1, 7)) { append(pieces.random(r)) }
    }
}

/**
 * Las vocales de una sílaba sin la u muda, la de `qu` y `gu` delante de una e o una i, con tilde o
 * sin ella. La h no cuenta.
 */
private fun nucleusOf(syllable: String): String {
    val s = syllable.lowercase()
    return s.indices.filter { i ->
        val silent = s[i] == 'u' &&
            i > 0 &&
            i + 1 < s.length &&
            (s[i - 1] == 'q' || s[i - 1] == 'g') &&
            s[i + 1] in "eéií"
        s[i] in VOWELS && !silent
    }.map { s[it] }.joinToString("")
}

/**
 * La definición de docs/04 §1.1 escrita aparte: una vocal; dos que no están en hiato (ni dos
 * fuertes ni una débil con tilde junto a una fuerte); o débil, fuerte y débil, cada par sin hiato.
 */
private fun isNucleus(vowels: String): Boolean {
    val noHiatus = vowels.zipWithNext().none { (a, b) -> isHiatus(a, b) }
    return when (vowels.length) {
        1 -> true
        2 -> noHiatus
        3 -> noHiatus && vowels[0] in WEAK && vowels[1] in STRONG && vowels[2] in WEAK
        else -> false
    }
}

/** Dos fuertes, o una débil con tilde junto a una fuerte. */
private fun isHiatus(
    a: Char,
    b: Char,
): Boolean = (a in STRONG && b in STRONG) || (a in "íú" && b in STRONG) || (a in STRONG && b in "íú")
