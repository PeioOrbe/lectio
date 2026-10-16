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
     * El texto ya estaba y el fichero traía algo que la base no tenía: conjuntos nuevos, o los
     * mismos con **otra calidad**. Se ha escrito eso y nada más (docs/06 §2.2). También llega aquí,
     * con `added` y `requalified` a 0, el texto cuya fila estaba y cuyo cuerpo no
     * ([contentRestored]): se escribió el fichero del cuerpo, así que no es un [Skipped].
     *
     * Son los dos casos previstos, y los dos llegan con el cuerpo intacto —no puede cambiar, los
     * offsets de cada ítem apuntan a él—, así que el texto se reconoce por el hash:
     *
     *  - una versión de la app trae la variante C (docs/06 §7) de un texto que se importó con la A
     *    y la B, y las preguntas nuevas tienen que entrar;
     *  - se cierra **A5** y los mismos ficheros vuelven revisados, con su `reviewedBy` y su
     *    `textSha256`: entonces cada conjunto sube de B a A solo, sin tocar código (docs/06 §2.4).
     */
    data class Updated(
        override val id: String,
        /** Cuántos conjuntos entraron ahora. Puede ser 0: una pasada que solo recalifica es válida. */
        val added: Int,
        /**
         * Cuántos conjuntos que ya estaban han cambiado de calidad, **en los dos sentidos**: sube
         * el que llega revisado y baja el que deja de estar firmado, porque lo guardado tiene que
         * decir lo que el fichero es hoy.
         *
         * No cuenta los que se intentó recalificar y no se pudo: un conjunto con respuestas no se
         * reescribe ([QuestionRepository.persist]) y conserva la calidad con la que se midió. Por
         * eso se cuenta sobre lo que `persist` devuelve y no sobre lo que se le pidió.
         */
        val requalified: Int,
        /** Cuántos de los escritos ahora —añadidos o recalificados— han quedado en calidad A. */
        val tierA: Int,
        /** Las del fichero entero, no solo las de los añadidos: es lo que hay que enseñar. */
        val demotions: List<String>,
        /**
         * Si en esta carga se repuso el cuerpo del texto: la fila estaba y `filesDir/texts/` no, que
         * es lo que deja restaurar desde la nube, porque los textos no van en el respaldo (docs/03
         * §5.1). Un texto del corpus no se puede reimportar a mano —viaja dentro del APK—, así que
         * sin esto se quedaría para siempre con la fila y sin cuerpo.
         */
        val contentRestored: Boolean = false,
    ) : CorpusLoad {
        /**
         * Cuántos conjuntos se escribieron de verdad. 0 sin [contentRestored] significa que todo lo
         * pendiente estaba ya respondido; con él, puede ser además que no hubiera nada pendiente.
         */
        val changed: Int get() = added + requalified
    }

    /**
     * Ya estaba cargado, con su cuerpo en su sitio, y el fichero no trae ningún conjunto que no esté
     * **con esa misma calidad**. Es el caso normal a partir del segundo arranque, y el único en el
     * que la carga no escribe nada.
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
 * Cuatro cosas con criterio:
 *
 *  1. **El cuerpo no se normaliza.** Ni un limpiador ni un `trim`. Los offsets de cada ítem
 *     (`sourceCharStart`) apuntan a ese texto exacto, y la huella que se firmó en la revisión
 *     también: tocar una coma invalida los dos a la vez (docs/06 §2.2).
 *  2. **Un solo segmento, el texto entero.** Los textos del corpus son de 300 a 600 palabras, una
 *     sesión, y sus preguntas son sobre el conjunto. Trocearlos repartiría las preguntas entre
 *     trozos y el hash del segmento dejaría de encontrarlas. Y es lo que hace que los offsets del
 *     fichero sean ya los del **cuerpo del trozo**, la convención de `sourceCharStart`: el segmento
 *     empieza en 0 y acaba en `content.length`, así que su cuerpo **es** el cuerpo del fichero.
 *  3. **Idempotente, pero no ciego.** El cuerpo se reconoce por el hash, como cualquier
 *     importación: arrancar la app cincuenta veces no crea cincuenta copias. Los **conjuntos de
 *     preguntas se vuelven a mirar en cada arranque**, porque un texto ya importado puede recibir
 *     conjuntos que el fichero no traía antes —la variante C de docs/06 §7— y puede recibir los
 *     mismos con **otra calidad**, que es como se cierra A5. Salirse por el hash del cuerpo
 *     dejaría las dos cosas fuera para siempre en un móvil que ya arrancó una vez. Lo respondido
 *     no se toca ni para subirle la calidad: los ítems que alguien contestó se quedan como
 *     estaban, que es lo que sostienen las respuestas guardadas (docs/06 §2.2).
 *  4. **Los metadatos del texto no se refrescan, y el cuerpo solo se repone si falta.** La recarga
 *     mira los conjuntos y, antes, si el fichero del cuerpo sigue ahí: tras restaurar desde la
 *     nube la fila vuelve y `filesDir/texts/` no (docs/03 §5.1, «los textos se excluyen porque se
 *     pueden recuperar»), y un texto del corpus no se puede reimportar a mano porque viaja dentro
 *     del APK. [TextRepository.restoreContent] lo escribe solo si la fila está y el fichero falta, y
 *     no toca la fila ni el segmento, cuyos offsets valen porque el hash coincide; un cuerpo que
 *     ya está no se reescribe nunca. `reservedFor`, `title`, `author`, `genre` y la atribución se
 *     escriben una vez, en [load], y una recarga no vuelve a mirarlos; hoy `TextRepository` no tiene
 *     actualización y esta clase no la inventa. La consecuencia con nombre es
 *     [TextRecord.reservedFor]: si un fichero cambia su reserva de línea base (docs/06 §2.2), un
 *     móvil que ya lo importó se queda con la de antes, y una sesión de entrenamiento podría gastar
 *     un texto que la línea base necesitaba virgen. Se asume a sabiendas y queda escrito aquí: la
 *     alternativa era inventarse un `update` de texto sin especificar, y la reserva solo cambia al
 *     reescribir el corpus.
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
        return if (existing == null) {
            load(corpus, hash)
        } else {
            // Antes que los conjuntos: un texto cuya fila volvió de la copia sin su cuerpo no se
            // podría leer, y esta es la única vía para recuperarlo (punto 4 del KDoc de la clase).
            val contentRestored = texts.restoreContent(existing.id, corpus.text)
            addOrRequalifySets(corpus, existing, hash, contentRestored)
        }
    }

    /**
     * El camino del texto que ya estaba: se vuelven a resolver los conjuntos del fichero y se
     * guardan **los que la base no tenga** y **los que tenga con otra calidad**, reconocidos unos y
     * otros por [stableIdOf].
     *
     * Eso es lo que permite repetirlo en cada arranque sin escribir nada cuando nada cambió: el
     * identificador de un conjunto sale de quién lo escribió, con qué versión, sobre qué contenido
     * y qué variante, así que el que ya está con su misma calidad se reconoce y no se vuelve a
     * guardar. Lo que **no** se detecta es un fichero que cambie ítems sin subir su `revision`: el
     * identificador es el mismo y la calidad también. Es lo que pide el esquema, donde `revision`
     * es lo que dice que el contenido cambió (docs/06 §2.2).
     *
     * **Por qué la calidad sí se reescribe.** Sin esto, el cierre de A5 que promete `CLAUDE.md`
     * —copiar los ficheros a `docs/corpus/aceptados` con su `reviewedBy` y su `textSha256` y que
     * cada conjunto suba a A solo, sin tocar código— no ocurriría nunca: el conjunto ya existe, se
     * saltaba, y los doce textos se quedaban en calidad B para siempre.
     *
     * **Por qué eso no pisa ninguna medida.** [QuestionRepository.persist] devuelve el conjunto
     * guardado sin tocarlo en cuanto tiene respuestas, así que uno **respondido** como B se queda
     * en B —sus respuestas se tomaron con esa vara— y solo sube el que nadie ha usado. Y no se
     * pierde nada por ello: la calidad A solo manda para `findUnused`, que además exige que el
     * conjunto esté sin usar, de modo que a uno respondido no lo elegiría de ninguna manera
     * (docs/06 §1).
     *
     * Una **revisión** del fichero (`revision` en docs/06 §2.2) cambia la versión y con ella el
     * identificador, así que entra como conjunto nuevo y el viejo se queda. Es lo que quiere el
     * esquema —las respuestas guardadas apuntan a los ítems que había— y para servirlos no hay
     * duda: `QuestionDao.setsForSegment` y `QuestionDao.findUnused` devuelven, dentro de cada
     * variante, **el más reciente primero**, que es la revisión que corrigió a la anterior.
     *
     * [contentRestored] dice si [invoke] acaba de reponer el cuerpo. Con él, una pasada sin nada
     * pendiente es un [CorpusLoad.Updated] vacío y no un [CorpusLoad.Skipped], que significa «no se
     * escribió nada».
     */
    private suspend fun addOrRequalifySets(
        corpus: CorpusText,
        existing: TextRecord,
        hash: String,
        contentRestored: Boolean,
    ): CorpusLoad {
        val storedTiers = questions.setsFor(hash).associate { it.set.id to it.set.qualityTier }
        // Lo que falta y lo que está con otra calidad, de una sola pasada: un conjunto que no está
        // tiene `null` por calidad guardada, y `null` nunca es la calidad que trae el fichero.
        val pending = reader.setsOf(corpus, hash).filter { storedTiers[stableIdOf(it)] != it.qualityTier }
        if (pending.isEmpty()) {
            return if (contentRestored) {
                CorpusLoad.Updated(
                    id = corpus.id,
                    added = 0,
                    requalified = 0,
                    tierA = 0,
                    demotions = reader.demotionsOf(corpus),
                    contentRestored = true,
                )
            } else {
                CorpusLoad.Skipped(corpus.id)
            }
        }

        // El segmento es el texto entero y lleva su mismo hash (ver [wholeTextSegment]). Si faltara
        // —una fila restaurada a medias—, el conjunto entra sin segmento: se sigue encontrando por
        // el hash, que es por donde lo busca `setsFor`.
        val segmentId = texts.segments(existing.id, SegmentKind.CHUNK).firstOrNull { it.contentHash == hash }?.id
        // Se cuenta lo que `persist` devuelve y no lo que se le pidió: de un conjunto ya respondido
        // devuelve el guardado, su calidad sigue siendo la de antes, y entonces no hubo cambio.
        val changed = pending.map { questions.persist(it, segmentId) }
            .filter { it.set.qualityTier != storedTiers[it.set.id] }
        return CorpusLoad.Updated(
            id = corpus.id,
            added = changed.count { it.set.id !in storedTiers },
            requalified = changed.count { it.set.id in storedTiers },
            tierA = changed.count { it.set.qualityTier == QualityTier.A },
            demotions = reader.demotionsOf(corpus),
            contentRestored = contentRestored,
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
