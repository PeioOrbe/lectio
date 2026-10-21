package app.lectio.feature.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.CalibrationText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El bloque de calibración (docs/08 §7) por el mismo lector, con el arnés de [ReaderRig]: sin sesión,
 * sin punto de guardado y con su informe a logcat. Con Robolectric solo por eso, por el registro
 * (`android.util.Log`); el resto no lo necesita.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReaderCalibrationTest {
    @Test
    fun laCalibracionNoAbreSesionNiGuardaYSuResumenSaleDeLoPresentado() = readerTest { rig ->
        val vm = rig.viewModel()
        vm.startCalibration()
        rig.settle()
        rig.compile(vm)

        rig.sessions.all.shouldBeEmpty()
        vm.guided.value shouldBe false
        vm.reading().calibration shouldBe true
        vm.reading().wpm shouldBe CalibrationText.WPM

        rig.go(vm)
        rig.frames(vm, FRAMES)
        val runner = vm.reading().runner
        // sin sesión no hay punto de guardado: el mismo runner sigue al volver, con todo su registro
        rig.send(vm, ReaderIntent.WentToBackground)
        vm.reading().runner shouldBeSameInstanceAs runner
        rig.send(vm, ReaderIntent.CameToForeground)
        rig.go(vm)
        rig.toEnd(vm)

        val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary
        summary.calibration shouldBe true
        summary.sessionId.shouldBeNull()
        summary.completed shouldBe true
        summary.wordsPresented shouldBe CalibrationText.WORDS
        rig.sessions.all.shouldBeEmpty()
        rig.sessions.blocks.shouldBeEmpty()
    }

    /**
     * Con el ahorro de batería avisa igual que una lectura (docs/timing-verification.md), pero el aviso sabe
     * que es la calibración: el de una lectura dice que la sesión cuenta como entrenamiento, y aquí no la hay.
     */
    @Test
    fun conElAhorroDeBateriaElAvisoPrevioEsElDeLaCalibracionYNoAbreSesion() = readerTest { rig ->
        rig.device = rig.device.copy(powerSaveActive = true)
        val vm = rig.viewModel()
        vm.startCalibration()
        rig.settle()
        rig.compile(vm)

        vm.uiState.value shouldBe ReaderUiState.Warnings(
            powerSaveActive = true,
            animationsDisabled = false,
            calibration = true,
        )
        rig.sessions.all.shouldBeEmpty()
        rig.send(vm, ReaderIntent.DismissWarnings)
        vm.reading().calibration shouldBe true
        vm.reading().phase shouldBe Phase.COUNTDOWN
    }

    @Test
    fun unAjusteCongeladoEnLaCalibracionLaVuelveAMedirEnLaMismaPalabraSinSesion() = readerTest { rig ->
        val vm = rig.viewModel()
        vm.startCalibration()
        rig.settle()
        rig.compile(vm)
        rig.go(vm)
        rig.frames(vm, FRAMES)
        val word = vm.reading().runner.currentWord
        word shouldBeGreaterThan 0

        rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.SetFontSize(LARGER_SP))
        rig.settings.current.fontSizeSp shouldBe LARGER_SP
        rig.compile(vm)

        vm.reading().calibration shouldBe true
        vm.reading().runner.currentWord shouldBe word
        vm.reading().wpm shouldBe CalibrationText.WPM
        rig.sessions.all.shouldBeEmpty()

        // y sigue: la cuenta atrás acaba y los fotogramas la mueven desde esa palabra
        rig.go(vm)
        vm.reading().phase shouldBe Phase.PRESENTING
        rig.frames(vm, FRAMES)
        vm.reading().runner.currentWord shouldBeGreaterThan word
    }

    private companion object {
        const val FRAMES = 60
        const val LARGER_SP = 40f
    }
}
