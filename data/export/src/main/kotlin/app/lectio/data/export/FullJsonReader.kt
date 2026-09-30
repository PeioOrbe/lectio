package app.lectio.data.export

import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FatigueReportRecord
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
    val lectioSchemaVersion: Int,
    val timingSchemaVersion: Int,
    val data: ExportData,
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
     * El fichero es de otra versión del esquema.
     *
     * **Se rechaza en vez de intentarlo**, y esa es la decisión: las columnas cambian entre
     * versiones, así que leer un volcado de la v7 con el código de la v8 dejaría campos a su valor
     * por defecto **sin avisar** —y un valor por defecto en una medida es indistinguible de una
     * medida—. Migrar un fichero de copia de seguridad es un trabajo aparte, y hasta que exista es
     * más honesto no restaurar que restaurar mal.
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
 */
object FullJsonReader {
    /**
     * **Estricto a propósito** (`ignoreUnknownKeys` por defecto, que es `false`): una clave que esta
     * versión no conoce hace fallar la lectura en vez de descartarla en silencio. Un volcado con
     * campos de más es de otra versión, y eso lo tiene que decir el fichero, no adivinarlo el lector.
     */
    private val FORMAT = Json

    /**
     * @param expectedLectioSchema la versión de `lectio.db` de esta app. Un fichero de otra versión
     *  se rechaza: ver [BackupRefusal.WrongSchema].
     */
    fun parse(
        json: String,
        expectedLectioSchema: Int,
    ): BackupParse {
        val raiz = runCatching { FORMAT.parseToJsonElement(json).jsonObject }.getOrNull()
        val tables = raiz?.get("tables") as? JsonObject
        val schema = raiz?.int("lectioSchemaVersion")
        return when {
            raiz == null || tables == null || schema == null -> BackupParse.Failed(BackupRefusal.NotABackup)
            schema != expectedLectioSchema ->
                BackupParse.Failed(BackupRefusal.WrongSchema(schema, expectedLectioSchema))
            else -> decode(raiz, tables, schema)
        }
    }

    private fun decode(
        raiz: JsonObject,
        tables: JsonObject,
        schema: Int,
    ): BackupParse = runCatching {
        BackupParse.Ok(
            ParsedBackup(
                exportedAt = raiz.text("exportedAt").orEmpty(),
                appVersionCode = raiz.int("appVersionCode") ?: 0,
                lectioSchemaVersion = schema,
                timingSchemaVersion = raiz.int("timingSchemaVersion") ?: 0,
                data = tablesOf(tables),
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
        texts = tables.rows("texts", TextRecord.serializer()),
        textSegments = tables.rows("textSegments", TextSegmentRecord.serializer()),
        adaptiveStates = tables.rows("adaptiveStates", AdaptiveStateRecord.serializer()),
        adaptiveUpdates = tables.rows("adaptiveUpdates", AdaptiveUpdateRecord.serializer()),
        levels = tables.rows("levels", LevelProgressRecord.serializer()),
        profiles = tables.rows("profiles", UserProfileRecord.serializer()),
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
}
