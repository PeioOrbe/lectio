package app.lectio.feature.importer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.DocumentReview
import app.lectio.domain.ExtractOutcome
import app.lectio.domain.ImportDetails
import app.lectio.domain.ImportOutcome
import app.lectio.domain.OpenResult
import app.lectio.domain.ReviewChoices
import app.lectio.domain.ReviewSnapshot
import app.lectio.domain.UnreadableReasons
import app.lectio.engine.ingest.ChangedSpan
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.ScanVerdict
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * El recorrido de la importación (docs/05 §1, §2.1, §4 y §5) con un dominio fabricado: los cuerpos de
 * `ImportDocument` y `DocumentReview.evaluate` son de otra oleada, y aquí se prueba lo que hace la
 * pantalla con lo que el contrato dice que devuelven.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // un caso por cada paso de importar; partirlo separaría lo que se lee junto
class ImportFileViewModelTest : StringSpec({

    "sin URI se abre el selector una sola vez y, al elegir, el fichero" {
        importTest { importer, _ ->
            val vm = viewModel(importer)
            vm.begin(null)
            vm.step shouldBe ImportStep.Picking(launched = false)
            vm.onIntent(ImportFileIntent.PickerLaunched)
            vm.step shouldBe ImportStep.Picking(launched = true)
            vm.begin(null) // al girar la pantalla
            vm.step shouldBe ImportStep.Picking(launched = true)
            vm.onIntent(ImportFileIntent.Picked(ImportSamples.URI))
            vm.uiState.value.fileName shouldBe "Libro.pdf"
            vm.step.shouldBeInstanceOf<ImportStep.Pages>()
        }
    }

    "un PDF de varias páginas pasa por el selector y se extraen solo las elegidas" {
        importTest { importer, _ ->
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            val pages = vm.step.shouldBeInstanceOf<ImportStep.Pages>()
            pages.selection.pageCount shouldBe 3
            vm.onIntent(ImportFileIntent.RangeChanged("2-3"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            importer.extractions.single().pages shouldBe setOf(1, 2)
            val review = vm.step.shouldBeInstanceOf<ImportStep.Review>().review
            review.title shouldBe "Libro" // sin título en el documento, el nombre del fichero
            review.showPages shouldBe true
        }
    }

    "con lo escrito mal no se extrae nada" {
        importTest { importer, _ ->
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.RangeChanged("5"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            importer.extractions shouldBe emptyList()
            vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.error shouldBe RangeError.OutOfRange("5", 5, 3)
        }
    }

    "un texto se extrae entero, sin selector de páginas, con el título del documento" {
        importTest { importer, _ ->
            importer.opens += OpenResult.Opened(ImportSamples.info(TextSource.TXT, pages = 1, title = "Apuntes"))
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            importer.extractions.single().pages shouldBe null
            val review = vm.step.shouldBeInstanceOf<ImportStep.Review>().review
            review.title shouldBe "Apuntes"
            review.showPages shouldBe false
        }
    }

    // --- el EPUB (G601): sin páginas ---

    "el selector del sistema ofrece el EPUB junto al PDF, el texto y el Markdown (G601)" {
        ImportFileViewModel.MIME_TYPES.toList() shouldContainExactly listOf(
            "application/pdf",
            "application/epub+zip",
            "text/plain",
            "text/markdown",
            "text/x-markdown",
        )
    }

    "un EPUB se extrae entero, sin muestrear ni pasar por el selector, con el título del libro" {
        importTest { importer, files ->
            importer.opens += OpenResult.Opened(ImportSamples.info(TextSource.EPUB, pages = 1, title = "La noche"))
            importer.scanVerdict = { error("no se pregunta") }
            val vm = viewModel(importer, files = files)
            vm.begin(ImportSamples.URI)
            importer.extractions.single().pages shouldBe null
            importer.scanChecks shouldBe 0
            files.thumbnailOpens shouldBe 0
            val review = vm.step.shouldBeInstanceOf<ImportStep.Review>().review
            review.title shouldBe "La noche"
            review.showPages shouldBe false
        }
    }

    /** Las «páginas» de un EPUB no serían las de ningún lector: ni selector ni «p. N» en lo quitado. */
    "aunque un EPUB dijera tener varias páginas, no se eligen ni se enseñan" {
        importTest { importer, _ ->
            importer.opens += OpenResult.Opened(ImportSamples.info(TextSource.EPUB, pages = 4))
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            importer.extractions.single().pages shouldBe null
            vm.review.showPages shouldBe false
            vm.onIntent(ImportFileIntent.ShowRemoved(CleanerIds.PAGE_NUMBERS))
            val items = vm.review.sheet.shouldBeInstanceOf<ReviewSheet.Removed>().items
            items.isNotEmpty() shouldBe true
            items.map { it.page }.toSet() shouldBe setOf(null)
        }
    }

    "solo un PDF de varias páginas tiene páginas que elegir y que enseñar" {
        listOf(
            ImportSamples.info(TextSource.PDF, pages = 3) to true,
            ImportSamples.info(TextSource.PDF, pages = 1) to false,
            ImportSamples.info(TextSource.EPUB, pages = 1) to false,
            ImportSamples.info(TextSource.EPUB, pages = 12) to false,
            ImportSamples.info(TextSource.TXT, pages = 1) to false,
            ImportSamples.info(TextSource.MARKDOWN, pages = 2) to false,
            null to false,
        ).forEach { (info, expected) -> ImportFileViewModel.hasPages(info) shouldBe expected }
    }

    "la contraseña se pide, se avisa si falla, se usa para extraer y no queda en el estado" {
        importTest { importer, _ ->
            importer.opens += listOf(
                OpenResult.PasswordRequired,
                OpenResult.WrongPassword,
                OpenResult.Opened(ImportSamples.info(pages = 1)),
            )
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.step shouldBe ImportStep.Password(wrong = false, attempt = 0)
            vm.onIntent(ImportFileIntent.SubmitPassword("mala"))
            vm.step shouldBe ImportStep.Password(wrong = true, attempt = 1)
            vm.onIntent(ImportFileIntent.SubmitPassword("buena"))
            importer.openPasswords shouldContainExactly listOf(null, "mala", "buena")
            importer.extractions.single().password shouldBe "buena"
            vm.step.shouldBeInstanceOf<ImportStep.Review>()
            vm.uiState.value.toString() shouldNotContain "buena"
            ImportFileIntent.SubmitPassword("buena").toString() shouldNotContain "buena"
        }
    }

    "si la extracción pide contraseña, se pide y se extraen las mismas páginas sin volver a elegirlas" {
        importTest { importer, _ ->
            importer.opens += listOf(OpenResult.Opened(ImportSamples.info()), OpenResult.Opened(ImportSamples.info()))
            importer.extractOutcomes += ExtractOutcome.PasswordRequired
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.RangeChanged("1"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            vm.step.shouldBeInstanceOf<ImportStep.Password>()
            vm.onIntent(ImportFileIntent.SubmitPassword("clave"))
            importer.extractions.map { it.pages } shouldContainExactly listOf(setOf(0), setOf(0))
            importer.extractions.last().password shouldBe "clave"
            vm.step.shouldBeInstanceOf<ImportStep.Review>()
        }
    }

    "lo que impide revisar se dice: escaneado (sin OCR), sin extractor, vacío e ilegible" {
        listOf(
            ExtractOutcome.LooksScanned(ScanVerdict(scanned = true, samples = emptyList())) to
                ImportStep.Failed(ImportProblem.SCANNED),
            ExtractOutcome.Unsupported to ImportStep.Failed(ImportProblem.UNSUPPORTED),
            ExtractOutcome.Empty to ImportStep.Failed(ImportProblem.EMPTY),
            ExtractOutcome.Unreadable("dañado") to ImportStep.Failed(ImportProblem.UNREADABLE, "dañado"),
            ExtractOutcome.Unreadable(UnreadableReasons.DRM) to ImportStep.Failed(ImportProblem.DRM),
        ).forEach { (outcome, expected) ->
            importTest { importer, _ ->
                importer.opens += OpenResult.Opened(ImportSamples.info(pages = 1))
                importer.extractOutcomes += outcome
                val vm = viewModel(importer)
                vm.begin(ImportSamples.URI)
                vm.step shouldBe expected
            }
        }
        importTest { importer, _ ->
            importer.readable = false
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.step shouldBe ImportStep.Failed(ImportProblem.UNSUPPORTED)
            importer.openPasswords shouldBe emptyList()
        }
    }

    /**
     * B34 de la revisión de la capa B: el DRM de un EPUB de verdad se reconoce **al abrir** (`EpubBook.open`), no
     * al extraer. Llega como `OpenResult.Unreadable` con su motivo y se dice con su frase, sin llegar a extraer.
     */
    "el DRM que se reconoce al abrir se dice con su frase, sin extraer nada" {
        importTest { importer, _ ->
            importer.opens += OpenResult.Unreadable(UnreadableReasons.DRM)
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.step shouldBe ImportStep.Failed(ImportProblem.DRM)
            importer.extractions shouldBe emptyList()
            importer.scanChecks shouldBe 0
        }
    }

    /**
     * B25: un EPUB se extrae fichero a fichero por su spine, y esos ficheros no son las páginas de ningún lector;
     * un texto es una sola parte. Solo un PDF cuenta páginas.
     */
    "la extracción cuenta páginas en un PDF y partes en lo demás" {
        listOf(
            ImportSamples.info(TextSource.EPUB, pages = 1) to ExtractionUnit.PARTS,
            ImportSamples.info(TextSource.TXT, pages = 1) to ExtractionUnit.PARTS,
            ImportSamples.info(TextSource.MARKDOWN, pages = 1) to ExtractionUnit.PARTS,
            ImportSamples.info(TextSource.PDF, pages = 1) to ExtractionUnit.PAGES,
        ).forEach { (info, unit) ->
            importTest { importer, _ ->
                importer.opens += OpenResult.Opened(info)
                val vm = viewModel(importer)
                var seen: ImportStep? = null
                importer.duringExtract = { seen = vm.step }
                vm.begin(ImportSamples.URI)
                seen shouldBe ImportStep.Extracting(done = 1, total = 1, unit = unit)
                vm.step.shouldBeInstanceOf<ImportStep.Review>()
            }
        }
    }

    // --- antes del selector, si parece escaneado (E6c, docs/05 §5.1) ---

    "un PDF de 300 páginas escaneado se rechaza antes del selector, sin extraer nada (docs/05 §5.1)" {
        importTest { importer, files ->
            importer.opens += OpenResult.Opened(ImportSamples.info(pages = 300))
            val vm = viewModel(importer, files = files)
            var stepWhileSampling: ImportStep? = null
            importer.scanVerdict = {
                stepWhileSampling = vm.step
                ScanVerdict(scanned = true, samples = emptyList())
            }
            vm.begin(ImportSamples.URI)

            stepWhileSampling shouldBe ImportStep.Opening // mientras se muestrea, sigue «Abriendo»
            // un PDF de varias páginas puede tener páginas con texto: se puede volver al selector (E6a)
            vm.step shouldBe ImportStep.Failed(ImportProblem.SCANNED, canChoosePages = true)
            importer.scanChecks shouldBe 1
            importer.extractions shouldBe emptyList()
            files.thumbnailOpens shouldBe 0 // nunca llegó al selector, que es lo que las abre
        }
    }

    "si el veredicto no afirma nada, o falla, se pasa al selector como siempre (docs/05 §5.1)" {
        listOf<() -> ScanVerdict?>(
            { null },
            { ScanVerdict(scanned = false, samples = emptyList()) },
            { throw IllegalStateException("no se pudieron extraer las muestras") },
        ).forEach { verdict ->
            importTest { importer, _ ->
                importer.opens += OpenResult.Opened(ImportSamples.info(pages = 300))
                importer.scanVerdict = verdict
                val vm = viewModel(importer)
                vm.begin(ImportSamples.URI)
                vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.pageCount shouldBe 300
                importer.scanChecks shouldBe 1
                importer.extractions shouldBe emptyList()
            }
        }
    }

    "un texto o un PDF de una página no se muestrean aparte: se extraen enteros" {
        listOf(ImportSamples.info(TextSource.TXT, pages = 1), ImportSamples.info(pages = 1)).forEach { info ->
            importTest { importer, _ ->
                importer.opens += OpenResult.Opened(info)
                importer.scanVerdict = { error("no se pregunta") }
                val vm = viewModel(importer)
                vm.begin(ImportSamples.URI)
                importer.scanChecks shouldBe 0
                vm.step.shouldBeInstanceOf<ImportStep.Review>()
            }
        }
    }

    // --- volver a elegir páginas sin perder el fichero (E6b y E6a) ---

    "un rango sin texto lo dice de las páginas elegidas, y se vuelve a ellas sin volver a describir el fichero" {
        importTest { importer, files ->
            importer.opens += OpenResult.Opened(ImportSamples.info(pages = 10))
            importer.extractOutcomes += ExtractOutcome.Empty
            val vm = viewModel(importer, files = files)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.RangeChanged("1-3"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            importer.extractions.single().pages shouldBe setOf(0, 1, 2)
            vm.step shouldBe ImportStep.Failed(ImportProblem.EMPTY, canChoosePages = true)

            vm.onIntent(ImportFileIntent.ChoosePagesAgain)
            val selection = vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection
            selection.pageCount shouldBe 10
            selection.wholeDocument shouldBe false
            selection.rangeText shouldBe "1-3"
            selection.selected shouldBe setOf(0, 1, 2)
            // el mismo fichero: ni se describe ni se abre otra vez, y las miniaturas se vuelven a pedir
            files.describes shouldBe 1
            importer.openPasswords.size shouldBe 1
            files.thumbnailOpens shouldBe 2
            vm.uiState.value.fileName shouldBe "Libro.pdf"

            vm.onIntent(ImportFileIntent.RangeChanged("4-6"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            importer.extractions.last().pages shouldBe setOf(3, 4, 5)
            vm.step.shouldBeInstanceOf<ImportStep.Review>()
        }
    }

    "un documento entero sin texto no ofrece elegir otras páginas, y el intent no hace nada" {
        importTest { importer, _ ->
            importer.extractOutcomes += ExtractOutcome.Empty
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.ExtractPages) // todo el documento
            vm.step shouldBe ImportStep.Failed(ImportProblem.EMPTY)
            vm.onIntent(ImportFileIntent.ChoosePagesAgain)
            vm.step shouldBe ImportStep.Failed(ImportProblem.EMPTY)
        }
    }

    "un PDF que parece escaneado deja elegir sus páginas con texto: el anexo escaneado no bloquea el libro" {
        importTest { importer, _ ->
            importer.opens += OpenResult.Opened(ImportSamples.info(pages = 48))
            importer.scanVerdict = { ScanVerdict(scanned = true, samples = emptyList()) }
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.step shouldBe ImportStep.Failed(ImportProblem.SCANNED, canChoosePages = true)

            vm.onIntent(ImportFileIntent.ChoosePagesAgain)
            vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection shouldBe PageSelectionUi(pageCount = 48)
            vm.onIntent(ImportFileIntent.RangeChanged("1-8"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            importer.extractions.single().pages shouldBe (0..7).toSet()
            vm.step.shouldBeInstanceOf<ImportStep.Review>()
        }
        // y si la extracción de un rango dice que está escaneado, también se puede volver
        importTest { importer, _ ->
            importer.extractOutcomes += ExtractOutcome.LooksScanned(ScanVerdict(scanned = true, samples = emptyList()))
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.RangeChanged("2"))
            vm.onIntent(ImportFileIntent.ExtractPages)
            vm.step shouldBe ImportStep.Failed(ImportProblem.SCANNED, canChoosePages = true)
            vm.onIntent(ImportFileIntent.ChoosePagesAgain)
            vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.rangeText shouldBe "2"
        }
    }

    /*
     * Una excepción en un hijo de `viewModelScope` no la absorbe el `SupervisorJob`: sube al manejador
     * por defecto y se lleva el proceso (lo mismo que prueba `TextDetailViewModelTest` en la ficha).
     * Los dos tests que siguen son de eso: que el fallo no salga del ViewModel y que la pantalla quede
     * utilizable y diciendo lo que pasó.
     */
    "una URI que su proveedor no reconoce se cuenta como ilegible, no se lleva la importación por delante" {
        // `AndroidImportFiles.describe` solo captura `SecurityException`; un proveedor al que se le pasa
        // una URI que no es suya lanza `IllegalArgumentException` («Unknown URI») desde `resolver.query`.
        listOf(
            IllegalArgumentException("Unknown URI: content://docs/libro.pdf"),
            IllegalStateException("provider murió"),
        ).forEach { thrown ->
            importTest { importer, files ->
                files.describeFailure = thrown
                val vm = viewModel(importer, files = files)
                vm.begin(ImportSamples.URI)

                vm.step shouldBe ImportStep.Failed(ImportProblem.UNREADABLE, thrown.message)
                vm.uiState.value.fileName shouldBe null
                // lo que no se pudo describir no se intenta abrir
                importer.openPasswords shouldBe emptyList()

                // y la pantalla sigue viva: se puede elegir otro fichero
                vm.onIntent(ImportFileIntent.PickAnother)
                vm.step shouldBe ImportStep.Picking(launched = false)
            }
        }
    }

    "elegir otro fichero tras un fallo vuelve al selector" {
        importTest { importer, _ ->
            importer.opens += OpenResult.Unreadable("permiso retirado")
            val vm = viewModel(importer)
            vm.begin(ImportSamples.URI)
            vm.step shouldBe ImportStep.Failed(ImportProblem.UNREADABLE, "permiso retirado")
            vm.onIntent(ImportFileIntent.PickAnother)
            vm.step shouldBe ImportStep.Picking(launched = false)
            vm.uiState.value.fileName shouldBe null
        }
    }

    "apagar un limpiador vuelve a evaluar la revisión sin él" {
        importTest { importer, _ ->
            val vm = reviewing(importer)
            vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.HEADINGS))
            importer.evaluated.last().disabledCleaners shouldBe setOf(CleanerIds.HEADINGS)
            vm.review.cleaners.first { it.id == CleanerIds.HEADINGS }.enabled shouldBe false
            vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.HEADINGS))
            importer.evaluated.last().disabledCleaners shouldBe emptySet()
        }
    }

    "con texto editado a mano, cambiar un limpiador pregunta antes; al confirmar, la edición se descarta" {
        importTest { importer, _ ->
            val vm = reviewing(importer)
            vm.onIntent(ImportFileIntent.OpenEditor)
            vm.onIntent(ImportFileIntent.SaveEditor("# Uno\nTexto nuevo."))
            importer.evaluated.last().editedText shouldBe "# Uno\nTexto nuevo."
            vm.review.edited shouldBe true
            vm.review.editor shouldBe null

            val evaluations = importer.evaluated.size
            vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.COLUMNS))
            vm.review.confirmDiscardEdit shouldBe true
            importer.evaluated.size shouldBe evaluations
            vm.onIntent(ImportFileIntent.CancelDiscardEdit)
            vm.review.confirmDiscardEdit shouldBe false
            importer.evaluated.size shouldBe evaluations

            vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.COLUMNS))
            vm.onIntent(ImportFileIntent.ConfirmDiscardEdit)
            importer.evaluated.last() shouldBe ReviewChoices(disabledCleaners = setOf(CleanerIds.COLUMNS))
            vm.review.edited shouldBe false
        }
    }

    "la revisión dice cuánto formato se llevó la edición, y deja de decirlo al volver al texto limpio (G599)" {
        importTest { importer, _ ->
            importer.lostOnEdit = 2
            val vm = reviewing(importer)
            vm.review.lostStyleSpans shouldBe 0
            vm.onIntent(ImportFileIntent.OpenEditor)
            vm.onIntent(ImportFileIntent.SaveEditor("# Uno\nTexto nuevo."))
            vm.review.edited shouldBe true
            vm.review.lostStyleSpans shouldBe 2
            vm.onIntent(ImportFileIntent.RevertEdit)
            vm.review.edited shouldBe false
            vm.review.lostStyleSpans shouldBe 0
        }
    }

    "guardar el editor sin tocar nada no convierte el texto en editado" {
        importTest { importer, _ ->
            val vm = reviewing(importer)
            val evaluations = importer.evaluated.size
            vm.onIntent(ImportFileIntent.OpenEditor)
            val opened = vm.review.editor
            opened shouldBe ImportSamples.snapshot().editable
            vm.onIntent(ImportFileIntent.SaveEditor(opened!!))
            importer.evaluated.size shouldBe evaluations
            vm.review.edited shouldBe false
        }
    }

    "por encima del tope el editor no se abre, y la revisión lo dice; justo en el tope, sí (docs/05 §4)" {
        ImportFileViewModel.EDITOR_MAX_CHARS shouldBe 60_000 // la opción mínima decidida para E7
        val max = ImportFileViewModel.EDITOR_MAX_CHARS
        importTest { importer, _ ->
            importer.editable = "a".repeat(max + 1)
            val vm = reviewing(importer)
            vm.review.editorTooLong shouldBe true
            vm.review.editableChars shouldBe max + 1
            vm.onIntent(ImportFileIntent.OpenEditor)
            vm.review.editor shouldBe null
        }
        importTest { importer, _ ->
            val text = "a".repeat(max)
            importer.editable = text
            val vm = reviewing(importer)
            vm.review.editorTooLong shouldBe false
            vm.onIntent(ImportFileIntent.OpenEditor)
            vm.review.editor shouldBe text
        }
    }

    "el editor cerrado no guarda: lo que traiga un SaveEditor de fuera de tiempo no se aplica" {
        importTest { importer, _ ->
            val vm = reviewing(importer)
            val evaluations = importer.evaluated.size
            vm.onIntent(ImportFileIntent.SaveEditor("# Uno\nOtro texto."))
            importer.evaluated.size shouldBe evaluations
            vm.review.edited shouldBe false
        }
    }

    "uniones dudosas: «Aplicar lo marcado» respeta los interruptores, y las decididas dejan de estar pendientes" {
        importTest { importer, _ ->
            importer.pendingJoins = listOf(ImportSamples.join("k1"), ImportSamples.join("k2"))
            val vm = reviewing(importer)
            vm.review.pendingJoins shouldBe 2

            vm.onIntent(ImportFileIntent.ShowJoins)
            vm.onIntent(ImportFileIntent.ToggleJoin("k2"))
            vm.review.sheet.shouldBeInstanceOf<ReviewSheet.Joins>().items.map { it.join } shouldBe listOf(true, false)
            vm.onIntent(ImportFileIntent.ApplyJoins)
            importer.evaluated.last().hyphenDecisions shouldBe mapOf("k1" to true, "k2" to false)
            vm.review.sheet shouldBe null
            vm.review.pendingJoins shouldBe 0
        }
    }

    "uniones dudosas: «Confirmar todas» une todas, aunque haya alguna apagada (docs/10 §62b)" {
        importTest { importer, _ ->
            importer.pendingJoins = listOf(ImportSamples.join("k1"), ImportSamples.join("k2"))
            val vm = reviewing(importer)
            vm.onIntent(ImportFileIntent.ShowJoins)
            vm.onIntent(ImportFileIntent.ToggleJoin("k1"))
            vm.onIntent(ImportFileIntent.ConfirmAllJoins)
            importer.evaluated.last().hyphenDecisions shouldBe mapOf("k1" to true, "k2" to true)
        }
    }

    "cerrar la hoja de uniones no decide nada" {
        importTest { importer, _ ->
            importer.pendingJoins = listOf(ImportSamples.join("k1"))
            val vm = reviewing(importer)
            val evaluations = importer.evaluated.size
            vm.onIntent(ImportFileIntent.ShowJoins)
            vm.onIntent(ImportFileIntent.CloseSheet)
            importer.evaluated.size shouldBe evaluations
            vm.review.sheet shouldBe null
        }
    }

    "una evaluación que no ha empezado se sustituye: de dos cambios seguidos solo corre el último" {
        importTest { importer, _ ->
            val evaluation = StandardTestDispatcher(testScheduler)
            val vm = viewModel(importer, evaluation)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.ExtractPages)
            advanceUntilIdle()
            val evaluations = importer.evaluated.size

            vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.COLUMNS))
            vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.BIBLIOGRAPHY))
            vm.review.evaluating shouldBe true
            advanceUntilIdle()

            importer.evaluated.size shouldBe evaluations + 1
            importer.evaluated.last().disabledCleaners shouldBe setOf(CleanerIds.COLUMNS, CleanerIds.BIBLIOGRAPHY)
            vm.review.evaluating shouldBe false
        }
    }

    "género sin tocar: se guarda el propuesto como HEURISTIC; elegido, aunque sea el mismo, como USER" {
        importTest { importer, _ ->
            val vm = reviewing(importer)
            vm.onIntent(ImportFileIntent.Start)
            importer.saved.last().genre shouldBe TextGenre.DIVULGACION
            importer.saved.last().genreAssignedBy shouldBe AssignedBy.HEURISTIC
        }
        importTest { importer, _ ->
            val vm = reviewing(importer)
            vm.onIntent(ImportFileIntent.GenreChosen(TextGenre.DIVULGACION))
            vm.review.genreChosen shouldBe true
            vm.onIntent(ImportFileIntent.AuthorChanged("  Ana  "))
            vm.onIntent(ImportFileIntent.Start)
            importer.saved.last() shouldBe ImportDetails("Libro", "Ana", TextGenre.DIVULGACION, AssignedBy.USER)
        }
    }

    "guardar abre el lector en el primer trozo, y avisa si ya estaba o si ha vuelto" {
        listOf(
            ImportOutcome(ImportSamples.textRecord(), alreadyExisted = false, firstChunk = ImportSamples.chunk()) to
                null,
            ImportOutcome(ImportSamples.textRecord(), alreadyExisted = true, firstChunk = ImportSamples.chunk()) to
                ImportNotice.ALREADY_IN_LIBRARY,
            ImportOutcome(ImportSamples.textRecord(), alreadyExisted = true, restored = true) to ImportNotice.RESTORED,
            // B26: guardado, pero sin su formato o su portada; el aviso va antes que «ya estaba» o «ha vuelto»
            ImportOutcome(ImportSamples.textRecord(), alreadyExisted = false, assetsFailed = true) to
                ImportNotice.ASSETS_NOT_SAVED,
            ImportOutcome(ImportSamples.textRecord(), alreadyExisted = true, restored = true, assetsFailed = true) to
                ImportNotice.ASSETS_NOT_SAVED,
        ).forEach { (outcome, notice) ->
            importTest { importer, _ ->
                importer.saveOutcome = { outcome }
                val vm = reviewing(importer)
                vm.onIntent(ImportFileIntent.Start)
                vm.events.first() shouldBe ImportFileEvent.OpenReader("t1", outcome.firstChunk?.id, notice)
                vm.review.saving shouldBe true // hasta que se abre el lector: un segundo toque no guarda dos veces
                // el texto está guardado: no se dice «No se pudo guardar el texto» aunque falte su formato
                vm.review.failure shouldBe null
            }
        }
    }

    "sin título no se empieza; si guardar falla, se dice y se puede reintentar" {
        importTest { importer, _ ->
            val vm = reviewing(importer)
            vm.onIntent(ImportFileIntent.TitleChanged("   "))
            vm.review.canStart shouldBe false
            vm.onIntent(ImportFileIntent.Start)
            importer.saved shouldBe emptyList()

            vm.onIntent(ImportFileIntent.TitleChanged("Libro"))
            importer.saveOutcome = { error("disco lleno") }
            vm.onIntent(ImportFileIntent.Start)
            vm.review.failure shouldBe ReviewFailure.SAVE
            vm.review.saving shouldBe false
            vm.review.canStart shouldBe true
        }
    }

    // --- la carpeta vigilada (G649) ---

    "guardar un documento de la carpeta lo da por visto una vez, aunque ya estuviera; si falla, se abre igual" {
        importTest { importer, files ->
            importer.saveOutcome = { ImportOutcome(ImportSamples.textRecord(), alreadyExisted = true) }
            val marked = mutableListOf<String>()
            val vm = fromWatchedFolder(importer, files, markSeen = { marked += it })
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.ExtractPages)
            marked shouldBe emptyList() // revisar no es importar: cancelar aquí lo deja como nuevo
            vm.onIntent(ImportFileIntent.Start)
            vm.events.first().shouldBeInstanceOf<ImportFileEvent.OpenReader>()
            marked shouldContainExactly listOf(WATCHED_ID)
        }
        // que no se pueda anotar no deshace lo guardado ni impide abrirlo: se registra
        importTest { importer, files ->
            val warnings = mutableListOf<Throwable>()
            val vm = fromWatchedFolder(importer, files, markSeen = { error("disco lleno") }, warnings = warnings)
            vm.begin(ImportSamples.URI)
            vm.onIntent(ImportFileIntent.ExtractPages)
            vm.onIntent(ImportFileIntent.Start)
            vm.events.first() shouldBe ImportFileEvent.OpenReader("t1", null, null)
            vm.review.failure shouldBe null
            warnings.single().message shouldBe "disco lleno"
        }
    }

    "un documento de la carpeta que falla, seguido de otro archivo que se guarda, sigue sin darse por visto" {
        importTest { importer, files ->
            importer.opens += OpenResult.Unreadable("escaneado")
            val marked = mutableListOf<String>()
            val vm = fromWatchedFolder(importer, files, markSeen = { marked += it })
            vm.begin(ImportSamples.URI)
            vm.step shouldBe ImportStep.Failed(ImportProblem.UNREADABLE, "escaneado")
            vm.onIntent(ImportFileIntent.PickAnother)
            vm.onIntent(ImportFileIntent.Picked(OTHER_URI))
            vm.onIntent(ImportFileIntent.ExtractPages)
            vm.onIntent(ImportFileIntent.Start)
            vm.events.first().shouldBeInstanceOf<ImportFileEvent.OpenReader>()
            importer.saved.size shouldBe 1
            marked shouldBe emptyList()
        }
    }

    "las miniaturas se piden una vez por página mientras se dibujan; sin PdfRenderer no las hay" {
        importTest { importer, files ->
            val thumbnails = FakeThumbnails()
            files.thumbnails = thumbnails
            val vm = viewModel(importer, files = files)
            vm.begin(ImportSamples.URI)
            vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.thumbnailsAvailable shouldBe true
            vm.onIntent(ImportFileIntent.ThumbnailNeeded(0))
            vm.onIntent(ImportFileIntent.ThumbnailNeeded(0))
            vm.onIntent(ImportFileIntent.ThumbnailNeeded(1))
            thumbnails.requested shouldContainExactly listOf(0, 1)
            vm.onIntent(ImportFileIntent.ExtractPages)
            thumbnails.closed shouldBe true
        }
        importTest { importer, files ->
            files.thumbnails = null
            val vm = viewModel(importer, files = files)
            vm.begin(ImportSamples.URI)
            vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.thumbnailsAvailable shouldBe false
        }
    }

    "si el sistema no sabe dibujar las páginas, se sigue sin miniaturas y la importación no se rompe" {
        // lo que devuelve un PDF de Drive sin descargar: PdfRenderer necesita un descriptor buscable
        listOf(
            IllegalArgumentException("file descriptor must be seekable"),
            UnsupportedOperationException("openFileDescriptor"),
            IllegalStateException("no"),
        ).forEach { thrown ->
            importTest { importer, files ->
                files.failure = thrown
                val vm = viewModel(importer, files = files)
                vm.begin(ImportSamples.URI)
                vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.thumbnailsAvailable shouldBe false
                // y el campo de páginas sigue valiendo
                vm.onIntent(ImportFileIntent.RangeChanged("1-2"))
                vm.onIntent(ImportFileIntent.ExtractPages)
                vm.step.shouldBeInstanceOf<ImportStep.Review>()
            }
        }
    }

    "una miniatura que el sistema no dibuja se queda sin dibujar, y ni tumba la pantalla ni bloquea la página" {
        // `PdfThumbnails.render` lee `renderer.pageCount` antes del `try` de `draw`: si el sistema cerró
        // el `PdfRenderer` por su cuenta, lanza ahí, fuera de lo que `draw` captura.
        listOf(
            IllegalStateException("Already closed"),
            IllegalArgumentException("Bad page"),
        ).forEach { thrown ->
            importTest { importer, files ->
                val thumbnails = FakeThumbnails()
                thumbnails.failure = thrown
                files.thumbnails = thumbnails
                val vm = viewModel(importer, files = files)
                vm.begin(ImportSamples.URI)

                vm.onIntent(ImportFileIntent.ThumbnailNeeded(0))
                val selection = vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection
                // la degradación prevista de docs/05 §5: sin esa miniatura, con el resto en pie
                selection.thumbnails shouldBe emptyMap()
                selection.thumbnailsAvailable shouldBe true

                // la página no se queda marcada como «dibujándose»: se puede volver a pedir
                vm.onIntent(ImportFileIntent.ThumbnailNeeded(0))
                thumbnails.requested shouldContainExactly listOf(0, 0)

                // y el campo de páginas sigue valiendo: la importación llega a la revisión
                vm.onIntent(ImportFileIntent.RangeChanged("1-2"))
                vm.onIntent(ImportFileIntent.ExtractPages)
                vm.step.shouldBeInstanceOf<ImportStep.Review>()
            }
        }
    }

    "las miniaturas que llegan cuando ya no se usan se cierran: nadie más va a hacerlo" {
        importTest { importer, files ->
            val thumbnails = FakeThumbnails()
            val gate = CompletableDeferred<Unit>()
            files.thumbnails = thumbnails
            files.gate = gate
            val vm = viewModel(importer, files = files)
            vm.begin(ImportSamples.URI)
            vm.step.shouldBeInstanceOf<ImportStep.Pages>().selection.thumbnailsAvailable shouldBe false
            vm.onIntent(ImportFileIntent.ExtractPages) // sin esperarlas
            vm.step.shouldBeInstanceOf<ImportStep.Review>()
            gate.complete(Unit)
            thumbnails.closed shouldBe true
        }
    }

    /*
     * Con un TestDispatcher la evaluación anterior no llega ni a empezar, y el solape no se ve: este
     * test usa hilos de verdad y el mismo dispatcher que la app. `DocumentReview.evaluate` es CPU pura
     * sin puntos de suspensión, así que cancelar su Job no la para; lo que evita cuatro cadenas a la
     * vez en un libro es que el dispatcher tenga un solo hilo.
     *
     * Con hilos de verdad hay que recoger lo que se arranca, y el `finally` hace las tres cosas por
     * orden. Abre la puerta: si una comprobación falla antes de abrirla, el único hilo de EVALUATION
     * —que es de toda la app— se quedaría veinte segundos ocupado para los demás tests. Cancela el
     * `viewModelScope` y lo espera: no es hijo del test, y una corrutina suya que siga viva cuando
     * `resetMain()` quita el dispatcher principal lanza al despachar, kotlinx-coroutines-test recoge
     * esa excepción sin dueño y se la achaca al `runTest` siguiente, que aquí es el de otro fichero.
     * Y solo entonces restaura el dispatcher.
     */
    "una evaluación a la vez: la que ya corre no se solapa con la siguiente" {
        val importer = GatedImporter()
        Dispatchers.setMain(Dispatchers.Default)
        val vm = ImportFileViewModel(importer, FakeFiles(), ImportFileViewModel.EVALUATION)
        try {
            withTimeout(TIMEOUT_MS) {
                vm.begin(ImportSamples.URI)
                vm.uiState.first { it.step is ImportStep.Pages }
                vm.onIntent(ImportFileIntent.ExtractPages)
                vm.uiState.first { it.step is ImportStep.Review }

                importer.closeGate()
                vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.COLUMNS))
                importer.awaitEntry() // la primera evaluación ya está dentro
                vm.onIntent(ImportFileIntent.ToggleCleaner(CleanerIds.BIBLIOGRAPHY))
                importer.openGate()
                vm.uiState.first { (it.step as? ImportStep.Review)?.review?.evaluating == false }

                importer.maxActive shouldBe 1
                importer.gateTimedOut shouldBe false
                importer.evaluated.last().disabledCleaners shouldBe
                    setOf(CleanerIds.COLUMNS, CleanerIds.BIBLIOGRAPHY)
            }
        } finally {
            importer.openGate()
            withContext(NonCancellable) { vm.viewModelScope.coroutineContext.job.cancelAndJoin() }
            Dispatchers.resetMain()
        }
    }
})

/** Un test con hilos de verdad no se queda colgado esperando: si algo no llega, falla. */
private const val TIMEOUT_MS = 30_000L

/** El `documentId` de un fichero de la carpeta vigilada, como lo da el proveedor del almacenamiento. */
private const val WATCHED_ID = "primary:Libros/Libro.pdf"

/** Otro fichero, elegido desde la pantalla de importar después del de la carpeta. */
private const val OTHER_URI = "content://docs/otro.pdf"

private val ImportFileViewModel.step: ImportStep get() = uiState.value.step

private val ImportFileViewModel.review: ReviewUi get() = (uiState.value.step as ImportStep.Review).review

/** Un ViewModel con todo inmediato: cada intent deja el estado ya resuelto. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun importTest(block: suspend TestScope.(FakeImporter, FakeFiles) -> Unit) = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    try {
        block(FakeImporter(), FakeFiles())
    } finally {
        Dispatchers.resetMain()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.viewModel(
    importer: FakeImporter,
    evaluation: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler),
    files: FakeFiles = FakeFiles(),
) = ImportFileViewModel(importer, files, evaluation)

/**
 * Un ViewModel que importa el documento [WATCHED_ID] de la carpeta vigilada (G649), con [ImportSamples.URI]:
 * lo que da por visto pasa por [markSeen], y lo que falla sin parar la importación va a [warnings].
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.fromWatchedFolder(
    importer: FakeImporter,
    files: FakeFiles,
    markSeen: suspend (String) -> Unit,
    warnings: MutableList<Throwable> = mutableListOf(),
) = ImportFileViewModel(
    importer,
    files,
    UnconfinedTestDispatcher(testScheduler),
    watchedDocumentId = WATCHED_ID,
    markSeen = markSeen,
    warn = { _, error -> warnings += error },
)

/** Un PDF de tres páginas, todas elegidas, ya en revisión. */
private fun TestScope.reviewing(importer: FakeImporter): ImportFileViewModel {
    val vm = viewModel(importer)
    vm.begin(ImportSamples.URI)
    vm.onIntent(ImportFileIntent.ExtractPages)
    vm.uiState.value.step.shouldBeInstanceOf<ImportStep.Review>()
    return vm
}

private open class FakeImporter : DocumentImporter {
    data class Extraction(
        val password: String?,
        val pages: Set<Int>?,
    )

    var readable = true
    val opens = ArrayDeque<OpenResult>()
    val openPasswords = mutableListOf<String?>()
    val extractOutcomes = ArrayDeque<ExtractOutcome>()
    val extractions = mutableListOf<Extraction>()

    /** Se escribe desde el hilo de la evaluación y se lee desde el del test. */
    val evaluated: MutableList<ReviewChoices> = CopyOnWriteArrayList()

    /** La revisión lleva lo que se supo al abrir, como la de `ImportDocument`. */
    private var opened: DocumentInfo? = null
    var pendingJoins = emptyList<ChangedSpan>()
    val saved = mutableListOf<ImportDetails>()
    var saveOutcome: () -> ImportOutcome = { ImportOutcome(ImportSamples.textRecord(), alreadyExisted = false) }

    /** Lo que pasa dentro de `extract`, después de dar el progreso: así se ve el paso mientras se extrae. */
    var duringExtract: () -> Unit = {}

    /** Lo que contesta `looksScanned`: null por defecto, que no afirma nada. */
    var scanVerdict: () -> ScanVerdict? = { null }
    var scanChecks = 0

    /** Si está, el texto del editor de cada instantánea: así se prueba el tope sin fabricar un libro. */
    var editable: String? = null

    /** Los tramos de estilo que pierde cada evaluación con texto editado (`ReviewSnapshot.lostSpans`). */
    var lostOnEdit = 0

    override fun canRead(ref: DocumentRef): Boolean = readable

    override suspend fun looksScanned(
        ref: DocumentRef,
        password: String?,
    ): ScanVerdict? {
        scanChecks++
        return scanVerdict()
    }

    override suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult {
        openPasswords += password
        val result = opens.removeFirstOrNull() ?: OpenResult.Opened(ImportSamples.info())
        if (result is OpenResult.Opened) opened = result.info
        return result
    }

    override suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractOutcome {
        extractions += Extraction(password, pages)
        onProgress(1, 1)
        duringExtract()
        return extractOutcomes.removeFirstOrNull() ?: ExtractOutcome.Ready(ImportSamples.review(opened, ref, pages))
    }

    override suspend fun evaluate(
        review: DocumentReview,
        choices: ReviewChoices,
    ): ReviewSnapshot {
        evaluated += choices
        // las decididas ya no están pendientes
        val snapshot = ImportSamples.snapshot(choices, pendingJoins.filterNot { it.key in choices.hyphenDecisions })
            .let { if (choices.editedText != null) it.copy(lostSpans = lostOnEdit) else it }
        return editable?.let { snapshot.copy(editable = it) } ?: snapshot
    }

    override suspend fun save(
        review: DocumentReview,
        snapshot: ReviewSnapshot,
        details: ImportDetails,
    ): ImportOutcome {
        saved += details
        return saveOutcome()
    }
}

private class FakeFiles : ImportFiles {
    var thumbnails: PageThumbnails? = null

    /** Lo que lanza `openThumbnails`: un proveedor que no sabe servir el fichero como tal. */
    var failure: Throwable? = null

    /** Si está, `openThumbnails` espera aquí: así se ve qué pasa con lo que llega tarde. */
    var gate: CompletableDeferred<Unit>? = null

    /** Lo que lanza `describe`: un proveedor que no reconoce la URI. */
    var describeFailure: Throwable? = null

    /** Cuántas veces se ha descrito una URI y cuántas se han pedido las miniaturas. */
    var describes = 0
    var thumbnailOpens = 0

    /** El URI se conserva tal cual, como en `AndroidImportFiles`: G649 compara el guardado con el de la carpeta. */
    override suspend fun describe(uri: String): DocumentRef {
        describes++
        describeFailure?.let { throw it }
        return ImportSamples.ref().copy(uri = uri)
    }

    override suspend fun openThumbnails(uri: String): PageThumbnails? {
        thumbnailOpens++
        gate?.await()
        failure?.let { throw it }
        return thumbnails
    }
}

/**
 * Un importador que se queda dentro de `evaluate` hasta que el test abre la puerta y cuenta cuántas
 * evaluaciones coinciden: es lo único que distingue un hilo de varios.
 */
private class GatedImporter : FakeImporter() {
    private val active = AtomicInteger()
    private val peak = AtomicInteger()
    private val entries = Semaphore(0)
    private val timedOut = AtomicBoolean(false)

    @Volatile
    private var gate: CountDownLatch? = null

    val maxActive: Int get() = peak.get()

    /** Que la puerta se abriera sola por agotar la espera no se traga: haría pasar el test por nada. */
    val gateTimedOut: Boolean get() = timedOut.get()

    override suspend fun evaluate(
        review: DocumentReview,
        choices: ReviewChoices,
    ): ReviewSnapshot {
        val now = active.incrementAndGet()
        peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
        entries.release()
        try {
            if (gate?.await(WAIT_SECONDS, TimeUnit.SECONDS) == false) timedOut.set(true)
            return super.evaluate(review, choices)
        } finally {
            active.decrementAndGet()
        }
    }

    /**
     * Cierra la puerta y olvida las entradas anteriores. La evaluación de la extracción ya pasó y dejó
     * su permiso: sin borrarlo, [awaitEntry] volvía con él sin que la evaluación que se quiere medir
     * hubiera entrado, y entonces las dos llegaban al dispatcher en cualquier orden. Medido: aun así
     * el test detectaba el solape, pero su precondición no se cumplía.
     */
    fun closeGate() {
        entries.drainPermits()
        gate = CountDownLatch(1)
    }

    /** Espera a que una evaluación haya entrado. */
    suspend fun awaitEntry() {
        withContext(Dispatchers.IO) { entries.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS) } shouldBe true
    }

    /** Idempotente: el test la llama al terminar y otra vez en el `finally`, por si algo falló antes. */
    fun openGate() {
        gate?.countDown()
    }

    private companion object {
        const val WAIT_SECONDS = 20L
    }
}

/** Miniaturas que no acaban de dibujarse: así se ve si una página se pide dos veces a la vez. */
private class FakeThumbnails : PageThumbnails {
    val requested = mutableListOf<Int>()
    var closed = false

    /** Lo que lanza `render`: el `PdfRenderer` que el sistema cerró por su cuenta. */
    var failure: Throwable? = null
    private val never = CompletableDeferred<ImageBitmap?>()

    override suspend fun render(pageIndex: Int): ImageBitmap? {
        requested += pageIndex
        failure?.let { throw it }
        return never.await()
    }

    override fun close() {
        closed = true
    }
}
