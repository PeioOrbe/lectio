package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lectio.core.database.entity.BodyWeightEntity
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las migraciones de `strength.db` (docs/03 §4 y §7), con su propio [MigrationTestHelper], como `timing.db` lleva el
 * suyo en `MigrationTest`: las versiones de cada base avanzan por separado.
 *
 * **En su propia clase, y no como un caso más de `MigrationTest`, a propósito** (docs/09 G763): la fase 11 añade ahí
 * el de la v12 de `lectio.db` en su rama, y un fichero que las dos fases tocan a la vez es un conflicto en la
 * integración. Aquí no entra nada de la lectura.
 *
 * Hoy solo existe la v1, y hay dos casos: que se crea desde su esquema exportado (`1.json`) y Room la abre sin
 * migrar nada; y la guarda de la regla 3 —cada salto de versión tiene su `Migration`—, que hoy pasa con la lista
 * vacía y se pone en rojo en cuanto alguien suba [StrengthDatabase.VERSION] sin escribir la suya. **Cada versión
 * nueva añade aquí su caso con filas dentro, aunque no haya llegado a la de publicación**: Lectio dev graba con esta
 * base sesiones reales del usuario (G758, G762).
 *
 * El helper va con `AndroidSQLiteDriver`, como el de `MigrationTest`: el de `SupportSQLiteOpenHelper` falla en
 * Windows antes de abrir nada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StrengthMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = context.getDatabasePath("strength-migration-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        file,
        AndroidSQLiteDriver(),
        StrengthDatabase::class,
    )

    @Test
    fun laVersion1SeCreaDesdeSuEsquemaYRoomLaAbreSinMigrar() = runTest {
        helper.createDatabase(1).close()
        helper.runMigrationsAndValidate(StrengthDatabase.VERSION, StrengthDatabase.MIGRATIONS.toList()).close()

        val db = Room.databaseBuilder(context, StrengthDatabase::class.java, file.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(*StrengthDatabase.MIGRATIONS)
            .build()
        val dao = db.strengthDao()
        dao.session("nada").shouldBeNull()
        dao.latestActivityAt().shouldBeNull()
        // y se puede escribir en ella
        val recordedAt = Instant.parse("2026-10-16T08:00:00Z")
        dao.insertBodyWeight(BodyWeightEntity(id = "p1", recordedAt = recordedAt, kg = 78.4))
        dao.latestActivityAt() shouldBe recordedAt
        db.close()
    }

    @Test
    fun cadaSaltoDeVersionDeStrengthTieneSuMigracion() {
        val covered = StrengthDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        covered shouldContainExactly (1 until StrengthDatabase.VERSION).map { it to it + 1 }
    }
}
