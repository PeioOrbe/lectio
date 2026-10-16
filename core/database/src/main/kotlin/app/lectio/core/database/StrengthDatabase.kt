package app.lectio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.database.entity.BodyWeightEntity
import app.lectio.core.database.entity.StrengthDoubtEntity
import app.lectio.core.database.entity.StrengthRepEntity
import app.lectio.core.database.entity.StrengthSessionEntity
import app.lectio.core.database.entity.StrengthSetEntity

/**
 * El registro de fuerza (fase 12, docs/03 §7), en un fichero propio, `strength.db`, y no en [LectioDatabase]
 * (docs/09 G701):
 *
 * - **No choca con la fase 11**, que sube `lectio.db` a la v12 en su rama mientras esta se escribe. Dos ramas que
 *   suben la misma base escriben dos `MIGRATION_11_12` y dos `12.json`, y la segunda en fusionarse tendría que
 *   renumerar y reescribir su migración, su esquema y su test; y si una llegara antes a un dispositivo, la otra ya
 *   no podría usar ese número (G431).
 * - **No pierde nada**: ninguna tabla de aquí nombra una de la lectura —ni un texto, ni una sesión, ni un trozo—,
 *   así que ninguna escritura del entrenamiento cruza las dos bases y ninguna clave ajena lo pediría. La
 *   restauración, que escribe las dos, las encadena por fuera (G711).
 * - **Al revés que [TimingDatabase], entra en el respaldo**, entera y con sus ficheros auxiliares de SQLite: es
 *   pequeña —unas pocas filas por serie; la grabación vive en `noBackupFilesDir/strength/` (G725) y los clips, en
 *   el PC— y no hay otra copia de ella. Las reglas de respaldo de `app` no la excluyen.
 *
 * **Cada cambio después de la v1 lleva su [Migration] en [MIGRATIONS] y su caso en `StrengthMigrationTest`, aunque
 * no haya llegado a la de publicación** (CLAUDE.md, regla 3): Lectio dev graba con esta base sesiones reales del
 * usuario desde la capa B (G705). Es más estricto que la v1 de `lectio.db`, que cambió durante la fase 1 sin migrar
 * porque no había datos que conservar.
 *
 * Versión 1 (fase 12): `strength_session`, con su configuración congelada embebida; `strength_set`;
 * `strength_rep`; `strength_doubt`; y `body_weight`. Los instantes de pared, con [Converters], como en las otras
 * dos bases; el inventario de discos del congelado, con [StrengthConverters].
 */
@Database(
    entities = [
        StrengthSessionEntity::class,
        StrengthSetEntity::class,
        StrengthRepEntity::class,
        StrengthDoubtEntity::class,
        BodyWeightEntity::class,
    ],
    version = StrengthDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class, StrengthConverters::class)
abstract class StrengthDatabase : RoomDatabase() {
    abstract fun strengthDao(): StrengthDao

    companion object {
        const val VERSION = 1
        const val NAME = "strength.db"

        /** Todas las migraciones, en orden. Vacía mientras solo exista la versión 1. */
        val MIGRATIONS: Array<Migration> = emptyArray()

        @Suppress("SpreadOperator") // una sola vez, al abrir la base
        fun build(context: Context): StrengthDatabase =
            Room.databaseBuilder(context, StrengthDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
