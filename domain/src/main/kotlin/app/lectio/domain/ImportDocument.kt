package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.PageAligner
import app.lectio.engine.ingest.PageMap
import app.lectio.engine.ingest.PageRanges
import app.lectio.engine.ingest.ScanConfig
import app.lectio.engine.ingest.ScanVerdict
import app.lectio.engine.ingest.ScannedDetector
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer
import java.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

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

/**
 * Las uniones de palabras cortadas que se guardan con el texto (docs/05 §3.4, docs/10 §62b):
 * [applied] las que quedaron aplicadas en el cuerpo y [confirmed] y [rejected] las que el usuario
 * decidió a mano.
 *
 * [applied] y [confirmed] son números muy distintos y hacen falta los dos. Una unión con confianza
 * ≥ 0,7 se aplica sola y no genera decisión: en un libro de 300 páginas la regla 1 puede unir
 * cientos de palabras, y la hoja de revisión enseña solo las dudosas, que son unas pocas. Con
 * [confirmed] solo, la fila diría que la cadena unió tres palabras en todo el libro, y el original
 * ya no está para comprobarlo (docs/10 §28a). El número de verdad lo cuenta el propio limpiador,
 * en `CleanResult.affected`.
 *
 * De las decisiones solo cuentan las que caen sobre un corte que el limpiador resolvió en esta
 * pasada: la revisión las guarda por `ChangedSpan.key`, y apagar o encender otro limpiador cambia el
 * documento que le llega y puede dejar una decisión sin cambio al que corresponder. Esa no se aplicó
 * a nada y no se cuenta.
 */
private class HyphenJoins(
    val applied: Int,
    val confirmed: Int,
    val rejected: Int,
) {
    companion object {
        fun of(snapshot: ReviewSnapshot): HyphenJoins {
            val step = snapshot.pipeline.step(CleanerIds.HYPHENATION)?.result
            val resolved = step?.changed.orEmpty().mapTo(HashSet()) { it.key }
            val decided = snapshot.choices.hyphenDecisions.filterKeys { it in resolved }
            return HyphenJoins(
                // sin resultado el limpiador estaba apagado (`cleanersDisabled` lo dice): cero uniones,
                // que es lo que se sabe, y no el centinela de «no se contaron» de las filas de la v2
                applied = step?.affected ?: 0,
                confirmed = decided.count { it.value },
                rejected = decided.count { !it.value },
            )
        }
    }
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
 * Importar un fichero (docs/05 §1): elegir extractor, abrir, detectar si está escaneado, extraer,
 * revisar y guardar.
 *
 * - [open]: con el extractor que dice `canRead`; sin ninguno, `OpenResult.Unreadable`.
 * - [looksScanned]: el veredicto sobre el documento entero **antes** de extraerlo, para la pantalla
 *   de importar: se llama justo después de [open] y antes del selector de rangos (docs/05 §5).
 * - [extract]: extrae las páginas pedidas y devuelve una [DocumentReview] con el tamaño de trozo de
 *   los ajustes (`UserPreferences.coherent()`, `chunkMinWords` y `chunkMaxWords`) y el perfil de
 *   lengua de la app. Si el documento parece escaneado, [ExtractOutcome.LooksScanned] y nada más (con
 *   un rango elegido, solo si además el rango no tiene texto de cuerpo: ver abajo).
 * - [save]: guarda el texto de la instantánea revisada. Mismo `contentHash` que uno existente: no se
 *   duplica; si estaba quitado de la biblioteca se devuelve a ella (`restore`), y se devuelve el que
 *   había con `alreadyExisted`. Si no, un [app.lectio.core.model.TextRecord] con la fuente del
 *   formato (PDF, EPUB, TXT, MARKDOWN), `originalUri` = la URI (solo referencia, docs/10 §28a),
 *   `extractionQuality` = la puntuación de la instantánea, `ocrUsed` = false, las métricas del
 *   cuerpo, el léxico en uso, la serie que declare el original (G592) y la procedencia de la revisión
 *   (los limpiadores apagados, las uniones aplicadas y las que el usuario decidió, el editor, las
 *   páginas elegidas y los identificadores de fórmula) y, en un PDF, su mapa de páginas ([pageMapOf]);
 *   con sus segmentos ([SegmentPlan.toRecords]), sus notas y su bibliografía, todo o nada. Devuelve
 *   también el primer trozo, que es por donde se empieza a leer.
 * - Y, ya con la fila, lo que la acompaña fuera de la base ([TextAssetRepository]): los **estilos** de la
 *   instantánea (G591), y la **portada** si el extractor trajo una (G593). Los estilos se escriben
 *   siempre, también los de un PDF o un TXT, que son solo sus títulos o ninguno (un PDF no da cursivas ni
 *   negritas: `DocumentComposer`): unos estilos vacíos dicen «se buscaron y no había», que no es lo mismo
 *   que no tener fichero. La portada que no se deja reducir a miniatura no se guarda y la importación sigue:
 *   el libro se queda sin portada, como uno que no la traía. Reimportar el mismo contenido repone las dos
 *   cosas si faltan ([TextImports.reimported]).
 * - Desde que se decide guardar, la fila y lo que la acompaña se escriben **enteros**, aunque cancelen a
 *   quien guarda (el «Atrás» de la revisión mientras dice «Guardando…»): si no, el libro quedaba en la
 *   biblioteca sin estilos ni portada y nadie lo decía (revisión de la capa B, B24). Y los estilos y la
 *   portada son lo que acompaña al texto, no el texto: si fallan al escribirse —el disco—, el texto ya está
 *   guardado y el resultado lo dice con [ImportOutcome.assetsFailed], en lugar de fallar como si no se
 *   hubiera guardado nada (B26).
 *
 * Tres precisiones sobre cuándo y con qué se juzga que un documento está escaneado:
 *
 * - El PDF escaneado se juzga siempre por las páginas de muestra del documento **entero**
 *   (`ScannedDetector.pagesToSample(info.pageCount)`), no por las del rango elegido: un «1-3» de un
 *   libro normal (cubierta, portadilla, página en blanco) parecería escaneado.
 * - Y se juzga **antes** de la pasada grande: en cuanto el original tiene más páginas que muestras,
 *   [extract] extrae solo esas tres, y un escaneado de 300 páginas se descarta en lo que tarda
 *   extraer tres (el KDoc de `ScannedDetector` pide justo este orden). Cuando el rango incluye esas
 *   páginas se extraen dos veces, un 1 % de un libro de 300; juzgar al final costaba las 300.
 *   Ese corte temprano vale solo para el documento entero (`pages` null).
 * - Con un rango elegido, el veredicto de las muestras no basta para rechazarlo: el rango se extrae y
 *   se da por escaneado solo si además ninguna de sus líneas de cuerpo tiene una letra. Es el PDF
 *   mixto —texto digital en las páginas 1-8 y un anexo escaneado en 9-48—, cuyas muestras caen en el
 *   anexo: sin esto no se podía importar de ninguna forma, ni eligiendo las páginas con texto. El
 *   falso positivo de «1-3» que el primer punto evita no vuelve, porque en un libro digital las
 *   muestras no salen escaneadas. Un escaneado entero con un rango cuesta extraer ese rango antes de
 *   decirlo; se acepta.
 * - Con tantas páginas como muestras o menos (un TXT, un folleto), extraer el original ya es extraer
 *   las muestras: se juzga con lo extraído, y solo si el rango elegido las dejó fuera se piden
 *   aparte.
 *
 * Y una de [ExtractOutcome.Empty]: el documento está vacío si ninguna línea de cuerpo tiene una
 * letra. Se mira antes de limpiar, porque la cadena solo aparta, no inventa texto; un documento cuyo
 * cuerpo entero acabe siendo título, nota o bibliografía sí llega a la revisión, y es ella la que
 * dice que no hay nada que guardar ([ReviewSnapshot.canSave]).
 */
// LongParameterList: los extractores, los dos repositorios del texto, los ajustes, la lengua, el reloj y los ids.
// TooManyFunctions: un caso de uso por paso de docs/05 §1: abrir, juzgar, extraer, revisar y guardar.
@Suppress("LongParameterList", "TooManyFunctions")
class ImportDocument(
    private val extractors: Set<DocumentExtractor>,
    private val texts: TextRepository,
    /** Los estilos y la portada (fase 11), que viven junto al cuerpo y no en la base. */
    private val assets: TextAssetRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val clock: Clock,
    private val ids: IdSource,
) {
    /**
     * Cuándo un PDF parece escaneado y cuántas páginas se miran (docs/05 §2.1). No es un ajuste del
     * usuario ni cambia por documento: la decisión está en el motor, aquí solo se usa.
     */
    private val scanConfig = ScanConfig()

    fun canRead(ref: DocumentRef): Boolean = extractors.any { it.canRead(ref) }

    suspend fun open(
        ref: DocumentRef,
        password: String? = null,
    ): OpenResult = extractorFor(ref)?.open(ref, password) ?: OpenResult.Unreadable(
        "ningún extractor lee ${ref.displayName ?: ref.uri} (${ref.mimeType ?: "tipo desconocido"})",
    )

    /**
     * Si el documento parece escaneado (docs/05 §2.1), sin extraerlo entero: abre, extrae solo las
     * páginas de muestra del original y las juzga. Es lo que la pantalla de importar pregunta justo
     * después de [open], antes de dejar elegir páginas (docs/05 §5): el usuario no espera la
     * extracción de un libro para que después se le diga que no tiene capa de texto.
     *
     * null cuando no se afirma nada: sin extractor, si no se pudo abrir o extraer las muestras, o si
     * el documento no tiene geometría (TXT, Markdown), donde no hay capa de texto que pueda faltar.
     */
    suspend fun looksScanned(
        ref: DocumentRef,
        password: String? = null,
    ): ScanVerdict? {
        val extractor = extractorFor(ref) ?: return null
        val info = (extractor.open(ref, password) as? OpenResult.Opened)?.info
        return info?.let { sampleVerdict(Request(extractor, ref, password, pages = null), it) }
    }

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
            is OpenResult.Opened -> {
                // con más páginas que muestras se juzga con esas tres antes de la pasada grande: un
                // escaneado de 300 páginas no se extrae entero para decir que no tiene capa de texto
                val info = opened.info
                val sampled = if (info.pageCount > scanConfig.samplePages) sampleVerdict(request, info) else null
                // con un rango elegido no se corta aquí: se juzga también su contenido (judge)
                if (sampled != null && sampled.scanned && pages == null) {
                    ExtractOutcome.LooksScanned(sampled)
                } else {
                    extractOpened(request, info, sampled, onProgress)
                }
            }
            OpenResult.PasswordRequired -> ExtractOutcome.PasswordRequired
            OpenResult.WrongPassword -> ExtractOutcome.WrongPassword
            is OpenResult.Unreadable -> ExtractOutcome.Unreadable(opened.reason)
        }
    }

    /**
     * Guarda el texto de [snapshot], la instantánea de [review] que el usuario aceptó. Un texto sin
     * palabras no se guarda: la pantalla lo sabe por [ReviewSnapshot.canSave] y no deja aceptarlo, y
     * aquí es una precondición, con `IllegalArgumentException`.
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
        val coverImage = review.cover?.bytes
        texts.findByHash(hash)?.let {
            return TextImports.reimported(
                texts,
                it,
                body,
                composed.footnotes,
                composed.bibliography,
                assets = assets,
                styles = composed.styles,
                coverImage = coverImage,
            )
        }
        val id = ids.newId()
        val record = newRecord(id, hash, review, snapshot, details)
        val segments = snapshot.plan.toRecords(id, ids)
        currentCoroutineContext().ensureActive()
        // desde aquí no se corta a medias: la fila y lo que la acompaña, enteros (B24)
        val assetsSaved = withContext(NonCancellable) {
            texts.save(record, body, segments, composed.footnotes, composed.bibliography)
            // después de la fila, que es lo que el repositorio exige: sin ella nadie borraría los ficheros
            val stylesSaved = TextImports.bestEffort { assets.saveStyles(id, composed.styles) }
            // false sin lanzar si la imagen no se deja reducir: el libro se queda sin portada, y no es un fallo
            val coverSaved = coverImage == null || TextImports.bestEffort { assets.saveCoverImage(hash, coverImage) }
            stylesSaved && coverSaved
        }
        return ImportOutcome(
            record,
            alreadyExisted = false,
            firstChunk = TextImports.firstChunk(segments),
            assetsFailed = !assetsSaved,
        )
    }

    /**
     * La fila del texto, con su procedencia (docs/03 §2.1): lo que el usuario decidió en la revisión
     * (limpiadores apagados, uniones confirmadas y rechazadas, editor), qué parte del original se
     * importó y con qué fórmulas se midieron la calidad y la dificultad. Nada de eso se puede
     * reconstruir luego: el fichero original no se copia (docs/10 §28a).
     */
    private fun newRecord(
        id: String,
        hash: String,
        review: DocumentReview,
        snapshot: ReviewSnapshot,
        details: ImportDetails,
    ): TextRecord {
        val body = snapshot.composed.body
        val m = snapshot.metrics
        val joins = HyphenJoins.of(snapshot)
        return TextRecord(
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
            cleanersDisabled = snapshot.choices.disabledCleaners.sorted().joinToString(","),
            hyphenJoinsApplied = joins.applied,
            hyphenJoinsConfirmed = joins.confirmed,
            hyphenJoinsRejected = joins.rejected,
            manuallyEdited = snapshot.choices.editedText != null,
            pipelineVersion = ImportProvenance.PIPELINE_VERSION,
            // null = el documento entero, o un formato sin páginas (docs/05 §5)
            sourcePages = review.pages?.let { PageRanges.format(it) },
            sourcePageCount = review.info?.pageCount,
            pageMap = pageMapOf(review, snapshot),
            qualityFormulaId = ImportProvenance.QUALITY_FORMULA,
            difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
            genreSuggested = snapshot.suggestedGenre,
            series = seriesOf(review.info),
            seriesIndex = seriesIndexOf(review.info),
        )
    }

    /**
     * La serie que declara el original (G592), sin espacios en los extremos; null si no declara ninguna o
     * la deja en blanco, que es «sin serie conocida».
     */
    private fun seriesOf(info: DocumentInfo?): String? = info?.series?.trim()?.ifEmpty { null }

    /**
     * El número dentro de la serie, solo si es finito y hay serie: un número sin serie no dice de qué es,
     * y el infinito o NaN que da leer mal un `series_index` no es un número que guardar (`TextRecord`).
     */
    private fun seriesIndexOf(info: DocumentInfo?): Double? =
        info?.seriesIndex?.takeIf { it.isFinite() && seriesOf(info) != null }

    /**
     * El mapa de páginas del texto (fase 9, `TextRecord.pageMap`): dónde empieza cada página del
     * original, por índice de palabra global del cuerpo que se guarda. Solo de un PDF con geometría, y
     * solo ahora: el original no se guarda (docs/10 §28a), y lo único que queda de él es el documento
     * limpio de la revisión, cuyas páginas conservan su índice ([PageAligner]). null en todo lo demás
     * —TXT, Markdown, texto que llega como texto—, que no tiene páginas.
     *
     * Las palabras son las del tokenizador de la app sobre el cuerpo entero (`Token.isWord`), las
     * mismas que cuentan los trozos del plan, así que el lector sitúa una palabra con su trozo y los que
     * lo preceden, sin cargar el cuerpo. Se alinea contra el cuerpo final, editado o no: una página
     * cuyo comienzo se borró en el editor no entra y sus palabras quedan en la anterior (±1 página, y
     * solo ahí). Un texto que ya existía y se vuelve a importar ([TextImports.reimported]) no se toca:
     * reimportar no rellena el mapa de un PDF anterior a la v11.
     */
    private fun pageMapOf(
        review: DocumentReview,
        snapshot: ReviewSnapshot,
    ): String? {
        if (review.info?.source != TextSource.PDF || !review.extracted.meta.hasGeometry) return null
        val body = snapshot.composed.body
        val wordStarts = Tokenizer(profile).tokenize(body).filter { it.isWord }.map { it.start }.toIntArray()
        return PageMap.of(PageAligner.align(snapshot.pipeline.cleaned, body), wordStarts).encode()
    }

    private fun extractorFor(ref: DocumentRef): DocumentExtractor? = extractors.firstOrNull { it.canRead(ref) }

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
        sampled: ScanVerdict?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractOutcome =
        when (val r = request.extractor.extract(request.ref, request.password, request.pages, onProgress)) {
            is ExtractResult.Extracted -> judge(request, info, r, sampled)
            ExtractResult.PasswordRequired -> ExtractOutcome.PasswordRequired
            ExtractResult.WrongPassword -> ExtractOutcome.WrongPassword
            is ExtractResult.Unreadable -> ExtractOutcome.Unreadable(r.reason)
        }

    /**
     * Escaneado, vacío o listo para revisar. Del documento entero decide el veredicto de las muestras;
     * de un rango elegido, el veredicto y además que el rango no tenga ninguna línea de cuerpo con
     * letras (el PDF mixto del KDoc de la clase). La revisión se lleva la portada que traiga
     * [extracted], para guardarla con el texto.
     */
    private suspend fun judge(
        request: Request,
        info: DocumentInfo,
        extracted: ExtractResult.Extracted,
        sampled: ScanVerdict?,
    ): ExtractOutcome {
        val doc = extracted.doc
        val verdict = sampled ?: scanVerdict(request, info, doc)
        val hasBody = doc.allLines().any { line -> line.role == LineRole.BODY && line.text.any { it.isLetter() } }
        val scanned = verdict?.takeIf { it.scanned && (request.pages == null || !hasBody) }
        return when {
            scanned != null -> ExtractOutcome.LooksScanned(scanned)
            !hasBody -> ExtractOutcome.Empty
            else -> ExtractOutcome.Ready(
                DocumentReview(
                    extracted = doc,
                    info = info,
                    ref = request.ref,
                    pages = request.pages,
                    profile = profile,
                    chunkConfig = TextImports.chunkConfig(settings.preferences.first()),
                    cover = extracted.cover,
                ),
            )
        }
    }

    /**
     * El veredicto extrayendo solo las páginas de muestra del documento entero, sin la pasada grande;
     * null si no se pudieron extraer o si el documento no tiene geometría, que no es prueba de nada.
     */
    private suspend fun sampleVerdict(
        request: Request,
        info: DocumentInfo,
    ): ScanVerdict? {
        val sample = ScannedDetector.pagesToSample(info.pageCount, scanConfig)
        val extracted = request.extractor.extract(request.ref, request.password, sample.toSet())
        val doc = (extracted as? ExtractResult.Extracted)?.doc?.takeIf { it.meta.hasGeometry } ?: return null
        // se pidieron justo las muestras: lo que venga son ellas, aunque el extractor las renumere
        val wanted = doc.pages.filter { it.index in sample }
        return ScannedDetector.looksScanned(if (wanted.isEmpty()) doc else doc.copy(pages = wanted), scanConfig)
    }

    /**
     * El veredicto con lo ya extraído, para un documento con tantas páginas como muestras o menos: si
     * el rango elegido dejó alguna fuera, se piden aparte.
     */
    private suspend fun scanVerdict(
        request: Request,
        info: DocumentInfo,
        doc: DocumentModel,
    ): ScanVerdict? {
        if (!doc.meta.hasGeometry) return null
        val sample = ScannedDetector.pagesToSample(info.pageCount, scanConfig)
        val wanted = doc.pages.filter { it.index in sample }
        // con todas las muestras dentro no hace falta extraer nada más
        return if (wanted.size == sample.size) {
            ScannedDetector.looksScanned(doc.copy(pages = wanted), scanConfig)
        } else {
            sampleVerdict(request, info)
        }
    }
}
