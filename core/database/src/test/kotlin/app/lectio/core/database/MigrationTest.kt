package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lectio.core.database.dao.TextReadingRow
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.database.entity.UserProfileEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.TimingModeId
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Migraciones con las bases reales de cada versión anterior (docs/03 §4), creadas desde los
 * esquemas exportados en `core/database/schemas/`. Cada versión nueva añade aquí su caso: crear
 * la anterior con datos, migrar y comprobar que las sesiones antiguas siguen leyéndose, con
 * centinela en las columnas nuevas. Las dos bases, `lectio.db` y `timing.db`, llevan cada una su
 * helper y sus casos: sus versiones avanzan por separado.
 *
 * Las filas de una versión anterior se escriben en SQL y con los valores tal como los guardaba
 * aquella versión (enums por nombre, instantes en milisegundos, booleanos 0/1, los pesos en
 * JSON), no con las entidades de hoy: son un registro de lo que hay en el móvil del usuario.
 *
 * El helper va con `AndroidSQLiteDriver` y no con el constructor de `SupportSQLiteOpenHelper`:
 * `SupportSQLiteDriver` compara rutas cortando por `/` y en Windows falla antes de abrir nada
 * (androidx.sqlite 2.6, comprobado el 18-09-2026). En el CI, que es Linux, daría igual.
 */
// Un caso por salto de versión, cada uno con las filas de su época escritas en SQL: partir la clase
// separaría los casos del helper y de los datos de ejemplo que comparten.
@Suppress("LargeClass")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = context.getDatabasePath("migration-test.db")
    private val timingFile = context.getDatabasePath("timing-migration-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        file,
        AndroidSQLiteDriver(),
        LectioDatabase::class,
    )

    @get:Rule
    val timingHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        timingFile,
        AndroidSQLiteDriver(),
        TimingDatabase::class,
    )

    @Test
    fun unaBaseVaciaDeLaVersion1MigraHastaLaUltimaYRoomLaAbre() = runTest {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(LectioDatabase.VERSION, LectioDatabase.MIGRATIONS.toList()).close()
        val db = openLectio()
        db.textDao().findByHash("nada").shouldBeNull()
        db.close()
    }

    @Test
    fun laVersion1ConUnTextoYUnaSesionMigraALa2SinPerderNada() = runTest {
        helper.createDatabase(1).use { v1 ->
            v1.insert("text", V1_TEXT)
            v1.insert("session", V1_SESSION)
        }
        helper.runMigrationsAndValidate(2, listOf(LectioDatabase.MIGRATION_1_2)).use { v2 ->
            // la columna nueva nace nula: en la v1 todos los textos estaban en la biblioteca
            v2.prepare("SELECT removedAt IS NULL FROM text WHERE id = 't1'").use {
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe 1L
            }
            v2.prepare("SELECT COUNT(*) FROM text_segment").use {
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe 0L
            }
        }

        val db = openLectio()
        db.textDao().get("t1") shouldBe expectedText
        db.textDao().observeAll().first() shouldContainExactly listOf(expectedText)
        db.sessionDao().get("s1") shouldBe expectedSession
        db.sessionDao().hasSessions("t1").shouldBeTrue()

        // text_segment se puede usar, con su clave ajena y su CASCADE
        db.textDao().insertSegments(listOf(segmentEntity("t1", SegmentKind.CHUNK, 0)))
        db.textDao().segmentsOf("t1", SegmentKind.CHUNK).map { it.id } shouldContainExactly listOf("t1-chunk-0")
        db.textDao().insertWithSegments(textEntity("t2", "h2"), listOf(segmentEntity("t2", SegmentKind.CHAPTER, 0)))
        db.textDao().delete("t2") shouldBe 1
        db.textDao().observeSegmentsOf("t2").first().shouldBeEmpty()
        // el texto de la v1 tiene una sesión: no se borra, se quita de la biblioteca
        db.textDao().delete("t1") shouldBe 0
        db.textDao().markRemoved("t1", Instant.ofEpochMilli(1_758_200_000_000)) shouldBe 1
        db.textDao().observeAll().first().shouldBeEmpty()
        db.close()
    }

    /**
     * La v3 (auditoría del modelo de datos): la procedencia de la importación, los caracteres de cada
     * segmento y el índice de `session.segmentId`. Lo que se comprueba es que las filas de la v2 siguen
     * legibles y que las columnas nuevas llegan con su **centinela**, no con el valor por defecto de hoy
     * (docs/03 §4): lo que decidió aquella importación es irrecuperable, porque el fichero original no
     * se copia (docs/10 §28a), y hay que poder distinguir «no lo sabemos» de un valor real.
     */
    @Test
    fun laVersion2ConUnTextoUnSegmentoYUnaSesionMigraALa3ConSusCentinelas() = runTest {
        helper.createDatabase(2).use { v2 ->
            v2.insert("text", V2_TEXT)
            v2.insert("text_segment", V2_SEGMENT)
            v2.insert("session", V2_SESSION)
        }
        helper.runMigrationsAndValidate(3, listOf(LectioDatabase.MIGRATION_2_3)).use { v3 ->
            v3.prepare(
                "SELECT cleanersDisabled, hyphenJoinsApplied, hyphenJoinsConfirmed, hyphenJoinsRejected, " +
                    "manuallyEdited, pipelineVersion, sourcePages IS NULL, sourcePageCount IS NULL, " +
                    "qualityFormulaId, difficultyFormulaId, genreSuggested IS NULL FROM text WHERE id = 't1'",
            ).use {
                it.step().shouldBeTrue()
                it.getText(0) shouldBe "UNKNOWN" // "" sería «ninguno apagado», que no es lo que sabemos
                it.getLong(1) shouldBe -1L // aplicadas: 0 sería «la cadena no unió nada»
                it.getLong(2) shouldBe -1L
                it.getLong(3) shouldBe -1L
                it.getLong(4) shouldBe 0L // un booleano no tiene centinela: lo dice pipelineVersion
                it.getText(5) shouldBe "UNKNOWN"
                // en los tres nulos que siguen, el null es también un valor legítimo de la v3: quien
                // dice que la fila es de la v2 es pipelineVersion
                it.getLong(6) shouldBe 1L
                it.getLong(7) shouldBe 1L
                it.getText(8) shouldBe "UNKNOWN"
                it.getText(9) shouldBe "UNKNOWN"
                it.getLong(10) shouldBe 1L
            }
            v3.prepare("SELECT charCount FROM text_segment WHERE id = 'g1'").use {
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe -1L // no se midió entonces
            }
            // el índice que sostiene la guarda de los trozos (hasReadSegments, deleteSegmentsOf)
            v3.prepare("SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = ?").use {
                it.bindText(1, "index_session_segmentId")
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe 1L
            }
        }

        val db = openLectio()
        db.textDao().get("t1") shouldBe expectedText
        db.textDao().segmentsOf("t1", SegmentKind.CHUNK) shouldContainExactly listOf(expectedSegment)
        db.sessionDao().get("s1") shouldBe expectedSession.copy(segmentId = "g1")
        // la sesión de la v2 leyó ese trozo: los segmentos del texto ya no se cambian
        db.textDao().hasReadSegments("t1").shouldBeTrue()
        db.textDao().replaceSegments("t1", emptyList()) shouldBe false
        db.textDao().observeSegmentsOf("t1").first().map { it.id } shouldContainExactly listOf("g1")
        db.close()
    }

    @Test
    fun laVersion3ConUnaSesionMigraALa4ConLasTablasDeComprensionYSusCentinelas() = runTest {
        helper.createDatabase(3).use { v3 ->
            v3.insert("text", V3_TEXT)
            v3.insert("text_segment", V3_SEGMENT)
            v3.insert("session", V3_SESSION)
        }
        helper.runMigrationsAndValidate(4, listOf(LectioDatabase.MIGRATION_3_4)).use { v4 ->
            v4.prepare(
                "SELECT difficultyFormulaId, cfg_questionsPerBlock, cfg_optionCount FROM session WHERE id = 's1'",
            ).use {
                it.step().shouldBeTrue()
                // la única fórmula de dificultad que ha existido: en una fila de la v3 no hay nada
                // que no sepamos, asi que aqui el centinela es el valor y no "UNKNOWN"
                it.getText(0) shouldBe "DIFFICULTY_1"
                // y aquí sí hace falta centinela de verdad: esa sesión no midió comprensión, no tuvo
                // preguntas y por tanto no hubo cuatro opciones. Un 4 afirmaría la *k* de una
                // corrección por azar que nadie hizo (docs/04 §7.1)
                it.getLong(1) shouldBe -1L
                it.getLong(2) shouldBe -1L
            }
            listOf("question_set", "question", "answer").forEach { tabla ->
                v4.prepare("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?").use {
                    it.bindText(1, tabla)
                    it.step().shouldBeTrue()
                    it.getLong(0) shouldBe 1L
                }
            }
            // la fase 7 traerá retention_probe con su propia migración: hoy no existe
            v4.prepare("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'retention_probe'").use {
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe 0L
            }
        }

        val db = openLectio()
        db.sessionDao().get("s1") shouldBe expectedSession.copy(
            segmentId = "g1",
            config = expectedSession.config.copy(questionsPerBlock = -1, optionCount = -1),
        )
        db.questionDao().setsForSegment("hash-g1").shouldBeEmpty()
        db.close()
    }

    @Test
    fun laVersion4ConUnTextoMigraALa5ConSuReservaSinSaber() = runTest {
        helper.createDatabase(4).use { v4 ->
            v4.insert("text", V3_TEXT)
        }
        helper.runMigrationsAndValidate(5, listOf(LectioDatabase.MIGRATION_4_5)).use { v5 ->
            v5.prepare("SELECT reservedFor FROM text WHERE id = 't1'").use {
                it.step().shouldBeTrue()
                // Centinela y no "NONE": el corpus se carga desde la fase 3, así que se **podría**
                // deducir que ninguna fila de la v4 estaba reservada. Deducirlo y escribirlo sería
                // afirmar algo que la v4 no guardó, y dentro de un año nadie distinguiría lo
                // deducido de lo medido (docs/03 §4).
                it.getText(0) shouldBe "UNKNOWN"
            }
        }

        val db = openLectio()
        db.textDao().get("t1")!!.reservedFor shouldBe "UNKNOWN"
        db.close()
    }

    /**
     * La v6 (fase 5): `session.role` y las cinco tablas del adaptativo. Tres sesiones de la v5 —una
     * medida y dentro del análisis, una medida pero excluida y una sin medir y abierta— para ver que
     * el perfil suma lo que tiene que sumar y nada más: las cerradas cuentan en los totales, y el
     * mejor WPM y la mejor comprensión salen solo de la medida no excluida (CLAUDE.md, regla 2).
     */
    @Test
    fun laVersion5ConTresSesionesMigraALa6ConSuPerfilSusNivelesYElPapelSinSaber() = runTest {
        helper.createDatabase(5).use { v5 ->
            v5.insert("text", V5_TEXT)
            v5.insert("text", V5_TEXT + mapOf("id" to "t2", "title" to "Otro texto", "contentHash" to "hash-t2"))
            v5.insert("session", V5_MEASURED_SESSION)
            v5.insert("session", V5_EXCLUDED_SESSION)
            v5.insert("session", V5_OPEN_SESSION)
        }
        val migration = LectioDatabase.migration5To6(Clock.fixed(MIGRATED_AT, ZoneOffset.UTC))
        helper.runMigrationsAndValidate(6, listOf(migration)).use { v6 ->
            // el papel llega con centinela y no con STANDARD, aunque se pudiera deducir que ninguna
            // fue sondeo: es el criterio de reservedFor en la v5, lo deducido no se confunde con lo medido
            v6.prepare("SELECT COUNT(*) FROM session WHERE role = 'UNKNOWN'").use {
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe 3L
            }
            v6.assertLocalProfileSummedFromSessions()
            v6.assertNineLevelsWithTheFirstUnlocked()
            // las otras tres nacen vacías, que es la verdad: nadie declaró fatiga ni hubo controlador
            listOf("fatigue_report", "adaptive_state", "adaptive_update").forEach { tabla ->
                v6.prepare("SELECT COUNT(*) FROM `$tabla`").use {
                    it.step().shouldBeTrue()
                    it.getLong(0) shouldBe 0L
                }
            }
            // lo que la v6 ganó antes de congelarse: el prior del bucket, sin el que el estado no se
            // reproduce, y el WPM del sondeo, que la sesión siguiente necesita. Room ya valida el
            // esquema contra 6.json; esto dice con nombres qué se completó y que no admite nulos
            v6.columns("adaptive_state") shouldContainAll listOf(
                "priorAsymptote" to true,
                "priorW50" to true,
                "priorSlope" to true,
            )
            v6.columns("adaptive_update") shouldContain ("probeWpm" to false)
            v6.columns("user_profile") shouldContain ("fatigueStreak" to true)
        }

        val db = openLectio()
        val measured = db.sessionDao().get("s1")!!
        measured.role shouldBe SessionRole.NOT_RECORDED
        SessionRole.of(measured.role).shouldBeNull()
        measured.comprehension shouldBe 0.85
        withClue("una sesión medida y completa migra dentro del análisis, como estaba") {
            measured.excludedFromAnalysis.shouldBeFalse()
        }
        db.profileDao().get("local") shouldBe UserProfileEntity(
            id = "local", createdAt = Instant.ofEpochMilli(1_758_050_000_000), displayName = null, baselineWpm = null,
            baselineComprehension = null, baselineMeasuredAt = null, currentLevel = 1, maxWpmEverRecorded = 271,
            bestComprehension = 0.85, totalSessions = 2, totalActiveMillis = 300_000, totalWordsProcessed = 1_312,
            // centinela: la migración no ve los ajustes, y un 1 sería el valor por defecto de hoy
            preferredWordsPerFixation = -1,
            // un hecho, no un centinela: antes de la v6 no había informes de fatiga que contar
            fatigueStreak = 0,
        )
        db.levelDao().observeAll().first().map { it.levelId to (it.unlockedAt != null) } shouldContainExactly
            (1..LectioDatabase.LEVEL_COUNT).map { it to (it == 1) }
        db.fatigueDao().observeAll().first().shouldBeEmpty()
        db.close()
    }

    /**
     * La v7 (fase 6): toda sesión pasa a tener pasos (docs/03 §2.4). Tres sesiones de la
     * v6 —una cerrada y medida del programa con dos fragmentos, una abierta con uno, y una cerrada sin
     * ninguno—, con los tramos, los eventos y las respuestas que cuelgan de ellas. El paso 0 de cada una
     * tiene que salir igual a ella campo a campo, y nada de lo que había puede perderse en cascada.
     */
    @Test
    fun laVersion6ConTresSesionesYSusFragmentosMigraALa7ConElPasoCeroDeCadaUna() = runTest {
        helper.createDatabase(6).use { v6 ->
            v6.insert("text", V5_TEXT)
            v6.insert("text", V5_TEXT + mapOf("id" to "t2", "title" to "Otro texto", "contentHash" to "hash-t2"))
            v6.insert("text_segment", V3_SEGMENT)
            v6.insert("text_segment", V3_SEGMENT + mapOf("id" to "g2", "orderIndex" to 1, "contentHash" to "hash-g2"))
            listOf(V6_CLOSED_SESSION, V6_OPEN_SESSION, V6_WHOLE_TEXT_SESSION, V6_ABANDONED_SESSION).forEach {
                v6.insert("session", it)
            }
            // el segundo fragmento de s1 entra antes que el primero: el tipo lo decide el orden, no la fila
            listOf(V6_SECOND_BLOCK, V6_BLOCK, V6_OPEN_BLOCK).forEach { v6.insert("session_block", it) }
            V6_BLOCK_SEGMENTS.forEach { v6.insert("block_segment", it) }
            V6_EVENTS.forEach { v6.insert("interaction_event", it) }
            V6_ANSWERS.forEach { v6.insert("answer", it) }
        }
        helper.runMigrationsAndValidate(7, listOf(LectioDatabase.MIGRATION_6_7)).use { v7 ->
            v7.assertStepZeroOfEachSessionAndNothingLost()
        }

        val db = openLectio()
        val sessions = db.sessionDao()
        val closed = sessions.get("s1")!!
        closed shouldBe expectedSession.copy(
            segmentId = "g1", levelId = 1, plannedBy = SessionOrigin.LEVEL_PROGRAM, role = "STANDARD",
            comprehension = 0.85, comprehensionCorrected = 0.8, effectiveWpm = 216.4,
            scoreFormulaId = "chance_corrected_v1",
            config = expectedSession.config.copy(questionsPerBlock = 6, optionCount = 4),
        )
        // leído con Room, cada paso 0 es su sesión campo a campo; el tipo, el del primer fragmento o el del modo
        sessions.stepsOf("s1") shouldContainExactly listOf(stepZeroOf(closed, kind = BlockKind.RSVP_ORP))
        sessions.stepsOf("s2") shouldContainExactly listOf(stepZeroOf(sessions.get("s2")!!, kind = BlockKind.CHUNKED))
        sessions.stepsOf("s3") shouldContainExactly listOf(stepZeroOf(sessions.get("s3")!!, kind = BlockKind.REAL_TEXT))
        sessions.stepsOf("s4") shouldContainExactly listOf(stepZeroOf(sessions.get("s4")!!, kind = BlockKind.RSVP))
        sessions.step("s4", 0)!!.status shouldBe StepStatus.DONE
        sessions.step("s1", 0)!!.forLevel.shouldBeTrue()
        sessions.step("s2", 0)!!.status shouldBe StepStatus.PENDING
        db.blockDao().blocksOf("s1").map { it.id to it.stepIndex } shouldContainExactly listOf("b1" to 0, "b2" to 0)
        db.blockDao().segmentsOf("b1").size shouldBe 2
        db.blockDao().eventsOf("b1").size shouldBe 2
        db.answerDao().answersOf("s1").map { it.stepIndex to it.answeredAt }.toSet() shouldBe setOf(0 to null)

        // la biblioteca y las guardas dan lo mismo que cuando leían session
        sessions.completedSegmentIds("t1") shouldContainExactly listOf("g1")
        sessions.latestCompletedOfText("t1")!!.sessionId shouldBe "s1"
        sessions.hasSessions("t2").shouldBeTrue()
        sessions.observeReadingSummaries().first().associateBy { it.textId } shouldBe mapOf(
            "t1" to TextReadingRow("t1", Instant.ofEpochMilli(S2_STARTED_AT), 1, readWholeBeforeChunks = false),
            "t2" to TextReadingRow("t2", Instant.ofEpochMilli(S3_STARTED_AT), 0, readWholeBeforeChunks = true),
        )
        db.textDao().hasReadSegments("t1").shouldBeTrue()
        db.textDao().delete("t2") shouldBe 0

        // la única diferencia deliberada (docs/10 §103, precisado): la abierta se retoma desde su último
        // fragmento guardado, 40 minutos después de empezar, y no desde su comienzo
        val since = Instant.ofEpochMilli(S2_STARTED_AT + 35 * MINUTE)
        sessions.latestOpenSince(since)!!.id shouldBe "s2"
        sessions.openBefore(since).shouldBeEmpty()
        db.close()
    }

    /**
     * Una sesión de la v6 sin fragmentos toma el tipo de su modo, con la tabla que la migración lleva en
     * SQL: tiene que ser la misma que `SessionStepRecord.kindFor`, que es la que usa el espejo.
     */
    @Test
    fun unaSesionSinFragmentosTomaElTipoDeSuModoConLaMismaTablaQueElEspejo() = runTest {
        helper.createDatabase(6).use { v6 ->
            v6.insert("text", V5_TEXT)
            ReadingMode.entries.forEach { mode ->
                v6.insert("session", V6_SESSION + mapOf("id" to mode.name, "mode" to mode.name))
            }
        }
        helper.runMigrationsAndValidate(7, listOf(LectioDatabase.MIGRATION_6_7)).use { v7 ->
            val kinds = v7.prepare("SELECT sessionId, kind FROM session_step").use {
                buildMap { while (it.step()) put(it.getText(0), it.getText(1)) }
            }
            kinds shouldBe ReadingMode.entries.associate { it.name to SessionStepRecord.kindFor(it).name }
        }
    }

    /**
     * Una base **nueva** no pasa por [LectioDatabase.migration5To6], y sin [LectioDatabase.seed] los
     * niveles y el perfil no tendrían fila justo en la instalación limpia. Con `seed` nace con las
     * mismas filas que deja la migración sobre una base sin sesiones.
     */
    @Test
    fun unaBaseNuevaNaceConLosNueveNivelesYElPerfilLocal() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(MIGRATED_AT, ZoneOffset.UTC)))
            .build()
        db.levelDao().observeAll().first().map { it.levelId to it.unlockedAt } shouldContainExactly
            (1..LectioDatabase.LEVEL_COUNT).map { it to if (it == 1) MIGRATED_AT else null }
        db.profileDao().get("local") shouldBe UserProfileEntity(
            id = "local", createdAt = MIGRATED_AT, displayName = null, baselineWpm = null, baselineComprehension = null,
            baselineMeasuredAt = null, currentLevel = 1, maxWpmEverRecorded = 0, bestComprehension = null,
            // una instalación nueva tampoco ha dicho cuántas palabras por fijación prefiere
            totalSessions = 0, totalActiveMillis = 0, totalWordsProcessed = 0, preferredWordsPerFixation = -1,
            fatigueStreak = 0,
        )
        db.close()
    }

    @Test
    fun laVersion1DeTimingSeCreaDesdeSuEsquemaYRoomLaAbreSinMigrar() = runTest {
        timingHelper.createDatabase(1).close()
        timingHelper.runMigrationsAndValidate(TimingDatabase.VERSION, TimingDatabase.MIGRATIONS.toList()).close()
        val db = Room.databaseBuilder(context, TimingDatabase::class.java, timingFile.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(*TimingDatabase.MIGRATIONS)
            .build()
        db.timingDao().samplesOf("nada").shouldBeEmpty()
        db.close()
    }

    /**
     * La guarda de la regla 3 (CLAUDE.md) mira la lista que [LectioDatabase.build] registra en el
     * móvil, `migrations(clock)`, y no solo [LectioDatabase.MIGRATIONS]: un salto que falte en la
     * primera no lo cubre ningún test de migración y Room falla al abrir en el dispositivo.
     */
    @Test
    fun laVersion7MigraALa8ConLaTablaDeSondasVaciaYSuIndiceUnico() = runTest {
        helper.createDatabase(7).use { v7 ->
            withClue("en la v7 la tabla de sondas todavía no existe") {
                v7.count(TABLA_SONDAS) shouldBe 0L
            }
        }

        helper.runMigrationsAndValidate(8, listOf(LectioDatabase.MIGRATION_7_8)).use { v8 ->
            // `runMigrationsAndValidate` ya compara el esquema resultante con el `8.json` que exporta
            // Room: lo de aquí es lo que ese fichero no dice.
            withClue("la tabla nace: la v8 es lo único que la crea") {
                v8.count(TABLA_SONDAS) shouldBe 1L
            }
            withClue("y nace VACÍA: no hay filas antiguas que rellenar ni centinela que poner") {
                v8.count("SELECT COUNT(*) FROM retention_probe") shouldBe 0L
            }
            // Un solo índice, no dos: el compuesto empieza por `originSessionId`, así que sirve igual
            // para «las sondas de esta lectura» y el suelto de docs/03 §2.5 solo costaría escrituras.
            v8.prepare(INDICES_DE_SONDAS).use {
                it.step().shouldBeTrue()
                it.getLong(0) shouldBe 1L
            }
            // Y es ÚNICO, que es lo que hace idempotente programar una sonda: `insert` aborta en vez
            // de reemplazar, que borraría el resultado de una que ya se hubiera respondido.
            v8.prepare(SQL_DEL_INDICE_DE_SONDAS).use {
                it.step().shouldBeTrue()
                it.getText(0).contains("UNIQUE").shouldBeTrue()
            }
        }
    }

    /**
     * v8 → v9 (docs/10 §25d): la marca de cambio de dispositivo. La base de la v8 lleva un texto y una
     * sesión de **otro móvil** —el caso que la marca describe— para comprobar que la migración no las
     * toca: la tabla nace vacía y **no se deduce ninguna marca del histórico**, aunque de esas filas se
     * pudiera. Una fecha deducida no es la de una restauración (docs/03 §4).
     */
    @Test
    fun laVersion8MigraALa9ConLaTablaDeDiscontinuidadesVaciaYSinDeducirNingunaDelHistorico() = runTest {
        helper.createDatabase(8).use { v8 ->
            v8.insert("text", V8_TEXT)
            v8.insert("session", V8_SESSION)
            withClue("en la v8 la tabla de discontinuidades todavía no existe") {
                v8.count(TABLA_DISCONTINUIDADES) shouldBe 0L
            }
        }

        helper.runMigrationsAndValidate(9, listOf(LectioDatabase.MIGRATION_8_9)).use { v9 ->
            // `runMigrationsAndValidate` ya compara el esquema resultante con el `9.json` que exporta
            // Room: lo de aquí es lo que ese fichero no dice.
            withClue("la tabla nace: la v9 es lo único que la crea") {
                v9.count(TABLA_DISCONTINUIDADES) shouldBe 1L
            }
            withClue("y nace VACÍA, aunque el histórico traiga una sesión de otro móvil") {
                v9.count("SELECT COUNT(*) FROM device_discontinuity") shouldBe 0L
                v9.count("SELECT COUNT(*) FROM session WHERE deviceModel = 'Pixel 6'") shouldBe 1L
            }
            withClue("ningún índice propio: la clave primaria es el instante y las consultas ordenan por él") {
                v9.count(INDICES_DE_DISCONTINUIDADES) shouldBe 0L
            }
            withClue("la clave primaria es `detectedAt` y no admite nulo") {
                v9.columns("device_discontinuity") shouldContainExactly listOf(
                    "detectedAt" to true,
                    "fromDeviceModels" to true,
                    "toDeviceModel" to true,
                )
            }
        }

        withClue("y Room abre la base migrada sin perder la sesión de aquel móvil") {
            val db = openLectio()
            db.sessionDao().get("s8")?.deviceModel shouldBe "Pixel 6"
            db.discontinuityDao().observeAll().first().shouldBeEmpty()
            db.close()
        }
    }

    /**
     * v9 → v10 (fase 8): los experimentos (docs/08 §3) y la transferencia (§4.1). La base de la v9 lleva
     * un texto, una sesión y su paso —el histórico que la fase 8 va a medir— para comprobar que la
     * migración **no toca nada**: las tres tablas nacen vacías, con los índices que declaran sus
     * entidades y ni uno más, y con la única clave ajena que hay que tener.
     */
    @Test
    fun laVersion9MigraALa10ConLasTresTablasDeLaFase8VaciasYSusIndices() = runTest {
        helper.createDatabase(9).use { v9 ->
            v9.insert("text", V9_TEXT)
            v9.insert("session", V9_SESSION)
            v9.insertStepZeroOf(V9_SESSION)
            withClue("en la v9 las tres tablas de la fase 8 todavía no existen") {
                v9.count(TABLAS_DE_LA_FASE_8) shouldBe 0L
            }
        }

        helper.runMigrationsAndValidate(10, listOf(LectioDatabase.MIGRATION_9_10)).use { v10 ->
            // `runMigrationsAndValidate` ya compara el esquema resultante con el `10.json` que exporta
            // Room: lo de aquí es lo que ese fichero no dice.
            withClue("las tres tablas nacen: la v10 es lo único que las crea") {
                v10.count(TABLAS_DE_LA_FASE_8) shouldBe 3L
            }
            withClue("y nacen VACÍAS: no hay filas antiguas que rellenar ni centinela que poner") {
                listOf("experiment_run", "experiment_slot", "transfer_test").forEach { tabla ->
                    v10.count("SELECT COUNT(*) FROM `$tabla`") shouldBe 0L
                }
            }
            // Los tres de la plaza compran invariantes y no velocidad, y de ahí que sean ÚNICOS: el
            // reparto es idempotente (runId, sessionIndex), ningún experimento lee dos veces el mismo
            // trozo (runId, segmentId) y una sesión no puede cumplir dos plazas (sessionId, donde
            // SQLite admite varios nulos mientras la plaza está sin cumplir).
            v10.indicesOf("experiment_slot") shouldContainExactly listOf(
                "index_experiment_slot_runId_segmentId" to true,
                "index_experiment_slot_runId_sessionIndex" to true,
                "index_experiment_slot_sessionId" to true,
            )
            withClue("una prueba de transferencia por paso de lectura, y ningún índice más") {
                v10.indicesOf("transfer_test") shouldContainExactly listOf(
                    "index_transfer_test_sessionId_stepIndex" to true,
                )
            }
            withClue("ninguno en experiment_run: son un puñado de filas y las consultas las recorren") {
                v10.indicesOf("experiment_run").shouldBeEmpty()
            }
            // La plaza cuelga de su experimento con CASCADE —no significa nada sin él, y las dos se
            // escriben en la misma transacción—; la prueba de transferencia no cuelga de nada, como el
            // resto de tablas que apuntan a `session` o a un texto: guarda lo que se midió aunque el
            // texto se quite después.
            v10.foreignKeysOf("experiment_slot") shouldContainExactly listOf(
                ForeignKeyRow(table = "experiment_run", from = "runId", to = "id", onDelete = "CASCADE"),
            )
            v10.foreignKeysOf("transfer_test").shouldBeEmpty()
            withClue("nada del histórico se toca: el texto, la sesión y su paso siguen enteros") {
                v10.count("SELECT COUNT(*) FROM text") shouldBe 1L
                v10.count("SELECT COUNT(*) FROM session") shouldBe 1L
                v10.count("SELECT COUNT(*) FROM session_step") shouldBe 1L
            }
        }

        withClue("y Room abre la base migrada y lee la sesión de antes con su paso") {
            val db = openLectio()
            db.sessionDao().get("s9")?.deviceModel shouldBe "Pixel 6"
            db.sessionDao().stepsOf("s9").map { it.stepIndex } shouldContainExactly listOf(0)
            db.close()
        }
    }

    /**
     * v10 → v11 (fase 9): **una sola migración para las tres áreas de la fase**, y un solo caso que junta
     * lo que cada una comprueba. La base de la v10 lleva un texto pegado, un TXT y un PDF, una sesión de un
     * texto completada con su paso 0 y una sesión con plan cuyo paso 2 leyó un trozo del PDF, con su
     * fragmento. Lo que tiene que pasar:
     *
     * - lectura de corrido: `pageMap` es `'UNKNOWN'` **solo en el PDF** —el pegado y el TXT no tienen
     *   páginas, y el nulo lo dice—; `continuedToEnd` a 0 y `sittingId` nulo en cada sesión y en cada
     *   paso, que es el hecho de la v10 y no un valor por defecto; y ninguna otra columna cambia;
     * - resúmenes: `text_summary` nace vacía, con su índice único y sin claves ajenas;
     * - cuestionario: `book_quiz` y `book_quiz_item` nacen vacías, con sus índices y la clave ajena de la
     *   pregunta a su cuestionario en CASCADE.
     */
    @Test
    fun laVersion10MigraALa11ConElMapaDePaginasSoloEnLosPdfYLasTablasDeLaFase9Vacias() = runTest {
        val before = helper.createDatabase(10).use { v10 ->
            listOf(V10_TEXT, V10_TXT_TEXT, V10_PDF_TEXT).forEach { v10.insert("text", it) }
            v10.insert("session", V10_SESSION)
            v10.insertStepZeroOf(V10_SESSION)
            v10.insert("session", V10_PLAN_SESSION)
            V10_PLAN_STEPS.forEach { v10.insertStepZeroOf(V10_PLAN_SESSION, it) }
            v10.insert("session_block", V10_PLAN_BLOCK)
            withClue("en la v10 las tres tablas de la fase 9 todavía no existen") {
                v10.count(TABLAS_DE_LA_FASE_9) shouldBe 0L
            }
            HISTORY_TABLES.associateWith { v10.rowsOf(it) }
        }

        helper.runMigrationsAndValidate(11, listOf(LectioDatabase.MIGRATION_10_11)).use { v11 ->
            // `runMigrationsAndValidate` ya compara el esquema resultante con el `11.json` que exporta
            // Room: lo de aquí es lo que ese fichero no dice.
            v11.assertReadingColumnsOfV11(before)
            v11.assertSummaryQueueOfV11()
            v11.assertBookQuizTablesOfV11()
        }

        withClue("y Room abre la base migrada y la lee con las entidades de hoy") {
            val db = openLectio()
            db.textDao().get("tp")!!.pageMap shouldBe "UNKNOWN"
            db.textDao().get("t1")!!.pageMap.shouldBeNull()
            db.textDao().get("tx")!!.pageMap.shouldBeNull()
            val session = db.sessionDao().get("s10")!!
            session.continuedToEnd.shouldBeFalse()
            session.sittingId.shouldBeNull()
            db.sessionDao().stepsOf("p10").map { Triple(it.stepIndex, it.continuedToEnd, it.sittingId) } shouldBe
                listOf(Triple(0, false, null), Triple(2, false, null))
            // el progreso y el marcador salen de lo que ya había: el paso del plan dejó leído su trozo
            db.sessionDao().completedSegmentIds("tp") shouldContainExactly listOf("tp-chunk-0")
            db.blockDao().lastEndWordOfSegment("tp-chunk-0") shouldBe 399
            db.summaryDao().withStatus().shouldBeEmpty()
            db.bookQuizDao().openOf("tp", BookQuizScope.BOOK, chapterSegmentId = null).shouldBeNull()
            db.close()
        }
    }

    /**
     * v11 → v12 (fase 11): **una sola migración para toda la fase**, como la v11, y un solo caso. La base de
     * la v11 lleva el pegado y el PDF —este con su mapa de páginas—, una sesión de un texto de una tanda con
     * su paso 0, la sesión con plan de la v10 con su fragmento, y un cuestionario del libro con una pregunta.
     * Lo que tiene que pasar:
     *
     * - la serie, nula en todos los textos: hasta la v12 nadie la leía, y nulo es el hecho;
     * - el alcance de cada cuestionario, `BOOK` y sin capítulo: el hecho de la v11, que no tenía otro;
     * - los cuatro campos nuevos de la configuración congelada, **con centinela** en cada sesión y en cada
     *   paso —-1 el interlineado y nulos los tres booleanos—, porque aquellas sesiones pintaron con algo que
     *   no se guardó;
     * - ninguna otra columna de ninguna de esas tablas cambia;
     * - `bookmark` y `highlight` nacen vacías, con su índice de `textId` y su clave ajena al texto en CASCADE.
     */
    @Test
    fun laVersion11MigraALa12ConLaSerieYElAlcanceComoHechosYLaConfiguracionNuevaConCentinela() = runTest {
        val before = helper.createDatabase(11).use { v11 ->
            listOf(V11_TEXT, V11_PDF_TEXT).forEach { v11.insert("text", it) }
            v11.insert("session", V11_SESSION)
            v11.insertStepZeroOf(V11_SESSION)
            v11.insert("session", V11_PLAN_SESSION)
            V10_PLAN_STEPS.forEach { v11.insertStepZeroOf(V11_PLAN_SESSION, it) }
            v11.insert("session_block", V11_PLAN_BLOCK)
            v11.insert("book_quiz", V11_BOOK_QUIZ)
            v11.insert("book_quiz_item", V11_BOOK_QUIZ_ITEM)
            withClue("en la v11 las dos tablas de la fase 11 todavía no existen") {
                v11.count(TABLAS_DE_LA_FASE_11) shouldBe 0L
            }
            V11_HISTORY_TABLES.associateWith { v11.rowsOf(it) }
        }

        helper.runMigrationsAndValidate(12, listOf(LectioDatabase.MIGRATION_11_12)).use { v12 ->
            // `runMigrationsAndValidate` ya compara el esquema resultante con el `12.json` que exporta
            // Room: lo de aquí es lo que ese fichero no dice.
            v12.assertNewColumnsOfV12(before)
            v12.assertAnnotationTablesOfV12()
        }

        withClue("y Room abre la base migrada y la lee con las entidades de hoy") {
            val db = openLectio()
            db.textDao().get("tp")!!.let { pdf ->
                pdf.series.shouldBeNull()
                pdf.seriesIndex.shouldBeNull()
                pdf.pageMap shouldBe V11_PAGE_MAP
            }
            db.textDao().get("t1")!!.series.shouldBeNull()
            val notRecorded = listOf<Any?>(-1f, null, null, null)
            db.sessionDao().get("s11")!!.config.newInV12() shouldBe notRecorded
            db.sessionDao().get("p11")!!.config.newInV12() shouldBe notRecorded
            db.sessionDao().stepsOf("s11").map { it.config.newInV12() } shouldBe listOf(notRecorded)
            db.sessionDao().stepsOf("p11").map { it.config.newInV12() } shouldBe listOf(notRecorded, notRecorded)
            withClue("lo de la v11 sigue: la tanda y la continuación terminada") {
                db.sessionDao().get("s11")!!.let {
                    it.sittingId shouldBe "tanda-1"
                    it.continuedToEnd.shouldBeTrue()
                }
            }
            db.bookQuizDao().quiz("q11")!!.let { quiz ->
                quiz.scope shouldBe BookQuizScope.BOOK
                quiz.chapterSegmentId.shouldBeNull()
            }
            withClue("el cuestionario abierto de la v11 es el del libro, y no sale al pedir el de un capítulo") {
                db.bookQuizDao().openOf("tp", BookQuizScope.BOOK, chapterSegmentId = null)?.id shouldBe "q11"
                db.bookQuizDao().openOf("tp", BookQuizScope.CHAPTER, chapterSegmentId = "tp-chapter-0").shouldBeNull()
            }
            db.bookQuizDao().itemsOf("q11").map { it.questionId } shouldContainExactly listOf("qs-tp-0#0")
            db.bookmarkDao().observeOf("tp").first().shouldBeEmpty()
            db.highlightDao().observeOf("tp").first().shouldBeEmpty()
            db.close()
        }
    }

    /**
     * v12 → v13: el desplazamiento continuo del lector cómodo en la configuración congelada. La base de la v12
     * lleva el pegado y el PDF, una sesión de un texto con su paso 0 y la página **registrada** —interlineado,
     * justificado, guiones y animación, los cuatro de la v12 con valores de verdad—, y la sesión con plan con sus
     * dos pasos y su fragmento. Lo que tiene que pasar:
     *
     * - `cfg_continuousScroll` nace **nulo** en cada sesión y en cada paso, «no se registró», y admite nulo;
     * - ninguna otra columna cambia, tampoco los cuatro de la v12 que ya se registraban.
     */
    @Test
    fun laVersion12MigraALa13ConElDesplazamientoContinuoSinRegistrarYLoDemasIntacto() = runTest {
        val before = helper.createDatabase(12).use { v12 ->
            listOf(V11_TEXT, V11_PDF_TEXT).forEach { v12.insert("text", it) }
            v12.insert("session", V12_SESSION)
            v12.insertStepZeroOf(V12_SESSION)
            v12.insert("session", V12_PLAN_SESSION)
            V10_PLAN_STEPS.forEach { v12.insertStepZeroOf(V12_PLAN_SESSION, it) }
            v12.insert("session_block", V12_PLAN_BLOCK)
            withClue("en la v12 la columna todavía no existe") {
                v12.columns("session").map { it.first } shouldNotContain "cfg_continuousScroll"
            }
            HISTORY_TABLES.associateWith { v12.rowsOf(it) }
        }

        helper.runMigrationsAndValidate(13, listOf(LectioDatabase.MIGRATION_12_13)).use { v13 ->
            // `runMigrationsAndValidate` ya compara el esquema resultante con el `13.json` que exporta
            // Room: lo de aquí es lo que ese fichero no dice.
            listOf("session", "session_step").forEach { table ->
                withClue("$table: nulo en todas, «no se registró», y la columna admite nulo") {
                    v13.count("SELECT COUNT(*) FROM `$table` WHERE cfg_continuousScroll IS NULL") shouldBe
                        before.getValue(table).size.toLong()
                    v13.columns(table) shouldContain ("cfg_continuousScroll" to false)
                }
            }
            before.forEach { (table, rows) ->
                withClue("ninguna otra columna de $table cambia") {
                    val v12Columns = rows.first().keys
                    v13.rowsOf(table).map { row -> row.filterKeys { it in v12Columns } } shouldBe rows
                }
            }
        }

        withClue("y Room abre la base migrada y la lee con las entidades de hoy") {
            val db = openLectio()
            val recorded = listOf<Any?>(1.8f, true, false, true)
            db.sessionDao().get("s12")!!.config.let { config ->
                config.continuousScroll.shouldBeNull()
                config.newInV12() shouldBe recorded
            }
            db.sessionDao().stepsOf("s12").map { it.config.continuousScroll to it.config.newInV12() } shouldBe
                listOf(null to recorded)
            db.sessionDao().stepsOf("p12").map { it.config.continuousScroll } shouldBe listOf(null, null)
            db.sessionDao().get("p12")!!.config.continuousScroll.shouldBeNull()
            db.close()
        }
    }

    @Test
    fun cadaSaltoDeVersionTieneSuMigracion() {
        val expected = (1 until LectioDatabase.VERSION).map { it to it + 1 }
        val registered = LectioDatabase.migrations(Clock.fixed(MIGRATED_AT, ZoneOffset.UTC))
        registered.map { it.startVersion to it.endVersion } shouldContainExactly expected
        LectioDatabase.MIGRATIONS.map { it.startVersion to it.endVersion } shouldContainExactly expected
        val timingCovered = TimingDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        timingCovered shouldContainExactly (1 until TimingDatabase.VERSION).map { it to it + 1 }
    }

    private fun openLectio(): LectioDatabase =
        Room.databaseBuilder(context, LectioDatabase::class.java, file.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(*LectioDatabase.MIGRATIONS)
            .build()

    /** Las columnas de una tabla con si admiten nulo o no: `(nombre, NOT NULL)`, por `PRAGMA table_info`. */
    private fun SQLiteConnection.columns(table: String): List<Pair<String, Boolean>> = prepare(
        "PRAGMA table_info(`$table`)",
    ).use {
        buildList {
            while (it.step()) add(it.getText(1) to (it.getLong(3) == 1L))
        }
    }

    /**
     * Los índices **declarados** de una tabla con si son únicos: `(nombre, UNIQUE)`, por orden de
     * nombre. El automático de la clave primaria (`sqlite_autoindex…`) queda fuera: no lo declara
     * ninguna entidad, así que contarlo taparía un índice de más o de menos.
     */
    private fun SQLiteConnection.indicesOf(table: String): List<Pair<String, Boolean>> = prepare(
        INDICES_DECLARADOS,
    ).use {
        it.bindText(1, table)
        buildList {
            while (it.step()) add(it.getText(0) to it.getText(1).contains("UNIQUE"))
        }
    }

    /** Las claves ajenas de una tabla, por `PRAGMA foreign_key_list`. */
    private fun SQLiteConnection.foreignKeysOf(table: String): List<ForeignKeyRow> = prepare(
        "PRAGMA foreign_key_list(`$table`)",
    ).use {
        buildList {
            while (it.step()) {
                add(
                    ForeignKeyRow(
                        table = it.getText(2),
                        from = it.getText(3),
                        to = it.getText(4),
                        onDelete = it.getText(6),
                    ),
                )
            }
        }
    }

    /** Una clave ajena leída del `PRAGMA`: a dónde apunta y qué le pasa a la fila cuando se borra el padre. */
    private data class ForeignKeyRow(
        val table: String,
        val from: String,
        val to: String,
        val onDelete: String,
    )

    /**
     * El paso 0 de una sesión de la v7 en adelante, tal como lo dejó [LectioDatabase.MIGRATION_6_7]: las
     * 83 columnas que un paso comparte con su sesión, copiadas de ella, más las que son suyas. Las
     * compartidas salen del **esquema** (`PRAGMA table_info`) y no de una lista a mano de 83 nombres, que
     * es lo mismo que hace esa migración en SQL y lo que su caso comprueba columna a columna. Las nueve
     * que un paso de lectura no tiene —el ejercicio, el cuestionario, el motivo de haberlo saltado—
     * quedan nulas. [overrides] va encima de todo: con él se escribe cualquier otro paso de un plan.
     */
    private fun SQLiteConnection.insertStepZeroOf(
        session: Map<String, Any?>,
        overrides: Map<String, Any?> = emptyMap(),
    ) {
        val stepColumns = columns("session_step").map { it.first }.toSet()
        insert(
            "session_step",
            session.filterKeys { it in stepColumns } + mapOf(
                "sessionId" to session.getValue("id"),
                "stepIndex" to 0,
                "kind" to "RSVP_ORP",
                "status" to "DONE",
                "plannedMillis" to 0L,
                "forLevel" to false,
                "questionIds" to "[]",
                "completedAt" to session["endedAt"],
            ) + overrides,
        )
    }

    /**
     * Todas las filas de [table] por su `rowid`, cada una como columna → valor en texto, o nulo. Es la
     * forma de decir «ninguna otra columna cambia» sin escribir a mano cada una: se lee antes de migrar
     * y se compara después, sobre las columnas que ya había.
     */
    private fun SQLiteConnection.rowsOf(table: String): List<Map<String, String?>> =
        prepare("SELECT * FROM `$table` ORDER BY rowid").use {
            buildList {
                while (it.step()) {
                    add((0 until it.getColumnCount()).associate { i -> it.getColumnName(i) to it.textOrNull(i) })
                }
            }
        }

    private fun SQLiteStatement.textOrNull(index: Int): String? = if (isNull(index)) null else getText(index)

    /**
     * Lo de la lectura de corrido en la v11 (el porqué de cada valor, en el KDoc de
     * [LectioDatabase.MIGRATION_10_11]): el centinela del mapa de páginas **solo en el PDF**, las dos
     * columnas de la tanda con el hecho de la v10, y [before] —las filas de la v10— intacto en cada
     * columna que ya tenía.
     */
    private fun SQLiteConnection.assertReadingColumnsOfV11(before: Map<String, List<Map<String, String?>>>) {
        withClue("'UNKNOWN' solo en el PDF: el pegado y el TXT no tienen páginas, y el nulo lo dice") {
            rowsOf("text").associate { row -> requireNotNull(row["id"]) to row["pageMap"] } shouldBe
                mapOf("t1" to null, "tx" to null, "tp" to "UNKNOWN")
        }
        listOf("session", "session_step").forEach { table ->
            withClue("$table: continuedToEnd a 0 y sittingId nulo en todas, el hecho de la v10") {
                count("SELECT COUNT(*) FROM `$table` WHERE continuedToEnd = 0 AND sittingId IS NULL") shouldBe
                    before.getValue(table).size.toLong()
            }
            withClue("$table: continuedToEnd no admite nulo y sittingId sí, como en las entidades") {
                columns(table) shouldContainAll listOf("continuedToEnd" to true, "sittingId" to false)
            }
        }
        columns("text") shouldContain ("pageMap" to false)
        before.forEach { (table, rows) ->
            withClue("ninguna otra columna de $table cambia") {
                val v10Columns = rows.first().keys
                rowsOf(table).map { row -> row.filterKeys { it in v10Columns } } shouldBe rows
            }
        }
    }

    /**
     * La cola de los resúmenes del modelo del PC: nace vacía —no hubo resúmenes antes de la v11—, con el
     * único índice que hace idempotente encolar, sin claves ajenas —como las demás tablas que apuntan a un
     * texto— y con la nulabilidad de `TextSummaryEntity`.
     */
    private fun SQLiteConnection.assertSummaryQueueOfV11() {
        count("SELECT COUNT(*) FROM text_summary") shouldBe 0L
        indicesOf("text_summary") shouldContainExactly listOf("index_text_summary_textId_level_orderIndex" to true)
        foreignKeysOf("text_summary").shouldBeEmpty()
        columns("text_summary").toMap() shouldBe mapOf(
            "id" to true, "textId" to true, "level" to true, "segmentId" to false, "orderIndex" to true,
            "segmentHash" to true, "status" to true, "attempts" to true, "lastError" to false, "summary" to false,
            "model" to false, "promptVersion" to false, "enqueuedAt" to true, "lastAttemptAt" to false,
            "completedAt" to false, "questionSetId" to false,
        )
    }

    /**
     * El cuestionario del libro: las dos tablas nacen vacías, cada pregunta cuelga de su cuestionario en
     * CASCADE, y los tres índices son los de sus entidades. Admiten nulo la entrega, el capítulo, la
     * evidencia con sus offsets y las cuatro columnas de la respuesta; lo demás, no.
     */
    private fun SQLiteConnection.assertBookQuizTablesOfV11() {
        listOf("book_quiz", "book_quiz_item").forEach { count("SELECT COUNT(*) FROM `$it`") shouldBe 0L }
        columns("book_quiz").toMap() shouldBe mapOf(
            "id" to true, "textId" to true, "seed" to true, "selectionId" to true, "createdAt" to true,
            "completedAt" to false, "bookFinished" to true, "chunksRead" to true, "chunkCount" to true,
            "chunksPending" to true,
        )
        columns("book_quiz_item").toMap() shouldBe mapOf(
            "quizId" to true, "orderIndex" to true, "questionId" to true, "questionSetId" to true, "level" to true,
            "chapterSegmentId" to false, "chapterOrder" to false, "chapterLabel" to true, "evidenceSegmentId" to false,
            "type" to true, "stem" to true, "options" to true, "optionOrder" to true, "correctIndex" to true,
            "sourceCharStart" to false, "sourceCharEnd" to false, "selectedIndex" to false, "isCorrect" to false,
            "responseMillis" to false, "answeredAt" to false,
        )
        foreignKeysOf("book_quiz").shouldBeEmpty()
        foreignKeysOf("book_quiz_item") shouldContainExactly listOf(
            ForeignKeyRow(table = "book_quiz", from = "quizId", to = "id", onDelete = "CASCADE"),
        )
        indicesOf("book_quiz") shouldContainExactly listOf("index_book_quiz_textId" to false)
        indicesOf("book_quiz_item") shouldContainExactly listOf(
            "index_book_quiz_item_questionId" to false,
            "index_book_quiz_item_quizId_questionId" to true,
        )
    }

    /**
     * Lo de la v12 en tablas que ya había (el porqué de cada valor, en el KDoc de
     * [LectioDatabase.MIGRATION_11_12]): la serie y el alcance con el hecho de la v11, los cuatro campos de
     * la configuración con su centinela en cada sesión y en cada paso, y [before] —las filas de la v11—
     * intacto en cada columna que ya tenía.
     */
    private fun SQLiteConnection.assertNewColumnsOfV12(before: Map<String, List<Map<String, String?>>>) {
        withClue("la serie, nula en todos los textos: hasta la v12 nadie la leía, y nulo es el hecho") {
            count("SELECT COUNT(*) FROM text WHERE series IS NULL AND seriesIndex IS NULL") shouldBe
                before.getValue("text").size.toLong()
            columns("text") shouldContainAll listOf("series" to false, "seriesIndex" to false)
        }
        withClue("el alcance, del libro y sin capítulo: en la v11 no había otro, así que es el hecho") {
            count("SELECT COUNT(*) FROM book_quiz WHERE scope = 'BOOK' AND chapterSegmentId IS NULL") shouldBe
                before.getValue("book_quiz").size.toLong()
            columns("book_quiz") shouldContainAll listOf("scope" to true, "chapterSegmentId" to false)
        }
        listOf("session", "session_step").forEach { table ->
            withClue("$table: el interlineado en -1 y los tres booleanos nulos, «no se registró», en todas") {
                count(
                    "SELECT COUNT(*) FROM `$table` WHERE cfg_lineHeightEm = -1 AND cfg_justified IS NULL " +
                        "AND cfg_hyphenated IS NULL AND cfg_pageTurnAnimated IS NULL",
                ) shouldBe before.getValue(table).size.toLong()
            }
            withClue("$table: el interlineado no admite nulo y los tres booleanos sí, como en la configuración") {
                columns(table) shouldContainAll listOf(
                    "cfg_lineHeightEm" to true,
                    "cfg_justified" to false,
                    "cfg_hyphenated" to false,
                    "cfg_pageTurnAnimated" to false,
                )
            }
        }
        before.forEach { (table, rows) ->
            withClue("ninguna otra columna de $table cambia") {
                val v11Columns = rows.first().keys
                rowsOf(table).map { row -> row.filterKeys { it in v11Columns } } shouldBe rows
            }
        }
    }

    /**
     * Las marcas del lector cómodo: las dos tablas nacen vacías —antes de la v12 no se podía marcar—, cada
     * una cuelga del texto en CASCADE y lleva el índice de `textId` y ninguno más, y solo la nota admite nulo.
     */
    private fun SQLiteConnection.assertAnnotationTablesOfV12() {
        withClue("las dos tablas nacen: la v12 es lo único que las crea") {
            count(TABLAS_DE_LA_FASE_11) shouldBe 2L
        }
        listOf("bookmark", "highlight").forEach { table ->
            withClue("$table: vacía, del texto en CASCADE y con el índice de textId") {
                count("SELECT COUNT(*) FROM `$table`") shouldBe 0L
                foreignKeysOf(table) shouldContainExactly listOf(
                    ForeignKeyRow(table = "text", from = "textId", to = "id", onDelete = "CASCADE"),
                )
                indicesOf(table) shouldContainExactly listOf("index_${table}_textId" to false)
            }
        }
        columns("bookmark").toMap() shouldBe mapOf(
            "id" to true,
            "textId" to true,
            "bodyOffset" to true,
            "quote" to true,
            "createdAt" to true,
        )
        columns("highlight").toMap() shouldBe mapOf(
            "id" to true, "textId" to true, "startOffset" to true, "endOffset" to true, "quote" to true,
            "color" to true, "note" to false, "createdAt" to true, "updatedAt" to true,
        )
    }

    /** Los cuatro campos de la configuración congelada que estrena la v12, en su orden. */
    private fun SessionConfigSnapshot.newInV12(): List<Any?> =
        listOf(lineHeightEm, justified, hyphenated, pageTurnAnimated)

    /** La fila `local` que deja la v5 → v6 sobre [V5_MEASURED_SESSION], [V5_EXCLUDED_SESSION] y [V5_OPEN_SESSION]. */
    private fun SQLiteConnection.assertLocalProfileSummedFromSessions() = prepare(
        "SELECT id, createdAt, displayName IS NULL, baselineWpm IS NULL, baselineComprehension IS NULL, " +
            "baselineMeasuredAt IS NULL, currentLevel, maxWpmEverRecorded, bestComprehension, totalSessions, " +
            "totalActiveMillis, totalWordsProcessed, preferredWordsPerFixation, fatigueStreak FROM user_profile",
    ).use {
        it.step().shouldBeTrue()
        it.getText(0) shouldBe "local"
        // cuándo empezó la primera sesión, abierta o no; no el instante de la migración
        it.getLong(1) shouldBe 1_758_050_000_000L
        it.getLong(2) shouldBe 1L
        it.getLong(3) shouldBe 1L
        it.getLong(4) shouldBe 1L
        it.getLong(5) shouldBe 1L
        it.getLong(6) shouldBe 1L
        // solo la medida y dentro del análisis: la excluida fue más rápida (402) y no cuenta
        it.getLong(7) shouldBe 271L // 270,5 redondeado: la columna es entera
        it.getDouble(8) shouldBe 0.85
        // las dos cerradas; la abierta no
        it.getLong(9) shouldBe 2L
        it.getLong(10) shouldBe 300_000L
        it.getLong(11) shouldBe 1_312L
        // no se preguntó: lo que el usuario tiene está en los ajustes, que la migración no ve
        it.getLong(12) shouldBe -1L
        // sin informes de fatiga antes de la v6, la racha es 0: un hecho, no un centinela
        it.getLong(13) shouldBe 0L
        it.step().shouldBeFalse() // una sola fila
    }

    /**
     * Lo que [laVersion6ConTresSesionesYSusFragmentosMigraALa7ConElPasoCeroDeCadaUna] comprueba en SQL
     * sobre la base migrada: un paso 0 por sesión, igual a ella en cada columna que comparten, y nada
     * perdido en cascada.
     */
    private fun SQLiteConnection.assertStepZeroOfEachSessionAndNothingLost() {
        count("SELECT COUNT(*) FROM session WHERE planKind = 'READING'") shouldBe 4L
        count("SELECT COUNT(*) FROM session_step WHERE stepIndex = 0") shouldBe 4L
        count("SELECT COUNT(*) FROM session_step") shouldBe 4L

        // cada columna que el paso comparte con su sesión, las 27 de la lectura, el resultado y el
        // dispositivo (refresco y ahorro de batería) y las 56 de la configuración, igual en cada fila:
        // la lista sale del esquema, no de la migración
        val shared = columns("session_step").map { it.first }.toSet()
            .intersect(columns("session").map { it.first }.toSet())
        shared.size shouldBe 27 + 56
        shared.forEach { column ->
            withClue(column) {
                count(
                    "SELECT COUNT(*) FROM session_step AS st JOIN session AS s ON s.id = st.sessionId " +
                        "WHERE st.`$column` IS NOT s.`$column`",
                ) shouldBe 0L
            }
        }
        assertComputedColumnsOfStepZero()

        // nada se borró en cascada, y fragmentos y respuestas son del paso 0
        count("SELECT COUNT(*) FROM session_block") shouldBe 3L
        count("SELECT COUNT(*) FROM session_block WHERE stepIndex = 0") shouldBe 3L
        count("SELECT COUNT(*) FROM block_segment") shouldBe V6_BLOCK_SEGMENTS.size.toLong()
        count("SELECT COUNT(*) FROM interaction_event") shouldBe V6_EVENTS.size.toLong()
        count("SELECT COUNT(*) FROM answer") shouldBe V6_ANSWERS.size.toLong()
        count("SELECT COUNT(*) FROM answer WHERE stepIndex = 0 AND answeredAt IS NULL") shouldBe
            V6_ANSWERS.size.toLong()
        // lo que la v6 no sabía queda **nulo**, que es «no se midió» y no un cero: la dificultad del
        // trozo que leyó el paso (su fila solo guarda la del texto) y el periodo de fotograma medido de
        // cada fragmento, que hasta la v7 no se medía
        count("SELECT COUNT(*) FROM session_step WHERE segmentDifficultyScore IS NULL") shouldBe 4L
        count("SELECT COUNT(*) FROM session_block WHERE framePeriodNanos IS NULL") shouldBe 3L

        // los ejercicios nacen vacíos: antes de la v7 no los había
        count("SELECT COUNT(*) FROM drill_result") shouldBe 0L
        count("SELECT COUNT(*) FROM drill_trial") shouldBe 0L
    }

    /** El primer valor de la primera fila de [sql], un recuento. */
    private fun SQLiteConnection.count(sql: String): Long = prepare(sql).use {
        it.step().shouldBeTrue()
        it.getLong(0)
    }

    /**
     * Lo que el paso 0 de cada sesión de [laVersion6ConTresSesionesYSusFragmentosMigraALa7ConElPasoCeroDeCadaUna]
     * no copia de una columna de su sesión: el tipo, el estado, `forLevel`, `completedAt`, el plan vacío y
     * sin motivo para saltarlo.
     */
    private fun SQLiteConnection.assertComputedColumnsOfStepZero() = prepare(
        "SELECT st.sessionId, st.kind, st.status, st.plannedMillis, st.forLevel, st.targetWpm IS NULL, " +
            "st.drillType IS NULL, st.aboutStepIndex IS NULL, st.delayBucket IS NULL, st.questionCount IS NULL, " +
            "st.questionSetId IS NULL, st.questionIds, st.completedAt IS s.endedAt, st.accuracy IS NULL, " +
            "st.skipReason IS NULL " +
            "FROM session_step AS st JOIN session AS s ON s.id = st.sessionId ORDER BY st.sessionId",
    ).use {
        listOf(
            // el tipo de su primer fragmento por orden, no el del segundo; cerrada; del programa de niveles
            StepZero("s1", "RSVP_ORP", "DONE", forLevel = 1L),
            // el fragmento manda sobre el modo, que daría REAL_TEXT; abierta
            StepZero("s2", "CHUNKED", "PENDING", forLevel = 0L),
            // sin fragmentos, el de su modo, CONVENTIONAL
            StepZero("s3", "REAL_TEXT", "DONE", forLevel = 0L),
            // abandonada: cerrada e incompleta. El estado sale de endedAt, no de completed
            StepZero("s4", "RSVP", "DONE", forLevel = 0L),
        ).forEach { expected ->
            it.step().shouldBeTrue()
            withClue(expected.sessionId) {
                it.getText(0) shouldBe expected.sessionId
                it.getText(1) shouldBe expected.kind
                it.getText(2) shouldBe expected.status
                it.getLong(3) shouldBe 0L // sin minutos: la v6 no los planificaba
                it.getLong(4) shouldBe expected.forLevel
                (5..10).forEach { column -> it.getLong(column) shouldBe 1L } // sin plan, ejercicio ni preguntas
                it.getText(11) shouldBe "[]"
                it.getLong(12) shouldBe 1L // completedAt es el endedAt de la sesión, nulo si está abierta
                it.getLong(13) shouldBe 1L
                it.getLong(14) shouldBe 1L // ninguno se saltó
            }
        }
        it.step().shouldBeFalse()
    }

    /** Lo que se espera de un paso 0 migrado en [assertComputedColumnsOfStepZero]. */
    private data class StepZero(
        val sessionId: String,
        val kind: String,
        val status: String,
        val forLevel: Long,
    )

    /** Las nueve filas de `level_progress` que deja la v5 → v6 con el reloj fijo en [MIGRATED_AT]. */
    private fun SQLiteConnection.assertNineLevelsWithTheFirstUnlocked() = prepare(
        "SELECT levelId, unlockedAt, completedAt IS NULL, sessionsCompleted, bestComprehension IS NULL, " +
            "bestSustainableWpm IS NULL FROM level_progress ORDER BY levelId",
    ).use {
        for (level in 1..LectioDatabase.LEVEL_COUNT) {
            it.step().shouldBeTrue()
            it.getLong(0) shouldBe level.toLong()
            // el 1 quedó disponible en el instante de la migración: es un hecho, no una conjetura
            if (level == 1) it.getLong(1) shouldBe MIGRATED_AT.toEpochMilli() else it.isNull(1).shouldBeTrue()
            it.getLong(2) shouldBe 1L
            it.getLong(3) shouldBe 0L
            it.getLong(4) shouldBe 1L
            it.getLong(5) shouldBe 1L
        }
        it.step().shouldBeFalse() // nueve y no más
    }

    private companion object {
        /** Un texto pegado de la fase 1, como lo guardaba la v1. */
        val V1_TEXT: Map<String, Any?> = mapOf(
            "id" to "t1", "title" to "Un texto de la fase 1", "author" to null, "source" to "PASTED",
            "originalUri" to null, "contentPath" to "texts/t1.txt", "contentHash" to "hash-v1", "language" to "es",
            "genre" to "ENSAYO", "genreAssignedBy" to "USER", "wordCount" to 812, "charCount" to 3_950,
            "syllableCount" to 1_702, "sentenceCount" to 41, "paragraphCount" to 9, "inflesz" to 58.25,
            "fernandezHuerta" to 66.5, "meanWordLength" to 4.875, "meanSentenceLength" to 19.75,
            "rareWordRatio" to 0.125, "lexiconId" to "FREQUENCYWORDS_ES_2018@5000", "difficultyScore" to 0.5,
            "ocrUsed" to false, "extractionQuality" to 1.0, "importedAt" to 1_758_000_000_000L,
            "lastOpenedAt" to 1_758_100_000_000L, "isCurated" to false,
        )

        /** Una sesión RSVP con ORP sobre [V1_TEXT], como la guardaba la v1: 91 columnas. */
        val V1_SESSION: Map<String, Any?> = mapOf(
            "id" to "s1", "profileId" to "local", "startedAt" to 1_758_100_000_000L,
            "endedAt" to 1_758_100_900_000L, "mode" to "RSVP_ORP", "textId" to "t1", "segmentId" to null,
            "levelId" to null, "plannedBy" to "FREE", "experimentRunId" to null, "experimentArm" to null,
            "textGenre" to "ENSAYO", "textDifficultyScore" to 0.5, "wordsPresented" to 812,
            "charsPresented" to 3_950, "syllablesPresented" to 1_702, "activeMillis" to 180_000L,
            "nominalWpm" to 275, "nominalMillis" to 177_163L, "achievedWpm" to 270.5, "comprehension" to null,
            "comprehensionCorrected" to null, "effectiveWpm" to null, "scoreFormulaId" to "NONE",
            "retentionImmediate" to null, "backtrackCount" to 3, "pauseCount" to 2, "speedAdjustCount" to 1,
            "completed" to true, "timingValid" to true, "extractionQualityLow" to false,
            "powerSaveActive" to false, "excludedFromAnalysis" to false, "timingJitterP95Nanos" to 4_000_000L,
            "displayRefreshHz" to 120.0, "deviceModel" to "Pixel 8", "appVersionCode" to 1,
            "cfg_timingMode" to "NATURAL", "cfg_minWordMillis" to 60, "cfg_maxWordFactor" to 3.0,
            "cfg_lengthWeight" to 0.35, "cfg_referenceChars" to 5.0, "cfg_syllableWeight" to 0.15,
            "cfg_commaExtraMillis" to 30, "cfg_semicolonExtraMillis" to 60, "cfg_periodExtraMillis" to 100,
            "cfg_paragraphExtraMillis" to 200, "cfg_rareWordExtraMillis" to 25, "cfg_numberExtraMillis" to 50,
            "cfg_sentenceInitialFactor" to 1.05, "cfg_lexiconId" to "FREQUENCYWORDS_ES_2018@5000",
            "cfg_orpEnabled" to true, "cfg_orpStrategyId" to "PROPORTIONAL", "cfg_orpProportion" to 0.35,
            "cfg_orpCustomOffset" to 0, "cfg_orpCustomMaxIndex" to 5, "cfg_orpAbStrategyA" to "PROPORTIONAL",
            "cfg_orpAbStrategyB" to "GEOMETRIC", "cfg_orpAbSeed" to null, "cfg_wordsPerFixation" to 1,
            "cfg_chunkingStrategyId" to "NONE", "cfg_chunkTimingId" to "NONE", "cfg_chunkFixedCostMillis" to 80,
            "cfg_fixationsPerLine" to 3, "cfg_guideLevel" to 3, "cfg_comprehensionTarget" to 0.85,
            "cfg_comprehensionIncreaseThreshold" to 0.9, "cfg_comprehensionDecreaseThreshold" to 0.8,
            "cfg_increasePercent" to 0.05, "cfg_decreasePercent" to 0.075, "cfg_sessionsBeforeIncrease" to 3,
            "cfg_questionTypeWeights" to
                """{"LITERAL":1.0,"MAIN_IDEA":1.5,"INFERENCE":1.5,"CAUSAL":1.3,"DETAIL":0.8,"RETENTION":1.2}""",
            "cfg_fontFamily" to "ATKINSON_HYPERLEGIBLE_NEXT", "cfg_fontSizeSp" to 34.0, "cfg_letterSpacingEm" to 0.0,
            "cfg_readerTheme" to "DARK", "cfg_textColorArgb" to 0xFFE8E6E1.toInt(),
            "cfg_backgroundColorArgb" to 0xFF101014.toInt(), "cfg_anchorColorArgb" to 0xFFE06C4A.toInt(),
            "cfg_guideColorArgb" to 0xFF2A2A32.toInt(), "cfg_horizontalMarginDp" to 24,
            "cfg_centerGuideVisible" to true, "cfg_columnCount" to 1, "cfg_pacerEnabled" to false,
            "cfg_pacerWpm" to null, "cfg_timingSampleRate" to 20, "cfg_maxWpm" to 900, "cfg_wpmStep" to 25,
            "cfg_hapticsEnabled" to true, "cfg_sessionMinutes" to 27, "cfg_confidenceRatingEnabled" to false,
        )

        /** El mismo texto en la v2, que solo añadió `removedAt`: estaba en la biblioteca. */
        val V2_TEXT: Map<String, Any?> = V1_TEXT + ("removedAt" to null)

        /** Un trozo de [V2_TEXT] como lo guardaba la v2: 13 columnas, sin `charCount`. */
        val V2_SEGMENT: Map<String, Any?> = mapOf(
            "id" to "g1", "textId" to "t1", "kind" to "CHUNK", "label" to "", "orderIndex" to 0,
            "charStart" to 0, "charEnd" to 2_400, "contentHash" to "hash-g1", "wordCount" to 480,
            "syllableCount" to 1_010, "difficultyScore" to 0.5, "genreOverride" to null, "hasQuestionSet" to false,
        )

        /** [V1_SESSION] sobre ese trozo: en la v2 una sesión ya se hace con un trozo (docs/05 §5). */
        val V2_SESSION: Map<String, Any?> = V1_SESSION + ("segmentId" to "g1")

        /**
         * [V1_TEXT] leído por Room hoy: lo mismo, en la biblioteca, y con los centinelas de la v3 y
         * de la v5 en lo que aquella importación no registró.
         */
        val expectedText = TextEntity(
            id = "t1", title = "Un texto de la fase 1", author = null, source = TextSource.PASTED, originalUri = null,
            contentPath = "texts/t1.txt", contentHash = "hash-v1", language = "es", genre = TextGenre.ENSAYO,
            genreAssignedBy = AssignedBy.USER, wordCount = 812, charCount = 3_950, syllableCount = 1_702,
            sentenceCount = 41, paragraphCount = 9, inflesz = 58.25, fernandezHuerta = 66.5, meanWordLength = 4.875,
            meanSentenceLength = 19.75, rareWordRatio = 0.125, lexiconId = "FREQUENCYWORDS_ES_2018@5000",
            difficultyScore = 0.5, ocrUsed = false, extractionQuality = 1.0,
            importedAt = Instant.ofEpochMilli(
                1_758_000_000_000,
            ),
            lastOpenedAt = Instant.ofEpochMilli(1_758_100_000_000),
            isCurated = false, reservedFor = "UNKNOWN",
            removedAt = null, cleanersDisabled = "UNKNOWN", hyphenJoinsApplied = -1,
            hyphenJoinsConfirmed = -1,
            hyphenJoinsRejected = -1, manuallyEdited = false, pipelineVersion = "UNKNOWN", sourcePages = null,
            sourcePageCount = null, qualityFormulaId = "UNKNOWN", difficultyFormulaId = "UNKNOWN",
            genreSuggested = null,
        )

        /** [V2_SEGMENT] leído por Room hoy, con el centinela de `charCount`. */
        val expectedSegment = TextSegmentEntity(
            id = "g1", textId = "t1", kind = SegmentKind.CHUNK, label = "", orderIndex = 0, charStart = 0,
            charEnd = 2_400, contentHash = "hash-g1", wordCount = 480, syllableCount = 1_010,
            difficultyScore = 0.5, genreOverride = null, hasQuestionSet = false, charCount = -1,
        )

        /** Lo que la v3 añadió a `text`, con los valores que aquella versión sí guardaba. */
        val V3_TEXT: Map<String, Any?> = V2_TEXT + mapOf(
            "cleanersDisabled" to "", "hyphenJoinsApplied" to 46L, "hyphenJoinsConfirmed" to 1L,
            "hyphenJoinsRejected" to 0L, "manuallyEdited" to 0L, "pipelineVersion" to "INGEST_1",
            "sourcePages" to null, "sourcePageCount" to null, "qualityFormulaId" to "QUALITY_1",
            "difficultyFormulaId" to "DIFFICULTY_1", "genreSuggested" to null,
        )

        val V3_SEGMENT: Map<String, Any?> = V2_SEGMENT + ("charCount" to 2_100L)

        val V3_SESSION: Map<String, Any?> = V2_SESSION

        /** [V3_TEXT] en la v5: la reserva ya se preguntó, y no tenía. */
        val V5_TEXT: Map<String, Any?> = V3_TEXT + ("reservedFor" to "NONE")

        /** Lo que la v4 añadió a `session`: seis preguntas de cuatro opciones por bloque. */
        val V5_SESSION: Map<String, Any?> = V3_SESSION + mapOf(
            "difficultyFormulaId" to "DIFFICULTY_1",
            "cfg_questionsPerBlock" to 6,
            "cfg_optionCount" to 4,
        )

        /** Cerrada, con comprensión medida y dentro del análisis: la única que es un resultado. */
        val V5_MEASURED_SESSION: Map<String, Any?> = V5_SESSION + mapOf(
            "comprehension" to 0.85,
            "comprehensionCorrected" to 0.8,
            "effectiveWpm" to 216.4,
            "scoreFormulaId" to "chance_corrected_v1",
        )

        /** Cerrada y medida, pero con el timing inválido: excluida del análisis. Más rápida que la otra. */
        val V5_EXCLUDED_SESSION: Map<String, Any?> = V5_SESSION + mapOf(
            "id" to "s2", "textId" to "t2", "segmentId" to null, "startedAt" to 1_758_200_000_000L,
            "endedAt" to 1_758_200_600_000L, "wordsPresented" to 500, "activeMillis" to 120_000L,
            "achievedWpm" to 402.0, "comprehension" to 0.95, "comprehensionCorrected" to 0.93, "effectiveWpm" to 373.9,
            "scoreFormulaId" to "chance_corrected_v1", "timingValid" to false, "excludedFromAnalysis" to true,
        )

        /** Abierta y sin medir, y la más antigua: cuenta para `createdAt` y para nada más. */
        val V5_OPEN_SESSION: Map<String, Any?> = V5_SESSION + mapOf(
            "id" to "s3",
            "startedAt" to 1_758_050_000_000L,
            "endedAt" to null,
            "wordsPresented" to 100,
            "activeMillis" to 30_000L,
            "achievedWpm" to 0.0,
            "completed" to false,
            "excludedFromAnalysis" to true,
        )

        /** El instante de la migración a la v6 en las pruebas, con reloj fijo. */
        val MIGRATED_AT: Instant = Instant.ofEpochMilli(1_758_400_000_000)

        const val MINUTE = 60_000L

        /** Cuándo empezaron la sesión abierta y la del texto entero de la v6. */
        const val S2_STARTED_AT = 1_758_300_000_000L
        const val S3_STARTED_AT = 1_758_200_000_000L

        /** Cuándo empezó la abandonada: antes que todas, para no mover la última lectura de t1. */
        const val S4_STARTED_AT = 1_758_000_000_000L

        /** [V5_SESSION] en la v6, que ya dice su papel. */
        val V6_SESSION: Map<String, Any?> = V5_SESSION + ("role" to "STANDARD")

        /** Cerrada, completa y medida, del programa de niveles, sobre el trozo g1, con dos fragmentos. */
        val V6_CLOSED_SESSION: Map<String, Any?> = V6_SESSION + mapOf(
            "levelId" to 1,
            "plannedBy" to "LEVEL_PROGRAM",
            "comprehension" to 0.85,
            "comprehensionCorrected" to 0.8,
            "effectiveWpm" to 216.4,
            "scoreFormulaId" to "chance_corrected_v1",
        )

        /** Abierta en el modo 5 sobre el trozo g2, con un fragmento guardado 40 minutos después de empezar. */
        val V6_OPEN_SESSION: Map<String, Any?> = V6_SESSION + mapOf(
            "id" to "s2", "mode" to "GUIDED_FIXATIONS", "segmentId" to "g2", "startedAt" to S2_STARTED_AT,
            "endedAt" to null, "completed" to false, "excludedFromAnalysis" to true, "wordsPresented" to 300,
            "activeMillis" to 60_000L,
        )

        /**
         * Cerrada y completa, en el modo 1, sobre el texto entero de t2 y sin fragmentos, y con el papel
         * sin registrar de las filas de la v5: el centinela se copia al paso tal cual.
         */
        val V6_WHOLE_TEXT_SESSION: Map<String, Any?> = V6_SESSION + mapOf(
            "id" to "s3", "textId" to "t2", "segmentId" to null, "mode" to "CONVENTIONAL", "role" to "UNKNOWN",
            "startedAt" to S3_STARTED_AT, "endedAt" to S3_STARTED_AT + 10 * MINUTE, "nominalWpm" to 0,
            "nominalMillis" to 0L,
        )

        /**
         * Cerrada **incompleta**, sin fragmentos y fuera del análisis: una que se abandonó (salir del modo 1,
         * o el barrido de los 30 minutos), un sondeo. Es la única en que `endedAt` y `completed` no dicen lo
         * mismo, y su paso 0 tiene que salir `DONE` y con `completedAt` en su `endedAt`: la sesión ya no se
         * escribe, así que nada lo corregiría después.
         */
        val V6_ABANDONED_SESSION: Map<String, Any?> = V6_SESSION + mapOf(
            "id" to "s4", "mode" to "RSVP", "segmentId" to "g2", "role" to "PROBE",
            "startedAt" to S4_STARTED_AT, "endedAt" to S4_STARTED_AT + 5 * MINUTE, "completed" to false,
            "excludedFromAnalysis" to true, "wordsPresented" to 120, "activeMillis" to 25_000L,
        )

        /**
         * [V5_TEXT] en la v8: ni la v6, ni la v7, ni la v8 añadieron columnas a `text`, así que es el
         * mismo mapa. Se escribe con su nombre para que el día que alguna lo haga, el fixture cambie
         * aquí y no en el test.
         */
        val V8_TEXT: Map<String, Any?> = V5_TEXT

        /**
         * Una sesión de la v8 leída en **otro móvil**, que es el caso que la v9 describe: [V6_SESSION]
         * más el `planKind` que añadió la v7 —la v8 no tocó `session`—, sin trozo para no depender de
         * una fila de `text_segment`, y con el modelo de aquel dispositivo.
         */
        val V8_SESSION: Map<String, Any?> = V6_SESSION + mapOf(
            "id" to "s8",
            "segmentId" to null,
            "planKind" to "READING",
            "deviceModel" to "Pixel 6",
        )

        /**
         * [V8_TEXT] en la v9, que solo estrenó `device_discontinuity` y no tocó `text`: el mismo mapa.
         * Se escribe con su nombre por lo mismo que [V8_TEXT], para que el día que una versión le añada
         * una columna el fixture cambie aquí y no en el test.
         */
        val V9_TEXT: Map<String, Any?> = V8_TEXT

        /**
         * Una sesión de la v9, con otro id que la del caso de la v9 para que los dos casos no compartan
         * fila. La v9 tampoco tocó `session`, así que las columnas son las de [V8_SESSION].
         */
        val V9_SESSION: Map<String, Any?> = V8_SESSION + ("id" to "s9")

        /** Un fragmento de la v6: las 26 columnas de `session_block`, sin paso. El primero de s1. */
        val V6_BLOCK: Map<String, Any?> = mapOf(
            "id" to "b1", "sessionId" to "s1", "orderIndex" to 0, "kind" to "RSVP_ORP", "mode" to "RSVP_ORP",
            "startedAt" to 1_758_100_000_500L, "endedAt" to 1_758_100_400_000L, "nominalWpm" to 275,
            "achievedWpm" to 268.0, "wordsPresented" to 400, "charsPresented" to 1_950, "syllablesPresented" to 840,
            "itemsPresented" to 430, "activeMillis" to 90_000L, "nominalMillis" to 87_000L, "backtrackCount" to 1,
            "timingErrorMeanNanos" to 2_000_000L, "timingJitterP95Nanos" to 4_000_000L, "timingValid" to true,
            "timingErrorSignedNanos" to -500_000L, "timingEventCount" to 420, "comprehension" to null,
            "comprehensionCorrected" to null, "accuracy" to null, "startWordIndex" to 0, "endWordIndex" to 399,
        )

        /**
         * El segundo de s1, con otro tipo: inventado para ver que el paso toma el del **primero** por
         * `orderIndex`, aunque se inserte antes.
         */
        val V6_SECOND_BLOCK: Map<String, Any?> = V6_BLOCK + mapOf(
            "id" to "b2",
            "orderIndex" to 1,
            "kind" to "RSVP",
            "startedAt" to 1_758_100_400_500L,
            "endedAt" to 1_758_100_900_000L,
            "startWordIndex" to 400,
            "endWordIndex" to 811,
        )

        /** El de la sesión abierta: 40 minutos después de empezar, y de otro tipo que su modo. */
        val V6_OPEN_BLOCK: Map<String, Any?> = V6_BLOCK + mapOf(
            "id" to "b3",
            "sessionId" to "s2",
            "kind" to "CHUNKED",
            "mode" to "GUIDED_FIXATIONS",
            "startedAt" to S2_STARTED_AT + 500L,
            "endedAt" to S2_STARTED_AT + 40 * MINUTE,
        )

        val V6_BLOCK_SEGMENTS: List<Map<String, Any?>> = listOf(
            "b1" to 0,
            "b1" to 1,
            "b2" to 0,
            "b3" to 0,
        ).map { (block, index) ->
            mapOf(
                "blockId" to block, "segmentIndex" to index, "nominalWpm" to 275 + 25 * index, "startItem" to 0,
                "wordsPresented" to 200, "activeMillis" to 45_000L, "nominalMillis" to 43_500L,
                "timingErrorMeanNanos" to 2_000_000L, "timingJitterP95Nanos" to 4_000_000L,
            )
        }

        val V6_EVENTS: List<Map<String, Any?>> = listOf(
            Triple("b1", "BACK", 35),
            Triple("b1", "SPEED_UP", 300),
            Triple("b2", "PAUSE", null),
        ).map { (block, type, after) ->
            mapOf(
                "blockId" to block,
                "segmentIndex" to 0,
                "atOffsetNanos" to 1_000_000_000L,
                "type" to type,
                "wordIndex" to 40,
                "valueAfter" to after,
            )
        }

        /** Las respuestas de s1, como las guardaba la fase 3: sin fragmento y en la ventana inmediata. */
        val V6_ANSWERS: List<Map<String, Any?>> = (0 until 3).map { i ->
            mapOf(
                "sessionId" to "s1",
                "blockId" to null,
                "questionId" to "set#$i",
                "selectedIndex" to if (i == 2) null else 1,
                "isCorrect" to (i == 0),
                "responseMillis" to 4_200L,
                "confidence" to 3,
                "delayBucket" to "IMMEDIATE",
            )
        }

        /**
         * [V9_TEXT] en la v10, que solo estrenó tres tablas y no tocó `text`: el mismo mapa, un texto
         * **pegado**. Con su nombre por lo mismo que [V8_TEXT].
         */
        val V10_TEXT: Map<String, Any?> = V9_TEXT

        /** Un TXT de la v10: declara una página, pero no tiene páginas que mapear. */
        val V10_TXT_TEXT: Map<String, Any?> = V10_TEXT + mapOf(
            "id" to "tx",
            "title" to "Un TXT",
            "source" to "TXT",
            "originalUri" to "content://docs/notas.txt",
            "contentPath" to "texts/tx.txt",
            "contentHash" to "hash-tx",
            "sourcePageCount" to 1,
        )

        /** Un PDF de la v10: dos páginas de las doce del original, sin mapa, porque aún no se calculaba. */
        val V10_PDF_TEXT: Map<String, Any?> = V10_TEXT + mapOf(
            "id" to "tp", "title" to "Un PDF de la fase 8", "source" to "PDF",
            "originalUri" to "content://docs/libro.pdf", "contentPath" to "texts/tp.txt", "contentHash" to "hash-tp",
            "extractionQuality" to 0.92, "sourcePages" to "3–4", "sourcePageCount" to 12,
            "genreSuggested" to "DIVULGACION",
        )

        /** Una sesión de un texto de la v10, completada, sobre el pegado: la v10 tampoco tocó `session`. */
        val V10_SESSION: Map<String, Any?> = V9_SESSION + ("id" to "s10")

        /** Una sesión completa de la v10, sin texto propio: lo que lee lo dicen sus pasos. */
        val V10_PLAN_SESSION: Map<String, Any?> = V9_SESSION + mapOf(
            "id" to "p10",
            "planKind" to "FULL",
            "textId" to null,
            "segmentId" to null,
            "mode" to "RSVP",
            "startedAt" to 1_758_500_000_000L,
            "endedAt" to 1_758_500_000_000L + 27 * MINUTE,
        )

        /**
         * Dos pasos de [V10_PLAN_SESSION], encima de lo que copia `insertStepZeroOf`: el 0, un ejercicio que
         * no lee, y el 2, que leyó entero el primer trozo del PDF.
         */
        val V10_PLAN_STEPS: List<Map<String, Any?>> = listOf(
            mapOf(
                "stepIndex" to 0,
                "kind" to "VISUAL_FIELD",
                "mode" to "PERIPHERAL_DRILL",
                "textGenre" to null,
                "textDifficultyScore" to null,
                "difficultyFormulaId" to null,
                "completed" to true,
            ),
            mapOf(
                "stepIndex" to 2,
                "kind" to "RSVP",
                "textId" to "tp",
                "segmentId" to "tp-chunk-0",
                "segmentDifficultyScore" to 0.45,
                "targetWpm" to 300,
                "completed" to true,
            ),
        )

        /** El fragmento del paso 2 de [V10_PLAN_SESSION]: llegó a la palabra 399 de su trozo. */
        val V10_PLAN_BLOCK: Map<String, Any?> = V6_BLOCK + mapOf(
            "id" to "b10",
            "sessionId" to "p10",
            "stepIndex" to 2,
            "framePeriodNanos" to 8_333_333L,
            "startedAt" to 1_758_500_300_000L,
            "endedAt" to 1_758_500_400_000L,
            "endWordIndex" to 399,
        )

        /** Las tablas del histórico cuyas filas no puede cambiar la v10 → v11, salvo en sus columnas nuevas. */
        val HISTORY_TABLES = listOf("text", "session", "session_step", "session_block")

        /** Las de la v11 → v12: las mismas, y el cuestionario del libro, que gana su alcance. */
        val V11_HISTORY_TABLES = HISTORY_TABLES + listOf("book_quiz", "book_quiz_item")

        /** El mapa de páginas del PDF en la v11, que ya lo calculaba al importar. */
        const val V11_PAGE_MAP = "pm1:3,0;4,412"

        /** [V10_TEXT] en la v11, que le añadió el mapa de páginas: el pegado no tiene páginas. */
        val V11_TEXT: Map<String, Any?> = V10_TEXT + ("pageMap" to null)

        /** [V10_PDF_TEXT] en la v11, ya con su mapa. */
        val V11_PDF_TEXT: Map<String, Any?> = V10_PDF_TEXT + ("pageMap" to V11_PAGE_MAP)

        /**
         * Una sesión de un texto de la v11, leída de corrido: la continuación que terminó el segundo trozo del
         * PDF, dentro de una tanda. Las dos columnas de la v11 llevan valores que no son los de la v10, para
         * ver que la v12 no las toca. Van escritas porque la tabla de la v11 se crea desde el `11.json`, sin
         * los `DEFAULT` de la migración.
         */
        val V11_SESSION: Map<String, Any?> = V10_SESSION + mapOf(
            "id" to "s11",
            "textId" to "tp",
            "segmentId" to "tp-chunk-1",
            "completed" to false,
            "continuedToEnd" to true,
            "sittingId" to "tanda-1",
        )

        /** [V10_PLAN_SESSION] en la v11, sin tanda: con otro id, y con las dos columnas que añadió la v11. */
        val V11_PLAN_SESSION: Map<String, Any?> = V10_PLAN_SESSION + mapOf(
            "id" to "p11",
            "continuedToEnd" to false,
            "sittingId" to null,
        )

        /** [V10_PLAN_BLOCK], de [V11_PLAN_SESSION]. */
        val V11_PLAN_BLOCK: Map<String, Any?> = V10_PLAN_BLOCK + mapOf("id" to "b11", "sessionId" to "p11")

        /** Un cuestionario del libro de la v11, sin entregar, sobre el PDF: uno de dos trozos leído. */
        val V11_BOOK_QUIZ: Map<String, Any?> = mapOf(
            "id" to "q11", "textId" to "tp", "seed" to 7L, "selectionId" to "book_quiz_v1",
            "createdAt" to 1_758_600_000_000L, "completedAt" to null, "bookFinished" to false, "chunksRead" to 1,
            "chunkCount" to 2, "chunksPending" to 0,
        )

        /** Su única pregunta, de un trozo, sin corregir: los cuatro de la respuesta, nulos. */
        val V11_BOOK_QUIZ_ITEM: Map<String, Any?> = mapOf(
            "quizId" to "q11", "orderIndex" to 0, "questionId" to "qs-tp-0#0", "questionSetId" to "qs-tp-0",
            "level" to "CHUNK", "chapterSegmentId" to null, "chapterOrder" to null, "chapterLabel" to "",
            "evidenceSegmentId" to "tp-chunk-0", "type" to "INFERENCE",
            "stem" to "¿Por qué el puerto se vacía dos veces al día?",
            "options" to """["Por la marea","Por el viento","Por la pesca","Por las lluvias"]""",
            "optionOrder" to "2,0,3,1", "correctIndex" to 1, "sourceCharStart" to 120, "sourceCharEnd" to 184,
            "selectedIndex" to null, "isCorrect" to null, "responseMillis" to null, "answeredAt" to null,
        )

        /**
         * Una sesión de un texto de la v12 leída en el lector cómodo, con la página **registrada**: los cuatro
         * campos de la v12 con valores que no son sus centinelas, para ver que la v13 no los toca. Van escritos
         * porque la tabla de la v12 se crea desde el `12.json`, sin los `DEFAULT` de la migración, y el
         * interlineado no admite nulo.
         */
        val V12_SESSION: Map<String, Any?> = V11_SESSION + mapOf(
            "id" to "s12",
            "mode" to "COMFORT",
            "cfg_lineHeightEm" to 1.8,
            "cfg_justified" to true,
            "cfg_hyphenated" to false,
            "cfg_pageTurnAnimated" to true,
        )

        /** [V11_PLAN_SESSION] en la v12, con otro id y la página del RSVP registrada. */
        val V12_PLAN_SESSION: Map<String, Any?> = V11_PLAN_SESSION + mapOf(
            "id" to "p12",
            "cfg_lineHeightEm" to 1.3,
            "cfg_justified" to false,
            "cfg_hyphenated" to false,
            "cfg_pageTurnAnimated" to false,
        )

        /** [V11_PLAN_BLOCK], de [V12_PLAN_SESSION]. */
        val V12_PLAN_BLOCK: Map<String, Any?> = V11_PLAN_BLOCK + mapOf("id" to "b12", "sessionId" to "p12")

        /** [V1_SESSION] leída por Room en la v2: igual, campo a campo. */
        val expectedSession = SessionEntity(
            id = "s1", profileId = "local", startedAt = Instant.ofEpochMilli(1_758_100_000_000),
            endedAt = Instant.ofEpochMilli(1_758_100_900_000), mode = ReadingMode.RSVP_ORP, textId = "t1",
            segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
            // centinela de la v6: aquella sesión no dijo su papel, y no se deduce (como reservedFor)
            role = "UNKNOWN",
            // un hecho de la v7, no un centinela: hasta entonces toda sesión leía un texto (G12)
            planKind = SessionPlanKind.READING, experimentRunId = null,
            experimentArm = null, textGenre = TextGenre.ENSAYO, textDifficultyScore = 0.5,
            difficultyFormulaId = "DIFFICULTY_1", wordsPresented = 812,
            charsPresented = 3_950, syllablesPresented = 1_702, activeMillis = 180_000, nominalWpm = 275,
            nominalMillis = 177_163, achievedWpm = 270.5, comprehension = null, comprehensionCorrected = null,
            effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 3, pauseCount = 2,
            speedAdjustCount = 1, completed = true, timingValid = true, extractionQualityLow = false,
            powerSaveActive = false, excludedFromAnalysis = false, timingJitterP95Nanos = 4_000_000,
            displayRefreshHz = 120f, deviceModel = "Pixel 8", appVersionCode = 1,
            config = SessionConfigSnapshot(
                timingMode = TimingModeId.NATURAL, minWordMillis = 60, maxWordFactor = 3.0, lengthWeight = 0.35,
                referenceChars = 5.0, syllableWeight = 0.15, commaExtraMillis = 30, semicolonExtraMillis = 60,
                periodExtraMillis = 100, paragraphExtraMillis = 200, rareWordExtraMillis = 25, numberExtraMillis = 50,
                sentenceInitialFactor = 1.05, lexiconId = "FREQUENCYWORDS_ES_2018@5000", orpEnabled = true,
                orpStrategyId = "PROPORTIONAL", orpProportion = 0.35, orpCustomOffset = 0, orpCustomMaxIndex = 5,
                orpAbStrategyA = "PROPORTIONAL", orpAbStrategyB = "GEOMETRIC", orpAbSeed = null, wordsPerFixation = 1,
                chunkingStrategyId = "NONE", chunkTimingId = "NONE", chunkFixedCostMillis = 80, fixationsPerLine = 3,
                guideLevel = 3, comprehensionTarget = 0.85, comprehensionIncreaseThreshold = 0.9,
                comprehensionDecreaseThreshold = 0.8, increasePercent = 0.05, decreasePercent = 0.075,
                sessionsBeforeIncrease = 3,
                questionTypeWeights = mapOf(
                    QuestionType.LITERAL to 1.0,
                    QuestionType.MAIN_IDEA to 1.5,
                    QuestionType.INFERENCE to 1.5,
                    QuestionType.CAUSAL to 1.3,
                    QuestionType.DETAIL to 0.8,
                    QuestionType.RETENTION to 1.2,
                ),
                fontFamily = "ATKINSON_HYPERLEGIBLE_NEXT", fontSizeSp = 34f, letterSpacingEm = 0f,
                readerTheme = ReaderTheme.DARK, textColorArgb = 0xFFE8E6E1.toInt(),
                backgroundColorArgb = 0xFF101014.toInt(), anchorColorArgb = 0xFFE06C4A.toInt(),
                guideColorArgb = 0xFF2A2A32.toInt(), horizontalMarginDp = 24, centerGuideVisible = true,
                columnCount = 1, pacerEnabled = false, pacerWpm = null, timingSampleRate = 20, maxWpm = 900,
                wpmStep = 25, hapticsEnabled = true, sessionMinutes = 27, confidenceRatingEnabled = false,
                // centinela de la v4: una sesión de la v1 no midió comprensión, así que no hubo ni
                // preguntas ni cuatro opciones. Poner un 4 afirmaría la *k* de una corrección que
                // nadie hizo.
                questionsPerBlock = -1, optionCount = -1,
                // centinelas de la v12: la página se pintó con algún interlineado, justificado o no, con o
                // sin guiones, y no se guardó. Un 1,3 afirmaría lo que pintó una pantalla que nadie registró.
                lineHeightEm = -1f, justified = null, hyphenated = null, pageTurnAnimated = null,
                // y el de la v13: si se desplazó el texto, tampoco se guardó
                continuousScroll = null,
            ),
        )

        /** Inserta una fila por SQL, con cada valor en su afinidad de SQLite. */
        fun SQLiteConnection.insert(
            table: String,
            row: Map<String, Any?>,
        ) {
            val columns = row.keys.joinToString { "`$it`" }
            val marks = row.keys.joinToString { "?" }
            prepare("INSERT INTO `$table` ($columns) VALUES ($marks)").use { statement ->
                row.values.forEachIndexed { i, value ->
                    val index = i + 1
                    when (value) {
                        null -> statement.bindNull(index)
                        is String -> statement.bindText(index, value)
                        is Boolean -> statement.bindLong(index, if (value) 1 else 0)
                        is Int -> statement.bindLong(index, value.toLong())
                        is Long -> statement.bindLong(index, value)
                        is Double -> statement.bindDouble(index, value)
                        else -> error("sin afinidad para $value")
                    }
                }
                statement.step()
            }
        }
    }
}

private const val TABLA_SONDAS =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'retention_probe'"

private const val INDICES_DE_SONDAS =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND tbl_name = 'retention_probe' " +
        "AND name NOT LIKE 'sqlite_autoindex%'"

private const val SQL_DEL_INDICE_DE_SONDAS =
    "SELECT sql FROM sqlite_master WHERE type = 'index' " +
        "AND name = 'index_retention_probe_originSessionId_delayBucket'"

private const val TABLA_DISCONTINUIDADES =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'device_discontinuity'"

private const val INDICES_DE_DISCONTINUIDADES =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND tbl_name = 'device_discontinuity' " +
        "AND name NOT LIKE 'sqlite_autoindex%'"

/**
 * Las tres tablas de la v10 se cuentan juntas: la migración las crea de una vez, así que lo que
 * interesa saber es que están las tres y no cuál de ellas falta.
 */
private const val TABLAS_DE_LA_FASE_8 =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' " +
        "AND name IN ('experiment_run', 'experiment_slot', 'transfer_test')"

/** Las tres tablas nuevas de la v11, que se cuentan juntas por lo mismo que las de la v10. */
private const val TABLAS_DE_LA_FASE_9 =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' " +
        "AND name IN ('text_summary', 'book_quiz', 'book_quiz_item')"

/** Las dos tablas nuevas de la v12, las marcas del lector cómodo, que se cuentan juntas por lo mismo. */
private const val TABLAS_DE_LA_FASE_11 =
    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('bookmark', 'highlight')"

/**
 * Los índices declarados de la tabla que se le ate al parámetro, con su SQL —que es donde pone si son
 * únicos— y ordenados por nombre, para poder compararlos con una lista exacta.
 */
private const val INDICES_DECLARADOS =
    "SELECT name, sql FROM sqlite_master WHERE type = 'index' AND tbl_name = ? " +
        "AND name NOT LIKE 'sqlite_autoindex%' ORDER BY name"
