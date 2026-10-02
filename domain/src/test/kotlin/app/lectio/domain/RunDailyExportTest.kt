package app.lectio.domain

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * La copia diaria de punta a punta: decidir, escribir y anotar (docs/03 §5.1 punto 2, docs/10 §24c).
 *
 * Lo que se vigila, y **qué se rompería** si el código estuviera mal:
 * - **Que la marca se anote solo cuando hay copia.** Si se anotara al intentarlo, un fallo dejaría el
 *   día por copiado y se perdería un día entero de datos creyéndolo a salvo. Hay un caso por cada
 *   resultado que no es copia: el fallo, y el Android en el que no se puede escribir.
 * - **Que lo anotado sea el instante de la copia y no el del reloj de la decisión.** Si se anotara
 *   `now`, la marca de una copia que ya estaba diría «copiada ahora mismo», que es una fecha que nadie
 *   midió (docs/00 P1).
 * - **Que el día del nombre del fichero sea el mismo día local que decidió que tocaba.** Con dos zonas
 *   distintas, la copia del 26 podría llamarse «25» y sobrescribir la del día anterior... o convivir con
 *   ella creyendo que son de días distintos.
 * - **Que lo que se escribe sea el volcado completo** y no el CSV de sesiones: es el fichero de
 *   restaurar (docs/03 §5).
 * - **Que no se escriba mientras una pantalla presenta** (docs/02 §2.3, contrato de [PresentationGate]):
 *   el volcado lee las dos bases enteras y escribe megabytes, y lo que le quite a una línea temporal
 *   medida se anotaría como un fallo de timing. Y que si no toca copiar, no se espere a nadie.
 *
 * Cada caso construye su propia [PresentationGate]: la del proceso no se comparte entre tests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RunDailyExportTest : StringSpec({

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

    class FakeExporter : DataExporter {
        val formats = mutableListOf<ExportFormat>()
        override suspend fun writeTo(
            out: OutputStream,
            format: ExportFormat,
        ) {
            formats += format
            out.write("volcado".toByteArray())
        }
    }

    class FakeBackups(private val outcome: (LocalDate) -> DailyBackupOutcome) : DailyBackupStore {
        override val folder = "Documents/Lectio"
        var days = mutableListOf<LocalDate>()
        var bytes = 0
        override suspend fun write(
            day: LocalDate,
            body: suspend (OutputStream) -> Unit,
        ): DailyBackupOutcome {
            days += day
            body(
                object : OutputStream() {
                    override fun write(b: Int) {
                        bytes++
                    }
                },
            )
            return outcome(day)
        }
    }

    fun written(day: LocalDate) = DailyBackupOutcome.Written(
        displayName = DailyBackupStore.fileNameFor(day),
        completedAt = Instant.parse("2026-09-25T20:00:05Z"),
        bytes = 7,
    )

    "si no hay nada que copiar, no se escribe nada y no se anota nada" {
        val state = FakeState()
        val backups = FakeBackups(::written)

        val export = RunDailyExport(state, FakeExporter(), backups, madrid, PresentationGate())
        val report = export(Instant.parse("2026-09-25T20:00:00Z"))

        report shouldBe DailyExportReport.NotNeeded(DailyExportDecision.NothingToExport)
        backups.days shouldBe emptyList<LocalDate>()
        state.recorded.shouldBeNull()
    }

    "cuando toca, se escribe el volcado completo y la marca es la del resultado, no el reloj" {
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))
        val exporter = FakeExporter()
        val backups = FakeBackups(::written)

        val export = RunDailyExport(state, exporter, backups, madrid, PresentationGate())
        val report = export(Instant.parse("2026-09-25T20:00:00Z"))

        report shouldBe DailyExportReport.Attempted(written(LocalDate.of(2026, 9, 25)))
        exporter.formats shouldBe listOf(ExportFormat.FULL_JSON)
        withClue("los bytes del exportador llegan al fichero: el cuerpo se ejecuta de verdad") {
            backups.bytes shouldBe "volcado".toByteArray().size
        }
        withClue("20:00:05, el instante de la copia, y no las 20:00:00 con que se decidió") {
            state.recorded shouldBe Instant.parse("2026-09-25T20:00:05Z")
        }
    }

    "una copia que falla no se anota: la siguiente pasada vuelve a ver que toca" {
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))
        val backups = FakeBackups { DailyBackupOutcome.Failed(DailyBackupStore.fileNameFor(it), "sin sitio") }

        val export = RunDailyExport(state, FakeExporter(), backups, madrid, PresentationGate())
        val report = export(Instant.parse("2026-09-25T20:00:00Z"))

        report shouldBe DailyExportReport.Attempted(
            DailyBackupOutcome.Failed("lectio-full-2026-09-25.json", "sin sitio"),
        )
        withClue("anotarlo dejaría el día por copiado y se perdería un día entero de datos") {
            state.recorded.shouldBeNull()
        }
    }

    "en un Android sin copia diaria tampoco se anota nada" {
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))
        val backups = FakeBackups { DailyBackupOutcome.NotSupported(apiLevel = 27, requiredApiLevel = 29) }

        val export = RunDailyExport(state, FakeExporter(), backups, madrid, PresentationGate())
        val report = export(Instant.parse("2026-09-25T20:00:00Z"))

        report shouldBe DailyExportReport.Attempted(DailyBackupOutcome.NotSupported(27, 29))
        withClue("y se puede contar en Ajustes: no es un fallo, es que en este móvil no hay copia") {
            state.recorded.shouldBeNull()
        }
    }

    "un fichero de hoy que ya estaba cuenta como copia, con su propia fecha" {
        val estaManana = Instant.parse("2026-09-25T07:30:00Z")
        val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))
        val backups = FakeBackups { DailyBackupOutcome.AlreadyThere(DailyBackupStore.fileNameFor(it), estaManana) }

        val export = RunDailyExport(state, FakeExporter(), backups, madrid, PresentationGate())
        export(Instant.parse("2026-09-25T20:00:00Z"))

        withClue("la fecha del fichero, no la de ahora: «copiado ahora mismo» sería inventado") {
            state.recorded shouldBe estaManana
        }
    }

    "el día del nombre es el día local, el mismo con el que se decidió que tocaba" {
        // 22:30 UTC del 25 son las 00:30 del 26 en Madrid: para el lector, hoy es el 26.
        val state = FakeState(
            activity = Instant.parse("2026-09-25T22:00:00Z"),
            lastExport = Instant.parse("2026-09-25T21:30:00Z"),
        )
        val backups = FakeBackups(::written)

        val export = RunDailyExport(state, FakeExporter(), backups, madrid, PresentationGate())
        export(Instant.parse("2026-09-25T22:30:00Z"))

        backups.days shouldBe listOf(LocalDate.of(2026, 9, 26))
    }

    "con la puerta ocupada no escribe hasta que se libera, y entonces escribe y anota" {
        runTest {
            val gate = PresentationGate()
            val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))
            val exporter = FakeExporter()
            val backups = FakeBackups(::written)
            gate.enter()

            val runExport = RunDailyExport(state, exporter, backups, madrid, gate)
            val run = async { runExport(Instant.parse("2026-09-25T20:00:00Z")) }
            runCurrent()

            withClue("con una pantalla presentando no se vuelca nada ni se anota nada") {
                run.isActive shouldBe true
                backups.days shouldBe emptyList<LocalDate>()
                exporter.formats shouldBe emptyList<ExportFormat>()
                state.recorded.shouldBeNull()
            }

            gate.exit()
            runCurrent()

            run.await() shouldBe DailyExportReport.Attempted(written(LocalDate.of(2026, 9, 25)))
            backups.days shouldBe listOf(LocalDate.of(2026, 9, 25))
            exporter.formats shouldBe listOf(ExportFormat.FULL_JSON)
            state.recorded shouldBe Instant.parse("2026-09-25T20:00:05Z")
        }
    }

    "si no toca copiar, no espera a la puerta aunque esté ocupada" {
        runTest {
            val gate = PresentationGate()
            gate.enter()
            val hoy = Instant.parse("2026-09-25T06:00:00Z")
            val nothing = FakeState()
            val alreadyToday = FakeState(activity = Instant.parse("2026-09-25T07:00:00Z"), lastExport = hoy)
            val backups = FakeBackups(::written)

            val emptyExport = RunDailyExport(nothing, FakeExporter(), backups, madrid, gate)
            val empty = async { emptyExport(Instant.parse("2026-09-25T20:00:00Z")) }
            val todayExport = RunDailyExport(alreadyToday, FakeExporter(), backups, madrid, gate)
            val today = async { todayExport(Instant.parse("2026-09-25T20:00:00Z")) }
            runCurrent()

            withClue("decidir no toca la puerta: la respuesta llega con la pantalla todavía presentando") {
                empty.isCompleted shouldBe true
                today.isCompleted shouldBe true
            }
            empty.await() shouldBe DailyExportReport.NotNeeded(DailyExportDecision.NothingToExport)
            today.await() shouldBe DailyExportReport.NotNeeded(DailyExportDecision.AlreadyToday(hoy))
            backups.days shouldBe emptyList<LocalDate>()
        }
    }

    "si el trabajo se cancela mientras espera a la puerta, no escribe ni anota: mañana vuelve a tocar" {
        runTest {
            val gate = PresentationGate()
            val state = FakeState(activity = Instant.parse("2026-09-25T17:00:00Z"))
            val backups = FakeBackups(::written)
            gate.enter()

            val runExport = RunDailyExport(state, FakeExporter(), backups, madrid, gate)
            val run = async { runExport(Instant.parse("2026-09-25T20:00:00Z")) }
            runCurrent()
            run.cancel()
            gate.exit()
            runCurrent()

            run.isCancelled shouldBe true
            backups.days shouldBe emptyList<LocalDate>()
            withClue("una marca aquí daría el día por copiado sin copia") {
                state.recorded.shouldBeNull()
            }
        }
    }
})
