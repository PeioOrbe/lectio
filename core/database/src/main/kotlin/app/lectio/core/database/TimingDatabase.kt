package app.lectio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import app.lectio.core.database.dao.TimingDao
import app.lectio.core.database.entity.PresentationSampleEntity

/**
 * Las muestras de timing (docs/03 §2.4), en un fichero propio, `timing.db`, y no en [LectioDatabase].
 * docs/03 §5.1 promete que Auto Backup, con su límite de 25 MB, deja fuera las muestras de timing:
 * son el grueso del volumen y no son irreemplazables. Auto Backup excluye ficheros, no tablas;
 * con las muestras dentro de `lectio.db`, un respaldo de más de 25 MB fallaría entero y en
 * silencio, histórico incluido. Es el mismo razonamiento que saca `gaze.db` a su propia base
 * (docs/03 §2.10). Las reglas de respaldo de `app` excluyen este fichero de la nube, no de la
 * transferencia entre dispositivos.
 *
 * Que se pierdan en una restauración no rompe nada: los agregados de timing de cada bloque y
 * sesión están en `lectio.db`. Tampoco aquí hay migraciones destructivas (CLAUDE.md, regla 3).
 *
 * Versión 1 (fase 1): `presentation_sample`, con `recordedAt` para podar sin cruzar bases.
 */
@Database(
    entities = [PresentationSampleEntity::class],
    version = TimingDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class TimingDatabase : RoomDatabase() {
    abstract fun timingDao(): TimingDao

    companion object {
        const val VERSION = 1
        const val NAME = "timing.db"

        /** Todas las migraciones, en orden. Vacía mientras solo exista la versión 1. */
        val MIGRATIONS: Array<Migration> = emptyArray()

        @Suppress("SpreadOperator") // una sola vez, al abrir la base
        fun build(context: Context): TimingDatabase = Room.databaseBuilder(context, TimingDatabase::class.java, NAME)
            .addMigrations(*MIGRATIONS)
            .build()
    }
}
