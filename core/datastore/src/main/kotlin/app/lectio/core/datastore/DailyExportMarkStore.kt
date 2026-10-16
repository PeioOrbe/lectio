package app.lectio.core.datastore

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.dataStoreFile
import app.lectio.domain.DailyExportMark
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * Serializador de [ExportState]. Un fichero ilegible es un error explícito y **no** un estado vacío,
 * como en [UserSettingsSerializer]: unos ajustes vacíos son molestos, pero una marca vacía inventada
 * diría «nunca se ha copiado» y la copia de hoy saldría otra vez, que es el fallo barato; al revés
 * —devolver una marca de hoy por un fichero roto— se perdería un día. Fallar deja que lo decida
 * quien llama.
 */
object ExportStateSerializer : Serializer<ExportState> {
    override val defaultValue: ExportState = ExportState.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): ExportState = try {
        ExportState.parseFrom(input)
    } catch (e: InvalidProtocolBufferException) {
        throw CorruptionException("export_state.pb ilegible", e)
    }

    override suspend fun writeTo(
        t: ExportState,
        output: OutputStream,
    ) = t.writeTo(output)
}

/**
 * [DailyExportMark] sobre un DataStore Proto propio, `export_state.pb` (docs/03 §5.1 punto 2).
 *
 * **Lo que el tipo hace imposible**, que es por lo que esta clase existe en lugar de un `long` en
 * cualquier sitio:
 * - **Confundir «nunca» con el 1 de enero de 1970.** El campo es `optional` y se lee por su has-bit,
 *   como las dos marcas del bloque 100 de `user_settings.proto`. Un fichero recién creado tiene el
 *   campo ausente, `lastSuccessfulExportAt()` devuelve `null`, y `null` no es una fecha.
 * - **Anotar un intento que falló.** Aquí no se puede impedir —esta clase escribe lo que le pidan—,
 *   y por eso el orden lo garantiza `RunDailyExport`, que es el único que llama a
 *   [recordSuccessfulExport] y solo desde la rama `Copied`. Dicho en voz alta para que nadie busque
 *   aquí una guarda que no está.
 *
 * **Lo que esta clase no hace**: no compara con lo que ya había. Una marca se escribe tal cual,
 * también si fuera anterior a la guardada; comprobarlo escondería una corrección legítima del reloj.
 *
 * **El fichero no viaja a otro móvil.** `export_state.pb` queda fuera de Auto Backup y de la
 * transferencia entre dispositivos (`backup_rules.xml` y `data_extraction_rules.xml`, en `:app`), por el
 * mismo motivo que la base de WorkManager (docs/03 §5.1): un hecho del almacenamiento de otro móvil no
 * significa nada en este. Si viajara, lo que provocaría **no** sería una copia de más sino una de menos:
 * con la marca del móvil viejo, `DecideDailyExport` vería «ya se copió hoy» o «nada nuevo desde la última
 * copia» —la actividad que trae `lectio.db` es anterior a esa marca— y el móvil nuevo no escribiría su
 * copia, mientras Ajustes enseñaría una fecha que en él nunca pasó. Sin el fichero, la primera pasada ve
 * `null` y copia, que es la verdad en ese móvil.
 */
class DataStoreDailyExportMark(private val dataStore: DataStore<ExportState>) : DailyExportMark {
    override suspend fun lastSuccessfulExportAt(): Instant? = dataStore.data.first().let { state ->
        if (state.hasLastSuccessfulExportAtMillis()) {
            Instant.ofEpochMilli(state.lastSuccessfulExportAtMillis)
        } else {
            // Ausente: no se ha copiado nunca. No es epoch 0 y no es hoy.
            null
        }
    }

    override suspend fun recordSuccessfulExport(at: Instant) {
        dataStore.updateData { current ->
            current.toBuilder().setLastSuccessfulExportAtMillis(at.toEpochMilli()).build()
        }
    }

    companion object {
        const val FILE_NAME = "export_state.pb"

        /**
         * El almacén ya montado, uno por proceso: un DataStore es dueño de su fichero y dos instancias
         * sobre el mismo se pisarían. Quien llama lo provee con `@Singleton`.
         *
         * Devuelve [DailyExportMark] y no la clase ni el `DataStore` a propósito: así el módulo que lo
         * provee —`:data:sessions`— no tiene que nombrar ningún tipo de `androidx.datastore`, que es
         * una dependencia de este módulo y no suya.
         */
        fun create(context: Context): DailyExportMark = DataStoreDailyExportMark(
            DataStoreFactory.create(
                serializer = ExportStateSerializer,
                produceFile = { context.dataStoreFile(FILE_NAME) },
            ),
        )
    }
}
