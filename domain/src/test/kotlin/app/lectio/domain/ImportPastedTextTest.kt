package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldHaveLength
import java.time.Instant
import kotlinx.coroutines.flow.first

class ImportPastedTextTest : StringSpec({
    val texts = FakeTextRepository()
    val import = ImportPastedText(texts, SpanishProfile(), fixedClock(1_000), CountingIds("t"))

    "normaliza lo mínimo: NFC, ligaduras, nbsp, controles y saltos; no toca comillas ni rayas" {
        val raw = "Fi\u0301n  de\u00A0la\u00A0\uFB01esta.\r\n\r\n\r\n\r\n—¿Vienes? «Sí».\u0007  \n"
        PastedTextNormalizer.normalize(raw) shouldBe "Fín  de la fiesta.\n\n—¿Vienes? «Sí»."
    }

    "un texto pegado se mide, se guarda como PASTED con el género del usuario y con su contenido" {
        val outcome = import(" Prueba ", "La casa es grande.\n\nEl perro corre.", TextGenre.NARRATIVA_SENCILLA)
        outcome.alreadyExisted.shouldBeFalse()
        with(outcome.text) {
            id shouldBe "t1"
            title shouldBe "Prueba"
            source shouldBe TextSource.PASTED
            genre shouldBe TextGenre.NARRATIVA_SENCILLA
            genreAssignedBy shouldBe AssignedBy.USER
            language shouldBe "es"
            wordCount shouldBe 7
            sentenceCount shouldBe 2
            paragraphCount shouldBe 2
            contentPath shouldBe "texts/t1.txt"
            contentHash shouldHaveLength 64
            extractionQuality shouldBe 1.0
            rareWordRatio shouldBe null
            lexiconId shouldBe "NONE"
            importedAt shouldBe Instant.ofEpochMilli(1_000)
            (difficultyScore in 0.0..1.0).shouldBeTrue()
        }
        texts.content("t1") shouldBe "La casa es grande.\n\nEl perro corre."
        texts.observeAll().first().size shouldBe 1
    }

    "el mismo texto otra vez, aunque cambie el formato, es el que ya existía" {
        val again = import("Otro título", "  La casa es grande.\r\n\r\n\r\nEl perro corre.  ", TextGenre.ENSAYO)
        again.alreadyExisted.shouldBeTrue()
        again.text.id shouldBe "t1"
        again.text.title shouldBe "Prueba"
        texts.observeAll().first().size shouldBe 1
    }

    "sin título, las primeras palabras" {
        import("", "Un día cualquiera en la vida de nadie.", TextGenre.LITERATURA).text.title shouldBe
            "Un día cualquiera en la vida de nadie."
    }

    "un texto vacío no se importa" {
        shouldThrow<IllegalArgumentException> { import("x", " \n\u00A0 ", TextGenre.NOTICIAS) }
    }
})
