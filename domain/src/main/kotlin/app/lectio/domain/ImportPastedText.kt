package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.cleaners.CharacterNormalizer
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer
import java.time.Clock
import kotlinx.coroutines.flow.first

/** Qué pasó al importar: el texto nuevo, o el que ya existía con el mismo contenido. */
data class ImportOutcome(
    val text: TextRecord,
    val alreadyExisted: Boolean,
    /** Existía pero estaba quitado de la biblioteca, y al reimportarlo ha vuelto (docs/03 §2.1). */
    val restored: Boolean = false,
    /**
     * La fila estaba y su fichero no —lo que queda tras restaurar desde la nube (docs/03 §5.1)—, y
     * reimportarlo ha repuesto el cuerpo con sus notas y su bibliografía.
     */
    val contentRestored: Boolean = false,
    /** El primer trozo, por donde se empieza a leer; null en un texto sin trozos (los de la fase 1). */
    val firstChunk: TextSegmentRecord? = null,
    /**
     * El texto quedó guardado —o ya estaba—, pero no todo lo que lo acompaña fuera de la base (fase 11): sus
     * estilos o su portada fallaron al escribirse, casi siempre por el disco. No es un fallo del guardado, y
     * decir «no se pudo guardar el texto» con el texto ya en la biblioteca sería falso (revisión de la capa B,
     * B26). Volver a importar el mismo fichero lo intenta otra vez: [TextImports.reimported] repone lo que
     * falta. Una portada que no se deja leer no cuenta aquí: el libro se queda sin ella, como uno que no la
     * traía.
     */
    val assetsFailed: Boolean = false,
)

/**
 * Texto pegado (docs/08 §8, fase 1; hueco G6): se limpia lo mínimo, se mide y se guarda como
 * `PASTED` con el género que eligió el usuario. Reimportar el mismo texto no crea un duplicado:
 * se reconoce por el hash (docs/05 §6), y si estaba quitado de la biblioteca vuelve a ella.
 *
 * Desde la fase 2 se guarda troceado (docs/05 §5, docs/10 §68d): [SegmentPlanner] sin títulos, porque
 * un texto pegado no los tiene, y con el tamaño de trozo de los ajustes. Es también la vía del texto
 * compartido desde otra app (docs/10 §67b).
 */
class ImportPastedText(
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val clock: Clock,
    private val ids: IdSource,
) {
    suspend operator fun invoke(
        title: String,
        rawText: String,
        genre: TextGenre,
        author: String? = null,
    ): ImportOutcome {
        val content = PastedTextNormalizer.normalize(rawText)
        require(content.isNotBlank()) { "el texto está vacío" }
        val hash = ContentHash.sha256(content)
        texts.findByHash(hash)?.let { return TextImports.reimported(texts, it, content) }

        val tokens = Tokenizer(profile).tokenize(content)
        val m = TextMetrics.of(content, tokens, profile.lexicon)
        val chunkConfig = TextImports.chunkConfig(settings.preferences.first())
        val plan = SegmentPlanner.plan(ComposedText(content), tokens, profile.lexicon, chunkConfig)
        val id = ids.newId()
        val record = TextRecord(
            id = id,
            title = title.trim().ifBlank { TextImports.defaultTitle(content) },
            author = author?.trim()?.ifBlank { null },
            source = TextSource.PASTED,
            originalUri = null,
            contentPath = "texts/$id.txt",
            contentHash = hash,
            language = profile.languageTag,
            genre = genre,
            genreAssignedBy = AssignedBy.USER,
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
            extractionQuality = 1.0, // no se extrajo de ningún formato: nada que estimar
            importedAt = clock.instant(),
            lastOpenedAt = null,
            isCurated = false,
            // procedencia (docs/03 §2.1): un texto pegado no tiene páginas, ni cadena que apagar, ni
            // editor de revisión, ni heurística de género (lo elige el usuario), ni calidad que medir
            cleanersDisabled = "",
            hyphenJoinsApplied = 0,
            hyphenJoinsConfirmed = 0,
            hyphenJoinsRejected = 0,
            manuallyEdited = false,
            pipelineVersion = ImportProvenance.PASTED_PIPELINE_VERSION,
            sourcePages = null,
            sourcePageCount = null,
            qualityFormulaId = ImportProvenance.NONE,
            difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
            genreSuggested = null,
        )
        val segments = plan.toRecords(id, ids)
        texts.save(record, content, segments)
        return ImportOutcome(record, alreadyExisted = false, firstChunk = TextImports.firstChunk(segments))
    }
}

/**
 * La parte de docs/05 §3.1 que un texto pegado necesita, línea a línea con el mismo
 * [CharacterNormalizer] que la ingesta usa en cada renglón: la ingesta y el texto pegado tienen que
 * dar las mismas palabras. NFC, para que `ñ` sea un carácter y las sílabas y el ancla no fallen;
 * ligaduras; espacios raros, tabuladores y sin ruptura a espacio normal; invisibles y caracteres de
 * control fuera; guiones y comillas que el tokenizador no conoce a la forma que sí conoce. Las
 * comillas y rayas que conoce no se tocan: la raya de diálogo significa algo para el tokenizador.
 *
 * Lo que es solo del texto pegado: los saltos de línea se unifican ([TextLines.BREAK]: `\r\n`, `\r`, y
 * también los separadores de línea y de párrafo de Unicode y el NEL, que el normalizador convertiría
 * en espacios y juntarían dos párrafos), cada línea pierde los espacios finales y no queda más de un
 * salto vacío seguido. El guion blando no se conserva al final de línea: una línea pegada es un
 * párrafo, no un renglón cortado. El resto de limpiadores (líneas partidas, encabezados) son de la
 * ingesta.
 */
object PastedTextNormalizer {
    private val BLANK_LINES = Regex("\n{3,}")

    fun normalize(raw: String): String = TextLines.split(raw)
        .joinToString("\n") { CharacterNormalizer.normalize(it, endsLine = false).trimEnd() }
        .replace(BLANK_LINES, "\n\n")
        .trim()
}
