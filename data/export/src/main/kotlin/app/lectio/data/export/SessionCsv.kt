package app.lectio.data.export

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.readInPagesBeforeAmong

/**
 * `sessions.csv`: una fila por sesión, columnas planas (docs/03 §5).
 *
 * **Sobre la regla 2 en un fichero de datos.** La regla dice que ningún WPM de resultado se enseña
 * sin su comprensión, y un CSV de sesiones es un informe. Pero también es la materia prima de un
 * análisis, y quitar filas o columnas lo **sesgaría**: dejar fuera las sesiones sin comprensión
 * borraría justo las lecturas libres, que son la mayoría, y quien mirase las que quedan concluiría
 * otra cosa. Así que se exporta todo, y la regla se cumple por donde de verdad importa: **que un WPM
 * no se pueda leer como validado por error**.
 *
 * Tres cosas lo sostienen, y las tres están en el diccionario:
 *
 *  1. `comprehension` vacío es «no se midió», nunca `0` ([CsvRow.number]).
 *  2. `comprehension_measured` lo dice además con una columna propia, para que un filtro se escriba
 *     sin depender de cómo trate los vacíos la herramienta de turno.
 *  3. `excluded_from_analysis` y `timing_valid` viajan al lado, que es lo que decide si la fila
 *     entra en una media (docs/09 G57).
 *
 * El orden de las columnas es el de aquí y **no cambia**: un script que lee por posición se rompería
 * en silencio. Columnas nuevas, al final.
 *
 * Detrás de todo va el bloque `cfg_*` de [ConfigCsv]: las columnas de la configuración congelada que
 * deciden a qué condición pertenece la fila, y que el modo por sí solo no distingue —la lectura en dos
 * columnas se guarda con el modo de la condición de control—. El snapshot entero sigue viajando solo
 * en `lectio-full.json`.
 *
 * Las dos anteriores a ese bloque son de la v11 (fase 9, la lectura de corrido), y las dos se leen mal
 * si se leen solas:
 *
 *  - `continued_to_end` marca la **continuación** —una lectura que empezó a mitad de su trozo,
 *    siguiendo otra— que llegó al final con todo visto. Un trozo está leído si `completed` **o**
 *    `continued_to_end`; `completed` sigue diciendo solo «vio el trozo entero en esta sesión», que es lo
 *    único que puede medir comprensión. El `0` de las filas anteriores a la v11 es la regla de la v10,
 *    que no dejaba a ninguna continuación terminar su trozo, y no un valor por defecto.
 *  - `sitting_id` es la **tanda**: el mismo en cada sesión de trozo que abrió una tanda. Vacío es «no la
 *    abrió una tanda» (una sesión retomada al empezarla conserva el suyo, vacío o de otra tanda), y en
 *    las filas anteriores a la v11 también es el hecho: la v10 no leía de corrido. Contar filas de este
 *    fichero no cuenta sesiones de entrenamiento: una tanda de cuarenta trozos son cuarenta filas y **una**
 *    sesión (docs/08 §4.1).
 *
 * `read_in_pages_before` (v12, fase 11, G676) va **detrás del bloque `cfg_*`**, al final de verdad, para no
 * mover ninguna de las columnas que ya leen los scripts: `1` si alguna lectura medida de la sesión —su paso 0
 * en una de un texto, cualquiera de sus pasos en una con plan— era de un trozo del que ya se habían leído
 * palabras en páginas antes de empezarla. Es la sexta causa de `excluded_from_analysis`, que la app aplica al
 * cerrar la lectura. **No se guarda en ninguna tabla**: se deduce de los pasos y los fragmentos con
 * `readInPagesBeforeAmong`, de `:domain`, la misma regla que usa la app, y por eso [file] los pide. Dice el
 * hecho y no la causa que pesó: una fila puede llevar `1` y estar fuera además por otra.
 */
object SessionCsv {
    val HEADER = listOf(
        "session_id",
        "profile_id",
        "started_at",
        "ended_at",
        "mode",
        "plan_kind",
        "planned_by",
        "role",
        "level_id",
        "text_id",
        "segment_id",
        "text_genre",
        "text_difficulty",
        "difficulty_formula_id",
        "words_presented",
        "chars_presented",
        "syllables_presented",
        "active_millis",
        "nominal_millis",
        "nominal_wpm",
        "achieved_wpm",
        "comprehension",
        "comprehension_corrected",
        "comprehension_measured",
        "effective_wpm",
        "score_formula_id",
        "retention_immediate",
        "backtrack_count",
        "pause_count",
        "speed_adjust_count",
        "completed",
        "timing_valid",
        "extraction_quality_low",
        "power_save_active",
        "excluded_from_analysis",
        "display_refresh_hz",
        "device_model",
        "app_version_code",
        "experiment_run_id",
        "experiment_arm",
        "continued_to_end",
        "sitting_id",
    ) + ConfigCsv.HEADER + "read_in_pages_before"

    /** [readInPagesBefore] es `read_in_pages_before`, y lo calcula quien tiene los pasos delante: ver [file]. */
    fun row(
        session: SessionRecord,
        readInPagesBefore: Boolean,
    ): List<String> = CsvRow()
        .text(session.id)
        .text(session.profileId)
        .text(session.startedAt.toString())
        .text(session.endedAt?.toString())
        .text(session.mode.name)
        .text(session.planKind.name)
        .text(session.plannedBy.name)
        .text(session.role)
        .int(session.levelId)
        .text(session.textId)
        .text(session.segmentId)
        .text(session.textGenre.name)
        .number(session.textDifficultyScore)
        .text(session.difficultyFormulaId)
        .int(session.wordsPresented)
        .int(session.charsPresented)
        .int(session.syllablesPresented)
        .long(session.activeMillis)
        .long(session.nominalMillis)
        .int(session.nominalWpm)
        .number(session.achievedWpm, decimals = 1)
        .number(session.comprehension)
        .number(session.comprehensionCorrected)
        // La columna que hace que un WPM no se pueda leer como validado por error. Ver el KDoc.
        .flag(session.comprehension != null)
        .number(session.effectiveWpm, decimals = 1)
        .text(session.scoreFormulaId)
        .number(session.retentionImmediate)
        .int(session.backtrackCount)
        .int(session.pauseCount)
        .int(session.speedAdjustCount)
        .flag(session.completed)
        .flag(session.timingValid)
        .flag(session.extractionQualityLow)
        .flag(session.powerSaveActive)
        .flag(session.excludedFromAnalysis)
        .number(session.displayRefreshHz.toDouble(), decimals = 2)
        .text(session.deviceModel)
        .int(session.appVersionCode)
        .text(session.experimentRunId)
        .text(session.experimentArm)
        // Las dos de la v11, al final para no mover ninguna de las que ya leen los scripts. Ver el KDoc.
        .flag(session.continuedToEnd)
        .text(session.sittingId)
        .build() + ConfigCsv.cells(session.config) + CsvRow().flag(readInPagesBefore).build()

    /**
     * El fichero entero. Pide los pasos y los fragmentos de todas las sesiones porque `read_in_pages_before` sale
     * de ellos: qué trozo leyó cada lectura medida, cuándo empezó y qué fragmentos en páginas hubo antes.
     */
    fun file(
        sessions: List<SessionRecord>,
        steps: List<SessionStepRecord>,
        blocks: List<BlockRecord>,
    ): String {
        val read = readInPagesBeforeAmong(steps, blocks).mapTo(mutableSetOf()) { (sessionId, _) -> sessionId }
        return Csv.file(HEADER, sessions.map { row(it, readInPagesBefore = it.id in read) })
    }
}
