package app.lectio.data.export

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.readInPagesBeforeAmong

/**
 * `steps.csv`: una fila por paso de sesión, desde la v7 (docs/03 §5).
 *
 * **Es la tabla que hace analizable una sesión de varios pasos**, y no un detalle de `sessions.csv`:
 * en la completa de once pasos, la sesión entera tiene un WPM medio que no describe ninguno de sus
 * bloques, porque cada paso lleva su texto, su modo y su configuración congelada. Quien quiera
 * comparar el par con y sin ORP (el experimento D) compara **pasos**, no sesiones.
 *
 * De esa configuración congelada viajan aquí las columnas `cfg_*` de [ConfigCsv] —las que deciden a
 * qué condición pertenece la fila—, y **solo esas**: el snapshot entero, con la apariencia y los
 * parámetros de la temporización natural, va en `lectio-full.json`. Antes no viajaba ninguna, y este
 * mismo párrafo lo daba por hecho.
 *
 * Dos columnas que solo se entienden juntas y que el diccionario explica:
 *
 *  - `delay_bucket` es la **etiqueta de plan** de un paso de preguntas, no un retraso medido. El
 *    retraso real sale de `answers.csv`: `answered_at` menos el `completed_at` del paso de lectura
 *    (`about_step_index`). Analizar el olvido con la etiqueta es analizar lo que se pidió, no lo que
 *    pasó (docs/06 §7).
 *  - `about_step_index` es lo que ata un paso de preguntas a la lectura por la que pregunta. Sin él,
 *    una respuesta a las 24 h no se puede atribuir a ningún texto.
 *
 * `skip_reason` viaja aunque casi siempre esté vacío: un paso saltado por falta de ítems y uno que
 * el lector saltó a mano son cosas distintas, y sin la columna los dos se leerían como «no hay dato».
 *
 * `continued_to_end` y `sitting_id` son de la v11 y van **antes del bloque `cfg_*`**, que se añadió
 * después: toda columna nueva va al final, así que un script que lee por posición no se entera de
 * ninguna de las dos tandas de añadidos. Significan lo mismo que en `sessions.csv` —la continuación
 * que terminó su trozo y la tanda de lectura de corrido—, y en el paso 0 de una sesión de un texto son
 * espejo de la sesión. Un trozo está leído si `completed` o `continued_to_end`.
 *
 * `read_in_pages_before` (v12, fase 11, G676) va, por lo mismo, detrás de `sitting_id` y delante del bloque
 * `cfg_*`: `1` si el paso es una
 * lectura medida de un trozo del que ya se habían leído palabras en páginas antes de que empezara, la sexta causa
 * de `excluded_from_analysis`. No se guarda: se deduce de los pasos y los fragmentos con `readInPagesBeforeAmong`,
 * de `:domain`, y por eso [file] pide los fragmentos. Lo mismo que en `sessions.csv`, por paso.
 */
object StepCsv {
    val HEADER = listOf(
        "session_id",
        "step_index",
        "kind",
        "mode",
        "status",
        "skip_reason",
        "planned_millis",
        "for_level",
        "role",
        "text_id",
        "segment_id",
        "text_genre",
        "text_difficulty",
        "segment_difficulty",
        "difficulty_formula_id",
        "target_wpm",
        "drill_type",
        "about_step_index",
        "delay_bucket",
        "question_count",
        "question_set_id",
        "started_at",
        "completed_at",
        "completed",
        "words_presented",
        "chars_presented",
        "syllables_presented",
        "active_millis",
        "nominal_millis",
        "nominal_wpm",
        "achieved_wpm",
        "backtrack_count",
        "timing_valid",
        "extraction_quality_low",
        "excluded_from_analysis",
        "display_refresh_hz",
        "power_save_active",
        "comprehension",
        "comprehension_corrected",
        "comprehension_measured",
        "effective_wpm",
        "score_formula_id",
        "accuracy",
        "continued_to_end",
        "sitting_id",
        "read_in_pages_before",
    ) + ConfigCsv.HEADER

    /** [readInPagesBefore] es `read_in_pages_before`, y lo calcula quien tiene los fragmentos delante: ver [file]. */
    @Suppress("LongMethod")
    fun row(
        step: SessionStepRecord,
        readInPagesBefore: Boolean,
    ): List<String> = CsvRow()
        .text(step.sessionId)
        .int(step.stepIndex)
        .text(step.kind.name)
        .text(step.mode.name)
        .text(step.status.name)
        .text(step.skipReason?.name)
        .long(step.plannedMillis)
        .flag(step.forLevel)
        .text(step.role)
        .text(step.textId)
        .text(step.segmentId)
        .text(step.textGenre?.name)
        .number(step.textDifficultyScore)
        .number(step.segmentDifficultyScore)
        .text(step.difficultyFormulaId)
        .int(step.targetWpm)
        .text(step.drillType?.name)
        .int(step.aboutStepIndex)
        .text(step.delayBucket?.name)
        .int(step.questionCount)
        .text(step.questionSetId)
        .text(step.startedAt?.toString())
        .text(step.completedAt?.toString())
        .flag(step.completed)
        .int(step.wordsPresented)
        .int(step.charsPresented)
        .int(step.syllablesPresented)
        .long(step.activeMillis)
        .long(step.nominalMillis)
        .int(step.nominalWpm)
        .number(step.achievedWpm, decimals = 1)
        .int(step.backtrackCount)
        .flag(step.timingValid)
        .flag(step.extractionQualityLow)
        .flag(step.excludedFromAnalysis)
        .number(step.displayRefreshHz?.toDouble(), decimals = 2)
        .flag(step.powerSaveActive)
        .number(step.comprehension)
        .number(step.comprehensionCorrected)
        // Igual que en sessions.csv: que un WPM no se pueda leer como validado por error (regla 2).
        .flag(step.comprehension != null)
        .number(step.effectiveWpm, decimals = 1)
        .text(step.scoreFormulaId)
        .number(step.accuracy)
        .flag(step.continuedToEnd)
        .text(step.sittingId)
        .flag(readInPagesBefore)
        .build() + ConfigCsv.cells(step.config)

    /** El fichero entero, con los fragmentos de los que sale `read_in_pages_before`. */
    fun file(
        steps: List<SessionStepRecord>,
        blocks: List<BlockRecord>,
    ): String {
        val read = readInPagesBeforeAmong(steps, blocks)
        return Csv.file(HEADER, steps.map { row(it, readInPagesBefore = (it.sessionId to it.stepIndex) in read) })
    }
}
