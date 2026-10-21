package app.lectio.engine.strength

import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.session
import app.lectio.engine.strength.StrengthFixtures.set
import app.lectio.engine.strength.StrengthFixtures.weight
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * El panel como propiedades (G766): las sesiones del PC de pega no cambian nada; una sesión sale en un ejercicio si
 * tiene una serie suya con el ejercicio sabido, cuente o no; y las provisionales no cambian la mejor serie, el 1RM, el
 * descanso ni la duración, y en el tonelaje dicen siempre «incompleto».
 */
class StrengthPanelProperties : StringSpec({
    val now = Instant.parse("2026-10-17T12:00:00Z")
    val zone = ZoneId.of("Europe/Madrid")

    // Unas sesiones cualquiera en las ocho semanas: definitivas o provisionales, alguna del PC de pega, cada una con
    // series de cualquier ejercicio y origen, también sin confirmar y sin medir; y unos pesos corporales alrededor.
    val cases = arbitrary { rs ->
        val sessions = List(rs.random.nextInt(0, 7)) { index ->
            val id = "s$index"
            var cursor = 0L
            val sets = List(rs.random.nextInt(0, 7)) { order ->
                val origin = LoadOrigin.entries.random(rs.random)
                val measured = origin != LoadOrigin.UNMEASURED && origin != LoadOrigin.BODY_WEIGHT
                val start = cursor + rs.random.nextLong(0, 300 * SECOND)
                cursor = start + rs.random.nextLong(0, 60 * SECOND)
                set(
                    orderIndex = order,
                    exercise = (StrengthExercise.entries + listOf(null)).random(rs.random),
                    repCount = rs.random.nextInt(0, 15),
                    loadKg = if (measured) rs.random.nextInt(80, 481) / 4.0 else null,
                    loadOrigin = origin,
                    exerciseOrigin = FieldOrigin.entries.random(rs.random),
                    repCountOrigin = FieldOrigin.entries.random(rs.random),
                    startMicros = start,
                    endMicros = cursor,
                    sessionId = id,
                )
            }
            val record = session(
                id = id,
                registryState = StrengthRegistryState.entries.random(rs.random),
                startedAt = now.minus(Duration.ofHours(rs.random.nextLong(0, 8 * 7 * 24))),
                analyzerId = if (rs.random.nextInt(4) == 0) "replay/guion" else "detector",
            )
            SessionRecords(record, sets, emptyList())
        }
        val weights = List(rs.random.nextInt(0, 4)) { index ->
            weight(
                "p$index",
                now.minus(Duration.ofDays(rs.random.nextLong(-3, 60))),
                kg = rs.random.nextInt(240, 360) / 4.0,
            )
        }
        sessions to weights
    }

    "las sesiones del PC de pega no cambian nada" {
        checkAll(cases) { (sessions, weights) ->
            val withoutReplay = sessions.filterNot { it.session.analyzerId?.startsWith("replay/") == true }
            StrengthPanel.of(sessions, weights, zone, now, 8) shouldBe
                StrengthPanel.of(withoutReplay, weights, zone, now, 8)
        }
    }

    "una sesión sale en un ejercicio si y solo si tiene una serie suya con el ejercicio sabido" {
        // Cuente o no: una dudosa no desaparece del panel, sale como «incompleta». Y como sale, tiene una serie que
        // podía contar, así que su tonelaje es completo o incompleto, nunca «sin series» ni «sin analizar».
        checkAll(cases) { (sessions, weights) ->
            val panel = StrengthPanel.of(sessions, weights, zone, now, 8)
            val inPeriod = sessions
                .filter { it.session.analyzerId?.startsWith("replay/") != true }
                .filter { it.session.startedAt in panel.from..panel.until }
                .sortedBy { it.session.startedAt }
            for (exercise in StrengthExercise.entries) {
                val known = inPeriod.filter { records ->
                    records.sets.any { it.exercise == exercise && it.exerciseOrigin != FieldOrigin.UNCONFIRMED }
                }
                panel[exercise].tonnageBySession.map { it.sessionId } shouldBe known.map { it.session.id }
                panel[exercise].tonnageBySession.forEach { row ->
                    (row.tonnage is Tonnage.Complete || row.tonnage is Tonnage.Incomplete) shouldBe true
                }
            }
        }
    }

    "las provisionales solo están en el tonelaje, y siempre incompletas" {
        checkAll(cases) { (sessions, weights) ->
            val all = StrengthPanel.of(sessions, weights, zone, now, 8)
            val definitiveOnly = StrengthPanel.of(
                sessions.filter { it.session.registryState == StrengthRegistryState.DEFINITIVE },
                weights,
                zone,
                now,
                8,
            )
            all.definitiveSessions shouldBe definitiveOnly.definitiveSessions
            for (exercise in StrengthExercise.entries) {
                val panel = all[exercise]
                val reference = definitiveOnly[exercise]
                panel.copy(tonnageBySession = reference.tonnageBySession) shouldBe reference
                panel.tonnageBySession.filterNot {
                    it.definitive
                }.forEach { it.tonnage.shouldBeInstanceOf<Tonnage.Incomplete>() }
                panel.tonnageBySession.filter { it.definitive } shouldBe reference.tonnageBySession
            }
        }
    }
})
