package app.lectio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.PresentationSampleEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity

/**
 * La base de datos (docs/03). Los esquemas se exportan a `core/database/schemas/` y van al
 * repositorio: son el registro contra el que se prueban las migraciones.
 *
 * **Ninguna migración destructiva** (CLAUDE.md, regla 3): los datos son meses de entrenamiento
 * irreemplazables. Cada salto de versión lleva su [Migration] en [MIGRATIONS] y su caso en
 * `MigrationTest`; si falta una, Room falla al abrir en lugar de borrar.
 *
 * Versión 1 (fase 1): textos, sesiones, bloques, segmentos, muestras de timing y eventos. La v1
 * cambió durante la fase 1 antes de publicarse; no hay migración porque no había datos.
 */
@Database(
    entities = [
        TextEntity::class,
        SessionEntity::class,
        SessionBlockEntity::class,
        BlockSegmentEntity::class,
        PresentationSampleEntity::class,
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
        const val VERSION = 1
        const val NAME = "lectio.db"

        /** Todas las migraciones, en orden. Vacía mientras solo exista la versión 1. */
        val MIGRATIONS: Array<Migration> = emptyArray()

        @Suppress("SpreadOperator") // una sola vez, al abrir la base
        fun build(context: Context): LectioDatabase = Room.databaseBuilder(context, LectioDatabase::class.java, NAME)
            .addMigrations(*MIGRATIONS)
            .build()
    }
}
