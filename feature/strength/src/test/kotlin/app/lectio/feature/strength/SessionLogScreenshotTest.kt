package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.domain.strength.LiveDoubt
import app.lectio.engine.strength.SessionLog
import app.lectio.engine.strength.SessionRecords
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El registro de una sesión (capa E, G825; maqueta «Registro»), en la tableta, **armado por el motor** con
 * `SessionLog.of` sobre las filas de la maqueta: el definitivo con sus nueve series, sus orígenes, lo atenuado y sus
 * clips; «Ver clip» pidiéndose, sin PC y abierto; «Corregir esta serie» eligiendo qué y con las reps; uno provisional y
 * poco fiable con lo que la maqueta no enseñaba; uno sin analizar; uno que no está y uno que no se puede armar; con
 * la letra al 200 %; y, desde la capa C, uno con preguntas que quedan y contestando una; y desde la C2a, «Las cargas de
 * esta sesión» con su cuenta. El vídeo del clip es una caja vacía: Robolectric no reproduce nada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionLogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elRegistroDeLaMaqueta() {
        capture("log_definitive", ready())
    }

    @Test
    fun pidiendoElClip() {
        capture("log_clip_fetching", ready().copy(clip = ClipState.Fetching(mockupSet(0).id)))
    }

    @Test
    fun elPcNoResponde() {
        val problem = ClipState.Problem(mockupSet(1).id, ClipProblem.PC_UNREACHABLE)
        capture("log_clip_unreachable", ready().copy(clip = problem))
    }

    @Test
    fun elClipAbierto() {
        val set = mockupSet(2)
        val label = SetLabel(number = 3, exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false))
        capture("log_clip_showing", ready().copy(clip = ClipState.Showing(set.id, label, File("clip.mp4"))))
    }

    @Test
    fun corregirEstaSerieEligiendoQue() {
        capture("log_correcting", ready().copy(question = correction(2, kind = null)))
    }

    @Test
    fun corregirLasRepsDeUnaSerie() {
        val question = correction(5, kind = DoubtKind.REPS)
        capture("log_correcting_reps", ready().copy(question = question, answerFailed = true))
    }

    @Test
    fun provisionalYPocoFiable() {
        capture("log_provisional", SessionLogUiState(LogContent.Ready(logView(provisionalLog()))))
    }

    @Test
    fun sinAnalizar() {
        val session = logSession(registry = StrengthRegistryState.PROVISIONAL, analyzerId = null)
        val log = SessionLog.of(SessionRecords(session, emptyList(), emptyList()), emptyList(), emptyList())
        capture("log_not_analyzed", SessionLogUiState(LogContent.Ready(logView(log))))
    }

    /** Definitiva y sin ninguna serie: no se ordena, y lo que queda de ella es su grabación, en la tableta (L1-3). */
    @Test
    fun definitivaSinNingunaSerie() {
        val log = SessionLog.of(SessionRecords(logSession(), emptyList(), emptyList()), emptyList(), emptyList())
        capture("log_definitive_no_sets", SessionLogUiState(LogContent.Ready(logView(log))))
    }

    @Test
    fun queNoEsta() {
        capture("log_not_found", SessionLogUiState(LogContent.NotFound))
    }

    @Test
    fun queNoSePuedeArmar() {
        capture("log_unreadable", SessionLogUiState(LogContent.Unreadable))
    }

    /** La analizó un detector todavía sin calibrar (capa C1): provisional, y por qué; sus series, sin atenuar. */
    @Test
    fun deUnDetectorSinCalibrar() {
        val session = logSession(
            registry = StrengthRegistryState.PROVISIONAL,
            analyzerId = "uncalibrated/fuerza-0.1.0+rtmpose-m-body7-256x192-e48f03d0",
        )
        val view = logView(provisionalLog()).copy(uncalibrated = true)
        withClue("lo dice el analizador de la fila") {
            logView(SessionLog.of(SessionRecords(session, emptyList(), emptyList()), emptyList(), emptyList()))
                .uncalibrated shouldBe true
            logView(provisionalLog()).uncalibrated shouldBe false
        }
        capture("log_uncalibrated", SessionLogUiState(LogContent.Ready(view)))
    }

    /** Con preguntas que quedan —las de la pasada del fichero, capa C—: cuántas, por qué aquí y «Contestarlas». */
    @Test
    fun conPreguntasQueQuedan() {
        capture("log_pending_questions", SessionLogUiState(LogContent.Ready(logView(provisionalLog())), pending = 2))
    }

    /**
     * Contestando una de las que quedan con la pregunta y los botones de «Sesión terminada»: la de una serie que la
     * pasada del fichero no encontró en el mismo instante, que vuelve a preguntar lo que se contestó en el descanso.
     */
    @Test
    fun contestandoUnaQueQueda() {
        val set = mockupSet(5)
        val again = StrengthDoubtRecord(
            id = "otra-vez",
            sessionId = set.sessionId,
            setId = set.id,
            setStartMicros = set.startMicros,
            kind = DoubtKind.REPS,
            raisedBy = DoubtRaisedBy.DETECTOR,
            moment = DoubtMoment.END,
            confidence = 0.95,
            detected = StrengthDoubtValues.encodeReps(set.repCount),
            answer = null,
            outcome = DoubtOutcome.PENDING,
            askedAt = null,
            answeredAt = null,
            reaskOf = "la-del-descanso",
        )
        val doubt = LivePanels.doubt(LiveDoubt(again, emptySet(), null), set, CONFIG, unreliable = false, other = null)
        capture("log_answering_pending", ready().copy(pending = 2, doubt = doubt))
    }

    /**
     * Las reps de dos series desplegadas (la C2, segunda entrega): la segunda de sentadilla, con «arriba 4 de 5» y
     * abajo sin medir, y la primera de dominadas, con sus seis completas y las dos que no llegaron arriba, sin
     * velocidad ni recorrido porque la maqueta no los trae.
     */
    @Test
    fun conLasRepsDesplegadas() {
        capture("log_reps_expanded", ready().copy(expanded = setOf(mockupSet(1).id, mockupSet(6).id)))
    }

    @Test
    fun conLetraGrande() {
        capture("log_large_font", ready(), fontScale = LARGE_FONT_SCALE)
    }

    /**
     * «Las cargas de esta sesión» (capa C2a), armada por [LoadReviews] sobre el registro de la maqueta —cinco cargas
     * leídas y una sin medir, con «Poner la carga»—, con la cuenta del motor encima (`SessionLog.loadAudit`): cinco
     * que el detector dio por seguras, ninguna revisada todavía.
     */
    @Test
    fun lasCargasDeEstaSesion() {
        val log = mockupLog()
        capture("log_review", ready().copy(review = LoadReviews.of(log), audit = log.loadAudit))
    }

    private fun ready() = SessionLogUiState(LogContent.Ready(logView(mockupLog())))

    /** «Corregir esta serie» de la serie [index] de la maqueta, con [kind] elegido o por elegir. */
    private fun correction(
        index: Int,
        kind: DoubtKind?,
    ): Question.Correction {
        val set = mockupSet(index)
        return LivePanels.correction(set, Overlay.Correction(set.id, kind, reps = set.repCount), CONFIG)
    }

    private fun capture(
        name: String,
        state: SessionLogUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) {
            SessionLogScreen(state = state, onIntent = {}, player = { _, _ -> })
        }
    }
}
