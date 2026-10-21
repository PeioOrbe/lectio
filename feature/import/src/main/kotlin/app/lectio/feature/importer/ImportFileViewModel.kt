package app.lectio.feature.importer

import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.TextSource
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.DocumentReview
import app.lectio.domain.ExtractOutcome
import app.lectio.domain.ImportDocument
import app.lectio.domain.ImportOutcome
import app.lectio.domain.OpenResult
import app.lectio.domain.ReviewChoices
import app.lectio.domain.ReviewSnapshot
import app.lectio.domain.UnreadableReasons
import app.lectio.domain.WatchedFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Importar un fichero (docs/05 §1): abrirlo, pedir la contraseña si la tiene (§2.1), elegir páginas
 * si es un PDF de más de una (§5), extraerlo con su progreso, revisar la limpieza (§4) y guardarlo. Un
 * EPUB, un texto o un Markdown se extraen enteros.
 *
 * La revisión se vuelve a evaluar entera con cada cambio de [ReviewChoices], en el hilo de
 * [EVALUATION] y de una en una: en un libro tarda y solo vale la última, pero `DocumentReview.evaluate`
 * es CPU pura sin puntos de suspensión, así que cancelar su `Job` no la para —solo tira su resultado—.
 * Serializarlas es lo que evita que cuatro cambios seguidos ocupen los cuatro núcleos y cuadrupliquen
 * la memoria para tirar tres resultados.
 *
 * La contraseña vive aquí mientras hace falta para extraer, y se olvida en cuanto hay texto: no va al
 * estado de la pantalla ni a ningún sitio que sobreviva al proceso (docs/05 §2.1).
 *
 * Un documento de la carpeta vigilada llega con su `documentId` (G649), y se da por visto al guardar **su**
 * importación: el `documentId` se ata al fichero con que empieza la pantalla, una sola vez, y elegir otro
 * archivo desde aquí no lo hereda. Cancelar la revisión no lo marca: sigue saliendo como nuevo.
 */
@Suppress("TooManyFunctions") // una función por paso de la importación; repartirlas separaría un estado que es uno
@HiltViewModel
class ImportFileViewModel internal constructor(
    private val importer: DocumentImporter,
    private val files: ImportFiles,
    /** Donde corre `DocumentReview.evaluate`, que es CPU pura: una a la vez ([EVALUATION]). */
    private val evaluation: CoroutineDispatcher,
    /**
     * El documento de la carpeta vigilada que se importa, o null si no viene de ella (G649). En la app llega
     * por el `SavedStateHandle` ([WATCHED_DOCUMENT_ID]), sin cambiar la firma de `ImportFileRoute`.
     */
    private val watchedDocumentId: String? = null,
    /** Lo da por visto: `WatchedFolder.markSeen` en la app. */
    private val markSeen: suspend (documentId: String) -> Unit = {},
    /** Dónde va lo que falla sin parar la importación: `Log.w` en la app; los tests lo recogen. */
    private val warn: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
) : ViewModel() {
    @Inject internal constructor(
        importDocument: ImportDocument,
        files: AndroidImportFiles,
        savedState: SavedStateHandle,
        watched: WatchedFolder,
    ) : this(
        DomainDocumentImporter(importDocument),
        files,
        EVALUATION,
        watchedDocumentId = savedState.get<String>(WATCHED_DOCUMENT_ID),
        markSeen = { watched.markSeen(listOf(it)) },
    )

    private val _uiState = MutableStateFlow(ImportFileUiState())
    val uiState: StateFlow<ImportFileUiState> = _uiState.asStateFlow()

    /** Con búfer: un suceso que llega antes de que la Route escuche no se pierde. */
    private val _events = Channel<ImportFileEvent>(Channel.BUFFERED)
    val events: Flow<ImportFileEvent> = _events.receiveAsFlow()

    private var begun = false

    /**
     * El fichero al que se ata [watchedDocumentId] (G649): el URI con que empieza la pantalla, puesto una sola
     * vez en [begin]. Lo que se elija después desde aquí tiene otro URI y no se da por visto al guardarlo.
     */
    private var watchedUri: String? = null
    private var ref: DocumentRef? = null
    private var info: DocumentInfo? = null
    private var password: String? = null

    /** Cuántas veces se ha pedido la contraseña: cada intento vacía el campo del diálogo. */
    private var passwordRequests = 0

    /** Las páginas elegidas, una vez elegidas: si la extracción pide contraseña, no se vuelven a pedir. */
    private var pages: Set<Int>? = null
    private var pagesChosen = false

    /**
     * La última selección con la que se extrajo, sin sus miniaturas: «Elegir otras páginas» vuelve al
     * selector con ella (`ImportFileIntent.ChoosePagesAgain`).
     */
    private var lastSelection: PageSelectionUi? = null

    private var thumbnails: PageThumbnails? = null
    private val thumbnailCache = RecentCache<Int, ImageBitmap>(MAX_THUMBNAILS)
    private val rendering = HashSet<Int>()

    private var review: DocumentReview? = null
    private var snapshot: ReviewSnapshot? = null
    private var choices = ReviewChoices()
    private var form = ReviewForm()

    /** El cambio que descartaría la edición a mano, a la espera de que el usuario lo confirme. */
    private var pendingChange: ReviewChoices? = null

    private var workJob: Job? = null
    private var evaluateJob: Job? = null

    /**
     * Una vez por ViewModel: con [uri] empieza por ella (compartida desde otra app o de la carpeta vigilada); sin
     * ella, el selector. Es aquí, y solo aquí, donde [watchedDocumentId] se ata a su fichero (G649).
     */
    fun begin(uri: String?) {
        if (begun) return
        begun = true
        if (watchedDocumentId != null) watchedUri = uri
        if (uri == null) pick() else start(uri)
    }

    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
    fun onIntent(intent: ImportFileIntent) {
        when (intent) {
            ImportFileIntent.Back -> Unit // lo resuelve la navegación
            ImportFileIntent.PickerLaunched -> _uiState.update { it.copy(step = ImportStep.Picking(launched = true)) }
            is ImportFileIntent.Picked -> start(intent.uri)
            ImportFileIntent.PickAnother -> pick()
            ImportFileIntent.ChoosePagesAgain -> choosePagesAgain()
            is ImportFileIntent.SubmitPassword -> submitPassword(intent.password)
            ImportFileIntent.WholeDocument -> updatePages(PageSelection::whole)
            ImportFileIntent.SpecificPages -> updatePages(PageSelection::specific)
            is ImportFileIntent.RangeChanged -> updatePages { PageSelection.typed(it, intent.text) }
            is ImportFileIntent.TogglePage -> updatePages { PageSelection.toggled(it, intent.page) }
            is ImportFileIntent.ThumbnailNeeded -> renderThumbnail(intent.page)
            ImportFileIntent.ExtractPages -> extractChosenPages()
            is ImportFileIntent.TitleChanged -> editForm(form.copy(title = intent.title))
            is ImportFileIntent.AuthorChanged -> editForm(form.copy(author = intent.author))
            is ImportFileIntent.GenreChosen -> editForm(form.copy(chosenGenre = intent.genre))
            is ImportFileIntent.ToggleCleaner -> toggleCleaner(intent.id)
            ImportFileIntent.ConfirmDiscardEdit -> pendingChange?.let(::reevaluate)
            ImportFileIntent.CancelDiscardEdit -> cancelDiscard()
            is ImportFileIntent.ShowRemoved -> showRemoved(intent.cleanerId)
            ImportFileIntent.ShowJoins -> snapshot?.let { s -> openSheet(ReviewSheet.Joins(ReviewMapping.joins(s))) }
            is ImportFileIntent.ToggleJoin -> toggleJoin(intent.key)
            ImportFileIntent.ConfirmAllJoins -> decideJoins(all = true)
            ImportFileIntent.ApplyJoins -> decideJoins(all = false)
            ImportFileIntent.CloseSheet -> updateReview { it.copy(sheet = null) }
            ImportFileIntent.OpenEditor -> openEditor()
            is ImportFileIntent.SaveEditor -> saveEditor(intent.text)
            ImportFileIntent.CloseEditor -> updateReview { it.copy(editor = null) }
            ImportFileIntent.RevertEdit -> reevaluate(choices.copy(editedText = null))
            ImportFileIntent.Start -> save()
        }
    }

    override fun onCleared() {
        closeThumbnails()
        password = null
    }

    // --- el fichero ---

    private fun pick() {
        reset()
        _uiState.value = ImportFileUiState(step = ImportStep.Picking())
    }

    private fun start(uri: String) {
        reset()
        _uiState.value = ImportFileUiState(step = ImportStep.Opening)
        workJob = viewModelScope.launch {
            // Describir es preguntarle al proveedor de la URI, y uno que no la conozca lanza
            // `IllegalArgumentException` («Unknown URI»), que `AndroidImportFiles.describe` no captura.
            // Sin esto la excepción sube desde `viewModelScope` al manejador por defecto y se lleva el
            // proceso; un fichero del que no se sabe ni el nombre es un fichero que no se puede leer.
            val described = attempt { files.describe(uri) }.getOrElse {
                fail(ImportProblem.UNREADABLE, it.message)
                return@launch
            }
            ref = described
            _uiState.update { it.copy(fileName = described.displayName) }
            if (importer.canRead(described)) open(described) else fail(ImportProblem.UNSUPPORTED)
        }
    }

    private suspend fun open(ref: DocumentRef) {
        val result = attempt { importer.open(ref, password) }.getOrElse {
            fail(ImportProblem.UNREADABLE, it.message)
            return
        }
        when (result) {
            is OpenResult.Opened -> opened(result.info)
            OpenResult.PasswordRequired -> askPassword(wrong = false)
            OpenResult.WrongPassword -> askPassword(wrong = true)
            is OpenResult.Unreadable -> fail(ImportProblem.UNREADABLE, result.reason)
        }
    }

    private fun askPassword(wrong: Boolean) {
        password = null
        val attempt = passwordRequests++
        _uiState.update { it.copy(step = ImportStep.Password(wrong = wrong, attempt = attempt)) }
    }

    private fun submitPassword(value: String) {
        val ref = ref ?: return
        if (_uiState.value.step !is ImportStep.Password) return
        password = value
        _uiState.update { it.copy(step = ImportStep.Opening) }
        workJob = viewModelScope.launch { open(ref) }
    }

    /**
     * Un PDF de más de una página pasa por el selector (docs/05 §5); lo demás se extrae entero, también un
     * EPUB, que no tiene páginas ([hasPages]).
     */
    private suspend fun opened(info: DocumentInfo) {
        this.info = info
        when {
            pagesChosen -> extract(pages)
            hasPages(info) -> choosePagesUnlessScanned(info)
            else -> extract(null)
        }
    }

    /**
     * Antes del selector se pregunta si el documento entero parece escaneado, mirando solo sus páginas
     * de muestra (docs/05 §5.1): quien abre un escaneado de 300 páginas no tiene que elegir páginas ni
     * esperar una extracción para que se le diga que no tiene texto. Mientras, la pantalla sigue en
     * «Abriendo». Un veredicto null o que falla no afirma nada y no bloquea: se pasa al selector.
     *
     * El rechazo deja volver al selector ([ImportStep.Failed.canChoosePages]): un PDF mixto, con el
     * anexo escaneado, tiene páginas con texto que se pueden elegir.
     */
    private suspend fun choosePagesUnlessScanned(info: DocumentInfo) {
        val ref = ref ?: return
        val verdict = attempt { importer.looksScanned(ref, password) }.getOrNull()
        if (verdict?.scanned == true) {
            fail(ImportProblem.SCANNED, canChoosePages = true)
        } else {
            choosePages(PageSelectionUi(pageCount = info.pageCount))
        }
    }

    // --- las páginas ---

    private fun choosePages(selection: PageSelectionUi) {
        _uiState.update { it.copy(step = ImportStep.Pages(selection)) }
        val uri = ref?.uri ?: return
        openThumbnails(uri)
    }

    /**
     * «Elegir otras páginas» tras un fallo que lo permite: vuelve al selector del mismo PDF, con la
     * selección de antes, sin volver a describir ni a abrir el fichero (un PDF compartido desde otra
     * app no se puede volver a elegir). La contraseña, si la había, ya se olvidó en [fail]: la
     * extracción la volverá a pedir y seguirá con las páginas elegidas.
     */
    private fun choosePagesAgain() {
        val failed = _uiState.value.step as? ImportStep.Failed
        val info = info?.takeIf { failed?.canChoosePages == true } ?: return
        pagesChosen = false
        pages = null
        choosePages(lastSelection ?: PageSelectionUi(pageCount = info.pageCount))
    }

    /**
     * Las miniaturas son un extra: si el sistema no las da —un PDF cifrado o dañado, o servido por una
     * tubería desde la nube— se sigue con el campo de páginas, que es lo que dice
     * `PageSelectionUi.thumbnailsAvailable` (docs/05 §5). Por eso cualquier fallo se traga aquí: un
     * `PdfRenderer` que no se abre no puede tumbar la importación.
     *
     * Lo que se abre y no se adopta se cierra en el `finally`: al salir de las páginas mientras se
     * abría, el `PdfRenderer` no llegaría a tener dueño.
     */
    private fun openThumbnails(uri: String) = viewModelScope.launch {
        var opened: PageThumbnails? = null
        try {
            opened = attempt { files.openThumbnails(uri) }.getOrNull()
            val adopted = opened != null && adoptThumbnails(opened)
            updatePages { it.copy(thumbnailsAvailable = adopted) }
            if (adopted) opened = null
        } finally {
            opened?.close()
        }
    }

    private fun adoptThumbnails(opened: PageThumbnails): Boolean {
        if (thumbnails != null || _uiState.value.step !is ImportStep.Pages) return false
        thumbnails = opened
        return true
    }

    private fun updatePages(transform: (PageSelectionUi) -> PageSelectionUi) {
        _uiState.update { state ->
            val step = state.step as? ImportStep.Pages ?: return@update state
            state.copy(step = ImportStep.Pages(transform(step.selection)))
        }
    }

    private fun renderThumbnail(page: Int) {
        val source = thumbnails ?: return
        if (page in rendering || thumbnailCache.touch(page)) return
        rendering += page
        viewModelScope.launch {
            // Una miniatura que no se puede dibujar es la degradación prevista de docs/05 §5: null, y
            // la rejilla se queda con el marco. `PdfThumbnails.render` se traga lo que falla dentro de
            // `draw`, pero `renderer.pageCount` se lee antes del `try` y lanza si el sistema cerró el
            // `PdfRenderer` por su cuenta; esa excepción no puede tumbar la importación.
            val bitmap = attempt { source.render(page) }.getOrNull()
            rendering -= page
            if (bitmap != null && thumbnails === source) {
                thumbnailCache.put(page, bitmap)
                updatePages { it.copy(thumbnails = thumbnailCache.snapshot()) }
            }
        }
    }

    private fun closeThumbnails() {
        thumbnails?.close()
        thumbnails = null
        thumbnailCache.clear()
        rendering.clear()
    }

    private fun extractChosenPages() {
        val selection = (_uiState.value.step as? ImportStep.Pages)?.selection ?: return
        if (!selection.canContinue) return
        closeThumbnails()
        pagesChosen = true
        lastSelection = selection.copy(thumbnails = emptyMap(), thumbnailsAvailable = false)
        extract(PageSelection.pagesToExtract(selection))
    }

    // --- la extracción ---

    private fun extract(pages: Set<Int>?) {
        val ref = ref ?: return
        this.pages = pages
        val total = pages?.size ?: info?.pageCount ?: 0
        val unit = extractionUnit(info)
        _uiState.update { it.copy(step = ImportStep.Extracting(done = 0, total = total, unit = unit)) }
        workJob?.cancel()
        workJob = viewModelScope.launch {
            val outcome = attempt { importer.extract(ref, password, pages, ::progress) }.getOrElse {
                fail(ImportProblem.UNREADABLE, it.message)
                return@launch
            }
            when (outcome) {
                is ExtractOutcome.Ready -> firstReview(outcome.review)
                is ExtractOutcome.LooksScanned -> fail(ImportProblem.SCANNED, canChoosePages = hasPageSelector())
                ExtractOutcome.PasswordRequired -> askPassword(wrong = false)
                ExtractOutcome.WrongPassword -> askPassword(wrong = true)
                ExtractOutcome.Unsupported -> fail(ImportProblem.UNSUPPORTED)
                // lo que se juzgó fueron las páginas elegidas, no el documento: se pueden elegir otras
                ExtractOutcome.Empty -> fail(ImportProblem.EMPTY, canChoosePages = pagesChosen && pages != null)
                is ExtractOutcome.Unreadable -> fail(ImportProblem.UNREADABLE, outcome.reason)
            }
        }
    }

    /** Lo llama el extractor desde su hilo: `update` es atómico. */
    private fun progress(
        done: Int,
        total: Int,
    ) {
        _uiState.update { state ->
            val step = state.step as? ImportStep.Extracting ?: return@update state
            state.copy(step = step.copy(done = done, total = total))
        }
    }

    /** Un PDF de más de una página, que es el que pasa por el selector (docs/05 §5). */
    private fun hasPageSelector(): Boolean = hasPages(info)

    private fun fail(
        problem: ImportProblem,
        reason: String? = null,
        canChoosePages: Boolean = false,
    ) {
        password = null
        // el DRM llega como un ilegible más, con su motivo del puerto: aquí se reconoce y se dice aparte
        val step = if (problem == ImportProblem.UNREADABLE && reason == UnreadableReasons.DRM) {
            ImportStep.Failed(ImportProblem.DRM)
        } else {
            ImportStep.Failed(problem, reason, canChoosePages)
        }
        _uiState.update { it.copy(step = step) }
    }

    // --- la revisión ---

    private suspend fun firstReview(review: DocumentReview) {
        password = null // ya hay texto: la contraseña no vuelve a hacer falta
        this.review = review
        choices = ReviewChoices()
        form = ReviewForm(
            title = ReviewMapping.defaultTitle(review.info ?: info, review.ref ?: ref),
            author = (review.info ?: info)?.author?.trim().orEmpty(),
        )
        _uiState.update { state ->
            val step = state.step as? ImportStep.Extracting
                ?: ImportStep.Extracting(done = 0, total = 0, unit = extractionUnit(info))
            state.copy(step = step.copy(done = step.total, cleaning = true))
        }
        val first = attempt { withContext(evaluation) { importer.evaluate(review, choices) } }.getOrElse {
            fail(ImportProblem.UNREADABLE, it.message)
            return
        }
        show(first)
    }

    private fun show(next: ReviewSnapshot) {
        snapshot = next
        choices = next.choices
        val mapped = ReviewMapping.toUi(next, form, showPages = hasPages(info))
        _uiState.update { state ->
            val current = (state.step as? ImportStep.Review)?.review
            state.copy(step = ImportStep.Review(mapped.copy(sheet = current?.sheet, editor = current?.editor)))
        }
    }

    private fun updateReview(transform: (ReviewUi) -> ReviewUi) {
        _uiState.update { state ->
            val step = state.step as? ImportStep.Review ?: return@update state
            state.copy(step = ImportStep.Review(transform(step.review)))
        }
    }

    private fun editForm(next: ReviewForm) {
        form = next
        val suggested = snapshot?.suggestedGenre
        updateReview {
            it.copy(
                title = next.title,
                author = next.author,
                genre = next.chosenGenre ?: suggested ?: it.genre,
                genreChosen = next.chosenGenre != null,
            )
        }
    }

    private fun toggleCleaner(id: String) {
        val disabled = choices.disabledCleaners
        change(choices.copy(disabledCleaners = if (id in disabled) disabled - id else disabled + id))
    }

    /**
     * Un cambio de limpiadores o de uniones recompone el texto desde el documento: con texto editado
     * a mano, eso descarta la edición, y antes se pregunta (docs/05 §4).
     */
    private fun change(next: ReviewChoices) {
        if (choices.editedText != null) {
            pendingChange = next.copy(editedText = null)
            updateReview { it.copy(confirmDiscardEdit = true, sheet = null) }
        } else {
            reevaluate(next)
        }
    }

    private fun cancelDiscard() {
        pendingChange = null
        updateReview { it.copy(confirmDiscardEdit = false) }
    }

    /**
     * Evalúa [next] en [evaluation], de una en una. Los interruptores cambian ya, sin esperar al
     * resultado; si falla, vuelven a lo que dice la última instantánea buena.
     *
     * Cancelar la evaluación anterior descarta su resultado, no su cálculo: la que ya esté corriendo
     * termina, y la nueva espera su turno en el único hilo de [EVALUATION].
     */
    private fun reevaluate(next: ReviewChoices) {
        val review = review ?: return
        choices = next
        pendingChange = null
        updateReview { ui ->
            ui.copy(
                evaluating = true,
                failure = null,
                confirmDiscardEdit = false,
                cleaners = ui.cleaners.map { it.copy(enabled = it.id !in next.disabledCleaners) },
            )
        }
        evaluateJob?.cancel()
        evaluateJob = viewModelScope.launch {
            attempt { withContext(evaluation) { importer.evaluate(review, next) } }
                .onSuccess(::show)
                .onFailure { restoreAfterFailure() }
        }
    }

    private fun restoreAfterFailure() {
        val last = snapshot ?: return
        choices = last.choices
        val mapped = ReviewMapping.toUi(last, form, showPages = hasPages(info))
        updateReview { mapped.copy(failure = ReviewFailure.EVALUATE, sheet = it.sheet, editor = it.editor) }
    }

    /**
     * Por encima de [EDITOR_MAX_CHARS] el editor no se abre (docs/05 §4): un solo campo con un libro
     * entero cuelga la pantalla. La revisión ya lo dice ([ReviewUi.editorTooLong]).
     */
    private fun openEditor() {
        val s = snapshot ?: return
        if (ReviewMapping.editorTooLong(s)) return
        updateReview { it.copy(editor = s.editable) }
    }

    private fun showRemoved(cleanerId: String) {
        val s = snapshot ?: return
        openSheet(ReviewSheet.Removed(cleanerId, ReviewMapping.removedItems(s, cleanerId, hasPages(info))))
    }

    private fun openSheet(sheet: ReviewSheet) = updateReview { it.copy(sheet = sheet) }

    private fun toggleJoin(key: String) = updateReview { ui ->
        val sheet = ui.sheet as? ReviewSheet.Joins ?: return@updateReview ui
        ui.copy(sheet = sheet.copy(items = sheet.items.map { if (it.key == key) it.copy(join = !it.join) else it }))
    }

    /**
     * Las decisiones de la hoja de uniones van a `ReviewChoices.hyphenDecisions` (docs/10 §62b);
     * «Confirmar todas» une todas las dudosas, sea cual sea el interruptor.
     */
    private fun decideJoins(all: Boolean) {
        val sheet = (_uiState.value.step as? ImportStep.Review)?.review?.sheet as? ReviewSheet.Joins ?: return
        updateReview { it.copy(sheet = null) }
        val decisions = sheet.items.associate { it.key to (all || it.join) }
        if (decisions.isNotEmpty()) change(choices.copy(hyphenDecisions = choices.hyphenDecisions + decisions))
    }

    /**
     * [text] es lo que traía el editor al guardar. Lo que se escribe no pasa por aquí tecla a tecla:
     * el texto es el documento entero y copiarlo por pulsación no lo aguanta el `StateFlow`.
     */
    private fun saveEditor(text: String) {
        if ((_uiState.value.step as? ImportStep.Review)?.review?.editor == null) return
        updateReview { it.copy(editor = null) }
        // guardar sin haber tocado nada no convierte el texto en «editado a mano»
        if (text != snapshot?.editable) reevaluate(choices.copy(editedText = text))
    }

    private fun save() {
        val review = review
        val snapshot = snapshot
        val ui = (_uiState.value.step as? ImportStep.Review)?.review
        if (review == null || snapshot == null || ui?.canStart != true) return
        updateReview { it.copy(saving = true, failure = null) }
        viewModelScope.launch {
            attempt { importer.save(review, snapshot, form.details(snapshot.suggestedGenre)) }
                .onSuccess { outcome ->
                    markWatchedSeen()
                    // sigue en «guardando» mientras se abre el lector: un segundo toque no guarda dos veces
                    _events.send(ImportFileEvent.OpenReader(outcome.text.id, outcome.firstChunk?.id, notice(outcome)))
                }.onFailure {
                    updateReview { it.copy(saving = false, failure = ReviewFailure.SAVE) }
                }
        }
    }

    /**
     * G649: el documento de la carpeta vigilada se da por visto al guardar su importación —también si ya estaba
     * en la biblioteca—, y solo si lo guardado es el fichero con que empezó la pantalla ([watchedUri]): tras
     * «Elegir otro archivo», lo guardado es otro y el de la carpeta sigue saliendo como nuevo. Que no se pueda
     * anotar no deshace lo guardado ni impide abrirlo: se registra, y el documento vuelve a salir en el aviso.
     */
    private suspend fun markWatchedSeen() {
        val documentId = watchedDocumentId
        val bound = watchedUri
        if (documentId == null || bound == null || ref?.uri != bound) return
        attempt { markSeen(documentId) }.onFailure { warn("no se pudo dar por visto el documento de la carpeta", it) }
    }

    /**
     * Lo que se avisa al abrir el lector. Que falten los estilos o la portada va primero: es lo único que el
     * usuario puede arreglar (reimportando), y el texto está en la biblioteca igual (B26).
     */
    private fun notice(outcome: ImportOutcome): ImportNotice? = when {
        outcome.assetsFailed -> ImportNotice.ASSETS_NOT_SAVED
        outcome.restored -> ImportNotice.RESTORED
        outcome.alreadyExisted -> ImportNotice.ALREADY_IN_LIBRARY
        else -> null
    }

    private fun reset() {
        workJob?.cancel()
        evaluateJob?.cancel()
        closeThumbnails()
        ref = null
        info = null
        password = null
        passwordRequests = 0
        pages = null
        pagesChosen = false
        lastSelection = null
        review = null
        snapshot = null
        choices = ReviewChoices()
        form = ReviewForm()
        pendingChange = null
    }

    /** Como `runCatching`, pero deja pasar la cancelación: una evaluación cancelada no es un fallo. */
    private inline fun <T> attempt(block: () -> T): Result<T> = runCatching(block).onFailure {
        if (it is CancellationException) throw it
    }

    internal companion object {
        /** Lo que ofrece el selector del sistema: PDF, EPUB, texto y Markdown (docs/05 §2, G601). */
        val MIME_TYPES = arrayOf(
            "application/pdf",
            "application/epub+zip",
            "text/plain",
            "text/markdown",
            "text/x-markdown",
        )

        /**
         * Si las páginas del documento significan algo: las de un PDF de más de una. Lo decide todo lo que
         * habla de páginas —el selector (docs/05 §5) y la página de lo quitado en la revisión—, y por eso va
         * en un solo sitio. Un EPUB no tiene páginas: su extractor dice una (G598), y aunque dijera otra
         * cifra no serían las de ningún lector, así que no pasa por el selector ni enseña «p. N».
         */
        fun hasPages(info: DocumentInfo?): Boolean = info != null && info.source == TextSource.PDF && info.pageCount > 1

        /**
         * En qué cuenta su progreso la extracción: páginas solo en un PDF. Un EPUB avanza fichero a fichero por
         * su spine, y esos ficheros no son páginas de ningún lector (B25); un texto o un Markdown son una sola
         * parte.
         */
        fun extractionUnit(info: DocumentInfo?): ExtractionUnit =
            if (info?.source == TextSource.PDF) ExtractionUnit.PAGES else ExtractionUnit.PARTS

        const val MAX_THUMBNAILS = 40

        /**
         * La clave del `SavedStateHandle` con el documento de la carpeta vigilada (G649): el nombre del campo
         * `watchedDocumentId` de la ruta `ImportFile` en `:app`. Renombrar uno sin el otro haría leer null aquí
         * sin que nada fallara: lo mira la prueba de la navegación de `:app` (capa E, §4).
         */
        const val WATCHED_DOCUMENT_ID = "watchedDocumentId"

        private const val TAG = "ImportFile"

        /**
         * El tope de caracteres del editor de la revisión (docs/05 §4), unos 60.000: aproximadamente un
         * capítulo largo, donde docs/05 §4 dice que con 50 KB «ya se nota». 🟦 conjetura de la app, sin
         * medir con un PDF real; se quita si se decide editar por capítulo o por trozo.
         */
        const val EDITOR_MAX_CHARS = 60_000

        /**
         * Una evaluación a la vez en toda la app: `DocumentReview.evaluate` copia el documento entero
         * por limpiador, y varias en paralelo multiplican la memoria sin adelantar la única que vale.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        val EVALUATION: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    }
}
