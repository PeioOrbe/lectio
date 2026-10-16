package app.lectio.data.export

import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserProfileRecord
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Lo que trae un `lectio-full.json` leído: sus cabeceras y sus tablas. */
data class ParsedBackup(
    val exportedAt: String,
    val appVersionCode: Int,
    /**
     * La versión de `lectio.db` **que declara el fichero**, también cuando se ha subido: un volcado de la
     * v10 dice 10 aquí aunque [data] ya venga en los registros de la v11. Es lo que el fichero es; lo que
     * se hizo con él lo dice [FullJsonReader].
     */
    val lectioSchemaVersion: Int,
    val timingSchemaVersion: Int,
    val data: ExportData,
    /**
     * La versión de `strength.db` que declara la sección de la fuerza, o **null si el volcado no la trae**: es de
     * antes de la fase 12, y entonces [ExportData.strength] va vacía porque el fichero no sabía nada de la fuerza, no
     * porque no la hubiera.
     */
    val strengthSchemaVersion: Int?,
)

/**
 * Por qué un fichero no se puede leer. Cada caso se dice distinto porque cada uno se arregla
 * distinto, y «no se pudo restaurar» a secas deja al lector sin saber si el fichero está roto, si es
 * de otra app o si es suyo pero de una versión que esta no entiende.
 */
sealed interface BackupRefusal {
    /** No es JSON, o no tiene la forma de un volcado de Lectio. */
    data object NotABackup : BackupRefusal

    /**
     * El fichero es de otra versión del esquema, y no hay una subida escrita desde ella.
     *
     * **Se rechaza en vez de intentarlo**, y esa es la decisión: las columnas cambian entre
     * versiones, así que leer un volcado de la v7 con el código de la v8 dejaría campos a su valor
     * por defecto **sin avisar** —y un valor por defecto en una medida es indistinguible de una
     * medida—. Migrar un fichero de copia de seguridad es un trabajo aparte, y hasta que exista es
     * más honesto no restaurar que restaurar mal.
     *
     * **Ese trabajo existe para una sola versión: la v10** (fase 9). Un volcado de la v10 se lee y se
     * sube a la v11 con los mismos valores que escribe la migración de la base —ver
     * [FullJsonReader]—, porque cada columna nueva de la v11 tiene un valor que **no se deduce** sino que
     * es el hecho de la v10. Cualquier otra versión sigue saliendo por aquí.
     */
    data class WrongSchema(
        val fileVersion: Int,
        val appVersion: Int,
    ) : BackupRefusal

    /** El fichero se lee, pero una de sus tablas no encaja con los registros de esta versión. */
    data class BrokenTable(
        val table: String,
        val detail: String,
    ) : BackupRefusal
}

/** El resultado de leer un fichero: o sale, o no sale **y se dice por qué**. */
sealed interface BackupParse {
    data class Ok(val backup: ParsedBackup) : BackupParse

    data class Failed(val refusal: BackupRefusal) : BackupParse
}

/**
 * Lee un `lectio-full.json` (docs/03 §5). El otro sentido de [FullJson].
 *
 * **No valida nada de lo que hay dentro**: eso es de quien restaura. Aquí solo se comprueba que el
 * fichero sea un volcado de Lectio, que su esquema sea el que esta versión entiende, y que cada
 * tabla se pueda leer con los registros actuales.
 *
 * **Un volcado de la v10 se acepta y se sube** (fase 9, H14). Sin esto, cada `lectio-full.json` escrito
 * antes de actualizar —la copia diaria incluida— habría dejado de restaurarse el día de la
 * actualización, y la única salida habría sido pedir una exportación nueva nada más instalar. La subida
 * es **explícita y es la misma que la migración de la base** (`MIGRATION_10_11`), columna a columna:
 *
 *  - `text.pageMap` pasa a `"UNKNOWN"` en los PDF —tenían páginas y el mapa no se calculó, y ya no se
 *    puede, porque el original no se guarda (docs/10 §28a)— y a nulo en todo lo demás, que no tiene
 *    páginas;
 *  - `continuedToEnd` es `false` en las sesiones y en sus pasos, que es la regla de la v10 y no un valor
 *    por defecto: ninguna continuación podía terminar su trozo;
 *  - `sittingId` es nulo, que también es el hecho: la v10 no leía de corrido;
 *  - las tres tablas nuevas (`summaries`, `bookQuizzes` y `bookQuizItems`) llegan vacías: no hubo
 *    resúmenes ni cuestionarios antes de la v11.
 *
 * Y se lee **con las reglas de la v10**, igual de estricto que las demás: un volcado que dice ser de la
 * v10 y trae una columna o una tabla que la v10 no tenía no es de la v10, y se rechaza por esa tabla
 * ([BackupRefusal.BrokenTable]) en vez de pisar lo que trae con los valores de la subida. Cualquier otra
 * versión anterior sigue saliendo por [BackupRefusal.WrongSchema].
 */
object FullJsonReader {
    /**
     * **Estricto a propósito** (`ignoreUnknownKeys` por defecto, que es `false`): una clave que esta
     * versión no conoce hace fallar la lectura en vez de descartarla en silencio. Un volcado con
     * campos de más es de otra versión, y eso lo tiene que decir el fichero, no adivinarlo el lector.
     */
    private val FORMAT = Json

    /**
     * Las subidas que hay escritas, una por salto de versión: la de la v10 a la v11 y ninguna más.
     *
     * Son **las mismas que las migraciones de la base**, y no por casualidad: un volcado de la versión N
     * es la base de la versión N en otro formato, así que lo que la migración escribe en cada fila es lo
     * que la subida tiene que escribir en cada registro. Una subida que se apartara de su migración
     * haría que la misma copia valiera distinto restaurada que migrada.
     */
    private val UPGRADES: List<SchemaUpgrade> = listOf(
        SchemaUpgrade(
            from = 10,
            newColumns = mapOf(
                "texts" to setOf("pageMap"),
                "sessions" to setOf("continuedToEnd", "sittingId"),
                "steps" to setOf("continuedToEnd", "sittingId"),
            ),
            newTables = setOf("summaries", "bookQuizzes", "bookQuizItems"),
        ) { data ->
            data.copy(
                // Lo que hace `UPDATE text SET pageMap = 'UNKNOWN' WHERE source = 'PDF'`, y nada más: un
                // texto pegado, un TXT o uno curado no tienen páginas, y marcarlos diría que las tuvieron.
                texts = data.texts.map {
                    it.copy(pageMap = if (it.source == TextSource.PDF) ImportProvenance.UNKNOWN else null)
                },
                sessions = data.sessions.map { it.copy(continuedToEnd = false, sittingId = null) },
                steps = data.steps.map { it.copy(continuedToEnd = false, sittingId = null) },
                summaries = emptyList(),
                bookQuizzes = emptyList(),
                bookQuizItems = emptyList(),
            )
        },
    )

    /**
     * @param expectedLectioSchema la versión de `lectio.db` de esta app. Un fichero de otra versión
     *  se rechaza, salvo que haya subidas escritas desde la suya hasta esta: ver
     *  [BackupRefusal.WrongSchema] y el KDoc de la clase.
     * @param expectedStrengthSchema la versión de `strength.db` de esta app (fase 12). La sección de la fuerza de
     *  otra versión se rechaza igual, con [BackupRefusal.WrongSchema]: todavía no hay ninguna subida escrita para ella.
     *  Sin valor por defecto, como la de arriba: quien restaura tiene que decir contra qué versión lee.
     */
    fun parse(
        json: String,
        expectedLectioSchema: Int,
        expectedStrengthSchema: Int,
    ): BackupParse {
        val raiz = runCatching { FORMAT.parseToJsonElement(json).jsonObject }.getOrNull()
        val tables = raiz?.get("tables") as? JsonObject
        val schema = raiz?.int("lectioSchemaVersion")
        val upgrades = schema?.let { upgradesBetween(it, expectedLectioSchema) }
        return when {
            raiz == null || tables == null || schema == null -> BackupParse.Failed(BackupRefusal.NotABackup)
            upgrades == null -> BackupParse.Failed(BackupRefusal.WrongSchema(schema, expectedLectioSchema))
            else -> when (
                val strength = StrengthJson.read(raiz, schema, upgrades.isNotEmpty(), expectedStrengthSchema)
            ) {
                is StrengthJson.Read.Refused -> BackupParse.Failed(strength.refusal)
                StrengthJson.Read.Absent -> decode(raiz, tables, schema, upgrades, strength = null)
                is StrengthJson.Read.Present -> decode(raiz, tables, schema, upgrades, strength)
            }
        }
    }

    /**
     * Las subidas que llevan un volcado de la versión [from] a la [to], en orden; vacía si ya es esa, y
     * null si falta alguna —o si el fichero es **posterior** a esta app, que no se puede bajar—.
     */
    private fun upgradesBetween(
        from: Int,
        to: Int,
    ): List<SchemaUpgrade>? {
        if (from > to) return null
        val chain = (from until to).map { version -> UPGRADES.firstOrNull { it.from == version } }
        return chain.takeIf { null !in it }?.filterNotNull()
    }

    private fun decode(
        raiz: JsonObject,
        tables: JsonObject,
        schema: Int,
        upgrades: List<SchemaUpgrade>,
        strength: StrengthJson.Read.Present?,
    ): BackupParse = runCatching {
        // Primero, que el fichero sea de verdad de su versión: lo que ella no tenía no puede venir dentro.
        upgrades.forEach { it.requireAbsentIn(tables) }
        val lectura = upgrades.fold(tablesOf(tables)) { data, upgrade -> upgrade.transform(data) }
        BackupParse.Ok(
            ParsedBackup(
                exportedAt = raiz.text("exportedAt").orEmpty(),
                appVersionCode = raiz.int("appVersionCode") ?: 0,
                lectioSchemaVersion = schema,
                timingSchemaVersion = raiz.int("timingSchemaVersion") ?: 0,
                // Sin sección, la fuerza va vacía y [ParsedBackup.strengthSchemaVersion] dice por qué: el fichero
                // es de antes de la fase 12, no un fichero sin entrenamientos.
                data = lectura.copy(strength = strength?.data ?: StrengthExport()),
                strengthSchemaVersion = strength?.schemaVersion,
            ),
        ) as BackupParse
    }.getOrElse { BackupParse.Failed(BackupRefusal.BrokenTable(it.tableName(), it.message.orEmpty())) }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.content

    @Suppress("LongMethod") // una línea por tabla: partirlo solo repartiría la misma lista en dos sitios
    private fun tablesOf(tables: JsonObject) = ExportData(
        sessions = tables.rows("sessions", SessionRecord.serializer()),
        steps = tables.rows("steps", SessionStepRecord.serializer()),
        blocks = tables.rows("blocks", BlockRecord.serializer()),
        segments = tables.rows("segments", BlockSegmentRecord.serializer()),
        events = tables.rows("events", InteractionRecord.serializer()),
        // Las preguntas vuelven emparejadas con su conjunto, como salieron. Una pregunta cuyo
        // conjunto no esté en el fichero **se deja fuera**: sin él no se sabe de qué texto es ni con
        // qué calidad, y una comprensión recalculada sobre ella no significaría nada.
        questions = pairQuestions(
            tables.rows("questions", QuestionRecord.serializer()),
            tables.rows("questionSets", QuestionSetRecord.serializer()),
        ),
        answers = tables.rows("answers", AnswerRecord.serializer()),
        timing = tables.rows("timing", PresentationSampleRecord.serializer()),
        drills = tables.rows("drills", DrillResultRecord.serializer()),
        drillTrials = tables.rows("drillTrials", DrillTrialRecord.serializer()),
        fatigue = tables.rows("fatigue", FatigueReportRecord.serializer()),
        probes = tables.rows("probes", RetentionProbeRecord.serializer()),
        // Un volcado de antes de que esta tabla viajara no la trae, y [rows] la lee como vacía: es
        // «no se registró ningún cambio de dispositivo», que es lo mismo que dice la tabla vacía en la
        // base (KDoc de `DeviceDiscontinuityEntity`) y no «no hubo ninguno».
        discontinuities = tables.rows("discontinuities", DeviceDiscontinuityRecord.serializer()),
        // Las tres de la v10. Aquí **no** se comprueba nada de lo que traen —ni que la predicción sea
        // coherente con los brazos, ni que las plazas sean las que el reparto habría dado—: esta clase
        // solo lee, y una fila incoherente tiene que poder entrar y contarse en vez de hacer estallar
        // la lectura (ver el KDoc de `PredictedOutcome.coherentWith`). Quien decide qué se escribe es
        // [RestorePlan].
        experiments = tables.rows("experiments", ExperimentRunRecord.serializer()),
        experimentSlots = tables.rows("experimentSlots", ExperimentSlotRecord.serializer()),
        transfers = tables.rows("transfers", TransferTestRecord.serializer()),
        // Las dos del cuestionario del libro (v11). Como las de la v10, aquí no se comprueba nada de lo
        // que traen —ni que la permutación de una pregunta sea una permutación—: esta clase solo lee, y
        // lo que se escribe lo decide [RestorePlan].
        bookQuizzes = tables.rows("bookQuizzes", BookQuizRecord.serializer()),
        bookQuizItems = tables.rows("bookQuizItems", BookQuizItemRecord.serializer()),
        texts = tables.rows("texts", TextRecord.serializer()),
        textSegments = tables.rows("textSegments", TextSegmentRecord.serializer()),
        adaptiveStates = tables.rows("adaptiveStates", AdaptiveStateRecord.serializer()),
        adaptiveUpdates = tables.rows("adaptiveUpdates", AdaptiveUpdateRecord.serializer()),
        levels = tables.rows("levels", LevelProgressRecord.serializer()),
        profiles = tables.rows("profiles", UserProfileRecord.serializer()),
        // La cola del modelo del PC (v11), que solo viaja en este fichero. Sin la línea el campo se
        // quedaría con su lista vacía por defecto y la restauración reenviaría al PC lo ya resumido.
        summaries = tables.rows("summaries", TextSummaryRecord.serializer()),
    )

    private fun pairQuestions(
        questions: List<QuestionRecord>,
        sets: List<QuestionSetRecord>,
    ): List<Pair<QuestionRecord, QuestionSetRecord>> {
        val porId = sets.associateBy { it.id }
        return questions.mapNotNull { question -> porId[question.questionSetId]?.let { question to it } }
    }

    /**
     * Una tabla que **no está** se lee como vacía, y una que está pero no encaja **falla**. Son cosas
     * distintas: lo primero pasa con un volcado de una versión anterior que no la tenía, y lo
     * segundo significa que el fichero está roto o no es de esta app.
     */
    private fun <T> JsonObject.rows(
        name: String,
        serializer: KSerializer<T>,
    ): List<T> {
        val array = this[name] as? JsonArray ?: return emptyList()
        return runCatching { FORMAT.decodeFromJsonElement(ListSerializer(serializer), array) }
            .getOrElse { throw TableException(name, it) }
    }

    private fun Throwable.tableName(): String = (this as? TableException)?.table ?: "?"

    private class TableException(
        val table: String,
        cause: Throwable,
    ) : Exception(cause.message, cause)

    /**
     * La subida de un volcado de la versión [from] a la siguiente.
     *
     * @param newColumns tabla → las columnas que la versión [from] **no tenía**. Un fichero de esa versión
     *  no puede traerlas, y si las trae no es de esa versión.
     * @param newTables las tablas que la versión [from] no tenía, por la misma razón.
     * @param transform lo que la migración de la base escribe en cada fila, escrito sobre los registros.
     */
    private class SchemaUpgrade(
        val from: Int,
        val newColumns: Map<String, Set<String>>,
        val newTables: Set<String>,
        val transform: (ExportData) -> ExportData,
    ) {
        /**
         * Lanza, por la tabla culpable, si el fichero trae algo que su versión no tenía. Es lo que haría
         * el lector estricto de aquella versión, que no conocía esas claves: leerlo aquí con los registros
         * de la siguiente y **pisar** lo que trae con los valores de la subida sería adivinar.
         */
        fun requireAbsentIn(tables: JsonObject) {
            newTables.firstOrNull { it in tables }?.let { table ->
                throw TableException(table, IllegalArgumentException("la tabla $table no existía en la v$from"))
            }
            newColumns.forEach { (table, columns) ->
                val rows = tables[table] as? JsonArray ?: return@forEach
                val column = rows.firstNotNullOfOrNull { row ->
                    (row as? JsonObject)?.keys?.firstOrNull { it in columns }
                }
                if (column != null) {
                    throw TableException(table, IllegalArgumentException("la columna $column no existía en la v$from"))
                }
            }
        }
    }
}
