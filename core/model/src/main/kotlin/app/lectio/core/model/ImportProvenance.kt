package app.lectio.core.model

/**
 * Con qué se produjo un texto importado (docs/03 §2.1). Sigue el patrón de [TextRecord.lexiconId]:
 * junto a cada número se guarda **con qué** salió, porque el fichero original no se copia (docs/10
 * §28a) y nada de esto se puede recuperar después.
 *
 * Las dos fórmulas de la ingesta son conjeturas de la app (docs/01 🟦) y van a recalibrarse: el KDoc
 * de `ExtractionQuality` (`:engine:ingest`) dice que su fórmula y sus umbrales están calibrados sobre
 * prosa generada y tienen que revisarse con los PDF del usuario, y la dificultad compuesta de docs/04
 * §5.3 es igual. Sin identificador, el histórico mezclaría en una misma columna números de fórmulas
 * distintas y no habría manera de separarlos.
 *
 * Cada identificador se sube cuando el código al que nombra cambia lo que produce:
 *
 * - [PIPELINE_VERSION]: la cadena de limpiadores, `CleanerIds.ORDER` y los limpiadores de
 *   `:engine:ingest`, tal como los monta `StandardCleaning`.
 * - [PASTED_PIPELINE_VERSION]: el texto pegado, que no pasa por la cadena sino solo por
 *   `PastedTextNormalizer` (docs/05 §3.1).
 * - [CURATED_PIPELINE_VERSION]: el texto del corpus curado, que no pasa por nada.
 * - [QUALITY_FORMULA]: `ExtractionQuality` y los umbrales de `QualityConfig` (docs/05 §7).
 * - [DIFFICULTY_FORMULA]: `difficultyScore` de `:engine:difficulty` (docs/04 §5.3).
 */
object ImportProvenance {
    /**
     * Centinela de las filas anteriores a la versión 3 de la base (docs/03 §4): se importaron sin
     * registrar nada de esto. No es lo mismo que [NONE], que dice que no se aplicó nada.
     */
    const val UNKNOWN = "UNKNOWN"

    /** Un texto con el que sí se puede entrenar: `TextRecord.reservedFor` sin reserva. */
    const val NO_RESERVATION = "NONE"

    /** No se aplicó ninguna fórmula, como en `lexiconId` sin lista de frecuencias. */
    const val NONE = "NONE"

    /** Centinela de los recuentos de las filas anteriores a la versión 3: no se contaron. */
    const val UNKNOWN_COUNT = -1

    /** La cadena de limpiadores de docs/05 §3, en el orden de `CleanerIds.ORDER`. */
    const val PIPELINE_VERSION = "INGEST_1"

    /** Solo la normalización de caracteres de docs/05 §3.1, que es lo que ve un texto pegado. */
    const val PASTED_PIPELINE_VERSION = "PASTED_1"

    /**
     * El cuerpo de un texto curado se escribe **verbatim** desde su fichero JSON y no pasa por
     * ningún limpiador ni por ninguna normalización: es justo lo que mantiene válidos los
     * `sourceChar` de sus preguntas (docs/06 §2.2). Por eso no puede compartir [PIPELINE_VERSION]
     * ni [PASTED_PIPELINE_VERSION], que sí cambian el texto.
     */
    const val CURATED_PIPELINE_VERSION = "CURATED_1"

    /** La fórmula de calidad de la extracción (docs/05 §7) con sus umbrales. */
    const val QUALITY_FORMULA = "QUALITY_1"

    /**
     * La dificultad compuesta (docs/04 §5.3).
     *
     * Nombra la fórmula con la que se midió la fila de `text`, no la copia que cada sesión congela en
     * `session.textDifficultyScore`, que no lleva identificador. Para analizar sesiones mandan los
     * valores congelados (docs/03 §6), así que en cuanto exista `DIFFICULTY_2` el histórico de
     * sesiones mezclará dos fórmulas; congelarlo o deducirlo de la fecha de la sesión está sin
     * decidir (auditoría del modelo de datos, 20-09-2026; el KDoc de `SessionEntity` lo cuenta).
     */
    const val DIFFICULTY_FORMULA = "DIFFICULTY_1"
}
