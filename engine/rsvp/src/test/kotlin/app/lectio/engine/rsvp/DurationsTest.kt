package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.RankedLexicon
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.throwable.shouldHaveMessage

/**
 * Casos de docs/04 §2 calculados a mano con la fórmula de §2.2. Cada fila dice de dónde sale el
 * número; si el código y la especificación discrepan, se cambia el código, no la fila.
 */
class DurationsTest : StringSpec({
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)

    fun token(
        text: String,
        index: Int = 0,
    ): Token = Tokenizer().tokenize(text).filter { it.kind != Token.Kind.PARAGRAPH_BREAK }[index]

    "la duración base es 60 000 / WPM: a 500 WPM, 120 ms" {
        baseMillis(500) shouldBe 120.0
    }

    "los valores por defecto son los de docs/04 §2.2 más el extra de cifras de §46d" {
        p shouldBe NaturalParams(
            lengthWeight = 0.35, referenceChars = 5.0, syllableWeight = 0.15, commaExtraMs = 30,
            semicolonExtraMs = 60, periodExtraMs = 100, paragraphExtraMs = 200, rareWordExtraMs = 25,
            numberExtraMs = 50, sentenceInitialFactor = 1.05, minMs = 60, maxFactor = 3.0,
        )
    }

    "modo natural, palabra por palabra a 500 WPM" {
        listOf(
            // casa: 4 caracteres → 1 + 0,35·(4−5)/5 = 0,93; 2 sílabas → factor 1
            Triple("una casa grande", 1, 120 * 0.93),
            // Casa al principio de frase: × 1,05
            Triple("Casa grande", 0, 120 * 0.93 * 1.05 * 1.0),
            // grande, con coma: 6 car. → 1,07; 2 sílabas → 1; + 30 ms
            Triple("una grande, casa", 1, 120 * 1.07 + 30),
            // grande; → + 60 ms
            Triple("una grande; casa", 1, 120 * 1.07 + 60),
            // 1984: 4 caracteres → 0,93, sin factor de sílabas por ser cifra; + 50 ms (§46d)
            Triple("en 1984 hubo", 1, 120 * 0.93 + 50),
            // «de»: 2 car. → 0,79; 1 sílaba → 1 + 0,15·(−0,5) = 0,925
            Triple("casa de campo", 1, 120 * 0.79 * 0.925),
            // «a»: 1 car. → 0,72; 1 sílaba → 0,925
            Triple("voy a casa", 1, 120 * 0.72 * 0.925),
            // ¿Vienes? sin cerrar frase: pausa de coma. 6 car. → 1,07; 2 sílabas; inicio de frase
            Triple("¿Vienes? —preguntó", 0, 120 * 1.07 * 1.05 + 30),
            // Pues... no cierra frase: pausa de coma. 4 car. → 0,93; 1 sílaba → 0,925
            Triple("Pues... no sé", 0, 120 * 0.93 * 0.925 * 1.05 + 30),
            // el punto de una abreviatura no pausa. Sr: 2 car. → 0,79; sin vocal cuenta 1 sílaba → 0,925
            Triple("el Sr. García", 1, 120 * 0.79 * 0.925),
        ).forAll { (text, i, expected) ->
            wordMillis(token(text, i), 500, natural, p) shouldBe
                (expected plusOrMinus 1e-9)
        }
    }

    "el final de frase no alarga la palabra: su pausa es otro ítem (G2)" {
        wordMillis(token("Fin de la casa.", 3), 500, natural, p) shouldBe (120 * 0.93 plusOrMinus 1e-9)
        pauseMillis(token("Fin de la casa. Otra", 3), 500, natural, p) shouldBe 100.0
        pauseMillis(token("Fin de la casa.\nOtra", 3), 500, natural, p) shouldBe 200.0
        pauseMillis(token("Fin de la casa, otra", 3), 500, natural, p) shouldBe 0.0
    }

    "los factores se acotan: longitud a [0,7; 1,9] y sílabas a [0,8; 1,5]" {
        // extraordinariamente, al principio de frase: 19 car. → 1,98 → 1,9; 8 sílabas → 1,45; × 1,05;
        // + coma = 377,1 → tope 3 × 120 = 360
        wordMillis(token("extraordinariamente, dijo"), 500, natural, p) shouldBe 360.0
        // electroencefalografista: 23 car. → 2,26 → 1,9; 10 sílabas → 1,6 → 1,5; 120·1,9·1,5 = 342
        wordMillis(token("un electroencefalografista vino", 1), 500, natural, p) shouldBe (342.0 plusOrMinus 1e-9)
    }

    "el tope es relativo: a 450 WPM, 3 × 133 ms = 400 ms (docs/04 §2.2)" {
        val lexicon = RankedLexicon("TEST", emptyMap())
        val rare = Tokenizer(SpanishProfile(lexicon)).tokenize("extraordinariamente, dijo").first()
        rare.isRare shouldBe true
        wordMillis(rare, 450, natural, p) shouldBe (400.0 plusOrMinus 1e-9)
        // a 100 WPM la base es 600 ms y el tope 1.800: nada se recorta a 150 WPM
        wordMillis(token("una casa grande", 1), 100, natural, p) shouldBe (600 * 0.93 plusOrMinus 1e-9)
    }

    "el suelo es de 60 ms en los dos modos" {
        wordMillis(token("voy a casa", 1), 900, natural, p) shouldBe 60.0
        wordMillis(token("voy a casa", 1), 900, TimingMode.Constant, p) shouldBe (60_000.0 / 900)
    }

    "modo constante: la duración base para toda palabra" {
        listOf("una casa grande", "extraordinariamente, dijo", "en 1984 hubo", "Fin.").forAll { text ->
            val t = token(text, if (text.startsWith("una") || text.startsWith("en")) 1 else 0)
            wordMillis(t, 500, TimingMode.Constant, p) shouldBe 120.0
        }
    }

    "modo constante: sin pausa de frase; la de párrafo dura una base y lleva su raya" {
        val constant = TimingMode.Constant
        hasPause(token("Fin de la casa. Otra", 3), constant, p) shouldBe false
        pauseMillis(token("Fin de la casa. Otra", 3), 500, constant, p) shouldBe 0.0
        hasPause(token("Fin de la casa.\nOtra", 3), constant, p) shouldBe true
        pauseMillis(token("Fin de la casa.\nOtra", 3), 500, constant, p) shouldBe 120.0
        pauseMillis(token("Fin de la casa.\nOtra", 3), 300, constant, p) shouldBe 200.0
        // en natural, sin duración no hay pausa
        hasPause(token("Fin. Otra", 0), natural, p.copy(periodExtraMs = 0)) shouldBe false
    }

    "renormalizar busca el factor exacto con las duraciones ya acotadas" {
        // 600 WPM: base 100, objetivo 300 ms, tope 300. Con k = 0,48 → 48 → 60 (suelo), 96, 144.
        val d = normalize(doubleArrayOf(100.0, 200.0, 300.0), wordCount = 3, targetWpm = 600, p = p)
        d.sum() shouldBe (300.0 plusOrMinus 1e-6)
        d[0] shouldBe 60.0
        d[1] shouldBe (96.0 plusOrMinus 1e-6)
        d[2] shouldBe (144.0 plusOrMinus 1e-6)
    }

    "sin solución exacta, todo queda en el suelo y el total supera al pedido" {
        // 6 ítems para 3 palabras a 900 WPM: 6 × 60 = 360 ms > 3 × 66,7 = 200 ms
        val d = normalize(DoubleArray(6) { 100.0 }, wordCount = 3, targetWpm = 900, p = p)
        d.toList().forAll { it shouldBe (60.0 plusOrMinus 1e-6) }
    }

    "se niega a normalizar con menos ítems que palabras o con el suelo por encima de la base" {
        shouldThrow<IllegalArgumentException> { normalize(DoubleArray(2) { 100.0 }, 3, 500, p) }
        shouldThrow<IllegalArgumentException> { normalize(DoubleArray(3) { 100.0 }, 3, 1_000, p) }
            .shouldHaveMessage("sin solución: suelo 60.0 ms, base 60.0 ms, 3 ítems para 3 palabras")
    }
})
