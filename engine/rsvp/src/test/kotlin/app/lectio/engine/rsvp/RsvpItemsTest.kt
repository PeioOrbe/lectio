package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe

class RsvpItemsTest : StringSpec({
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)
    val tokenizer = Tokenizer()

    /** Parte solo el token [token], por la posición [cut] de su núcleo. */
    fun splitAt(
        token: Int,
        cut: Int,
    ): (Int) -> IntArray? = { t -> if (t == token) intArrayOf(cut) else null }

    "en modo natural, la pausa de frase y la de párrafo son ítems propios" {
        val text = "Uno dos. Tres.\n***\nCuatro"
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layout(tokens, natural, p)
        items.kinds.toList() shouldContainExactly listOf(
            ItemKind.WORD,
            ItemKind.WORD,
            ItemKind.SENTENCE_PAUSE,
            ItemKind.WORD,
            ItemKind.PARAGRAPH_PAUSE,
            ItemKind.SYMBOL,
            ItemKind.PARAGRAPH_PAUSE,
            ItemKind.WORD,
            ItemKind.PARAGRAPH_PAUSE,
        )
        items.wordCount() shouldBe 4
        items.charStart[2] shouldBe items.charEnd[2] // una pausa no tiene texto
    }

    "cada ítem sabe a qué palabra pertenece; las pausas, a la anterior" {
        val text = "Uno dos. Tres.\n***\nCuatro"
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layout(tokens, natural, p)
        items.wordIndex.toList() shouldContainExactly listOf(0, 1, 1, 2, 2, 2, 2, 3, 3)
        items.firstItemOfWord(2) shouldBe 3
        items.firstItemOfWord(3) shouldBe 7
        items.firstItemOfWord(9) shouldBe -1
        // en constante, Tres partida en dos sigue siendo una palabra; las pausas de párrafo van con la anterior
        val split = RsvpItems.layout(tokens, TimingMode.Constant, p, splits = splitAt(token = 3, cut = 2))
        split.wordIndex.toList() shouldContainExactly listOf(0, 1, 2, 2, 2, 2, 3, 3)
    }

    "en modo constante solo hay pausa de párrafo, y dura una base" {
        val text = "Uno dos. Tres.\n***\nCuatro"
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layout(tokens, TimingMode.Constant, p)
        items.kinds.toList() shouldContainExactly listOf(
            ItemKind.WORD,
            ItemKind.WORD,
            ItemKind.WORD,
            ItemKind.PARAGRAPH_PAUSE,
            ItemKind.SYMBOL,
            ItemKind.PARAGRAPH_PAUSE,
            ItemKind.WORD,
            ItemKind.PARAGRAPH_PAUSE,
        )
        val plan = RsvpPlan.build(tokens, items, 300)
        // 4 palabras a 300 WPM: 800 ms nominales repartidos entre 4 palabras y 3 pausas de una base
        plan.durationsMillis.sum() shouldBe (800.0 plusOrMinus 1e-6)
        plan.durationsMillis[3] shouldBe (plan.durationsMillis[0] plusOrMinus 1e-9)
    }

    "sin pausa si su duración es 0" {
        val tokens = tokenizer.tokenize("Uno. Dos.")
        val items = RsvpItems.layout(tokens, TimingMode.Natural(p), p.copy(periodExtraMs = 0, paragraphExtraMs = 0))
        items.kinds.toList() shouldContainExactly listOf(ItemKind.WORD, ItemKind.WORD)
    }

    "una palabra partida da una parte por trozo y cuenta como una sola palabra" {
        val text = "Es extraordinariamente raro"
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layout(tokens, TimingMode.Constant, p, splits = splitAt(token = 1, cut = 9))
        items.kinds.toList() shouldContainExactly
            listOf(ItemKind.WORD, ItemKind.WORD_PART, ItemKind.WORD_PART, ItemKind.WORD, ItemKind.PARAGRAPH_PAUSE)
        (1..2).map { text.substring(items.charStart[it], items.charEnd[it]) } shouldContainExactly
            listOf("extraordi", "nariamente")
        items.partIndex.toList() shouldContainExactly listOf(0, 0, 1, 0, 0)
        items.partCount.toList() shouldContainExactly listOf(1, 2, 2, 1, 1)
        items.wordCount() shouldBe 3
        items.firstItemOf(1) shouldBe 1
        items.firstItemOf(2) shouldBe 3
    }

    "cortes fuera de la palabra, repetidos o vacíos no la parten" {
        val tokens = tokenizer.tokenize("Es extraordinariamente raro")
        val outside = RsvpItems.layout(tokens, TimingMode.Constant, p, splits = { intArrayOf(0, 19, 40) })
        outside.kinds.toList() shouldContainExactly
            listOf(ItemKind.WORD, ItemKind.WORD, ItemKind.WORD, ItemKind.PARAGRAPH_PAUSE)
        RsvpItems.layout(tokens, TimingMode.Constant, p, splits = { intArrayOf() }).size shouldBe 4
    }

    "la duración de una palabra se reparte entre sus partes por caracteres (G3)" {
        val text = "Es extraordinariamente raro"
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layout(tokens, TimingMode.Constant, p, splits = splitAt(token = 1, cut = 9))
        val plan = RsvpPlan.build(tokens, items, 300)
        // 300 WPM: 3 palabras son 600 ms, repartidos entre las palabras, los dos trozos (9 y 10 letras)
        // y la pausa de párrafo del final; el bloque entero sigue sumando 3 × 200 ms
        plan.durationsMillis.sum() shouldBe (600.0 plusOrMinus 1e-6)
        plan.durationsMillis[1] / plan.durationsMillis[2] shouldBe (0.9 plusOrMinus 1e-9)
        plan.nominalWpm() shouldBe (300.0 plusOrMinus 1e-6)
    }

    "las duraciones pasan a nanosegundos sin redondear a milisegundos" {
        val tokens = tokenizer.tokenize("uno dos tres cuatro cinco seis siete ocho")
        val plan = RsvpPlan.build(tokens, RsvpItems.layout(tokens, TimingMode.Constant, p), 850)
        // 8 palabras a 850 WPM son 564,7 ms para 9 ítems iguales (la pausa de párrafo dura una base):
        // 62,745 098 0… ms cada uno, sin redondear a milisegundos
        plan.durationsNanos().toList() shouldContainExactly List(9) { 62_745_098L }
    }

    "un tramo sin palabras no se renormaliza" {
        val tokens = tokenizer.tokenize("Fin.")
        val items = RsvpItems.layout(tokens, natural, p)
        val plan = RsvpPlan.build(tokens, items, 500, from = items.size)
        plan.nominalWpm(items.size) shouldBe 500.0
    }
})
