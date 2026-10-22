package app.lectio.data.export

import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.domain.RestoreNotice
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * Qué entra de la fuerza al restaurar (fase 12, docs/03 §7): todo lo de una sesión entra con ella y solo con ella; de
 * una sesión que ya está no se escribe nada, y lo de la copia se cuenta fila a fila por su clave —ya presente si
 * también está aquí, «no escrito» si no—; y lo que no tiene dónde colgar es huérfano.
 */
class StrengthRestorePlanTest : StringSpec({

    val completo = FullExport.strength()

    // Lo que tendría esta base si ya tuviera la misma sesión con lo mismo que la copia: la sesión, su serie, su rep y
    // su duda.
    val todoAqui = StrengthKeys.of(completo)

    // Una base que tiene la sesión y nada de lo suyo.
    val soloLaSesion = StrengthKeys(sessionIds = setOf("fs1"))

    "sobre una base sin fuerza, una copia coherente entra entera y no hay nada que avisar" {
        val plan = StrengthRestorePlan.of(completo, StrengthKeys())

        plan.write shouldBe completo
        plan.orphans shouldBe emptyMap()
        plan.alreadyPresent shouldBe emptyMap()
        plan.notApplied shouldBe emptyMap()
        plan.notAppliedSessions shouldBe 0
    }

    "una sesión que ya está conserva su pasada: lo de la copia que también está aquí se cuenta como ya presente" {
        // Es el caso que tumbaría la restauración entera si entrara: otra pasada da otros ids de serie a la misma
        // sesión, así que la serie de la copia chocaría con el índice único y sus reps colgarían de una serie que no
        // se escribió —una clave ajena rota, que `OR IGNORE` no cubre—.
        val plan = StrengthRestorePlan.of(completo, todoAqui)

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
        withClue("y no son huérfanas ni «no escritas»: están aquí, con su sesión") {
            plan.orphans shouldBe emptyMap()
            plan.notApplied shouldBe emptyMap()
            plan.notAppliedSessions shouldBe 0
        }
    }

    "de una sesión que ya está, lo de la copia que aquí no está no se escribe y se cuenta aparte, no como ya presente" {
        // Antes todo lo de una sesión que ya estaba contaba como «ya estaban en la base», estuviera o no: la serie, la
        // rep y la duda de la copia no están aquí, y decir que ya estaban es falso. Siguen sin escribirse —de una
        // sesión que ya está se queda la versión de aquí—, pero se dicen como lo que son.
        val plan = StrengthRestorePlan.of(completo, soloLaSesion)

        plan.write.sets.shouldBeEmpty()
        plan.write.reps.shouldBeEmpty()
        plan.write.doubts.shouldBeEmpty()
        plan.alreadyPresent shouldBe emptyMap()
        plan.notApplied shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        plan.notAppliedSessions shouldBe 1
        plan.orphans shouldBe emptyMap()
    }

    "una corrección hecha después de la copia de aquí no se escribe: lo demás de esa sesión ya estaba, ella no" {
        // El escenario del hallazgo: aquí, la sesión del día 1; en la copia, la misma con una corrección del día 2, que
        // es una duda nueva que abrió el usuario. La serie, su rep y la duda del detector están en las dos.
        val correccion = completo.doubts.single().copy(
            id = "fd2",
            raisedBy = DoubtRaisedBy.USER,
            moment = DoubtMoment.END,
            confidence = null,
            detected = "5",
            answer = "4",
            outcome = DoubtOutcome.CORRECTED,
        )
        val copia = completo.copy(doubts = completo.doubts + correccion)

        val plan = StrengthRestorePlan.of(copia, todoAqui)

        plan.write.doubts.shouldBeEmpty()
        plan.alreadyPresent shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        plan.notApplied shouldBe mapOf(StrengthTables.DOUBTS to 1)
        plan.notAppliedSessions shouldBe 1
    }

    "otra pasada de la misma sesión: sus series y sus reps, con otros ids, no se escriben y se cuentan por sesión" {
        // Dos sesiones que ya están, cada una con una serie de otra pasada en la copia: dos sesiones, aunque las filas
        // se cuenten por tabla.
        val sesion = completo.sessions.single()
        val serie = completo.sets.single()
        val rep = completo.reps.single()
        val otra = sesion.copy(id = "fs2")
        val copia = completo.copy(
            sessions = listOf(sesion, otra),
            sets = listOf(serie.copy(id = "fset9"), serie.copy(id = "fset8", sessionId = "fs2")),
            reps = listOf(
                rep.copy(setId = "fset9"),
                rep.copy(setId = "fset8"),
                rep.copy(setId = "fset8", repIndex = 1),
            ),
            doubts = emptyList(),
        )
        val aqui = todoAqui.copy(sessionIds = setOf("fs1", "fs2"))

        val plan = StrengthRestorePlan.of(copia, aqui)

        plan.write.sets.shouldBeEmpty()
        plan.write.reps.shouldBeEmpty()
        plan.alreadyPresent shouldBe emptyMap()
        plan.notApplied shouldBe mapOf(StrengthTables.SETS to 2, StrengthTables.REPS to 3)
        plan.notAppliedSessions shouldBe 2
    }

    "una rep se reconoce por su serie y su orden: la misma serie con una rep más no es ya presente entera" {
        val rep = completo.reps.single()
        val copia = completo.copy(reps = listOf(rep, rep.copy(repIndex = 1)))

        val plan = StrengthRestorePlan.of(copia, todoAqui)

        plan.alreadyPresent shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        plan.notApplied shouldBe mapOf(StrengthTables.REPS to 1)
        plan.notAppliedSessions shouldBe 1
        withClue("la clave es la misma que arma quien lee la base") {
            todoAqui.repKeys shouldBe setOf(strengthRepKey(rep.setId, rep.repIndex))
        }
    }

    "lo que cuelga de una sesión que no está ni en la copia ni aquí es huérfano, rep a rep" {
        val sinSesion = completo.copy(sessions = emptyList())

        val plan = StrengthRestorePlan.of(sinSesion, StrengthKeys())

        plan.write.sets.shouldBeEmpty()
        plan.write.reps.shouldBeEmpty()
        plan.write.doubts.shouldBeEmpty()
        plan.orphans shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        plan.notApplied shouldBe emptyMap()
    }

    "una rep sin su serie en la copia es huérfana aunque su sesión entre" {
        val sinSerie = completo.copy(sets = emptyList())

        val plan = StrengthRestorePlan.of(sinSerie, StrengthKeys())

        plan.write.reps.shouldBeEmpty()
        plan.orphans shouldBe mapOf(StrengthTables.REPS to 1)
        withClue("la sesión y su duda sí entran: no cuelgan de la serie") {
            plan.write.sessions shouldBe completo.sessions
            plan.write.doubts shouldBe completo.doubts
        }
    }

    "los pesos corporales entran enteros: no cuelgan de nada" {
        val plan = StrengthRestorePlan.of(StrengthExport(bodyWeights = completo.bodyWeights), soloLaSesion)

        plan.write.bodyWeights shouldBe completo.bodyWeights
    }

    "RestorePlan pasa lo que la fuerza ya tiene y suma sus recuentos a los avisos" {
        val plan = RestorePlan.of(
            ExportData(strength = completo),
            ExistingKeys(strength = todoAqui),
            currentDevice = "Google Pixel 7",
        )

        plan.write.strength.sets.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single().byTable shouldBe mapOf(
            StrengthTables.SETS to 1,
            StrengthTables.REPS to 1,
            StrengthTables.DOUBTS to 1,
        )
        plan.notices.filterIsInstance<RestoreNotice.StrengthRowsNotApplied>().shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.Orphans>().shouldBeEmpty()
    }

    "RestorePlan dice lo que no escribe de una sesión que ya está con su propio aviso, y no como ya presente" {
        val plan = RestorePlan.of(
            ExportData(strength = completo),
            ExistingKeys(strength = soloLaSesion),
            currentDevice = "Google Pixel 7",
        )

        plan.write.strength.sets.shouldBeEmpty()
        plan.notices.filterIsInstance<RestoreNotice.StrengthRowsNotApplied>().single() shouldBe
            RestoreNotice.StrengthRowsNotApplied(
                sessions = 1,
                byTable = mapOf(
                    StrengthTables.SETS to 1,
                    StrengthTables.REPS to 1,
                    StrengthTables.DOUBTS to 1,
                ),
            )
        plan.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().shouldBeEmpty()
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
