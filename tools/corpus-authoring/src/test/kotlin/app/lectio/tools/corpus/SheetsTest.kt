package app.lectio.tools.corpus

import app.lectio.tools.corpus.report.BlindSheet
import app.lectio.tools.corpus.report.EvidenceSheet
import app.lectio.tools.corpus.report.ItemReport
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain

/**
 * Las dos hojas que ayudan a revisar **sin decidir nada**.
 *
 * El filtro 1 de docs/06 §2.3 pregunta si un ítem se puede responder sin leer el texto, y el JSON
 * hace eso imposible: enseña `correctIndex` tres líneas más abajo. La hoja de tapado es la que
 * permite hacer el filtro de verdad; lo que salga de él lo escribe una persona.
 */
class SheetsTest : StringSpec({

    val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
    val seed = 20260920L

    "la hoja de tapado no lleva el texto ni marca la correcta" {
        val hoja = BlindSheet.render(doc, seed, showKeys = false)

        withClue("si asomara una frase del cuerpo, la prueba de taparlo no valdría nada") {
            doc.text.split(". ").filter { it.length > 40 }.forEach { hoja shouldNotContain it }
        }
        doc.questionSets.flatMap { it.questions }.forEach { q ->
            hoja shouldContain q.stem
            q.options.forEach { hoja shouldContain it }
        }
        hoja shouldNotContain "correctIndex"
    }

    "la permutación es una permutación, y se puede deshacer con la misma semilla" {
        doc.questionSets.flatMap { it.questions }.forEach { q ->
            val orden = BlindSheet.permutation(q.id, seed, q.options.size)

            orden shouldContainExactlyInAnyOrder q.options.indices.toList()
            orden.indices.forEach { posicion ->
                BlindSheet.invert(q.id, seed, q.options.size, posicion + 1) shouldBe orden[posicion]
            }
        }
    }

    "la misma semilla da la misma hoja, y otra semilla da otra" {
        // Nada de aleatoriedad sin semilla (CLAUDE.md): la hoja de ayer se puede reproducir hoy.
        BlindSheet.render(doc, seed, false) shouldBe BlindSheet.render(doc, seed, false)
        (BlindSheet.render(doc, seed, false) == BlindSheet.render(doc, seed + 1, false)) shouldBe false
    }

    "con --claves, la corrección va aparte y después" {
        val conClaves = BlindSheet.render(doc, seed, showKeys = true)

        conClaves shouldContain "correcciones"
        val primeraClave = conClaves.indexOf("correcciones")
        val ultimoEnunciado = conClaves.lastIndexOf(doc.questionSets.last().questions.last().stem)
        (primeraClave > ultimoEnunciado) shouldBe true
    }

    "la hoja de tapado dice quién decide" {
        BlindSheet.render(doc, seed, false) shouldContain "answerableWithoutText"
    }

    "la hoja de evidencia pone cada ítem junto al tramo que cita" {
        val hoja = EvidenceSheet.render(CorpusFixtures.context(doc))

        val conTramo = doc.questionSets.flatMap { it.questions }.first { it.sourceCharStart != null }
        hoja shouldContain doc.text.substring(conTramo.sourceCharStart!!, conTramo.sourceCharEnd!!)
        withClue("los ítems sin tramo se dicen, no se callan") {
            hoja shouldContain "(sin tramo citado)"
        }
        hoja shouldEndWith ItemReport.FOOTER
    }
})
