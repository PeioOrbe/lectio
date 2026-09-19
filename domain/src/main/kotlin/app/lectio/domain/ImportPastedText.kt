package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Clock

/** Qué pasó al importar: el texto nuevo, o el que ya existía con el mismo contenido. */
data class ImportOutcome(
    val text: TextRecord,
    val alreadyExisted: Boolean,
    /** Existía pero estaba quitado de la biblioteca, y al reimportarlo ha vuelto (docs/03 §2.1). */
    val restored: Boolean = false,
    /** El primer trozo, por donde se empieza a leer; null en un texto sin trozos (los de la fase 1). */
    val firstChunk: TextSegmentRecord? = null,
)

/**
 * Texto pegado (docs/08 §8, fase 1; hueco G6): se limpia lo mínimo, se mide y se guarda como
 * `PASTED` con el género que eligió el usuario. Reimportar el mismo texto no crea un duplicado:
 * se reconoce por el hash (docs/05 §6).
 */
class ImportPastedText(
    private val texts: TextRepository,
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
        val hash = sha256(content)
        texts.findByHash(hash)?.let { return ImportOutcome(it, alreadyExisted = true) }

        val tokens = Tokenizer(profile).tokenize(content)
        val m = TextMetrics.of(content, tokens, profile.lexicon)
        val id = ids.newId()
        val record = TextRecord(
            id = id,
            title = title.trim().ifBlank { defaultTitle(content) },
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
        )
        texts.save(record, content)
        return ImportOutcome(record, alreadyExisted = false)
    }

    /** Sin título, las primeras palabras del texto. */
    private fun defaultTitle(content: String): String =
        content.lineSequence().first { it.isNotBlank() }.trim().take(TITLE_CHARS)

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TITLE_CHARS = 60
    }
}

/**
 * La parte de docs/05 §3.1 que un texto pegado necesita: NFC, para que `ñ` sea un carácter y
 * las sílabas y el ancla no fallen; ligaduras fi y fl de un solo carácter; espacios sin ruptura y caracteres de
 * control; saltos de línea unificados y sin más de un salto vacío seguido. Las comillas y los
 * guiones no se tocan: la raya de diálogo significa algo para el tokenizador. El resto de
 * limpiadores (líneas partidas, encabezados) son de la ingesta de la fase 2.
 */
object PastedTextNormalizer {
    private val LIGATURES = mapOf(
        "\uFB00" to "ff",
        "\uFB01" to "fi",
        "\uFB02" to "fl",
        "\uFB03" to "ffi",
        "\uFB04" to "ffl",
    )

    fun normalize(raw: String): String {
        var s = Normalizer.normalize(raw, Normalizer.Form.NFC)
        LIGATURES.forEach { (lig, plain) -> s = s.replace(lig, plain) }
        s = s.replace("\r\n", "\n").replace('\r', '\n')
        s = s.replace('\u00A0', ' ')
        s = s.filter { it == '\n' || it == '\t' || it.code >= ' '.code }
        s = s.lines().joinToString("\n") { it.trimEnd() }
        return s.replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
