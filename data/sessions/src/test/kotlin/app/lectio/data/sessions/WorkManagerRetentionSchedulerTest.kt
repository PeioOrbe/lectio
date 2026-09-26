package app.lectio.data.sessions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SettingsRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La cola de las sondas sobre WorkManager, con la cola **de verdad**
 * (`WorkManagerTestInitHelper`): lo que se mira es lo que WorkManager tiene encolado, no lo que le hemos
 * pedido.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **Un trabajo vivo por sonda, se programe una vez o cinco.** Es el contrato de `RetentionScheduler`:
 *    el cierre de una sesión se repite —la app puede morir entre escribir la fila y volver— y dos citas
 *    darían dos avisos por una sola lectura.
 *  - **Dos sondas de la misma lectura son dos trabajos.** Con el identificador de la **sesión** como
 *    nombre único, la cita de 7 días borraría la de 24 h y esa ventana no se mediría nunca.
 *  - **Sin hora de aviso no se encola nada, y se cancela lo que hubiera** (docs/10 §141b y §94b): quien
 *    quita la hora en Ajustes no quiere recibir el aviso que ya estaba puesto.
 *
 * Lo que aquí **no** se comprueba, porque no es de esta pieza: el instante del aviso, que es aritmética de
 * `RetentionAlertTime` y tiene su propio test sin Android.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WorkManagerRetentionSchedulerTest {
    private lateinit var context: Context
    private lateinit var work: WorkManager

    private val cita = Instant.parse("2026-09-25T18:00:00Z")
    private val reloj = Clock.fixed(cita.minusSeconds(86_400), ZoneOffset.UTC)

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        work = WorkManager.getInstance(context)
    }

    @Test
    fun programarDosVecesLaMismaSondaDejaUnaSolaCita() = runTest {
        val scheduler = scheduler(hora = 9)

        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)
        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)

        vivos("p1") shouldBe 1
    }

    @Test
    fun lasDosVentanasDeUnaLecturaSonDosCitas() = runTest {
        // El nombre único lleva el identificador de la sonda y no el de la sesión: si llevara el de la
        // sesión, esta segunda llamada borraría la primera.
        val scheduler = scheduler(hora = 9)

        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)
        scheduler.schedule("p2", DelayBucket.DAYS_7, cita.plusSeconds(6 * 86_400))

        vivos("p1") shouldBe 1
        vivos("p2") shouldBe 1
    }

    @Test
    fun sinHoraDeAvisoNoSeEncolaNada() = runTest {
        // El valor de fábrica (docs/10 §141b): la sonda espera a que el lector abra la app, y no hay
        // trabajo que la despierte. Encolarlo igual avisaría a la hora que tocara la cita, que puede ser
        // las cuatro de la mañana.
        val scheduler = scheduler(hora = null)

        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)

        vivos("p1") shouldBe 0
    }

    @Test
    fun quitarLaHoraDeAvisoCancelaLaCitaQueYaEstaba() = runTest {
        val ajustes = Ajustes(UserPreferences(deferredRetentionNotificationHour = 9))
        val scheduler = WorkManagerRetentionScheduler(context, ajustes, reloj) { ZoneId.of("Europe/Madrid") }
        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)
        withClue("la cita estaba puesta antes de quitar la hora") { vivos("p1") shouldBe 1 }

        ajustes.update { it.copy(deferredRetentionNotificationHour = null) }
        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)

        vivos("p1") shouldBe 0
    }

    @Test
    fun cancelarUnaSondaLaSacaDeLaCola() = runTest {
        val scheduler = scheduler(hora = 9)
        scheduler.schedule("p1", DelayBucket.HOURS_24, cita)

        scheduler.cancel("p1")

        vivos("p1") shouldBe 0
    }

    /**
     * Cuántas citas **vivas** hay para esa sonda. Se cuentan por estado y no por número de filas: un
     * reemplazo deja la anterior como `CANCELLED` hasta que WorkManager la poda, y lo que importa es que
     * solo una vaya a dispararse.
     */
    private fun vivos(probeId: String): Int =
        work.getWorkInfosForUniqueWork(WorkManagerRetentionScheduler.workNameOf(probeId))
            .get()
            .count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }

    private fun scheduler(hora: Int?) = WorkManagerRetentionScheduler(
        context = context,
        settings = Ajustes(UserPreferences(deferredRetentionNotificationHour = hora)),
        clock = reloj,
        zone = { ZoneId.of("Europe/Madrid") },
    )

    /** Los ajustes en memoria: de ellos solo se lee la hora del aviso. */
    private class Ajustes(inicial: UserPreferences) : SettingsRepository {
        private val estado = MutableStateFlow(inicial)

        override val preferences: Flow<UserPreferences> = estado

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
            estado.value = transform(estado.value)
        }
    }
}
