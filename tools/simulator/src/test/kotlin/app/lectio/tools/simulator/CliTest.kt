package app.lectio.tools.simulator

import app.lectio.engine.adaptive.AdaptiveConfig
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.nio.file.Paths

/** Los argumentos, el código de salida y que el informe dice lo que tiene que decir. */
class CliTest : StringSpec({

    "sin argumentos, la evaluación por defecto: tres lectores, diez semillas, 200 sesiones" {
        val options = Cli.parse(emptyArray()).getOrThrow()

        options shouldBe Options()
        options.seeds shouldBe 10
        options.sessions shouldBe 200
        options.profiles shouldBe ReaderProfiles.STANDARD
    }

    "cada opción llega a su sitio" {
        val options = Cli.parse(
            arrayOf(
                "--csv", "build/x.csv", "--rejilla", "--semillas", "3", "--sesiones", "120", "--ventana", "20",
                "--vida-media", "12", "--peso-prior", "1", "--escala-s", "300", "--explorar", "si",
                "--sondear-racha", "no", "--sesiones-racha", "1", "--umbral-subida", "0.83",
                "--lector", "ancha", "--lector", "estrecha",
            ),
        ).getOrThrow()

        options.csv shouldBe Paths.get("build/x.csv")
        options.grid shouldBe true
        options.seeds shouldBe 3
        options.sessions shouldBe 120
        options.window shouldBe 20
        options.halfLife shouldBe HalfLifeOption.Of(12)
        options.priorWeight shouldBe 1.0
        options.priorSlopeScale shouldBe 300.0
        options.explore shouldBe true
        options.probeOnStreak shouldBe false
        options.streakSessions shouldBe 1
        options.increaseThreshold shouldBe 0.83
        options.profiles shouldBe listOf(ReaderProfiles.WIDE, ReaderProfiles.NARROW)
        Cli.parse(arrayOf("--vida-media", "igual")).getOrThrow().halfLife shouldBe HalfLifeOption.Equal
        withClue("sin la opción, los dos mecanismos quedan como diga AdaptiveConfig") {
            Cli.parse(emptyArray()).getOrThrow().explore shouldBe null
            Cli.parse(emptyArray()).getOrThrow().probeOnStreak shouldBe null
        }
        Cli.parse(arrayOf("--explorar", "sí", "--sondear-racha", "SI")).getOrThrow().let {
            it.explore shouldBe true
            it.probeOnStreak shouldBe true
        }
    }

    "una opción desconocida, un número que no lo es o un lector que no existe no se tragan en silencio" {
        Cli.parse(arrayOf("--rejillas")).isFailure shouldBe true
        Cli.parse(arrayOf("--semillas", "tres")).isFailure shouldBe true
        Cli.parse(arrayOf("--semillas", "0")).isFailure shouldBe true
        Cli.parse(arrayOf("--csv")).isFailure shouldBe true
        // La escala de s tiene que ser positiva (CurveParams); el peso del prior sí admite 0, que es
        // «sin prior». Si el 0 pasara el parseo, reventaría en Simulate fuera del código de salida 2.
        Cli.parse(arrayOf("--escala-s", "0")).isFailure shouldBe true
        Cli.parse(arrayOf("--escala-s", "-1")).isFailure shouldBe true
        Cli.parse(arrayOf("--peso-prior", "0")).getOrThrow().priorWeight shouldBe 0.0
        Cli.parse(arrayOf("--peso-prior", "-1")).isFailure shouldBe true
        Cli.parse(arrayOf("--explorar", "tal")).isFailure shouldBe true
        Cli.parse(arrayOf("--sondear-racha")).isFailure shouldBe true
        Cli.parse(arrayOf("--sesiones-racha", "0")).isFailure shouldBe true
        Cli.parse(arrayOf("--umbral-subida", "0")).isFailure shouldBe true
        Cli.parse(arrayOf("--umbral-subida", "1.2")).isFailure shouldBe true
        Cli.parse(arrayOf("--lector", "lento")).exceptionOrNull()!!.message!! shouldContain "techo-bajo"
    }

    "un umbral de subida por debajo del de bajada es uso incorrecto: la misma sesión contaría como alta y baja" {
        // Con 0,5 de subida y 0,80 de bajada, una sesión al 0,7 bruto sumaba a las dos rachas a la
        // vez. Se rechaza al parsear, que es lo que da el código 2 (Main.kt), y en Simulate, que es
        // donde está el snapshot. Iguales valen: alta es ≥ 0,80 y baja es < 0,80.
        SimulationConfig.DEFAULT_SNAPSHOT.comprehensionDecreaseThreshold shouldBe 0.80
        Cli.parse(arrayOf("--umbral-subida", "0.5")).exceptionOrNull()!!.message!! shouldContain "umbral de bajada"
        Cli.parse(arrayOf("--umbral-subida", "0.79")).isFailure shouldBe true
        Cli.parse(arrayOf("--umbral-subida", "0.80")).getOrThrow().increaseThreshold shouldBe 0.80
        runCatching { Simulate.simulationConfig(Options(increaseThreshold = 0.5)) }.isFailure shouldBe true
        withClue("lo que AdaptiveConfig rechaza también es uso incorrecto, no una traza: ventana 5 < 8 observaciones") {
            Cli.parse(arrayOf("--ventana", "5")).isFailure shouldBe true
        }
    }

    "la configuración de la simulación sale de las opciones" {
        val adaptive = Simulate.simulationConfig(
            Options(window = 20, halfLife = HalfLifeOption.Of(8), priorWeight = 1.0),
        ).adaptive

        adaptive.window shouldBe 20
        adaptive.recencyHalfLife shouldBe 8
        adaptive.priorWeight shouldBe 1.0
        Simulate.simulationConfig(Options(halfLife = HalfLifeOption.Equal)).adaptive.recencyHalfLife shouldBe null
        Simulate.simulationConfig(Options(seeds = 4)).seeds shouldBe 1..4
        withClue("los interruptores de exploración: sin opción, los de AdaptiveConfig; con ella, lo que diga") {
            val defaults = AdaptiveConfig()
            Simulate.simulationConfig(Options()).adaptive.exploreOnHighStreak shouldBe defaults.exploreOnHighStreak
            Simulate.simulationConfig(Options()).adaptive.probeOnHighStreak shouldBe defaults.probeOnHighStreak
            val flipped = Options(explore = !defaults.exploreOnHighStreak, probeOnStreak = !defaults.probeOnHighStreak)
            Simulate.simulationConfig(flipped).adaptive.exploreOnHighStreak shouldBe !defaults.exploreOnHighStreak
            Simulate.simulationConfig(flipped).adaptive.probeOnHighStreak shouldBe !defaults.probeOnHighStreak
        }
        withClue("el disparador de la racha va en la sesión congelada, no en AdaptiveConfig") {
            val snapshot = Simulate.simulationConfig(Options(streakSessions = 1, increaseThreshold = 0.83)).snapshot
            snapshot.sessionsBeforeIncrease shouldBe 1
            snapshot.comprehensionIncreaseThreshold shouldBe 0.83
            Simulate.simulationConfig(Options()).snapshot shouldBe SimulationConfig.DEFAULT_SNAPSHOT
        }
    }

    "una pasada corta imprime los tres criterios por lector, los niveles, y sale con 1 si algo no se cumple" {
        val options =
            Options(
                seeds = 1,
                sessions = Evaluation.minimumSessions(CriteriaConfig()),
                profiles = listOf(ReaderProfiles.NARROW),
            )
        val result = Simulate.run(options)

        result.output shouldContain "Lector estrecha"
        result.output shouldContain "(a) converge"
        result.output shouldContain "(b) no oscila"
        result.output shouldContain "(c) escalón +15 %"
        result.output shouldContain "sesión de convergencia"
        result.output shouldContain "sobre el objetivo (informativo)"
        result.output shouldContain "cota de información"
        result.output shouldContain "leídos en w50"
        result.output shouldContain "prior efectivo (A 0,92, w50 475, s 90)"
        result.output shouldContain "explora por racha"
        result.output shouldContain "En régimen (recorriendo desde la 25)"
        result.output shouldContain "Niveles (docs/07 §6)"
        result.output shouldContain "Veredicto:"
        result.exitCode shouldBe SimulationResult.CRITERIA_NOT_MET
        result.csv shouldBe null
    }

    "con --csv, el resultado lleva el CSV de los tres escenarios" {
        val options = Options(
            csv = Paths.get("build/no-se-escribe-aqui.csv"),
            seeds = 1,
            sessions = Evaluation.minimumSessions(CriteriaConfig()),
            profiles = listOf(ReaderProfiles.NARROW),
        )
        val csv = Simulate.run(options).csv!!

        csv.lines().first() shouldBe Csv.HEADER
        csv shouldContain ",estable,"
        csv shouldContain ",escalon,"
        csv shouldContain ",gradual,"
    }

    "menos sesiones de las que caben los escenarios es uso incorrecto" {
        val tooFew = Evaluation.minimumSessions(CriteriaConfig()) - 1

        runCatching { Simulate.run(Options(seeds = 1, sessions = tooFew, profiles = listOf(ReaderProfiles.NARROW))) }
            .isFailure shouldBe true
    }
})
