package app.lectio.data.export

import app.lectio.domain.RestoreNotice
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * Qué entra de la fuerza al restaurar (fase 12, docs/03 §7): todo lo de una sesión entra con ella y solo con ella,
 * lo que ya está se queda con lo suyo y se cuenta como ya presente, y lo que no tiene dónde colgar es huérfano.
 */
class StrengthRestorePlanTest : StringSpec({

    val completo = FullExport.strength()

    "sobre una base sin fuerza, una copia coherente entra entera y no hay nada que avisar" {
        val plan = StrengthRestorePlan.of(completo, existingSessionIds = emptySet())

        plan.write shouldBe completo
        plan.orphans shouldBe emptyMap()
        plan.alreadyPresent shouldBe emptyMap()
    }

    "una sesión que ya está conserva su pasada: lo de la copia para ella no se escribe y se cuenta como ya presente" {
        // Es el caso que tumbaría la restauración entera si entrara: otra pasada da otros ids de serie a la misma
        // sesión, así que la serie de la copia chocaría con el índice único y sus reps colgarían de una serie que no
        // se escribió —una clave ajena rota, que `OR IGNORE` no cubre—.
        val plan = StrengthRestorePlan.of(completo, existingSessionIds = setOf("fs1"))

        withClue("la sesión se planea igual: la salta el IGNORE y sale como saltada en el informe") {
            plan.write.sessions shouldBe completo.sessions
        }
        plan.write.sets.shouldBeEmpty()
        plan.write.reps.shouldBeEmpty()
        plan.write.doubts.shouldBeEmpty()
        plan.alreadyPresent shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        withClue("y no son huérfanas: no se ha perdido nada, su sesión está aquí con lo suyo") {
            plan.orphans shouldBe emptyMap()
        }
    }

    "lo que cuelga de una sesión que no está ni en la copia ni aquí es huérfano, rep a rep" {
        val sinSesion = completo.copy(sessions = emptyList())

        val plan = StrengthRestorePlan.of(sinSesion, existingSessionIds = emptySet())

        plan.write.sets.shouldBeEmpty()
        plan.write.reps.shouldBeEmpty()
        plan.write.doubts.shouldBeEmpty()
        plan.orphans shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
    }

    "una rep sin su serie en la copia es huérfana aunque su sesión entre" {
        val sinSerie = completo.copy(sets = emptyList())

        val plan = StrengthRestorePlan.of(sinSerie, existingSessionIds = emptySet())

        plan.write.reps.shouldBeEmpty()
        plan.orphans shouldBe mapOf(StrengthTables.REPS to 1)
        withClue("la sesión y su duda sí entran: no cuelgan de la serie") {
            plan.write.sessions shouldBe completo.sessions
            plan.write.doubts shouldBe completo.doubts
        }
    }

    "los pesos corporales entran enteros: no cuelgan de nada" {
        val plan = StrengthRestorePlan.of(
            StrengthExport(bodyWeights = completo.bodyWeights),
            existingSessionIds = setOf("fs1"),
        )

        plan.write.bodyWeights shouldBe completo.bodyWeights
    }

    "RestorePlan pasa las sesiones de fuerza que ya hay y suma sus recuentos a los avisos" {
        val plan = RestorePlan.of(
            ExportData(strength = completo),
            ExistingKeys(strengthSessionIds = setOf("fs1")),
            currentDevice = "Google Pixel 7",
        )

        plan.write.strength.sets.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single().byTable shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().shouldBeEmpty()
    }

    "unas sesiones de fuerza de otro dispositivo no avisan de un cambio de móvil en la lectura" {
        // El aviso acaba en una marca de discontinuidad de la LECTURA: sus series se cortan y se propone remedir la
        // línea base. Una sesión de fuerza grabada con la tableta no dice nada de la pantalla con que se leyó.
        val plan = RestorePlan.of(ExportData(strength = completo), ExistingKeys(), currentDevice = "Google Pixel 7")

        completo.sessions.single().deviceModel shouldBe "samsung SM-X620"
        plan.notices.filterIsInstance<RestoreNotice.DifferentDevice>().shouldBeEmpty()
    }
})
