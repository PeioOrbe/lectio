package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.DrillRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El resumen y la fatiga cuando la sesión no se puede leer (docs/07 §8): una lectura que falla no
 * se lleva el proceso, y una sesión que no aparece no deja la pantalla cargando para siempre. En
 * los dos casos se dice, y el registro lleva la excepción.
 *
 * Con Robolectric porque lo que se comprueba incluye el registro (`android.util.Log`). Los puertos
 * que la carga no llega a tocar fallan si alguien los llama ([untouched]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SessionLoadFailureTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun elResumenDiceQueNoSePudoSiLaLecturaDeLaSesionFalla() = runTest(dispatcher) {
        val summary = adjustment(UnreadableSessions(broken = true))
        advanceUntilIdle()

        summary.state.value shouldBe AdjustmentUiState.Failed(blockedByEarlier = false)
        warning().throwable.message shouldContain "la base no abre"
    }

    @Test
    fun elResumenDiceQueNoSePudoSiLaSesionNoAparece() = runTest(dispatcher) {
        val summary = adjustment(UnreadableSessions(broken = false))
        advanceUntilIdle()

        withClue("sin sesión no hay resumen: ni cargando para siempre ni un resumen vacío") {
            summary.state.value shouldBe AdjustmentUiState.Failed(blockedByEarlier = false)
        }
        warning().msg shouldContain SESSION
    }

    @Test
    fun laFatigaDiceQueNoSePudoSiLaLecturaDeLaSesionFalla() = runTest(dispatcher) {
        val form = fatigue(UnreadableSessions(broken = true))
        advanceUntilIdle()

        form.state.value shouldBe FatigueUiState.Failed
        warning().throwable.message shouldContain "la base no abre"
    }

    @Test
    fun laFatigaDiceQueNoSePudoSiLaSesionNoAparece() = runTest(dispatcher) {
        val form = fatigue(UnreadableSessions(broken = false))
        advanceUntilIdle()

        form.state.value shouldBe FatigueUiState.Failed
        warning().msg shouldContain SESSION
    }

    private fun warning(): ShadowLog.LogItem = ShadowLog.getLogsForTag(TAG).single { it.type == Log.WARN }

    private fun adjustment(sessions: SessionRepository): AdjustmentViewModel {
        val profiles = untouched<ProfileRepository>()
        val levels = untouched<LevelRepository>()
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), untouched<AdaptiveRepository>(), untouched<FatigueRepository>(),
            levels, profiles, untouched<SettingsRepository>(), CLOCK, IdSource { "id" },
        )
        return AdjustmentViewModel(
            savedState = SavedStateHandle(mapOf("sessionId" to SESSION)),
            sessions = sessions,
            texts = untouched<TextRepository>(),
            adaptive = untouched<AdaptiveRepository>(),
            fatigue = untouched<FatigueRepository>(),
            pending = ApplyPendingOutcomes(sessions, apply),
            changeLevel = ChangeCurrentLevel(levels, profiles),
            drills = untouched<DrillRepository>(),
            questions = untouched<QuestionRepository>(),
            // Un doble de verdad y no un `untouched`: el resumen consulta las sondas vencidas para el pie
            // de la pantalla, y un puerto que falla dejaría **dos** avisos en el registro, así que
            // `warning()` —que exige uno solo— dejaría de comprobar lo que dice comprobar.
            probes = NoProbes(),
            clock = CLOCK,
        )
    }

    private fun fatigue(sessions: SessionRepository) = FatigueViewModel(
        savedState = SavedStateHandle(mapOf("sessionId" to SESSION)),
        sessions = sessions,
        fatigue = untouched<FatigueRepository>(),
        clock = CLOCK,
    )

    private companion object {
        const val TAG = "Lectio"
        const val SESSION = "s1"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-09-21T09:00:00Z"), ZoneOffset.UTC)
    }
}

/** La sesión que las dos pantallas buscan primero: o la base falla al leerla, o no está. */
private class UnreadableSessions(
    private val broken: Boolean,
) : SessionRepository by untouched<SessionRepository>() {
    override suspend fun get(id: String): SessionRecord? = if (broken) error("la base no abre") else null
}

/** Ninguna sonda de retención vencida: lo que falla en estos casos es la sesión, no el pie del resumen. */
private class NoProbes : RetentionRepository by untouched<RetentionRepository>() {
    override suspend fun due(now: Instant): List<RetentionProbeRecord> = emptyList()
}

/** Un puerto que la carga no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: la carga no llega a usarlo") } as T
