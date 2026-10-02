package app.lectio.trainer.di

import android.app.Application
import androidx.datastore.dataStoreFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.datastore.CorruptionSetAside
import app.lectio.core.datastore.DataStoreSettingsRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **El DataStore de los ajustes que monta la app lleva su manejador de fichero roto.** `CorruptionSetAsideTest`
 * prueba el manejador; esto prueba que `PersistenceModule` lo enchufa, que es lo que ningún otro test veía:
 * sin él, un `user_settings.pb` ilegible lanza al leerlo y la app muere en cada arranque.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PersistenceModuleTest {
    @Test
    fun unFicheroDeAjustesIlegibleSeApartaYSeSigueLeyendo() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val file = context.dataStoreFile(DataStoreSettingsRepository.FILE_NAME)
        file.parentFile?.mkdirs()
        // Un campo delimitado que anuncia 127 bytes y trae uno: protobuf lo rechaza como mensaje truncado.
        file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x01))

        val store = PersistenceModule.userSettingsStore(context)
        runBlocking {
            store.data.first()
            Unit
        }

        withClue("el fichero roto queda apartado junto al original, con su sufijo") {
            CorruptionSetAside.asideOf(file).isFile shouldBe true
        }
    }
}
