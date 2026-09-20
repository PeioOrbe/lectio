package app.lectio.tools.corpus

import app.lectio.core.model.ImportProvenance
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * Las cifras que el informe enseña tienen que ser **las mismas** que guardará la app al cargar el
 * texto. Es la razón de que `wordCount` y `difficultyScore` salieran del fichero (docs/06 §2.2): si
 * la herramienta midiera con otra cosa, el número del informe sería decorativo.
 */
class MeasureTest : StringSpec({

    "las palabras son las que contó el informe humano del piloto" {
        val div = CorpusFixtures.report(CorpusFixtures.PILOT_DIV)
        val nar = CorpusFixtures.report(CorpusFixtures.PILOT_NAR)

        CorpusFixtures.measure(div, "TEXT_MEASURE", "div-001") shouldContain "586 palabras"
        CorpusFixtures.measure(nar, "TEXT_MEASURE", "nar-001") shouldContain "519 palabras"
    }

    "el léxico y la fórmula van con la cifra, como en la biblioteca" {
        val measured = Measure().of(CorpusFixtures.doc(CorpusFixtures.CLEAN).text)

        withClue("es RankedLexicon.id, con el umbral de rareza dentro: no solo el nombre de la lista") {
            measured.lexiconId shouldBe "FREQUENCYWORDS_ES_2018@5000"
        }
        measured.difficultyFormulaId shouldBe ImportProvenance.DIFFICULTY_FORMULA
    }

    "sin lista de frecuencias, el validador se niega a medir" {
        // Sin lista, rareWordRatio es nulo y difficultyScore renormaliza los otros cuatro pesos:
        // sale **otra escala**, no una aproximación de la misma. Un número de esa escala en el
        // informe no sería comparable con el que guarda la app, y nadie lo notaría.
        val fallo = shouldThrowAny { Measure(SpanishProfile()) }

        fallo.message!! shouldContain "lista de frecuencias"
    }

    "las frases y los párrafos que ve el validador son los del texto" {
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val analysis = CorpusFixtures.context(doc).analysis

        analysis.paragraphs.size shouldBe 7
        withClue("cada tramo citado cae dentro de un párrafo, nunca en el hueco entre dos") {
            doc.questionSets.flatMap { it.questions }
                .mapNotNull { it.sourceCharStart }
                .forEach { (analysis.paragraphOf(it) > 0) shouldBe true }
        }
    }
})
