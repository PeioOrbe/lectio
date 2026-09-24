package app.lectio.feature.drills.run

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReaderTheme
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.feature.drills.DrillDensity
import app.lectio.feature.drills.DrillFixtures
import app.lectio.feature.drills.Screenshots
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Un ensayo por el bucle de fotograma de verdad (`rememberShownItem` de `:core:ui`) con el reloj de Compose
 * a mano: el [TrialRun] ve cada fotograma, el ensayo llega al final de la máscara, avisa una vez, no queda
 * marcado y guarda la marca del fotograma final para el tiempo de respuesta. Y la letra de la presentación
 * no sigue la del sistema (docs/07 §10).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrialSurfaceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elEnsayoPasaPorElBucleDeFotogramaYNoQuedaMarcado() {
        // el reloj de pruebas de Compose da un fotograma cada 16 ms: el ensayo va con el mismo periodo
        val pass = DrillPass(DrillConfig.defaultFor(DrillType.ODD_ONE_OUT), 3L, DrillFixtures.WORDS, COMPOSE_FRAME)
        val trial = checkNotNull(pass.nextTrial())
        val run = trial.newRun()
        var ended = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val compiled = Screenshots.compiled(trial)
            TrialSurface(run, compiled, ReaderTheme.DARK.colors(), presenting = true, onEnded = { ended++ })
        }
        var frames = 0
        while (ended == 0) {
            check(frames++ < MAX_FRAMES) { "el ensayo no terminó en $MAX_FRAMES fotogramas" }
            compose.mainClock.advanceTimeByFrame()
        }
        repeat(FEW_FRAMES) { compose.mainClock.advanceTimeByFrame() }

        ended shouldBe 1
        run.finished.shouldBeTrue()
        run.endFrameNanos shouldNotBe TrialRun.NOT_ENDED
        val timing = run.evaluate()
        timing.flagged.shouldBeFalse()
        timing.shownStimulusFrames shouldBe trial.timeline.plannedStimulusFrames
        timing.shownMaskFrames shouldBe trial.timeline.maskFrames
    }

    @Test
    fun dentroDeLaPresentacionLaLetraNoSigueLaDelSistema() {
        var inside = 0f
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
                DrillDensity { inside = LocalDensity.current.fontScale }
            }
        }
        compose.waitForIdle()
        inside shouldBe 1f
    }

    private companion object {
        const val COMPOSE_FRAME = 16_000_000L
        const val MAX_FRAMES = 500
        const val FEW_FRAMES = 5
    }
}
