package app.lectio.feature.drills

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextReadingSummary
import app.lectio.domain.TextRepository
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.lang.reflect.Proxy
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * La entrada «Columnas · texto continuo» de la lista (docs/10 §119c), con `ObserveLibrary` y
 * `ObserveTextOverview` de verdad sobre una biblioteca en memoria: lleva el trozo que el inicio propone en
 * «Seguir leyendo» —el de la ficha del texto leído más recientemente sin terminar— y, al terminar ese texto,
 * se queda sin trozo y lo dice. La regla está probada aparte (`ColumnsTextMappingTest`); esto prueba que el
 * ViewModel la conecta.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DrillsViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "la entrada de las columnas lleva el trozo de «Seguir leyendo», y al terminar el texto se queda sin él" {
        runTest {
            val shelf = Shelf()
            val vm = DrillsViewModel(
                FakeDrills(),
                ObserveLibrary(shelf.texts, shelf.sessions),
                ObserveTextOverview(shelf.texts, shelf.sessions),
            )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

            // leído el primero de cuatro trozos: sigue el segundo
            vm.uiState.value.shouldBeInstanceOf<DrillsUiState.Ready>().columnsText shouldBe
                ColumnsText("t1", "t1-k1", "Sobre la memoria", chunkNumber = 2, chunkCount = 4)

            shelf.finish()
            vm.uiState.value.shouldBeInstanceOf<DrillsUiState.Ready>().columnsText.shouldBeNull()
        }
    }
})

/** «Sobre la memoria» en cuatro trozos, con el primero leído; [finish] los da todos por leídos. */
private class Shelf {
    private val readAt = Instant.parse("2026-09-23T10:00:00Z")
    private val summaries =
        MutableStateFlow(mapOf("t1" to TextReadingSummary(lastReadAt = readAt, completedChunks = 1)))
    private val completed = MutableStateFlow(setOf("t1-k0"))
    private val text = TextRecord(
        id = "t1", title = "Sobre la memoria", author = null, source = TextSource.PDF, originalUri = null,
        contentPath = "texts/t1.txt", contentHash = "t1", language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 2_000, charCount = 10_000, syllableCount = 4_000,
        sentenceCount = 120, paragraphCount = 30, inflesz = 60.0, fernandezHuerta = null, meanWordLength = 5.0,
        meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.4, ocrUsed = false,
        extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = false,
    )
    private val segments = (0 until 4).map { i ->
        TextSegmentRecord(
            id = "t1-k$i", textId = "t1", kind = SegmentKind.CHUNK, label = "", orderIndex = i,
            charStart = i * 100, charEnd = (i + 1) * 100, contentHash = "h$i", wordCount = 500,
            syllableCount = 1_000, difficultyScore = 0.4, genreOverride = null, hasQuestionSet = false,
        )
    }

    fun finish() {
        completed.value = segments.map { it.id }.toSet()
        summaries.value = mapOf("t1" to TextReadingSummary(lastReadAt = readAt, completedChunks = segments.size))
    }

    val texts: TextRepository = object : TextRepository by unused<TextRepository>() {
        override fun observeAll(): Flow<List<TextRecord>> = flowOf(listOf(text))

        override fun observeChunkCounts(): Flow<Map<String, Int>> = flowOf(mapOf("t1" to segments.size))

        override fun observe(id: String): Flow<TextRecord?> = flowOf(text.takeIf { it.id == id })

        override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> = flowOf(segments)

        override suspend fun notes(id: String): List<String> = emptyList()

        override suspend fun bibliography(id: String): List<String> = emptyList()
    }

    val sessions: SessionRepository = object : SessionRepository by unused<SessionRepository>() {
        override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = summaries

        override fun observeOfText(textId: String): Flow<List<SessionRecord>> = flowOf(emptyList())

        override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = flowOf(emptyList())

        override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = completed
    }
}

/** Un puerto que la lista no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> unused(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: la lista no lo usa") } as T
