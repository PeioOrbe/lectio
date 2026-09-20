package app.lectio.qgen.curated

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.TextGenre
import app.lectio.core.model.corpus.CORPUS_SCHEMA_VERSION
import app.lectio.core.model.corpus.CorpusLicense
import app.lectio.core.model.corpus.CorpusQuestion
import app.lectio.core.model.corpus.CorpusQuestionSet
import app.lectio.core.model.corpus.CorpusText
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * Quién da la calidad A (docs/06 §2.4) y qué la quita. Es la comprobación de la que depende la
 * regla 8 de `CLAUDE.md`: si esto se equivoca, una línea base acaba midiéndose con borradores.
 */
class CuratedQualityTest : StringSpec({

    val body = "La tubería de un pozo sobresale del suelo más de lo que sobresalía hace veinte años."

    fun question(n: Int) = CorpusQuestion(
        id = "div-001-A-$n",
        type = QuestionType.LITERAL,
        stem = "¿Qué le ocurre a la tubería del pozo con el paso de los años?",
        options = listOf("Sobresale más", "Se hunde", "Se inclina", "Se oxida"),
        correctIndex = 0,
        sourceCharStart = 0,
        sourceCharEnd = 20,
        answerableWithoutText = false,
    )

    fun set(
        reviewedBy: String? = null,
        sha: String? = null,
    ) = CorpusQuestionSet(
        variant = "A",
        reviewedBy = reviewedBy,
        reviewedAt = reviewedBy?.let { "2026-09-20" },
        textSha256 = sha,
        questions = List(7) { question(it + 1) },
    )

    fun text(vararg sets: CorpusQuestionSet) = CorpusText(
        schemaVersion = 1,
        revision = 2,
        id = "div-001",
        title = "El suelo que baja",
        author = null,
        genre = TextGenre.DIVULGACION,
        language = "es",
        license = CorpusLicense.PROPIO,
        attribution = "Escrito para el corpus de Lectio",
        sourceUrl = null,
        text = body,
        questionSets = sets.toList(),
    )

    "un borrador sin firmar es calidad B, y eso no es un fallo: es un borrador" {
        CuratedQuality.tierOf(set(), body) shouldBe QualityTier.B
        withClue("no hay nada que avisar de un conjunto que nunca dijo estar revisado") {
            CuratedQuality.demotionReason(set(), body) shouldBe null
        }
    }

    "firmado y con la huella del cuerpo que se firmó, es calidad A" {
        val firmado = set(reviewedBy = "Peio", sha = CuratedQuality.sha256(body))

        CuratedQuality.tierOf(firmado, body) shouldBe QualityTier.A
        CuratedQuality.demotionReason(firmado, body) shouldBe null
    }

    "si el cuerpo ha cambiado desde la revisión, vuelve a B y se dice por qué" {
        // Es el caso que justifica que exista `textSha256`: los offsets se desplazan y la revisión
        // «con el texto delante» deja de referirse a este texto.
        val firmado = set(reviewedBy = "Peio", sha = CuratedQuality.sha256(body))
        val retocado = body.replace("veinte", "treinta")

        CuratedQuality.tierOf(firmado, retocado) shouldBe QualityTier.B
        CuratedQuality.demotionReason(firmado, retocado)!! shouldContain "el texto ha cambiado"
    }

    "una firma sin huella tampoco vale: sería un campo que se copia y se pega" {
        val soloFirma = set(reviewedBy = "Peio")

        CuratedQuality.tierOf(soloFirma, body) shouldBe QualityTier.B
        CuratedQuality.demotionReason(soloFirma, body)!! shouldContain "no dice sobre qué texto"
    }

    "al traducir un texto, cada variante lleva su propia calidad" {
        val revisada = set(reviewedBy = "Peio", sha = CuratedQuality.sha256(body))
        val borrador = set().copy(variant = "B")

        val sets = CorpusMapping.setsOf(text(revisada, borrador))

        sets shouldHaveSize 2
        sets[0].qualityTier shouldBe QualityTier.A
        sets[1].qualityTier shouldBe QualityTier.B
        withClue("la versión que se guarda es la del fichero, no la del cargador") {
            sets.forEach { it.generatorVersion shouldBe "1.2" }
        }
    }

    "la trampa del fichero llega como trampa, fuera del porcentaje" {
        val trampa = question(7).copy(trap = true, sourceCharStart = null, sourceCharEnd = null)
        val conTrampa = set().copy(questions = List(6) { question(it + 1) } + trampa)

        val mapped = CorpusMapping.setsOf(text(conTrampa)).single()

        mapped.scoring shouldHaveSize 6
        mapped.trap!!.isTrap shouldBe true
    }

    // --- Lo que impide cargar el fichero entero -----------------------------------------------

    "un fichero corriente se carga" {
        CorpusMapping.rejectionOf(text(set())) shouldBe null
    }

    "un ítem que se respondió con el texto tapado no entra: no mide comprensión lectora" {
        // Filtro 1 de docs/06 §2.3. Es el único de los tres que no se automatiza, así que cuando
        // una persona lo marca, la máquina obedece sin discutir.
        val filtrado = set().copy(
            questions = List(6) { question(it + 1) } + question(7).copy(answerableWithoutText = true),
        )

        CorpusMapping.rejectionOf(text(filtrado))!! shouldContain "con el texto tapado"
    }

    "un esquema más nuevo se rechaza entero, no se lee a medias" {
        val futuro = text(set()).copy(schemaVersion = CORPUS_SCHEMA_VERSION + 1)

        CorpusMapping.rejectionOf(futuro)!! shouldContain "esta app lee hasta"
    }
})
