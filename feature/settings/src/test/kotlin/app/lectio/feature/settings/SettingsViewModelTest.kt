package app.lectio.feature.settings

import app.lectio.core.model.ChunkSizeLimits
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SettingsRepository
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * El instante que el ViewModel guardaría: con un reloj fijo, lo que se comprueba es **qué** se escribe y
 * no que el reloj avance.
 */
private val NOW: Instant = Instant.parse("2026-09-25T10:15:30Z")

private fun viewModel(settings: SettingsRepository) = SettingsViewModel(settings, Clock.fixed(NOW, ZoneOffset.UTC))

/**
 * La sección de Entrenamiento (docs/07 §9): el tamaño del trozo (docs/10 §68d), la sesión que
 * «Entrenar» ofrece primero y la distancia a la pantalla (fase 6) se guardan coherentes, y «Restaurar»
 * devuelve todo lo que la sección enseña sin tocar el resto. De la fase 7, las sondas diferidas, que no
 * son un ajuste suelto: el interruptor deja escrito quién las apagó y desde cuándo cuentan las omisiones
 * de docs/10 §96d.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "el mínimo del trozo se guarda tal cual mientras quepa por debajo del máximo" {
        val settings = FakeSettings()
        viewModel(settings).onIntent(SettingsIntent.Change { it.copy(chunkMinWords = 300) })
        settings.current.chunkMinWords shouldBe 300
        settings.current.chunkMaxWords shouldBe UserPreferences().chunkMaxWords
    }

    "un mínimo por encima del máximo no se guarda: el máximo sube para dejar la separación mínima" {
        val settings = FakeSettings()
        viewModel(settings).onIntent(SettingsIntent.Change { it.copy(chunkMinWords = 1_200) })
        settings.current.chunkMinWords shouldBe 1_200
        settings.current.chunkMaxWords shouldBeGreaterThanOrEqual 1_200 + ChunkSizeLimits.MIN_SPAN
    }

    "«Restaurar» en Entrenamiento devuelve el tamaño del trozo y deja los demás ajustes como estaban" {
        val settings = FakeSettings(UserPreferences(chunkMinWords = 900, chunkMaxWords = 1_500, defaultWpm = 425))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        val defaults = UserPreferences()
        settings.current.chunkMinWords shouldBe defaults.chunkMinWords
        settings.current.chunkMaxWords shouldBe defaults.chunkMaxWords
        settings.current.defaultWpm shouldBe 425
    }

    "«Restaurar» en Entrenamiento devuelve todo lo que la sección enseña, no solo el trozo (docs/07 §9)" {
        val touched = UserPreferences(
            chunkMinWords = 900,
            chunkMaxWords = 1_500,
            scoreFormulaId = "thresholded_v1",
            questionsPerBlock = 8,
            confidenceRatingEnabled = false,
            defaultSessionKind = SessionPlanKind.SHORT,
            eyeDistanceCm = 42,
            defaultWpm = 425,
        )
        val settings = FakeSettings(touched)
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        val defaults = UserPreferences()
        settings.current shouldBe defaults.copy(defaultWpm = 425)
        withClue("la distancia vuelve a «sin introducir», que es su valor por defecto: no hay una inventada") {
            settings.current.eyeDistanceCm shouldBe EyeDistanceLimits.NOT_ENTERED
        }
    }

    "la sesión que «Entrenar» ofrece primero se guarda, y solo puede ser la completa o la corta" {
        val settings = FakeSettings()
        val viewModel = viewModel(settings)
        viewModel.onIntent(SettingsIntent.Change { it.copy(defaultSessionKind = SessionPlanKind.SHORT) })
        settings.current.defaultSessionKind shouldBe SessionPlanKind.SHORT
        viewModel.onIntent(SettingsIntent.Change { it.copy(defaultSessionKind = SessionPlanKind.BASELINE) })
        settings.current.defaultSessionKind shouldBe UserPreferences().defaultSessionKind
    }

    "la distancia a la pantalla se guarda acotada a 20–80 cm, y 0 es «sin introducir»" {
        val settings = FakeSettings()
        val viewModel = viewModel(settings)
        viewModel.onIntent(SettingsIntent.Change { it.copy(eyeDistanceCm = 38) })
        settings.current.eyeDistanceCm shouldBe 38
        viewModel.onIntent(SettingsIntent.Change { it.copy(eyeDistanceCm = 200) })
        settings.current.eyeDistanceCm shouldBe EyeDistanceLimits.MAX_CM
        viewModel.onIntent(SettingsIntent.Change { it.copy(eyeDistanceCm = EyeDistanceLimits.NOT_ENTERED) })
        settings.current.eyeDistanceCm shouldBe EyeDistanceLimits.NOT_ENTERED
    }

    // Fase 7 (docs/10 §96d): el apagado automático tiene que ser reversible y la constancia, veraz.
    "encender las sondas borra la constancia del apagado automático y reinicia el recuento" {
        val settings = FakeSettings(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T07:00:00Z"),
            ),
        )
        viewModel(settings).onIntent(SettingsIntent.SetDeferredRetention(enabled = true))
        settings.current.deferredRetentionEnabled shouldBe true
        settings.current.deferredRetentionAutoDisabledAt shouldBe null
        withClue("sin reiniciar el recuento, las tres omisiones de antes las volverían a apagar") {
            settings.current.deferredRetentionSkipsCountedFrom shouldBe NOW
        }
    }

    "apagarlas a mano no deja dicho que las apagó la aplicación, y no perdona omisiones" {
        val settings = FakeSettings()
        viewModel(settings).onIntent(SettingsIntent.SetDeferredRetention(enabled = false))
        settings.current.deferredRetentionEnabled shouldBe false
        settings.current.deferredRetentionAutoDisabledAt shouldBe null
        settings.current.deferredRetentionSkipsCountedFrom shouldBe null
    }

    "una hora de aviso imposible no se guarda: queda sin aviso" {
        val settings = FakeSettings()
        val viewModel = viewModel(settings)
        viewModel.onIntent(SettingsIntent.Change { it.copy(deferredRetentionNotificationHour = 9) })
        settings.current.deferredRetentionNotificationHour shouldBe 9
        viewModel.onIntent(SettingsIntent.Change { it.copy(deferredRetentionNotificationHour = 24) })
        settings.current.deferredRetentionNotificationHour shouldBe null
    }

    "«Restaurar» en Entrenamiento deja las sondas encendidas, sin aviso y sin constancia de la app" {
        val settings = FakeSettings(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionNotificationHour = 21,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T07:00:00Z"),
            ),
        )
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        settings.current.deferredRetentionEnabled shouldBe true
        settings.current.deferredRetentionNotificationHour shouldBe null
        settings.current.deferredRetentionAutoDisabledAt shouldBe null
        settings.current.deferredRetentionSkipsCountedFrom shouldBe NOW
    }

    "«Restaurar» con las sondas ya encendidas no mueve el «cuenta desde»" {
        val countedFrom = Instant.parse("2026-09-01T00:00:00Z")
        val settings = FakeSettings(UserPreferences(deferredRetentionSkipsCountedFrom = countedFrom))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.TRAINING))
        settings.current.deferredRetentionSkipsCountedFrom shouldBe countedFrom
    }

    "«Restaurar» en otra sección no toca el tamaño del trozo" {
        val settings = FakeSettings(UserPreferences(chunkMinWords = 900, chunkMaxWords = 1_500))
        viewModel(settings).onIntent(SettingsIntent.Reset(SettingsSection.SPEED))
        settings.current.chunkMinWords shouldBe 900
        settings.current.chunkMaxWords shouldBe 1_500
    }
}) {
    private class FakeSettings(initial: UserPreferences = UserPreferences()) : SettingsRepository {
        private val state = MutableStateFlow(initial)

        override val preferences: Flow<UserPreferences> = state

        val current: UserPreferences get() = state.value

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
            state.value = transform(state.value)
        }
    }
}
