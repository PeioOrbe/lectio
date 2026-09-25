package app.lectio.data.sessions

import androidx.room.withTransaction
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.data.export.BackupParse
import app.lectio.data.export.BackupRefusal
import app.lectio.data.export.ExistingKeys
import app.lectio.data.export.ExportData
import app.lectio.data.export.FullJsonReader
import app.lectio.data.export.RestorePlan
import app.lectio.data.export.RestoreWarning
import app.lectio.data.library.toEntity
import app.lectio.domain.DataImporter
import app.lectio.domain.RestoreReport
import app.lectio.domain.TextBodyStore

/**
 * [DataImporter] sobre las dos bases (docs/03 §5): lee un `lectio-full.json` y escribe lo que la base
 * no tenga.
 *
 * **Todo `lectio.db` va en una transacción.** Una restauración a medias deja la base peor que antes:
 * con la mitad de las sesiones y sin sus respuestas, las medias salen mal y nadie sabría por qué. Si
 * algo falla, no se escribe nada.
 *
 * **`timing.db` no puede ir dentro**, y eso hay que decirlo: es otro fichero y Room no abarca las dos
 * en una transacción. Las muestras se escriben después, y si fallaran quedaría `lectio.db` restaurada
 * sin ellas. Es la pérdida menos grave que hay —las muestras son el volumen y no son irreemplazables,
 * porque los agregados de cada fragmento están en `lectio.db` (docs/03 §5.1)— y por eso van últimas.
 *
 * **El orden importa** y no es el de las tablas: lo fijan las claves ajenas. Primero los textos y sus
 * trozos, porque de ellos cuelgan las sesiones; luego los conjuntos de preguntas antes que sus ítems
 * y que las respuestas; y al final el estado del adaptativo, los niveles y el perfil, que no cuelgan
 * de nada.
 */
class RoomDataImporter(
    private val lectio: LectioDatabase,
    private val timingDb: TimingDatabase,
    private val bodies: TextBodyStore,
    private val currentDevice: String,
) : DataImporter {

    override suspend fun restore(json: String): RestoreReport {
        val parsed = FullJsonReader.parse(json, LectioDatabase.VERSION)
        if (parsed is BackupParse.Failed) throw BackupRefusedException(parsed.refusal)
        val backup = (parsed as BackupParse.Ok).backup.data
        val planned = RestorePlan.of(backup, existingKeys(), currentDevice)
        val written = write(planned.write)
        return RestoreReport(
            written = written.filterValues { it > 0 },
            skipped = skipped(planned.write, written).filterValues { it > 0 },
            warnings = planned.warnings.map { it.spanish() } + missingBodies(planned.write),
        )
    }

    /** Las claves que ya hay, que es contra lo que el plan detecta los conflictos. */
    private suspend fun existingKeys(): ExistingKeys {
        val texts = lectio.textDao().allForExport()
        return ExistingKeys(
            textIds = texts.map { it.id }.toSet(),
            textContentHashes = texts.map { it.contentHash }.toSet(),
            sessionIds = lectio.sessionDao().allForExport().map { it.id }.toSet(),
            blockIds = lectio.blockDao().allForExport().map { it.id }.toSet(),
            drillIds = lectio.drillDao().allForExport().map { it.id }.toSet(),
            questionSetIds = lectio.questionDao().allSetsForExport().map { it.id }.toSet(),
        )
    }

    /**
     * Escribe y cuenta. Cada inserción devuelve un `rowId` por fila y **-1 por cada una que ya
     * estaba**, así que las escritas se cuentan sin leer la tabla antes ni fiarse de nada.
     */
    @Suppress("LongMethod") // una línea por tabla, y el ORDEN entre ellas es el contrato
    private suspend fun write(data: ExportData): Map<String, Int> {
        val enBase = lectio.withTransaction {
            val texts = lectio.textDao()
            val sessions = lectio.sessionDao()
            val blocks = lectio.blockDao()
            val questions = lectio.questionDao()
            mapOf(
                "texts" to texts.restoreTexts(data.texts.map { it.toEntity() }).inserted(),
                "textSegments" to texts.restoreTextSegments(data.textSegments.map { it.toEntity() }).inserted(),
                "questionSets" to questions.restoreSets(
                    data.questions.map { it.second }.distinctBy { it.id }.map { it.toEntity() },
                ).inserted(),
                "questions" to questions.restoreQuestions(data.questions.map { it.first.toEntity() }).inserted(),
                "sessions" to sessions.restoreSessions(data.sessions.map { it.toEntity() }).inserted(),
                "steps" to sessions.restoreSteps(data.steps.map { it.toEntity() }).inserted(),
                "blocks" to blocks.restoreBlocks(data.blocks.map { it.toEntity() }).inserted(),
                "segments" to blocks.restoreBlockSegments(data.segments.map { it.toEntity() }).inserted(),
                "events" to blocks.restoreEvents(data.events.map { it.toEntity() }).inserted(),
                "answers" to lectio.answerDao().restoreAnswers(data.answers.map { it.toRestoredEntity() }).inserted(),
                "drills" to lectio.drillDao().restoreResults(data.drills.map { it.toEntity() }).inserted(),
                "drillTrials" to lectio.drillDao().restoreTrials(data.drillTrials.map { it.toEntity() }).inserted(),
                "fatigue" to lectio.fatigueDao().restoreReports(data.fatigue.map { it.toEntity() }).inserted(),
                "probes" to lectio.retentionDao().restoreProbes(data.probes.map { it.toEntity() }).inserted(),
                // Las últimas y sin padre: son el estado del lector, no cuelgan de ninguna sesión.
                "adaptiveStates" to lectio.adaptiveDao().restoreStates(data.adaptiveStates.map { it.toEntity() })
                    .inserted(),
                "adaptiveUpdates" to lectio.adaptiveDao().restoreUpdates(data.adaptiveUpdates.map { it.toEntity() })
                    .inserted(),
                "levels" to lectio.levelDao().restoreLevels(data.levels.map { it.toEntity() }).inserted(),
                "profiles" to lectio.profileDao().restoreProfiles(data.profiles.map { it.toEntity() }).inserted(),
            )
        }
        // Fuera de la transacción a la fuerza: `timing.db` es otro fichero. Ver el KDoc de la clase.
        // La fecha de poda de cada muestra es el `endedAt` de su fragmento: el volcado no la trae
        // porque no es un dato de la presentación, y así se recupera exacta en vez de inventarse.
        val finDeFragmento = data.blocks.associate { it.id to it.endedAt }
        val timing = timingDb.timingDao()
            .restoreSamples(
                data.timing.mapNotNull { muestra ->
                    finDeFragmento[muestra.blockId]?.let { muestra.toRestoredEntity(it) }
                },
            )
            .inserted()
        return enBase + ("timing" to timing)
    }

    private fun skipped(
        data: ExportData,
        written: Map<String, Int>,
    ): Map<String, Int> = mapOf(
        "texts" to data.texts.size,
        "textSegments" to data.textSegments.size,
        "questionSets" to data.questions.map { it.second }.distinctBy { it.id }.size,
        "questions" to data.questions.size,
        "sessions" to data.sessions.size,
        "steps" to data.steps.size,
        "blocks" to data.blocks.size,
        "segments" to data.segments.size,
        "events" to data.events.size,
        "answers" to data.answers.size,
        "timing" to data.timing.size,
        "drills" to data.drills.size,
        "drillTrials" to data.drillTrials.size,
        "fatigue" to data.fatigue.size,
        "probes" to data.probes.size,
        "adaptiveStates" to data.adaptiveStates.size,
        "adaptiveUpdates" to data.adaptiveUpdates.size,
        "levels" to data.levels.size,
        "profiles" to data.profiles.size,
    ).mapValues { (tabla, traidas) -> traidas - (written[tabla] ?: 0) }

    /**
     * Los textos restaurados cuyo cuerpo **no está en el disco** (docs/03 §5.1, G275). Se comprueba
     * después de escribir porque la fila sí entra: quitarla dejaría las sesiones que la leyeron
     * apuntando a nada. Lo que hace falta es **decirlo**, no esconderlo.
     */
    private suspend fun missingBodies(data: ExportData): List<String> {
        val sin = data.texts.filterNot { bodies.hasBody(it.contentPath) }
        return if (sin.isEmpty()) {
            emptyList()
        } else {
            listOf(
                "${sin.size} texto(s) restaurados sin su cuerpo en el disco: el volcado no lo lleva " +
                    "(viaja con el respaldo del sistema). La biblioteca los enseñará y no se podrán abrir.",
            )
        }
    }

    private fun List<Long>.inserted(): Int = count { it != SKIPPED_ROW }

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por cada fila que no escribió. */
        const val SKIPPED_ROW = -1L
    }
}

/** Una copia que no se pudo leer, con el motivo que dio [FullJsonReader]. */
class BackupRefusedException(val refusal: BackupRefusal) : Exception(refusal.toString())

private fun RestoreWarning.spanish(): String = when (this) {
    is RestoreWarning.DuplicateTexts ->
        "$count texto(s) no entran: ya estaban con otro identificador (mismo contenido)."
    is RestoreWarning.Orphans ->
        "No entran por faltarles aquello de lo que cuelgan: " + byTable.entries.joinToString { "${it.value} ${it.key}" }
    is RestoreWarning.DedupedByParent ->
        "Ya estaban con su sesión o su fragmento: " + byTable.entries.joinToString { "${it.value} ${it.key}" }
    is RestoreWarning.DifferentDevice ->
        "La copia viene de otro dispositivo ($inBackup, ahora $current): el timing y la pantalla no " +
            "son los mismos. Conviene volver a medir la línea base y tratar el histórico como otra serie."
}
