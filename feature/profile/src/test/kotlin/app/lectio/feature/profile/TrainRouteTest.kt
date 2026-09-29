package app.lectio.feature.profile

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.PlanTrainingSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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
 * Lo que el test ve de cada petición son las lecturas del perfil (`ProfileRepository.get`): dos por
 * plan, la racha de fatiga que elige la sesión y el nivel vigente que la planifica. Como el perfil no
 * existe, el plan falla justo después y no llega a la sugerencia. Los demás puertos fallan si alguien los
 * llama.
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
                    onStartSession = {},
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
        profiles.requests shouldBe PER_PLAN

        // volver de verdad —de la fatiga sin guardar, de la sesión— vuelve a planificar
        compose.runOnIdle { owner.move(Lifecycle.State.STARTED) }
        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        profiles.requests shouldBe 2 * PER_PLAN
    }

    /**
     * «Empezar» avisa a la navegación una vez, con el id de la sesión, y la ruta lo da por recogido: al volver
     * a componerse —se vuelve de la sesión a «Entrenar», con el mismo ViewModel— no la abre otra vez.
     */
    @Test
    @Config(qualifiers = "es-rES")
    fun empezarVaALaSesionUnaSolaVezAunqueLaRutaSeVuelvaAComponer() {
        val viewModel = TrainRig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT)).viewModel()
        val started = mutableListOf<String>()
        var shown by mutableStateOf(true)
        compose.setContent {
            if (shown) {
                TrainRoute(
                    onStartSession = { started += it },
                    onOpenLibrary = {},
                    onImportFile = {},
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Empezar").performScrollTo().performClick()
        compose.waitForIdle()
        started shouldContainExactly listOf("sesion")

        // se va a la sesión y se vuelve: la ruta sale de la composición y vuelve a entrar
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
        withClue("volver a «Entrenar» no vuelve a abrir la sesión ya abierta") {
            started shouldContainExactly listOf("sesion")
        }
    }

    /** «Entrenar» con los casos de uso de verdad sobre los puertos de mentira. */
    private fun trainViewModel(profiles: ProfileRepository): TrainViewModel {
        // no hay pendientes: el barrido de antes de leer la racha no encuentra ninguna
        val sessions = object : SessionRepository by untouched<SessionRepository>() {
            override suspend fun closedWithoutOutcome(): List<SessionRecord> = emptyList()
        }
        val settings = object : SettingsRepository {
            override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())

            override suspend fun update(transform: (UserPreferences) -> UserPreferences) = error("no se escribe")
        }
        val clock = Clock.fixed(Instant.parse("2026-09-21T09:00:00Z"), ZoneOffset.UTC)
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), untouched<AdaptiveRepository>(), untouched<FatigueRepository>(),
            untouched<LevelRepository>(), profiles, settings, clock, IdSource { "id" },
        )
        val pending = ApplyPendingOutcomes(sessions, apply)
        val texts = untouched<TextRepository>()
        return TrainViewModel(
            plan = PlanTrainingSession(
                texts,
                sessions,
                settings,
                // sin experimentos: la ruta no mide la reserva de una plaza, y el parámetro ya no tiene
                // valor por defecto, así que decir «ninguno» es una decisión y se escribe
                PlanProgramSession(texts, sessions, profiles, experiments = null),
                SuggestedStart(untouched<AdaptiveRepository>(), settings, pending),
                SpanishProfile(),
                SeedSource { 1L },
            ),
            startSession = StartTrainingSession(sessions, clock, IdSource { "sesion" }),
            settings = settings,
            profiles = profiles,
            applyPending = pending,
        )
    }

    private companion object {
        /** La racha de fatiga y el nivel vigente: el perfil se lee dos veces por plan. */
        const val PER_PLAN = 2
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
