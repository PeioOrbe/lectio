package app.lectio.tools.corpus

import java.nio.file.Path
import java.nio.file.Paths

/** Qué se imprime. */
enum class Mode {
    /** El informe por ítem: lo que se ejecuta el 99 % de las veces. */
    VALIDATE,

    /** La hoja para responder a ciegas (filtro 1). */
    BLIND_SHEET,

    /** Cada ítem junto al tramo que cita (filtros 2 y 3). */
    EVIDENCE,
}

data class Options(
    val paths: List<Path>,
    val mode: Mode = Mode.VALIDATE,
    /** Obligatoria en la hoja de tapado: nada de aleatoriedad sin semilla (CLAUDE.md). */
    val seed: Long = 0,
    val showKeys: Boolean = false,
)

/**
 * Los argumentos. Pocos a propósito: esta herramienta no cierra ninguna puerta automática —no entra
 * en el CI— así que no necesita perfiles ni modos de severidad.
 */
object Cli {

    val USAGE = """
        uso: validateCorpus [ruta...] [--hoja-tapado --semilla N [--claves]] [--evidencia]

          ruta            un fichero .json o un directorio; por defecto, docs/corpus
          --hoja-tapado   imprime los ítems sin el texto y sin marcar la correcta (filtro 1)
          --semilla N     la semilla de la permutación; obligatoria con --hoja-tapado
          --claves        imprime después la corrección de la hoja
          --evidencia     imprime cada ítem junto al tramo del texto que cita (filtros 2 y 3)

        códigos: 0 sin errores · 1 con al menos un error · 2 argumentos mal o sin ficheros
    """.trimIndent()

    fun parse(args: Array<String>): Result<Options> = runCatching {
        val parsed = Parsed()
        var i = 0
        while (i < args.size) {
            i += parsed.accept(args, i)
        }
        require(parsed.mode != Mode.BLIND_SHEET || parsed.seed != null) {
            "la hoja de tapado necesita --semilla: sin ella no se puede corregir después"
        }
        require(!parsed.showKeys || parsed.mode == Mode.BLIND_SHEET) {
            "--claves solo tiene sentido con --hoja-tapado"
        }
        Options(
            paths = parsed.paths.ifEmpty { listOf(Paths.get(DEFAULT_ROOT)) },
            mode = parsed.mode,
            seed = parsed.seed ?: 0,
            showKeys = parsed.showKeys,
        )
    }

    /** El estado mientras se leen los argumentos. Cada `accept` devuelve cuántos consumió. */
    private class Parsed {
        val paths = mutableListOf<Path>()
        var mode = Mode.VALIDATE
        var seed: Long? = null
        var showKeys = false

        fun accept(
            args: Array<String>,
            at: Int,
        ): Int {
            when (val arg = args[at]) {
                "--hoja-tapado" -> mode = Mode.BLIND_SHEET
                "--evidencia" -> mode = Mode.EVIDENCE
                "--claves" -> showKeys = true
                "--semilla" -> {
                    val value = requireNotNull(args.getOrNull(at + 1)) { "--semilla necesita un número" }
                    seed = requireNotNull(value.toLongOrNull()) { "«$value» no es un número" }
                    return 2
                }
                else -> {
                    require(!arg.startsWith("--")) { "opción desconocida: $arg" }
                    // `paths += path` no vale: java.nio.file.Path es Iterable<Path> y `+=` se
                    // resolvería a `plus`, creando una lista nueva en vez de añadir el elemento.
                    paths.add(Paths.get(arg))
                }
            }
            return 1
        }
    }

    /** Donde vive el corpus: los borradores y los aceptados (docs/06 §2.2). */
    const val DEFAULT_ROOT = "docs/corpus"
}
