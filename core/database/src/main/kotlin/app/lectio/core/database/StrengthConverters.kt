package app.lectio.core.database

import androidx.room.TypeConverter
import app.lectio.core.model.DiscSpec
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Lo que Room no sabe guardar de `strength.db` (fase 12, docs/03 §7): el inventario de discos del congelado,
 * que va en una sola columna, `cfg_discs`, como la lista en JSON. Los enums los guarda Room por su nombre y los
 * instantes de pared los convierte [Converters], como en las otras dos bases.
 *
 * Va en una clase propia y no en [Converters] porque solo la registra [StrengthDatabase]: así ningún fichero de
 * `lectio.db` cambia por la fuerza (docs/09 G706).
 *
 * **Estricto, a propósito** (docs/00 P1): una clave que no conoce, un campo que falta, un nulo donde no cabe o un
 * valor de otro tipo hacen fallar la lectura con una `SerializationException`, en vez de dar un disco con un
 * valor puesto por nadie. Un diámetro inventado daría una escala inventada, y con ella velocidades en cm/s que no
 * lo son (docs/04 §9). Lo que este conversor **no** puede impedir: que `DiscSpec` gane un campo con valor por
 * defecto, porque entonces una fila escrita antes se leería con el valor de hoy. Eso es un cambio de esquema, y
 * lleva su migración (CLAUDE.md, regla 3).
 */
class StrengthConverters {
    /** Con los nulos escritos: `"colorArgb":null` dice «sin fotografiar», y leerlo no adivina nada. */
    @TypeConverter
    fun discsToJson(value: List<DiscSpec>): String = STRICT.encodeToString(DISCS, value)

    @TypeConverter
    fun jsonToDiscs(value: String): List<DiscSpec> = STRICT.decodeFromString(DISCS, value)

    private companion object {
        val DISCS = ListSerializer(DiscSpec.serializer())

        /**
         * Los valores de fábrica de `Json` ya son estos; se escriben para que nadie lo afloje sin verlo. Con
         * `explicitNulls`, un nulo se escribe y, al leer, un campo que falta es un error y no un nulo.
         */
        val STRICT = Json {
            ignoreUnknownKeys = false
            coerceInputValues = false
            isLenient = false
            explicitNulls = true
        }
    }
}
