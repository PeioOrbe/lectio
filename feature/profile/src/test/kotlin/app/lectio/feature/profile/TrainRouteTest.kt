package app.lectio.feature.profile

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cuándo «Entrenar» vuelve a pedir el plan (KDoc de [TrainRoute]): al pasar a `RESUMED`, y no al
 * componerse. Pedirlo barre las sesiones pendientes (`SuggestedStart`), y la vista previa del atrás
 * predictivo compone la pantalla en `STARTED` con el cuestionario del programa todavía encima: un
 * barrido entonces aplicaría esa sesión sin su comprensión.
 *
 * Lo que el test ve de cada petición es la primera consulta del plan, el nivel vigente del perfil
 * (`ProfileRepository.get`); como el perfil no existe, el plan falla justo después y no llega a la
 * sugerencia. Los demás puertos fallan si alguien los llama.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrainRouteTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laVistaPreviaNoPideElPlanYCadaVueltaAPrimerPlanoSi() {
        val profiles = CountingProfiles()
        val owner = TestLifecycleOwner(Lifecycle.State.STARTED)
        val viewModel = trainViewModel(profiles)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                TrainRoute(
                    onStart = { _, _, _ -> },
                    onOpenLibrary = {},
                    onImportFile = {},
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()
        withClue("compuesta en STARTED, como la vista previa del atrás predictivo: no se planifica ni se barre") {
            profiles.requests shouldBe 0
        }

        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        profiles.requests shouldBe 1

        // volver de verdad —de la fatiga sin guardar, del lector— vuelve a planificar
        compose.runOnIdle { owner.move(Lifecycle.State.STARTED) }
        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        profiles.requests shouldBe 2
    }

    /** «Entrenar» con los casos de uso de verdad sobre los puertos de mentira. */
    private fun trainViewModel(profiles: ProfileRepository): TrainViewModel {
        val sessions = untouched<SessionRepository>()
        val settings = untouched<SettingsRepository>()
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), untouched<AdaptiveRepository>(), untouched<FatigueRepository>(),
            untouched<LevelRepository>(), profiles, settings,
            Clock.fixed(Instant.parse("2026-09-21T09:00:00Z"), ZoneOffset.UTC), IdSource { "id" },
        )
        val pending = ApplyPendingOutcomes(sessions, apply)
        return TrainViewModel(
            plan = PlanProgramSession(untouched<TextRepository>(), sessions, profiles),
            suggestedStart = SuggestedStart(untouched<AdaptiveRepository>(), settings, pending),
            settings = settings,
        )
    }
}

/** Un perfil que no existe y que cuenta cuántas veces se pide: una por plan. */
private class CountingProfiles : ProfileRepository by untouched<ProfileRepository>() {
    var requests = 0
        private set

    override suspend fun get(id: String): UserProfileRecord? {
        requests++
        return null
    }
}

/** El ciclo de vida que la vista previa del atrás predictivo da al destino de debajo, movido a mano. */
private class TestLifecycleOwner(initial: Lifecycle.State) : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply { currentState = initial }
    override val lifecycle: Lifecycle get() = registry

    fun move(state: Lifecycle.State) {
        registry.currentState = state
    }
}

/** Un puerto que «Entrenar» no debería tocar aquí: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el test no lo espera") } as T
