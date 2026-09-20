package app.lectio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import app.lectio.core.database.dao.AnswerDao
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.QuestionDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity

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

    companion object {
        const val VERSION = 5
        const val NAME = "lectio.db"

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

        /** Todas las migraciones, en orden: una por salto de versión. */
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

        val MIGRATIONS: Array<Migration> =
            arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

        @Suppress("SpreadOperator") // una sola vez, al abrir la base
        fun build(context: Context): LectioDatabase = Room.databaseBuilder(context, LectioDatabase::class.java, NAME)
            .addMigrations(*MIGRATIONS)
            .build()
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
