package app.lectio.tools.simulator

import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.system.exitProcess

/**
 * El simulador del adaptativo (docs/04 §6.5).
 *
 * ```
 * ./gradlew simulate
 * ./gradlew simulate -Popts="--csv build/simulacion.csv"
 * ./gradlew simulate -Popts="--rejilla"
 * ```
 *
 * No entra en el CI: lo que bloquea es `SimulatorAcceptanceTest`, que mide los mismos criterios
 * sobre las mismas semillas. Esto imprime el informe con las cifras y, si se pide, escribe el CSV.
 */
fun main(args: Array<String>) {
    val options = Cli.parse(args).getOrElse { cause ->
        println(cause.message)
        println()
        println(Cli.USAGE)
        exitProcess(SimulationResult.BAD_USAGE)
    }
    val result = Simulate.run(options)
    println(result.output)
    val csv = options.csv
    if (csv != null && result.csv != null) {
        csv.toAbsolutePath().parent?.createDirectories()
        csv.writeText(result.csv)
        println("CSV escrito en $csv")
    }
    exitProcess(result.exitCode)
}
