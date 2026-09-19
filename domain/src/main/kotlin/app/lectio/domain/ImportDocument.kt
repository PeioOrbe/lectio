package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.ScanVerdict
import app.lectio.engine.ingest.ScannedDetector
import app.lectio.engine.tokenizer.LanguageProfile
import java.time.Clock
import kotlinx.coroutines.flow.first

/** Lo que sale de extraer un fichero. */
sealed interface ExtractOutcome {
    /** Listo para revisar (docs/05 §4). */
    data class Ready(val review: DocumentReview) : ExtractOutcome

    /**
     * Parece escaneado (docs/05 §2.1: menos de 50 caracteres por página en 3 páginas). Sin OCR en la
     * fase 2 (docs/10 §60): la app lo dice y no importa nada.
     */
    data class LooksScanned(val verdict: ScanVerdict) : ExtractOutcome

    data object PasswordRequired : ExtractOutcome

    data object WrongPassword : ExtractOutcome

    /** Ningún extractor sabe leerlo (por tipo ni por extensión). */
    data object Unsupported : ExtractOutcome

    /** Se leyó y no tiene texto de cuerpo: sin palabras no hay nada que revisar. */
    data object Empty : ExtractOutcome

    data class Unreadable(val reason: String) : ExtractOutcome
}

/** Lo que el usuario rellena en la revisión antes de guardar. */
data class ImportDetails(
    val title: String,
    val author: String?,
    val genre: TextGenre,
    /**
     * `HEURISTIC` si dejó el género propuesto tal cual; `USER` si eligió uno, aunque fuera el mismo
     * (docs/10 §71b).
     */
    val genreAssignedBy: AssignedBy,
)

/**
 * Importar un fichero (docs/05 §1): elegir extractor, abrir, extraer, detectar si está escaneado,
 * revisar y guardar.
 *
 * - [open]: con el extractor que dice `canRead`; sin ninguno, `OpenResult.Unreadable`.
 * - [extract]: extrae las páginas pedidas y, si el documento tiene geometría (PDF) y
 *   `ScannedDetector` dice que parece escaneado, devuelve [ExtractOutcome.LooksScanned]. Si no, una
 *   [DocumentReview] con el tamaño de trozo de los ajustes (`UserPreferences.coherent()`,
 *   `chunkMinWords` y `chunkMaxWords`) y el perfil de lengua de la app.
 * - [save]: guarda el texto de la instantánea revisada. Mismo `contentHash` que uno existente: no se
 *   duplica; si estaba quitado de la biblioteca se devuelve a ella (`restore`), y se devuelve el que
 *   había con `alreadyExisted`. Si no, un [app.lectio.core.model.TextRecord] con la fuente del
 *   formato (PDF, TXT, MARKDOWN), `originalUri` = la URI (solo referencia, docs/10 §28a),
 *   `extractionQuality` = la puntuación de la instantánea, `ocrUsed` = false, las métricas del
 *   cuerpo y el léxico en uso; con sus segmentos ([SegmentPlan.toRecords]) y sus notas, todo o nada.
 *   Devuelve también el primer trozo, que es por donde se empieza a leer.
 *
 * Dos precisiones de [extract]:
 *
 * - El PDF escaneado se juzga siempre por las páginas de muestra del documento **entero**
 *   (`ScannedDetector.pagesToSample(info.pageCount)`), no por las del rango elegido: un «1-3» de un
 *   libro normal (cubierta, portadilla, página en blanco) parecería escaneado. Si el rango no las
 *   trae, se extraen aparte, que son tres páginas.
 * - El documento está vacío ([ExtractOutcome.Empty]) si ninguna línea de cuerpo tiene una letra.
 *   Se mira antes de limpiar: la cadena solo aparta, no inventa texto.
 */
class ImportDocument(
    private val extractors: Set<DocumentExtractor>,
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val clock: Clock,
    private val ids: IdSource,
) {
    fun canRead(ref: DocumentRef): Boolean = extractors.any { it.canRead(ref) }

    suspend fun open(
        ref: DocumentRef,
        password: String? = null,
    ): OpenResult = extractorFor(ref)?.open(ref, password) ?: OpenResult.Unreadable(noExtractor(ref))

    suspend fun extract(
        ref: DocumentRef,
        password: String? = null,
        pages: Set<Int>? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ExtractOutcome {
        val extractor = extractorFor(ref) ?: return ExtractOutcome.Unsupported
        val request = Request(extractor, ref, password, pages)
        // se abre también aquí: el DocumentInfo dice las páginas del original y la fuente del formato
        return when (val opened = extractor.open(ref, password)) {
            is OpenResult.Opened -> extractOpened(request, opened.info, onProgress)
            OpenResult.PasswordRequired -> ExtractOutcome.PasswordRequired
            OpenResult.WrongPassword -> ExtractOutcome.WrongPassword
            is OpenResult.Unreadable -> ExtractOutcome.Unreadable(opened.reason)
        }
    }

    /**
     * Guarda el texto de [snapshot], la instantánea de [review] que el usuario aceptó. Un texto sin
     * palabras no se guarda (la revisión no deja aceptarlo): falla con `IllegalArgumentException`.
     */
    suspend fun save(
        review: DocumentReview,
        snapshot: ReviewSnapshot,
        details: ImportDetails,
    ): ImportOutcome {
        val composed = snapshot.composed
        val body = composed.body
        require(snapshot.metrics.wordCount > 0) { "el texto revisado no tiene palabras" }
        val hash = ContentHash.sha256(body)
        texts.findByHash(hash)?.let { return TextImports.reimported(texts, it) }
        val id = ids.newId()
        val m = snapshot.metrics
        val record = TextRecord(
            id = id,
            title = details.title.trim()
                .ifBlank { review.info?.title?.trim().orEmpty() }
                .ifBlank { TextImports.defaultTitle(body) },
            author = details.author?.trim()?.ifBlank { null },
            // sin DocumentInfo no hay fichero: es texto que llegó como texto (compartido, pegado)
            source = review.info?.source ?: TextSource.PASTED,
            originalUri = review.ref?.uri,
            contentPath = "texts/$id.txt",
            contentHash = hash,
            language = profile.languageTag,
            genre = details.genre,
            genreAssignedBy = details.genreAssignedBy,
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
            difficultyScore = snapshot.difficultyScore,
            ocrUsed = false, // sin OCR en la fase 2 (docs/10 §60)
            extractionQuality = snapshot.quality.score,
            importedAt = clock.instant(),
            lastOpenedAt = null,
            isCurated = false,
        )
        val segments = snapshot.plan.toRecords(id, ids)
        texts.save(record, body, segments, composed.footnotes)
        return ImportOutcome(record, alreadyExisted = false, firstChunk = TextImports.firstChunk(segments))
    }

    private fun extractorFor(ref: DocumentRef): DocumentExtractor? = extractors.firstOrNull { it.canRead(ref) }

    private fun noExtractor(ref: DocumentRef): String =
        "ningún extractor lee ${ref.displayName ?: ref.uri} (${ref.mimeType ?: "tipo desconocido"})"

    /** Lo que se pidió extraer. */
    private class Request(
        val extractor: DocumentExtractor,
        val ref: DocumentRef,
        val password: String?,
        val pages: Set<Int>?,
    )

    private suspend fun extractOpened(
        request: Request,
        info: DocumentInfo,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractOutcome =
        when (val r = request.extractor.extract(request.ref, request.password, request.pages, onProgress)) {
            is ExtractResult.Extracted -> judge(request, info, r.doc)
            ExtractResult.PasswordRequired -> ExtractOutcome.PasswordRequired
            ExtractResult.WrongPassword -> ExtractOutcome.WrongPassword
            is ExtractResult.Unreadable -> ExtractOutcome.Unreadable(r.reason)
        }

    /** Escaneado, vacío o listo para revisar. */
    private suspend fun judge(
        request: Request,
        info: DocumentInfo,
        doc: DocumentModel,
    ): ExtractOutcome {
        val verdict = scanVerdict(request, info, doc)
        return when {
            verdict != null && verdict.scanned -> ExtractOutcome.LooksScanned(verdict)
            doc.allLines().none { line -> line.role == LineRole.BODY && line.text.any { it.isLetter() } } ->
                ExtractOutcome.Empty
            else -> ExtractOutcome.Ready(
                DocumentReview(
                    extracted = doc,
                    info = info,
                    ref = request.ref,
                    pages = request.pages,
                    profile = profile,
                    chunkConfig = TextImports.chunkConfig(settings.preferences.first()),
                ),
            )
        }
    }

    /**
     * El veredicto sobre las páginas de muestra del documento entero; null si no tiene geometría (TXT,
     * Markdown: no hay capa de texto que pueda faltar) o si las muestras no se pudieron extraer, que
     * no es prueba de nada.
     */
    private suspend fun scanVerdict(
        request: Request,
        info: DocumentInfo,
        doc: DocumentModel,
    ): ScanVerdict? {
        if (!doc.meta.hasGeometry) return null
        val sample = ScannedDetector.pagesToSample(info.pageCount)
        val byIndex = doc.pages.associateBy { it.index }
        val sampled = if (sample.all { it in byIndex }) {
            doc.copy(pages = sample.map { byIndex.getValue(it) })
        } else {
            val extra = request.extractor.extract(request.ref, request.password, sample.toSet())
            (extra as? ExtractResult.Extracted)?.doc?.let { d ->
                val wanted = d.pages.filter { it.index in sample }
                if (wanted.isEmpty()) d else d.copy(pages = wanted)
            }
        }
        return sampled?.let { ScannedDetector.looksScanned(it) }
    }
}
