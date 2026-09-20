package app.lectio.feature.importer

import app.lectio.core.model.TextGenre
import app.lectio.domain.ImportOutcome
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Pegar texto o recibirlo de otra app (docs/05 §2.4, docs/10 §67b), con el caso de uso fabricado. */
@OptIn(ExperimentalCoroutinesApi::class)
class PasteTextViewModelTest : StringSpec({

    "el texto compartido llega al campo una sola vez: al girar no pisa lo que el usuario cambió" {
        pasteTest {
            val vm = PasteTextViewModel { _, _, _ -> error("no se guarda") }
            vm.prefill("La casa es grande. Tiene un jardín.")
            vm.uiState.value.text shouldBe "La casa es grande. Tiene un jardín."
            vm.uiState.value.approxWords shouldBe 7
            vm.uiState.value.shared shouldBe true

            vm.onIntent(PasteTextIntent.TextChanged("Otro texto"))
            vm.prefill("La casa es grande. Tiene un jardín.")
            vm.uiState.value.text shouldBe "Otro texto"
        }
    }

    "sin texto compartido, el formulario empieza vacío y sin aviso" {
        pasteTest {
            val vm = PasteTextViewModel { _, _, _ -> error("no se guarda") }
            vm.prefill(null)
            vm.prefill("   ")
            vm.uiState.value shouldBe PasteTextUiState()
        }
    }

    "guardar abre el lector en el primer trozo que devuelve el caso de uso" {
        pasteTest {
            var received: Triple<String, String, TextGenre>? = null
            val vm = PasteTextViewModel { title, text, genre ->
                received = Triple(title, text, genre)
                ImportOutcome(
                    ImportSamples.textRecord("t9"),
                    alreadyExisted = true,
                    restored = true,
                    firstChunk = ImportSamples.chunk("c9", "t9"),
                )
            }
            vm.prefill("Un texto compartido.")
            vm.onIntent(PasteTextIntent.TitleChanged("Compartido"))
            val saved = async(UnconfinedTestDispatcher(testScheduler)) { vm.saved.first() }
            vm.onIntent(PasteTextIntent.Save)
            saved.await() shouldBe PasteTextSaved("t9", alreadyExisted = true, segmentId = "c9", restored = true)
            received shouldBe Triple("Compartido", "Un texto compartido.", TextGenre.DIVULGACION)
        }
    }

    "un texto sin trozos abre el lector por el principio" {
        pasteTest {
            val vm =
                PasteTextViewModel { _, _, _ -> ImportOutcome(ImportSamples.textRecord("t1"), alreadyExisted = false) }
            vm.onIntent(PasteTextIntent.TextChanged("Texto."))
            val saved = async(UnconfinedTestDispatcher(testScheduler)) { vm.saved.first() }
            vm.onIntent(PasteTextIntent.Save)
            saved.await().segmentId shouldBe null
        }
    }
})

@OptIn(ExperimentalCoroutinesApi::class)
private fun pasteTest(block: suspend TestScope.() -> Unit) = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    try {
        block()
    } finally {
        Dispatchers.resetMain()
    }
}
