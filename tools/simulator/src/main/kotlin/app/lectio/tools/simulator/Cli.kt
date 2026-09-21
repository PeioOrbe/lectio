package app.lectio.tools.simulator

import java.nio.file.Path
import java.nio.file.Paths

/** Qué vida media pide la línea de órdenes: la de la configuración, ninguna, o una concreta. */
sealed interface HalfLifeOption {
    data object Default : HalfLifeOption

    data object Equal : HalfLifeOption

    data class Of(val sessions: Int) : HalfLifeOption
}

data class Options(
    /** Dónde escribir el CSV por sesión; `null`, no se escribe. */
    val csv: Path? = null,
    /** Recorrer la rejilla ventana × vida media en vez de evaluar la configuración por defecto. */
    val grid: Boolean = false,
    val seeds: Int = SimulationConfig.DEFAULT_SEEDS.count(),
    val sessions: Int = Scenarios.SESSIONS,
    val window: Int? = null,
    val halfLife: HalfLifeOption = HalfLifeOption.Default,
    /** El peso del prior del ajuste, en vez del de AdaptiveConfig: la otra palanca que mueve el sesgo del cruce. */
    val priorWeight: Double? = null,
    /** La escala del prior de `s`, en vez de la de AdaptiveConfig. */
    val priorSlopeScale: Double? = null,
    /** Solo estos lectores; vacío, los tres. */
    val profiles: List<ReaderProfile> = ReaderProfiles.STANDARD,
)

/**
 * Los argumentos. Pocos a propósito: lo que bloquea es `SimulatorAcceptanceTest` con las semillas
 * fijas, y esta herramienta sirve para mirar el informe, escribir el CSV y repetir la rejilla.
 */
object Cli {

    val USAGE = """
        uso: simulate [--csv RUTA] [--rejilla] [--semillas N] [--sesiones N] [--ventana N] [--vida-media N|igual]
                      [--peso-prior X] [--escala-s X] [--lector ID]

          --csv RUTA        escribe una fila por sesión simulada en RUTA (escenarios estable, escalón y rampa)
          --rejilla         recorre ventana ∈ {20, 40} × vida media ∈ {ninguna, 6, 8, 12, 16, 24}; imprime la tabla
          --semillas N      semillas por lector, de la 1 a la N; por defecto 10
          --sesiones N      sesiones por realización; por defecto 200
          --ventana N       la ventana de observaciones del ajuste, en vez de la de AdaptiveConfig
          --vida-media N    la vida media del peso, en observaciones; «igual» son pesos iguales
          --peso-prior X    el peso del prior del ajuste (AdaptiveConfig.priorWeight)
          --escala-s X      la escala del prior de la anchura s (AdaptiveConfig.priorScale.slope)
          --lector ID       solo ese lector (estrecha, ancha, techo-bajo); se puede repetir

        códigos: 0 los tres criterios se cumplen · 1 alguno no · 2 argumentos mal
    """.trimIndent()

    fun parse(args: Array<String>): Result<Options> = runCatching {
        val parsed = Parsed()
        var i = 0
        while (i < args.size) {
            i += parsed.accept(args, i)
        }
        parsed.toOptions()
    }

    /** El estado mientras se leen los argumentos. Cada `accept` devuelve cuántos consumió. */
    private class Parsed {
        var csv: Path? = null
        var grid = false
        var seeds: Int? = null
        var sessions: Int? = null
        var window: Int? = null
        var halfLife: HalfLifeOption = HalfLifeOption.Default
        var priorWeight: Double? = null
        var priorSlopeScale: Double? = null
        val profiles = mutableListOf<ReaderProfile>()

        fun accept(
            args: Array<String>,
            at: Int,
        ): Int {
            val arg = args[at]
            when (arg) {
                "--rejilla" -> grid = true
                "--csv" -> csv = Paths.get(value(args, at, arg))
                "--semillas" -> seeds = positive(value(args, at, arg), arg)
                "--sesiones" -> sessions = positive(value(args, at, arg), arg)
                "--ventana" -> window = positive(value(args, at, arg), arg)
                "--vida-media" -> halfLife = halfLife(value(args, at, arg))
                // El peso del prior admite 0 (AdaptiveConfig.priorWeight ≥ 0: sin prior); la escala de
                // s no (CurveParams exige slope > 0), y si pasara de aquí reventaría en Simulate, fuera
                // del código de salida 2.
                "--peso-prior" -> priorWeight = nonNegative(value(args, at, arg), arg)
                "--escala-s" -> priorSlopeScale = positiveDouble(value(args, at, arg), arg)
                "--lector" -> profiles.add(profile(value(args, at, arg)))
                else -> throw IllegalArgumentException("opción desconocida: $arg")
            }
            return if (arg == "--rejilla") 1 else 2
        }

        fun toOptions(): Options {
            val defaults = Options()
            return Options(
                csv = csv,
                grid = grid,
                seeds = seeds ?: defaults.seeds,
                sessions = sessions ?: defaults.sessions,
                window = window,
                halfLife = halfLife,
                priorWeight = priorWeight,
                priorSlopeScale = priorSlopeScale,
                profiles = profiles.ifEmpty { defaults.profiles },
            )
        }

        private fun nonNegative(
            value: String,
            option: String,
        ): Double {
            val x = requireNotNull(value.toDoubleOrNull()) { "«$value» no es un número ($option)" }
            require(x >= 0.0) { "$option no puede ser negativo: $x" }
            return x
        }

        private fun positiveDouble(
            value: String,
            option: String,
        ): Double {
            val x = requireNotNull(value.toDoubleOrNull()) { "«$value» no es un número ($option)" }
            require(x > 0.0) { "$option tiene que ser positivo: $x" }
            return x
        }

        private fun value(
            args: Array<String>,
            at: Int,
            option: String,
        ): String = requireNotNull(args.getOrNull(at + 1)) { "$option necesita un valor" }

        private fun positive(
            value: String,
            option: String,
        ): Int {
            val n = requireNotNull(value.toIntOrNull()) { "«$value» no es un número ($option)" }
            require(n >= 1) { "$option tiene que ser positivo: $n" }
            return n
        }

        private fun halfLife(value: String): HalfLifeOption =
            if (value == "igual") HalfLifeOption.Equal else HalfLifeOption.Of(positive(value, "--vida-media"))

        private fun profile(id: String): ReaderProfile = requireNotNull(ReaderProfiles.byId(id)) {
            "no hay lector «$id»: ${ReaderProfiles.STANDARD.joinToString(", ") { it.id }}"
        }
    }
}
