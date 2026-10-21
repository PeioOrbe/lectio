package app.lectio.data.export

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * La sección de la fuerza en `lectio-full.json` (fase 12, docs/09 G767): que vuelve entera, que un volcado de antes
 * de la fase se distingue de uno sin entrenamientos, y que lo que no es de esta versión se rechaza diciendo por qué.
 */
class StrengthJsonTest : StringSpec({

    val context = ExportContext(
        exportedAt = "2026-10-16T20:00:00Z",
        exportedAtMillis = 1_792_180_000_000L,
        lectioSchemaVersion = 11,
        timingSchemaVersion = 1,
        appVersionCode = 3,
        strengthSchemaVersion = 1,
    )

    fun parse(json: String): BackupParse =
        FullJsonReader.parse(json, expectedLectioSchema = 11, expectedStrengthSchema = 1)

    /** El volcado de [data], con la sección de la fuerza cambiada por [edit] (null la quita). */
    fun withSection(
        data: ExportData,
        edit: (JsonObject) -> JsonObject?,
    ): String {
        val raiz = Json.parseToJsonElement(FullJson.dump(data, context)).jsonObject
        val seccion = edit(raiz.getValue(StrengthJson.KEY).jsonObject)
        val nueva = if (seccion == null) raiz - StrengthJson.KEY else raiz + (StrengthJson.KEY to seccion)
        return Json.encodeToString(JsonObject.serializer(), JsonObject(nueva))
    }

    /** La sección con sus tablas cambiadas por [edit]. */
    fun JsonObject.withTables(edit: (JsonObject) -> Map<String, JsonElement>): JsonObject =
        JsonObject(this + ("tables" to JsonObject(edit(getValue("tables").jsonObject))))

    "la fuerza va y vuelve entera, con su versión" {
        val datos = ExportData(strength = FullExport.strength())

        val leido = parse(FullJson.dump(datos, context))

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.strength shouldBe datos.strength
        leido.backup.strengthSchemaVersion shouldBe 1
    }

    "sin sección, el volcado es de antes de la fase: la fuerza vacía y la versión nula, no «ninguna sesión»" {
        val sinFuerza = withSection(ExportData(strength = FullExport.strength())) { null }

        val leido = parse(sinFuerza)

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.strength shouldBe StrengthExport()
        leido.backup.strengthSchemaVersion.shouldBeNull()
        withClue("y una sección vacía sí dice «no hubo ninguna»: lleva su versión") {
            val vacia = parse(FullJson.dump(ExportData(), context))
            vacia.shouldBeInstanceOf<BackupParse.Ok>()
            vacia.backup.strengthSchemaVersion shouldBe 1
            vacia.backup.data.strength shouldBe StrengthExport()
        }
    }

    "una sección de otra versión no se intenta: WrongSchema con las dos versiones" {
        val otra = withSection(ExportData()) { JsonObject(it + ("schemaVersion" to JsonPrimitive(2))) }

        val leido = parse(otra)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal shouldBe BackupRefusal.WrongSchema(fileVersion = 2, appVersion = 1)
    }

    "dentro de la sección, una tabla que falta está rota y se dice cuál" {
        StrengthTables.ALL.forEach { tabla ->
            val sinTabla = withSection(ExportData(strength = FullExport.strength())) { seccion ->
                seccion.withTables { it - tabla }
            }

            val leido = parse(sinTabla)

            withClue(tabla) {
                leido.shouldBeInstanceOf<BackupParse.Failed>()
                leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
                leido.refusal.table shouldBe tabla
            }
        }
    }

    "una tabla que la sección no conoce es de otra versión: se rechaza por la sección" {
        val conDeMas = withSection(ExportData()) { seccion ->
            seccion.withTables { it + ("strengthPlans" to JsonArray(emptyList())) }
        }

        val leido = parse(conDeMas)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe StrengthJson.KEY
    }

    "una fila que no encaja rompe su tabla, con su nombre" {
        val rota = withSection(ExportData(strength = FullExport.strength())) { seccion ->
            seccion.withTables { tablas ->
                val serie = (tablas.getValue(StrengthTables.SETS) as JsonArray).first().jsonObject
                tablas + (StrengthTables.SETS to JsonArray(listOf(JsonObject(serie - "repCountOrigin"))))
            }
        }

        val leido = parse(rota)

        leido.shouldBeInstanceOf<BackupParse.Failed>()
        leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
        leido.refusal.table shouldBe StrengthTables.SETS
    }

    "una sección sin versión o sin tablas no es una sección" {
        listOf("schemaVersion", "tables").forEach { clave ->
            val leido = parse(withSection(ExportData()) { JsonObject(it - clave) })

            withClue(clave) {
                leido.shouldBeInstanceOf<BackupParse.Failed>()
                leido.refusal.shouldBeInstanceOf<BackupRefusal.BrokenTable>()
                leido.refusal.table shouldBe StrengthJson.KEY
            }
        }
    }
})
