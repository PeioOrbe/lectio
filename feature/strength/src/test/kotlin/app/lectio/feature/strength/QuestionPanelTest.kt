package app.lectio.feature.strength

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.LiveLinkState
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **Un doble toque no contesta la pregunta que aparece debajo** (L6-1). Las preguntas de una serie salen una detrás de
 * otra en el mismo sitio, con los mismos botones, así que el segundo toque de un doble toque cae en la siguiente: sus
 * botones no aceptan toques hasta [CHOICE_ARM_MILLIS] después de aparecer, y se desactivan mientras se guarda.
 *
 * Los toques y el tiempo corren en el reloj de fotogramas de la prueba (`mainClock`), que es el del bloqueo: así se ve
 * el umbral sin esperar de verdad. Lo que la pregunta tarda en cambiar tras la respuesta es un fotograma: la sesión en
 * vivo escribe y emite en menos de lo que separa los dos toques.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
class QuestionPanelTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun elSegundoToqueDeUnDobleToqueNoContestaLaPreguntaSiguiente() {
        val question = mutableStateOf<Question>(exerciseDoubt("primera"))
        val answers = mutableListOf<QuestionIntent.Answer>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                QuestionPanel(
                    question = question.value,
                    enabled = true,
                    failed = false,
                    onIntent = { intent ->
                        if (intent is QuestionIntent.Answer) {
                            answers += intent
                            // como la sesión en vivo: contestada una, la siguiente sale en el mismo sitio
                            question.value = exerciseDoubt("segunda")
                        }
                    },
                )
            }
        }
        // la primera lleva un rato a la vista: ya acepta toques
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val squat = compose.onNodeWithText(text(R.string.strength_exercise_squat))

        squat.performClick()
        compose.mainClock.advanceTimeByFrame()
        squat.performClick()

        withClue("el segundo toque cayó en la pregunta nueva antes de poder leerla: no contesta nada") {
            answers.map { it.target } shouldContainExactly listOf(AnswerTarget.Doubt("primera"))
        }
        compose.mainClock.advanceTimeBy(CHOICE_ARM_MILLIS + MARGIN_MILLIS)
        squat.performClick()
        withClue("leída, la pregunta nueva se contesta con un toque, y la respuesta dice a cuál iba") {
            answers.map { it.target } shouldContainExactly
                listOf(AnswerTarget.Doubt("primera"), AnswerTarget.Doubt("segunda"))
        }
    }

    @Test
    fun mientrasSeGuardaUnaRespuestaGrabandoNoAceptaOtra() {
        val rest = LivePanel.Rest(set = SET, restMicros = 35 * SECOND, pauseMillis = PAUSE_MILLIS, question = null)
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                RecordingScreen(
                    state = RecordingUiState(
                        link = LiveLinkState.SENDING,
                        panel = rest.copy(question = exerciseDoubt("d")),
                        saving = true,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.strength_exercise_squat)).assertIsNotEnabled()
    }

    @Test
    fun contestarlasAhoraNoAceptaElToqueQueTraeVolverAlResumen() {
        val state = mutableStateOf(withQuestions().copy(question = exerciseDoubt("d"), remaining = 2))
        val intents = mutableListOf<StoppedIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StoppedScreen(state = state.value, onIntent = { if (it !is StoppedIntent.Ask) intents += it })
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        // «Volver al resumen»: la tarjeta de las preguntas aparece donde estaba la pregunta
        state.value = state.value.copy(question = null, remaining = 0)
        // con el reloj quieto, el cambio de estado no llega a la composición hasta que se avisa de él
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        val answerNow = compose.onNodeWithText(text(R.string.strength_questions_answer_now))
        answerNow.performClick()

        withClue("recién aparecida, «Contestarlas ahora» no vuelve a abrir las preguntas") { intents.shouldBeEmpty() }
        compose.mainClock.advanceTimeBy(CHOICE_ARM_MILLIS + MARGIN_MILLIS)
        answerNow.performClick()
        intents shouldContainExactly listOf(StoppedIntent.AnswerNow)
    }

    @Test
    fun loQueSeEligeCambiaConLaPreguntaYConOtraYNoConUnaRepMas() {
        val reps = repsDoubt(picker = null)
        withClue("otra duda es otra cosa que elegir") {
            choiceKey(reps) shouldNotBe choiceKey(reps.copy(doubtId = "otra"))
        }
        withClue("abrir «Otra» cambia los botones") {
            choiceKey(reps) shouldNotBe choiceKey(reps.copy(picker = Picker.Reps(5)))
        }
        withClue("«una más» en el selector se toca seguida: no vuelve a bloquear") {
            choiceKey(reps.copy(picker = Picker.Reps(5))) shouldBe choiceKey(reps.copy(picker = Picker.Reps(6)))
        }
        val correction = Question.Correction(
            setId = "s",
            number = 3,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            kinds = listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD),
            kind = null,
            options = emptyList(),
            picker = null,
        )
        withClue("elegir qué se corrige cambia los botones") {
            choiceKey(correction) shouldNotBe choiceKey(correction.copy(kind = DoubtKind.EXERCISE))
        }
        withClue("y la respuesta va a lo elegido; sin elegir, a nada") {
            correction.target shouldBe null
            correction.copy(kind = DoubtKind.LOAD).target shouldBe AnswerTarget.Correction("s", DoubtKind.LOAD)
            reps.target shouldBe AnswerTarget.Doubt(reps.doubtId)
        }
    }

    private fun text(id: Int): String = compose.activity.getString(id)

    private companion object {
        /** Un poco más que el bloqueo, para que llegue al fotograma que lo cumple aunque redondee. */
        const val MARGIN_MILLIS = 100L

        const val PAUSE_MILLIS = 15_000

        /** La serie del descanso de las preguntas: cinco sentadillas con 100 kg leídos. */
        val SET = SetView(
            number = 3,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            reps = 5,
            repsUnconfirmed = false,
            fullRange = null,
            load = LoadView.Read(100.0),
        )

        /** Una duda del ejercicio, sin nada que proponer: los tres ejercicios y «Ninguno», en la rejilla. */
        fun exerciseDoubt(id: String) = Question.Doubt(
            doubtId = id,
            number = 7,
            exercise = null,
            kind = DoubtKind.EXERCISE,
            seen = Seen.Nothing,
            loadReasons = emptySet(),
            options = AnswerOptions.forDoubt(DoubtKind.EXERCISE, Seen.Nothing, CONFIG),
            picker = null,
            ordinal = null,
            maxRestDoubts = CONFIG.maxRestDoubts,
            unreliable = false,
        )

        /** La de las reps de la maqueta «La duda»: el PC contó 5; con «Otra» abierto si [picker]. */
        fun repsDoubt(picker: Picker?) = Question.Doubt(
            doubtId = "reps",
            number = 3,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            kind = DoubtKind.REPS,
            seen = Seen.Reps(5),
            loadReasons = emptySet(),
            options = AnswerOptions.forDoubt(DoubtKind.REPS, Seen.Reps(5), CONFIG),
            picker = picker,
            ordinal = 1,
            maxRestDoubts = CONFIG.maxRestDoubts,
            unreliable = false,
        )

        /** «Sesión terminada» con dos preguntas del final y la subida en marcha, como la maqueta «Al parar». */
        fun withQuestions() = StoppedUiState(
            content = StoppedContent.Ready(
                durationMicros = 2_460_000_000L,
                endReason = StrengthEndReason.USER_STOPPED,
                linkMode = StrengthLinkMode.LIVE,
                liveGapCount = 1,
                uploadState = StrengthUploadState.PENDING,
                lastError = null,
                fileBytes = 3_400_000_000L,
                live = NOT_ANALYZED.copy(analyzed = true, sets = 9, allSets = 9, pending = 2),
            ),
            upload = UploadLine.Uploading(1_200_000_000, 3_400_000_000),
        )
    }
}
