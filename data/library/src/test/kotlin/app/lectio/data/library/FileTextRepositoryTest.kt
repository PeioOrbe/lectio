package app.lectio.data.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FileTextRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var dir: File
    private lateinit var repository: FileTextRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.cacheDir, "repo-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        repository = FileTextRepository(dir, db.textDao(), UnconfinedTestDispatcher())
    }

    @After
    fun close() = db.close()

    @Test
    fun guardaLaFilaYElFicheroYLosDevuelveIguales() = runTest {
        repository.save(record, "Texto limpio.\n\nSegundo párrafo.")
        File(dir, "texts/t1.txt").readText() shouldBe "Texto limpio.\n\nSegundo párrafo."
        repository.get("t1") shouldBe record
        repository.findByHash("hash") shouldBe record
        repository.content("t1") shouldBe "Texto limpio.\n\nSegundo párrafo."
        repository.observeAll().first().map { it.id } shouldBe listOf("t1")
        repository.markOpened("t1", Instant.ofEpochMilli(9_000))
        repository.get("t1")!!.lastOpenedAt shouldBe Instant.ofEpochMilli(9_000)
    }

    @Test
    fun unHashRepetidoNoDejaFicheroHuerfano() = runTest {
        repository.save(record, "uno")
        shouldThrowAny { repository.save(record.copy(id = "t2", contentPath = "texts/t2.txt"), "dos") }
        File(dir, "texts/t2.txt").exists().shouldBeFalse()
        repository.get("t2").shouldBeNull()
    }

    @Test
    fun unTextoQuitadoLlegaConSuFechaYFueraDeLaBiblioteca() = runTest {
        repository.save(record, "uno")
        db.textDao().markRemoved("t1", Instant.ofEpochMilli(7_000))
        repository.get("t1") shouldBe record.copy(removedAt = Instant.ofEpochMilli(7_000))
        repository.findByHash("hash")!!.removedAt shouldBe Instant.ofEpochMilli(7_000)
        repository.observeAll().first().shouldBeEmpty()
    }

    @Test
    fun laFechaDeBorradoVaYVuelveEntreRegistroYFila() {
        val removed = record.copy(removedAt = Instant.ofEpochMilli(7_000))
        removed.toEntity().removedAt shouldBe Instant.ofEpochMilli(7_000)
        removed.toEntity().toRecord() shouldBe removed
        record.toEntity().toRecord() shouldBe record
    }

    private val record = TextRecord(
        id = "t1", title = "Prueba", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/t1.txt", contentHash = "hash", language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 4, charCount = 25, syllableCount = 9, sentenceCount = 2,
        paragraphCount = 2, inflesz = 80.0, fernandezHuerta = 85.0, meanWordLength = 6.25, meanSentenceLength = 2.0,
        rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.2, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.ofEpochMilli(500), lastOpenedAt = null, isCurated = false,
    )
}
