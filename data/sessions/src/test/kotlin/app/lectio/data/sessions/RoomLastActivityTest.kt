package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.data.library.toEntity
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * «Hubo actividad» leído de `lectio.db` (docs/10 §24c), contra el esquema de verdad.
 *
 * Lo que se vigila aquí, y **qué se rompería** si el código estuviera mal:
 * - **Que el corpus que llega con el APK no cuente.** Si contara, `lastActivityAt` nunca devolvería
 *   null, `DailyExportDecision.NothingToExport` sería inalcanzable y la app copiaría el mismo volcado
 *   de doce textos el día de la instalación, antes de que el lector hubiera leído una palabra.
 * - **Que una cita futura no sea actividad.** Si `retention_probe.scheduledFor` contara, una sonda
 *   programada para la semana que viene diría que hubo actividad la semana que viene: la copia de hoy
 *   se anotaría contra un dato que aún no existe, y el día que llegara no habría nada nuevo que copiar.
 * - **Que una respuesta diferida sí cuente**, que es el caso que el puerto nombra: una sonda respondida
 *   a las 24 h es un dato nuevo aunque ese día no se haya leído nada. Si se mirara solo `session`, el
 *   día de la respuesta se quedaría sin copia.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomLastActivityTest {
    private lateinit var db: LectioDatabase
    private lateinit var activity: RoomLastActivity

    private val instalacion = Instant.parse("2026-09-20T09:00:00Z")
    private val lectura = Instant.parse("2026-09-21T18:00:00Z")

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        activity = RoomLastActivity(db)
    }

    @After
    fun close() = db.close()

    @Test
    fun unaBaseVaciaNoTieneActividad() = runTest {
        // null es «no hay ningún dato», no un cero y no el epoch (docs/00 P1).
        activity.lastActivityAt().shouldBeNull()
    }

    @Test
    fun elCorpusQueLlegaConElApkNoEsActividad() = runTest {
        db.textDao().insert(texto("div-001", curated = true, importedAt = instalacion))

        withClue("los doce curados se cargan al arrancar: si contaran, «recién instalada» no existiría") {
            activity.lastActivityAt().shouldBeNull()
        }
    }

    @Test
    fun abrirUnTextoCuradoSiEsActividad() = runTest {
        db.textDao().insert(texto("div-001", curated = true, importedAt = instalacion))

        db.textDao().markOpened("div-001", lectura)

        activity.lastActivityAt() shouldBe lectura
    }

    @Test
    fun importarUnTextoPropioEsActividad() = runTest {
        // Importar un PDF tuyo es un dato nuevo aunque no se lea nada ese día.
        db.textDao().insert(texto("t1", curated = false, importedAt = lectura))

        activity.lastActivityAt() shouldBe lectura
    }

    @Test
    fun unaSondaRespondidaDiasDespuesGanaAlComienzoDeLaSesion() = runTest {
        db.sessionDao().insert(sesion.toEntity())
        val probes = RoomRetentionRepository(db.retentionDao())
        probes.save(sonda(completada = false))
        val respondida = lectura.plusSeconds(3 * 86_400)

        probes.markCompleted("p1", at = respondida, score = 0.5)

        activity.lastActivityAt() shouldBe respondida
    }

    @Test
    fun laCitaFuturaDeUnaSondaNoEsActividad() = runTest {
        db.sessionDao().insert(sesion.toEntity())

        RoomRetentionRepository(db.retentionDao()).save(sonda(completada = false))

        withClue("scheduledFor es un plan: contarlo diría que hubo actividad la semana que viene") {
            activity.lastActivityAt() shouldBe lectura
        }
    }

    @Test
    fun unaRespuestaDiferidaCuentaPorSuAnsweredAt() = runTest {
        db.sessionDao().insert(sesion.toEntity())
        val respondida = lectura.plusSeconds(7 * 86_400)

        db.answerDao().insertAnswers(
            listOf(
                AnswerRecord(
                    sessionId = "s1", blockId = null, questionId = "q1", selectedIndex = 0, isCorrect = true,
                    responseMillis = 4_000, confidence = null, delayBucket = DelayBucket.DAYS_7, stepIndex = 1,
                    answeredAt = respondida,
                ).toRestoredEntity(),
            ),
        )

        activity.lastActivityAt() shouldBe respondida
    }

    @Test
    fun unDiaEnQueSoloSePusoUnMarcadorTambienEsActividad() = runTest {
        // Poner un marcador no abre ninguna sesión: sin mirar `bookmark`, ese día no se copiaba (G594).
        db.textDao().insert(texto("t1", curated = false, importedAt = instalacion))

        RoomBookmarkRepository(db.bookmarkDao()).add(
            BookmarkRecord(id = "m1", textId = "t1", bodyOffset = 120, quote = "—¿Y la marea?", createdAt = lectura),
        )

        activity.lastActivityAt() shouldBe lectura
    }

    @Test
    fun cambiarLaNotaDeUnSubrayadoDiasDespuesEsActividadDeEseDia() = runTest {
        // Es lo que guarda `updatedAt`: la fila es de antes, y lo nuevo de hoy es la nota.
        db.textDao().insert(texto("t1", curated = false, importedAt = instalacion))
        val subrayados = RoomHighlightRepository(db.highlightDao())
        subrayados.add(
            HighlightRecord(
                id = "s1", textId = "t1", startOffset = 100, endOffset = 160, quote = "«la marea no vuelve»",
                color = HighlightColor.YELLOW, note = null, createdAt = lectura, updatedAt = lectura,
            ),
        )
        val nota = lectura.plusSeconds(2 * 86_400)

        subrayados.update("s1", HighlightColor.GREEN, note = "Vuelve en el capítulo 7.", at = nota)

        activity.lastActivityAt() shouldBe nota
    }

    @Test
    fun entregarElCuestionarioDelLibroEsActividadAunqueNoAbraNingunaSesion() = runTest {
        // El cuestionario del libro no escribe ninguna sesión, a propósito (no es una medida), y desde la
        // fase 9 un día en que solo se respondía no tenía «actividad».
        db.sessionDao().insert(sesion.toEntity())
        val cuestionarios = RoomBookQuizRepository(db.bookQuizDao())
        cuestionarios.create(cuestionario(creado = lectura.plusSeconds(3_600)), emptyList())
        val entregado = lectura.plusSeconds(86_400)

        cuestionarios.complete("bq1", emptyList(), entregado) shouldBe true

        activity.lastActivityAt() shouldBe entregado
        withClue("y uno creado sin entregar cuenta por su createdAt, aunque su completedAt sea nulo") {
            val otro = lectura.plusSeconds(3 * 86_400)
            cuestionarios.create(cuestionario(id = "bq2", creado = otro), emptyList())
            activity.lastActivityAt() shouldBe otro
        }
    }

    private fun cuestionario(
        id: String = "bq1",
        creado: Instant,
    ) = BookQuizRecord(
        id = id,
        textId = "t1",
        seed = 7L,
        selectionId = "book_quiz_v1",
        createdAt = creado,
        completedAt = null,
        bookFinished = false,
        chunksRead = 1,
        chunkCount = 2,
        chunksPending = 0,
    )

    private fun sonda(completada: Boolean) = RetentionProbeRecord(
        id = "p1",
        originSessionId = "s1",
        originBlockId = null,
        // Dentro de una semana: la cita es futura a propósito.
        scheduledFor = lectura.plusSeconds(7 * 86_400),
        completedAt = if (completada) lectura else null,
        delayBucket = DelayBucket.DAYS_7,
        score = null,
        questionSetId = "qs1",
        notifiedAt = null,
    )

    private val snapshot = SessionConfigSnapshot.of(
        UserPreferences(readerTheme = ReaderTheme.LIGHT),
        lexiconId = "NONE",
        orpAbSeed = 7L,
    )

    /** Una sesión abierta que empezó el día de la lectura: lo único que aporta es su `startedAt`. */
    private val sesion = SessionRecord(
        id = "s1", profileId = "local", startedAt = lectura, endedAt = null,
        mode = ReadingMode.RSVP, textId = null, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0,
        nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
        speedAdjustCount = 0, completed = false, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = true, timingJitterP95Nanos = 0, displayRefreshHz = 120f,
        deviceModel = "test", appVersionCode = 1, config = snapshot,
    )

    private fun texto(
        id: String,
        curated: Boolean,
        importedAt: Instant,
    ) = TextRecord(
        id = id,
        title = id,
        author = null,
        source = if (curated) TextSource.CURATED else TextSource.PDF,
        originalUri = null,
        contentPath = "texts/$id.txt",
        contentHash = "hash-$id",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = if (curated) AssignedBy.CURATED else AssignedBy.HEURISTIC,
        wordCount = 500,
        charCount = 2_500,
        syllableCount = 900,
        sentenceCount = 30,
        paragraphCount = 6,
        inflesz = null,
        fernandezHuerta = null,
        meanWordLength = 5.0,
        meanSentenceLength = 16.6,
        rareWordRatio = null,
        lexiconId = "lex-1",
        difficultyScore = 0.4,
        ocrUsed = false,
        extractionQuality = 1.0,
        importedAt = importedAt,
        lastOpenedAt = null,
        isCurated = curated,
    ).toEntity()
}
