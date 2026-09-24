package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.QualityTier
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.corpus.CorpusText
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.qgen.api.GeneratedQuestionSet
import java.time.Clock

/** De dónde salen los ficheros del corpus. Lo implementa `:data:corpus` sobre `assets`. */
fun interface CorpusCatalog {
    /** Todos los textos del corpus empaquetado, ya deserializados. */
    suspend fun texts(): List<CorpusText>
}

/**
 * Lo que hay que saber de un fichero del corpus y que `:domain` no puede decidir por sí mismo: si
 * se carga, qué conjuntos trae y con qué calidad. Lo sabe `:qgen:curated`, que es un generador y
 * por tanto no se puede nombrar desde aquí (docs/02 §6); el puente lo monta `:data:corpus`.
 */
interface CorpusReader {
    /** Por qué **no** se carga el fichero entero, o `null` si se carga. */
    fun rejectionOf(text: CorpusText): String?

    /** Los conjuntos, cada uno con la calidad que le corresponda (docs/06 §2.4). */
    fun setsOf(
        text: CorpusText,
        segmentHash: String,
    ): List<GeneratedQuestionSet>

    /** Por qué un conjunto firmado no llegó a A. Vacío si ninguno se quedó corto. */
    fun demotionsOf(text: CorpusText): List<String>
}

/** Cómo fue la carga de un texto. Se registra, no se lanza: un fichero malo no tumba la app. */
sealed interface CorpusLoad {
    val id: String

    data class Loaded(
        override val id: String,
        val sets: Int,
        val tierA: Int,
        /** Por qué un conjunto firmado se quedó en B. Vacío si ninguno lo estaba. */
        val demotions: List<String>,
    ) : CorpusLoad

    /** Ya estaba cargado. Es el caso normal a partir del segundo arranque. */
    data class Skipped(override val id: String) : CorpusLoad

    data class Rejected(
        override val id: String,
        val reason: String,
    ) : CorpusLoad
}

/**
 * Mete el corpus curado en la biblioteca (docs/06 §2, docs/02 §3 `data/corpus`).
 *
 * Tres cosas con criterio:
 *
 *  1. **El cuerpo no se normaliza.** Ni un limpiador ni un `trim`. Los offsets de cada ítem
 *     (`sourceCharStart`) apuntan a ese texto exacto, y la huella que se firmó en la revisión
 *     también: tocar una coma invalida los dos a la vez (docs/06 §2.2).
 *  2. **Un solo segmento, el texto entero.** Los textos del corpus son de 300 a 600 palabras, una
 *     sesión, y sus preguntas son sobre el conjunto. Trocearlos repartiría las preguntas entre
 *     trozos y el hash del segmento dejaría de encontrarlas. Y es lo que hace que los offsets del
 *     fichero sean ya los del **cuerpo del trozo**, la convención de `sourceCharStart`: el segmento
 *     empieza en 0 y acaba en `content.length`, así que su cuerpo **es** el cuerpo del fichero.
 *  3. **Idempotente.** Se reconoce por el hash, como cualquier importación: arrancar la app
 *     cincuenta veces no crea cincuenta copias, y un texto ya cargado no se vuelve a tocar.
 */
class ImportCuratedText(
    private val texts: TextRepository,
    private val questions: QuestionRepository,
    private val reader: CorpusReader,
    private val profile: LanguageProfile,
    private val clock: Clock,
    private val ids: IdSource,
) {
    suspend operator fun invoke(corpus: CorpusText): CorpusLoad {
        val rejection = reader.rejectionOf(corpus)
        val hash = ContentHash.sha256(corpus.text)
        return when {
            rejection != null -> CorpusLoad.Rejected(corpus.id, rejection)
            texts.findByHash(hash) != null -> CorpusLoad.Skipped(corpus.id)
            else -> load(corpus, hash)
        }
    }

    private suspend fun load(
        corpus: CorpusText,
        hash: String,
    ): CorpusLoad.Loaded {
        val content = corpus.text
        val textId = ids.newId()
        val record = recordFor(corpus, textId, content, hash)
        val segment = wholeTextSegment(textId, record, content, hash)
        texts.save(record, content, listOf(segment))

        val sets = reader.setsOf(corpus, hash)
        sets.forEach { questions.persist(it, segment.id) }
        return CorpusLoad.Loaded(
            id = corpus.id,
            sets = sets.size,
            tierA = sets.count { it.qualityTier == QualityTier.A },
            demotions = reader.demotionsOf(corpus),
        )
    }

    private fun recordFor(
        corpus: CorpusText,
        textId: String,
        content: String,
        hash: String,
    ): TextRecord {
        val tokens = Tokenizer(profile).tokenize(content)
        val m = TextMetrics.of(content, tokens, profile.lexicon)
        return TextRecord(
            id = textId,
            title = corpus.title,
            author = corpus.author,
            source = TextSource.CURATED,
            originalUri = corpus.sourceUrl,
            contentPath = "texts/$textId.txt",
            contentHash = hash,
            language = corpus.language,
            genre = corpus.genre,
            // El género no se adivina ni lo elige el usuario: viene escrito con el texto, y de que
            // sea el correcto dependen el adaptativo (docs/04 §6) y el emparejamiento de docs/08.
            genreAssignedBy = AssignedBy.CURATED,
            wordCount = m.wordCount,
            charCount = m.charCount,
            syllableCount = m.syllableCount,
            sentenceCount = m.sentenceCount,
            paragraphCount = m.paragraphCount,
            inflesz = m.inflesz,
            fernandezHuerta = m.fernandezHuerta,
            meanWordLength = m.meanWordLength,
            meanSentenceLength = m.meanSentenceLength,
            rareWordRatio = m.rareWordRatio,
            lexiconId = profile.lexicon.id,
            difficultyScore = difficultyScore(m),
            ocrUsed = false,
            extractionQuality = 1.0, // no se extrajo de ningún formato: viene escrito
            importedAt = clock.instant(),
            lastOpenedAt = null,
            isCurated = true,
            // La reserva del fichero (docs/06 §2.2). Sin ella, una sesión de entrenamiento se
            // llevaría por delante uno de los cuatro textos que la línea base necesita vírgenes.
            reservedFor = corpus.reservedFor?.name ?: ImportProvenance.NO_RESERVATION,
            // Procedencia: un texto del corpus no pasó por la cadena de la ingesta, así que no
            // tiene páginas, ni limpiadores apagados, ni uniones, ni calidad de extracción.
            cleanersDisabled = "",
            hyphenJoinsApplied = 0,
            hyphenJoinsConfirmed = 0,
            hyphenJoinsRejected = 0,
            manuallyEdited = false,
            pipelineVersion = ImportProvenance.NONE,
            sourcePages = null,
            sourcePageCount = null,
            qualityFormulaId = ImportProvenance.NONE,
            difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
            genreSuggested = null,
        )
    }

    private fun wholeTextSegment(
        textId: String,
        record: TextRecord,
        content: String,
        hash: String,
    ) = TextSegmentRecord(
        id = ids.newId(),
        textId = textId,
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        // Índices de `String`, que es la unidad de los offsets del corpus y lo que consume
        // `substring`. No es `record.charCount`, que cuenta letras y cifras para el CPM.
        charEnd = content.length,
        // El mismo hash que el del texto, porque el segmento **es** el texto. Es lo que hace que
        // `setsFor(segmentHash)` encuentre las preguntas de este fichero.
        contentHash = hash,
        wordCount = record.wordCount,
        syllableCount = record.syllableCount,
        difficultyScore = record.difficultyScore,
        genreOverride = null,
        hasQuestionSet = true,
        charCount = record.charCount,
    )
}
