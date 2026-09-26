package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.TransferTestEntity
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las pruebas de transferencia (v10, docs/08 §4): una por prueba y por paso de lectura, anotada una
 * sola vez, y la anterior del mismo número se encuentra por la fecha de su sesión.
 *
 * Lo que de verdad prueba cada caso: que la tabla no pueda guardar dos veces la misma prueba —sería un
 * punto duplicado en la serie de §4.3—, que `latestOf` sirva la referencia con la que se equipara la
 * prueba siguiente (§4.2) y que un [TransferTestEntity.matched] nulo se lea como nulo, porque «no había
 * con qué equiparar» no es un veredicto negativo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TransferDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.transferDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun sinPruebasNoHayNingunaYEsoNoEsQueElEntrenamientoNoTransfiera() = runTest {
        dao.of("s1").shouldBeEmpty()
        dao.latestOf(TEXTO_CONVENCIONAL).shouldBeNull()
        dao.observeAll().first().shouldBeEmpty()
        dao.allForExport().shouldBeEmpty()
    }

    @Test
    fun lasPruebasDeUnaSesionSeLeenEnElOrdenDeSusPasos() = runTest {
        // Una sesión con plan puede llevar más de una prueba, cada una en su paso de lectura.
        dao.insert(transferTest("tarde", stepIndex = 7, probe = 1))
        dao.insert(transferTest("pronto", stepIndex = 2, probe = TEXTO_CONVENCIONAL))
        dao.insert(transferTest("de-otra", sessionId = "s2", stepIndex = 0, probe = 1))

        dao.of("s1").map { it.id } shouldContainExactly listOf("pronto", "tarde")
        dao.of("s1").first() shouldBe transferTest("pronto", stepIndex = 2, probe = TEXTO_CONVENCIONAL)
        dao.observeAll().first().size shouldBe 3
    }

    @Test
    fun dosPruebasEnElMismoPasoAbortan() = runTest {
        // Un paso de lectura es una prueba y solo una: escribirla dos veces —la app muere entre anotar y
        // seguir— duplicaría un punto de la serie de docs/08 §4.3.
        dao.insert(transferTest("primera", stepIndex = 3))

        shouldThrow<SQLiteConstraintException> { dao.insert(transferTest("segunda", stepIndex = 3)) }

        withClue("y la que se queda es la primera, con la equiparación de aquel día") {
            dao.of("s1").map { it.id } shouldContainExactly listOf("primera")
        }
    }

    @Test
    fun laMasRecienteDeUnNumeroSaleDeLaFechaDeSuSesionYNoDelId() = runTest {
        // La tabla no guarda fecha: la de la prueba es la de su sesión. Los ids y el orden de inserción
        // apuntan a otras filas a propósito —«a» es la primera por id, «z» la última, y la esperada se
        // inserta en medio—, así que solo la fecha de la sesión da la respuesta correcta.
        sesion("vieja", EN_ENERO)
        sesion("nueva", EN_MAYO)
        sesion("media", EN_MARZO)
        dao.insert(transferTest("a-en-la-vieja", sessionId = "vieja"))
        dao.insert(transferTest("m-en-la-nueva", sessionId = "nueva"))
        dao.insert(transferTest("z-en-la-media", sessionId = "media"))

        dao.latestOf(TEXTO_CONVENCIONAL)?.id shouldBe "m-en-la-nueva"

        withClue("dentro de una sesión desempata el paso: dos pruebas del mismo número son dos pasos") {
            dao.insert(transferTest("b-en-la-nueva", sessionId = "nueva", stepIndex = 7))
            dao.latestOf(TEXTO_CONVENCIONAL)?.id shouldBe "b-en-la-nueva"
        }
        withClue("y una prueba solo es comparable con las de su número: la 2 con la 1 serían dos formatos") {
            dao.insert(transferTest("la-uno", sessionId = "nueva", stepIndex = 3, probe = 1))
            dao.latestOf(1)?.id shouldBe "la-uno"
            dao.latestOf(4).shouldBeNull()
        }
    }

    @Test
    fun unaPruebaCuyaSesionNoEstaEnLaBaseNoPuedeSerLaMasReciente() = runTest {
        // El JOIN es interno a propósito: sin su sesión no hay fecha con la que ordenarse. No debería
        // pasar —quien restaura escribe las sesiones antes—, y si pasa es mejor que no salga que que
        // salga en cualquier posición.
        sesion("vieja", EN_ENERO)
        dao.insert(transferTest("con-sesion", sessionId = "vieja"))
        dao.insert(transferTest("huerfana", sessionId = "no-esta"))

        dao.latestOf(TEXTO_CONVENCIONAL)?.id shouldBe "con-sesion"
        withClue("pero no se pierde: el volcado la lleva igual") {
            dao.allForExport().map { it.id } shouldContainExactly listOf("con-sesion", "huerfana")
        }
    }

    @Test
    fun matchedNuloSeLeeComoNuloYNoComoFalse() = runTest {
        // Null es «no había con qué equiparar» —la primera prueba de ese número—, y un false diría que la
        // equiparación falló cuando lo que pasa es que no tocaba.
        dao.insert(transferTest("primera-de-su-numero", matched = null))
        dao.insert(transferTest("mas-debil", stepIndex = 1, matched = false))

        val primera = dao.of("s1").first()
        primera.matched.shouldBeNull()
        primera.referenceSegmentId.shouldBeNull()
        primera.difficultyDelta.shouldBeNull()
        primera.lengthRatio.shouldBeNull()
        withClue("y un false sí trae su comparación: la prueba vale, y es la comparación la que es débil") {
            val debil = dao.of("s1")[1]
            debil.matched shouldBe false
            debil.difficultyDelta shouldBe 0.02
        }
    }

    @Test
    fun elVolcadoLoLlevaTodoYLaRestauracionNoPisaLoQueYaEstaba() = runTest {
        // Regla 3: una fila que vuelve de una copia no es más reciente que la que hay, es más vieja.
        dao.insert(transferTest("la-de-aqui", probe = 1))

        val escritas = dao.restoreTests(
            listOf(
                transferTest("la-de-aqui", probe = 1).copy(matched = false, difficultyDelta = 9.9),
                transferTest("la-de-la-copia", stepIndex = 4, probe = TEXTO_CONVENCIONAL),
            ),
        )

        escritas.count { it == IGNORADA } shouldBe 1
        dao.allForExport().map { it.id } shouldContainExactly listOf("la-de-aqui", "la-de-la-copia")
        dao.of("s1").first().matched shouldBe true
        dao.of("s1").first().difficultyDelta shouldBe 0.02
    }

    /** Una sesión con su paso 0, como la escribe el repositorio: es quien fecha las pruebas de la sesión. */
    private suspend fun sesion(
        id: String,
        startedAt: Instant,
    ) = db.sessionDao().insertReading(sessionEntity(id = id, startedAt = startedAt))

    /**
     * Una prueba de transferencia. Sin [matched] explícito, una equiparada dentro de las tolerancias de
     * docs/08 §4.2; con `matched = null`, la primera de su número, que no tiene con qué compararse y por
     * eso va sin referencia y sin las dos diferencias.
     */
    private fun transferTest(
        id: String,
        sessionId: String = "s1",
        stepIndex: Int = 0,
        probe: Int = TEXTO_CONVENCIONAL,
        matched: Boolean? = true,
    ) = TransferTestEntity(
        id = id,
        sessionId = sessionId,
        stepIndex = stepIndex,
        probe = probe,
        textId = "div-002",
        segmentId = "div-002-chunk-0",
        referenceSegmentId = matched?.let { "div-004-chunk-0" },
        difficultyDelta = matched?.let { 0.02 },
        lengthRatio = matched?.let { 1.04 },
        matched = matched,
    )

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        /** La prueba 2 de docs/08 §4.1, «el juez del proyecto». */
        const val TEXTO_CONVENCIONAL = 2

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
        val EN_MAYO: Instant = Instant.parse("2026-05-20T09:00:00Z")
    }
}
