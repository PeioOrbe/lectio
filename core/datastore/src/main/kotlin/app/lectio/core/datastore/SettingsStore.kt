package app.lectio.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SettingsRepository
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Serializador del Proto. Un fichero ilegible es un error explícito, no unos ajustes vacíos. */
object UserSettingsSerializer : Serializer<UserSettings> {
    override val defaultValue: UserSettings = UserSettings.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): UserSettings = try {
        UserSettings.parseFrom(input)
    } catch (e: InvalidProtocolBufferException) {
        throw CorruptionException("user_settings.pb ilegible", e)
    }

    override suspend fun writeTo(
        t: UserSettings,
        output: OutputStream,
    ) = t.writeTo(output)
}

/** [SettingsRepository] sobre DataStore. El `DataStore` lo crea la raíz de la inyección, en `:app`. */
class DataStoreSettingsRepository(private val dataStore: DataStore<UserSettings>) : SettingsRepository {
    override val preferences: Flow<UserPreferences> = dataStore.data.map(PreferencesMapper::toPreferences)

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        dataStore.updateData { current ->
            PreferencesMapper.toProto(transform(PreferencesMapper.toPreferences(current)))
        }
    }

    companion object {
        const val FILE_NAME = "user_settings.pb"
    }
}
