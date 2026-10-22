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
import app.lectio.core.database.dao.BookQuizDao
import app.lectio.core.database.dao.BookmarkDao
import app.lectio.core.database.dao.DashboardDao
import app.lectio.core.database.dao.DiscontinuityDao
import app.lectio.core.database.dao.DrillDao
import app.lectio.core.database.dao.ExperimentDao
import app.lectio.core.database.dao.FatigueDao
import app.lectio.core.database.dao.HighlightDao
import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.dao.QuestionDao
import app.lectio.core.database.dao.RetentionDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.SummaryDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.dao.TransferDao
import app.lectio.core.database.entity.AdaptiveStateEntity
import app.lectio.core.database.entity.AdaptiveUpdateEntity
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.BookQuizEntity
import app.lectio.core.database.entity.BookQuizItemEntity
import app.lectio.core.database.entity.BookmarkEntity
import app.lectio.core.database.entity.DeviceDiscontinuityEntity
import app.lectio.core.database.entity.DrillResultEntity
import app.lectio.core.database.entity.DrillTrialEntity
import app.lectio.core.database.entity.ExperimentRunEntity
import app.lectio.core.database.entity.ExperimentSlotEntity
import app.lectio.core.database.entity.FatigueReportEntity
import app.lectio.core.database.entity.HighlightEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.LevelProgressEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.database.entity.RetentionProbeEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.database.entity.TextSummaryEntity
import app.lectio.core.database.entity.TransferTestEntity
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
 *
 * Versión 7 (fase 6): la sesión de varios pasos y los ejercicios. `session.planKind`,
 * `session_block.stepIndex`, `answer.stepIndex` y `answer.answeredAt`, y tres tablas nuevas
 * —`session_step`, `drill_result` y `drill_trial`—, con [MIGRATION_6_7], que escribe el paso 0 de
 * cada sesión copiándolo de ella (docs/03 §2.4).
 *
 * Versión 8 (fase 7): `retention_probe`, la cita de una prueba de retención diferida, con
 * [MIGRATION_7_8]. Versión 9 (fase 7): `device_discontinuity`, la marca de cambio de dispositivo de
 * docs/10 §25d, con [MIGRATION_8_9]. Las dos nacen vacías.
 *
 * Versión 10 (fase 8): los experimentos y la transferencia. Tres tablas nuevas —`experiment_run`, el
 * preregistro congelado de un experimento de docs/08 §3; `experiment_slot`, qué lee cada sesión de
 * cada brazo y qué trozos reserva; y `transfer_test`, las cuatro pruebas de **lectura** del
 * calendario de docs/08 §4.1—, con [MIGRATION_9_10]. Las tres nacen vacías y no tocan ninguna tabla
 * anterior.
 *
 * Versión 11 (fase 9): leer un libro de corrido y responder sus preguntas, con [MIGRATION_10_11]. Columnas
 * nuevas en tablas que ya había —`text.pageMap`, el mapa de páginas de un PDF; y `continuedToEnd`, la
 * continuación que termina su trozo, y `sittingId`, la tanda de lectura de corrido, las dos en `session`
 * y en su espejo `session_step`— y tres tablas que nacen vacías: `text_summary`, la cola y el resultado
 * de los resúmenes del modelo del PC, y `book_quiz` y `book_quiz_item`, el cuestionario de un libro. Es
 * **una** migración para las tres áreas de la fase: una base, una versión.
 *
 * Versión 12 (fase 11): el lector cómodo, con [MIGRATION_11_12]. Columnas nuevas en tablas que ya había
 * —la serie de un libro (`text.series` y `text.seriesIndex`); el alcance del cuestionario
 * (`book_quiz.scope` y `book_quiz.chapterSegmentId`), que puede ser de un capítulo; y cuatro campos más de
 * la configuración congelada, el interlineado, el justificado, los guiones y la animación de página, en
 * `session` y en `session_step`— y dos tablas que nacen vacías: `bookmark` y `highlight`, los marcadores
 * y subrayados de un libro. Otra vez **una** migración para toda la fase.
 *
 * Versión 13 (el lector cómodo, después de la fase 11): un campo más de la configuración congelada, si el
 * lector cómodo desplazó el texto en vez de pasar página (`cfg_continuousScroll`), en `session` y en
 * `session_step`, con [MIGRATION_12_13]. Ninguna tabla nueva.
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
        SessionStepEntity::class,
        DrillResultEntity::class,
        DrillTrialEntity::class,
        RetentionProbeEntity::class,
        DeviceDiscontinuityEntity::class,
        ExperimentRunEntity::class,
        ExperimentSlotEntity::class,
        TransferTestEntity::class,
        TextSummaryEntity::class,
        BookQuizEntity::class,
        BookQuizItemEntity::class,
        BookmarkEntity::class,
        HighlightEntity::class,
    ],
    version = LectioDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
// Una clase `@Database` tiene exactamente tantas funciones como DAO tiene la base: no se puede
// partir en dos sin partir la base, y una base partida no tiene transacciones entre sus mitades.
@Suppress("TooManyFunctions")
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

    abstract fun drillDao(): DrillDao

    abstract fun retentionDao(): RetentionDao

    /**
     * Las marcas de cambio de dispositivo (docs/10 §25d), que estrena la v9. Quien las escribe es la
     * restauración (`RoomDataImporter`) y quien las lee es el panel: aquí no hay más.
     */
    abstract fun discontinuityDao(): DiscontinuityDao

    /**
     * El preregistro de un experimento (docs/08 §3) y el reparto de textos de sus plazas, que estrena
     * la v10. **No tiene ni un `@Update` ni un `@Insert` que reemplace** sobre `experiment_run`: la
     * hipótesis y la predicción se escriben al empezar y no hay por dónde reescribirlas (docs/10
     * §129a). La única que sí se reescribe es la conclusión, porque es la interpretación del usuario y
     * no una medida.
     */
    abstract fun experimentDao(): ExperimentDao

    /**
     * Las cuatro pruebas de **lectura** del calendario de transferencia (docs/08 §4.1), que estrena la
     * v10. Sus dos ventanas diferidas —la comprensión a los 10 minutos y la retención a las 24 h— no
     * son lecturas y viven en `retention_probe` desde la v8, así que aquí no están.
     */
    abstract fun transferDao(): TransferDao

    /**
     * La cola de los resúmenes del modelo del PC y lo que devolvió (`text_summary`), que estrena la v11:
     * una fila por trozo, capítulo o libro, que es a la vez el trabajo pendiente y su resultado. Una fila
     * ya resuelta no se reescribe.
     */
    abstract fun summaryDao(): SummaryDao

    /**
     * El cuestionario de un libro (`book_quiz` y `book_quiz_item`), que estrena la v11. Las preguntas que
     * enseñó se congelan al crearlo, y no hay por dónde reescribirlas: lo único que cambia después son
     * las respuestas y la entrega.
     */
    abstract fun bookQuizDao(): BookQuizDao

    /**
     * Los marcadores del lector cómodo (`bookmark`), que estrena la v12: cuelgan del texto, no de una
     * sesión, y no miden nada.
     */
    abstract fun bookmarkDao(): BookmarkDao

    /**
     * Los subrayados del lector cómodo (`highlight`), que estrena la v12: como los marcadores, del texto y
     * no de una sesión. Lo único que se reescribe de uno es su color y su nota.
     */
    abstract fun highlightDao(): HighlightDao

    /**
     * Las lecturas del panel de docs/07 §8 (fase 7). **No añade tablas ni columnas**: son dos consultas
     * de lectura sobre `session_step`, `answer` y `question`, así que el esquema exportado no cambia y
     * `MigrationTest` sigue valiendo igual.
     */
    abstract fun dashboardDao(): DashboardDao

    companion object {
        const val VERSION = 13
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
         * v6 → v7 (fase 6): la sesión de varios pasos (docs/03 §2.4) y los ejercicios.
         *
         * **Toda sesión pasa a tener pasos.** Se crea `session_step` y se escribe el paso 0 de cada
         * sesión que ya había copiándolo de ella: su texto, su trozo, su género y su dificultad
         * congelados, su papel, su configuración entera (las 56 columnas `cfg_`) y sus resultados.
         * Eso no es un centinela sino un hecho: hasta la v7 toda sesión leía un texto con una
         * configuración (G12). Lo que la sesión no tenía se escribe como lo que era: el tipo, el del
         * primer fragmento de la sesión o, sin fragmentos, el que corresponde a su modo
         * (`SessionStepRecord.kindFor`, la misma tabla en SQL); `DONE` si la sesión está cerrada y
         * `PENDING` si no; `completedAt`, su `endedAt`; `forLevel`, si la planificó el programa de
         * niveles; minutos 0, sin WPM del plan —la v6 no lo fijaba— y sin ejercicio ni preguntas.
         *
         * `session.planKind` llega como `READING`, `session_block.stepIndex` y `answer.stepIndex` como
         * 0 —fragmentos y respuestas eran del único paso que tenía su sesión—, y `answer.answeredAt`
         * nulo, y `session_block.framePeriodNanos` también: no se midió. La dificultad del **trozo** del
         * paso 0 (`segmentDifficultyScore`) queda nula: la fila de la sesión solo guarda la del texto, y
         * deducirla de `text_segment` hoy sería inventar lo que no se congeló entonces. `drill_result` y
         * `drill_trial` nacen vacías. Los `DEFAULT` del
         * `ALTER TABLE` solo están para añadir columnas NOT NULL a una tabla con filas, como en la v2 → v3.
         *
         * Pensada para el SQLite de la API 26 (3.18): sin `UPDATE … FROM` (3.33), con `INSERT … SELECT`
         * y subconsultas correlacionadas, y **sin recrear ninguna tabla**: `block_segment` e
         * `interaction_event` cuelgan de `session_block` con CASCADE, y `session_step` de `session`,
         * y un `DROP` con las claves ajenas activas se los llevaría.
         */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `session` ADD COLUMN `planKind` TEXT NOT NULL DEFAULT 'READING'")
                connection.execSQL("ALTER TABLE `session_block` ADD COLUMN `stepIndex` INTEGER NOT NULL DEFAULT 0")
                connection.execSQL("ALTER TABLE `session_block` ADD COLUMN `framePeriodNanos` INTEGER")
                connection.execSQL("ALTER TABLE `answer` ADD COLUMN `stepIndex` INTEGER")
                connection.execSQL("ALTER TABLE `answer` ADD COLUMN `answeredAt` INTEGER")
                connection.execSQL("UPDATE `answer` SET `stepIndex` = 0")
                (CREATE_V7 + INDEX_V7).forEach(connection::execSQL)
                connection.execSQL(INSERT_STEP_ZERO)
            }
        }

        /**
         * La v8 estrena `retention_probe`, la cita de una prueba de retención diferida
         * (docs/03 §2.5, docs/06 §7). **Nace vacía**: no hay filas antiguas que rellenar ni
         * centinela que poner, como pasó con las tres tablas de la v4.
         *
         * Un solo índice, y **único**, sobre (`originSessionId`, `delayBucket`): empieza por la
         * sesión, así que sirve igual para «las sondas de esta lectura», y ser único es lo que hace
         * idempotente programar una sonda —`insert` aborta en vez de reemplazar, que borraría el
         * resultado de una ya respondida—. El de `docs/03` §2.5 sobre `originSessionId` a secas no
         * se crea: sería el mismo prefijo pagando escrituras (misma razón que `adaptive_update`).
         */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(connection: SQLiteConnection) {
                (CREATE_V8 + INDEX_V8).forEach(connection::execSQL)
            }
        }

        /**
         * La v9 estrena `device_discontinuity`, la marca de cambio de dispositivo (docs/10 §25d,
         * hueco H5; docs/03 §5.1). **Nace vacía y no toca nada más**, como la v8: no hay filas
         * antiguas que rellenar ni centinela que poner.
         *
         * **Y nace vacía aunque el historial pueda tener ya un cambio de móvil dentro.** Se podría
         * deducir —mirando dónde cambia `session.deviceModel` entre dos sesiones consecutivas— y no
         * se hace: eso no distingue «cambié de móvil y traje mi historial» de «leí una sesión en la
         * tablet», y escribir una fecha deducida como si fuera la de una restauración es justo lo que
         * docs/03 §4 prohíbe. Una marca es un hecho de la restauración.
         *
         * **Y de ahí el límite de esta tabla, que hay que decir en voz alta**: vacía significa «no se
         * registró ninguna discontinuidad», no «no hubo ningún cambio de móvil». En una base que viene
         * de la v8 las dos cosas son indistinguibles, porque antes de la v9 no había dónde registrarlo.
         * Quien pinte las series no puede prometer que no haya cortes antes de la primera marca; lo que
         * sí tiene para mirarlo a mano es `session.deviceModel`, en cada fila y en el volcado.
         *
         * **Ningún índice**: la clave primaria es `detectedAt` y las dos lecturas ordenan por ella.
         */
        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(connection: SQLiteConnection) {
                CREATE_V9.forEach(connection::execSQL)
            }
        }

        /**
         * La v10 estrena las tres tablas de la fase 8: `experiment_run` (el preregistro de un
         * experimento de docs/08 §3), `experiment_slot` (qué lee cada sesión de cada brazo) y
         * `transfer_test` (las cuatro pruebas de lectura del calendario de docs/08 §4.1). **Las tres
         * nacen vacías y no tocan ninguna tabla anterior**, como la v8 y la v9: no hay filas antiguas
         * que rellenar ni centinela que poner.
         *
         * `experiment_run` **no lleva ningún índice**, y es deliberado: son un puñado de filas —doce
         * sesiones por brazo, así que un experimento dura semanas— y todas las consultas las recorren
         * enteras. Los tres de `experiment_slot` compran **invariantes y no velocidad**, y de ahí que
         * sean únicos: (`runId`, `sessionIndex`) hace idempotente el reparto, (`runId`, `segmentId`)
         * impide que un experimento lea dos veces el mismo trozo, y (`sessionId`) impide que una sesión
         * cumpla dos plazas —SQLite admite varios nulos en un índice único, que es justo lo que hace
         * falta mientras la plaza está sin cumplir—. El de `transfer_test` sobre (`sessionId`,
         * `stepIndex`) dice «una prueba por paso de lectura».
         *
         * `experiment_slot` cuelga de `experiment_run` con CASCADE: una plaza no significa nada sin su
         * experimento y las dos se escriben en la misma transacción. `textId` y `segmentId` **no** son
         * claves ajenas, y `transfer_test` no tiene ninguna, como el resto de tablas que apuntan a
         * `session` o a un texto: guardan lo que se planificó o lo que se midió aunque el texto se
         * quite después.
         *
         * Pensada para el SQLite de la API 26 (3.18), y aquí eso no cuesta nada: son tres `CREATE
         * TABLE` y cuatro `CREATE INDEX`, sin `ALTER TABLE`, sin `UPDATE … FROM` (3.33) y sin recrear
         * ninguna tabla.
         */
        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(connection: SQLiteConnection) {
                (CREATE_V10 + INDEX_V10).forEach(connection::execSQL)
            }
        }

        /**
         * La v11 (fase 9): leer un libro de corrido y responder sus preguntas. **Una sola migración para
         * las tres áreas de la fase**, en este orden: las columnas nuevas de tablas que ya había
         * ([ALTER_V11]), la cola de resúmenes del modelo del PC (`CREATE_V11_SUMMARY` e
         * `INDEX_V11_SUMMARY`, en `SummarySchema.kt`) y el cuestionario del libro
         * (`CREATE_V11_BOOK_QUIZ` e `INDEX_V11_BOOK_QUIZ`, en `BookQuizSchema.kt`). Cada área escribe
         * el SQL de sus tablas al lado de sus entidades, y este es el único sitio que las junta.
         *
         * Lo que llega a las filas que ya había, columna a columna:
         *
         * - `text.pageMap` es **`'UNKNOWN'` solo en los PDF** y nulo en todo lo demás. Un PDF de la v10
         *   tenía páginas y el mapa no se calculó, y no se puede calcular ya, porque el original no se
         *   guarda (docs/10 §28a): eso es un «no lo sabemos» y lleva centinela (docs/03 §4). Un texto
         *   pegado, un TXT, un MD o uno curado **no tienen páginas**, y el nulo lo dice: marcarlos
         *   también diría que tuvieron páginas y se perdieron, que es falso.
         * - `continuedToEnd` llega a 0 en `session` y en `session_step`, y ese 0 **no es un valor por
         *   defecto sino el hecho de la v10**, cuya regla no dejaba que ninguna continuación terminara
         *   su trozo: una lectura retomada otro día empezaba a mitad y nunca era completa.
         * - `sittingId` llega nulo en las dos, y también es el hecho: la v10 no leía de corrido, así que
         *   no hubo ninguna tanda.
         *
         * Las tres tablas nuevas nacen vacías: no hubo resúmenes ni cuestionarios antes de la v11.
         *
         * Pensada para el SQLite de la API 26 (3.18): solo `ALTER TABLE … ADD COLUMN`, un `UPDATE`
         * simple y `CREATE`, sin recrear ninguna tabla —de `session` cuelgan en CASCADE sus pasos y sus
         * fragmentos, y de `text` sus segmentos, y un `DROP` se los llevaría—. Los `DEFAULT` del SQL
         * están solo para poder añadir una columna NOT NULL a una tabla con filas: las entidades no
         * declaran `defaultValue`, como en la v2 → v3.
         */
        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(connection: SQLiteConnection) {
                (ALTER_V11 + CREATE_V11_SUMMARY + INDEX_V11_SUMMARY + CREATE_V11_BOOK_QUIZ + INDEX_V11_BOOK_QUIZ)
                    .forEach(connection::execSQL)
            }
        }

        /**
         * La v12 (fase 11): el lector cómodo. **Una sola migración para toda la fase**, como la v11, en este
         * orden: las columnas nuevas de tablas que ya había ([ALTER_V12]) y las marcas del lector
         * (`CREATE_V12_ANNOTATIONS` e `INDEX_V12_ANNOTATIONS`, en `AnnotationSchema.kt`).
         *
         * Lo que llega a las filas que ya había, columna a columna:
         *
         * - `text.series` y `text.seriesIndex` llegan **nulas, y es el hecho** (G592): hasta la v12 ninguna
         *   importación leía series, así que de ningún texto se conocía. Nulo es «sin serie conocida», que
         *   es justo lo que se sabe, y no esconde ningún valor que la v11 tuviera.
         * - `book_quiz.scope` llega en `'BOOK'` y `book_quiz.chapterSegmentId` nulo, y tampoco son centinelas
         *   (G595): hasta la v12 no existía el cuestionario de un capítulo, así que todos los que hay son del
         *   libro.
         * - En `session` y en `session_step`, los cuatro campos nuevos de la configuración congelada (G588)
         *   **sí llevan centinela**, porque ahí sí hay algo que no sabemos: aquellas sesiones pintaron su
         *   texto con algún interlineado, justificado o no, con o sin guiones, y no se guardó. El
         *   interlineado, `cfg_lineHeightEm`, en -1, como `cfg_questionsPerBlock` en la v4: un 1,3 o un
         *   1,55 afirmaría lo que pintó una pantalla que nadie registró (CLAUDE.md, regla 6). Los tres
         *   booleanos, nulos: «no se registró», que un booleano no puede decir de otro modo.
         * - `bookmark` y `highlight` nacen vacías: antes de la v12 no se podía marcar ni subrayar.
         *
         * Pensada para el SQLite de la API 26 (3.18): solo `ALTER TABLE … ADD COLUMN` y `CREATE`, sin
         * `UPDATE` y sin recrear ninguna tabla —de `session` cuelgan en CASCADE sus pasos y sus
         * fragmentos, de `text` sus segmentos y desde ahora sus marcas, y de `book_quiz` sus preguntas, y
         * un `DROP` se los llevaría—. Los `DEFAULT` del SQL están solo para poder añadir una columna NOT
         * NULL a una tabla con filas: las entidades no declaran `defaultValue`, como en la v3 → v4.
         */
        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(connection: SQLiteConnection) {
                (ALTER_V12 + CREATE_V12_ANNOTATIONS + INDEX_V12_ANNOTATIONS).forEach(connection::execSQL)
            }
        }

        /**
         * La v13: si el lector cómodo **desplazó el texto** en vez de pasar página, el campo
         * `continuousScroll` de la configuración congelada, en `session` y en `session_step` (CLAUDE.md,
         * regla 6). Llega **nulo** a todas las filas que ya había, y es un centinela, «no se registró», como
         * los tres booleanos de la v12: las sesiones cómodas de antes pasaban página, porque no había otra
         * forma, y las demás no desplazan nada, pero un false sería deducirlo y escribir una medida que nadie
         * tomó. Lo que sí se sabe lo dice el modo de la fila.
         *
         * Solo `ALTER TABLE … ADD COLUMN` sin `DEFAULT`, que el SQLite de la API 26 admite, sin `UPDATE` y sin
         * recrear ninguna tabla: de `session` cuelgan en CASCADE sus pasos y sus fragmentos.
         */
        val MIGRATION_12_13: Migration = object : Migration(12, 13) {
            override fun migrate(connection: SQLiteConnection) {
                ALTER_V13.forEach(connection::execSQL)
            }
        }

        /**
         * Todas las migraciones, en orden, una por salto de versión, con la v5 → v6 sobre [clock].
         * Es la **única** lista: [build] registra esta y [MIGRATIONS] es esta con el reloj del
         * sistema. Hubo dos copias a mano y la guarda de la regla 3 (`cadaSaltoDeVersionTieneSuMigracion`)
         * solo miraba la que no corría en el móvil: una v7 olvidada en la otra pasaba el CI y Room
         * fallaba al abrir en el dispositivo.
         */
        internal fun migrations(clock: Clock): Array<Migration> = arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            migration5To6(clock),
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_12_13,
        )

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

/**
 * Las tres tablas de la v7, como las genera Room (`schemas/…/7.json`): los pasos de cada sesión
 * (docs/03 §2.4), las pasadas de los ejercicios y sus ensayos.
 */
private val CREATE_V7 = listOf(
    """
    CREATE TABLE IF NOT EXISTS `session_step` (
        `sessionId` TEXT NOT NULL,
        `stepIndex` INTEGER NOT NULL,
        `kind` TEXT NOT NULL,
        `mode` TEXT NOT NULL,
        `status` TEXT NOT NULL,
        `skipReason` TEXT,
        `plannedMillis` INTEGER NOT NULL,
        `forLevel` INTEGER NOT NULL,
        `role` TEXT NOT NULL,
        `textId` TEXT,
        `segmentId` TEXT,
        `textGenre` TEXT,
        `textDifficultyScore` REAL,
        `segmentDifficultyScore` REAL,
        `difficultyFormulaId` TEXT,
        `targetWpm` INTEGER,
        `drillType` TEXT,
        `aboutStepIndex` INTEGER,
        `delayBucket` TEXT,
        `questionCount` INTEGER,
        `questionSetId` TEXT,
        `questionIds` TEXT NOT NULL,
        `startedAt` INTEGER,
        `completedAt` INTEGER,
        `completed` INTEGER NOT NULL,
        `wordsPresented` INTEGER NOT NULL,
        `charsPresented` INTEGER NOT NULL,
        `syllablesPresented` INTEGER NOT NULL,
        `activeMillis` INTEGER NOT NULL,
        `nominalMillis` INTEGER NOT NULL,
        `nominalWpm` INTEGER NOT NULL,
        `achievedWpm` REAL NOT NULL,
        `backtrackCount` INTEGER NOT NULL,
        `timingValid` INTEGER NOT NULL,
        `timingJitterP95Nanos` INTEGER NOT NULL,
        `extractionQualityLow` INTEGER NOT NULL,
        `excludedFromAnalysis` INTEGER NOT NULL,
        `displayRefreshHz` REAL,
        `powerSaveActive` INTEGER,
        `comprehension` REAL,
        `comprehensionCorrected` REAL,
        `effectiveWpm` REAL,
        `scoreFormulaId` TEXT NOT NULL,
        `accuracy` REAL,
        `cfg_timingMode` TEXT NOT NULL,
        `cfg_minWordMillis` INTEGER NOT NULL,
        `cfg_maxWordFactor` REAL NOT NULL,
        `cfg_lengthWeight` REAL NOT NULL,
        `cfg_referenceChars` REAL NOT NULL,
        `cfg_syllableWeight` REAL NOT NULL,
        `cfg_commaExtraMillis` INTEGER NOT NULL,
        `cfg_semicolonExtraMillis` INTEGER NOT NULL,
        `cfg_periodExtraMillis` INTEGER NOT NULL,
        `cfg_paragraphExtraMillis` INTEGER NOT NULL,
        `cfg_rareWordExtraMillis` INTEGER NOT NULL,
        `cfg_numberExtraMillis` INTEGER NOT NULL,
        `cfg_sentenceInitialFactor` REAL NOT NULL,
        `cfg_lexiconId` TEXT NOT NULL,
        `cfg_orpEnabled` INTEGER NOT NULL,
        `cfg_orpStrategyId` TEXT NOT NULL,
        `cfg_orpProportion` REAL,
        `cfg_orpCustomOffset` INTEGER,
        `cfg_orpCustomMaxIndex` INTEGER,
        `cfg_orpAbStrategyA` TEXT,
        `cfg_orpAbStrategyB` TEXT,
        `cfg_orpAbSeed` INTEGER,
        `cfg_wordsPerFixation` INTEGER NOT NULL,
        `cfg_chunkingStrategyId` TEXT NOT NULL,
        `cfg_chunkTimingId` TEXT NOT NULL,
        `cfg_chunkFixedCostMillis` INTEGER NOT NULL,
        `cfg_fixationsPerLine` INTEGER NOT NULL,
        `cfg_guideLevel` INTEGER NOT NULL,
        `cfg_comprehensionTarget` REAL NOT NULL,
        `cfg_comprehensionIncreaseThreshold` REAL NOT NULL,
        `cfg_comprehensionDecreaseThreshold` REAL NOT NULL,
        `cfg_increasePercent` REAL NOT NULL,
        `cfg_decreasePercent` REAL NOT NULL,
        `cfg_sessionsBeforeIncrease` INTEGER NOT NULL,
        `cfg_questionTypeWeights` TEXT NOT NULL,
        `cfg_fontFamily` TEXT NOT NULL,
        `cfg_fontSizeSp` REAL NOT NULL,
        `cfg_letterSpacingEm` REAL NOT NULL,
        `cfg_readerTheme` TEXT NOT NULL,
        `cfg_textColorArgb` INTEGER NOT NULL,
        `cfg_backgroundColorArgb` INTEGER NOT NULL,
        `cfg_anchorColorArgb` INTEGER NOT NULL,
        `cfg_guideColorArgb` INTEGER NOT NULL,
        `cfg_horizontalMarginDp` INTEGER NOT NULL,
        `cfg_centerGuideVisible` INTEGER NOT NULL,
        `cfg_columnCount` INTEGER NOT NULL,
        `cfg_pacerEnabled` INTEGER NOT NULL,
        `cfg_pacerWpm` INTEGER,
        `cfg_timingSampleRate` INTEGER NOT NULL,
        `cfg_maxWpm` INTEGER NOT NULL,
        `cfg_wpmStep` INTEGER NOT NULL,
        `cfg_hapticsEnabled` INTEGER NOT NULL,
        `cfg_sessionMinutes` INTEGER NOT NULL,
        `cfg_confidenceRatingEnabled` INTEGER NOT NULL,
        `cfg_questionsPerBlock` INTEGER NOT NULL,
        `cfg_optionCount` INTEGER NOT NULL,
        PRIMARY KEY(`sessionId`, `stepIndex`),
        FOREIGN KEY(`sessionId`) REFERENCES `session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `drill_result` (
        `id` TEXT NOT NULL,
        `sessionId` TEXT,
        `stepIndex` INTEGER,
        `drillType` TEXT NOT NULL,
        `level` INTEGER NOT NULL,
        `seed` INTEGER NOT NULL,
        `wordPoolId` TEXT NOT NULL,
        `configJson` TEXT NOT NULL,
        `frameNanos` INTEGER NOT NULL,
        `displayRefreshHz` REAL NOT NULL,
        `deviceModel` TEXT NOT NULL,
        `appVersionCode` INTEGER NOT NULL,
        `fixationFrames` INTEGER NOT NULL,
        `maskFrames` INTEGER NOT NULL,
        `trialCount` INTEGER NOT NULL,
        `correctCount` INTEGER NOT NULL,
        `staircaseTrialCount` INTEGER NOT NULL,
        `staircaseCorrectCount` INTEGER NOT NULL,
        `flaggedCount` INTEGER NOT NULL,
        `meanResponseMillis` REAL NOT NULL,
        `thresholdEstimate` REAL,
        `thresholdUnit` TEXT NOT NULL,
        `thresholdMillis` REAL,
        `thresholdCensoring` TEXT NOT NULL,
        `censoredAtHardEnd` INTEGER NOT NULL,
        `countedReversals` INTEGER NOT NULL,
        `stopReason` TEXT NOT NULL,
        `accuracy` REAL NOT NULL,
        `timingValid` INTEGER NOT NULL,
        `powerSaveActive` INTEGER NOT NULL,
        `eccentricityDeg` REAL,
        `eyeDistanceMethod` TEXT,
        `eyeDistanceCm` REAL,
        `startedAt` INTEGER NOT NULL,
        `completedAt` INTEGER NOT NULL,
        PRIMARY KEY(`id`)
    )
    """.trimIndent(),
    """
    CREATE TABLE IF NOT EXISTS `drill_trial` (
        `drillResultId` TEXT NOT NULL,
        `trialIndex` INTEGER NOT NULL,
        `parameterValue` REAL NOT NULL,
        `stimulus` TEXT NOT NULL,
        `expected` TEXT NOT NULL,
        `given` TEXT,
        `isCorrect` INTEGER NOT NULL,
        `responseMillis` INTEGER NOT NULL,
        `plannedStimulusFrames` INTEGER NOT NULL,
        `shownStimulusFrames` INTEGER NOT NULL,
        `stimulusNanos` INTEGER NOT NULL,
        `maskNanos` INTEGER NOT NULL,
        `flagged` INTEGER NOT NULL,
        `flagReason` TEXT,
        `eccentricityDeg` REAL,
        `side` TEXT,
        `drivesStaircase` INTEGER NOT NULL,
        PRIMARY KEY(`drillResultId`, `trialIndex`),
        FOREIGN KEY(`drillResultId`) REFERENCES `drill_result`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
    )
    """.trimIndent(),
)

/**
 * Los índices de la v7: el del fragmento por paso, los tres del paso —texto y trozo, que miran las
 * guardas de `TextDao`, y el estado dentro de la sesión— y los tres de las pasadas.
 */
/**
 * `retention_probe` tal como la declara `RetentionProbeEntity`: `Instant` va a `INTEGER` por
 * `Converters`, y `DelayBucket` a `TEXT`, que es como Room guarda un enum.
 */
private val CREATE_V8 = listOf(
    "CREATE TABLE IF NOT EXISTS `retention_probe` (" +
        "`id` TEXT NOT NULL, " +
        "`originSessionId` TEXT NOT NULL, " +
        "`originBlockId` TEXT, " +
        "`scheduledFor` INTEGER NOT NULL, " +
        "`completedAt` INTEGER, " +
        "`delayBucket` TEXT NOT NULL, " +
        "`score` REAL, " +
        "`questionSetId` TEXT NOT NULL, " +
        "`notifiedAt` INTEGER, " +
        "PRIMARY KEY(`id`))",
)

private val INDEX_V8 = listOf(
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_retention_probe_originSessionId_delayBucket` " +
        "ON `retention_probe` (`originSessionId`, `delayBucket`)",
)

/**
 * `device_discontinuity` tal como la declara `DeviceDiscontinuityEntity`: el `Instant` de la clave
 * va a `INTEGER` por `Converters`, y la lista de modelos a `TEXT`, que es como el convertidor de
 * `List<String>` la guarda (JSON). **Sin lista de índices al lado**: la clave primaria es el instante
 * y las consultas ordenan por él, así que no hay ninguno que crear.
 */
private val CREATE_V9 = listOf(
    "CREATE TABLE IF NOT EXISTS `device_discontinuity` (" +
        "`detectedAt` INTEGER NOT NULL, " +
        "`fromDeviceModels` TEXT NOT NULL, " +
        "`toDeviceModel` TEXT NOT NULL, " +
        "PRIMARY KEY(`detectedAt`))",
)

/**
 * Las tres tablas de la v10 tal como las declaran `ExperimentRunEntity`, `ExperimentSlotEntity` y
 * `TransferTestEntity` (docs/08 §3 y §4.1). Cómo cae cada tipo: los `Instant` a `INTEGER` por
 * `Converters`; los enums (`ExperimentId`, `ExperimentDesign`, `TextGenre`, `ExperimentMetric`,
 * `PredictionDirection`) a `TEXT`, que es como Room guarda un enum por su nombre; `arms`, que es
 * `List<String>`, a `TEXT` en JSON por el convertidor de listas; el `Int?` de
 * `chunkWordsPerFixation` y el `Boolean?` de `matched` a `INTEGER` que admite nulo, y los `Double?`
 * de `transfer_test` a `REAL` que lo admite; y las cuatro columnas de la predicción con el prefijo
 * `pred_`, que es como Room nombra un `@Embedded`.
 *
 * Los nulos de `transfer_test` son medidas que faltan y no ceros: `matched` nulo es «no había con qué
 * equiparar» —la primera prueba de ese número— y no un veredicto negativo, y `difficultyDelta` y
 * `lengthRatio` se guardan aunque parezcan derivables de los dos trozos, porque la dificultad de
 * `text_segment` se puede recalcular después y la diferencia **de aquel momento** ya no se
 * reconstruiría. Es el mismo motivo por el que la sesión congela la del texto.
 */
private val CREATE_V10 = listOf(
    "CREATE TABLE IF NOT EXISTS `experiment_run` (" +
        "`id` TEXT NOT NULL, " +
        "`templateId` TEXT NOT NULL, " +
        "`name` TEXT NOT NULL, " +
        "`hypothesis` TEXT NOT NULL, " +
        "`design` TEXT NOT NULL, " +
        "`arms` TEXT NOT NULL, " +
        "`plannedSessionsPerArm` INTEGER NOT NULL, " +
        "`textAssignmentSeed` INTEGER NOT NULL, " +
        "`genre` TEXT NOT NULL, " +
        "`targetWpm` INTEGER NOT NULL, " +
        "`chunkWordsPerFixation` INTEGER, " +
        "`deviceModel` TEXT NOT NULL, " +
        "`appVersionCode` INTEGER NOT NULL, " +
        "`startedAt` INTEGER NOT NULL, " +
        "`endedAt` INTEGER, " +
        "`conclusion` TEXT, " +
        "`pred_metric` TEXT NOT NULL, " +
        "`pred_direction` TEXT NOT NULL, " +
        "`pred_favoredArm` TEXT, " +
        "`pred_minimumDifference` REAL NOT NULL, " +
        "PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `experiment_slot` (" +
        "`id` TEXT NOT NULL, " +
        "`runId` TEXT NOT NULL, " +
        "`sessionIndex` INTEGER NOT NULL, " +
        "`arm` TEXT NOT NULL, " +
        "`textId` TEXT NOT NULL, " +
        "`segmentId` TEXT NOT NULL, " +
        "`sessionId` TEXT, " +
        "PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`runId`) REFERENCES `experiment_run`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE IF NOT EXISTS `transfer_test` (" +
        "`id` TEXT NOT NULL, " +
        "`sessionId` TEXT NOT NULL, " +
        "`stepIndex` INTEGER NOT NULL, " +
        "`probe` INTEGER NOT NULL, " +
        "`textId` TEXT NOT NULL, " +
        "`segmentId` TEXT NOT NULL, " +
        "`referenceSegmentId` TEXT, " +
        "`difficultyDelta` REAL, " +
        "`lengthRatio` REAL, " +
        "`matched` INTEGER, " +
        "PRIMARY KEY(`id`))",
)

/**
 * Los cuatro índices de la v10, todos **únicos**, y ninguno en `experiment_run`: los tres de la plaza
 * compran invariantes y no velocidad (el porqué de cada uno, en el KDoc de `MIGRATION_9_10`) y el de
 * la prueba de transferencia dice «una por paso de lectura».
 */
private val INDEX_V10 = listOf(
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_experiment_slot_runId_sessionIndex` " +
        "ON `experiment_slot` (`runId`, `sessionIndex`)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_experiment_slot_runId_segmentId` " +
        "ON `experiment_slot` (`runId`, `segmentId`)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_experiment_slot_sessionId` ON `experiment_slot` (`sessionId`)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_transfer_test_sessionId_stepIndex` " +
        "ON `transfer_test` (`sessionId`, `stepIndex`)",
)

/**
 * Las columnas de la v11 en tablas que ya había, y el centinela de `pageMap` en los PDF (el porqué de
 * cada valor, en el KDoc de `MIGRATION_10_11`). `pageMap` y `sittingId` son `TEXT` que admite nulo, así
 * que se añaden sin `DEFAULT` y nacen nulas; `continuedToEnd` es un booleano NOT NULL, y su `DEFAULT 0`
 * solo está para poder añadirlo a una tabla con filas. Ningún índice nuevo: `sittingId` se cuenta en
 * memoria, y las consultas del progreso ya van por `session_step(textId)`.
 */
private val ALTER_V11 = listOf(
    "ALTER TABLE `text` ADD COLUMN `pageMap` TEXT",
    "UPDATE `text` SET `pageMap` = 'UNKNOWN' WHERE `source` = 'PDF'",
    "ALTER TABLE `session` ADD COLUMN `continuedToEnd` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `session` ADD COLUMN `sittingId` TEXT",
    "ALTER TABLE `session_step` ADD COLUMN `continuedToEnd` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `session_step` ADD COLUMN `sittingId` TEXT",
)

/**
 * Las columnas de la v12 en tablas que ya había (el porqué de cada valor, en el KDoc de `MIGRATION_11_12`).
 * Las que admiten nulo se añaden sin `DEFAULT` y nacen nulas. Las dos NOT NULL, `book_quiz.scope` y
 * `cfg_lineHeightEm`, llevan uno porque sin él no se pueden añadir a una tabla con filas, y es el valor que
 * reciben esas filas —el hecho `'BOOK'` y el centinela -1—; las filas nuevas no lo usan nunca, porque Room
 * escribe todas las columnas. Los cuatro campos de la configuración van **igual en `session` y en
 * `session_step`**, que llevan la misma configuración congelada con el mismo prefijo; [SNAPSHOT_COLUMNS] no
 * los nombra porque es la lista de la v7, la que copia `MIGRATION_6_7`, y así se queda. Ningún índice nuevo:
 * la única consulta que filtra por una de estas columnas, `BookQuizDao.openOf`, entra por el de
 * `book_quiz.textId`.
 */
private val ALTER_V12: List<String> = listOf(
    "ALTER TABLE `text` ADD COLUMN `series` TEXT",
    "ALTER TABLE `text` ADD COLUMN `seriesIndex` REAL",
    "ALTER TABLE `book_quiz` ADD COLUMN `scope` TEXT NOT NULL DEFAULT 'BOOK'",
    "ALTER TABLE `book_quiz` ADD COLUMN `chapterSegmentId` TEXT",
) + listOf("session", "session_step").flatMap { table ->
    listOf(
        "ALTER TABLE `$table` ADD COLUMN `cfg_lineHeightEm` REAL NOT NULL DEFAULT -1",
        "ALTER TABLE `$table` ADD COLUMN `cfg_justified` INTEGER",
        "ALTER TABLE `$table` ADD COLUMN `cfg_hyphenated` INTEGER",
        "ALTER TABLE `$table` ADD COLUMN `cfg_pageTurnAnimated` INTEGER",
    )
}

/**
 * La columna de la v13 (el porqué de su valor, en el KDoc de `MIGRATION_12_13`): un booleano que admite nulo,
 * así que se añade sin `DEFAULT` y nace nulo en las filas que ya había. Igual en `session` y en `session_step`,
 * que llevan la misma configuración congelada con el mismo prefijo. Ningún índice: nada filtra por ella.
 */
private val ALTER_V13: List<String> = listOf("session", "session_step").map { table ->
    "ALTER TABLE `$table` ADD COLUMN `cfg_continuousScroll` INTEGER"
}

private val INDEX_V7 = listOf(
    "CREATE INDEX IF NOT EXISTS `index_session_block_sessionId_stepIndex` " +
        "ON `session_block` (`sessionId`, `stepIndex`)",
    "CREATE INDEX IF NOT EXISTS `index_session_step_textId` ON `session_step` (`textId`)",
    "CREATE INDEX IF NOT EXISTS `index_session_step_segmentId` ON `session_step` (`segmentId`)",
    "CREATE INDEX IF NOT EXISTS `index_session_step_sessionId_status` ON `session_step` (`sessionId`, `status`)",
    "CREATE INDEX IF NOT EXISTS `index_drill_result_completedAt` ON `drill_result` (`completedAt`)",
    "CREATE INDEX IF NOT EXISTS `index_drill_result_drillType` ON `drill_result` (`drillType`)",
    "CREATE INDEX IF NOT EXISTS `index_drill_result_sessionId` ON `drill_result` (`sessionId`)",
)

/**
 * Las 56 columnas de `SessionConfigSnapshot`, con el prefijo `cfg_`: las mismas, en el mismo orden,
 * en `session` y en `session_step` (7.json).
 */
private val SNAPSHOT_COLUMNS = listOf(
    "cfg_timingMode", "cfg_minWordMillis", "cfg_maxWordFactor", "cfg_lengthWeight", "cfg_referenceChars",
    "cfg_syllableWeight", "cfg_commaExtraMillis", "cfg_semicolonExtraMillis", "cfg_periodExtraMillis",
    "cfg_paragraphExtraMillis", "cfg_rareWordExtraMillis", "cfg_numberExtraMillis", "cfg_sentenceInitialFactor",
    "cfg_lexiconId", "cfg_orpEnabled", "cfg_orpStrategyId", "cfg_orpProportion", "cfg_orpCustomOffset",
    "cfg_orpCustomMaxIndex", "cfg_orpAbStrategyA", "cfg_orpAbStrategyB", "cfg_orpAbSeed", "cfg_wordsPerFixation",
    "cfg_chunkingStrategyId", "cfg_chunkTimingId", "cfg_chunkFixedCostMillis", "cfg_fixationsPerLine",
    "cfg_guideLevel", "cfg_comprehensionTarget", "cfg_comprehensionIncreaseThreshold",
    "cfg_comprehensionDecreaseThreshold", "cfg_increasePercent", "cfg_decreasePercent",
    "cfg_sessionsBeforeIncrease", "cfg_questionTypeWeights", "cfg_fontFamily", "cfg_fontSizeSp",
    "cfg_letterSpacingEm", "cfg_readerTheme", "cfg_textColorArgb", "cfg_backgroundColorArgb",
    "cfg_anchorColorArgb", "cfg_guideColorArgb", "cfg_horizontalMarginDp", "cfg_centerGuideVisible",
    "cfg_columnCount", "cfg_pacerEnabled", "cfg_pacerWpm", "cfg_timingSampleRate", "cfg_maxWpm", "cfg_wpmStep",
    "cfg_hapticsEnabled", "cfg_sessionMinutes", "cfg_confidenceRatingEnabled", "cfg_questionsPerBlock",
    "cfg_optionCount",
)

/**
 * El tipo del paso 0 de una sesión migrada: el de su primer fragmento, en el orden en que se
 * guardaron, o, si no llegó a guardar ninguno, el que corresponde a su modo. La tabla del `CASE` es
 * `SessionStepRecord.kindFor` escrita en SQL, y `MigrationTest` comprueba que dicen lo mismo.
 */
private val STEP_ZERO_KIND = """
    COALESCE(
        (SELECT b.`kind` FROM `session_block` AS b WHERE b.`sessionId` = s.`id`
            ORDER BY b.`orderIndex`, b.`startedAt`, b.`id` LIMIT 1),
        CASE s.`mode`
            WHEN 'RSVP' THEN 'RSVP'
            WHEN 'RSVP_ORP' THEN 'RSVP_ORP'
            WHEN 'CHUNKED' THEN 'CHUNKED'
            WHEN 'PERIPHERAL_DRILL' THEN 'VISUAL_FIELD'
            WHEN 'COMPREHENSION_TEST' THEN 'TEST'
            ELSE 'REAL_TEXT'
        END
    )
""".trimIndent()

/**
 * Las columnas del paso 0 que no son copia de una columna de su sesión con el mismo nombre, con lo que
 * se escribe en cada una (el porqué, en el KDoc de `MIGRATION_6_7`).
 */
private val STEP_ZERO_COMPUTED: List<Pair<String, String>> = listOf(
    "sessionId" to "s.`id`",
    "stepIndex" to "0",
    "kind" to STEP_ZERO_KIND,
    "status" to "CASE WHEN s.`endedAt` IS NULL THEN 'PENDING' ELSE 'DONE' END",
    "skipReason" to "NULL",
    "plannedMillis" to "0",
    "forLevel" to "CASE WHEN s.`plannedBy` = 'LEVEL_PROGRAM' THEN 1 ELSE 0 END",
    "targetWpm" to "NULL",
    "drillType" to "NULL",
    "aboutStepIndex" to "NULL",
    "delayBucket" to "NULL",
    "questionCount" to "NULL",
    "questionSetId" to "NULL",
    "questionIds" to "'[]'",
    "completedAt" to "s.`endedAt`",
    "accuracy" to "NULL",
)

/** Las columnas del paso 0 que se copian tal cual de la columna del mismo nombre de su sesión. */
private val STEP_ZERO_COPIED: List<String> = listOf(
    "mode", "role", "textId", "segmentId", "textGenre", "textDifficultyScore", "difficultyFormulaId",
    "startedAt", "completed", "wordsPresented", "charsPresented", "syllablesPresented", "activeMillis",
    "nominalMillis", "nominalWpm", "achievedWpm", "backtrackCount", "timingValid", "timingJitterP95Nanos",
    "extractionQualityLow", "excludedFromAnalysis", "comprehension", "comprehensionCorrected", "effectiveWpm",
    "scoreFormulaId", "displayRefreshHz", "powerSaveActive",
) + SNAPSHOT_COLUMNS

/**
 * El paso 0 de cada sesión, en una sola sentencia: `INSERT … SELECT`, que cualquier SQLite admite, y
 * no un `UPDATE … FROM`, que la API 26 no tiene. Se construye con las dos listas de arriba para que
 * cada una de las 97 columnas salga una sola vez.
 */
private val INSERT_STEP_ZERO: String = run {
    val columns = STEP_ZERO_COMPUTED.map { it.first } + STEP_ZERO_COPIED
    val values = STEP_ZERO_COMPUTED.map { it.second } + STEP_ZERO_COPIED.map { "s.`$it`" }
    "INSERT INTO `session_step` (${columns.joinToString { "`$it`" }})\n" +
        "SELECT ${values.joinToString(",\n    ")}\nFROM `session` AS s"
}
