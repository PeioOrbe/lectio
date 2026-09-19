package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.engine.ingest.ScanVerdict
import app.lectio.engine.tokenizer.LanguageProfile
import java.time.Clock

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
    ): OpenResult = TODO("oleada 2")

    suspend fun extract(
        ref: DocumentRef,
        password: String? = null,
        pages: Set<Int>? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ExtractOutcome = TODO("oleada 2")

    suspend fun save(
        review: DocumentReview,
        snapshot: ReviewSnapshot,
        details: ImportDetails,
    ): ImportOutcome = TODO("oleada 2")
}
