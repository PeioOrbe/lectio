package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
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
 * El helper va con `AndroidSQLiteDriver` y no con el constructor de `SupportSQLiteOpenHelper`:
 * `SupportSQLiteDriver` compara rutas cortando por `/` y en Windows falla antes de abrir nada
 * (androidx.sqlite 2.6, comprobado el 18-09-2026). En el CI, que es Linux, daría igual.
 */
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
    fun laVersion1SeCreaDesdeSuEsquemaYRoomLaAbreSinMigrar() = runTest {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(LectioDatabase.VERSION, LectioDatabase.MIGRATIONS.toList()).close()
        val db = Room.databaseBuilder(context, LectioDatabase::class.java, file.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(*LectioDatabase.MIGRATIONS)
            .build()
        db.textDao().findByHash("nada").shouldBeNull()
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

    @Test
    fun cadaSaltoDeVersionTieneSuMigracion() {
        val covered = LectioDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        covered shouldContainExactly (1 until LectioDatabase.VERSION).map { it to it + 1 }
        val timingCovered = TimingDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        timingCovered shouldContainExactly (1 until TimingDatabase.VERSION).map { it to it + 1 }
    }
}
