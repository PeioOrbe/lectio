package app.lectio.core.database

import androidx.room.TypeConverter
import app.lectio.core.model.QuestionType
import java.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Conversiones de Room. Los enums los guarda Room por su nombre; aquí solo lo que no sabe guardar.
 * Los mapas van como JSON (docs/10 §19c).
 */
class Converters {
    @TypeConverter
    fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    @TypeConverter
    fun weightsToJson(value: Map<QuestionType, Double>): String =
        Json.encodeToString(WEIGHTS, value.mapKeys { it.key.name })

    /** Un tipo que ya no exista se descarta: el histórico no debe impedir leer la fila. */
    @TypeConverter
    fun jsonToWeights(value: String): Map<QuestionType, Double> = Json.decodeFromString(WEIGHTS, value)
        .mapNotNull { (name, weight) -> QuestionType.entries.firstOrNull { it.name == name }?.let { it to weight } }
        .toMap()

    @TypeConverter
    fun optionsToJson(value: List<String>): String = Json.encodeToString(OPTIONS, value)

    @TypeConverter
    fun jsonToOptions(value: String): List<String> = Json.decodeFromString(OPTIONS, value)

    private companion object {
        val WEIGHTS = MapSerializer(String.serializer(), Double.serializer())
        val OPTIONS = ListSerializer(String.serializer())
    }
}
