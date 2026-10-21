package app.lectio.core.datastore

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.dataStoreFile
import app.lectio.core.model.StrengthPreferences
import app.lectio.domain.strength.StrengthSettingsRepository
import com.google.protobuf.InvalidProtocolBufferException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Serializador de [StrengthSettings], con la conducta de [UserSettingsSerializer]: un fichero ilegible es un error
 * explícito y no unos ajustes vacíos, así que lanza [CorruptionException] y no devuelve [defaultValue]. Qué se hace
 * con ese error lo decide el manejador que le pone [DataStoreStrengthSettings.create]: apartar el fichero.
 */
object StrengthSettingsSerializer : Serializer<StrengthSettings> {
    override val defaultValue: StrengthSettings = StrengthSettings.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): StrengthSettings = try {
        StrengthSettings.parseFrom(input)
    } catch (e: InvalidProtocolBufferException) {
        throw CorruptionException("strength_settings.pb ilegible", e)
    }

    override suspend fun writeTo(
        t: StrengthSettings,
        output: OutputStream,
    ) = t.writeTo(output)
}

/**
 * [StrengthSettingsRepository] sobre su propio DataStore, `strength_settings.pb`, y no sobre el de `UserSettings`
 * (docs/09 G759; el porqué, en la cabecera de `strength_settings.proto`).
 *
 * **Lo que se lee y lo que se guarda pasa por `coherent()`.** Lo que se guarda, para que esta app no escriba nunca un
 * número fuera de `StrengthLimits`; lo que se lee, porque el fichero puede no haberlo escrito esta versión —vuelve
 * de una copia del sistema, o de otra con otros límites—. Así nadie que lea tiene que acordarse de acotar, y el
 * congelado de cada sesión sale de lo mismo que enseña Ajustes. [StrengthSettingsMapper] no acota: traduce.
 *
 * **Lo que no hace**: no congela nada —la sesión guarda su `StrengthConfigSnapshot` al empezar, y cambiar un ajuste
 * no la toca— ni guarda el emparejamiento con el PC, que es de la capa B (G766).
 */
class DataStoreStrengthSettings(private val dataStore: DataStore<StrengthSettings>) : StrengthSettingsRepository {
    override val preferences: Flow<StrengthPreferences> = dataStore.data.map { stored -> coherentOf(stored) }

    /**
     * Atómico, como todo `updateData`: dos cambios a la vez no se pisan. [transform] recibe los ajustes vigentes ya
     * coherentes —lo mismo que emite [preferences]— y lo que devuelve se guarda acotado.
     */
    override suspend fun update(transform: (StrengthPreferences) -> StrengthPreferences) {
        dataStore.updateData { stored -> StrengthSettingsMapper.toProto(transform(coherentOf(stored)).coherent()) }
    }

    private fun coherentOf(stored: StrengthSettings): StrengthPreferences =
        StrengthSettingsMapper.toPreferences(stored).coherent()

    companion object {
        const val FILE_NAME = "strength_settings.pb"

        /**
         * El almacén de los ajustes de la fuerza, sobre `files/datastore/strength_settings.pb`.
         *
         * **Uno por proceso**: un DataStore es dueño de su fichero y dos instancias sobre el mismo se pisarían. Quien
         * llama lo provee con `@Singleton`.
         *
         * **Viaja en el respaldo**, como `user_settings.pb`: ni `backup_rules.xml` ni `data_extraction_rules.xml` lo
         * excluyen. Por eso puede volver truncado o escrito por otra versión del proto, y entonces no tumba la app: el
         * manejador de [CorruptionSetAside] lo aparta entero a `strength_settings.pb.corrupt`, avisa por [warn] —en
         * la app, a logcat, con el nombre del fichero y la clase del error, nunca su contenido— y se leen los valores
         * de fábrica (docs/03 §5.1). Unos ajustes de fábrica son molestos; lo medido no cambia, porque cada sesión
         * guarda su configuración congelada.
         *
         * Devuelve el puerto y no la clase ni el `DataStore`, como `DataStoreDailyExportMark.create`: así quien lo
         * provee no tiene que nombrar ningún tipo de `androidx.datastore` ni de protobuf.
         */
        fun create(
            context: Context,
            warn: (String) -> Unit,
        ): StrengthSettingsRepository = DataStoreStrengthSettings(
            dataStoreOver(file = context.dataStoreFile(FILE_NAME), warn = warn),
        )

        /**
         * Lo que monta [create], sobre un fichero cualquiera: el serializador y el manejador de fichero roto, con el
         * `defaultValue` del serializador como valores de fábrica, que es lo que pide [CorruptionSetAside.handler].
         * Está aparte para que los tests lo monten sobre un fichero temporal sin `Context`: este módulo no tiene
         * Robolectric.
         */
        internal fun dataStoreOver(
            file: File,
            warn: (String) -> Unit,
        ): DataStore<StrengthSettings> = DataStoreFactory.create(
            serializer = StrengthSettingsSerializer,
            corruptionHandler = CorruptionSetAside.handler(file, StrengthSettingsSerializer.defaultValue, warn),
            produceFile = { file },
        )
    }
}
