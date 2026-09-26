package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.DeviceDiscontinuityEntity
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las marcas de cambio de dispositivo (v9, docs/10 §25d): se escriben una vez, se leen en orden y no
 * se pueden duplicar ni borrar.
 *
 * Lo que de verdad prueba cada caso: que una segunda marca en el mismo instante **no** añada una
 * segunda línea vertical al gráfico, y que la tabla vacía signifique «no se registró ningún cambio» y
 * no un cero de nada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DiscontinuityDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.discontinuityDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun sinRestauracionesNoHayNingunaMarcaYEsoSeDistingueDeUnCero() = runTest {
        dao.observeAll().first().shouldBeEmpty()
        dao.latest().shouldBeNull()
        dao.allForExport().shouldBeEmpty()
    }

    @Test
    fun unaMarcaSeGuardaConLosModelosDeLosDosLadosDelCorte() = runTest {
        dao.insert(marca(EN_ENERO, from = listOf("Pixel 6", "Pixel 7"), to = "Pixel 8")) shouldNotBe IGNORADA

        val leida = dao.observeAll().first().single()
        leida.detectedAt shouldBe EN_ENERO
        withClue("los modelos del volcado viajan enteros: pueden ser varios, y uno puede ser este mismo") {
            leida.fromDeviceModels shouldContainExactly listOf("Pixel 6", "Pixel 7")
        }
        leida.toDeviceModel shouldBe "Pixel 8"
    }

    @Test
    fun dosMarcasEnElMismoInstanteSonElMismoHechoYLaSegundaNoEscribe() = runTest {
        // La clave primaria es el instante, y eso es la idempotencia: sin esto, restaurar dos veces
        // seguidas dibujaría dos líneas verticales pegadas donde solo hubo un cambio de móvil.
        dao.insert(marca(EN_ENERO, from = listOf("Pixel 6"), to = "Pixel 8"))

        val segunda = dao.insert(marca(EN_ENERO, from = listOf("Otro"), to = "Pixel 8"))

        segunda shouldBe IGNORADA
        withClue("y la que se queda es la primera: una marca no se reescribe") {
            dao.observeAll().first().single().fromDeviceModels shouldContainExactly listOf("Pixel 6")
        }
    }

    @Test
    fun lasMarcasSeLeenDeLaMasAntiguaALaMasRecienteYLaUltimaEsLaUltima() = runTest {
        dao.insert(marca(EN_MARZO, from = listOf("Pixel 7"), to = "Pixel 8"))
        dao.insert(marca(EN_ENERO, from = listOf("Pixel 6"), to = "Pixel 7"))

        dao.observeAll().first().map { it.detectedAt } shouldContainExactly listOf(EN_ENERO, EN_MARZO)
        dao.allForExport().map { it.detectedAt } shouldContainExactly listOf(EN_ENERO, EN_MARZO)
        withClue("la última es la que decide si la línea base se midió en el otro dispositivo (§25d)") {
            dao.latest()?.detectedAt shouldBe EN_MARZO
        }
    }

    @Test
    fun restaurarMarcasDesdeUnaCopiaNoPisaLasQueYaEstan() = runTest {
        // Regla 3: una fila que vuelve de una copia no es más reciente que la que hay. El -1 de la que
        // ya estaba es de donde sale el recuento sin leer la tabla antes.
        dao.insert(marca(EN_ENERO, from = listOf("Pixel 6"), to = "Pixel 7"))

        val escritas = dao.restoreMarks(
            listOf(
                marca(EN_ENERO, from = listOf("Distinto"), to = "Pixel 7"),
                marca(EN_MARZO, from = listOf("Pixel 7"), to = "Pixel 8"),
            ),
        )

        escritas.count { it == IGNORADA } shouldBe 1
        dao.allForExport().map { it.detectedAt } shouldContainExactly listOf(EN_ENERO, EN_MARZO)
        dao.allForExport().first().fromDeviceModels shouldContainExactly listOf("Pixel 6")
    }

    private fun marca(
        at: Instant,
        from: List<String>,
        to: String,
    ) = DeviceDiscontinuityEntity(detectedAt = at, fromDeviceModels = from, toDeviceModel = to)

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
    }
}
