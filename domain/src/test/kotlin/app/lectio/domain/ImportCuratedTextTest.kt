package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.corpus.CORPUS_SCHEMA_VERSION
import app.lectio.core.model.corpus.CorpusLicense
import app.lectio.core.model.corpus.CorpusQuestion
import app.lectio.core.model.corpus.CorpusQuestionSet
import app.lectio.core.model.corpus.CorpusText
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.flow.first

/**
 * La carga del corpus curado (docs/06 §2), y sobre todo **qué pasa la segunda vez**.
 *
 * El cuerpo de un texto del corpus no cambia nunca dentro de un mismo identificador —los offsets de
 * cada ítem apuntan a él (docs/06 §2.2)—, así que a partir del segundo arranque el texto siempre se
 * reconoce por el hash. Sus conjuntos de preguntas **sí** cambian, de dos maneras:
 *
 *  - **aparecen conjuntos nuevos**: la variante C de las ventanas diferidas (docs/06 §7) no existe
 *    todavía y llegará en una versión posterior de la app;
 *  - **los mismos vuelven con otra calidad**: es el cierre de A5, donde los doce ficheros pasan a
 *    `docs/corpus/aceptados` con su `reviewedBy` y su `textSha256` y suben de B a A.
 *
 * Si la carga se saltara el fichero entero por el hash del cuerpo, ninguna de las dos cosas entraría
 * nunca en un móvil que ya hubiera arrancado una vez. Y lo que ya se respondió no se toca en ningún
 * caso: sube de calidad el conjunto que nadie ha usado, no el que ya midió algo.
 */
class ImportCuratedTextTest : StringSpec({

    "un texto nuevo entra entero, con un solo segmento y con todos sus conjuntos" {
        val f = CorpusFixture()

        val load = f.import(corpusText())

        load shouldBe CorpusLoad.Loaded(id = FILE_ID, sets = 2, tierA = 0, demotions = emptyList())
        f.texts.stored(TEXT_ID).shouldNotBeNull().isCurated.shouldBeTrue()
        // El segmento es el texto entero y lleva su mismo hash: es lo que hace que las preguntas
        // se encuentren por `setsFor(segmentHash)`.
        val segment = f.texts.segments(TEXT_ID, SegmentKind.CHUNK).single()
        segment.contentHash shouldBe f.texts.stored(TEXT_ID).shouldNotBeNull().contentHash
        f.storedVariants() shouldBe listOf("A", "B")
        f.questions.setsFor(segment.contentHash).map { it.set.segmentId }.distinct() shouldBe listOf(segment.id)
    }

    "volver a cargar el mismo fichero no duplica el texto ni reescribe sus conjuntos" {
        val f = CorpusFixture()
        f.import(corpusText())
        val before = f.questions.setsFor(f.hash())
        f.questions.persisted.clear()

        val again = f.import(corpusText())

        again shouldBe CorpusLoad.Skipped(FILE_ID)
        // Ni una escritura: tampoco para dejar igual lo que ya estaba (docs/06 §2.2).
        f.questions.persisted.shouldBeEmpty()
        f.questions.setsFor(f.hash()) shouldBe before
        f.texts.observeAll().first().size shouldBe 1
    }

    "una variante nueva del fichero llega a un texto que ya estaba (docs/06 §7)" {
        val f = CorpusFixture()
        f.import(corpusText())
        val before = f.questions.setsFor(f.hash())
        f.questions.persisted.clear()
        // Una C firmada es calidad A (docs/06 §2.4); las dos de antes siguen siendo borradores.
        f.reader.tiers = mapOf("C" to QualityTier.A)
        f.reader.demotions = listOf("$FILE_ID B: sin firma")

        val load = f.import(corpusText(variants = listOf("A", "B", "C")))

        load shouldBe CorpusLoad.Updated(
            id = FILE_ID,
            added = 1,
            requalified = 0,
            tierA = 1,
            demotions = listOf("$FILE_ID B: sin firma"),
        )
        f.questions.persisted shouldContainExactly listOf(setIdOf(f.hash(), "C"))
        f.storedVariants() shouldBe listOf("A", "B", "C")
        // Los dos de antes, intactos; el nuevo, colgado del mismo segmento que ellos.
        f.questions.setsFor(f.hash()).take(2) shouldBe before
        f.questions.setsFor(f.hash()).last().set.segmentId shouldBe SEGMENT_ID
    }

    "un conjunto ya respondido llega a persist con la variante nueva y vuelve intacto (docs/06 §2.2)" {
        val f = CorpusFixture()
        f.import(corpusText())
        val answered = f.questions.setsFor(f.hash()).first { it.set.variant == "A" }
        f.questions.saveAnswers(listOf(answerTo(answered.questions.first())))
        f.questions.persisted.clear()
        // La A revisada y la C nueva en el mismo fichero. Sin esta calidad distinta, la A quedaría
        // filtrada antes de `persist` y el caso no probaría la protección que dice probar: el
        // conjunto llega a escribirse y es el repositorio quien se niega.
        f.reader.tiers = mapOf("A" to QualityTier.A, "C" to QualityTier.A)

        val load = f.import(corpusText(variants = listOf("A", "B", "C")))

        f.questions.persisted shouldContainExactly listOf(setIdOf(f.hash(), "A"), setIdOf(f.hash(), "C"))
        // Las respuestas guardadas apuntan a estos ítems: cambiarlos convertiría una medida en otra.
        f.questions.load(answered.set.id) shouldBe answered
        // Y no se cuenta como recalificada, porque no lo fue: sigue en la calidad con la que se midió.
        load shouldBe CorpusLoad.Updated(
            id = FILE_ID,
            added = 1,
            requalified = 0,
            tierA = 1,
            demotions = emptyList(),
        )
    }

    "una revisión del fichero entra como conjuntos nuevos y deja los viejos donde estaban" {
        val f = CorpusFixture()
        f.import(corpusText(revision = 1))
        f.questions.persisted.clear()

        val load = f.import(corpusText(revision = 2))

        // La revisión viaja en `generatorVersion` (docs/06 §2.2), que es parte del identificador del
        // conjunto: el de la revisión anterior se queda, porque es al que apuntan sus respuestas.
        load shouldBe CorpusLoad.Updated(
            id = FILE_ID,
            added = 2,
            requalified = 0,
            tierA = 0,
            demotions = emptyList(),
        )
        f.questions.setsFor(f.hash()).map { it.set.generatorVersion } shouldContainExactly
            listOf(versionOf(1), versionOf(1), versionOf(2), versionOf(2))
    }

    "cerrar A5 sube de B a A sin tocar código: el conjunto ya está y no bastaba con saltarlo" {
        // `CLAUDE.md`: «se cierra copiando los ficheros a docs/corpus/aceptados con su reviewedBy y
        // su textSha256; entonces cada conjunto sube a A solo, sin tocar código». Con la recarga
        // mirando solo lo que falta, ninguno subía nunca: el conjunto ya existe.
        val f = CorpusFixture()
        f.import(corpusText())
        f.questions.persisted.clear()
        f.reader.tiers = mapOf("A" to QualityTier.A, "B" to QualityTier.A)

        val load = f.import(corpusText())

        load shouldBe CorpusLoad.Updated(
            id = FILE_ID,
            added = 0,
            requalified = 2,
            // `tierA` cuenta lo escrito ahora, añadido o recalificado: los dos han quedado en A.
            tierA = 2,
            demotions = emptyList(),
        )
        f.questions.setsFor(f.hash()).map { it.set.qualityTier } shouldContainExactly
            listOf(QualityTier.A, QualityTier.A)
    }

    "y un conjunto ya respondido se queda en la calidad con la que se midió" {
        // persist devuelve el guardado en cuanto tiene respuestas, así que la revisión humana no
        // reescribe la vara con la que se tomó una medida ya tomada.
        val f = CorpusFixture()
        f.import(corpusText())
        val answered = f.questions.setsFor(f.hash()).first { it.set.variant == "A" }
        f.questions.saveAnswers(listOf(answerTo(answered.questions.first())))
        f.reader.tiers = mapOf("A" to QualityTier.A, "B" to QualityTier.A)

        f.import(corpusText())

        f.questions.load(answered.set.id).shouldNotBeNull().set.qualityTier shouldBe QualityTier.B
        withClue("y el que nadie respondió sí sube") {
            f.questions.setsFor(f.hash()).first { it.set.variant == "B" }
                .set.qualityTier shouldBe QualityTier.A
        }
    }

    "sin conjuntos nuevos y sin cambio de calidad, la recarga no escribe nada" {
        val f = CorpusFixture()
        f.import(corpusText())
        f.questions.persisted.clear()

        f.import(corpusText()) shouldBe CorpusLoad.Skipped(FILE_ID)

        f.questions.persisted.shouldBeEmpty()
    }

    "un curado cuya fila volvió de la copia sin su cuerpo lo recupera al recargar (docs/03 §5.1)" {
        // Auto Backup trae `lectio.db` y deja fuera `filesDir/texts/`: la fila está y el fichero no.
        // Un texto del corpus no se puede reimportar a mano —viaja dentro del APK—, así que si la
        // recarga no lo repone, el texto se queda sin cuerpo para siempre.
        val f = CorpusFixture()
        f.import(corpusText())
        f.texts.contents.remove(TEXT_ID)
        f.questions.persisted.clear()

        val load = f.import(corpusText())

        f.texts.content(TEXT_ID) shouldBe BODY
        load shouldBe CorpusLoad.Updated(
            id = FILE_ID,
            added = 0,
            requalified = 0,
            tierA = 0,
            demotions = emptyList(),
            contentRestored = true,
        )
        withClue("se repuso el cuerpo y nada más: ni conjuntos, ni otra fila") {
            f.questions.persisted.shouldBeEmpty()
            f.texts.observeAll().first().size shouldBe 1
            f.texts.segments(TEXT_ID, SegmentKind.CHUNK).single().id shouldBe SEGMENT_ID
        }
    }

    "el cuerpo repuesto no impide que entre lo pendiente en la misma recarga" {
        val f = CorpusFixture()
        f.import(corpusText())
        f.texts.contents.remove(TEXT_ID)
        f.questions.persisted.clear()

        val load = f.import(corpusText(variants = listOf("A", "B", "C")))

        f.texts.content(TEXT_ID) shouldBe BODY
        load shouldBe CorpusLoad.Updated(
            id = FILE_ID,
            added = 1,
            requalified = 0,
            tierA = 0,
            demotions = emptyList(),
            contentRestored = true,
        )
        f.storedVariants() shouldBe listOf("A", "B", "C")
    }

    "con el cuerpo en su sitio la recarga sigue siendo Skipped y no lo reescribe" {
        // `Skipped` sigue significando «no se escribió nada» (punto 3 del KDoc de la clase).
        val f = CorpusFixture()
        f.import(corpusText())

        f.import(corpusText()) shouldBe CorpusLoad.Skipped(FILE_ID)

        f.texts.content(TEXT_ID) shouldBe BODY
    }

    "un fichero descartado por el filtro 1 no añade nada, aunque su texto ya esté cargado" {
        val f = CorpusFixture()
        f.import(corpusText())
        f.questions.persisted.clear()
        f.reader.rejection = "1 ítem se respondió con el texto tapado"

        val load = f.import(corpusText(variants = listOf("A", "B", "C")))

        load shouldBe CorpusLoad.Rejected(FILE_ID, "1 ítem se respondió con el texto tapado")
        f.questions.persisted.shouldBeEmpty()
        f.storedVariants() shouldBe listOf("A", "B")
    }

    "el resumen del registro distingue los cuatro casos" {
        val summary = listOf(
            CorpusLoad.Loaded("div-001", sets = 2, tierA = 1, demotions = listOf("div-001 B: sin firma")),
            CorpusLoad.Updated("nar-002", added = 1, requalified = 1, tierA = 2, demotions = emptyList()),
            CorpusLoad.Skipped("div-003"),
            CorpusLoad.Rejected("nar-004", "el fichero usa el esquema 2"),
        ).summary()

        summary shouldContain "1 cargados, 1 actualizados, 1 ya estaban, 1 rechazados"
        // El denominador cuenta lo escrito, añadido o recalificado: 2 del cargado más 2 del
        // actualizado. Con solo `added`, la mañana en que se cierra A5 se leería «de 0».
        summary shouldContain "conjuntos de calidad A: 3 de 4"
        summary shouldContain "actualizado nar-002: 1 conjunto(s) nuevos, 1 recalificado(s)"
        summary shouldContain "rechazado nar-004: el fichero usa el esquema 2"
        summary shouldContain "div-001 B: sin firma"
    }

    "el resumen dice cuándo no se escribió nada porque lo pendiente ya estaba respondido" {
        val summary = listOf(
            CorpusLoad.Updated("div-001", added = 0, requalified = 0, tierA = 0, demotions = emptyList()),
        ).summary()

        // Es el caso de un texto cuyas dos variantes se gastaron antes de A5: el fichero pide
        // subirlas y `persist` se niega. Sin esta coletilla, el registro parecería un fallo.
        summary shouldContain "actualizado div-001: 0 conjunto(s) nuevos, 0 recalificado(s)"
        summary shouldContain "(lo pendiente ya estaba respondido)"
    }

    "el resumen dice «cuerpo repuesto» cuando solo se repuso el cuerpo" {
        val summary = listOf(
            CorpusLoad.Updated(
                "div-001",
                added = 0,
                requalified = 0,
                tierA = 0,
                demotions = emptyList(),
                contentRestored = true,
            ),
        ).summary()

        summary shouldContain "1 actualizados"
        summary shouldContain "actualizado div-001: 0 conjunto(s) nuevos, 0 recalificado(s) (cuerpo repuesto)"
        // No había nada pendiente: decir que lo pendiente ya estaba respondido sería falso.
        summary shouldNotContain "ya estaba respondido"
    }
})

/** El identificador del fichero del corpus, que es el que llevan los resultados de la carga. */
private const val FILE_ID = "div-001"

/** Los que reparte `CountingIds("t")`: el texto primero y su único segmento después. */
private const val TEXT_ID = "t1"
private const val SEGMENT_ID = "t2"

private val BODY = """
    Las mareas suben y bajan dos veces al día. La Luna tira del agua del lado que mira hacia ella
    y la deja abultada, y la inercia hace lo mismo en el lado contrario.

    Por eso hay dos pleamares y dos bajamares en poco más de veinticuatro horas, y no una sola.
""".trimIndent()

/** Los cuatro trastos de una carga, montados igual en cada caso. */
private class CorpusFixture {
    val texts = FakeTextRepository()
    val questions = CountingQuestions()
    val reader = FakeCorpusReader()
    val import = ImportCuratedText(texts, questions, reader, SpanishProfile(), fixedClock(1_000), CountingIds("t"))

    /** El hash con el que se guardó: el del cuerpo, y también el de su único segmento. */
    suspend fun hash(): String = texts.segments(TEXT_ID, SegmentKind.CHUNK).single().contentHash

    /** Las variantes guardadas para ese texto, en el orden en que entraron. */
    suspend fun storedVariants(): List<String?> = questions.setsFor(hash()).map { it.set.variant }
}

/**
 * El repositorio de preguntas de los tests con un contador de escrituras encima: es lo que hace
 * falta para distinguir «no añadió nada» de «lo volvió a escribir igual», que desde fuera se
 * parecen mucho.
 */
private class CountingQuestions(
    private val delegate: FakeQuestionRepository = FakeQuestionRepository(),
) : QuestionRepository by delegate {

    /** Los identificadores de los conjuntos escritos, en orden. */
    val persisted = mutableListOf<String>()

    override suspend fun persist(
        set: GeneratedQuestionSet,
        segmentId: String?,
    ): StoredQuestionSet {
        persisted += stableIdOf(set)
        return delegate.persist(set, segmentId)
    }
}

/**
 * Lo que `:data:corpus` monta sobre `CorpusMapping`, reducido a lo que este caso de uso necesita: un
 * conjunto por variante del fichero, con la versión que manda el esquema —`{schemaVersion}.{revision}`,
 * docs/06 §2.2—. La traducción de verdad, con su calidad y sus rebajas, se prueba en `:qgen:curated`.
 */
private class FakeCorpusReader : CorpusReader {
    var rejection: String? = null
    var demotions: List<String> = emptyList()

    /** La calidad por variante; lo que no esté aquí entra como B, que es un borrador sin firmar. */
    var tiers: Map<String, QualityTier> = emptyMap()

    override fun rejectionOf(text: CorpusText): String? = rejection

    override fun setsOf(
        text: CorpusText,
        segmentHash: String,
    ): List<GeneratedQuestionSet> = text.questionSets.map { set ->
        GeneratedQuestionSet(
            segmentHash = segmentHash,
            generatorId = GeneratorIds.CURATED,
            generatorVersion = "${text.schemaVersion}.${text.revision}",
            qualityTier = tiers[set.variant] ?: QualityTier.B,
            language = text.language,
            variant = set.variant,
            questions = set.questions.map {
                GeneratedQuestion(
                    type = it.type,
                    stem = it.stem,
                    options = it.options,
                    correctIndex = it.correctIndex,
                    isTrap = it.trap,
                )
            },
        )
    }

    override fun demotionsOf(text: CorpusText): List<String> = demotions
}

private fun corpusText(
    revision: Int = 1,
    variants: List<String> = listOf("A", "B"),
) = CorpusText(
    schemaVersion = CORPUS_SCHEMA_VERSION,
    revision = revision,
    id = FILE_ID,
    title = "Las mareas",
    author = null,
    genre = TextGenre.DIVULGACION,
    language = "es",
    license = CorpusLicense.PROPIO,
    attribution = "Escrito para el corpus de Lectio",
    sourceUrl = null,
    text = BODY,
    questionSets = variants.map { variant ->
        CorpusQuestionSet(
            variant = variant,
            questions = listOf(
                CorpusQuestion(
                    id = "$FILE_ID-$variant-1",
                    type = QuestionType.LITERAL,
                    stem = "¿Cuántas pleamares hay en poco más de veinticuatro horas?",
                    options = listOf("Dos", "Una", "Cuatro", "Ninguna"),
                    correctIndex = 0,
                    answerableWithoutText = false,
                ),
            ),
        )
    },
)

/** El identificador que [stableIdOf] le da a un conjunto de la revisión 1 de este fichero. */
private fun setIdOf(
    hash: String,
    variant: String,
) = "${GeneratorIds.CURATED}:${versionOf(1)}:$hash:$variant"

private fun versionOf(revision: Int) = "$CORPUS_SCHEMA_VERSION.$revision"

private fun answerTo(question: QuestionRecord) = AnswerRecord(
    sessionId = "s1",
    blockId = "b1",
    questionId = question.id,
    selectedIndex = question.correctIndex,
    isCorrect = true,
    responseMillis = 4_000,
    confidence = null,
    delayBucket = DelayBucket.IMMEDIATE,
)
