package app.lectio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import app.lectio.core.database.dao.AdaptiveDao
import app.lectio.core.database.dao.AnswerDao
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.FatigueDao
import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.dao.QuestionDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.entity.AdaptiveStateEntity
import app.lectio.core.database.entity.AdaptiveUpdateEntity
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.FatigueReportEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.LevelProgressEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.database.entity.UserProfileEntity
import java.time.Clock

/**
 * La base de datos (docs/03). Los esquemas se exportan a `core/database/schemas/` y van al
 * repositorio: son el registro contra el que se prueban las migraciones.
 *
 * **Ninguna migración destructiva** (CLAUDE.md, regla 3): los datos son meses de entrenamiento
 * irreemplazables. Cada salto de versión lleva su [Migration] en [MIGRATIONS] y su caso en
 * `MigrationTest`; si falta una, Room falla al abrir en lugar de borrar.
 *
 * Versión 1 (fase 1): textos, sesiones, bloques, segmentos de bloque y eventos. Las muestras de
 * timing están en otra base, [TimingDatabase], que queda fuera del respaldo en la nube (docs/03
 * §5.1). La v1 cambió durante la fase 1 antes de publicarse; no hay migración porque no había datos.
 *
 * Versión 2 (fase 2): el borrado lógico de textos (`text.removedAt`) y sus segmentos, capítulos y
 * trozos de entrenamiento (`text_segment`), con [MIGRATION_1_2].
 *
 * Versión 3 (auditoría del modelo de datos, 20-09-2026): la procedencia de la importación en `text`,
 * los caracteres de cada segmento y el índice de `session.segmentId`, con [MIGRATION_2_3].
 *
 * Versión 4 (fase 3): las tres tablas de la comprensión y tres columnas en `session`, con
 * [MIGRATION_3_4]. Versión 5 (fase 3): `text.reservedFor`, con [MIGRATION_4_5].
 *
 * Versión 6 (fase 5): el adaptativo. `session.role`, y cinco tablas nuevas —`fatigue_report`,
 * `adaptive_state`, `adaptive_update`, `level_progress` y `user_profile`— con [migration5To6]. Dos
 * de ellas nacen **con filas**: los nueve niveles y el perfil `"local"`; en una base nueva las
 * escribe [seed], que [build] registra.
 */
@Database(
    entities = [
        TextEntity::class,
        TextSegmentEntity::class,
        SessionEntity::class,
        SessionBlockEntity::class,
        BlockSegmentEntity::class,
        InteractionEventEntity::class,
        QuestionSetEntity::class,
        QuestionEntity::class,
        AnswerEntity::class,
        FatigueReportEntity::class,
        AdaptiveStateEntity::class,
        AdaptiveUpdateEntity::class,
        LevelProgressEntity::class,
        UserProfileEntity::class,
    ],
    version = LectioDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class LectioDatabase : RoomDatabase() {
    abstract fun textDao(): TextDao

    abstract fun sessionDao(): SessionDao

    abstract fun blockDao(): BlockDao

    abstract fun questionDao(): QuestionDao

    abstract fun answerDao(): AnswerDao

    abstract fun fatigueDao(): FatigueDao

    abstract fun adaptiveDao(): AdaptiveDao

    abstract fun levelDao(): LevelDao

    abstract fun profileDao(): ProfileDao

    companion object {
        const val VERSION = 6
        const val NAME = "lectio.db"

        /** El perfil que todas las sesiones llevan desde la v1 (hueco G7): `SessionLifecycle.LOCAL_PROFILE`. */
        const val LOCAL_PROFILE = "local"

        /** Los niveles de docs/07 §6. */
        const val LEVEL_COUNT = 9

        /**
         * v1 → v2 (fase 2): el borrado lógico de textos y la tabla de segmentos (docs/03 §2.1 y §4).
         *
         * `removedAt` llega nulo a las filas que ya había, y aquí nulo no es un "no lo sabemos" que
         * pida centinela (docs/03 §4): la v1 no quitaba textos de la biblioteca, así que todos
         * estaban en ella, que es lo que dice un nulo. `text_segment` nace vacía: los textos de la
         * v1 son pegados y no tienen ni capítulos ni trozos.
         *
         * El SQL es el que genera Room para la v2, copiado de `schemas/…/2.json`, índices incluidos:
         * `MigrationTest` valida la base migrada contra ese esquema. Va sobre [SQLiteConnection]
         * para servir igual con el driver de las pruebas que con el `SupportSQLite` de la app.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `removedAt` INTEGER")
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `text_segment` (`id` TEXT NOT NULL, `textId` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `label` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, " +
                        "`charStart` INTEGER NOT NULL, `charEnd` INTEGER NOT NULL, `contentHash` TEXT NOT NULL, " +
                        "`wordCount` INTEGER NOT NULL, `syllableCount` INTEGER NOT NULL, " +
                        "`difficultyScore` REAL NOT NULL, `genreOverride` TEXT, `hasQuestionSet` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`), FOREIGN KEY(`textId`) REFERENCES `text`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_text_segment_textId` ON `text_segment` (`textId`)",
                )
                connection.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_text_segment_textId_kind_orderIndex` " +
                        "ON `text_segment` (`textId`, `kind`, `orderIndex`)",
                )
            }
        }

        /**
         * v2 → v3 (auditoría del modelo de datos, 20-09-2026): la procedencia de la importación
         * (docs/03 §2.1), los caracteres de cada segmento y el índice de `session.segmentId`.
         *
         * Cada columna nueva llega con **centinela explícito** y no con el valor por defecto de hoy
         * (docs/03 §4): en las filas de la v2 hay que poder distinguir «no lo sabemos» de un valor
         * real, y lo que decidió aquella importación es irrecuperable, porque el fichero original no
         * se copia (docs/10 §28a). De ahí `"UNKNOWN"` y -1.
         *
         * En `sourcePages`, `sourcePageCount` y `genreSuggested` el null es también un valor legítimo
         * de la v3 —el documento entero, un texto que no vino de fichero, ninguna propuesta de
         * género—, así que no distingue por sí solo una fila vieja; y `manuallyEdited` es un booleano
         * y no tiene centinela posible, así que queda en 0. En los cuatro casos, que la fila es de la
         * v2 lo dice su `pipelineVersion` en `"UNKNOWN"`.
         *
         * Los `DEFAULT` del SQL son solo para poder añadir columnas NOT NULL a una tabla con filas:
         * las entidades no declaran `defaultValue`, así que el esquema exportado no lo lleva y
         * `MigrationTest` valida igual.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `text` ADD COLUMN `cleanersDisabled` TEXT NOT NULL DEFAULT 'UNKNOWN'",
                )
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `hyphenJoinsApplied` INTEGER NOT NULL DEFAULT -1")
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `hyphenJoinsConfirmed` INTEGER NOT NULL DEFAULT -1")
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `hyphenJoinsRejected` INTEGER NOT NULL DEFAULT -1")
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `manuallyEdited` INTEGER NOT NULL DEFAULT 0")
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `pipelineVersion` TEXT NOT NULL DEFAULT 'UNKNOWN'")
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `sourcePages` TEXT")
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `sourcePageCount` INTEGER")
                connection.execSQL(
                    "ALTER TABLE `text` ADD COLUMN `qualityFormulaId` TEXT NOT NULL DEFAULT 'UNKNOWN'",
                )
                connection.execSQL(
                    "ALTER TABLE `text` ADD COLUMN `difficultyFormulaId` TEXT NOT NULL DEFAULT 'UNKNOWN'",
                )
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `genreSuggested` TEXT")
                connection.execSQL("ALTER TABLE `text_segment` ADD COLUMN `charCount` INTEGER NOT NULL DEFAULT -1")
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_session_segmentId` ON `session` (`segmentId`)",
                )
            }
        }

        /**
         * v3 → v4 (fase 3): la comprensión. Tres tablas nuevas —`question_set`, `question` y
         * `answer` (docs/03 §2.5)— y tres columnas en `session`.
         *
         * Las tres tablas nacen vacías, así que no hay centinela que poner. Las columnas sí:
         *
         * - `difficultyFormulaId` cierra el hueco que dejó abierto la auditoría del 20-09-2026. Su
         *   centinela es `"DIFFICULTY_1"` y no `"UNKNOWN"`, y es el único caso del proyecto en que
         *   eso es correcto: es la única fórmula de dificultad que ha existido nunca, así que en una
         *   fila de la v3 no hay nada que no sepamos.
         * - `cfg_questionsPerBlock` y `cfg_optionCount` sí llevan centinela de verdad, -1: una
         *   sesión de la v3 no midió comprensión, no tenía preguntas y por tanto **no** había cuatro
         *   opciones. Poner un 4 ahí sería afirmar una *k* que nadie usó, y con ella se corrige por
         *   azar (docs/04 §7.1): es justo el valor que la regla 6 de CLAUDE.md prohibe inventar.
         *
         * `retention_probe` no se crea todavía: la ventana inmediata no la necesita y las tres
         * diferidas son de la fase 7, que la traerá con su propia migración (docs/06 §7).
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) {
                (CREATE_V4 + INDEX_V4).forEach(connection::execSQL)
                connection.execSQL(
                    "ALTER TABLE `session` ADD COLUMN `difficultyFormulaId` TEXT NOT NULL DEFAULT 'DIFFICULTY_1'",
                )
                connection.execSQL(
                    "ALTER TABLE `session` ADD COLUMN `cfg_questionsPerBlock` INTEGER NOT NULL DEFAULT -1",
                )
                connection.execSQL("ALTER TABLE `session` ADD COLUMN `cfg_optionCount` INTEGER NOT NULL DEFAULT -1")
            }
        }

        /**
         * v4 → v5 (fase 3): para qué está reservado un texto del corpus (docs/06 §2.2).
         *
         * Con centinela, como manda docs/03 §4: en las filas de la v4 no se preguntó, y `"UNKNOWN"`
         * lo dice. Podría deducirse que ninguna estaba reservada —el corpus se carga desde esta
         * misma fase, así que antes de la v5 no había textos curados— pero escribir `"NONE"` sería
         * afirmar algo que la v4 no guardó, y quien lea estos datos dentro de un año no podrá
         * distinguir lo deducido de lo medido. Para elegir texto, `"UNKNOWN"` y `"NONE"` se tratan
         * igual: ninguno de los dos está reservado.
         */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `text` ADD COLUMN `reservedFor` TEXT NOT NULL DEFAULT 'UNKNOWN'")
            }
        }

        /**
         * v5 → v6 (fase 5): el adaptativo. `session.role` y cinco tablas nuevas (docs/03 §2.6–§2.8 y
         * §6). Es la primera migración que escribe **filas**, y por eso recibe un [clock].
         *
         * `session.role` lleva centinela, `"UNKNOWN"`, con el criterio exacto de `reservedFor` en la
         * v5: se podría deducir que ninguna sesión anterior fue un sondeo, porque el sondeo no
         * existía, pero escribir `STANDARD` sería afirmar algo que la v5 no guardó. Para decidir si
         * una sesión fue sondeo, `"UNKNOWN"` y `STANDARD` se tratan igual; la fila sigue diciendo que
         * no se preguntó. La columna es texto y no el enum para que ese valor quepa
         * (`SessionRole.of` devuelve null con él).
         *
         * Las tablas nuevas **casi no llevan centinela**, y no por descuido: `fatigue_report`,
         * `adaptive_state` y `adaptive_update` nacen vacías, que es la verdad —nadie declaró fatiga
         * ni hubo controlador antes de la v6—; y `level_progress` y `user_profile` nacen con **hechos
         * calculados, no conjeturas**. Los nueve niveles existen desde el primer día, y el 1 quedó
         * disponible en el instante de la migración: `unlockedAt` guarda ese instante porque es
         * cuando pasó. El perfil `"local"` es el que todas las sesiones llevan desde la v1 (hueco
         * G7): su `createdAt` es cuándo empezó la primera sesión, o el instante de la migración si no
         * hay ninguna; sus totales se suman en SQL sobre las sesiones **cerradas**; y su mejor WPM
         * sale solo de las sesiones con comprensión medida y dentro del análisis, porque un WPM sin
         * su comprensión no es un resultado (CLAUDE.md, regla 2): es 0 si no hay ninguna, y la
         * mejor comprensión es nula; y su racha de fatiga (docs/10 §137) es 0 porque antes de la v6
         * no había informes de fatiga que contar. La excepción es `preferredWordsPerFixation`, que
         * no se deduce de ninguna sesión y llega con -1: lo que el usuario tiene está en los ajustes,
         * y el 1 por defecto sería justo «el valor por defecto actual» que docs/03 §4 prohíbe. Los
         * `DEFAULT` del `ALTER TABLE` están solo para añadir una columna NOT NULL a una tabla con
         * filas, como en la v2 → v3.
         */
        @Suppress("MagicNumber") // la versión de origen y la de destino, como en las demás migraciones
        fun migration5To6(clock: Clock): Migration = object : Migration(5, 6) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `session` ADD COLUMN `role` TEXT NOT NULL DEFAULT 'UNKNOWN'")
                (CREATE_V6 + INDEX_V6).forEach(connection::execSQL)
                seedRows(connection, clock.millis())
            }
        }

        /**
         * Todas las migraciones, en orden, una por salto de versión, con la v5 → v6 sobre [clock].
         * Es la **única** lista: [build] registra esta y [MIGRATIONS] es esta con el reloj del
         * sistema. Hubo dos copias a mano y la guarda de la regla 3 (`cadaSaltoDeVersionTieneSuMigracion`)
         * solo miraba la que no corría en el móvil: una v7 olvidada en la otra pasaba el CI y Room
         * fallaba al abrir en el dispositivo.
         */
        internal fun migrations(clock: Clock): Array<Migration> =
            arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, migration5To6(clock))

        /** [migrations] con el reloj del sistema: lo que corre en el móvil. */
        val MIGRATIONS: Array<Migration> = migrations(Clock.systemUTC())

        /**
         * Las filas con las que nace una base **nueva** (v6): los nueve niveles, con el 1 abierto en
         * ese instante, y el perfil `"local"` con todo a cero. Son las mismas filas que
         * [migration5To6] escribe sobre una base que ya existía, calculadas con la misma consulta:
         * sin sesiones, los totales salen a cero y `createdAt` es el instante de crear la base.
         *
         * Va como `Callback` de Room porque una base nueva no pasa por ninguna migración, y sin esto
         * `level_progress` y `user_profile` estarían vacías justo en la instalación limpia: los niveles
         * no tendrían fila y el perfil no existiría.
         */
        fun seed(clock: Clock): Callback = object : Callback() {
            override fun onCreate(connection: SQLiteConnection) = seedRows(connection, clock.millis())
        }

        @Suppress("SpreadOperator") // una sola vez, al abrir la base
        fun build(
            context: Context,
            clock: Clock,
        ): LectioDatabase = Room.databaseBuilder(context, LectioDatabase::class.java, NAME)
            .addMigrations(*migrations(clock))
            .addCallback(seed(clock))
            .build()

        /**
         * Los nueve niveles y el perfil `"local"`, con [nowMillis] como instante de partida. Lo que
         * calcula cada columna está en el KDoc de [migration5To6].
         */
        private fun seedRows(
            connection: SQLiteConnection,
            nowMillis: Long,
        ) {
            connection.prepare(INSERT_LEVEL).use { statement ->
                for (level in 1..LEVEL_COUNT) {
                    statement.reset()
                    statement.bindLong(1, level.toLong())
                    if (level == 1) statement.bindLong(2, nowMillis) else statement.bindNull(2)
                    statement.step()
                }
            }
            connection.prepare(INSERT_PROFILE).use { statement ->
                statement.bindText(1, LOCAL_PROFILE)
                statement.bindLong(2, nowMillis)
                statement.step()
            }
        }
    }
}

/**
 * Las tres tablas de la comprensión, que la v4 crea vacías (docs/03 §2.5). Están fuera de la
 * migración para que `migrate` se lea de un vistazo y para poder compararlas a ojo con el esquema
 * exportado, que es lo que `MigrationTest` valida.
 */
private val CREATE_V4 = listOf(
    """
    CREATE TABLE IF NOT EXISTS `question_set` (
        `id` TEXT NOT NULL,
        `segmentId` TEXT,
        `segmentHash` TEXT NOT NULL,
        `generatorId` TEXT NOT NULL,
        `generatorVersion` TEXT NOT NULL,
        `qualityTier` TEXT NOT NULL,
        `variant` TEXT,
        `createdAt` INTEGER NOT NULL,
        `language` TEXT NOT NULL,
        PRIMARY KEY(`id`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `question` (
        `id` TEXT NOT NULL,
        `questionSetId` TEXT NOT NULL,
        `orderIndex` INTEGER NOT NULL,
        `type` TEXT NOT NULL,
        `stem` TEXT NOT NULL,
        `options` TEXT NOT NULL,
        `correctIndex` INTEGER NOT NULL,
        `optionCount` INTEGER NOT NULL,
        `sourceCharStart` INTEGER,
        `sourceCharEnd` INTEGER,
        `isTrap` INTEGER NOT NULL,
        `discriminationHint` REAL,
        PRIMARY KEY(`id`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `answer` (
        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
        `sessionId` TEXT NOT NULL,
        `blockId` TEXT,
        `questionId` TEXT NOT NULL,
        `selectedIndex` INTEGER,
        `isCorrect` INTEGER NOT NULL,
        `responseMillis` INTEGER NOT NULL,
        `confidence` INTEGER,
        `delayBucket` TEXT NOT NULL
    )
    """.trimIndent(),
)

/** Los índices de esas tres tablas: los que declara cada entidad, ni uno más. */
private val INDEX_V4 = listOf(
    "CREATE INDEX IF NOT EXISTS `index_question_set_segmentId` ON `question_set` (`segmentId`)",
    "CREATE INDEX IF NOT EXISTS `index_question_set_segmentHash` ON `question_set` (`segmentHash`)",
    "CREATE INDEX IF NOT EXISTS `index_question_questionSetId` ON `question` (`questionSetId`)",
    "CREATE INDEX IF NOT EXISTS `index_answer_sessionId` ON `answer` (`sessionId`)",
    "CREATE INDEX IF NOT EXISTS `index_answer_blockId` ON `answer` (`blockId`)",
    "CREATE INDEX IF NOT EXISTS `index_answer_questionId` ON `answer` (`questionId`)",
)

/**
 * Las cinco tablas del adaptativo, como las genera Room para la v6 (`schemas/…/6.json`): la fatiga
 * (docs/03 §2.6), el estado por bucket (§2.7), el registro de cada ajuste (§6), los niveles y el
 * perfil (§2.8).
 */
private val CREATE_V6 = listOf(
    """
    CREATE TABLE IF NOT EXISTS `fatigue_report` (
        `sessionId` TEXT NOT NULL,
        `visualFatigue` INTEGER NOT NULL,
        `mentalFatigue` INTEGER NOT NULL,
        `perceivedDifficulty` INTEGER,
        `concentration` INTEGER,
        `subvocalization` INTEGER,
        `note` TEXT,
        `recordedAt` INTEGER NOT NULL,
        `secondsSinceSessionEnd` INTEGER NOT NULL,
        PRIMARY KEY(`sessionId`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `adaptive_state` (
        `profileId` TEXT NOT NULL,
        `modeFamily` TEXT NOT NULL,
        `genreFamily` TEXT NOT NULL,
        `priorAsymptote` REAL NOT NULL,
        `priorW50` REAL NOT NULL,
        `priorSlope` REAL NOT NULL,
        `w50` REAL NOT NULL,
        `slope` REAL NOT NULL,
        `asymptote` REAL NOT NULL,
        `fitConfidence` REAL NOT NULL,
        `observationCount` INTEGER NOT NULL,
        `currentTargetWpm` INTEGER NOT NULL,
        `sustainableWpm` INTEGER NOT NULL,
        `sustainableWpmError` INTEGER NOT NULL,
        `plateauDetected` INTEGER NOT NULL,
        `plateauWpm` INTEGER,
        `lastComprehension` REAL,
        `consecutiveHighComprehension` INTEGER NOT NULL,
        `consecutiveLowComprehension` INTEGER NOT NULL,
        `sessionsSinceProbe` INTEGER NOT NULL,
        `fatigueCap` INTEGER,
        `updatedAt` INTEGER NOT NULL,
        PRIMARY KEY(`profileId`, `modeFamily`, `genreFamily`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `adaptive_update` (
        `id` TEXT NOT NULL,
        `sessionId` TEXT NOT NULL,
        `profileId` TEXT NOT NULL,
        `modeFamily` TEXT NOT NULL,
        `genreFamily` TEXT NOT NULL,
        `observedWpm` REAL,
        `observedComprehensionRaw` REAL,
        `observedComprehensionCorrected` REAL,
        `observationWeight` REAL NOT NULL,
        `reason` TEXT NOT NULL,
        `targetBefore` INTEGER NOT NULL,
        `targetAfter` INTEGER NOT NULL,
        `sustainableWpm` INTEGER,
        `sustainableWpmError` INTEGER,
        `fitConfidence` REAL NOT NULL,
        `observationCount` INTEGER NOT NULL,
        `curveActive` INTEGER NOT NULL,
        `plateauDetected` INTEGER NOT NULL,
        `probeNext` INTEGER NOT NULL,
        `probeWpm` INTEGER,
        `fatigueAdvice` TEXT NOT NULL,
        `plateauAdvice` TEXT NOT NULL,
        `recordedAt` INTEGER NOT NULL,
        PRIMARY KEY(`id`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `level_progress` (
        `levelId` INTEGER NOT NULL,
        `unlockedAt` INTEGER,
        `completedAt` INTEGER,
        `sessionsCompleted` INTEGER NOT NULL,
        `bestComprehension` REAL,
        `bestSustainableWpm` INTEGER,
        PRIMARY KEY(`levelId`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `user_profile` (
        `id` TEXT NOT NULL,
        `createdAt` INTEGER NOT NULL,
        `displayName` TEXT,
        `baselineWpm` INTEGER,
        `baselineComprehension` REAL,
        `baselineMeasuredAt` INTEGER,
        `currentLevel` INTEGER NOT NULL,
        `maxWpmEverRecorded` INTEGER NOT NULL,
        `bestComprehension` REAL,
        `totalSessions` INTEGER NOT NULL,
        `totalActiveMillis` INTEGER NOT NULL,
        `totalWordsProcessed` INTEGER NOT NULL,
        `preferredWordsPerFixation` INTEGER NOT NULL,
        `fatigueStreak` INTEGER NOT NULL,
        PRIMARY KEY(`id`)
    )
    """.trimIndent(),
)

/**
 * Los índices de `adaptive_update`: el único que hace verdad «una fila por sesión y bucket» —y que
 * sirve para buscar por sesión, porque empieza por ella—, y el de la serie por bucket y fecha
 * (docs/03 §6).
 */
private val INDEX_V6 = listOf(
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_adaptive_update_sessionId_profileId_modeFamily_genreFamily` " +
        "ON `adaptive_update` (`sessionId`, `profileId`, `modeFamily`, `genreFamily`)",
    "CREATE INDEX IF NOT EXISTS `index_adaptive_update_profileId_modeFamily_genreFamily_recordedAt` " +
        "ON `adaptive_update` (`profileId`, `modeFamily`, `genreFamily`, `recordedAt`)",
)

/** Un nivel: el 1 con su instante de apertura, los demás cerrados; contadores a cero y máximos sin medir. */
private const val INSERT_LEVEL =
    "INSERT INTO `level_progress` (`levelId`, `unlockedAt`, `completedAt`, `sessionsCompleted`, " +
        "`bestComprehension`, `bestSustainableWpm`) VALUES (?, ?, NULL, 0, NULL, NULL)"

/**
 * El perfil, con sus totales sumados de las sesiones que haya. `?1` es el id y `?2` el instante de
 * partida, que solo entra en `createdAt` si no hay ninguna sesión. Los totales cuentan las sesiones
 * **cerradas**; el mejor WPM y la mejor comprensión, solo las medidas y dentro del análisis
 * (CLAUDE.md, regla 2), y el WPM se redondea porque la columna es entera. Con la tabla vacía, los
 * agregados dan nulo y `COALESCE` los deja a cero.
 *
 * `preferredWordsPerFixation` es la única columna que no es ni suma ni nulo ni hecho, y lleva
 * centinela, -1 (`UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED`): lo que el usuario tiene está en
 * los ajustes, que esta consulta no ve, y sembrar el 1 por defecto de `UserSettings` afirmaría una
 * preferencia de alguien que desde la fase 4 puede entrenar con tres (docs/03 §4, «nunca el valor
 * por defecto actual»). `fatigueStreak` nace a 0 y ese 0 sí es un hecho: la racha cuenta informes
 * de fatiga (docs/10 §137) y antes de la v6 no había ninguno.
 */
private val INSERT_PROFILE = """
    INSERT INTO `user_profile` (`id`, `createdAt`, `displayName`, `baselineWpm`, `baselineComprehension`,
        `baselineMeasuredAt`, `currentLevel`, `maxWpmEverRecorded`, `bestComprehension`, `totalSessions`,
        `totalActiveMillis`, `totalWordsProcessed`, `preferredWordsPerFixation`, `fatigueStreak`)
    SELECT ?1,
        COALESCE((SELECT MIN(startedAt) FROM session), ?2),
        NULL, NULL, NULL, NULL,
        1,
        COALESCE((SELECT CAST(ROUND(MAX(achievedWpm)) AS INTEGER) FROM session
            WHERE endedAt IS NOT NULL AND comprehension IS NOT NULL AND excludedFromAnalysis = 0), 0),
        (SELECT MAX(comprehension) FROM session
            WHERE endedAt IS NOT NULL AND comprehension IS NOT NULL AND excludedFromAnalysis = 0),
        (SELECT COUNT(*) FROM session WHERE endedAt IS NOT NULL),
        COALESCE((SELECT SUM(activeMillis) FROM session WHERE endedAt IS NOT NULL), 0),
        COALESCE((SELECT SUM(wordsPresented) FROM session WHERE endedAt IS NOT NULL), 0),
        -1,
        0
""".trimIndent()
