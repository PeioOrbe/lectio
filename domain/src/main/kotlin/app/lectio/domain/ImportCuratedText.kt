package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.QualityTier
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.corpus.CorpusText
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.qgen.api.GeneratedQuestionSet
import java.time.Clock

/** De dónde salen los ficheros del corpus. Lo implementa `:data:corpus` sobre `assets`. */
fun interface CorpusCatalog {
    /** Todos los textos del corpus empaquetado, ya deserializados. */
    suspend fun texts(): List<CorpusText>
}

/**
 * Lo que hay que saber de un fichero del corpus y que `:domain` no puede decidir por sí mismo: si
 * se carga, qué conjuntos trae y con qué calidad. Lo sabe `:qgen:curated`, que es un generador y
 * por tanto no se puede nombrar desde aquí (docs/02 §6); el puente lo monta `:data:corpus`.
 */
interface CorpusReader {
    /** Por qué **no** se carga el fichero entero, o `null` si se carga. */
    fun rejectionOf(text: CorpusText): String?

    /** Los conjuntos, cada uno con la calidad que le corresponda (docs/06 §2.4). */
    fun setsOf(
        text: CorpusText,
        segmentHash: String,
    ): List<GeneratedQuestionSet>

    /** Por qué un conjunto firmado no llegó a A. Vacío si ninguno se quedó corto. */
    fun demotionsOf(text: CorpusText): List<String>
}

/** Cómo fue la carga de un texto. Se registra, no se lanza: un fichero malo no tumba la app. */
sealed interface CorpusLoad {
    val id: String

    /** El texto no estaba: entra entero, con su segmento y con todos sus conjuntos. */
    data class Loaded(
        override val id: String,
        val sets: Int,
        val tierA: Int,
        /** Por qué un conjunto firmado se quedó en B. Vacío si ninguno lo estaba. */
        val demotions: List<String>,
    ) : CorpusLoad

    /**
     * El texto ya estaba y el fichero traía conjuntos que la base no tenía: se han añadido, sin
     * tocar los que ya estaban (docs/06 §2.2).
     *
     * Es lo que pasa cuando una versión de la app trae la variante C (docs/06 §7) de un texto que
     * se importó con la A y la B: el cuerpo no cambia —no puede, los offsets apuntan a él— y por
     * eso el texto se reconoce, pero las preguntas nuevas sí tienen que entrar.
     */
    data class Updated(
        override val id: String,
        /**
         * Cuántos conjuntos entraron ahora. Puede ser 0 si lo único que cambió fue la calidad de
         * los que ya estaban ([upgraded]); sin ninguna de las dos cosas el resultado es [Skipped].
         */
        val added: Int,
        /** Cuántos de los añadidos son de calidad A (docs/06 §2.4). */
        val tierA: Int,
        /**
         * Cuántos conjuntos que ya estaban han cambiado de calidad. Es el camino por el que se
         * cierra **A5**: copiar los ficheros a `docs/corpus/aceptados` con su `reviewedBy` y su
         * `textSha256` los sube de B a A en el siguiente arranque, sin tocar código, que es lo que
         * `CLAUDE.md` promete. Sin esto no subiría ninguno: el conjunto ya existe y se saltaría.
         */
        val upgraded: Int = 0,
        /** Las del fichero entero, no solo las de los añadidos: es lo que hay que enseñar. */
        val demotions: List<String>,
    ) : CorpusLoad

    /**
     * Ya estaba cargado y el fichero no trae ningún conjunto que no esté. Es el caso normal a
     * partir del segundo arranque, y el único en el que la carga no escribe nada.
     */
    data class Skipped(override val id: String) : CorpusLoad

    data class Rejected(
        override val id: String,
        val reason: String,
    ) : CorpusLoad
}

/**
 * Mete el corpus curado en la biblioteca (docs/06 §2, docs/02 §3 `data/corpus`).
 *
 * Tres cosas con criterio:
 *
 *  1. **El cuerpo no se normaliza.** Ni un limpiador ni un `trim`. Los offsets de cada ítem
 *     (`sourceCharStart`) apuntan a ese texto exacto, y la huella que se firmó en la revisión
 *     también: tocar una coma invalida los dos a la vez (docs/06 §2.2).
 *  2. **Un solo segmento, el texto entero.** Los textos del corpus son de 300 a 600 palabras, una
 *     sesión, y sus preguntas son sobre el conjunto. Trocearlos repartiría las preguntas entre
 *     trozos y el hash del segmento dejaría de encontrarlas.
 *  3. **Idempotente, pero no ciego.** El cuerpo se reconoce por el hash, como cualquier
 *     importación: arrancar la app cincuenta veces no crea cincuenta copias. Los **conjuntos de
 *     preguntas se vuelven a mirar en cada arranque**, porque un texto ya importado puede recibir
 *     conjuntos que el fichero no traía antes —la variante C de docs/06 §7— y salirse por el hash
 *     del cuerpo los dejaría fuera para siempre en un móvil que ya arrancó una vez. Se añade lo
 *     que falta, reconocido por [stableIdOf], y no se toca nada de lo que ya está: los ítems que
 *     alguien respondió se quedan como estaban, que es lo que sostienen las respuestas guardadas
 *     (docs/06 §2.2).
 */
class ImportCuratedText(
    private val texts: TextRepository,
    private val questions: QuestionRepository,
    private val reader: CorpusReader,
    private val profile: LanguageProfile,
    private val clock: Clock,
    private val ids: IdSource,
) {
    suspend operator fun invoke(corpus: CorpusText): CorpusLoad {
        val rejection = reader.rejectionOf(corpus)
        if (rejection != null) return CorpusLoad.Rejected(corpus.id, rejection)

        val hash = ContentHash.sha256(corpus.text)
        val existing = texts.findByHash(hash)
        return if (existing == null) load(corpus, hash) else addMissingSets(corpus, existing, hash)
    }

    /**
     * El camino del texto que ya estaba: se vuelven a resolver los conjuntos del fichero y se
     * guardan **los que la base no tenga** y **los que hayan cambiado de calidad**, reconocidos
     * unos y otros por [stableIdOf].
     *
     * Eso es lo que permite repetirlo en cada arranque sin escribir nada cuando nada cambió: el
     * identificador de un conjunto sale de quién lo escribió, con qué versión, sobre qué contenido
     * y qué variante, así que el que ya está y sigue igual se reconoce y no se vuelve a guardar.
     *
     * **Por qué la calidad sí se reescribe y eso no pisa ninguna medida.** Es el camino por el que
     * se cierra A5 (ver [CorpusLoad.Updated.upgraded]), y es seguro porque
     * `QuestionRepository.persist` devuelve el conjunto guardado sin tocarlo en cuanto tiene
     * respuestas. Así que un conjunto **respondido** como calidad B se queda en B —sus respuestas
     * se tomaron con esa vara y no se reescribe la historia—, y uno **sin responder** sube. Para lo
     * único que la calidad A manda es para `findUnused`, que además exige que el conjunto esté sin
     * usar, así que un conjunto respondido no lo elegiría de todas formas.
     *
     * Una **revisión** del fichero (`revision` en docs/06 §2.2) cambia la versión y con ella el
     * identificador, así que entra como conjunto nuevo y el viejo se queda. Es lo que quiere el
     * esquema —las respuestas guardadas apuntan a los ítems que había— y para entrenar no hay duda:
     * `QuestionDao.setsForSegment` devuelve el más reciente primero dentro de cada calidad.
     *
     * **Para una medida comparable sí la hay, y no está resuelta todavía.** `QuestionDao.findUnused`
     * ordena por `variant, createdAt` **ascendente**, así que entre las dos revisiones sin responder
     * de una misma variante sirve la **vieja**, que es justo la que la revisión venía a corregir.
     * Mientras esa consulta no ordene al revés, un fichero revisado no se puede dar por seguro para
     * una línea base (docs/06 §1). Hoy no se nota —todo lo empaquetado es calidad B y `findUnused`
     * solo admite A—, y por eso queda escrito aquí en vez de arreglado a ciegas.
     */
    private suspend fun addMissingSets(
        corpus: CorpusText,
        existing: TextRecord,
        hash: String,
    ): CorpusLoad {
        val storedTiers = questions.setsFor(hash).associate { it.set.id to it.set.qualityTier }
        val fromFile = reader.setsOf(corpus, hash)
        val missing = fromFile.filterNot { stableIdOf(it) in storedTiers }
        // Los que ya están pero con otra calidad. Es el cierre de A5: ver [CorpusLoad.Updated.upgraded].
        val upgraded = fromFile.filter { set ->
            val stored = storedTiers[stableIdOf(set)]
            stored != null && stored != set.qualityTier
        }
        if (missing.isEmpty() && upgraded.isEmpty()) return CorpusLoad.Skipped(corpus.id)

        // El segmento es el texto entero y lleva su mismo hash (ver [wholeTextSegment]). Si faltara
        // —una fila restaurada a medias—, el conjunto entra sin segmento: se sigue encontrando por
        // el hash, que es por donde lo busca `setsFor`.
        val segmentId = texts.segments(existing.id, SegmentKind.CHUNK).firstOrNull { it.contentHash == hash }?.id
        (missing + upgraded).forEach { questions.persist(it, segmentId) }
        return CorpusLoad.Updated(
            id = corpus.id,
            added = missing.size,
            tierA = missing.count { it.qualityTier == QualityTier.A },
            upgraded = upgraded.size,
            demotions = reader.demotionsOf(corpus),
        )
    }

    private suspend fun load(
        corpus: CorpusText,
        hash: String,
    ): CorpusLoad.Loaded {
        val content = corpus.text
        val textId = ids.newId()
        val record = recordFor(corpus, textId, content, hash)
        val segment = wholeTextSegment(textId, record, content, hash)
        texts.save(record, content, listOf(segment))

        val sets = reader.setsOf(corpus, hash)
        sets.forEach { questions.persist(it, segment.id) }
        return CorpusLoad.Loaded(
            id = corpus.id,
            sets = sets.size,
            tierA = sets.count { it.qualityTier == QualityTier.A },
            demotions = reader.demotionsOf(corpus),
        )
    }

    private fun recordFor(
        corpus: CorpusText,
        textId: String,
        content: String,
        hash: String,
    ): TextRecord {
        val tokens = Tokenizer(profile).tokenize(content)
        val m = TextMetrics.of(content, tokens, profile.lexicon)
        return TextRecord(
            id = textId,
            title = corpus.title,
            author = corpus.author,
            source = TextSource.CURATED,
            originalUri = corpus.sourceUrl,
            contentPath = "texts/$textId.txt",
            contentHash = hash,
            language = corpus.language,
            genre = corpus.genre,
            // El género no se adivina ni lo elige el usuario: viene escrito con el texto, y de que
            // sea el correcto dependen el adaptativo (docs/04 §6) y el emparejamiento de docs/08.
            genreAssignedBy = AssignedBy.CURATED,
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
            extractionQuality = 1.0, // no se extrajo de ningún formato: viene escrito
            importedAt = clock.instant(),
            lastOpenedAt = null,
            isCurated = true,
            // La reserva del fichero (docs/06 §2.2). Sin ella, una sesión de entrenamiento se
            // llevaría por delante uno de los cuatro textos que la línea base necesita vírgenes.
            reservedFor = corpus.reservedFor?.name ?: ImportProvenance.NO_RESERVATION,
            // Procedencia: un texto del corpus no pasó por la cadena de la ingesta, así que no
            // tiene páginas, ni limpiadores apagados, ni uniones, ni calidad de extracción.
            cleanersDisabled = "",
            hyphenJoinsApplied = 0,
            hyphenJoinsConfirmed = 0,
            hyphenJoinsRejected = 0,
            manuallyEdited = false,
            pipelineVersion = ImportProvenance.NONE,
            sourcePages = null,
            sourcePageCount = null,
            qualityFormulaId = ImportProvenance.NONE,
            difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
            genreSuggested = null,
        )
    }

    private fun wholeTextSegment(
        textId: String,
        record: TextRecord,
        content: String,
        hash: String,
    ) = TextSegmentRecord(
        id = ids.newId(),
        textId = textId,
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        // Índices de `String`, que es la unidad de los offsets del corpus y lo que consume
        // `substring`. No es `record.charCount`, que cuenta letras y cifras para el CPM.
        charEnd = content.length,
        // El mismo hash que el del texto, porque el segmento **es** el texto. Es lo que hace que
        // `setsFor(segmentHash)` encuentre las preguntas de este fichero.
        contentHash = hash,
        wordCount = record.wordCount,
        syllableCount = record.syllableCount,
        difficultyScore = record.difficultyScore,
        genreOverride = null,
        hasQuestionSet = true,
        charCount = record.charCount,
    )
}
