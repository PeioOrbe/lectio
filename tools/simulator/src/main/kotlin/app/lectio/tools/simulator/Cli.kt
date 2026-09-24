package app.lectio.tools.simulator

import app.lectio.engine.adaptive.ChangePrior
import java.nio.file.Path
import java.nio.file.Paths

/** Qué vida media pide la línea de órdenes: la de la configuración, ninguna, o una concreta. */
sealed interface HalfLifeOption {
    data object Default : HalfLifeOption

    data object Equal : HalfLifeOption

    data class Of(val sessions: Int) : HalfLifeOption
}

/** Qué detector de cambio pide la línea de órdenes: el de la configuración, ninguno, o uno con su umbral. */
sealed interface ChangeOption {
    data object Default : ChangeOption

    data object Off : ChangeOption

    data class Threshold(val h: Double) : ChangeOption
}

data class Options(
    /** Dónde escribir el CSV por sesión; `null`, no se escribe. */
    val csv: Path? = null,
    /** Recorrer la rejilla de [GridSearch] en vez de evaluar la configuración por defecto. */
    val grid: Boolean = false,
    val seeds: Int = SimulationConfig.DEFAULT_SEEDS.count(),
    val sessions: Int = Scenarios.SESSIONS,
    val window: Int? = null,
    val halfLife: HalfLifeOption = HalfLifeOption.Default,
    /** El peso del prior del ajuste, en vez del de AdaptiveConfig: la otra palanca que mueve el sesgo del cruce. */
    val priorWeight: Double? = null,
    /** La escala del prior de `s`, en vez de la de AdaptiveConfig. */
    val priorSlopeScale: Double? = null,
    /** La exploración por racha (`AdaptiveConfig.exploreOnHighStreak`); `null`, la de la configuración. */
    val explore: Boolean? = null,
    /** El sondeo por racha (`AdaptiveConfig.probeOnHighStreak`); `null`, el de la configuración. */
    val probeOnStreak: Boolean? = null,
    /**
     * Las sesiones altas seguidas que disparan la subida de §6.3 y la exploración por racha
     * (`SessionConfigSnapshot.sessionsBeforeIncrease`, un ajuste del usuario, docs/03 §3); `null`,
     * las tres por defecto. Sirve para medir cuánto de lo que no sigue el lazo es la rareza del
     * disparador —tres 6/6 seguidos— y cuánto es la memoria del ajuste.
     */
    val streakSessions: Int? = null,
    /**
     * El umbral de sesión alta (`comprehensionIncreaseThreshold`, bruto); `null`, el 0,90 por
     * defecto. No baja del umbral de bajada del snapshot: lo comprueba [Simulate.simulationConfig].
     */
    val increaseThreshold: Double? = null,
    /** El detector de cambio (`AdaptiveConfig.changeDetection`): el de la configuración, ninguno o uno con umbral. */
    val change: ChangeOption = ChangeOption.Default,
    /** Las observaciones mínimas del reajuste tras un cambio (`ChangeDetection.minObservations`). */
    val changeMin: Int? = null,
    /** La referencia *κ* del CUSUM (`ChangeDetection.reference`). */
    val changeReference: Double? = null,
    /** Desde dónde se reajusta tras un cambio (`ChangeDetection.prior`). */
    val changePrior: ChangePrior? = null,
    /** El peso del prior en el reajuste tras un cambio (`ChangeDetection.priorWeight`). */
    val changePriorWeight: Double? = null,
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
                      [--peso-prior X] [--escala-s X] [--explorar si|no] [--sondear-racha si|no]
                      [--sesiones-racha N] [--umbral-subida X] [--cambio no|H] [--cambio-minimo M]
                      [--cambio-referencia K] [--cambio-prior previo|bucket] [--cambio-peso X] [--lector ID]

          --csv RUTA          escribe una fila por sesión simulada en RUTA (escenarios estable, escalón y rampa)
          --rejilla           recorre la rejilla de GridSearch: ventana 40 × vida media ∈ {ninguna, 16} × explorar ∈
                              {no, sí} × sondear racha ∈ {no, sí}, y el detector de cambio con h × m × prior; imprime
                              la tabla
          --semillas N        semillas por lector, de la 1 a la N; por defecto 10
          --sesiones N        sesiones por realización; por defecto 200
          --ventana N         la ventana de observaciones del ajuste, en vez de la de AdaptiveConfig
          --vida-media N      la vida media del peso, en observaciones; «igual» son pesos iguales
          --peso-prior X      el peso del prior del ajuste (AdaptiveConfig.priorWeight)
          --escala-s X        la escala del prior de la anchura s (AdaptiveConfig.priorScale.slope)
          --explorar si|no    la exploración por racha (AdaptiveConfig.exploreOnHighStreak)
          --sondear-racha si|no  el sondeo por racha (AdaptiveConfig.probeOnHighStreak)
          --sesiones-racha N  sesiones altas seguidas que disparan la subida de §6.3 y la exploración
                              (SessionConfigSnapshot.sessionsBeforeIncrease, ajuste del usuario); por defecto 3
          --umbral-subida X   comprensión bruta de sesión alta (comprehensionIncreaseThreshold); por defecto 0,90,
                              y no por debajo del umbral de bajada (0,80)
          --cambio no|H       el detector de cambio en el ajuste (AdaptiveConfig.changeDetection): «no» lo apaga; un
                              número lo enciende con ese umbral h del CUSUM, en desviaciones típicas
          --cambio-minimo M   observaciones mínimas del reajuste tras un cambio (ChangeDetection.minObservations)
          --cambio-referencia K  la referencia κ del CUSUM, en desviaciones típicas (ChangeDetection.reference)
          --cambio-prior previo|bucket  el reajuste parte del ajuste de antes del cambio o del prior del bucket
                              (ChangeDetection.prior)
          --cambio-peso X     el peso del prior en ese reajuste (ChangeDetection.priorWeight); por defecto, el de
                              AdaptiveConfig.priorWeight. Las cuatro piden un detector, de --cambio H o de la
                              configuración
          --lector ID         solo ese lector (estrecha, ancha, techo-bajo); se puede repetir

        códigos: 0 los tres criterios se cumplen · 1 alguno no · 2 argumentos mal
    """.trimIndent()

    /**
     * Las opciones, y la configuración que salga de ellas ya construida una vez: lo que
     * [Simulate.simulationConfig] rechaza —un umbral de subida por debajo del de bajada, o lo que
     * no admitan `AdaptiveConfig` o `CurveParams`, como una ventana menor que lo que activa la
     * curva— es uso incorrecto, con el uso y el código 2, y no una traza desde `Simulate.run`.
     */
    fun parse(args: Array<String>): Result<Options> = runCatching {
        val parsed = Parsed()
        var i = 0
        while (i < args.size) {
            i += parsed.accept(args, i)
        }
        parsed.toOptions().also { Simulate.simulationConfig(it) }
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
        var explore: Boolean? = null
        var probeOnStreak: Boolean? = null
        var streakSessions: Int? = null
        var increaseThreshold: Double? = null
        var change: ChangeOption = ChangeOption.Default
        var changeMin: Int? = null
        var changeReference: Double? = null
        var changePrior: ChangePrior? = null
        var changePriorWeight: Double? = null
        val profiles = mutableListOf<ReaderProfile>()

        fun accept(
            args: Array<String>,
            at: Int,
        ): Int {
            val arg = args[at]
            if (arg == "--rejilla") {
                grid = true
                return 1
            }
            val value = value(args, at, arg)
            require(acceptRun(arg, value) || acceptEngine(arg, value) || acceptChange(arg, value)) {
                "opción desconocida: $arg"
            }
            return 2
        }

        /** Las opciones del detector de cambio. `false` si [arg] no es una de ellas. */
        private fun acceptChange(
            arg: String,
            value: String,
        ): Boolean {
            when (arg) {
                "--cambio" -> change = changeOption(value)
                "--cambio-minimo" -> changeMin = Values.positive(value, arg)
                "--cambio-referencia" -> changeReference = Values.nonNegative(value, arg)
                "--cambio-prior" -> changePrior = changePrior(value)
                "--cambio-peso" -> changePriorWeight = Values.nonNegative(value, arg)
                else -> return false
            }
            return true
        }

        private fun changeOption(value: String): ChangeOption =
            if (value == "no") ChangeOption.Off else ChangeOption.Threshold(Values.positiveDouble(value, "--cambio"))

        private fun changePrior(value: String): ChangePrior = when (value) {
            "previo" -> ChangePrior.PRE_CHANGE_FIT
            "bucket" -> ChangePrior.BUCKET_PRIOR
            else -> throw IllegalArgumentException("«$value» no es previo|bucket (--cambio-prior)")
        }

        /** Las opciones de la pasada: qué se corre y dónde se escribe. `false` si [arg] no es una de ellas. */
        private fun acceptRun(
            arg: String,
            value: String,
        ): Boolean {
            when (arg) {
                "--csv" -> csv = Paths.get(value)
                "--semillas" -> seeds = Values.positive(value, arg)
                "--sesiones" -> sessions = Values.positive(value, arg)
                "--lector" -> profiles.add(profile(value))
                else -> return false
            }
            return true
        }

        /** Las opciones que cambian el motor o la sesión congelada. `false` si [arg] no es una de ellas. */
        private fun acceptEngine(
            arg: String,
            value: String,
        ): Boolean {
            when (arg) {
                "--ventana" -> window = Values.positive(value, arg)
                "--vida-media" -> halfLife = halfLife(value)
                // El peso del prior admite 0 (AdaptiveConfig.priorWeight ≥ 0: sin prior); la escala de
                // s no (CurveParams exige slope > 0), y si pasara de aquí reventaría en Simulate, fuera
                // del código de salida 2.
                "--peso-prior" -> priorWeight = Values.nonNegative(value, arg)
                "--escala-s" -> priorSlopeScale = Values.positiveDouble(value, arg)
                "--explorar" -> explore = Values.yesNo(value, arg)
                "--sondear-racha" -> probeOnStreak = Values.yesNo(value, arg)
                "--sesiones-racha" -> streakSessions = Values.positive(value, arg)
                "--umbral-subida" -> increaseThreshold = Values.fraction(value, arg)
                else -> return false
            }
            return true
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
                explore = explore,
                probeOnStreak = probeOnStreak,
                streakSessions = streakSessions,
                increaseThreshold = increaseThreshold,
                change = change,
                changeMin = changeMin,
                changeReference = changeReference,
                changePrior = changePrior,
                changePriorWeight = changePriorWeight,
                profiles = profiles.ifEmpty { defaults.profiles },
            )
        }

        private fun value(
            args: Array<String>,
            at: Int,
            option: String,
        ): String = requireNotNull(args.getOrNull(at + 1)) { "$option necesita un valor" }

        private fun halfLife(value: String): HalfLifeOption =
            if (value == "igual") HalfLifeOption.Equal else HalfLifeOption.Of(Values.positive(value, "--vida-media"))

        private fun profile(id: String): ReaderProfile = requireNotNull(ReaderProfiles.byId(id)) {
            "no hay lector «$id»: ${ReaderProfiles.STANDARD.joinToString(", ") { it.id }}"
        }
    }
}

/** Los valores de las opciones, con su rango: lo que no cabe es uso incorrecto (código de salida 2). */
private object Values {
    fun nonNegative(
        value: String,
        option: String,
    ): Double {
        val x = requireNotNull(value.toDoubleOrNull()) { "«$value» no es un número ($option)" }
        require(x >= 0.0) { "$option no puede ser negativo: $x" }
        return x
    }

    fun positiveDouble(
        value: String,
        option: String,
    ): Double {
        val x = requireNotNull(value.toDoubleOrNull()) { "«$value» no es un número ($option)" }
        require(x > 0.0) { "$option tiene que ser positivo: $x" }
        return x
    }

    fun positive(
        value: String,
        option: String,
    ): Int {
        val n = requireNotNull(value.toIntOrNull()) { "«$value» no es un número ($option)" }
        require(n >= 1) { "$option tiene que ser positivo: $n" }
        return n
    }

    /** Una comprensión bruta, en (0, 1]: el umbral de subida se compara con la de la sesión. */
    fun fraction(
        value: String,
        option: String,
    ): Double {
        val x = requireNotNull(value.toDoubleOrNull()) { "«$value» no es un número ($option)" }
        require(x > 0.0 && x <= 1.0) { "$option es una comprensión bruta en (0, 1]: $x" }
        return x
    }

    /** «si», «sí» o «no», sin distinguir mayúsculas; cualquier otra cosa es uso incorrecto. */
    fun yesNo(
        value: String,
        option: String,
    ): Boolean = when (value.lowercase()) {
        "si", "sí" -> true
        "no" -> false
        else -> throw IllegalArgumentException("«$value» no es si|no ($option)")
    }
}
