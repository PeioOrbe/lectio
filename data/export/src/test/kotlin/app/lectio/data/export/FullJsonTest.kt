package app.lectio.data.export

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.RsvpText
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.lang.reflect.Modifier
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * `lectio-full.json` (docs/03 §5): la copia de seguridad.
 *
 * Lo que se vigila es lo único que de verdad importa de una copia: **que lo que entra vuelva a
 * salir igual**. No que el fichero sea bonito, sino que un valor no se redondee, un instante no
 * pierda sus nanosegundos y un nulo no se convierta en un cero por el camino.
 */
class FullJsonTest : StringSpec({

    val context = ExportContext(
        exportedAt = "2026-09-24T18:00:00Z",
        exportedAtMillis = 1_790_000_000_000L,
        lectioSchemaVersion = 8,
        timingSchemaVersion = 1,
        appVersionCode = 42,
        strengthSchemaVersion = 1,
    )

    /** Escribe la sonda y la vuelve a leer: el viaje completo de una copia de seguridad. */
    fun roundTrip(probe: RetentionProbeRecord): RetentionProbeRecord = Json.decodeFromString(
        RetentionProbeRecord.serializer(),
        Json.encodeToString(RetentionProbeRecord.serializer(), probe),
    )

    "un real vuelve con todos sus decimales, que es la razón de que esto no salga del CSV" {
        // El CSV formatea con tres decimales. Para leerlo está bien; para restaurar no: los
        // parámetros de la curva volverían redondeados y el adaptativo no reconstruiría su estado.
        val exacto = 0.8333333333333334
        val probe = probe(score = exacto)

        val vuelta = roundTrip(probe)

        vuelta.score shouldBe exacto
        withClue("y el CSV, en cambio, redondea a tres: por eso hacen falta los dos ficheros") {
            ProbeCsv.row(probe, reread = false)[7] shouldBe "0.833"
        }
    }

    "un instante vuelve con sus nanosegundos" {
        // `Instant` los guarda y un `toEpochMilli` los perdería sin avisar. Van como texto ISO.
        val conNanos = Instant.parse("2026-09-24T18:00:00.123456789Z")
        val probe = probe(scheduledFor = conNanos)

        val vuelta = roundTrip(probe)

        vuelta.scheduledFor shouldBe conNanos
    }

    "un nulo vuelve nulo y NO se convierte en cero" {
        // La misma distinción que en el CSV (docs/00 P1), aquí en el fichero del que se restaura:
        // una sonda sin responder tiene `completedAt` y `score` vacíos, y un cero diría que se
        // respondió fallándolo todo.
        val sinResponder = probe(score = null, completedAt = null)

        val vuelta = roundTrip(sinResponder)

        vuelta shouldBe sinResponder
        vuelta.score shouldBe null
        vuelta.completedAt shouldBe null
    }

    "un campo que vale su valor por defecto se escribe igual" {
        // Sin `encodeDefaults`, kotlinx lo omitiría; y si mañana el valor por defecto cambiara, una
        // copia de ayer se restauraría con el nuevo y los datos cambiarían solos.
        val parte = FatigueReportRecord(
            sessionId = "s1",
            visualFatigue = 0,
            mentalFatigue = 0,
            perceivedDifficulty = null,
            concentration = null,
            subvocalization = null,
            note = null,
            recordedAt = Instant.parse("2026-09-24T18:05:00Z"),
            secondsSinceSessionEnd = 0,
        )

        val volcado = FullJson.dump(ExportData(fatigue = listOf(parte)), context)

        withClue("los ceros están escritos, no omitidos") {
            volcado shouldContain "\"visualFatigue\": 0"
            volcado shouldContain "\"secondsSinceSessionEnd\": 0"
        }
    }

    "el volcado lleva las dos versiones de esquema y TODAS las tablas" {
        // Sin las versiones, quien restaure no sabe contra qué migraciones está leyendo el fichero.
        val raiz = Json.parseToJsonElement(FullJson.dump(ExportData(), context)).jsonObject

        raiz.getValue("lectioSchemaVersion").jsonPrimitive.content shouldBe "8"
        raiz.getValue("timingSchemaVersion").jsonPrimitive.content shouldBe "1"
        raiz.getValue("tables").jsonObject.keys shouldBe setOf(
            "sessions", "steps", "blocks", "segments", "events", "questionSets", "questions",
            "answers", "timing", "drills", "drillTrials", "fatigue", "probes",
            // `device_discontinuity`, la tabla de la v9 (docs/10 §25d). Este test es lo que impide que
            // vuelva a faltar, y faltó: un volcado sin ella restaurado en un tercer móvil escribe la
            // marca del salto nuevo y **pierde las anteriores**, así que el gráfico dibujaría un corte
            // menos de los que hubo y un salto de 40 WPM parecería progreso.
            "discontinuities",
            // Las tres de la v10 (fase 8). Sin ellas, restaurar devuelve un experimento **sin su
            // preregistro** —y una predicción escrita después de ver los números no es un preregistro
            // (docs/08 §2)— y una serie de transferencia sin saber qué prueba era cada punto.
            "experiments", "experimentSlots", "transfers",
            // Las dos del cuestionario del libro (v11): sus respuestas no están en `answer`, así que sin
            // ellas restaurar perdería lo que se preguntó y cómo salió.
            "bookQuizzes", "bookQuizItems",
            // Las seis que el paquete de investigación no lleva. Este test es lo que impide que el
            // volcado vuelva a quedarse sin ellas: sin `texts` cada sesión restaurada apuntaría a un
            // texto que no existe, y sin las del adaptativo se perdería la curva entera.
            "texts", "textSegments", "adaptiveStates", "adaptiveUpdates", "levels", "profiles",
            // Las dos de la v12 (fase 11): las marcas del lector cómodo. No son una medida, pero son del
            // lector y no se pueden rehacer; sin ellas, restaurar las perdería.
            "bookmarks", "highlights",
            // Y la séptima, de la v11: la cola del modelo del PC. Sin ella, restaurar volvería a enviar
            // al PC cada trozo ya resumido (docs/10 §145).
            "summaries",
        )
        // «TODAS» son las que [ExportData] tiene, y ya son todas las de las dos bases.
    }

    "cada lista de ExportData tiene su tabla en el volcado, y ninguna tabla sobra" {
        // El conjunto de arriba está escrito a mano a propósito; este lo saca de los campos de
        // [ExportData], así que un campo nuevo que nadie añada a `FullJson.dump` pone este test en rojo
        // en vez de salir del volcado vacío sin avisar. Las preguntas son la única lista que se parte
        // en dos tablas: el conjunto va aparte de sus ítems, como en la base.
        val tablas = Json.parseToJsonElement(FullJson.dump(ExportData(), context)).jsonObject
            .getValue("tables").jsonObject.keys

        tablas shouldBe FullExport.listsOf(ExportData()).keys + "questionSets"
    }

    "ExportData solo tiene un campo que no es una lista, el de la fuerza, y su sección lleva cada una de sus listas" {
        // La guarda gemela de la de arriba (fase 12): la fuerza es otra base y va en su propio campo, que las guardas
        // de listas no ven. Si mañana aparece otro campo que no es una lista, sale aquí en vez de quedarse sin guarda.
        FullExport.nonListFieldsOf() shouldBe setOf("strength")
        val seccion = Json.parseToJsonElement(FullJson.dump(ExportData(), context)).jsonObject
            .getValue("strength").jsonObject
        seccion.getValue("schemaVersion").jsonPrimitive.content shouldBe "1"
        seccion.getValue("tables").jsonObject.keys shouldBe FullExport.strengthListsOf(StrengthExport()).keys
    }

    "un volcado con una fila en CADA lista va y vuelve entero, sin perder ninguna" {
        // El test de ida y vuelta que pide la exportación de la v11: no una tabla, todas. `FullExport`
        // tiene una fila —o dos— en cada lista de [ExportData], y la guarda de abajo lo comprueba, así que
        // una lista que se añada sin fila aquí también sale en rojo.
        val completo = FullExport.data()
        withClue("el volcado de prueba no deja ninguna lista vacía") {
            FullExport.listsOf(completo).filterValues { it.isEmpty() }.keys shouldBe emptySet()
            FullExport.strengthListsOf(completo.strength).filterValues { it.isEmpty() }.keys shouldBe emptySet()
        }

        val vuelta = FullJsonReader.parse(
            FullJson.dump(completo, context),
            context.lectioSchemaVersion,
            context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        FullExport.listsOf(vuelta.backup.data).forEach { (lista, filas) ->
            withClue(lista) { filas shouldBe FullExport.listsOf(completo).getValue(lista) }
        }
        vuelta.backup.data shouldBe completo
    }

    "las columnas de la v11 viajan en sus registros: el mapa de páginas, la continuación y la tanda" {
        // No necesitan nada en `FullJson`: los registros son `@Serializable`. Lo que hay que vigilar es
        // que un `false` y un nulo vuelvan como lo que son y no como un valor por defecto que se parece.
        val completo = FullExport.data()

        val vuelta = FullJsonReader.parse(
            FullJson.dump(completo, context),
            context.lectioSchemaVersion,
            context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        vuelta.backup.data.texts.single().pageMap shouldBe "pm1:0,0;1,431"
        vuelta.backup.data.sessions.single().continuedToEnd shouldBe true
        vuelta.backup.data.sessions.single().sittingId shouldBe "tanda-1"
        vuelta.backup.data.steps.single().continuedToEnd shouldBe true
        vuelta.backup.data.steps.single().sittingId shouldBe "tanda-1"
        withClue("y el texto sin páginas vuelve con su nulo, que no es «UNKNOWN»") {
            val pegado = completo.texts.single().copy(id = "t2", source = TextSource.PASTED, pageMap = null)
            val otra = FullJsonReader.parse(
                FullJson.dump(ExportData(texts = listOf(pegado)), context),
                context.lectioSchemaVersion,
                context.strengthSchemaVersion,
            )
            otra.shouldBeInstanceOf<BackupParse.Ok>()
            otra.backup.data.texts.single().pageMap shouldBe null
        }
    }

    "las columnas de la v12 viajan en sus registros: la serie, el alcance y la página congelada" {
        // No necesitan nada en `FullJson`, como las de la v11. Lo que se vigila es que los valores de una
        // sesión nueva —el interlineado que se pintó y los tres booleanos a false— vuelvan como tales y no
        // como el centinela «no se registró» de las filas anteriores a la v12, ni al revés.
        val completo = FullExport.data()

        val vuelta = FullJsonReader.parse(
            FullJson.dump(completo, context),
            context.lectioSchemaVersion,
            context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        val datos = vuelta.backup.data
        datos.texts.single().let { it.series to it.seriesIndex } shouldBe ("Las mareas del norte" to 2.0)
        datos.bookQuizzes.map { it.scope to it.chapterSegmentId } shouldContainExactly
            listOf(BookQuizScope.BOOK to null, BookQuizScope.CHAPTER to "t1-c0")
        listOf(datos.sessions.single().config, datos.steps.single().config).forEach { config ->
            config.lineHeightEm shouldBe RsvpText.LINE_HEIGHT_EM
            listOf(config.justified, config.hyphenated, config.pageTurnAnimated) shouldBe listOf(false, false, false)
            withClue("y el de la v13: una sesión del RSVP no desplaza el texto") {
                config.continuousScroll shouldBe false
            }
        }
        withClue("y el centinela de una fila anterior a la v12 vuelve como centinela, con sus nulos") {
            val sinRegistrar = completo.sessions.single().let {
                it.copy(
                    config = it.config.copy(
                        lineHeightEm = SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED,
                        justified = null,
                        hyphenated = null,
                        pageTurnAnimated = null,
                        continuousScroll = null,
                    ),
                )
            }
            val otra = FullJsonReader.parse(
                FullJson.dump(ExportData(sessions = listOf(sinRegistrar)), context),
                context.lectioSchemaVersion,
                context.strengthSchemaVersion,
            )
            otra.shouldBeInstanceOf<BackupParse.Ok>()
            otra.backup.data.sessions shouldContainExactly listOf(sinRegistrar)
        }
        withClue("y una sesión que desplazó el texto vuelve con su true, que no es ni el false ni el nulo") {
            val desplazada = completo.sessions.single().let {
                it.copy(config = it.config.copy(continuousScroll = true, pageTurnAnimated = false))
            }
            val otra = FullJsonReader.parse(
                FullJson.dump(ExportData(sessions = listOf(desplazada)), context),
                context.lectioSchemaVersion,
                context.strengthSchemaVersion,
            )
            otra.shouldBeInstanceOf<BackupParse.Ok>()
            otra.backup.data.sessions shouldContainExactly listOf(desplazada)
        }
    }

    "las marcas del lector van y vuelven enteras: la cita con su prosa y la nota nula como nula" {
        // Un subrayado sin nota y uno con nota: null es «sin nota», que no es una nota vacía. Y la cita
        // lleva comas, comillas y un salto de línea, que el volcado tiene que devolver tal cual.
        val sinNota = FullExport.highlight().copy(id = "h2", note = null)
        val datos = ExportData(
            bookmarks = listOf(FullExport.bookmark()),
            highlights = listOf(FullExport.highlight(), sinNota),
        )

        val vuelta = FullJsonReader.parse(
            FullJson.dump(datos, context),
            context.lectioSchemaVersion,
            context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        vuelta.backup.data.bookmarks shouldContainExactly datos.bookmarks
        vuelta.backup.data.highlights shouldContainExactly datos.highlights
        vuelta.backup.data.highlights.map { it.note } shouldBe listOf("Vuelve en el capítulo 7, \"la marea\".", null)
    }

    "las marcas van detrás de los textos, que es el orden en que se escriben" {
        // `bookmark.textId` y `highlight.textId` son claves ajenas con CASCADE: quien restaure tabla a tabla
        // tiene que escribir antes los textos.
        val claves = Json.parseToJsonElement(FullJson.dump(ExportData(), context)).jsonObject
            .getValue("tables").jsonObject.keys.toList()

        claves.indexOf("texts") shouldBeLessThan claves.indexOf("bookmarks")
        claves.indexOf("texts") shouldBeLessThan claves.indexOf("highlights")
    }

    "el cuestionario del libro va antes que sus preguntas, que es el orden en que se escriben" {
        // `book_quiz_item.quizId` es clave ajena con CASCADE. El volcado no se escribe en ese orden por
        // casualidad: quien lo lea a mano o lo restaure tabla a tabla tiene que poder seguirlo.
        val claves = Json.parseToJsonElement(FullJson.dump(ExportData(), context)).jsonObject
            .getValue("tables").jsonObject.keys.toList()

        claves.indexOf("bookQuizzes") shouldBeLessThan claves.indexOf("bookQuizItems")
    }

    "el paquete de investigación no lleva ninguna tabla de resúmenes" {
        // `text_summary` es la salida de un modelo y el estado de una cola, no una medida (docs/03 §5):
        // solo va al volcado. Sus preguntas ya viajan en `questions.csv`.
        ResearchBundleWriter.TABLES.keys.none { "summar" in it } shouldBe true
        withClue("y el cuestionario del libro sí, porque sus respuestas no están en ningún otro fichero") {
            ResearchBundleWriter.TABLES.keys shouldContainAll listOf("book_quizzes.csv", "book_quiz_items.csv")
        }
    }

    "una marca de cambio de dispositivo va y vuelve igual, con sus modelos y su instante" {
        // Es el viaje que hacía falta para que restaurar en un tercer móvil no perdiera el corte
        // anterior. Si un modelo se cayera por el camino, la marca diría de dónde no se vino.
        val marca = DeviceDiscontinuityRecord(
            detectedAt = Instant.parse("2026-03-01T10:00:00.123456789Z"),
            fromDeviceModels = listOf("Pixel 6", "Pixel 7"),
            toDeviceModel = "Pixel 8",
        )

        val volcado = FullJson.dump(ExportData(discontinuities = listOf(marca)), context)
        val vuelta = FullJsonReader.parse(
            volcado,
            expectedLectioSchema = context.lectioSchemaVersion,
            expectedStrengthSchema = context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        vuelta.backup.data.discontinuities shouldContainExactly listOf(marca)
    }

    "un experimento va y vuelve con su predicción entera, que es lo que lo hace un preregistro" {
        // La predicción viaja **estructurada** y no en prosa (docs/03 §2.9, `PredictedOutcome`): es lo
        // que permite decir «se cumple» o «no se cumple» fuera de la app. Si un campo de los cuatro se
        // perdiera por el camino, el veredicto dejaría de ser comprobable y nada fallaría al restaurar.
        val abierto = experimentoAbierto()
        val plaza = plazaCumplida()

        val volcado = FullJson.dump(
            ExportData(experiments = listOf(abierto), experimentSlots = listOf(plaza)),
            context,
        )
        val vuelta = FullJsonReader.parse(
            volcado,
            expectedLectioSchema = context.lectioSchemaVersion,
            expectedStrengthSchema = context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        vuelta.backup.data.experiments shouldContainExactly listOf(abierto)
        withClue("y la plaza con su reparto: el brazo, el trozo reservado y la sesión que la cumplió") {
            vuelta.backup.data.experimentSlots shouldContainExactly listOf(plaza)
        }
    }

    "una prueba de transferencia vuelve con su «no había con qué equiparar», SIN volverse un false" {
        // `matched` nulo es la primera prueba de ese número y un false es «no cumplió las tolerancias
        // de docs/08 §4.2». Son dos cosas distintas, y un volcado que las confundiera convertiría una
        // comparación que no existe en una comparación débil. Es la misma distinción que P1 hace en la
        // interfaz, aquí en el fichero del que se restaura.
        val prueba = pruebaSinReferencia()

        val vuelta = FullJsonReader.parse(
            FullJson.dump(ExportData(transfers = listOf(prueba)), context),
            expectedLectioSchema = context.lectioSchemaVersion,
            expectedStrengthSchema = context.strengthSchemaVersion,
        )

        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        val vuelto = vuelta.backup.data.transfers.single()
        vuelto shouldBe prueba
        withClue("los tres nulos de la equiparación, uno a uno") {
            vuelto.matched shouldBe null
            vuelto.referenceSegmentId shouldBe null
            vuelto.difficultyDelta shouldBe null
        }
    }

    "el paquete de investigación no lleva los textos ni el adaptativo, y sí las marcas" {
        // El volcado y el paquete son dos ficheros con dos propósitos, y mezclar sus contenidos haría
        // que uno de los dos dejara de cumplir el suyo (docs/03 §5): el paquete es para analizar.
        ResearchBundleWriter.TABLES.keys.none { it.startsWith("texts") || it.startsWith("adaptive") } shouldBe true
        withClue("y las marcas sí, porque el corte no está en ninguna otra tabla del paquete") {
            // `sessions.csv` trae un `device_model` por sesión y de ahí no sale: no distingue «cambié
            // de móvil y traje mi historial» de «leí una sesión en la tablet», y no existe hasta que hay
            // una sesión nueva. Quien dibuje una serie en R necesita la línea vertical igual que la app.
            ResearchBundleWriter.TABLES.keys.contains("discontinuities.csv") shouldBe true
        }
    }
})

/**
 * Un experimento **en curso** y con la predicción negativa de docs/08 §3 para B: sin diferencia, con
 * su diferencia mínima, que es lo que la vuelve comprobable.
 */
private fun experimentoAbierto() = ExperimentRunRecord(
    id = "e1",
    templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
    name = "¿Me sirve el RSVP?",
    hypothesis = "Leeré más rápido con la misma comprensión.",
    prediction = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = 20.0,
    ),
    design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
    arms = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name),
    plannedSessionsPerArm = 12,
    textAssignmentSeed = 7L,
    genre = TextGenre.DIVULGACION,
    targetWpm = 400,
    chunkWordsPerFixation = null,
    deviceModel = "Pixel 8",
    appVersionCode = 42,
    startedAt = Instant.parse("2026-09-01T10:00:00.123456789Z"),
    endedAt = null,
    conclusion = null,
)

/** Una plaza ya **cumplida**: su sesión la leyó, y eso es parte de lo que tiene que volver igual. */
private fun plazaCumplida() = ExperimentSlotRecord(
    id = "sl1",
    runId = "e1",
    sessionIndex = 0,
    arm = ReadingMode.RSVP.name,
    textId = "t1",
    segmentId = "t1-seg0",
    sessionId = "s1",
)

/** La primera prueba de su número: sin referencia, así que su equiparación es **nula** y no un false. */
private fun pruebaSinReferencia() = TransferTestRecord(
    id = "tt1",
    sessionId = "s1",
    stepIndex = 3,
    probe = 2,
    textId = "t1",
    segmentId = "t1-seg0",
    referenceSegmentId = null,
    difficultyDelta = null,
    lengthRatio = null,
    matched = null,
)

private fun probe(
    score: Double? = 0.5,
    scheduledFor: Instant = Instant.parse("2026-09-25T18:00:00Z"),
    completedAt: Instant? = Instant.parse("2026-09-25T18:30:00Z"),
) = RetentionProbeRecord(
    id = "p1",
    originSessionId = "s1",
    originBlockId = "b1",
    scheduledFor = scheduledFor,
    completedAt = completedAt,
    delayBucket = DelayBucket.HOURS_24,
    score = score,
    questionSetId = "qs1",
    notifiedAt = null,
)

/**
 * Un volcado con **al menos una fila en cada lista** de [ExportData], todas colgando de lo que deben
 * —un texto PDF `t1` con su mapa de páginas y su serie, la sesión `s1` que lo leyó de corrido, su fragmento
 * `b1`, el conjunto `qs1`, el ejercicio `d1`, el experimento `e1`, el cuestionario del libro `bq1` y el de
 * su capítulo `bq2`, y un marcador y un subrayado del texto—, así que [RestorePlan] lo deja entrar entero y
 * un texto que se caiga lo arrastra todo.
 *
 * Es la pieza de los tests de ida y vuelta de la v11: el volcado, la lectura y el plan se comprueban
 * contra **todas** las listas a la vez, y no contra una lista escrita a mano de las que existen. Lo usan
 * también `FullJsonReaderTest` y `RestorePlanTest`. Los instantes van en segundos enteros.
 */
internal object FullExport {
    private val SNAPSHOT = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null)
    private val T0 = Instant.parse("2026-09-28T10:00:00Z")

    /**
     * Cada lista de [data] por el nombre de su campo, que es el de su tabla en el volcado. **Solo las listas**: la
     * fuerza (fase 12) es otra base y va en su propio campo, [ExportData.strength], que tiene su guarda gemela
     * ([strengthListsOf]) contra las claves de su sección.
     */
    fun listsOf(data: ExportData): Map<String, List<*>> = ExportData::class.java.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .filter { List::class.java.isAssignableFrom(it.type) }
        .associate { field ->
            field.isAccessible = true
            field.name to (field.get(data) as List<*>)
        }

    /** Los campos de [ExportData] que no son una lista: tienen que ser exactamente los que esta guarda conoce. */
    fun nonListFieldsOf(): Set<String> = ExportData::class.java.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .filterNot { List::class.java.isAssignableFrom(it.type) }
        .map { it.name }
        .toSet()

    /** El nombre de su tabla en la sección de la fuerza, por el del campo de [StrengthExport]. */
    val STRENGTH_TABLE_OF_FIELD: Map<String, String> = mapOf(
        "sessions" to StrengthTables.SESSIONS,
        "sets" to StrengthTables.SETS,
        "reps" to StrengthTables.REPS,
        "doubts" to StrengthTables.DOUBTS,
        "bodyWeights" to StrengthTables.BODY_WEIGHTS,
    )

    /** Cada lista de la fuerza por el nombre de **su tabla** en la sección del volcado. */
    fun strengthListsOf(data: StrengthExport): Map<String, List<*>> = StrengthExport::class.java.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .associate { field ->
            field.isAccessible = true
            val table = STRENGTH_TABLE_OF_FIELD[field.name]
                ?: error("el campo ${field.name} de StrengthExport no tiene tabla en la sección: añádelo aquí")
            table to (field.get(data) as List<*>)
        }

    @Suppress("LongMethod") // una fila por tabla: el sentido del volcado es que no falte ninguna
    fun data(): ExportData = ExportData(
        texts = listOf(text()),
        textSegments = listOf(
            segment(id = "t1-c0", kind = SegmentKind.CHAPTER, label = "Capítulo 1 · Las mareas", hash = "h-c0"),
            segment(id = "t1-k0", kind = SegmentKind.CHUNK, label = "Trozo 1", hash = "h-k0"),
        ),
        sessions = listOf(session()),
        steps = listOf(
            SessionStepRecord(
                sessionId = "s1",
                stepIndex = 0,
                kind = BlockKind.RSVP,
                mode = ReadingMode.RSVP,
                status = StepStatus.DONE,
                textId = "t1",
                segmentId = "t1-k0",
                textGenre = TextGenre.DIVULGACION,
                textDifficultyScore = 0.5,
                difficultyFormulaId = "DIFFICULTY_1",
                config = SNAPSHOT,
                startedAt = T0.plusSeconds(3_600),
                completedAt = T0.plusSeconds(3_660),
                wordsPresented = 231,
                activeMillis = 46_800,
                nominalMillis = 46_200,
                nominalWpm = 300,
                achievedWpm = 296.5,
                continuedToEnd = true,
                sittingId = "tanda-1",
            ),
        ),
        blocks = listOf(
            BlockRecord(
                id = "b1", sessionId = "s1", orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
                startedAt = T0.plusSeconds(3_600), endedAt = T0.plusSeconds(3_660), nominalWpm = 300,
                achievedWpm = 296.5, wordsPresented = 231, charsPresented = 1_100, syllablesPresented = 480,
                itemsPresented = 231, activeMillis = 46_800, nominalMillis = 46_200, backtrackCount = 0,
                timingErrorMeanNanos = 400_000, timingJitterP95Nanos = 900_000, timingValid = true,
                timingErrorSignedNanos = 100_000, timingEventCount = 230, framePeriodNanos = 16_666_667,
                comprehension = null, comprehensionCorrected = null, accuracy = null,
                startWordIndex = 200, endWordIndex = 430, stepIndex = 0,
            ),
        ),
        segments = listOf(
            BlockSegmentRecord(
                blockId = "b1", segmentIndex = 0, nominalWpm = 300, startItem = 0, wordsPresented = 231,
                activeMillis = 46_800, nominalMillis = 46_200, timingErrorMeanNanos = 400_000,
                timingJitterP95Nanos = 900_000,
            ),
        ),
        events = listOf(
            InteractionRecord(
                blockId = "b1",
                segmentIndex = 0,
                atOffsetNanos = 5_000_000_000,
                type = InteractionType.PAUSE,
                wordIndex = 210,
                valueAfter = null,
            ),
        ),
        questions = listOf(question() to questionSet()),
        answers = listOf(
            AnswerRecord(
                sessionId = "s1", blockId = "b1", questionId = "q1", selectedIndex = 0, isCorrect = true,
                responseMillis = 4_200, confidence = 3, delayBucket = DelayBucket.IMMEDIATE, stepIndex = 0,
                answeredAt = T0.plusSeconds(3_700),
            ),
        ),
        timing = listOf(
            PresentationSampleRecord(
                blockId = "b1", segmentIndex = 0, itemIndex = 0, wordIndex = 200, itemChars = 6, itemWords = 1,
                nominalDurationNanos = 200_000_000, actualDurationNanos = 200_100_000, nominalOnsetNanos = 0,
                onsetOffsetNanos = 100_000, orpIndex = 2, orpStrategyId = "orp-prop-0.35", anchorRelaxed = false,
            ),
        ),
        drills = listOf(
            DrillResultRecord(
                id = "d1", sessionId = "s1", stepIndex = 0, drillType = DrillType.VISUAL_FIELD, level = 1,
                seed = 7L, wordPoolId = "FREQUENCYWORDS_ES_2018@50000", configJson = """{"staircaseTarget":0.8}""",
                frameNanos = 8_333_333L, displayRefreshHz = 120f, deviceModel = "Pixel 8", appVersionCode = 42,
                fixationFrames = 60, maskFrames = 12, trialCount = 1, correctCount = 1, staircaseTrialCount = 1,
                staircaseCorrectCount = 1, flaggedCount = 0, meanResponseMillis = 640.0, thresholdEstimate = 9.5,
                thresholdUnit = "DEGREES", thresholdMillis = null, thresholdCensoring = "NONE",
                censoredAtHardEnd = false, countedReversals = 1, stopReason = "STOPPED_EARLY", accuracy = 1.0,
                timingValid = true, powerSaveActive = false, eccentricityDeg = 9.5,
                eyeDistanceMethod = EyeDistanceMethod.USER_ENTERED, eyeDistanceCm = 35.0,
                startedAt = T0.plusSeconds(3_000), completedAt = T0.plusSeconds(3_120),
            ),
        ),
        drillTrials = listOf(
            DrillTrialRecord(
                drillResultId = "d1", trialIndex = 0, parameterValue = 9.5, stimulus = "«año» a 9°",
                expected = "año", given = "año", isCorrect = true, responseMillis = 600L,
                plannedStimulusFrames = 6, shownStimulusFrames = 6, stimulusNanos = 50_000_000L,
                maskNanos = 100_000_000L, flagged = false, flagReason = null, eccentricityDeg = 9.5,
                side = "RIGHT", drivesStaircase = true,
            ),
        ),
        fatigue = listOf(
            FatigueReportRecord(
                sessionId = "s1", visualFatigue = 2, mentalFatigue = 1, perceivedDifficulty = 3,
                concentration = 4, subvocalization = 2, note = "Algo cansado, ¿será la luz?",
                recordedAt = T0.plusSeconds(3_720), secondsSinceSessionEnd = 60,
            ),
        ),
        probes = listOf(
            RetentionProbeRecord(
                id = "p1", originSessionId = "s1", originBlockId = "b1", scheduledFor = T0.plusSeconds(90_000),
                completedAt = null, delayBucket = DelayBucket.HOURS_24, score = null, questionSetId = "qs1",
                notifiedAt = null,
            ),
        ),
        discontinuities = listOf(
            DeviceDiscontinuityRecord(
                detectedAt = T0.minusSeconds(86_400),
                fromDeviceModels = listOf("Pixel 6"),
                toDeviceModel = "Pixel 8",
            ),
        ),
        experiments = listOf(experiment()),
        experimentSlots = listOf(
            ExperimentSlotRecord(
                id = "sl1",
                runId = "e1",
                sessionIndex = 0,
                arm = ReadingMode.RSVP.name,
                textId = "t1",
                segmentId = "t1-k0",
                sessionId = "s1",
            ),
        ),
        transfers = listOf(
            TransferTestRecord(
                id = "tt1", sessionId = "s1", stepIndex = 0, probe = 2, textId = "t1", segmentId = "t1-k0",
                referenceSegmentId = null, difficultyDelta = null, lengthRatio = null, matched = null,
            ),
        ),
        bookQuizzes = listOf(bookQuiz(), chapterQuiz()),
        bookQuizItems = listOf(answeredItem(), blankItem()),
        bookmarks = listOf(bookmark()),
        highlights = listOf(highlight()),
        adaptiveStates = listOf(
            AdaptiveStateRecord(
                bucket = BUCKET, priorAsymptote = 0.9, priorW50 = 520.0, priorSlope = 0.012, w50 = 505.5,
                slope = 0.011, asymptote = 0.88, fitConfidence = 0.4, observationCount = 7,
                currentTargetWpm = 325, sustainableWpm = 310, sustainableWpmError = 40, plateauDetected = false,
                plateauWpm = null, lastComprehension = 0.8333333333333334, consecutiveHighComprehension = 1,
                consecutiveLowComprehension = 0, sessionsSinceProbe = 2, fatigueCap = null,
                updatedAt = T0.plusSeconds(3_700),
            ),
        ),
        adaptiveUpdates = listOf(
            AdaptiveUpdateRecord(
                id = "au1", sessionId = "s1", bucket = BUCKET, observedWpm = null, observedComprehensionRaw = null,
                observedComprehensionCorrected = null, observationWeight = 0.0, reason = "NOT_MEASURED",
                targetBefore = 325, targetAfter = 325, sustainableWpm = 310, sustainableWpmError = 40,
                fitConfidence = 0.4, observationCount = 7, curveActive = true, plateauDetected = false,
                probeNext = false, probeWpm = null, fatigueAdvice = emptyList(), plateauAdvice = emptyList(),
                recordedAt = T0.plusSeconds(3_700),
            ),
        ),
        levels = listOf(
            LevelProgressRecord(
                levelId = 1,
                unlockedAt = T0,
                completedAt = null,
                sessionsCompleted = 7,
                bestComprehension = 0.8,
                bestSustainableWpm = 380,
            ),
        ),
        profiles = listOf(
            UserProfileRecord(
                id = "local", createdAt = T0, displayName = null, baselineWpm = 250, baselineComprehension = 0.7,
                baselineMeasuredAt = T0, currentLevel = 2, maxWpmEverRecorded = 410, bestComprehension = 0.9,
                totalSessions = 12, totalActiveMillis = 3_600_000, totalWordsProcessed = 48_000,
                preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED, fatigueStreak = 0,
            ),
        ),
        summaries = listOf(pendingSummary(), doneSummary()),
        strength = strength(),
    )

    /**
     * Una fila en cada lista de la fuerza (fase 12), coherentes entre sí: la serie y la duda cuelgan de la sesión y
     * la rep de la serie, así que un plan de restauración sobre una base vacía las deja entrar todas. Con nulos
     * puestos donde la tabla los admite, para que un nulo que vuelva como otra cosa se vea.
     */
    @Suppress("LongMethod") // una fila por tabla, con todos sus campos
    fun strength(): StrengthExport {
        val capture = CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)
        val session = StrengthSessionRecord(
            id = "fs1",
            startedAt = T0,
            endedAt = T0.plusSeconds(2_460),
            endReason = StrengthEndReason.USER_STOPPED,
            recordedDurationMicros = 2_460_000_000,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 0,
            registryState = StrengthRegistryState.DEFINITIVE,
            definitiveAt = T0.plusSeconds(2_470),
            analyzerId = "fuerza-0.1+pose-x",
            analyzerThresholdsHash = "h-umbrales",
            unreliable = false,
            uploadState = StrengthUploadState.NOT_NEEDED,
            uploadAttempts = 0,
            uploadLastError = null,
            uploadLastAttemptAt = null,
            videoFileName = null,
            videoDeletedAt = T0.plusSeconds(2_480),
            deviceModel = "samsung SM-X620",
            appVersionCode = 3,
            config = StrengthPreferences().snapshot(capture),
        )
        val set = StrengthSetRecord(
            id = "fset1",
            sessionId = "fs1",
            orderIndex = 0,
            exercise = StrengthExercise.SQUAT,
            exerciseOrigin = FieldOrigin.DETECTED,
            exerciseConfidence = 0.97,
            startMicros = 12_000_000,
            endMicros = 31_500_000,
            detectedRepCount = 6,
            repCount = 5,
            repCountOrigin = FieldOrigin.CORRECTED,
            repCountConfidence = 0.61,
            loadKg = 100.0,
            loadOrigin = LoadOrigin.DETECTED,
            detectedLoadKg = 100.0,
            loadConfidence = 0.93,
            discsRead = "20+20|20+20",
            clipName = "fs1-0.mp4",
            clipSha256 = "ab12",
        )
        val rep = StrengthRepRecord(
            setId = "fset1",
            repIndex = 0,
            startMicros = 12_000_000,
            turnMicros = 13_900_000,
            endMicros = 15_100_000,
            confidence = 0.95,
            bottomReached = null,
            topReached = true,
            meanConcentricVelocityCmPerS = 41.5,
            rangeOfMotionCm = null,
        )
        val doubt = StrengthDoubtRecord(
            id = "fd1",
            sessionId = "fs1",
            setId = "fset1",
            setStartMicros = 12_000_000,
            kind = DoubtKind.REPS,
            raisedBy = DoubtRaisedBy.DETECTOR,
            moment = DoubtMoment.REST,
            confidence = 0.61,
            detected = "6",
            answer = "5",
            outcome = DoubtOutcome.CORRECTED,
            askedAt = T0.plusSeconds(40),
            answeredAt = T0.plusSeconds(55),
            reaskOf = null,
        )
        return StrengthExport(
            sessions = listOf(session),
            sets = listOf(set),
            reps = listOf(rep),
            doubts = listOf(doubt),
            bodyWeights = listOf(BodyWeightRecord(id = "bw1", recordedAt = T0.minusSeconds(3_600), kg = 72.5)),
        )
    }

    private val BUCKET = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

    /**
     * Un PDF importado desde la v11: tiene su mapa de páginas, que es lo que la columna nueva guarda. Y una
     * serie, de la v12, para que su viaje de ida y vuelta se compruebe con un valor y no con el nulo de siempre.
     */
    fun text() = TextRecord(
        id = "t1",
        title = "El libro de las mareas",
        author = "Ana Pérez",
        source = TextSource.PDF,
        originalUri = "content://documentos/mareas.pdf",
        contentPath = "texts/t1.txt",
        contentHash = "h-t1",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER,
        wordCount = 900,
        charCount = 4_500,
        syllableCount = 1_900,
        sentenceCount = 45,
        paragraphCount = 9,
        inflesz = 62.5,
        fernandezHuerta = 70.1,
        meanWordLength = 5.0,
        meanSentenceLength = 20.0,
        rareWordRatio = 0.04,
        lexiconId = "lex-1",
        difficultyScore = 0.5,
        ocrUsed = false,
        extractionQuality = 0.97,
        importedAt = T0,
        lastOpenedAt = T0.plusSeconds(3_600),
        isCurated = false,
        reservedFor = "NONE",
        sourcePageCount = 2,
        pageMap = "pm1:0,0;1,431",
        series = "Las mareas del norte",
        seriesIndex = 2.0,
    )

    private fun segment(
        id: String,
        kind: SegmentKind,
        label: String,
        hash: String,
    ) = TextSegmentRecord(
        id = id,
        textId = "t1",
        kind = kind,
        label = label,
        orderIndex = 0,
        charStart = 0,
        charEnd = 2_000,
        contentHash = hash,
        wordCount = 431,
        syllableCount = 900,
        difficultyScore = 0.5,
        genreOverride = null,
        hasQuestionSet = true,
        charCount = 1_800,
    )

    /**
     * Un trozo leído de corrido: una **continuación** que terminó su trozo —`continuedToEnd` y no
     * `completed`— dentro de una tanda. Sin comprensión, como toda sesión de una tanda.
     */
    fun session() = SessionRecord(
        id = "s1",
        profileId = "local",
        startedAt = T0.plusSeconds(3_600),
        endedAt = T0.plusSeconds(3_660),
        mode = ReadingMode.RSVP,
        textId = "t1",
        segmentId = "t1-k0",
        levelId = null,
        plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name,
        experimentRunId = null,
        experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.5,
        difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 231,
        charsPresented = 1_100,
        syllablesPresented = 480,
        activeMillis = 46_800,
        nominalWpm = 300,
        nominalMillis = 46_200,
        achievedWpm = 296.5,
        comprehension = null,
        comprehensionCorrected = null,
        effectiveWpm = null,
        scoreFormulaId = "NONE",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 1,
        speedAdjustCount = 0,
        completed = false,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = true,
        timingJitterP95Nanos = 900_000,
        displayRefreshHz = 60f,
        deviceModel = "Pixel 8",
        appVersionCode = 42,
        config = SNAPSHOT,
        continuedToEnd = true,
        sittingId = "tanda-1",
    )

    private fun questionSet() = QuestionSetRecord(
        id = "qs1",
        segmentId = "t1-k0",
        segmentHash = "h-k0",
        generatorId = "REMOTE_LLM",
        generatorVersion = "ollama-p1/qwen3.5:9b+book-chunk",
        qualityTier = QualityTier.B,
        variant = null,
        createdAt = T0.plusSeconds(4_000),
        language = "es",
    )

    private fun question() = QuestionRecord(
        id = "q1",
        questionSetId = "qs1",
        orderIndex = 0,
        type = QuestionType.INFERENCE,
        stem = "¿Por qué suben dos veces al día las mareas?",
        options = listOf("Por la Luna", "Por el viento", "Por la sal", "Por los ríos"),
        correctIndex = 0,
        optionCount = 4,
        sourceCharStart = 120,
        sourceCharEnd = 240,
        isTrap = false,
    )

    private fun experiment() = ExperimentRunRecord(
        id = "e1",
        templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        name = "¿Me sirve el RSVP?",
        hypothesis = "Leeré más rápido con la misma comprensión.",
        prediction = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 20.0,
        ),
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name),
        plannedSessionsPerArm = 12,
        textAssignmentSeed = 7L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
        chunkWordsPerFixation = null,
        deviceModel = "Pixel 8",
        appVersionCode = 42,
        startedAt = T0.minusSeconds(3_600),
        endedAt = T0.plusSeconds(7_200),
        conclusion = null,
    )

    /** Entregado: sus dos preguntas llevan la respuesta, una respondida y otra en blanco. */
    fun bookQuiz() = BookQuizRecord(
        id = "bq1",
        textId = "t1",
        seed = 1_234_567_890_123L,
        selectionId = "book_quiz_v1",
        createdAt = T0.plusSeconds(5_000),
        completedAt = T0.plusSeconds(5_300),
        bookFinished = false,
        chunksRead = 1,
        chunkCount = 2,
        chunksPending = 0,
    )

    /**
     * El del capítulo `t1-c0` (v12, G595), sin entregar y sin preguntas: su alcance y su capítulo son lo que
     * el reenlace tiene que reescribir y el volcado devolver.
     */
    fun chapterQuiz() = BookQuizRecord(
        id = "bq2",
        textId = "t1",
        seed = 42L,
        selectionId = "book_quiz_chapter_v1",
        createdAt = T0.plusSeconds(5_400),
        completedAt = null,
        bookFinished = false,
        chunksRead = 1,
        chunkCount = 1,
        chunksPending = 0,
        scope = BookQuizScope.CHAPTER,
        chapterSegmentId = "t1-c0",
    )

    /** Un marcador del texto `t1`, con una cita con raya de diálogo, comillas latinas y una coma. */
    fun bookmark() = BookmarkRecord(
        id = "m1",
        textId = "t1",
        bodyOffset = 431,
        quote = "—¿Y si la marea no vuelve? —preguntó, «por si acaso».",
        createdAt = T0.plusSeconds(3_700),
    )

    /**
     * Un subrayado verde del texto `t1` con su nota, cambiado después de hacerlo: la cita lleva un salto de
     * línea y la nota comillas rectas, que son lo que un CSV tiene que entrecomillar.
     */
    fun highlight() = HighlightRecord(
        id = "h1",
        textId = "t1",
        startOffset = 120,
        endOffset = 240,
        quote = "La Luna tira del agua,\ndos veces al día.",
        color = HighlightColor.GREEN,
        note = "Vuelve en el capítulo 7, \"la marea\".",
        createdAt = T0.plusSeconds(3_650),
        updatedAt = T0.plusSeconds(3_800),
    )

    /** De trozo, con su evidencia, respondida y acertada; las opciones en el orden en que se enseñaron. */
    fun answeredItem() = BookQuizItemRecord(
        quizId = "bq1",
        orderIndex = 0,
        questionId = "q1",
        questionSetId = "qs1",
        level = SummaryLevel.CHUNK,
        chapterSegmentId = "t1-c0",
        chapterOrder = 0,
        chapterLabel = "Capítulo 1 · Las mareas",
        evidenceSegmentId = "t1-k0",
        type = QuestionType.INFERENCE,
        stem = "¿Por qué suben dos veces al día las mareas?",
        options = listOf("Por los ríos", "Por la Luna", "Por el viento", "Por la sal"),
        optionOrder = listOf(3, 0, 1, 2),
        correctIndex = 1,
        sourceCharStart = 120,
        sourceCharEnd = 240,
        selectedIndex = 1,
        isCorrect = true,
        responseMillis = 5_300,
        answeredAt = T0.plusSeconds(5_300),
    )

    /** De capítulo, sin evidencia ni título, y **en blanco**: `selectedIndex` nulo e `isCorrect` false. */
    fun blankItem() = BookQuizItemRecord(
        quizId = "bq1",
        orderIndex = 1,
        questionId = "q2",
        questionSetId = "qs2",
        level = SummaryLevel.CHAPTER,
        chapterSegmentId = "t1-c0",
        chapterOrder = 0,
        chapterLabel = "",
        evidenceSegmentId = null,
        type = QuestionType.MAIN_IDEA,
        stem = "¿De qué trata el capítulo?",
        options = listOf("De la Luna", "De las mareas", "Del viento", "De los barcos"),
        optionOrder = listOf(0, 1, 2, 3),
        correctIndex = 1,
        sourceCharStart = null,
        sourceCharEnd = null,
        selectedIndex = null,
        isCorrect = false,
        responseMillis = 0,
        answeredAt = T0.plusSeconds(5_300),
    )

    /** Pendiente tras un intento que no llegó al PC: sin resumen, sin modelo y sin terminar. */
    fun pendingSummary() = TextSummaryRecord(
        id = "t1/CHUNK/0",
        textId = "t1",
        level = SummaryLevel.CHUNK,
        segmentId = "t1-k0",
        orderIndex = 0,
        segmentHash = "h-k0",
        status = SummaryStatus.PENDING,
        attempts = 1,
        lastError = "UNREACHABLE: timeout",
        summary = null,
        model = null,
        promptVersion = null,
        enqueuedAt = T0.plusSeconds(3_700),
        lastAttemptAt = T0.plusSeconds(3_800),
        completedAt = null,
        questionSetId = null,
    )

    /** Terminada, con su resumen, su procedencia y el conjunto que dejó. */
    fun doneSummary() = TextSummaryRecord(
        id = "t1/CHAPTER/0",
        textId = "t1",
        level = SummaryLevel.CHAPTER,
        segmentId = "t1-c0",
        orderIndex = 0,
        segmentHash = "h-c0",
        status = SummaryStatus.DONE,
        attempts = 0,
        lastError = null,
        summary = "Las mareas suben y bajan por la atracción de la Luna.",
        model = "qwen3.5:9b",
        promptVersion = "ollama-p1",
        enqueuedAt = T0.plusSeconds(3_700),
        lastAttemptAt = T0.plusSeconds(3_900),
        completedAt = T0.plusSeconds(3_900),
        questionSetId = "qs2",
    )
}
