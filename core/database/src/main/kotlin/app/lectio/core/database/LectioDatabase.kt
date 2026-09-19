package app.lectio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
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
 */
@Database(
    entities = [
        TextEntity::class,
        TextSegmentEntity::class,
        SessionEntity::class,
        SessionBlockEntity::class,
        BlockSegmentEntity::class,
        InteractionEventEntity::class,
    ],
    version = LectioDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class LectioDatabase : RoomDatabase() {
    abstract fun textDao(): TextDao

    abstract fun sessionDao(): SessionDao

    abstract fun blockDao(): BlockDao

    companion object {
        const val VERSION = 2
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

        /** Todas las migraciones, en orden: una por salto de versión. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        @Suppress("SpreadOperator") // una sola vez, al abrir la base
        fun build(context: Context): LectioDatabase = Room.databaseBuilder(context, LectioDatabase::class.java, NAME)
            .addMigrations(*MIGRATIONS)
            .build()
    }
}
