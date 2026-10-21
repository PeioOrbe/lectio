package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.LoadHints
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La pantalla de grabación (G807 y G817), en oscuro y en la tableta.
 *
 * **Sin recuento** (maqueta «Grabando sin PC»): enviando a un PC que no analiza, sin enlace con el aviso de atrás, con
 * cortes, sin espacio en el PC pasada la hora, con un fallo de la cámara, parando, antes del primer fotograma y con la
 * letra al 200 % (docs/07 §10). El sitio del recuento dice por qué no lo hay.
 *
 * **En vivo** (capa D): esperando la primera serie; en serie con la carga leída, por confirmar y de dominadas sin peso
 * (maqueta «En serie, B»); en el descanso, con las completas medidas y con las reps sin confirmar y la carga sin medir
 * (maqueta «Entre series, A»); las tres dudas, con «Otra» abierto en las reps y en la carga (maqueta «La duda»);
 * «Corregir esta serie»; y el descanso y la duda con la letra al 200 %.
 *
 * **La carga por el grosor** (capa C2a): el descanso de una serie con la carga arrastrada, la duda de la carga con
 * «también posible» y «como en la serie 2», y la de dos series, «Series 2 y 3».
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecordingScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun enviandoAUnPcQueNoAnaliza() {
        capture("recording_sending", sending())
    }

    @Test
    fun sinEnlaceYDespuesDeTocarAtras() {
        capture(
            "recording_offline_back_hint",
            sending().copy(link = LiveLinkState.OFFLINE, backHint = true, panel = LivePanel.NoCount(false)),
        )
    }

    @Test
    fun conCortesDelEnlace() {
        capture(
            "recording_dropping",
            sending().copy(link = LiveLinkState.DROPPING, liveGapCount = 2, panel = LivePanel.NoCount(false)),
        )
    }

    @Test
    fun elPcSinEspacioPasadaLaHora() {
        capture(
            "recording_storage_full",
            sending().copy(
                link = LiveLinkState.PC_STORAGE_FULL,
                liveGapCount = 1,
                elapsedMicros = (3_600L + 2 * 60 + 3) * SECOND,
                panel = LivePanel.NoCount(false),
            ),
        )
    }

    @Test
    fun laCamaraFallaYSePara() {
        capture("recording_camera_failure", sending().copy(failure = CaptureFailure.Camera, stopping = true))
    }

    @Test
    fun parando() {
        capture("recording_stopping", sending().copy(stopping = true))
    }

    @Test
    fun antesDelPrimerFotograma() {
        capture("recording_not_started", sending().copy(elapsedMicros = null))
    }

    @Test
    fun conLetraGrande() {
        capture("recording_large_font", sending().copy(backHint = true), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    fun esperandoLaPrimeraSerie() {
        capture("recording_waiting", sending().copy(panel = LivePanel.Waiting))
    }

    @Test
    fun enSerieConLaCargaLeida() {
        capture("recording_in_set", inSet())
    }

    @Test
    fun enSerieConLaCargaYElEjercicioPorConfirmar() {
        capture(
            "recording_in_set_to_confirm",
            inSet(
                exercise = ExerciseView(StrengthExercise.BENCH_PRESS, unconfirmed = true),
                load = LoadView.ToConfirm(seenKg = 70.0),
            ),
        )
    }

    @Test
    fun enSerieDeDominadasSinPesoCorporal() {
        capture(
            "recording_in_set_pull_ups",
            inSet(exercise = ExerciseView(StrengthExercise.PULL_UP, false), reps = 6, load = LoadView.BodyWeight(null)),
        )
    }

    @Test
    fun enElDescansoConLasCompletas() {
        capture("recording_rest", rest())
    }

    @Test
    fun enElDescansoConLasRepsSinConfirmarYElEnlaceCortado() {
        capture(
            "recording_rest_unconfirmed",
            rest(
                set = SetView(
                    number = 3,
                    exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
                    reps = 5,
                    repsUnconfirmed = true,
                    fullRange = null,
                    load = LoadView.Unmeasured,
                ),
            ).copy(link = LiveLinkState.DROPPING, liveGapCount = 1),
        )
    }

    @Test
    fun laDudaDeLasReps() {
        capture("recording_doubt_reps", asking(repsDoubt()))
    }

    @Test
    fun laDudaDeLaCargaEnUnaSesionPocoFiable() {
        capture("recording_doubt_load", asking(loadDoubt()))
    }

    @Test
    fun laDudaDelEjercicio() {
        val doubt = Question.Doubt(
            doubtId = "d",
            number = 7,
            exercise = null,
            kind = DoubtKind.EXERCISE,
            seen = Seen.Nothing,
            loadReasons = emptySet(),
            options = AnswerOptions.forDoubt(DoubtKind.EXERCISE, Seen.Nothing, CONFIG),
            picker = null,
            ordinal = 2,
            maxRestDoubts = CONFIG.maxRestDoubts,
            unreliable = false,
        )
        capture("recording_doubt_exercise", asking(doubt))
    }

    @Test
    fun otraEnLaDudaDeLasReps() {
        capture("recording_doubt_reps_other", asking(repsDoubt().copy(picker = Picker.Reps(5))))
    }

    @Test
    fun otraEnLaDudaDeLaCarga() {
        capture(
            "recording_doubt_load_other",
            asking(loadDoubt().copy(picker = Picker.Loads(LoadChoices.achievable(CONFIG), marked = 100.0))),
        )
    }

    @Test
    fun corregirEstaSerie() {
        capture("recording_correct", asking(correction(kind = null)))
    }

    @Test
    fun corregirElEjercicio() {
        capture(
            "recording_correct_exercise",
            asking(
                correction(
                    kind = DoubtKind.EXERCISE,
                    options = AnswerOptions.exercises(StrengthExercise.SQUAT, OptionMark.CURRENT),
                ),
            ),
        )
    }

    @Test
    fun elDescansoConLetraGrande() {
        capture("recording_rest_large_font", rest(), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    fun laDudaConLetraGrande() {
        capture("recording_doubt_large_font", asking(repsDoubt()), fontScale = LARGE_FONT_SCALE)
    }

    /**
     * El descanso de una serie con la carga arrastrada (capa C2a): los mismos discos que la serie de barra anterior,
     * según el PC. Mientras se graba, la vista en vivo no trae las demás series, así que no dice de qué número viene.
     */
    @Test
    fun elDescansoConLaCargaArrastrada() {
        capture(
            "recording_rest_carried",
            rest(
                set = SetView(
                    number = 2,
                    exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
                    reps = 5,
                    repsUnconfirmed = false,
                    fullRange = null,
                    load = LoadView.Carried(80.0, fromSetNumber = null),
                ),
            ),
        )
    }

    /**
     * La duda de la carga con las pistas del PC (capa C2a), la de la serie 3 de `guion-grosor.jsonl`: vio 60 kg con
     * poca seguridad, ve posible 50 —el mismo ancho—, y la serie 2 llevaba 80.
     */
    @Test
    fun laDudaDeLaCargaConLasPistasDelPc() {
        val hints = LoadHints(alternativesKg = listOf(50.0, 70.0), previousSetKg = 80.0, previousSetNumber = 2)
        capture("recording_doubt_load_hints", asking(hintedLoadDoubt(number = 3, hints = hints)))
    }

    /** La de la raíz de un tramo, que vale también para la serie que arrastra sus discos: «Series 2 y 3». */
    @Test
    fun laDudaDeLaCargaDeDosSeries() {
        val hints = LoadHints(alternativesKg = listOf(50.0), previousSetKg = null, previousSetNumber = 1)
        capture(
            "recording_doubt_load_sets",
            asking(hintedLoadDoubt(number = 2, hints = hints).copy(alsoForSetNumbers = listOf(3))),
        )
    }

    private fun sending() = RecordingUiState(
        elapsedMicros = (23L * 60 + 15) * SECOND,
        link = LiveLinkState.SENDING,
        panel = LivePanel.NoCount(pcConnected = true),
    )

    private fun inSet(
        exercise: ExerciseView = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
        reps: Int = 4,
        load: LoadView = LoadView.Read(100.0),
    ) = sending().copy(
        elapsedMicros = (18L * 60 + 42) * SECOND,
        panel = LivePanel.InSet(number = 3, exercise = exercise, reps = reps, load = load),
    )

    /** La maqueta «Entre series, A»: la cuarta serie, de dominadas, con 8 reps, 6 completas y el peso corporal. */
    private fun rest(
        set: SetView = SetView(
            number = 4,
            exercise = ExerciseView(StrengthExercise.PULL_UP, unconfirmed = false),
            reps = 8,
            repsUnconfirmed = false,
            fullRange = 6,
            load = LoadView.BodyWeight(72.5),
        ),
        question: Question? = null,
    ) = sending().copy(
        elapsedMicros = (24L * 60 + 10) * SECOND,
        panel = LivePanel.Rest(
            set = set,
            restMicros = 102 * SECOND,
            pauseMillis = CONFIG.setClosingPauseMillis,
            question = question,
        ),
    )

    private fun asking(question: Question) = rest(
        set = SetView(
            number = 3,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            reps = 5,
            repsUnconfirmed = true,
            fullRange = null,
            load = LoadView.Read(100.0),
        ),
        question = question,
    ).let { state ->
        state.copy(
            elapsedMicros = (21L * 60 + 30) * SECOND,
            panel = (state.panel as LivePanel.Rest).copy(restMicros = 35 * SECOND),
        )
    }

    /** La maqueta «La duda», en las reps: el PC contó 5, con poca seguridad; la primera de tres. */
    private fun repsDoubt() = Question.Doubt(
        doubtId = "d",
        number = 3,
        exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
        kind = DoubtKind.REPS,
        seen = Seen.Reps(5),
        loadReasons = emptySet(),
        options = AnswerOptions.forDoubt(DoubtKind.REPS, Seen.Reps(5), CONFIG),
        picker = null,
        ordinal = 1,
        maxRestDoubts = CONFIG.maxRestDoubts,
        unreliable = false,
    )

    /** La de la carga: el PC vio 100 kg con un lado sin leer; la tercera, en una sesión ya poco fiable. */
    private fun loadDoubt() = Question.Doubt(
        doubtId = "d",
        number = 3,
        exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
        kind = DoubtKind.LOAD,
        seen = Seen.Load(100.0),
        loadReasons = setOf(LoadDoubt.SIDE_UNREADABLE),
        options = AnswerOptions.forDoubt(DoubtKind.LOAD, Seen.Load(100.0), CONFIG),
        picker = null,
        ordinal = 3,
        maxRestDoubts = CONFIG.maxRestDoubts,
        unreliable = true,
    )

    /** Una duda de la carga de la serie [number]: el PC vio 60 kg con poca seguridad, con sus pistas ([hints]). */
    private fun hintedLoadDoubt(
        number: Int,
        hints: LoadHints,
    ) = Question.Doubt(
        doubtId = "d",
        number = number,
        exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
        kind = DoubtKind.LOAD,
        seen = Seen.Load(60.0),
        loadReasons = setOf(LoadDoubt.LOW_CONFIDENCE),
        options = AnswerOptions.forDoubt(DoubtKind.LOAD, Seen.Load(60.0), CONFIG, hints),
        picker = null,
        ordinal = 1,
        maxRestDoubts = CONFIG.maxRestDoubts,
        unreliable = false,
        loadHints = hints,
    )

    private fun correction(
        kind: DoubtKind?,
        options: List<AnswerOption> = emptyList(),
    ) = Question.Correction(
        setId = "s",
        number = 3,
        exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
        kinds = listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD),
        kind = kind,
        options = options,
        picker = null,
    )

    private fun capture(
        name: String,
        state: RecordingUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) { RecordingScreen(state = state, onIntent = {}) }
    }
}
