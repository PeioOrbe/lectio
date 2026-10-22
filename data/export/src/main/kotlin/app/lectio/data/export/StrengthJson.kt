package app.lectio.data.export

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * La sección de la fuerza en `lectio-full.json` (docs/09 G767):
 *
 * ```
 * "strength": {"schemaVersion": 1, "tables": {"strengthSessions": […], "strengthSets": […], "strengthReps": […],
 *              "strengthDoubts": […], "bodyWeights": […]}}
 * ```
 *
 * **Es una sección propia, con su versión, y no cinco tablas más dentro de `tables`**, por dos motivos. Su versión es
 * la de otra base, `strength.db`, que migra por su cuenta y no a la vez que `lectio.db`. Y así un volcado de antes de
 * la fase —que no la trae— se distingue de uno sin entrenamientos de fuerza —que la trae vacía—: lo primero es «este
 * fichero no sabía nada de la fuerza» y lo segundo «no hubo ninguno», que son afirmaciones distintas (docs/00 P1).
 *
 * Al escribir va **siempre**. Al leer se es igual de estricto que con el resto del fichero: una versión que no es la
 * de la app no se intenta, una tabla que falta no se da por vacía —dentro de la sección, faltar es estar roto, porque
 * ninguna versión la escribió sin ella— y una clave que la sección no conoce es de otra versión.
 */
internal object StrengthJson {
    const val KEY = "strength"
    private const val SCHEMA_VERSION = "schemaVersion"
    private const val TABLES = "tables"

    /**
     * La primera versión de `lectio.db` con la que una app pudo escribir la sección: la fuerza llegó con la v11 todavía
     * en la base de la lectura. Un volcado **que hay que subir** desde una versión anterior y la trae no es de esa
     * versión, como no lo es uno de la v10 con una tabla de la v11 (`FullJsonReader`).
     */
    const val FIRST_LECTIO_SCHEMA_WITH_STRENGTH = 11

    /** `encodeDefaults` por lo mismo que [FullJson]: sin él, un valor por defecto que cambie cambiaría la copia. */
    private val WRITE = Json { encodeDefaults = true }

    /** Estricto, como [FullJsonReader]: una clave que no se conoce hace fallar la lectura. */
    private val READ = Json

    fun section(
        data: StrengthExport,
        schemaVersion: Int,
    ): JsonObject = JsonObject(
        mapOf(
            SCHEMA_VERSION to JsonPrimitive(schemaVersion),
            TABLES to JsonObject(
                mapOf(
                    StrengthTables.SESSIONS to array(data.sessions, StrengthSessionRecord.serializer()),
                    StrengthTables.SETS to array(data.sets, StrengthSetRecord.serializer()),
                    StrengthTables.REPS to array(data.reps, StrengthRepRecord.serializer()),
                    StrengthTables.DOUBTS to array(data.doubts, StrengthDoubtRecord.serializer()),
                    StrengthTables.BODY_WEIGHTS to array(data.bodyWeights, BodyWeightRecord.serializer()),
                ),
            ),
        ),
    )

    /** Lo que trae la raíz del volcado sobre la fuerza. */
    sealed interface Read {
        /** El volcado no trae la sección: es de antes de la fase 12. */
        data object Absent : Read

        data class Present(
            val schemaVersion: Int,
            val data: StrengthExport,
        ) : Read

        data class Refused(val refusal: BackupRefusal) : Read
    }

    /**
     * Lee la sección de [root], si está. [lectioSchema] es la versión de `lectio.db` que declara el fichero, y
     * [upgraded] dice si hay que subirlo hasta la de la app: un fichero que se sube desde una versión anterior a
     * [FIRST_LECTIO_SCHEMA_WITH_STRENGTH] no puede traer la sección. Uno de la versión de la app no se comprueba así:
     * la versión de la app ya tiene la fuerza.
     */
    fun read(
        root: JsonObject,
        lectioSchema: Int,
        upgraded: Boolean,
        expectedSchema: Int,
    ): Read {
        val element = root[KEY] ?: return Read.Absent
        val section = element as? JsonObject
        val version = (section?.get(SCHEMA_VERSION) as? JsonPrimitive)?.content?.toIntOrNull()
        val tables = section?.get(TABLES) as? JsonObject
        return when {
            upgraded && lectioSchema < FIRST_LECTIO_SCHEMA_WITH_STRENGTH ->
                broken(KEY, "la sección de la fuerza no existía con lectio.db v$lectioSchema")
            section == null || version == null || tables == null ->
                broken(KEY, "la sección de la fuerza no tiene versión o tablas")
            version != expectedSchema -> Read.Refused(BackupRefusal.WrongSchema(version, expectedSchema))
            else -> decode(version, tables)
        }
    }

    private fun decode(
        version: Int,
        tables: JsonObject,
    ): Read {
        val unknown = tables.keys - StrengthTables.ALL.toSet()
        if (unknown.isNotEmpty()) return broken(KEY, "tablas que esta versión no conoce: ${unknown.sorted()}")
        return try {
            Read.Present(
                schemaVersion = version,
                data = StrengthExport(
                    sessions = rows(tables, StrengthTables.SESSIONS, StrengthSessionRecord.serializer()),
                    sets = rows(tables, StrengthTables.SETS, StrengthSetRecord.serializer()),
                    reps = rows(tables, StrengthTables.REPS, StrengthRepRecord.serializer()),
                    doubts = rows(tables, StrengthTables.DOUBTS, StrengthDoubtRecord.serializer()),
                    bodyWeights = rows(tables, StrengthTables.BODY_WEIGHTS, BodyWeightRecord.serializer()),
                ),
            )
        } catch (e: TableBroken) {
            broken(e.table, e.detail)
        }
    }

    /** Una tabla que **falta** también está rota aquí: dentro de la sección, ninguna versión la escribió sin ella. */
    private fun <T> rows(
        tables: JsonObject,
        name: String,
        serializer: KSerializer<T>,
    ): List<T> {
        val array = tables[name] as? JsonArray ?: throw TableBroken(name, "falta la tabla en la sección de la fuerza")
        return runCatching { READ.decodeFromJsonElement(ListSerializer(serializer), array) }
            .getOrElse { throw TableBroken(name, it.message.orEmpty()) }
    }

    private fun <T> array(
        rows: List<T>,
        serializer: KSerializer<T>,
    ): JsonArray = JsonArray(rows.map { WRITE.encodeToJsonElement(serializer, it) as JsonElement })

    private fun broken(
        table: String,
        detail: String,
    ): Read = Read.Refused(BackupRefusal.BrokenTable(table, detail))

    private class TableBroken(
        val table: String,
        val detail: String,
    ) : Exception(detail)
}
