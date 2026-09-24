package app.lectio.qgen.api

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType

/**
 * Un ítem recién salido de un generador, todavía sin fila en la base.
 *
 * Es deliberadamente casi igual que `QuestionEntity` (docs/03 §2.5) menos lo que solo sabe la
 * persistencia: el identificador del conjunto, el orden y la discriminación histórica. Son dos
 * tipos y no uno porque `:qgen:api` es Kotlin puro y no puede ver Room, que es justo lo que hace
 * que un generador se pueda probar en la JVM en milisegundos.
 */
data class GeneratedQuestion(
    val type: QuestionType,
    val stem: String,
    val options: List<String>,
    val correctIndex: Int,
    /**
     * Dónde está la respuesta, en `[sourceCharStart, sourceCharEnd)`. null en `MAIN_IDEA` y en la
     * trampa (docs/06 §2.2).
     *
     * **La unidad es el cuerpo del trozo**, no el documento: índices de `String` sobre
     * `texto.substring(segment.charStart, segment.charEnd)`, **sin `trim`**, que es exactamente lo
     * que cada generador recibe como `source`. La convención es una sola y la cumplen los dos
     * orígenes: el generador local tokeniza ese recorte (`LocalHeuristicGenerator.prepare`), y un
     * texto del corpus curado es **un solo trozo que empieza en 0** (`ImportCuratedText`), así que
     * sus offsets al cuerpo del fichero son ya offsets al cuerpo del trozo.
     *
     * Quien enseñe el tramo tiene que recortarlo sobre **ese** cuerpo. Recortarlo sobre el texto
     * entero acierta solo en el primer trozo —donde los dos offsets coinciden— y en cualquier otro
     * cita un pasaje que no tiene nada que ver.
     */
    val sourceCharStart: Int? = null,
    val sourceCharEnd: Int? = null,
    /**
     * La trampa de docs/06 §3.1 punto 6. Fuera del porcentaje, ni en el numerador ni en el
     * denominador: no mide comprensión, mide si el lector está adivinando.
     */
    val isTrap: Boolean = false,
) {
    init {
        require(options.size >= 2) { "un ítem con menos de dos opciones no se puede responder" }
        require(correctIndex in options.indices) {
            "la respuesta correcta apunta fuera de las opciones: $correctIndex de ${options.size}"
        }
    }

    val correct: String get() = options[correctIndex]
}

/**
 * Lo que devuelve un generador (docs/06 §1).
 *
 * [missingTypes] es lo que docs/06 §3.2 manda **declarar**: cuando el generador local no puede
 * cubrir la distribución pedida, rellena con los tipos que domina y lo dice, y el resumen lo
 * enseña («sin preguntas de inferencia: generación local»). Callarlo sería enseñar un porcentaje
 * que no mide lo que el usuario cree.
 */
data class GeneratedQuestionSet(
    val segmentHash: String,
    val generatorId: String,
    val generatorVersion: String,
    val qualityTier: QualityTier,
    val language: String,
    val questions: List<GeneratedQuestion>,
    /** `"A"`, `"B"` o `"C"` en el corpus curado; null en lo generado. */
    val variant: String? = null,
    val missingTypes: Map<QuestionType, Int> = emptyMap(),
) {
    init {
        require(questions.isNotEmpty()) { "un conjunto vacío no es un conjunto: usa null" }
        // Dos trampas medirían lo mismo dos veces y darían dos avisos por un solo indicio.
        require(questions.count { it.isTrap } <= 1) { "dos trampas en el mismo conjunto" }
    }

    /** Los que puntúan: la trampa no está entre ellos. */
    val scoring: List<GeneratedQuestion> get() = questions.filterNot { it.isTrap }

    val trap: GeneratedQuestion? get() = questions.firstOrNull { it.isTrap }
}
