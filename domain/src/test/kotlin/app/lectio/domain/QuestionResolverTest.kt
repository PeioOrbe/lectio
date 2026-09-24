package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GenerationFailure
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSetCache
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * **La regla de oro** (docs/06 §1, `CLAUDE.md` regla 8): una línea base, una transferencia o un
 * experimento jamás usan preguntas generadas automáticamente.
 *
 * Es la clase con más consecuencias del proyecto entero. Si se equivoca, no falla nada visible:
 * las medidas salen, se guardan, y meses después los experimentos comparan condiciones medidas con
 * varas distintas. Por eso tiene un test por cada [Purpose], y no solo uno de los cuatro.
 */
class QuestionResolverTest : StringSpec({

    val segment = TextSegmentRecord(
        id = "seg-1",
        textId = "txt-1",
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        charEnd = 500,
        contentHash = "hash-1",
        wordCount = 400,
        syllableCount = 800,
        difficultyScore = 50.0,
        genreOverride = null,
        hasQuestionSet = false,
    )

    /** Un conjunto de [scoring] ítems que puntúan, sin trampa. */
    fun setOf(
        id: String,
        tier: QualityTier,
        scoring: Int = 1,
    ) = GeneratedQuestionSet(
        segmentHash = segment.contentHash,
        generatorId = id,
        generatorVersion = "v1",
        qualityTier = tier,
        language = "es",
        questions = List(scoring) { i ->
            GeneratedQuestion(
                type = QuestionType.LITERAL,
                stem = "¿Qué se dice del pozo en el fragmento? (${i + 1})",
                options = listOf("Sobresale", "Se hunde", "Se inclina", "Se oxida"),
                correctIndex = 0,
            )
        },
    )

    class FakeCurated(
        private val best: GeneratedQuestionSet? = null,
        private val unused: GeneratedQuestionSet? = null,
    ) : CuratedSource {
        /** Cuántas veces se pidió una variante **sin usar**: pedirla es el primer paso para gastarla. */
        var unusedCalls = 0
            private set

        override suspend fun find(segment: TextSegmentRecord) = best

        override suspend fun findUnused(segment: TextSegmentRecord): GeneratedQuestionSet? {
            unusedCalls++
            return unused
        }
    }

    class FakeGenerator(
        override val id: String,
        private val result: Result<GeneratedQuestionSet>,
    ) : QuestionGenerator {
        var calls = 0
            private set

        /** La última petición recibida: una sonda no puede pedir los ítems con la semilla de la lectura. */
        var lastSpec: QuestionSpec? = null
            private set

        override val version = "v1"
        override val qualityTier = QualityTier.C
        override val requiresNetwork = false
        override val requiresDownload = false

        override fun canHandle(
            text: String,
            language: String,
        ) = true

        override suspend fun generate(
            text: String,
            segment: TextSegmentRecord,
            spec: QuestionSpec,
        ): Result<GeneratedQuestionSet> {
            calls++
            lastSpec = spec
            return result
        }
    }

    class RecordingCache(private var stored: GeneratedQuestionSet? = null) : QuestionSetCache {
        var writes = 0
            private set

        override suspend fun find(segmentHash: String) = stored

        override suspend fun store(
            segmentHash: String,
            set: GeneratedQuestionSet,
        ) {
            stored = set
            writes++
        }
    }

    val spec = QuestionSpec(seed = 1L)
    val curatedA = setOf("CURATED", QualityTier.A)
    val localC = setOf("LOCAL_HEURISTIC", QualityTier.C)

    // --- Las tres medidas comparables ---------------------------------------------------------

    listOf(Purpose.BASELINE, Purpose.TRANSFER_TEST, Purpose.EXPERIMENT).forEach { purpose ->

        "$purpose usa la variante curada nunca usada, y solo esa" {
            val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
            val resolver = QuestionResolver(FakeCurated(best = curatedA, unused = curatedA), local, RecordingCache())

            resolver.forSegment("texto", segment, spec, purpose) shouldBe curatedA
            withClue("ni siquiera se le pregunta al generador local: la regla es de admisibilidad") {
                local.calls shouldBe 0
            }
        }

        "$purpose sin variantes sin usar devuelve null, y eso es «sin medir»" {
            // docs/06 §2.5 cuenta cuántas consume el uso real: agotarlas es un final previsto, no
            // una excusa para bajar de calidad. La sesión no se puede hacer **como medida**.
            val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
            val resolver = QuestionResolver(FakeCurated(best = curatedA, unused = null), local, RecordingCache())

            resolver.forSegment("texto", segment, spec, purpose).shouldBeNull()
            local.calls shouldBe 0
        }
    }

    // --- Entrenar -----------------------------------------------------------------------------

    "entrenando, el corpus va primero aunque el conjunto ya se haya usado" {
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(best = curatedA, unused = null), local, RecordingCache())

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe curatedA
        withClue("repetir un conjunto entrenando cuesta precisión, no validez") {
            local.calls shouldBe 0
        }
    }

    "y si el segmento no está en el corpus, lo que ya se generó para ese mismo contenido" {
        // guardado pidiendo los seis que se vuelven a pedir: el caso corriente
        val cached = setOf("LOCAL_HEURISTIC", QualityTier.C, scoring = spec.count)
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val cache = RecordingCache(stored = cached)
        val resolver = QuestionResolver(FakeCurated(), local, cache)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe cached
        withClue("volver a generar daría otras preguntas para el mismo texto") {
            local.calls shouldBe 0
        }
    }

    "un conjunto local guardado con menos ítems de los que se piden se vuelve a generar" {
        // fase 6: un trozo generado una vez pidiendo cuatro no puede dar cuatro a quien pide seis
        // para repartirlos 3 + 3 (docs/06 §7); la caché no sabe cuántos se pidieron
        val four = setOf("LOCAL_HEURISTIC", QualityTier.C, scoring = 4)
        val six = setOf("LOCAL_HEURISTIC", QualityTier.C, scoring = 6)
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(six))
        val cache = RecordingCache(stored = four)
        val resolver = QuestionResolver(FakeCurated(), local, cache)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe six
        local.calls shouldBe 1
        cache.writes shouldBe 1
        withClue("pedir cuatro al mismo trozo sí se sirve de lo guardado") {
            resolver.forSegment("texto", segment, spec.copy(count = 4), Purpose.TRAINING) shouldBe six
            local.calls shouldBe 1
        }
    }

    "pero lo del remoto vale tal cual aunque tenga menos: el trozo se envía una sola vez en la vida" {
        // docs/06 §4: la caché es también una promesa de privacidad, no solo un ahorro
        val remoteShort = setOf("REMOTE_LLM", QualityTier.B, scoring = 4)
        val remote = FakeGenerator("REMOTE_LLM", Result.success(setOf("REMOTE_LLM", QualityTier.B, scoring = 6)))
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache(stored = remoteShort), remote = remote)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe remoteShort
        remote.calls shouldBe 0
        local.calls shouldBe 0
    }

    "un conjunto local corto se vuelve a generar solo con el local: por eso el trozo no sale del dispositivo" {
        // docs/06 §4: con el remoto montado, pasar por la cadena entera le enviaría el trozo cada vez
        val four = setOf("LOCAL_HEURISTIC", QualityTier.C, scoring = 4)
        val six = setOf("LOCAL_HEURISTIC", QualityTier.C, scoring = 6)
        val remote = FakeGenerator("REMOTE_LLM", Result.success(setOf("REMOTE_LLM", QualityTier.B, scoring = 6)))
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(six))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache(stored = four), remote = remote)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe six
        remote.calls shouldBe 0
        local.calls shouldBe 1
    }

    "y si volver a generarlo falla, se queda con lo guardado: menos de los pedidos es mejor que «sin medir»" {
        // p. ej. otra versión del generador local, con una puerta más estricta, rechaza ahora el trozo
        val four = setOf("LOCAL_HEURISTIC", QualityTier.C, scoring = 4)
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.failure(GenerationFailure.NotEnoughItems(2, 6)))
        val onDevice = FakeGenerator("ONDEVICE_LLM", Result.success(setOf("ONDEVICE_LLM", QualityTier.D, scoring = 6)))
        val cache = RecordingCache(stored = four)
        val resolver = QuestionResolver(FakeCurated(), local, cache, onDevice = onDevice)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe four
        local.calls shouldBe 1
        onDevice.calls shouldBe 0
        cache.writes shouldBe 0
    }

    "el remoto va antes que el local, que es lo que dice el orden de calidad" {
        val remoteB = setOf("REMOTE_LLM", QualityTier.B)
        val remote = FakeGenerator("REMOTE_LLM", Result.success(remoteB))
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache(), remote = remote)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe remoteB
        local.calls shouldBe 0
    }

    "un generador que falla no corta la cadena: se pasa al siguiente" {
        // Es la razón de que la cadena use `Result` y no `?:`: un `Result` fallido no es null, así
        // que encadenarlos con elvis se quedaría con el primer fallo.
        val remote = FakeGenerator("REMOTE_LLM", Result.failure(GenerationFailure.Unavailable("sin red")))
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache(), remote = remote)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe localC
        remote.calls shouldBe 1
        local.calls shouldBe 1
    }

    "el del dispositivo va el último, por debajo del heurístico" {
        // docs/06 §1: es calidad D y solo se usa si el local no consigue ítems suficientes.
        // Mientras la evaluación de §5 no diga otra cosa (docs/10 §149), su sitio es este.
        val onDeviceD = setOf("ONDEVICE_LLM", QualityTier.D)
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.failure(GenerationFailure.NotEnoughItems(2, 6)))
        val onDevice = FakeGenerator("ONDEVICE_LLM", Result.success(onDeviceD))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache(), onDevice = onDevice)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe onDeviceD
    }

    "lo generado se cachea por el hash del segmento, no del texto" {
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val cache = RecordingCache()
        val resolver = QuestionResolver(FakeCurated(), local, cache)

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING)

        withClue("con el hash del texto entero devolvería las preguntas de otro capítulo") {
            cache.writes shouldBe 1
            cache.find(segment.contentHash) shouldBe localC
        }
    }

    "si no puede ninguno, null: el bloque sale «sin medir»" {
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.failure(GenerationFailure.NotEnoughItems(1, 6)))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache())

        resolver.forSegment("texto", segment, spec, Purpose.TRAINING).shouldBeNull()
    }

    // --- Sondar la retención ------------------------------------------------------------------

    "los propósitos que exigen corpus curado son exactamente las tres medidas comparables" {
        // La regla 8 de `CLAUDE.md` nombra tres, y el `when` de `forSegment` reparte por esos
        // mismos tres. Si alguien añade un propósito y se olvida de uno de los dos sitios, se ve
        // aquí y no meses después, en unas medidas tomadas con varas distintas.
        val comparable = listOf(Purpose.BASELINE, Purpose.TRANSFER_TEST, Purpose.EXPERIMENT)

        Purpose.entries.filter { it.requiresCurated } shouldBe comparable
    }

    "RETENTION no exige corpus curado: una sonda no es una medida comparable" {
        Purpose.RETENTION.requiresCurated shouldBe false
    }

    "una sonda sobre texto curado no se mide: la variante C no existe todavía" {
        // docs/06 §7 y §2.4: las dos variantes que trae el MVP se gastan en la prueba inmediata, y
        // repetir esas mismas preguntas a las 24 h mediría memoria de la prueba, no del texto.
        val curated = FakeCurated(best = curatedA, unused = curatedA)
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(curated, local, RecordingCache())

        resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)
            .shouldBeNull()
        withClue("tampoco se rellena con preguntas generadas sobre un texto del corpus") {
            local.calls shouldBe 0
        }
        withClue("ni se pide una variante sin usar: pedirla es el primer paso para gastarla") {
            curated.unusedCalls shouldBe 0
        }
    }

    "una sonda sobre texto propio usa preguntas generadas" {
        // docs/06 §7, la fila de los 7 días: en texto propio valen, y no hay variante que gastar.
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache())

        val probe = resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)

        probe.shouldNotBeNull().questions shouldBe localC.questions
        local.calls shouldBe 1
    }

    "y no las de la prueba inmediata: ni las cacheadas, ni con su misma semilla" {
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val cache = RecordingCache(stored = localC)
        val resolver = QuestionResolver(FakeCurated(), local, cache)

        resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)

        withClue("lo cacheado para ese segmento es el conjunto que se respondió al terminar de leer") {
            local.calls shouldBe 1
        }
        withClue("con la misma semilla, un generador determinista devuelve los mismos ítems") {
            local.lastSpec.shouldNotBeNull().seed shouldNotBe spec.seed
        }
        withClue("y la sonda no le cambia las preguntas a la siguiente lectura del mismo trozo") {
            cache.writes shouldBe 0
        }
    }

    "la misma sonda reabierta pregunta lo mismo: la semilla derivada es determinista" {
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache())

        resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)
        val firstAsk = local.lastSpec
        resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)

        local.lastSpec shouldBe firstAsk
    }

    "cada ventana pide su propia semilla: dos sondas del mismo trozo no preguntan lo mismo" {
        // docs/06 §7: «las variantes paralelas son obligatorias». Con una sola sal, las dos
        // ventanas diferidas del mismo segmento pedirían ítems idénticos.
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache())

        resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)
        val at24h = local.lastSpec.shouldNotBeNull().seed
        resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.DAYS_7)
        val at7d = local.lastSpec.shouldNotBeNull().seed

        at24h shouldNotBe at7d
        withClue("y ninguna coincide con la de la lectura") {
            at24h shouldNotBe spec.seed
            at7d shouldNotBe spec.seed
        }
    }

    "el conjunto de cada sonda tiene identificador propio, o persist devolvería el de la lectura" {
        // El fallo que este test vigila es silencioso y grave: `stableIdOf` deriva el identificador
        // de generatorId:generatorVersion:segmentHash:variant, y **la semilla no entra**. Sin la
        // marca de ventana, las tres llamadas darían el mismo identificador, `persist` devolvería
        // el conjunto ya guardado y la sonda preguntaría lo que el lector acababa de responder.
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache())

        val immediate = resolver.forSegment("texto", segment, spec, Purpose.TRAINING)
        val at24h = resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)
        val at7d = resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.DAYS_7)

        val ids = listOf(immediate, at24h, at7d).map { stableIdOf(it.shouldNotBeNull()) }

        withClue("tres conjuntos distintos, tres identificadores distintos: $ids") {
            ids.toSet().size shouldBe 3
        }
    }

    "una sonda sin ventana no se mide: no hay variante paralela que pedir" {
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val resolver = QuestionResolver(FakeCurated(), local, RecordingCache())

        withClue("sin ventana") {
            resolver.forSegment("texto", segment, spec, Purpose.RETENTION).shouldBeNull()
        }
        withClue("y la inmediata no es una sonda: la responde el lector al terminar el bloque") {
            resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.IMMEDIATE)
                .shouldBeNull()
        }
        local.calls shouldBe 0
    }

    "entrenando no se sirve el conjunto de una sonda, aunque sea lo que hay en la caché" {
        // Consecuencia de que cada ventana tenga conjunto propio: desde la fase 7 hay más de un
        // conjunto generado por segmento, y la caché busca por el hash del segmento sin saber de
        // propósitos. Si sirviera el de una sonda, el lector vería entrenando las preguntas que
        // esa sonda va a hacerle, y lo que la sonda mediría entonces sería la lectura de ayer.
        val local = FakeGenerator("LOCAL_HEURISTIC", Result.success(localC))
        val probe = QuestionResolver(FakeCurated(), local, RecordingCache())
            .forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)
            .shouldNotBeNull()

        val cache = RecordingCache(stored = probe)
        val resolver = QuestionResolver(FakeCurated(), local, cache)

        withClue("se genera de nuevo en vez de servir el de la sonda") {
            resolver.forSegment("texto", segment, spec, Purpose.TRAINING) shouldBe localC
        }
    }
})
