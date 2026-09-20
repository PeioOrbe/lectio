package app.lectio.engine.ingest

/**
 * La cadena de limpiadores (docs/05 §1): inspeccionable y reversible. Cada ejecución parte del
 * documento tal como salió del extractor, así que apagar un limpiador en la revisión y volver a
 * ejecutar recompone el texto sin él, sin que quede nada de la vez anterior.
 */
class CleaningPipeline(private val cleaners: List<TextCleaner>) {
    init {
        val ids = cleaners.map { it.id }
        require(ids.toSet().size == ids.size) { "limpiadores repetidos: $ids" }
    }

    val ids: List<String> get() = cleaners.map { it.id }

    /** Ejecuta la cadena sobre [extracted] saltándose los limpiadores de [disabled]. */
    fun run(
        extracted: DocumentModel,
        disabled: Set<String> = emptySet(),
    ): PipelineResult {
        var doc = extracted
        val steps = cleaners.map { cleaner ->
            if (cleaner.id in disabled) {
                CleanStep(cleaner.id, enabled = false, result = null)
            } else {
                val result = cleaner.clean(doc)
                doc = result.doc
                CleanStep(cleaner.id, enabled = true, result = result)
            }
        }
        return PipelineResult(doc, steps)
    }
}

data class PipelineResult(
    val cleaned: DocumentModel,
    /** Uno por limpiador de la cadena, en su orden, también los apagados. */
    val steps: List<CleanStep>,
) {
    fun step(id: String): CleanStep? = steps.firstOrNull { it.cleanerId == id }

    /** Los cambios que esperan la confirmación del usuario, de todos los limpiadores. */
    val pendingChanges: List<ChangedSpan> get() = steps.flatMap {
        it.result?.changed.orEmpty()
    }.filterNot { it.applied }
}

data class CleanStep(
    val cleanerId: String,
    val enabled: Boolean,
    /** null si el limpiador estaba apagado. */
    val result: CleanResult?,
)
