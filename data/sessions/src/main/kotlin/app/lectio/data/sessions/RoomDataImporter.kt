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
            written = written.counts.filterValues { it > 0 },
            skipped = skipped(planned.write, written.counts).filterValues { it > 0 },
            warnings = planned.warnings.map { it.spanish() } +
                missingBodies(planned.write) +
                profileNotOverwritten(written.profileKept),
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
            // Las tres tablas de clave autogenerada, comparadas contra lo que hay de verdad. La de
            // timing se lee de `timing.db`, que es otro fichero y otra política de respaldo: por eso
            // no vale mirar si el fragmento existe en `lectio.db`.
            answerKeys = lectio.answerDao().answerKeys().toSet(),
            blockIdsWithEvents = lectio.blockDao().blockIdsWithEvents().toSet(),
            blockIdsWithSamples = timingDb.timingDao().blockIdsWithSamples().toSet(),
        )
    }

    /**
     * Escribe y cuenta. Cada inserción devuelve un `rowId` por fila y **-1 por cada una que ya
     * estaba**, así que las escritas se cuentan sin leer la tabla antes ni fiarse de nada.
     */
    @Suppress("LongMethod") // una línea por tabla, y el ORDEN entre ellas es el contrato
    private suspend fun write(data: ExportData): Written {
        var estado = StateWrite(emptyMap(), skippedBecauseInUse = false)
        val enBase = lectio.withTransaction {
            estado = stateRows(data)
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
            ) + estado.counts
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
        return Written(enBase + ("timing" to timing), estado.skippedBecauseInUse)
    }

    /** Lo escrito por tabla, y si el estado del lector se quedó fuera por haber progreso aquí. */
    private data class Written(
        val counts: Map<String, Int>,
        val profileKept: Boolean,
    )

    /** Lo que [stateRows] escribió, y si no escribió por haber progreso propio en este móvil. */
    private data class StateWrite(
        val counts: Map<String, Int>,
        val skippedBecauseInUse: Boolean,
    )

    /**
     * El perfil y los niveles, que **no se pueden restaurar con `IGNORE`**: `LectioDatabase.seed` los
     * escribe al crear la base, así que sus claves existen siempre y un `IGNORE` descartaría las de
     * la copia en toda restauración —perdiendo la línea base, el nivel, los totales y la racha—.
     *
     * Se pisan **solo si lo que hay es lo recién sembrado**: perfil sin línea base y sin sesiones. Si
     * este móvil ya tiene progreso propio no se toca nada y se dice, porque elegir entre dos
     * historiales no es cosa de una restauración (regla 3).
     */
    private suspend fun stateRows(data: ExportData): StateWrite {
        val actual = lectio.profileDao().allForExport().singleOrNull { it.id == LOCAL_PROFILE }
        val recienSembrado = actual == null || (actual.totalSessions == 0 && actual.baselineWpm == null)
        if (!recienSembrado) {
            return StateWrite(mapOf("levels" to 0, "profiles" to 0), skippedBecauseInUse = true)
        }
        lectio.levelDao().replaceLevels(data.levels.map { it.toEntity() })
        lectio.profileDao().replaceProfiles(data.profiles.map { it.toEntity() })
        return StateWrite(
            mapOf("levels" to data.levels.size, "profiles" to data.profiles.size),
            skippedBecauseInUse = false,
        )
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
     *
     * **El aviso no dice que el cuerpo viaje en el respaldo del sistema, porque no viaja.** Decía eso, y
     * era falso: `app/src/main/res/xml/backup_rules.xml` lleva `<exclude domain="file" path="texts/" />`
     * —hasta Android 11 eso vale para la nube y para la transferencia entre dispositivos, porque en ese
     * formato no hay `requireFlags`— y `data_extraction_rules.xml` repite la exclusión en
     * `<cloud-backup>`. Está excluido a propósito y por tamaño: un libro de 300 páginas son ~700 KB y
     * Auto Backup, pasados los 25 MB, no respalda **nada**, ni el histórico (docs/03 §5.1). Así que quien
     * restaura de la nube y luego importa su volcado se queda sin los cuerpos, y contarle que están a
     * salvo en un sitio donde no están es exactamente lo que prohíbe P1 (docs/00).
     *
     * Lo que el aviso sí dice es **qué puede hacer**: volver a importar el documento original. El
     * `contentHash` coincide, así que no se duplica nada y `TextRepository.restoreContent` repone el
     * cuerpo sin tocar la fila ni los trozos, cuyos offsets siguen valiendo porque el contenido es el
     * mismo (`docs/05`). Lo que este código **no** hace: no reimporta nada por su cuenta, no sabe de qué
     * fichero salió cada texto —del original no hay copia (docs/10 §28a)— y no distingue por qué falta el
     * cuerpo; solo mira si el fichero está. En `<device-transfer>` de Android 12+ los textos no están
     * excluidos, así que por esa vía sí pasan: por eso el aviso habla de la nube y no dice «nunca».
     */
    private suspend fun missingBodies(data: ExportData): List<String> {
        val sin = data.texts.filterNot { bodies.hasBody(it.contentPath) }
        return if (sin.isEmpty()) {
            emptyList()
        } else {
            listOf(
                "${sin.size} texto(s) restaurados sin su cuerpo en el disco: no lo lleva el volcado, y el " +
                    "respaldo en la nube tampoco, que deja fuera los textos importados. La biblioteca los " +
                    "enseñará y no se podrán abrir hasta que vuelvas a importar el documento original: es " +
                    "el mismo contenido, así que no se duplica nada y se repone el cuerpo sin tocar la " +
                    "fila ni sus trozos.",
            )
        }
    }

    /**
     * Lo dice cuando el perfil y los niveles de la copia **no** se han escrito porque este móvil ya
     * tenía progreso propio. Callarlo dejaría a quien restaura creyendo que recuperó su línea base.
     */
    private fun profileNotOverwritten(kept: Boolean): List<String> = if (kept) {
        listOf(
            "El perfil y los niveles de la copia NO se han restaurado: este móvil ya tiene progreso " +
                "propio y no se pisa. La línea base, el nivel y los totales siguen siendo los de aquí.",
        )
    } else {
        emptyList()
    }

    private fun List<Long>.inserted(): Int = count { it != SKIPPED_ROW }

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por cada fila que no escribió. */
        const val SKIPPED_ROW = -1L

        /** El único perfil que existe hasta la fase 5 (hueco G7). */
        const val LOCAL_PROFILE = "local"
    }
}

/** Una copia que no se pudo leer, con el motivo que dio [FullJsonReader]. */
class BackupRefusedException(val refusal: BackupRefusal) : Exception(refusal.toString())

private fun RestoreWarning.spanish(): String = when (this) {
    is RestoreWarning.DuplicateTexts ->
        "$count texto(s) no entran: ya estaban con otro identificador (mismo contenido)."
    is RestoreWarning.Orphans ->
        "No entran por faltarles aquello de lo que cuelgan: " + byTable.entries.joinToString { "${it.value} ${it.key}" }
    is RestoreWarning.AlreadyPresent ->
        "Ya estaban en la base: " + byTable.entries.joinToString { "${it.value} ${it.key}" }
    is RestoreWarning.DifferentDevice ->
        "La copia viene de otro dispositivo ($inBackup, ahora $current): el timing y la pantalla no " +
            "son los mismos. Conviene volver a medir la línea base y tratar el histórico como otra serie."
}
