package app.lectio.engine.tokenizer

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** Las reglas del español de docs/04 §1, una fila por caso de la tabla. */
class TokenizerTest : StringSpec({
    val tokenizer = Tokenizer()

    fun words(text: String) = tokenizer.tokenize(text).filter { it.kind != Token.Kind.PARAGRAPH_BREAK }

    fun displays(text: String) = words(text).map { it.display(text) }

    fun ends(text: String) = words(text).filter { it.isSentenceEnd }.map { text.substring(it.start, it.end) }

    "¿ y ¡ se adjuntan a la palabra siguiente" {
        val text = "¿Qué hora es? ¡Ya!"
        val tokens = words(text)
        tokens.first().leadingPunct shouldBe "¿"
        tokens.last().leadingPunct shouldBe "¡"
        displays(text) shouldContainExactly listOf("¿Qué", "hora", "es?", "¡Ya!")
    }

    "los signos sueltos también se pegan: los de apertura a la siguiente y los de cierre a la anterior" {
        displays("Dijo « hola » y se fue .") shouldContainExactly listOf("Dijo", "«hola»", "y", "se", "fue.")
        displays("¿ Vienes ?") shouldContainExactly listOf("¿Vienes?")
    }

    "la raya de diálogo abre unidad, no la cierra" {
        val text = "—Hola —dijo él—. ¿Vienes?"
        displays(text) shouldContainExactly listOf("—Hola", "—dijo", "él—.", "¿Vienes?")
        displays("Y entonces — como siempre — llegó.") shouldContainExactly
            listOf("Y", "entonces", "—como", "siempre", "—llegó.")
    }

    "una raya pegada entre dos palabras las separa y abre la segunda" {
        displays("Él—que nunca hablaba—dijo algo.") shouldContainExactly
            listOf("Él", "—que", "nunca", "hablaba", "—dijo", "algo.")
        displays("—¿Vienes?—preguntó.") shouldContainExactly listOf("—¿Vienes?", "—preguntó.")
        displays("—Hola—dijo él—.") shouldContainExactly listOf("—Hola", "—dijo", "él—.")
        tokenizer.tokenize("Él—que nunca hablaba—dijo algo.").wordCount() shouldBe 6
    }

    "la excepción de abreviatura es solo para el punto" {
        ends("¿Y? Nadie contestó.") shouldContainExactly listOf("Y", "contestó")
        ends("¡A! Nadie contestó.") shouldContainExactly listOf("A", "contestó")
    }

    "una mayúscula suelta solo es inicial dentro de un nombre" {
        ends("Pertenece al grupo A. Los demás no.") shouldContainExactly listOf("A", "no")
        ends("Lo escribió Juan R. Jiménez en Moguer.") shouldContainExactly listOf("Moguer")
        ends("Lo hizo S.A. Después, nada.") shouldContainExactly listOf("S.A", "nada")
        ends("Visitó www.lectio.app. Después, nada.") shouldContainExactly listOf("www.lectio.app", "nada")
    }

    "con espacio fino o normal, EE. UU. cierra frase igual" {
        ends("Vive en EE. UU. Trabaja allí.") shouldContainExactly listOf("UU", "allí")
        ends("Vive en EE.\u2009UU. Trabaja allí.") shouldContainExactly listOf("EE.\u2009UU", "allí")
        ends("En el 300 a. C. Roma creció.") shouldContainExactly listOf("C", "creció")
    }

    "n.º no cierra frase" {
        ends("Es el n.º 5 de la lista.") shouldContainExactly listOf("lista")
    }

    "al. solo es abreviatura tras et, y a. solo delante de C." {
        ends("Lo dicen Pérez et al. (2014) y otros.") shouldContainExactly listOf("otros")
        ends("Se lo di al. Luego se fue.") shouldContainExactly listOf("al", "fue")
        ends("No sé a qué vino a. Luego se fue.") shouldContainExactly listOf("a", "fue")
        ends("Lo firmó D. Quijote en persona.") shouldContainExactly listOf("persona")
    }

    "U+0085 separa como un salto de línea" {
        words("Uno.\u0085Dos.").map { it.isParagraphEnd } shouldContainExactly listOf(true, true)
    }

    "el punto de una abreviatura no termina frase" {
        ends("El Sr. García llegó tarde.") shouldContainExactly listOf("tarde")
        ends("Compró pan, leche, etc. y se fue.") shouldContainExactly listOf("fue")
        ends("Lo firmó J. R. R. Tolkien en persona.") shouldContainExactly listOf("persona")
        ends("Vive en EE. UU. y trabaja allí.") shouldContainExactly listOf("allí")
    }

    "EE. UU. con espacio fino es un solo token que no rompe la frase" {
        val text = "Viajó a EE.\u2009UU. el lunes."
        val tokens = words(text)
        tokens.map { text.substring(it.start, it.end) } shouldContainExactly
            listOf("Viajó", "a", "EE.\u2009UU", "el", "lunes")
        ends(text) shouldContainExactly listOf("lunes")
    }

    "decimales y miles son un solo token y no rompen la frase" {
        val text = "Pi vale 3,14 y había 1.000 personas en 1984."
        val tokens = words(text)
        tokens.filter { it.kind == Token.Kind.NUMBER }.map { text.substring(it.start, it.end) } shouldContainExactly
            listOf("3,14", "1.000", "1984")
        ends(text) shouldContainExactly listOf("1984")
        words("Llegó el 3.º de la lista.")[2].kind shouldBe Token.Kind.NUMBER
    }

    "enclíticos y guion de unión: un token" {
        displays("Dámelo ahora, es teórico-práctico.") shouldContainExactly
            listOf("Dámelo", "ahora,", "es", "teórico-práctico.")
    }

    "la minúscula que sigue impide cerrar la frase; el final de párrafo la cierra siempre" {
        ends("Pues... no sé. ¿Vienes? —preguntó") shouldContainExactly listOf("sé", "preguntó")
        ends("a las diez p. m. y luego nada") shouldContainExactly listOf("nada")
    }

    "comienzo de frase, final de frase y final de párrafo" {
        val text = "Uno dos. Tres cuatro.\n\nCinco seis"
        val tokens = tokenizer.tokenize(text)
        tokens.map { it.kind } shouldContainExactly listOf(
            Token.Kind.WORD,
            Token.Kind.WORD,
            Token.Kind.WORD,
            Token.Kind.WORD,
            Token.Kind.PARAGRAPH_BREAK,
            Token.Kind.WORD,
            Token.Kind.WORD,
        )
        val content = tokens.filter { it.kind == Token.Kind.WORD }
        content.map { it.isSentenceStart } shouldContainExactly listOf(true, false, true, false, true, false)
        content.map { it.isSentenceEnd } shouldContainExactly listOf(false, true, false, true, false, true)
        content.map { it.isParagraphEnd } shouldContainExactly listOf(false, false, false, true, false, true)
        text.substring(tokens[4].start, tokens[4].end) shouldBe "\n\n"
    }

    "un cambio de escena sin palabras es un token de signos" {
        val tokens = words("Fin.\n***\nOtro día.")
        tokens.map { it.kind } shouldContainExactly
            listOf(Token.Kind.WORD, Token.Kind.PUNCT, Token.Kind.WORD, Token.Kind.WORD)
        tokens[1].isParagraphEnd shouldBe true
        tokens[2].isSentenceStart shouldBe true
    }

    "sílabas, palabras funcionales y palabras raras" {
        val lexicon = RankedLexicon("TEST", mapOf("la" to 1, "casa" to 300, "cigüeña" to 9_000))
        val tokens = Tokenizer(SpanishProfile(lexicon)).tokenize("La casa del ñandú y la cigüeña.")
        tokens.map { it.syllables } shouldContainExactly listOf(1, 2, 1, 2, 1, 1, 3)
        tokens.map { it.isFunctionWord } shouldContainExactly listOf(true, false, true, false, true, true, false)
        tokens.map { it.isRare } shouldContainExactly listOf(false, false, true, true, true, false, true)
        lexicon.id shouldBe "TEST@5000"
    }

    "sin lista de frecuencias ninguna palabra es rara" {
        Tokenizer().tokenize("Electroencefalografista.").single().isRare shouldBe false
        NoLexicon.id shouldBe "NONE"
    }

    "el recuento de palabras incluye las cifras y excluye los signos sueltos" {
        tokenizer.tokenize("Había 1.000 personas.\n* * *\nFin.").wordCount() shouldBe 4
    }

    "texto vacío o solo con espacios" {
        tokenizer.tokenize("").size shouldBe 0
        tokenizer.tokenize(" \n\t\n ").size shouldBe 0
    }
})
