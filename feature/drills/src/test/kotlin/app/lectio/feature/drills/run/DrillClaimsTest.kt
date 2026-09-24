package app.lectio.feature.drills.run

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.feature.drills.DrillFamily
import app.lectio.feature.drills.DrillsMapping
import app.lectio.feature.drills.DrillsScreen
import app.lectio.feature.drills.R
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las etiquetas de P2 de los ejercicios (docs/00 §3): lo que va como 🟩 lleva su referencia consultable y
 * es solo lo que la literatura respalda —en el campo visual, que no se amplía (docs/01 §2.3); que el
 * ejercicio lo entrene es lo que la app supone, 🟦—; en las columnas no se dice que se aproveche nada fuera
 * del centro de la mirada, porque ahí la palabra se lee en la fijación (docs/07 §4.1); y la tarjeta del
 * calentamiento de la lista no hace ninguna afirmación sin su etiqueta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class DrillClaimsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun cadaEvidenciaLlevaSuReferencia() {
        show(*DrillFamily.entries.toTypedArray())
        val evidence = claimsOf(I18nR.string.claim_evidence_description)
        // una por familia: el campo visual, las columnas y los de procesamiento
        evidence.size shouldBe DrillFamily.entries.size
        evidence.forEach { text ->
            withClue("«$text» es 🟩 y no cita a nadie") { YEAR.containsMatchIn(text) shouldBe true }
        }
    }

    @Test
    fun queElEjercicioLoEntreneEsLaHipotesisDeLaAppNoLaEvidencia() {
        show(DrillFamily.VISUAL_FIELD)
        claimsOf(I18nR.string.claim_evidence_description).forEach { it.contains(TRAINS) shouldBe false }
        claimsOf(I18nR.string.claim_app_hypothesis_description).single { TRAINS in it } shouldContain TRAINS
    }

    @Test
    fun enLasColumnasNoSeDiceQueSeAprovecheLoDeFueraDelCentro() {
        show(DrillFamily.COLUMNS)
        compose.onAllNodesWithText(TRAINS, substring = true).fetchSemanticsNodes().shouldBeEmpty()
    }

    /** En las exposiciones mejorar es bajar: la hipótesis no puede decir «si los umbrales suben». */
    @Test
    fun laHipotesisDeProcesamientoNoDependeDelSentidoDelUmbral() {
        show(DrillFamily.PROCESSING)
        compose.onAllNodesWithText("umbrales suben", substring = true).fetchSemanticsNodes().shouldBeEmpty()
    }

    /**
     * «Higiene visual antes de forzar la vista» ya no aparece en ninguna parte: el calentamiento no mide
     * nada, así que ningún dato del lector la comprobaría, y llevaba etiqueta de hipótesis de la app junto
     * a «no se mide nada». Las dos pantallas del calentamiento describen y no afirman.
     */
    @Test
    fun elCalentamientoSoloDescribe() {
        compose.setContent {
            LectioTheme(dynamicColor = false) { DrillsScreen(DrillsMapping.state(emptyMap()), onIntent = {}) }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("higiene", substring = true, ignoreCase = true).fetchSemanticsNodes()
            .shouldBeEmpty()
        context.getString(R.string.drills_warmup_what).lowercase() shouldNotContain "higiene"
    }

    private fun show(vararg families: DrillFamily) {
        compose.setContent {
            LectioTheme(dynamicColor = false) { Column { families.forEach { FamilyNotes(it) } } }
        }
        compose.waitForIdle()
    }

    /** El texto de cada nota con la etiqueta de [description] (su nodo junta etiqueta y texto). */
    private fun claimsOf(description: Int): List<String> = compose
        .onAllNodes(hasContentDescription(context.getString(description)))
        .fetchSemanticsNodes()
        .map(::textOf)

    private fun textOf(node: SemanticsNode): String =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }

    private companion object {
        /** Una referencia: un año de publicación. */
        val YEAR = Regex("""\b(19|20)\d{2}\b""")

        /** La frase afirmativa del aviso del campo visual (docs/07 §4). */
        const val TRAINS = "fuera del centro de la mirada"
    }
}
