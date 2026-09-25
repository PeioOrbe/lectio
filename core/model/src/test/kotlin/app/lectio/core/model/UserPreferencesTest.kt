package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

/**
 * Los ajustes coherentes: lo que la pantalla de ajustes guarda y lo que el lector lee cumplen
 * `minWpm < maxWpm`, el WPM inicial entre los dos y `minWordMillis < 60 000 / maxWpm`, que es
 * la condición de la renormalización de docs/04 §2.2. Y el tamaño de trozo (docs/10 §68d), con
 * los límites de [ChunkSizeLimits], y la agrupación (fase 4), con los de [FixationLimits] y
 * [GuideLevel].
 */
class UserPreferencesTest : StringSpec({
    "los valores por defecto ya son coherentes" {
        UserPreferences().coherent() shouldBe UserPreferences()
    }

    "cualquier combinación se recorta a una coherente, y volver a recortar no cambia nada" {
        checkAll(
            Arb.int(-10, 2_000),
            Arb.int(-10, 2_000),
            Arb.int(-10, 2_000),
            Arb.int(-10, 500),
            Arb.int(-10, 200),
        ) { min, max, default, floor, step ->
            val c = UserPreferences(
                minWpm = min,
                maxWpm = max,
                defaultWpm = default,
                minWordMillis = floor,
                wpmStep = step,
            ).coherent()
            c.minWpm shouldBeLessThan c.maxWpm
            c.minWpm shouldBeGreaterThan 0
            c.defaultWpm shouldBeInRange c.minWpm..c.maxWpm
            c.wpmStep shouldBeGreaterThan 0
            c.minWordMillis shouldBeGreaterThan 0
            (c.maxWpm * c.minWordMillis) shouldBeLessThan 60_000
            c.coherent() shouldBe c
        }
    }

    "un suelo de palabra de 100 ms deja el tope en 599 WPM, no en 900" {
        UserPreferences(minWordMillis = 100).coherent().maxWpm shouldBe 599
    }

    "el trozo es de 400 a 600 palabras por defecto (docs/10 §68d)" {
        UserPreferences().chunkMinWords shouldBe 400
        UserPreferences().chunkMaxWords shouldBe 600
    }

    "cualquier tamaño de trozo se recorta a uno coherente, y volver a recortar no cambia nada" {
        checkAll(Arb.int(), Arb.int()) { min, max ->
            val c = UserPreferences(chunkMinWords = min, chunkMaxWords = max).coherent()
            c.chunkMinWords shouldBeInRange ChunkSizeLimits.MIN_WORDS_FLOOR..ChunkSizeLimits.MIN_WORDS_CEILING
            c.chunkMaxWords shouldBeGreaterThanOrEqual c.chunkMinWords + ChunkSizeLimits.MIN_SPAN
            c.chunkMaxWords shouldBeLessThanOrEqual ChunkSizeLimits.MAX_WORDS_CEILING
            c.coherent() shouldBe c
        }
    }

    "un tamaño de trozo ya coherente no se toca" {
        checkAll(
            Arb.int(ChunkSizeLimits.MIN_WORDS_FLOOR..ChunkSizeLimits.MIN_WORDS_CEILING),
            Arb.int(0..ChunkSizeLimits.MAX_WORDS_CEILING),
        ) { min, extra ->
            val max = (min + ChunkSizeLimits.MIN_SPAN + extra).coerceAtMost(ChunkSizeLimits.MAX_WORDS_CEILING)
            val c = UserPreferences(chunkMinWords = min, chunkMaxWords = max).coherent()
            c.chunkMinWords shouldBe min
            c.chunkMaxWords shouldBe max
        }
    }

    "manda el mínimo: si el máximo no cabe por encima, sube el máximo" {
        // (mínimo, máximo) pedidos -> (mínimo, máximo) que quedan
        listOf(
            (400 to 600) to (400 to 600),
            (400 to 450) to (400 to 500),
            (50 to 60) to (100 to 200),
            (-5 to 0) to (100 to 200),
            (3_000 to 100) to (2_000 to 2_100),
            (2_000 to 2_050) to (2_000 to 2_100),
            (400 to 10_000) to (400 to 4_000),
            (800 to 700) to (800 to 900),
        ).forEach { (asked, expected) ->
            val c = UserPreferences(chunkMinWords = asked.first, chunkMaxWords = asked.second).coherent()
            withClue(asked) { (c.chunkMinWords to c.chunkMaxWords) shouldBe expected }
        }
    }

    // El embudo de docs/07 §9: Ajustes, el panel y los atajos pasan todos por aquí, así que el tope
    // de docs/10 §52b se aplica una vez y no en cada control.
    "la agrupación se recorta a sus límites, y volver a recortar no cambia nada" {
        checkAll(Arb.int(-5, 20), Arb.int(-5, 20), Arb.int(-5, 20)) { words, fixations, guide ->
            val c = UserPreferences(
                wordsPerFixation = words,
                fixationsPerLine = fixations,
                guideLevel = guide,
            ).coherent()

            c.wordsPerFixation shouldBeInRange
                FixationLimits.MIN_WORDS_PER_FIXATION..FixationLimits.MAX_WORDS_PER_FIXATION
            c.fixationsPerLine shouldBeInRange
                FixationLimits.MIN_FIXATIONS_PER_LINE..FixationLimits.MAX_FIXATIONS_PER_LINE
            c.guideLevel shouldBeInRange GuideLevel.MIN_LEVEL..GuideLevel.MAX_LEVEL
            c.coherent() shouldBe c
        }
    }

    // docs/07 §2.6: las teclas `1`-`9` piden palabras por fijación y hay teclas de sobra. Pedir
    // nueve da seis, el tope; no deja la tecla muerta.
    "pedir más palabras por fijación de las que hay da el tope, no un valor inventado" {
        listOf(7 to 6, 8 to 6, 9 to 6, 0 to 1, -3 to 1, 4 to 4).forEach { (asked, expected) ->
            withClue(asked) {
                UserPreferences(wordsPerFixation = asked).coherent().wordsPerFixation shouldBe expected
            }
        }
    }

    // La tabla de docs/04 §4.4. El entero que guarda el snapshot se interpreta aquí y en ningún
    // otro sitio, y uno fuera de rango no inventa un nivel nuevo.
    "el nivel de guía dice qué se ve, y un entero fuera de rango se acota" {
        // El orden de las constantes es el dato que se guarda: si esto cambia, cambia el
        // significado de cada sesión ya escrita.
        GuideLevel.NONE.level shouldBe 0
        GuideLevel.POINT.level shouldBe 1
        GuideLevel.ZONE.level shouldBe 2
        GuideLevel.ZONE_AND_DIM.level shouldBe 3

        GuideLevel.of(3) shouldBe GuideLevel.ZONE_AND_DIM
        GuideLevel.of(0) shouldBe GuideLevel.NONE
        GuideLevel.of(9) shouldBe GuideLevel.ZONE_AND_DIM
        GuideLevel.of(-1) shouldBe GuideLevel.NONE

        GuideLevel.ZONE_AND_DIM.dimsRest shouldBe true
        GuideLevel.ZONE.dimsRest shouldBe false
        GuideLevel.ZONE.highlightsZone shouldBe true
        GuideLevel.POINT.highlightsZone shouldBe false
        GuideLevel.POINT.showsFixationPoint shouldBe true
        GuideLevel.ZONE.showsFixationPoint shouldBe false
        GuideLevel.ZONE_AND_DIM.showsFixationPoint shouldBe true
        GuideLevel.NONE.showsFixationPoint shouldBe false
    }

    // Lo que enseñó una captura y no la lectura del código: `ChoiceRow` enseña la primera opción
    // cuando no encuentra el valor guardado, así que un identificador desconocido hacía que Ajustes
    // dijera «Proporcional» mientras la sesión congelaba «NONE».
    "un identificador de agrupación desconocido se corrige, no se enseña como si fuera otro" {
        listOf("NONE", "", "FIXED_PLUS_CUBIC", "proportional").forEach { raw ->
            withClue(raw) {
                UserPreferences(chunkTimingId = raw).coherent().chunkTimingId shouldBe
                    ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR
                UserPreferences(chunkingStrategyId = raw).coherent().chunkingStrategyId shouldBe
                    ChunkingDefaults.STRATEGY_DP_V1
            }
        }
        UserPreferences(chunkTimingId = ChunkingDefaults.TIMING_PROPORTIONAL).coherent().chunkTimingId shouldBe
            ChunkingDefaults.TIMING_PROPORTIONAL
    }

    // Fase 6 (docs/07 §9): 0 es «sin introducir», y lo demás cae entre 20 y 80 cm.
    "la distancia ojo-pantalla queda sin introducir o entre 20 y 80 cm, y volver a recortar no cambia nada" {
        checkAll(Arb.int(-1_000..1_000)) { cm ->
            val c = UserPreferences(eyeDistanceCm = cm).coherent()
            val inRange = c.eyeDistanceCm in EyeDistanceLimits.MIN_CM..EyeDistanceLimits.MAX_CM
            withClue(cm) { (c.eyeDistanceCm == EyeDistanceLimits.NOT_ENTERED || inRange) shouldBe true }
            c.coherent() shouldBe c
        }
        // pedida -> la que queda: una negativa no se ha introducido, y una fuera del intervalo se acota
        listOf(0 to 0, -5 to 0, 1 to 20, 19 to 20, 20 to 20, 45 to 45, 80 to 80, 81 to 80, 300 to 80)
            .forEach { (asked, expected) ->
                withClue(asked) { UserPreferences(eyeDistanceCm = asked).coherent().eyeDistanceCm shouldBe expected }
            }
        UserPreferences().eyeDistanceCm shouldBe EyeDistanceLimits.NOT_ENTERED
    }

    "la sesión por defecto es la completa, y solo puede ser la completa o la corta" {
        UserPreferences().defaultSessionKind shouldBe SessionPlanKind.FULL
        SessionPlanKind.entries.forEach { kind ->
            val expected = if (kind == SessionPlanKind.SHORT) SessionPlanKind.SHORT else SessionPlanKind.FULL
            withClue(kind) {
                UserPreferences(defaultSessionKind = kind).coherent().defaultSessionKind shouldBe expected
            }
        }
    }

    // El nivel 1 de docs/07 §6 parte con toda la ayuda; bajarla es lo que propone el adaptativo.
    "los ajustes nacen con la guía al máximo y una palabra por fijación" {
        val defaults = UserPreferences()
        GuideLevel.of(defaults.guideLevel) shouldBe GuideLevel.DEFAULT
        defaults.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
        defaults.fixationsPerLine shouldBe FixationLimits.MAX_FIXATIONS_PER_LINE
        defaults.chunkTimingId shouldBe ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR
    }

    // Fase 7, la retención diferida (docs/10 §93c, §94b, §96d y §141b).
    "las sondas diferidas nacen encendidas, sin hora de aviso y sin ninguna marca" {
        val defaults = UserPreferences()
        defaults.deferredRetentionEnabled shouldBe true
        defaults.deferredRetentionNotificationHour shouldBe null
        defaults.deferredRetentionAutoDisabledAt shouldBe null
        defaults.deferredRetentionSkipsCountedFrom shouldBe null
    }

    "una hora de aviso imposible queda sin aviso, y no acotada a una hora que nadie eligió" {
        checkAll(Arb.int(-100..100).orNull()) { hour ->
            val c = UserPreferences(deferredRetentionNotificationHour = hour).coherent()
            withClue(hour) {
                c.deferredRetentionNotificationHour shouldBe hour?.takeIf { it in DeferredRetentionLimits.HOURS }
            }
            c.coherent() shouldBe c
        }
        // las cuatro de los bordes, que es donde un `coerceIn` se parecería a lo correcto
        listOf(-1 to null, 24 to null, 0 to 0, 23 to 23).forEach { (asked, expected) ->
            withClue(asked) {
                UserPreferences(deferredRetentionNotificationHour = asked)
                    .coherent().deferredRetentionNotificationHour shouldBe expected
            }
        }
    }

    // Con la marca puesta y el interruptor encendido, Ajustes contaría que las apagó la aplicación
    // mientras están funcionando: es justo la clase de frase que vigila P1.
    "la marca del apagado automático no sobrevive a unas sondas encendidas" {
        val at = Instant.ofEpochMilli(1_700_000_000_000)
        UserPreferences(deferredRetentionEnabled = true, deferredRetentionAutoDisabledAt = at)
            .coherent().deferredRetentionAutoDisabledAt shouldBe null
        UserPreferences(deferredRetentionEnabled = false, deferredRetentionAutoDisabledAt = at)
            .coherent().deferredRetentionAutoDisabledAt shouldBe at
    }

    "el apagado automático de §96d deja su fecha, y coherent() no se la lleva" {
        val at = Instant.ofEpochMilli(1_700_000_000_000)
        val after = UserPreferences().withDeferredRetentionProbesDisabledByApp(at)
        after.deferredRetentionEnabled shouldBe false
        after.deferredRetentionAutoDisabledAt shouldBe at
        after.coherent() shouldBe after
    }

    // Lo que hace reversible el apagado de §96d: sin reiniciar el recuento, la racha que se deriva de
    // las filas ya escritas seguiría valiendo tres y se apagarían otra vez en la siguiente sonda.
    "volver a encenderlas borra la marca de la app y reinicia el recuento de omisiones" {
        val disabledAt = Instant.ofEpochMilli(1_700_000_000_000)
        val reEnabledAt = Instant.ofEpochMilli(1_700_009_999_000)
        val after = UserPreferences()
            .withDeferredRetentionProbesDisabledByApp(disabledAt)
            .withDeferredRetentionProbes(enabled = true, at = reEnabledAt)
        after.deferredRetentionEnabled shouldBe true
        after.deferredRetentionAutoDisabledAt shouldBe null
        after.deferredRetentionSkipsCountedFrom shouldBe reEnabledAt
        after.coherent() shouldBe after
    }

    "apagarlas a mano no deja la marca de la app y no mueve el «cuenta desde»" {
        val countedFrom = Instant.ofEpochMilli(1_700_000_000_000)
        val off = UserPreferences(deferredRetentionSkipsCountedFrom = countedFrom)
            .withDeferredRetentionProbes(enabled = false, at = Instant.ofEpochMilli(1_800_000_000_000))
        off.deferredRetentionEnabled shouldBe false
        off.deferredRetentionAutoDisabledAt shouldBe null
        off.deferredRetentionSkipsCountedFrom shouldBe countedFrom
    }
})
