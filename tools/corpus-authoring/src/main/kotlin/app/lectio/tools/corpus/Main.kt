package app.lectio.tools.corpus

import kotlin.system.exitProcess

/**
 * El validador del corpus curado (docs/06 §2.3).
 *
 * ```
 * ./gradlew validateCorpus
 * ./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-001.json
 * ```
 *
 * No entra en el CI y no cierra ninguna puerta automática: mientras se escribe el corpus, los
 * borradores fallan a propósito. Lo que sí corre en el CI son sus tests, que fijan **qué tiene que
 * encontrar** sobre el piloto de dos textos.
 */
fun main(args: Array<String>) {
    val options = Cli.parse(args).getOrElse { cause ->
        println(cause.message)
        println()
        println(Cli.USAGE)
        exitProcess(CheckResult.BAD_USAGE)
    }
    val result = CorpusCheck().run(options)
    println(result.output)
    exitProcess(result.exitCode)
}
