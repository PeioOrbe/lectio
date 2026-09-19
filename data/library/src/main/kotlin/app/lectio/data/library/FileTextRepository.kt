package app.lectio.data.library

import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.model.TextRecord
import app.lectio.domain.TextRepository
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [TextRepository] sobre Room y ficheros (docs/03 §2.1): los metadatos en la tabla `text`, el
 * contenido en `filesDir/texts/{id}.txt`. El fichero se escribe antes que la fila y, si la fila
 * no entra (mismo `contentHash`), se borra: nunca queda una fila sin fichero ni al revés.
 */
class FileTextRepository(
    private val filesDir: File,
    private val dao: TextDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TextRepository {
    override suspend fun save(
        record: TextRecord,
        content: String,
    ) = withContext(io) {
        val file = File(filesDir, record.contentPath)
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        var inserted = false
        try {
            dao.insert(record.toEntity())
            inserted = true
        } finally {
            if (!inserted) file.delete()
        }
    }

    override suspend fun findByHash(hash: String): TextRecord? = dao.findByHash(hash)?.toRecord()

    override suspend fun get(id: String): TextRecord? = dao.get(id)?.toRecord()

    override suspend fun content(id: String): String = withContext(io) {
        val record = requireNotNull(dao.get(id)) { "no existe el texto $id" }
        File(filesDir, record.contentPath).readText(Charsets.UTF_8)
    }

    override suspend fun markOpened(
        id: String,
        at: Instant,
    ) = dao.markOpened(id, at)

    override fun observeAll(): Flow<List<TextRecord>> = dao.observeAll().map { list -> list.map { it.toRecord() } }
}

internal fun TextRecord.toEntity() = TextEntity(
    id = id, title = title, author = author, source = source, originalUri = originalUri,
    contentPath = contentPath, contentHash = contentHash, language = language, genre = genre,
    genreAssignedBy = genreAssignedBy, wordCount = wordCount, charCount = charCount,
    syllableCount = syllableCount, sentenceCount = sentenceCount, paragraphCount = paragraphCount,
    inflesz = inflesz, fernandezHuerta = fernandezHuerta, meanWordLength = meanWordLength,
    meanSentenceLength = meanSentenceLength, rareWordRatio = rareWordRatio, lexiconId = lexiconId,
    difficultyScore = difficultyScore, ocrUsed = ocrUsed, extractionQuality = extractionQuality,
    importedAt = importedAt, lastOpenedAt = lastOpenedAt, isCurated = isCurated, removedAt = removedAt,
)

internal fun TextEntity.toRecord() = TextRecord(
    id = id, title = title, author = author, source = source, originalUri = originalUri,
    contentPath = contentPath, contentHash = contentHash, language = language, genre = genre,
    genreAssignedBy = genreAssignedBy, wordCount = wordCount, charCount = charCount,
    syllableCount = syllableCount, sentenceCount = sentenceCount, paragraphCount = paragraphCount,
    inflesz = inflesz, fernandezHuerta = fernandezHuerta, meanWordLength = meanWordLength,
    meanSentenceLength = meanSentenceLength, rareWordRatio = rareWordRatio, lexiconId = lexiconId,
    difficultyScore = difficultyScore, ocrUsed = ocrUsed, extractionQuality = extractionQuality,
    importedAt = importedAt, lastOpenedAt = lastOpenedAt, isCurated = isCurated, removedAt = removedAt,
)
