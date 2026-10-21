package app.lectio.domain

import app.lectio.core.model.UserPreferences
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** La carpeta vigilada (G648, G650): qué se ofrece, qué es nuevo y qué pasa al elegir o dejar una carpeta. */
class WatchedFolderTest : StringSpec({
    "sin carpeta no hay nada que revisar, y la fuente no se consulta" {
        val source = FakeFolderSource()
        WatchedFolder(CountingSettings(), source, ::epubOnly).scan() shouldBe WatchedScan.NoFolder
        source.listed.shouldBeEmpty()
    }

    "con la carpeta guardada y sin poder leerla, la revisión dice que se perdió" {
        val settings = CountingSettings(UserPreferences(watchedFolderUri = FOLDER))
        WatchedFolder(settings, FakeFolderSource(listing = null), ::epubOnly).scan() shouldBe WatchedScan.Lost
    }

    "solo se ofrece lo que la regla de la importación lee, con el nombre y el tipo de cada fichero" {
        val asked = mutableListOf<DocumentRef>()
        val source = FakeFolderSource(
            listing = FolderListing("Libros", listOf(file("a", "Trafalgar.epub"), file("b", "foto.jpg")), true),
        )
        val scan = WatchedFolder(CountingSettings(UserPreferences(watchedFolderUri = FOLDER)), source) {
            asked += it
            epubOnly(it)
        }.scan()

        scan shouldBe WatchedScan.Found("Libros", listOf(WatchedDocument("a", uriOf("a"), "Trafalgar.epub")), true)
        asked.map { it.displayName } shouldContainExactly listOf("Trafalgar.epub", "foto.jpg")
        asked[0] shouldBe DocumentRef(uriOf("a"), "Trafalgar.epub", "application/epub+zip")
    }

    "los nuevos dejan fuera lo visto y conservan el orden del recorrido" {
        val found = WatchedScan.Found(
            "Libros",
            listOf("c", "a", "b").map { WatchedDocument(it, uriOf(it), "$it.epub") },
            truncated = false,
        )
        found.fresh(setOf("a")).map { it.documentId } shouldContainExactly listOf("c", "b")
    }

    "volver a elegir la misma carpeta conserva lo visto y no suelta su permiso" {
        val settings = CountingSettings(UserPreferences(watchedFolderUri = FOLDER, watchedFolderSeen = setOf("a")))
        val source = FakeFolderSource()
        WatchedFolder(settings, source, ::epubOnly).choose(FOLDER) shouldBe true
        settings.current.watchedFolderSeen shouldBe setOf("a")
        source.released.shouldBeEmpty()
    }

    "elegir otra carpeta vacía lo visto y suelta el permiso de la anterior" {
        val settings = CountingSettings(UserPreferences(watchedFolderUri = FOLDER, watchedFolderSeen = setOf("a")))
        val source = FakeFolderSource()
        WatchedFolder(settings, source, ::epubOnly).choose(OTHER) shouldBe true
        settings.current.watchedFolderUri shouldBe OTHER
        settings.current.watchedFolderSeen.shouldBeEmpty()
        source.adopted shouldContainExactly listOf(OTHER)
        source.released shouldContainExactly listOf(FOLDER)
    }

    "si el sistema no da el permiso, no se guarda nada ni se suelta la anterior" {
        val settings = CountingSettings(UserPreferences(watchedFolderUri = FOLDER, watchedFolderSeen = setOf("a")))
        val source = FakeFolderSource(grants = false)
        WatchedFolder(settings, source, ::epubOnly).choose(OTHER) shouldBe false
        settings.writes shouldBe 0
        settings.current.watchedFolderUri shouldBe FOLDER
        source.released.shouldBeEmpty()
    }

    "dar por vistos varios es una sola escritura que se suma a lo visto" {
        val settings = CountingSettings(UserPreferences(watchedFolderUri = FOLDER, watchedFolderSeen = setOf("a")))
        val folder = WatchedFolder(settings, FakeFolderSource(), ::epubOnly)
        folder.markSeen(listOf("b", "c", "d"))
        settings.writes shouldBe 1
        folder.seen.first() shouldBe setOf("a", "b", "c", "d")
    }

    "dejar de vigilar vacía la carpeta y lo visto y suelta el permiso" {
        val settings = CountingSettings(UserPreferences(watchedFolderUri = FOLDER, watchedFolderSeen = setOf("a")))
        val source = FakeFolderSource()
        WatchedFolder(settings, source, ::epubOnly).forget()
        settings.current.watchedFolderUri shouldBe ""
        settings.current.watchedFolderSeen.shouldBeEmpty()
        source.released shouldContainExactly listOf(FOLDER)
        WatchedFolder(settings, source, ::epubOnly).scan() shouldBe WatchedScan.NoFolder
    }
})

private const val FOLDER = "content://com.android.externalstorage.documents/tree/primary%3ALibros"
private const val OTHER = "content://com.android.externalstorage.documents/tree/primary%3AOtros"

private fun uriOf(id: String) = "$FOLDER/document/$id"

private fun file(
    id: String,
    name: String,
) = FolderFile(
    documentId = id,
    uri = uriOf(id),
    name = name,
    mimeType = if (name.endsWith(".epub")) "application/epub+zip" else "image/jpeg",
)

/** La regla de la importación, para el test: el dominio no ve los extractores de verdad. */
private fun epubOnly(ref: DocumentRef): Boolean = ref.displayName?.endsWith(".epub") == true

/** Los ajustes con su número de escrituras, para «una sola escritura» (G651). */
private class CountingSettings(initial: UserPreferences = UserPreferences()) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = state
    val current: UserPreferences get() = state.value
    var writes = 0
        private set

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        writes++
        state.value = transform(state.value)
    }
}

/** La fuente del SAF: [listing] es lo que da cada recorrido (null = no se puede leer). */
private class FakeFolderSource(
    private val listing: FolderListing? = FolderListing("Libros", emptyList(), truncated = false),
    private val grants: Boolean = true,
) : WatchedFolderSource {
    val adopted = mutableListOf<String>()
    val released = mutableListOf<String>()
    val listed = mutableListOf<String>()

    override suspend fun adopt(treeUri: String): Boolean {
        if (grants) adopted += treeUri
        return grants
    }

    override suspend fun release(treeUri: String) {
        released += treeUri
    }

    override suspend fun list(treeUri: String): FolderListing? {
        listed += treeUri
        return listing
    }
}
