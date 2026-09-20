package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldHaveLength
import java.time.Instant
import kotlinx.coroutines.flow.first

class ImportPastedTextTest : StringSpec({
    val texts = FakeTextRepository()
    val settings = FakeSettingsRepository()
    val import = ImportPastedText(texts, settings, SpanishProfile(), fixedClock(1_000), CountingIds("t"))

    "normaliza lo mínimo: NFC, ligaduras, nbsp, controles y saltos; no toca comillas ni rayas" {
        val raw = "Fi\u0301n  de\u00A0la\u00A0\uFB01esta.\r\n\r\n\r\n\r\n—¿Vienes? «Sí».\u0007  \n"
        PastedTextNormalizer.normalize(raw) shouldBe "Fín  de la fiesta.\n\n—¿Vienes? «Sí»."
    }

    "cada línea pasa por el normalizador de la ingesta, y los separadores de Unicode son saltos" {
        // docs/05 §3.1: la ingesta y el texto pegado dan las mismas palabras
        val raw = "Uno\u2029Dos\u2028Tres\u0085Cuatro\tcinco\u200B seis co\u00ADrrer\u00AD\n\u201EHola”"
        PastedTextNormalizer.normalize(raw) shouldBe "Uno\nDos\nTres\nCuatro cinco seis correr\n“Hola”"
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
            // procedencia (docs/03 §2.1): un texto pegado no tiene páginas, ni cadena de limpiadores,
            // ni editor de revisión, ni heurística de género, ni calidad que estimar
            cleanersDisabled shouldBe ""
            hyphenJoinsConfirmed shouldBe 0
            hyphenJoinsRejected shouldBe 0
            manuallyEdited.shouldBeFalse()
            pipelineVersion shouldBe ImportProvenance.PASTED_PIPELINE_VERSION
            sourcePages shouldBe null
            sourcePageCount shouldBe null
            qualityFormulaId shouldBe ImportProvenance.NONE
            difficultyFormulaId shouldBe ImportProvenance.DIFFICULTY_FORMULA
            genreSuggested shouldBe null
        }
        texts.content("t1") shouldBe "La casa es grande.\n\nEl perro corre."
        texts.observeAll().first().size shouldBe 1
    }

    "se guarda troceado: un solo trozo sin etiqueta si es corto, y es por donde se empieza" {
        val chunk = texts.segments("t1", SegmentKind.CHUNK).single()
        with(chunk) {
            label shouldBe ""
            orderIndex shouldBe 0
            charStart shouldBe 0
            charEnd shouldBe texts.content("t1").length
            wordCount shouldBe 7
            // letras y cifras, como en el texto: el trozo también tiene su denominador (docs/04 §7.3)
            charCount shouldBe texts.stored("t1").shouldNotBeNull().charCount
        }
        texts.segments("t1", SegmentKind.CHAPTER).size shouldBe 0 // sin títulos no hay capítulos
    }

    "el mismo texto otra vez, aunque cambie el formato, es el que ya existía, con su primer trozo" {
        val again = import("Otro título", "  La casa es grande.\r\n\r\n\r\nEl perro corre.  ", TextGenre.ENSAYO)
        again.alreadyExisted.shouldBeTrue()
        again.restored.shouldBeFalse()
        again.text.id shouldBe "t1"
        again.text.title shouldBe "Prueba"
        again.firstChunk shouldBe texts.segments("t1", SegmentKind.CHUNK).first()
        texts.observeAll().first().size shouldBe 1
    }

    "sin título, las primeras palabras" {
        import("", "Un día cualquiera en la vida de nadie.", TextGenre.LITERATURA).text.title shouldBe
            "Un día cualquiera en la vida de nadie."
    }

    "un texto vacío no se importa" {
        shouldThrow<IllegalArgumentException> { import("x", " \n\u00A0 ", TextGenre.NOTICIAS) }
    }

    "el tamaño de trozo sale de los ajustes (docs/10 §68d), pasado por coherent()" {
        val repo = FakeTextRepository()
        // 100–200 palabras: 1.000 palabras en párrafos de 50 dan trozos de ese tamaño
        val sized = FakeSettingsRepository(UserPreferences(chunkMinWords = 100, chunkMaxWords = 200))
        val paragraph = List(10) { "Uno dos tres cuatro cinco." }.joinToString(" ")
        val outcome = ImportPastedText(repo, sized, SpanishProfile(), fixedClock(0), CountingIds("p"))(
            "Largo",
            List(20) { paragraph }.joinToString("\n"),
            TextGenre.DIVULGACION,
        )
        val chunks = repo.segments(outcome.text.id, SegmentKind.CHUNK)
        (chunks.size > 1).shouldBeTrue()
        chunks.forAll { (it.wordCount in 100..200).shouldBeTrue() }
        chunks.sumOf { it.wordCount } shouldBe 1_000
        outcome.firstChunk shouldBe chunks.first()
        chunks.map { it.orderIndex } shouldContainExactly chunks.indices.toList()

        // unos ajustes incoherentes (mínimo por debajo del suelo) no rompen la importación
        val odd = FakeSettingsRepository(UserPreferences(chunkMinWords = 5, chunkMaxWords = 3))
        val other = ImportPastedText(repo, odd, SpanishProfile(), fixedClock(0), CountingIds("q"))(
            "Otro",
            List(20) { paragraph }.joinToString("\n") + "\nFin.",
            TextGenre.DIVULGACION,
        )
        repo.segments(other.text.id, SegmentKind.CHUNK).forAll { (it.wordCount >= 100).shouldBeTrue() }
    }

    "reimportar un texto quitado de la biblioteca lo devuelve a ella (docs/03 §2.1)" {
        val repo = FakeTextRepository()
        val importer = ImportPastedText(repo, settings, SpanishProfile(), fixedClock(0), CountingIds("r"))
        val first = importer("Uno", "El texto que se quita y vuelve.", TextGenre.ENSAYO)
        repo.markRemoved(first.text.id, Instant.ofEpochMilli(5))
        repo.observeAll().first().size shouldBe 0

        val again = importer("Uno", "El texto que se quita y vuelve.", TextGenre.ENSAYO)
        again.alreadyExisted.shouldBeTrue()
        again.restored.shouldBeTrue()
        again.text.id shouldBe first.text.id
        again.text.removedAt shouldBe null
        again.firstChunk.shouldNotBeNull().id shouldBe first.firstChunk?.id
        repo.observeAll().first().map { it.id } shouldContainExactly listOf(first.text.id)
    }

    "reimportar repone el cuerpo que el respaldo en la nube no se llevó (docs/03 §5.1)" {
        val repo = FakeTextRepository()
        val importer = ImportPastedText(repo, settings, SpanishProfile(), fixedClock(0), CountingIds("r"))
        val text = "El cuerpo que se pierde al restaurar y vuelve al reimportar."
        val first = importer("Uno", text, TextGenre.DIVULGACION)
        // lo que deja una restauración: la fila y sus trozos están, el fichero no
        repo.contents.remove(first.text.id)

        val again = importer("Uno", text, TextGenre.DIVULGACION)
        again.alreadyExisted.shouldBeTrue()
        again.contentRestored.shouldBeTrue()
        again.text.id shouldBe first.text.id
        repo.content(first.text.id) shouldBe PastedTextNormalizer.normalize(text)
        again.firstChunk.shouldNotBeNull().id shouldBe first.firstChunk?.id

        // y reimportarlo otra vez, con el fichero ya puesto, no repone nada
        importer("Uno", text, TextGenre.DIVULGACION).contentRestored.shouldBeFalse()
    }
})
