package app.lectio.domain

/**
 * Carga el corpus empaquetado al arrancar. Devuelve qué pasó con cada fichero, que es lo que se
 * escribe en el registro local de fallos (docs/10 §30a+b): **no se envía a ninguna parte**.
 *
 * Un fichero que no se puede leer no impide cargar los demás ni tumba la app. Es la diferencia
 * entre quedarse sin un texto del corpus y quedarse sin app, y la primera se arregla en la
 * siguiente versión.
 */
class LoadCorpus(
    private val catalog: CorpusCatalog,
    private val importer: ImportCuratedText,
) {
    suspend operator fun invoke(): List<CorpusLoad> = catalog.texts().map { corpus ->
        runCatching { importer(corpus) }
            .getOrElse { CorpusLoad.Rejected(corpus.id, it.message ?: it::class.simpleName.orEmpty()) }
    }
}

/** Un resumen de una línea para el registro. */
fun List<CorpusLoad>.summary(): String {
    val loaded = filterIsInstance<CorpusLoad.Loaded>()
    val rejected = filterIsInstance<CorpusLoad.Rejected>()
    // Fuera del `buildString`: dentro, `count {}` sería el de `CharSequence` y contaría caracteres.
    val skipped = filterIsInstance<CorpusLoad.Skipped>().size
    return buildString {
        append("corpus: ${loaded.size} cargados, $skipped ya estaban")
        append(", ${rejected.size} rechazados")
        append("; conjuntos de calidad A: ${loaded.sumOf { it.tierA }} de ${loaded.sumOf { it.sets }}")
        rejected.forEach { append("\n  rechazado ${it.id}: ${it.reason}") }
        loaded.flatMap { it.demotions }.forEach { append("\n  $it") }
    }
}
