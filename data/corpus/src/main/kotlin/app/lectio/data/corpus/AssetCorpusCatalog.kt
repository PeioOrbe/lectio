package app.lectio.data.corpus

import android.content.Context
import android.util.Log
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.core.model.corpus.CorpusText
import app.lectio.domain.CorpusCatalog
import app.lectio.domain.CorpusReader
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.curated.CorpusMapping
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/**
 * Los ficheros del corpus, leídos de `assets/corpus`.
 *
 * Se deserializan con el `Json` **estricto** de [CorpusSchema]: una clave desconocida es un error
 * y no un campo que se ignora en silencio. Si el fichero trae algo que esta versión no entiende,
 * es mejor no cargarlo que cargarlo a medias y medir con la mitad de lo que el autor escribió.
 */
@Singleton
class AssetCorpusCatalog(
    private val context: Context,
    private val io: CoroutineDispatcher,
) : CorpusCatalog {

    @Inject
    constructor(context: Context) : this(context, Dispatchers.IO)

    override suspend fun texts(): List<CorpusText> = withContext(io) {
        val names = runCatching { context.assets.list(DIRECTORY).orEmpty() }.getOrDefault(emptyArray())
        names.filter { it.endsWith(".json") }
            .sorted()
            .mapNotNull { name -> read(name) }
    }

    private fun read(name: String): CorpusText? = try {
        val body = context.assets.open("$DIRECTORY/$name").bufferedReader().use { it.readText() }
        CorpusSchema.json.decodeFromString(CorpusText.serializer(), body)
    } catch (e: IOException) {
        // Un fichero ilegible no impide cargar los demás: quedarse sin un texto del corpus se
        // arregla en la versión siguiente; quedarse sin app, no.
        Log.w(LOG_TAG, "no se pudo leer el corpus $name", e)
        null
    } catch (e: SerializationException) {
        Log.w(LOG_TAG, "el fichero de corpus $name no encaja en el esquema", e)
        null
    }

    private companion object {
        const val DIRECTORY = "corpus"
        const val LOG_TAG = "LectioCorpus"
    }
}

/**
 * El puente entre `:domain` y `:qgen:curated`. Existe porque `:domain` no puede nombrar a un
 * generador (docs/02 §6) y la regla de calidad A vive con el generador curado, que es quien la
 * aplica.
 */
@Singleton
class CuratedCorpusReader @Inject constructor() : CorpusReader {

    override fun rejectionOf(text: CorpusText): String? = CorpusMapping.rejectionOf(text)

    override fun setsOf(
        text: CorpusText,
        segmentHash: String,
    ): List<GeneratedQuestionSet> = CorpusMapping.setsOf(text, segmentHash)

    override fun demotionsOf(text: CorpusText): List<String> = CorpusMapping.demotionsOf(text)
}
