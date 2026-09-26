package app.lectio.data.export

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.RestoreNotice
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Qué se escribe de un volcado y qué no (docs/03 §5).
 *
 * Lo que se vigila son las dos cosas que la base no puede decidir sola: que el **mismo texto con
 * otro identificador** no duplique la biblioteca, y que **nada entre apuntando a algo que no existe**.
 * Lo de «nunca sobrescribir» lo garantiza el `IGNORE` de cada inserción, no este plan.
 */
class RestorePlanTest : StringSpec({

    "un texto que ya está con otro id no entra, y se lleva con él lo que colgaba" {
        // Es el conflicto por `contentHash` que pide docs/03 §5: la misma lectura importada dos
        // veces. Si entrara, la biblioteca tendría dos veces el mismo texto; y su sesión no puede
        // entrar sola, porque apuntaría a un `textId` que no se escribe.
        val backup = ExportData(
            texts = listOf(text(id = "t-nuevo", hash = "h1")),
            textSegments = listOf(segment(textId = "t-nuevo")),
            sessions = listOf(session(id = "s1", textId = "t-nuevo")),
            probes = listOf(probe("s1")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(textContentHashes = setOf("h1")), "Pixel 8")

        plan.write.texts.shouldBeEmpty()
        withClue("y en cascada: el trozo, la sesión y su sonda") {
            plan.write.textSegments.shouldBeEmpty()
            plan.write.sessions.shouldBeEmpty()
            plan.write.probes.shouldBeEmpty()
        }
        plan.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().single().count shouldBe 1
    }

    "una sesión cuyo texto ya estaba CON EL MISMO id sí entra: su texto va a existir" {
        // La diferencia con el caso anterior: aquí el texto ya está en la base con ese identificador,
        // así que la referencia se resuelve y la sesión se puede escribir.
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = "t1")))

        val plan = RestorePlan.of(backup, ExistingKeys(textIds = setOf("t1")), "Pixel 8")

        plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
    }

    "una fila que ya está en la base sigue en el plan: no reescribirla es cosa del IGNORE" {
        // Este plan no quita lo que ya existe, y es deliberado: quitarlo aquí y que además la base lo
        // ignore sería la misma regla en dos sitios, y en dos sitios se separan.
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null)))

        val plan = RestorePlan.of(backup, ExistingKeys(sessionIds = setOf("s1")), "Pixel 8")

        plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
    }

    "lo que cuelga de una sesión que no entra tampoco entra, y se cuenta" {
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = "t-que-no-esta")),
            probes = listOf(probe("s1"), probe("s1", id = "p2")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        plan.write.probes.shouldBeEmpty()
        val huerfanas = plan.notices.filterIsInstance<RestoreNotice.Orphans>().single()
        huerfanas.byTable["sessions"] shouldBe 1
        huerfanas.byTable["probes"] shouldBe 2
    }

    "una sesión sin texto entra igual: no todas lo tienen" {
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null)))

        RestorePlan.of(backup, ExistingKeys(), "Pixel 8").write.sessions.map { it.id } shouldContainExactly
            listOf("s1")
    }

    "una respuesta que YA está no se reescribe: se duplicaría" {
        // `answer` tiene clave primaria autogenerada y ningún índice único, así que un IGNORE no la
        // distingue. Se compara UNA A UNA contra las que hay, y no contra si su sesión existe: una
        // sesión restaurada antes sin sus respuestas las necesita.
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            answers = listOf(answer("s1"), answer("s1", questionId = "q2")),
        )
        val yaEstan = backup.answers.map { it.key() }.toSet()

        val plan = RestorePlan.of(
            backup,
            ExistingKeys(sessionIds = setOf("s1"), answerKeys = yaEstan),
            "Pixel 8",
        )

        withClue("la sesión sigue en el plan —la ignora la base— pero sus respuestas no") {
            plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
            plan.write.answers.shouldBeEmpty()
        }
        val deduped = plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single()
        deduped.byTable["answers"] shouldBe 2
        withClue("y no se cuentan como huérfanas: su sesión existe, no falta") {
            plan.notices.filterIsInstance<RestoreNotice.Orphans>().shouldBeEmpty()
        }
    }

    "y una respuesta que NO está entra, aunque su sesión ya estuviera" {
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            answers = listOf(answer("s1")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(sessionIds = setOf("s1")), "Pixel 8")

        plan.write.answers.size shouldBe 1
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().shouldBeEmpty()
    }

    "las muestras de timing vuelven aunque su fragmento ya esté: viven en OTRA base" {
        // ESTE es el caso para el que existe la exportación. La copia del sistema se lleva lectio.db
        // y deja fuera timing.db (docs/03 §5.1), así que al cambiar de móvil los fragmentos están y
        // las muestras no. Darlas por escritas porque su fragmento existe tiraba justo lo que se
        // venía a rescatar.
        val backup = ExportData(timing = listOf(muestra("b1"), muestra("b1", item = 1)))

        val plan = RestorePlan.of(backup, ExistingKeys(blockIds = setOf("b1")), "Pixel 8")

        plan.write.timing.size shouldBe 2
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().shouldBeEmpty()
    }

    "y no vuelven si ese fragmento YA tiene muestras: se duplicarían" {
        val backup = ExportData(timing = listOf(muestra("b1")))

        val plan = RestorePlan.of(
            backup,
            ExistingKeys(blockIds = setOf("b1"), blockIdsWithSamples = setOf("b1")),
            "Pixel 8",
        )

        plan.write.timing.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single().byTable["timing"] shouldBe 1
    }

    "un paso cuyo texto no entra tampoco entra, aunque su sesión sí" {
        // Una sesión con plan tiene `textId` nulo —lo nombran sus pasos—, así que pasa el filtro por
        // esa rama y sin esto entraría con pasos apuntando a un texto que no se importó.
        val backup = ExportData(
            sessions = listOf(session(id = "s1", textId = null)),
            steps = listOf(paso("s1", textId = null), paso("s1", indice = 1, textId = "t-que-no-esta")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.map { it.id } shouldContainExactly listOf("s1")
        plan.write.steps.map { it.stepIndex } shouldContainExactly listOf(0)
    }

    "un volcado de otro móvil avisa: el timing y la pantalla ya no son los mismos" {
        // docs/10 §25d. Sin el aviso, un salto de 40 WPM al cambiar de móvil parecería progreso.
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null, device = "Pixel 6")))

        val plan = RestorePlan.of(backup, ExistingKeys(), currentDevice = "Pixel 8")

        val aviso = plan.notices.filterIsInstance<RestoreNotice.DifferentDevice>().single()
        aviso.inBackup shouldBe listOf("Pixel 6")
        aviso.current shouldBe "Pixel 8"
    }

    "y restaurar en el mismo móvil no avisa de nada" {
        val backup = ExportData(sessions = listOf(session(id = "s1", textId = null, device = "Pixel 8")))

        RestorePlan.of(backup, ExistingKeys(), currentDevice = "Pixel 8").notices.shouldBeEmpty()
    }

    "el estado del adaptativo entra entero: no cuelga de ninguna sesión" {
        // Es el estado del lector —la curva, la sostenible, la meseta— y es lo más irreemplazable que
        // hay. Si se filtrara por sesiones, restaurar en una base con otras sesiones lo tiraría.
        val nivel = LevelProgressRecord(
            levelId = 1,
            unlockedAt = Instant.parse("2026-09-01T10:00:00Z"),
            completedAt = null,
            sessionsCompleted = 7,
            bestComprehension = 0.8,
            bestSustainableWpm = 380,
        )
        val backup = ExportData(levels = listOf(nivel), sessions = listOf(session(id = "s1", textId = "x")))

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        withClue("la sesión se cae por su texto, pero eso no arrastra al estado") {
            plan.write.levels shouldContainExactly listOf(nivel)
        }
    }

    "las marcas de cambio de dispositivo entran enteras, aunque su sesión se caiga" {
        // Son hechos del historial y no cuelgan de ninguna sesión (docs/10 §25d). Si se filtraran por
        // sesiones, restaurar en un tercer móvil perdería el corte de hace un año y el gráfico
        // dibujaría uno menos de los que hubo: «un salto de 40 WPM parecería progreso».
        val corteViejo = DeviceDiscontinuityRecord(
            detectedAt = Instant.parse("2026-03-01T10:00:00Z"),
            fromDeviceModels = listOf("Pixel 6"),
            toDeviceModel = "Pixel 7",
        )
        val backup = ExportData(
            discontinuities = listOf(corteViejo),
            sessions = listOf(session(id = "s1", textId = "t-que-no-esta")),
        )

        val plan = RestorePlan.of(backup, ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        withClue("la sesión se cae por su texto, y eso no arrastra a la marca") {
            plan.write.discontinuities shouldContainExactly listOf(corteViejo)
        }
        withClue("no se deduplican aquí: lo hace el IGNORE sobre su clave, que es el instante") {
            RestorePlan.of(backup, ExistingKeys(), "Pixel 8").write.discontinuities.size shouldBe 1
        }
    }

    "el plan de un volcado vacío no escribe nada y no avisa de nada" {
        val plan = RestorePlan.of(ExportData(), ExistingKeys(), "Pixel 8")

        plan.write.sessions.shouldBeEmpty()
        plan.notices.shouldBeEmpty()
    }
})

private val SNAPSHOT = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null)

private fun text(
    id: String,
    hash: String,
) = TextRecord(
    id = id,
    title = "Las mareas",
    author = null,
    source = TextSource.PASTED,
    originalUri = null,
    contentPath = "texts/$id.txt",
    contentHash = hash,
    language = "es",
    genre = TextGenre.DIVULGACION,
    genreAssignedBy = AssignedBy.USER,
    wordCount = 400,
    charCount = 2_000,
    syllableCount = 900,
    sentenceCount = 20,
    paragraphCount = 4,
    inflesz = null,
    fernandezHuerta = null,
    meanWordLength = 5.0,
    meanSentenceLength = 20.0,
    rareWordRatio = null,
    lexiconId = "lex-1",
    difficultyScore = 0.5,
    ocrUsed = false,
    extractionQuality = 1.0,
    importedAt = Instant.parse("2026-09-20T10:00:00Z"),
    lastOpenedAt = null,
    isCurated = false,
)

private fun segment(textId: String) = TextSegmentRecord(
    id = "$textId-seg0",
    textId = textId,
    kind = SegmentKind.CHUNK,
    label = "Trozo 1",
    orderIndex = 0,
    charStart = 0,
    charEnd = 2_000,
    contentHash = "hseg",
    wordCount = 400,
    syllableCount = 900,
    difficultyScore = 0.5,
    genreOverride = null,
    hasQuestionSet = false,
)

private fun session(
    id: String,
    textId: String?,
    device: String = "Pixel 8",
) = SessionRecord(
    id = id,
    profileId = "local",
    startedAt = Instant.parse("2026-09-24T17:00:00Z"),
    endedAt = Instant.parse("2026-09-24T17:10:00Z"),
    mode = ReadingMode.RSVP,
    textId = textId,
    segmentId = null,
    levelId = null,
    plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name,
    experimentRunId = null,
    experimentArm = null,
    textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.5,
    difficultyFormulaId = "d1",
    wordsPresented = 400,
    charsPresented = 2_000,
    syllablesPresented = 900,
    activeMillis = 60_000,
    nominalWpm = 400,
    nominalMillis = 60_000,
    achievedWpm = 400.0,
    comprehension = null,
    comprehensionCorrected = null,
    effectiveWpm = null,
    scoreFormulaId = "NONE",
    retentionImmediate = null,
    backtrackCount = 0,
    pauseCount = 0,
    speedAdjustCount = 0,
    completed = true,
    timingValid = true,
    extractionQualityLow = false,
    powerSaveActive = false,
    excludedFromAnalysis = false,
    timingJitterP95Nanos = 0,
    displayRefreshHz = 60f,
    deviceModel = device,
    appVersionCode = 42,
    config = SNAPSHOT,
)

private fun answer(
    sessionId: String,
    questionId: String = "q1",
) = AnswerRecord(
    sessionId = sessionId,
    blockId = null,
    questionId = questionId,
    selectedIndex = 0,
    isCorrect = true,
    responseMillis = 3_000,
    confidence = null,
    delayBucket = DelayBucket.IMMEDIATE,
)

private fun muestra(
    blockId: String,
    item: Int = 0,
) = PresentationSampleRecord(
    blockId = blockId,
    segmentIndex = 0,
    itemIndex = item,
    wordIndex = item,
    itemChars = 5,
    itemWords = 1,
    nominalDurationNanos = 150_000_000,
    actualDurationNanos = 150_000_000,
    nominalOnsetNanos = item * 150_000_000L,
    onsetOffsetNanos = 0,
    orpIndex = null,
    orpStrategyId = null,
    anchorRelaxed = false,
)

private fun paso(
    sessionId: String,
    indice: Int = 0,
    textId: String?,
) = SessionStepRecord(
    sessionId = sessionId,
    stepIndex = indice,
    kind = BlockKind.RSVP,
    mode = ReadingMode.RSVP,
    textId = textId,
    config = SNAPSHOT,
)

private fun probe(
    sessionId: String,
    id: String = "p1",
) = RetentionProbeRecord(
    id = id,
    originSessionId = sessionId,
    originBlockId = null,
    scheduledFor = Instant.parse("2026-09-25T18:00:00Z"),
    completedAt = null,
    delayBucket = DelayBucket.HOURS_24,
    score = null,
    questionSetId = "qs1",
    notifiedAt = null,
)
