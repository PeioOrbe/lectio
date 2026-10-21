package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.UploadErrors
import app.lectio.engine.strength.LoadDoubt
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «Sesión terminada» (G807; maqueta «Al parar»), en oscuro y en la tableta: el PC la tiene entera por el directo o por
 * la subida; falta subirla y se está subiendo, con su barra; falta y el PC no responde; falta, paró la batería y la
 * última subida no cuadró; espera a que suba otra; perdida tras cerrarse mal; y una que no se pudo leer.
 *
 * En todas esas, sin análisis en vivo: «sin analizar» junto a la duración, que no lo hubo, y que la grabación se queda
 * en la tableta (contrato §4.3).
 *
 * **Con análisis en vivo** (capa D, G817): provisional, con preguntas del final y poco fiable, subiéndose (maqueta «Al
 * parar»); definitivo; del modo de prueba; una pregunta del final, contestándose; y con la letra al 200 %.
 *
 * Y lo de la revisión de la fase: una sin ningún fotograma (L2-8), una pendiente con el PC en modo de prueba (L4-2) y
 * una definitiva sin ninguna serie, cuya grabación se queda (L1-3).
 *
 * **«Las cargas de hoy»** (capa C2a): antes y después de «Están bien», y corrigiendo la carga de una serie de la que
 * cuelga otra arrastrada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoppedScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elPcLaTieneEnteraPorElDirecto() {
        capture("stopped_not_needed", StoppedUiState(ready(uploadState = StrengthUploadState.NOT_NEEDED)))
    }

    @Test
    fun elPcLaTieneEnteraPorLaSubida() {
        capture("stopped_done", StoppedUiState(ready(uploadState = StrengthUploadState.DONE)))
    }

    @Test
    fun faltaSubirlaYSeEstaSubiendo() {
        capture(
            "stopped_uploading",
            StoppedUiState(ready(liveGapCount = 4), UploadLine.Uploading(1_200_000_000, 3_400_000_000)),
        )
    }

    @Test
    fun faltaSubirlaYElPcNoResponde() {
        capture(
            "stopped_no_pc",
            StoppedUiState(ready(linkMode = StrengthLinkMode.OFFLINE), UploadLine.NoPc(PcState.Unreachable)),
        )
    }

    @Test
    fun laParoLaBateriaYLaUltimaSubidaNoCuadro() {
        capture(
            "stopped_battery_last_error",
            StoppedUiState(
                ready(endReason = StrengthEndReason.INTERRUPTED_BATTERY, lastError = UploadErrors.MISMATCH),
                UploadLine.Idle,
            ),
        )
    }

    @Test
    fun esperaASuTurno() {
        capture("stopped_queued", StoppedUiState(ready(), UploadLine.Queued))
    }

    @Test
    fun perdidaTrasCerrarseMal() {
        capture(
            "stopped_lost",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.LOST,
                    endReason = StrengthEndReason.INTERRUPTED_PROCESS,
                    durationMicros = null,
                    fileBytes = null,
                ),
            ),
        )
    }

    /** Con la letra del sistema al 200 % (doc. 07 §10): la barra de la subida y «Volver a Fuerza» siguen a mano. */
    @Test
    fun conLaLetraGrande() {
        capture(
            "stopped_large_font",
            StoppedUiState(ready(liveGapCount = 4), UploadLine.Uploading(1_200_000_000, 3_400_000_000)),
            fontScale = LARGE_FONT_SCALE,
        )
    }

    @Test
    fun enVivoProvisionalConPreguntasYPocoFiable() {
        capture("stopped_live_questions", liveQuestions())
    }

    @Test
    fun enVivoDefinitivo() {
        capture(
            "stopped_live_definitive",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.NOT_NEEDED,
                    live = analyzed(sets = 4, exercises = listOf(StrengthExercise.BENCH_PRESS)).copy(definitive = true),
                ),
            ),
        )
    }

    /**
     * Definitivo y con la grabación ya borrada de la tableta (capa E): la parada volvió definitiva y la pasada que la
     * sigue pidió los clips y la borró con esta pantalla abierta.
     */
    @Test
    fun enVivoDefinitivoYConLaGrabacionYaBorrada() {
        capture(
            "stopped_video_deleted",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.NOT_NEEDED,
                    live = analyzed(sets = 4, exercises = listOf(StrengthExercise.BENCH_PRESS)).copy(definitive = true),
                ).copy(videoDeleted = true),
            ),
        )
    }

    @Test
    fun enVivoDelModoDePrueba() {
        capture(
            "stopped_live_replay",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.NOT_NEEDED,
                    live = analyzed(sets = 2, exercises = listOf(StrengthExercise.SQUAT)).copy(replay = true),
                ),
            ),
        )
    }

    /**
     * Lo analizó en vivo un detector todavía sin calibrar (capa C1): el registro se queda provisional y la grabación no
     * se borra, y se dice por qué, en lugar de «algo no se pudo usar».
     */
    @Test
    fun enVivoConUnDetectorSinCalibrar() {
        capture(
            "stopped_live_uncalibrated",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.NOT_NEEDED,
                    live = analyzed(sets = 3, exercises = listOf(StrengthExercise.SQUAT)).copy(uncalibrated = true),
                ),
            ),
        )
    }

    @Test
    fun contestandoUnaDelFinal() {
        val question = Question.Doubt(
            doubtId = "d",
            number = 9,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            kind = DoubtKind.LOAD,
            seen = Seen.Nothing,
            loadReasons = setOf(LoadDoubt.NO_READING),
            options = AnswerOptions.forDoubt(DoubtKind.LOAD, Seen.Nothing, CONFIG),
            picker = null,
            ordinal = null,
            maxRestDoubts = CONFIG.maxRestDoubts,
            unreliable = true,
        )
        capture("stopped_answering", liveQuestions().copy(question = question, remaining = 2))
    }

    @Test
    fun enVivoConLetraGrande() {
        capture("stopped_live_large_font", liveQuestions(), fontScale = LARGE_FONT_SCALE)
    }

    /**
     * Sin ningún fotograma (L2-8): `NOT_NEEDED` con la duración nula, que no es que el PC la tenga, sino que no hay
     * grabación. La cámara no dio imagen antes del primer fotograma clave.
     */
    @Test
    fun noSeGraboNada() {
        capture(
            "stopped_nothing_recorded",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.NOT_NEEDED,
                    endReason = StrengthEndReason.INTERRUPTED_CAMERA,
                    linkMode = StrengthLinkMode.OFFLINE,
                    durationMicros = null,
                    fileBytes = null,
                ),
            ),
        )
    }

    /** Falta subirla y el PC que responde es el modo de prueba: no se le sube nada (L4-2). */
    @Test
    fun faltaSubirlaYElPcEsElModoDePrueba() {
        capture(
            "stopped_replay_pc",
            StoppedUiState(ready(linkMode = StrengthLinkMode.OFFLINE), UploadLine.NoPc(PcState.Replay)),
        )
    }

    /** Definitiva y sin ninguna serie: no se ordena, y la grabación se queda (L1-3). */
    @Test
    fun enVivoDefinitivoSinNingunaSerie() {
        capture(
            "stopped_live_definitive_no_sets",
            StoppedUiState(
                ready(
                    uploadState = StrengthUploadState.NOT_NEEDED,
                    live = analyzed(sets = 0, exercises = emptyList()).copy(definitive = true),
                ),
            ),
        )
    }

    @Test
    fun noSePudoLeer() {
        capture("stopped_missing", StoppedUiState(StoppedContent.Missing))
    }

    /**
     * «Las cargas de hoy» (capa C2a) tras `guion-grosor.jsonl`: la serie 1 leída en los discos, la 2 arrastrada de ella
     * sin preguntar y la 3 por confirmar, con «Poner la carga»; y «Están bien», que confirmaría la 1 y la 2.
     */
    @Test
    fun lasCargasDeHoy() {
        capture("stopped_review", reviewed(confirmed = false))
    }

    /**
     * Después de «Están bien»: la 1 pasa a «confirmado por ti», y la 2, que sigue arrastrada —confirmarla no le cambia
     * el origen—, lo dice al lado de «los mismos discos que en la serie 1». Ya no queda nada que confirmar.
     */
    @Test
    fun lasCargasDeHoyDespuesDeEstanBien() {
        capture("stopped_review_confirmed", reviewed(confirmed = true))
    }

    /** «Corregir» la serie 1: el selector de cargas, y que con ella cambia la 2, que llevaba los mismos discos. */
    @Test
    fun corrigiendoLaCargaDeLaQueCuelgaOtra() {
        val correction = Question.Correction(
            setId = "s1",
            number = 1,
            exercise = SQUAT,
            kinds = listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD),
            kind = DoubtKind.LOAD,
            options = emptyList(),
            picker = Picker.Loads(LoadChoices.achievable(CONFIG), marked = 80.0),
            carriedNumbers = listOf(2),
        )
        capture("stopped_review_fix", reviewed(confirmed = true).copy(correction = correction))
    }

    /** La sesión de `guion-grosor.jsonl` al parar, con «Las cargas de hoy» antes o después de «Están bien». */
    private fun reviewed(confirmed: Boolean): StoppedUiState {
        val rows = listOf(
            ReviewRow(
                setId = "s1",
                number = 1,
                exercise = SQUAT,
                load = if (confirmed) LoadView.Confirmed(80.0) else LoadView.Read(80.0),
                confirmedByYou = confirmed,
            ),
            ReviewRow("s2", 2, SQUAT, LoadView.Carried(80.0, fromSetNumber = 1), confirmedByYou = confirmed),
            ReviewRow("s3", 3, SQUAT, LoadView.ToConfirm(seenKg = null), confirmedByYou = false),
        )
        val live = analyzed(sets = 3, exercises = listOf(StrengthExercise.SQUAT)).copy(pending = 1)
        return StoppedUiState(
            ready(uploadState = StrengthUploadState.NOT_NEEDED, live = live),
            review = LoadReview(rows, confirmable = if (confirmed) emptyList() else listOf("s1", "s2")),
        )
    }

    /** La maqueta «Al parar»: 9 series de tres ejercicios, provisional por los cortes, 2 preguntas y poco fiable. */
    private fun liveQuestions() = StoppedUiState(
        ready(
            liveGapCount = 1,
            live = analyzed(
                sets = 9,
                exercises = listOf(StrengthExercise.SQUAT, StrengthExercise.BENCH_PRESS, StrengthExercise.PULL_UP),
            ).copy(unreliable = true, pending = 2),
        ),
        UploadLine.Uploading(1_200_000_000, 3_400_000_000),
    )

    private fun analyzed(
        sets: Int,
        exercises: List<StrengthExercise>,
    ) = NOT_ANALYZED.copy(analyzed = true, sets = sets, allSets = sets, exercises = exercises)

    @Suppress("LongParameterList") // cada parte de la sesión con su nombre; cada captura pone solo las suyas
    private fun ready(
        uploadState: StrengthUploadState = StrengthUploadState.PENDING,
        endReason: StrengthEndReason = StrengthEndReason.USER_STOPPED,
        linkMode: StrengthLinkMode = StrengthLinkMode.LIVE,
        liveGapCount: Int = 0,
        lastError: String? = null,
        durationMicros: Long? = 2_460_000_000L,
        fileBytes: Long? = 3_400_000_000L,
        live: LiveSummary = NOT_ANALYZED,
    ) = StoppedContent.Ready(
        durationMicros = durationMicros,
        endReason = endReason,
        linkMode = linkMode,
        liveGapCount = liveGapCount,
        uploadState = uploadState,
        lastError = lastError,
        fileBytes = fileBytes,
        live = live,
    )

    private fun capture(
        name: String,
        state: StoppedUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) { StoppedScreen(state = state, onIntent = {}) }
    }

    private companion object {
        val SQUAT = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false)
    }
}
