package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import io.kotest.matchers.collections.shouldContainExactly
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las preguntas (docs/03 §2.5), y sobre todo **en qué orden** se sirven los conjuntos.
 *
 * No es SQL por SQL: es la regla de oro de docs/06 §1. Un fichero del corpus puede llegar revisado,
 * y entonces de una misma variante hay dos conjuntos sin responder —la revisión entra como conjunto
 * nuevo y la anterior se queda, porque a ella apuntan sus respuestas (docs/06 §2.2)—. Servir la
 * vieja mediría una línea base con los ítems que la revisión venía a corregir.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class QuestionDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.questionDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun deDosRevisionesSinResponderDeLaMismaVarianteSeSirveLaMasReciente() = runTest {
        dao.upsert(questionSet("a-r1", variant = "A", createdAt = 1_000), questions("a-r1"))
        dao.upsert(questionSet("a-r2", variant = "A", createdAt = 2_000), questions("a-r2"))
        dao.upsert(questionSet("b-r1", variant = "B", createdAt = 1_000), questions("b-r1"))

        // La variante manda primero —se agota la A antes de pasar a la B— y dentro de ella, la
        // revisión más reciente, que es la que corrigió a la otra.
        dao.findUnused(SEGMENT_HASH, QualityTier.A).map { it.id } shouldContainExactly
            listOf("a-r2", "a-r1", "b-r1")
    }

    @Test
    fun unConjuntoConUnaSolaRespuestaSaleDeLaLista() = runTest {
        dao.upsert(questionSet("a-r1", variant = "A", createdAt = 1_000), questions("a-r1"))
        dao.upsert(questionSet("a-r2", variant = "A", createdAt = 2_000), questions("a-r2"))
        db.answerDao().insertAnswers(listOf(answerTo("a-r2#0")))

        // Una sola respuesta lo gasta: el lector recuerda la pregunta, no el texto (docs/06 §1).
        dao.findUnused(SEGMENT_HASH, QualityTier.A).map { it.id } shouldContainExactly listOf("a-r1")
    }

    @Test
    fun laConsultaDeLaReglaDeOroNoSirveUnBorradorAunqueSeaElMasReciente() = runTest {
        dao.upsert(questionSet("a-firmada", createdAt = 1_000), questions("a-firmada"))
        dao.upsert(questionSet("a-borrador", createdAt = 9_000, tier = QualityTier.B), questions("a-borrador"))

        // La regla 8 de CLAUDE.md: una línea base no admite otra cosa que calidad A, por reciente
        // que sea el borrador.
        dao.findUnused(SEGMENT_HASH, QualityTier.A).map { it.id } shouldContainExactly listOf("a-firmada")
    }

    @Test
    fun losConjuntosDeUnSegmentoSalenDeMasAMenosCalidadYDentroElMasReciente() = runTest {
        dao.upsert(questionSet("b1", createdAt = 1_000, tier = QualityTier.B), questions("b1"))
        dao.upsert(questionSet("b2", createdAt = 3_000, tier = QualityTier.B), questions("b2"))
        dao.upsert(questionSet("a1", createdAt = 2_000), questions("a1"))

        dao.setsForSegment(SEGMENT_HASH).map { it.id } shouldContainExactly listOf("a1", "b2", "b1")
    }
}

/** El segmento sobre el que se pregunta en todos los casos; el texto entero de un fichero curado. */
private const val SEGMENT_HASH = "hash-1"

private fun questionSet(
    id: String,
    variant: String = "A",
    createdAt: Long = 1_000,
    tier: QualityTier = QualityTier.A,
) = QuestionSetEntity(
    id = id,
    segmentId = "seg-1",
    segmentHash = SEGMENT_HASH,
    // El literal y no `GeneratorIds.CURATED`: `:core:database` no depende de `:qgen:api`.
    generatorId = "CURATED",
    generatorVersion = "1.1",
    qualityTier = tier,
    variant = variant,
    createdAt = Instant.ofEpochMilli(createdAt),
    language = "es",
)

/** Un ítem por conjunto: lo que se prueba aquí es el orden de los conjuntos, no su contenido. */
private fun questions(setId: String) = listOf(
    QuestionEntity(
        id = "$setId#0",
        questionSetId = setId,
        orderIndex = 0,
        type = QuestionType.LITERAL,
        stem = "¿Cuántas pleamares hay en poco más de veinticuatro horas?",
        options = listOf("Dos", "Una", "Cuatro", "Ninguna"),
        correctIndex = 0,
        optionCount = 4,
        sourceCharStart = null,
        sourceCharEnd = null,
        isTrap = false,
        discriminationHint = null,
    ),
)

private fun answerTo(questionId: String) = AnswerEntity(
    sessionId = "ses-1",
    blockId = "blk-1",
    questionId = questionId,
    selectedIndex = 0,
    isCorrect = true,
    responseMillis = 3_000,
    confidence = null,
    delayBucket = DelayBucket.IMMEDIATE,
    // El paso 0 es el espejo de una sesión de un solo texto (v7), y `answeredAt` va con instante y
    // no a null: esta respuesta se acaba de escribir, y null significaría «es anterior a la v7».
    stepIndex = 0,
    answeredAt = Instant.ofEpochMilli(5_000),
)
