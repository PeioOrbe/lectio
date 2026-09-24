package app.lectio.core.ui.presentation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El bucle de fotograma sobre cualquier [FrameAdvancer] (el ensayo de un ejercicio, fase 6): cada fotograma
 * pregunta qué ítem toca con su marca, el índice es el que devuelve, y al llegar -1 avisa una vez y para.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FrameAdvancerTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elIndiceEsElQueDevuelveElAvanceYAlTerminarAvisaUnaVez() {
        val marks = ArrayList<Long>()
        val seen = ArrayList<Int>()
        var ended = 0
        // tres fotogramas en el ítem 0, dos en el 1, uno en el 2 y después el final
        val script = intArrayOf(0, 0, 0, 1, 1, 2, -1)
        val advancer = FrameAdvancer { frameTime ->
            marks += frameTime
            script.getOrElse(marks.size - 1) { -1 }
        }
        lateinit var shown: ShownItem
        compose.mainClock.autoAdvance = false
        compose.setContent {
            shown = rememberShownItem(advancer, advancer, firstItem = 0, presenting = true, onFrame = {}, onEnded = {
                ended++
            })
        }
        repeat(FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            if (ended == 0 && shown.started.value) seen += shown.index.intValue
        }

        ended shouldBe 1
        marks.size shouldBe script.size
        seen.distinct() shouldContainExactly listOf(0, 1, 2)
        // al final se queda a la vista el último ítem: el -1 no se escribe
        shown.index.intValue shouldBe 2
    }

    private companion object {
        const val FRAMES = 12
    }
}
