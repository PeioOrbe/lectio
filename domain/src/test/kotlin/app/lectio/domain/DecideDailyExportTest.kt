package app.lectio.domain

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.ZoneId

/**
 * La copia automática diaria de `lectio-full.json` (docs/10 §24c, docs/03 §5.1).
 *
 * Lo que se vigila: que un día con actividad acabe copiado. Es una copia de seguridad, y el fallo
 * caro no es copiar de más, es creer que algo está a salvo cuando no lo está.
 */
class DecideDailyExportTest : StringSpec({

    val madrid = ZoneId.of("Europe/Madrid")

    class FakeState(
        private val activity: Instant? = null,
        private val lastExport: Instant? = null,
    ) : ExportStateStore {
        var recorded: Instant? = null
        override suspend fun lastActivityAt(): Instant? = activity
        override suspend fun lastSuccessfulExportAt(): Instant? = lastExport
        override suspend fun recordSuccessfulExport(at: Instant) {
            recorded = at
        }
    }

    fun decide(state: FakeState) = DecideDailyExport(state, madrid)

    "con datos y sin ninguna copia previa, toca" {
        val state = FakeState(activity = Instant.parse("2026-09-24T18:00:00Z"))

        decide(state)(Instant.parse("2026-09-24T22:00:00Z")) shouldBe DailyExportDecision.Export
    }

    "con la app recién instalada no hay nada que copiar, y se dice así" {
        // No es lo mismo que «no hay nada nuevo»: no ha habido nunca nada.
        decide(FakeState())(Instant.parse("2026-09-24T22:00:00Z")) shouldBe DailyExportDecision.NothingToExport
    }

    "un día con actividad acaba copiado aunque no hayan pasado 24 h desde la copia anterior" {
        // ESTE es el motivo de que «diaria» sea por día del calendario y no por 24 h rodantes.
        // Entrenar a las 21:00 y al día siguiente a las 19:00 dejaría la segunda sesión sin copiar
        // hasta un tercer día, porque de 21:00 a 19:00 no van 24 horas.
        val state = FakeState(
            activity = Instant.parse("2026-09-25T17:00:00Z"), // 19:00 en Madrid, día 25
            lastExport = Instant.parse("2026-09-24T19:30:00Z"), // 21:30 en Madrid, día 24
        )

        val decision = decide(state)(Instant.parse("2026-09-25T17:05:00Z"))

        decision shouldBe DailyExportDecision.Export
    }

    "si hoy ya se copió, no se copia otra vez" {
        val ayerTarde = Instant.parse("2026-09-25T06:00:00Z")
        val state = FakeState(activity = Instant.parse("2026-09-25T07:00:00Z"), lastExport = ayerTarde)

        val decision = decide(state)(Instant.parse("2026-09-25T20:00:00Z"))

        decision shouldBe DailyExportDecision.AlreadyToday(ayerTarde)
    }

    "y el día es el local, no el UTC: para quien usa la app «hoy» es su día" {
        // 23:30 del día 25 en Madrid son las 21:30 UTC del 25; las 00:30 del 26 en Madrid son las
        // 22:30 UTC del 25. En UTC es el mismo día; para el lector, no, y le toca copia.
        val copiaDeAnoche = Instant.parse("2026-09-25T21:30:00Z")
        val state = FakeState(
            activity = Instant.parse("2026-09-25T22:00:00Z"),
            lastExport = copiaDeAnoche,
        )

        val decision = decide(state)(Instant.parse("2026-09-25T22:30:00Z"))

        withClue("ya es día 26 en Madrid, así que la copia de anoche no cuenta como la de hoy") {
            decision shouldBe DailyExportDecision.Export
        }
    }

    "sin nada nuevo desde la última copia no se copia, y el motivo es ese y no «ya se copió hoy»" {
        val anteayer = Instant.parse("2026-09-23T10:00:00Z")
        val state = FakeState(activity = Instant.parse("2026-09-23T09:00:00Z"), lastExport = anteayer)

        val decision = decide(state)(Instant.parse("2026-09-25T20:00:00Z"))

        decision shouldBe DailyExportDecision.NoNewActivity(anteayer)
    }

    "una copia que falla no se anota, y al día siguiente vuelve a tocar" {
        // La marca la pone quien escribe, DESPUÉS de que la escritura termine bien. Si se pusiera al
        // intentarlo, un fallo dejaría el día por copiado y se perdería un día entero de datos
        // creyendo que estaba a salvo.
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))

        decide(state)(Instant.parse("2026-09-25T20:00:00Z")) shouldBe DailyExportDecision.Export
        withClue("nadie ha anotado nada: la decisión no escribe") {
            state.recorded shouldBe null
        }
    }

    "una marca en un día posterior a hoy no frena la copia: toca" {
        // El reloj iba adelantado al copiar, o se cambió la fecha a mano: la marca dice día 28 y hoy es
        // el 25. Sin la rama de la marca futura, la actividad de hoy (anterior a la marca) daría «nada
        // nuevo» cada día hasta el 28, y la marca solo se reescribe al copiar (docs/03 §5.1).
        val delFuturo = Instant.parse("2026-09-28T10:00:00Z")
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"), lastExport = delFuturo)

        val decision = decide(state)(Instant.parse("2026-09-25T20:00:00Z"))

        withClue("un día con actividad acaba copiado: una marca de un día que no ha llegado no cuenta") {
            decision shouldBe DailyExportDecision.Export
        }
    }

    "una marca futura del mismo día local sigue siendo «hoy ya se copió»" {
        // 23:00 en Madrid del día 25 cuando son las 22:00: una hora por delante, pero el mismo día. El
        // orden de las ramas importa: AlreadyToday va antes que la marca futura.
        val dentroDeUnaHora = Instant.parse("2026-09-25T21:00:00Z")
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"), lastExport = dentroDeUnaHora)

        val decision = decide(state)(Instant.parse("2026-09-25T20:00:00Z"))

        decision shouldBe DailyExportDecision.AlreadyToday(dentroDeUnaHora)
    }
})
