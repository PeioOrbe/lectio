package app.lectio.data.library

import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.domain.TextBodyMissingException
import app.lectio.domain.TextRepository
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [TextRepository] sobre Room y ficheros (docs/03 §2.1): los metadatos y los segmentos en las
 * tablas `text` y `text_segment`; el contenido en `filesDir/texts/{id}.txt`, las notas al pie
 * apartadas al importar (docs/10 §63b) en `filesDir/texts/{id}.notes.txt` y la bibliografía apartada
 * (docs/10 §64b) en `filesDir/texts/{id}.bibliography.txt`, una entrada por línea. Los estilos y la
 * portada de la fase 11 los escribe [FileTextAssetRepository]; aquí solo se borran con el texto.
 *
 * La bibliografía se guarda desde la auditoría del modelo de datos (20-09-2026): era lo único que la
 * cadena de limpiadores quitaba del cuerpo sin dejarlo en ninguna parte, y no se puede volver a
 * extraer, porque el fichero original no se copia (docs/10 §28a).
 *
 * Los ficheros se escriben antes que la fila y, si la fila no entra (mismo `contentHash`, un
 * segmento repetido), se borran: nunca queda una fila sin fichero ni un fichero sin fila. Por lo
 * mismo, un texto se borra fila primero y ficheros después, y solo si la fila se borró.
 *
 * Las dos escrituras en la base van sin cancelación ([NonCancellable]): una inserción que llega a
 * confirmarse y se cancela al volver lanzaría la excepción de la cancelación, y los ficheros de un
 * texto guardado se borrarían; un borrado confirmado y cancelado dejaría sus ficheros huérfanos.
 */
@Suppress("TooManyFunctions") // implementa TextRepository entero: un repositorio por agregado
class FileTextRepository(
    private val filesDir: File,
    private val dao: TextDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TextRepository {
    override suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord>,
        notes: List<String>,
        bibliography: List<String>,
    ) = withContext(io) {
        require(segments.all { it.textId == record.id }) { "hay segmentos que no son del texto ${record.id}" }
        val contentFile = File(filesDir, record.contentPath)
        val notesFile = notesFile(record.id)
        val bibliographyFile = bibliographyFile(record.id)
        val noteLines = notes.toApartLines()
        val bibliographyLines = bibliography.toApartLines()
        // Si ya hay ficheros con ese nombre son de otro texto, y el borrado de abajo los perdería.
        check(!contentFile.exists() && !notesFile.exists() && !bibliographyFile.exists()) {
            "ya hay ficheros para el texto ${record.id}"
        }
        var saved = false
        try {
            contentFile.parentFile?.mkdirs()
            contentFile.writeText(content, Charsets.UTF_8)
            if (noteLines.isNotEmpty()) notesFile.writeText(noteLines.joinToString("\n"), Charsets.UTF_8)
            if (bibliographyLines.isNotEmpty()) {
                bibliographyFile.writeText(bibliographyLines.joinToString("\n"), Charsets.UTF_8)
            }
            withContext(NonCancellable) {
                dao.insertWithSegments(record.toEntity(), segments.map { it.toEntity() })
            }
            saved = true
        } finally {
            if (!saved) {
                contentFile.delete()
                notesFile.delete()
                bibliographyFile.delete()
            }
        }
    }

    /**
     * Repone el cuerpo de una fila que ya existe cuando su fichero falta, que es lo que queda tras
     * restaurar desde la nube (los textos no van en el respaldo, docs/03 §5.1). Las notas y la
     * bibliografía se reponen solo si tampoco están, y nada se sobrescribe: si el fichero está, esto
     * no hace nada y devuelve false. La fila y los segmentos no se tocan, porque el contenido que se
     * repone es el mismo —lo dice el `contentHash` de quien llama— y sus offsets siguen valiendo.
     */
    override suspend fun restoreContent(
        id: String,
        content: String,
        notes: List<String>,
        bibliography: List<String>,
    ): Boolean = withContext(io) {
        val record = dao.get(id) ?: return@withContext false
        val contentFile = File(filesDir, record.contentPath)
        if (contentFile.exists()) return@withContext false
        contentFile.parentFile?.mkdirs()
        contentFile.writeText(content, Charsets.UTF_8)
        restoreApart(notesFile(id), notes)
        restoreApart(bibliographyFile(id), bibliography)
        true
    }

    private fun restoreApart(
        file: File,
        lines: List<String>,
    ) {
        val apart = lines.toApartLines()
        if (apart.isNotEmpty() && !file.exists()) file.writeText(apart.joinToString(separator = "\n"), Charsets.UTF_8)
    }

    override suspend fun findByHash(hash: String): TextRecord? = dao.findByHash(hash)?.toRecord()

    override suspend fun get(id: String): TextRecord? = dao.get(id)?.toRecord()

    /**
     * Sin fila, el fallo de siempre; con fila y sin fichero, [TextBodyMissingException], que es lo que deja
     * restaurar desde la nube (docs/03 §5.1) y lo que la pantalla tiene que poder decir tal cual.
     */
    override suspend fun content(id: String): String = withContext(io) {
        val record = requireNotNull(dao.get(id)) { "no existe el texto $id" }
        val file = File(filesDir, record.contentPath)
        if (!file.exists()) throw TextBodyMissingException(id)
        file.readText(Charsets.UTF_8)
    }

    /** Sin fichero de notas, ninguna: un texto pegado o uno sin notas no lo tiene. */
    override suspend fun notes(id: String): List<String> = readApart(notesFile(id))

    /** Sin fichero de bibliografía, ninguna: igual que [notes]. */
    override suspend fun bibliography(id: String): List<String> = readApart(bibliographyFile(id))

    private suspend fun readApart(file: File): List<String> = withContext(io) {
        if (file.exists()) file.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
    }

    override suspend fun markOpened(
        id: String,
        at: Instant,
    ) = dao.markOpened(id, at)

    override fun observeAll(): Flow<List<TextRecord>> = dao.observeAll().map { list -> list.map { it.toRecord() } }

    override fun observe(id: String): Flow<TextRecord?> = dao.observe(id).map { it?.toRecord() }

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> = dao.segmentsOf(textId, kind).map { it.toRecord() }

    override suspend fun segment(id: String): TextSegmentRecord? = dao.getSegment(id)?.toRecord()

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        dao.observeSegmentsOf(textId).map { list -> list.map { it.toRecord() } }

    /**
     * Room vuelve a emitir con cualquier cambio en `text_segment`, sea del texto que sea; solo
     * pasa un recuento que cambió. Un texto sin trozos no está en el mapa: tiene 0.
     */
    override fun observeChunkCounts(): Flow<Map<String, Int>> = dao.observeSegmentCounts(SegmentKind.CHUNK)
        .map { rows -> rows.associate { it.textId to it.count } }
        .distinctUntilChanged()

    /** La negativa con trozos leídos la decide [TextDao.replaceSegments], en su transacción. */
    override suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentRecord>,
    ): Boolean {
        require(segments.all { it.textId == textId }) { "hay segmentos que no son del texto $textId" }
        return dao.replaceSegments(textId, segments.map { it.toEntity() })
    }

    /** Un curado o un texto que no existe no cambian ([TextDao.markRemoved]). */
    override suspend fun markRemoved(
        id: String,
        at: Instant,
    ) {
        dao.markRemoved(id, at)
    }

    override suspend fun restore(id: String) {
        dao.restore(id)
    }

    /**
     * La consulta misma se niega con sesiones o si es curado ([TextDao.delete]); solo si borró la
     * fila, y con ella los segmentos, se borran el contenido, las notas, la bibliografía, los estilos
     * (`texts/{id}.styles`, G591) y la portada (`covers/{contentHash}.jpg`, G593), que es la del
     * `contentHash` de la fila que se borró. Un texto que no existe devuelve false.
     */
    override suspend fun delete(id: String): Boolean = withContext(io + NonCancellable) {
        val record = dao.get(id) ?: return@withContext false
        val deleted = dao.delete(id) == 1
        if (deleted) {
            File(filesDir, record.contentPath).delete()
            notesFile(id).delete()
            bibliographyFile(id).delete()
            TextAssetFiles.styles(filesDir, id).delete()
            TextAssetFiles.cover(filesDir, record.contentHash).delete()
        }
        deleted
    }

    override suspend fun setGenre(
        id: String,
        genre: TextGenre,
    ) {
        dao.setGenre(id, genre, AssignedBy.USER)
    }

    /** Junto al contenido, con el mismo id (docs/03 §2.1): se respalda como él. */
    private fun notesFile(id: String) = File(filesDir, "$TEXTS_DIR/$id$NOTES_SUFFIX")

    /** Junto a las notas, con el mismo id: se respalda igual. */
    private fun bibliographyFile(id: String) = File(filesDir, "$TEXTS_DIR/$id$BIBLIOGRAPHY_SUFFIX")

    private companion object {
        const val TEXTS_DIR = "texts"
        const val NOTES_SUFFIX = ".notes.txt"
        const val BIBLIOGRAPHY_SUFFIX = ".bibliography.txt"
    }
}

/**
 * Una nota o una entrada de bibliografía por línea. Llegan sin saltos (cada una es un párrafo de lo
 * apartado, `ComposedText.footnotes` y `ComposedText.bibliography`), pero si alguna trajera uno se une
 * con un espacio: partida en dos, serían dos al leerlas. Las vacías no se guardan.
 */
internal fun List<String>.toApartLines(): List<String> =
    map { it.replace(LINE_BREAKS, " ").trim() }.filter { it.isNotEmpty() }

private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")

/** Público como [TextEntity.toRecord]: lo usa el importador de copias, en `:data:sessions`. */
fun TextRecord.toEntity() = TextEntity(
    id = id, title = title, author = author, source = source, originalUri = originalUri,
    contentPath = contentPath, contentHash = contentHash, language = language, genre = genre,
    genreAssignedBy = genreAssignedBy, wordCount = wordCount, charCount = charCount,
    syllableCount = syllableCount, sentenceCount = sentenceCount, paragraphCount = paragraphCount,
    inflesz = inflesz, fernandezHuerta = fernandezHuerta, meanWordLength = meanWordLength,
    meanSentenceLength = meanSentenceLength, rareWordRatio = rareWordRatio, lexiconId = lexiconId,
    difficultyScore = difficultyScore, ocrUsed = ocrUsed, extractionQuality = extractionQuality,
    importedAt = importedAt, lastOpenedAt = lastOpenedAt, isCurated = isCurated,
    reservedFor = reservedFor, removedAt = removedAt,
    cleanersDisabled = cleanersDisabled, hyphenJoinsApplied = hyphenJoinsApplied,
    hyphenJoinsConfirmed = hyphenJoinsConfirmed,
    hyphenJoinsRejected = hyphenJoinsRejected, manuallyEdited = manuallyEdited,
    pipelineVersion = pipelineVersion, sourcePages = sourcePages, sourcePageCount = sourcePageCount,
    qualityFormulaId = qualityFormulaId, difficultyFormulaId = difficultyFormulaId,
    genreSuggested = genreSuggested, pageMap = pageMap, series = series, seriesIndex = seriesIndex.finiteOrNull(),
)

/**
 * Público y no `internal` porque lo usa también el volcado de copia de seguridad, que vive en
 * `:data:sessions` (docs/03 §5): es el único traductor de `text` que hay, y tener dos copias es
 * como se separan sin que nadie lo note.
 *
 * El mapa de páginas (`pageMap`, v11) viaja tal cual en las dos direcciones, en sus tres estados —null,
 * `"UNKNOWN"` y `"pm1:…"`—: quien lo entiende es `PageMap.decode`, no el repositorio. Como la
 * restauración usa estos mismos traductores, una copia lo devuelve igual que salió.
 *
 * La serie (`series` y `seriesIndex`, v12, G592) también, y aquí va escrita a mano en los dos sentidos
 * porque las dos columnas tienen valor por defecto a ambos lados: olvidarla en uno de los dos traductores
 * compila y la deja a null sin avisar, que es «sin serie conocida» y no un error.
 *
 * Con una excepción: un `seriesIndex` que no es finito —infinito o NaN, lo que da leer un `1e999` de unos
 * metadatos— sale de los dos traductores **como null** ([finiteOrNull]). El volcado JSON no admite números
 * no finitos, así que uno solo en la base haría fallar cada `lectio-full.json`, la copia diaria entera
 * con él; y SQLite guarda el infinito tal cual. Un número que no es un número no ordena ningún libro de la
 * serie, que es lo mismo que no tenerlo.
 */
fun TextEntity.toRecord() = TextRecord(
    id = id, title = title, author = author, source = source, originalUri = originalUri,
    contentPath = contentPath, contentHash = contentHash, language = language, genre = genre,
    genreAssignedBy = genreAssignedBy, wordCount = wordCount, charCount = charCount,
    syllableCount = syllableCount, sentenceCount = sentenceCount, paragraphCount = paragraphCount,
    inflesz = inflesz, fernandezHuerta = fernandezHuerta, meanWordLength = meanWordLength,
    meanSentenceLength = meanSentenceLength, rareWordRatio = rareWordRatio, lexiconId = lexiconId,
    difficultyScore = difficultyScore, ocrUsed = ocrUsed, extractionQuality = extractionQuality,
    importedAt = importedAt, lastOpenedAt = lastOpenedAt, isCurated = isCurated,
    reservedFor = reservedFor, removedAt = removedAt,
    cleanersDisabled = cleanersDisabled, hyphenJoinsApplied = hyphenJoinsApplied,
    hyphenJoinsConfirmed = hyphenJoinsConfirmed,
    hyphenJoinsRejected = hyphenJoinsRejected, manuallyEdited = manuallyEdited,
    pipelineVersion = pipelineVersion, sourcePages = sourcePages, sourcePageCount = sourcePageCount,
    qualityFormulaId = qualityFormulaId, difficultyFormulaId = difficultyFormulaId,
    genreSuggested = genreSuggested, pageMap = pageMap, series = series, seriesIndex = seriesIndex.finiteOrNull(),
)

/** El número de la serie si es finito; si no, null ([TextEntity.toRecord] dice por qué). */
internal fun Double?.finiteOrNull(): Double? = this?.takeIf { it.isFinite() }

/** Público por lo mismo que [TextRecord.toEntity]. */
fun TextSegmentRecord.toEntity() = TextSegmentEntity(
    id = id, textId = textId, kind = kind, label = label, orderIndex = orderIndex, charStart = charStart,
    charEnd = charEnd, contentHash = contentHash, wordCount = wordCount, syllableCount = syllableCount,
    difficultyScore = difficultyScore, genreOverride = genreOverride, hasQuestionSet = hasQuestionSet,
    charCount = charCount,
)

/** Público por lo mismo que [TextEntity.toRecord]. */
fun TextSegmentEntity.toRecord() = TextSegmentRecord(
    id = id, textId = textId, kind = kind, label = label, orderIndex = orderIndex, charStart = charStart,
    charEnd = charEnd, contentHash = contentHash, wordCount = wordCount, syllableCount = syllableCount,
    difficultyScore = difficultyScore, genreOverride = genreOverride, hasQuestionSet = hasQuestionSet,
    charCount = charCount,
)
