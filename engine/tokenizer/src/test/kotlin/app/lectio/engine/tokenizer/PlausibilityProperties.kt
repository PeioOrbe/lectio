package app.lectio.engine.tokenizer

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.text.Normalizer

/**
 * `SpanishSyllables.isPlausible`, la definición que cierra el hueco H6 (docs/09 §4) y que aprobó
 * el usuario el 19-09-2026: letras del español, una tilde como mucho, nada de tres letras iguales,
 * `qu` delante de e o i, y ataque, núcleo y coda válidos en cada sílaba. Las filas son los
 * ejemplos de la definición y, después, uno por regla; las propiedades, las que pide la tarea
 * sobre el vocabulario de [SpanishText].
 */
class PlausibilityProperties : StringSpec({
    "los ejemplos de la definición aprobada" {
        listOf(
            "concentración" to true,
            "extraordinariamente" to true,
            "transporte" to true,
            "instante" to true,
            "abstracto" to true,
            "perspectiva" to true,
            "psicología" to true,
            "gnomo" to true,
            "construcción" to true,
            "reloj" to true,
            "verdad" to true,
            "ciudad" to true,
            "pingüino" to true,
            "averiguáis" to true,
            "carro" to true,
            "calle" to true,
            "muchacho" to true,
            "leer" to true,
            "cooperar" to true,
            "prohibir" to true,
            "exhausto" to true,
            "bíceps" to true,
            "y" to true,
            "concenxtración" to false, // coda nx
            "rrosa" to false, // rr a principio de palabra
            "aaalto" to false, // tres letras iguales
            "cámión" to false, // dos tildes
            "ptero" to false, // ataque pt
            "sprint" to false, // ataque spr y coda final nt
            "ab" to false, // b final
            "hhola" to false, // ataque hh
            "quaderno" to false, // q sin ue ni ui
            "niñ" to false, // ñ en coda
            "" to false,
            "con-cen" to false, // guion
            "abc1" to false, // cifra
        ).forAll { (word, expected) -> SpanishSyllables.isPlausible(word) shouldBe expected }
    }

    "una fila por regla" {
        listOf(
            // letras: k y w como ataque; cualquier otro carácter, no
            "kiwi" to true,
            "kilo" to true,
            "o'clock" to false,
            "dos palabras" to false,
            "garçon" to false,
            // una tilde como mucho, y la diéresis no cuenta
            "rápidamente" to true,
            "cigüeña" to true,
            "teórico" to true,
            "teóricopráctico" to false,
            // dos letras iguales sí, tres no
            "innato" to true,
            "creer" to true,
            "carrro" to false,
            // q: solo que, qué, qui, quí
            "queso" to true,
            "quimera" to true,
            "qué" to true,
            "quién" to true,
            "qatar" to false,
            "quórum" to false,
            "iraq" to false,
            // la ñ solo abre sílaba
            "niño" to true,
            "añdar" to false,
            // ataques: ch, ll y los grupos inseparables en cualquier sílaba; rr, solo dentro
            "llama" to true,
            "chocolate" to true,
            "hablar" to true,
            "compra" to true,
            "atleta" to true, // at-le-ta: tl se separa
            "tlaxcal" to false, // tl no es ataque
            "perro" to true,
            // ps, gn, mn, pn, solo a principio de palabra
            "pneumático" to true,
            "mnemotecnia" to true,
            "psique" to true,
            // sin vocal, solo la conjunción
            "Y" to true,
            "yy" to false,
            "brr" to false,
            "sh" to false,
            // codas: una consonante, o dos acabadas en s; la y, solo al final
            "adscribir" to true,
            "obstáculo" to true,
            "atmósfera" to true,
            "rey" to true,
            "muy" to true,
            "hoy" to true,
            "reyno" to false, // grafía antigua de reino: la y no cierra una sílaba interior
            // final: vacía o d l n r s z j x y; dos, solo con s detrás
            "tórax" to true,
            "cáliz" to true,
            "vals" to true,
            "fórceps" to true,
            "robot" to false,
        ).forAll { (word, expected) -> SpanishSyllables.isPlausible(word) shouldBe expected }
    }

    "palabras reales que la definición rechaza a propósito: tienen que venir del léxico (docs/05 §3.4)" {
        listOf(
            "club", // b final
            "álbum", // m final
            "déficit", // t final
            "cómic", // c final
            "récord", // rd final
            "istmo", // coda st
            "pterodáctilo", // ataque pt
            "krausismo", // kr no está en los grupos inseparables aprobados
            "ah", // h final
        ).forAll { SpanishSyllables.isPlausible(it) shouldBe false }
    }

    "la tilde combinante de una palabra en NFD no es una letra (docs/05 §3.1)" {
        SpanishSyllables.isPlausible(Normalizer.normalize("concentración", Normalizer.Form.NFD)) shouldBe false
        SpanishSyllables.isPlausible(Normalizer.normalize("concentración", Normalizer.Form.NFC)) shouldBe true
    }

    "toda palabra alfabética del vocabulario de SpanishText es plausible" {
        SpanishText.words
            .filter { word -> word.all { it.isLetter() } }
            .filterNot { SpanishSyllables.isPlausible(it) }
            .shouldBeEmpty()
    }

    "toda palabra alfabética de la prosa generada es plausible, en mayúscula o en minúscula" {
        val tokenizer = Tokenizer()
        val profile = SpanishProfile()
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            tokenizer.tokenize(text)
                .filter { it.kind == Token.Kind.WORD }
                .map { text.substring(it.start, it.end) }
                // `Sr.`, la abreviatura que escribe el generador, no es una palabra
                .filter { core -> core.all { it.isLetter() } && !profile.isAbbreviation(core, previous = null) }
                .filterNot { SpanishSyllables.isPlausible(it) }
                .shouldBeEmpty()
        }
    }

    "isPlausible no distingue mayúsculas" {
        checkAll(anyCase) { (word, recased) ->
            SpanishSyllables.isPlausible(recased) shouldBe SpanishSyllables.isPlausible(word)
        }
    }

    "tres letras iguales seguidas hacen no plausible una palabra que lo era" {
        checkAll(withTripledLetter) { word -> SpanishSyllables.isPlausible(word) shouldBe false }
    }

    "una segunda tilde hace no plausible una palabra que lo era" {
        checkAll(withSecondAccent) { word -> SpanishSyllables.isPlausible(word) shouldBe false }
    }

    "un carácter ajeno al alfabeto del español hace no plausible una palabra que lo era" {
        checkAll(withForeignChar) { word -> SpanishSyllables.isPlausible(word) shouldBe false }
    }
})

private const val LOWER_LETTERS = "abcdefghijklmnopqrstuvwxyzñáéíóúü"
private const val PLAIN_VOWELS = "aeiou"
private const val ACCENTED_VOWELS = "áéíóú"

private val plausibleVocabulary: List<String> = SpanishText.words.filter { SpanishSyllables.isPlausible(it) }

/**
 * Caracteres que no son letras del español: signos, una cifra, letras de otras lenguas, el guion
 * blando que dejan algunos PDF, la tilde combinante de NFD, la ı sin punto (cuya mayúscula es I)
 * y el signo del kelvin (cuya minúscula es k).
 */
private val foreignChars: List<Char> = listOf(
    '-', '\'', '1', ' ', '.', 'ç', 'à', 'ö', 'ß', Char(0xAD), Char(0x301), Char(0x131), Char(0x212A),
)

/**
 * Una palabra y la misma con otra caja: del vocabulario, de los ejemplos negativos o una cadena
 * cualquiera de letras del español, casi nunca plausible, para que la propiedad no se pruebe
 * solo con las que lo son.
 */
private val anyCase: Arb<Pair<String, String>> = arbitrary { rs ->
    val r = rs.random
    val word = when (r.nextInt(3)) {
        0 -> SpanishText.words.random(r)
        1 -> listOf("concenxtración", "rrosa", "aaalto", "cámión", "ptero", "hhola", "quaderno", "niñ").random(r)
        else -> String(CharArray(r.nextInt(1, 13)) { LOWER_LETTERS.random(r) })
    }
    val recased = when (r.nextInt(3)) {
        0 -> word.uppercase()
        1 -> word.replaceFirstChar { it.uppercaseChar() }
        else -> String(CharArray(word.length) { if (r.nextBoolean()) word[it].uppercaseChar() else word[it] })
    }
    word to recased
}

/** Una palabra plausible con tres veces la misma letra metida en cualquier sitio, en cualquier caja. */
private val withTripledLetter: Arb<String> = arbitrary { rs ->
    val r = rs.random
    val word = plausibleVocabulary.random(r)
    val letter = LOWER_LETTERS.random(r)
    val run = String(CharArray(3) { if (r.nextBoolean()) letter.uppercaseChar() else letter })
    val at = r.nextInt(word.length + 1)
    word.substring(0, at) + run + word.substring(at)
}

/** Las plausibles en las que caben dos tildes: dos vocales, contando la que ya lleva tilde. */
private val accentableVocabulary: List<String> =
    plausibleVocabulary.filter { w -> w.count { it in ACCENTED_VOWELS || it in PLAIN_VOWELS } >= 2 }

/** Una palabra plausible con tildes en otras vocales hasta llevar dos. */
private val withSecondAccent: Arb<String> = arbitrary { rs ->
    val r = rs.random
    val chars = accentableVocabulary.random(r).toCharArray()
    val missing = 2 - chars.count { it in ACCENTED_VOWELS }
    chars.indices.filter { chars[it] in PLAIN_VOWELS }.shuffled(r).take(missing).forEach {
        chars[it] = ACCENTED_VOWELS[PLAIN_VOWELS.indexOf(chars[it])]
    }
    String(chars)
}

/** Una palabra plausible con un carácter que no es letra del español en cualquier sitio. */
private val withForeignChar: Arb<String> = arbitrary { rs ->
    val r = rs.random
    val word = plausibleVocabulary.random(r)
    val at = r.nextInt(word.length + 1)
    word.substring(0, at) + foreignChars.random(r) + word.substring(at)
}
