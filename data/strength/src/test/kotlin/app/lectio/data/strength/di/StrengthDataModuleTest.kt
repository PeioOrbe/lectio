package app.lectio.data.strength.di

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.datastore.CorruptionSetAside
import app.lectio.core.datastore.DataStoreStrengthSettings
import app.lectio.core.model.StrengthPreferences
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **Los ajustes de la fuerza que monta la app llevan su manejador de fichero roto** (fase 12, docs/09 G702).
 * `StrengthSettingsStoreTest`, en `:core:datastore`, prueba el almacén sobre un fichero temporal; esto prueba que el
 * proveedor de Hilt lo monta así y sobre **el** fichero de la app, que es lo que ningún otro test ve: sin el manejador,
 * un `strength_settings.pb` ilegible —uno que vuelve truncado de Auto Backup— lanzaría al leerlo, y la sección de la
 * fuerza no abriría. Es el gemelo de `PersistenceModuleTest`, en `:app`, para los ajustes de la lectura.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class StrengthDataModuleTest {
    @Test
    fun unFicheroDeAjustesIlegibleSeApartaYSeLeenLosDeFabrica() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // Donde lo pone `dataStoreFile`, escrito a mano para no traer `androidx.datastore` a los tests de este módulo.
        val file = File(context.filesDir, "datastore/${DataStoreStrengthSettings.FILE_NAME}")
        file.parentFile?.mkdirs()
        // Un campo delimitado que anuncia 127 bytes y trae uno: protobuf lo rechaza como mensaje truncado.
        file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x01))

        val leidos = runBlocking { StrengthDataModule.strengthSettings(context).preferences.first() }

        leidos shouldBe StrengthPreferences()
        withClue("el fichero roto queda apartado junto al original, con su sufijo") {
            CorruptionSetAside.asideOf(file).isFile shouldBe true
        }
    }
}
