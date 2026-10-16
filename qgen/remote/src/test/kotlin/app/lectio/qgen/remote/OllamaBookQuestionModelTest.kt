package app.lectio.qgen.remote

import app.lectio.core.model.QuestionType
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.SummaryLevel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.DigestPart
import app.lectio.qgen.api.DigestRequest
import app.lectio.qgen.api.ModelDigest
import app.lectio.qgen.api.ModelOutcome
import app.lectio.qgen.api.RemoteModelTarget
import app.lectio.qgen.remote.ScriptedTransport.Kind
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * El adaptador de Ollama con un doble del transporte (docs/10 §146–§148): qué se envía, cómo se lee lo que
 * vuelve, qué preguntas sobreviven a la criba y de quién es la culpa de cada fallo, que es lo que decide si
 * la fila de la cola gasta un intento.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija la semilla y las iteraciones
class OllamaBookQuestionModelTest : StringSpec({

    "el POST lleva el modelo, sin streaming ni razonamiento, keep_alive, las opciones con su semilla y el esquema" {
        val transport = scripted(answer(SUMMARY, MAIN))

        OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK)

        val call = transport.callsOf(Kind.CHUNK).single()
        call.path shouldBe "/api/chat"
        call.endpoint shouldBe RemoteEndpoint.parse(TARGET.serverUrl)
        call.readTimeoutMillis shouldBe 180_000
        val body = ollamaJson.parseToJsonElement(call.body!!).jsonObject
        body["model"]!!.jsonPrimitive.content shouldBe "qwen3.5:9b"
        withClue("sin estos dos, Ollama contestaría en streaming y pensando en voz alta") {
            body["stream"]!!.jsonPrimitive.boolean shouldBe false
            body["think"]!!.jsonPrimitive.boolean shouldBe false
        }
        body["keep_alive"]!!.jsonPrimitive.content shouldBe "10m"
        val options = body["options"]!!.jsonObject
        options["num_ctx"]!!.jsonPrimitive.int shouldBe 4096
        options["temperature"]!!.jsonPrimitive.double shouldBe 0.3
        options["num_predict"]!!.jsonPrimitive.int shouldBe 1024
        options["seed"]!!.jsonPrimitive.int shouldBe Seeds.of(CHUNK.segmentHash, SummaryLevel.CHUNK, CHUNK.attempt)
        body["format"] shouldBe Prompts.CHUNK_SCHEMA
        body["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content } shouldBe
            listOf("system", "user")
        withClue("el cuerpo del trozo va entero en el mensaje del usuario") { call.user shouldContain BODY }
    }

    "el intento entra en la semilla: dos reintentos no piden lo mismo" {
        val seeds = (0..2).map { attempt ->
            val transport = scripted(answer(SUMMARY, MAIN))
            OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK.copy(attempt = attempt))
            transport.callsOf(Kind.CHUNK).single().chat.options.seed
        }

        seeds.toSet() shouldHaveSize 3
    }

    "propiedad: la semilla es determinista y nunca negativa" {
        checkAll(
            PropTestConfig(seed = 20_260_930L, iterations = 300),
            Arb.string(0..64),
            Arb.enum<SummaryLevel>(),
            Arb.int(0..50),
            Arb.int(0..1),
        ) { hash, level, attempt, index ->
            val seed = Seeds.of(hash, level, "verify", index, attempt)
            seed shouldBe Seeds.of(hash, level, "verify", index, attempt)
            seed shouldBeGreaterThanOrEqual 0
        }
        withClue("las partes van separadas: («ab», «c») no es («a», «bc»)") {
            Seeds.of("ab", "c") shouldNotBe Seeds.of("a", "bc")
        }
    }

    "camino feliz: marcas «a) » quitadas, la cita con «...» da la evidencia y MAIN_IDEA sale sin ella" {
        val transport = scripted(answer(SUMMARY, MAIN, INFERENCE))

        val digest = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK).done()

        digest.summary shouldBe SUMMARY
        digest.model shouldBe "qwen3.5:9b"
        digest.promptVersion shouldBe "ollama-p1"
        digest.discarded.shouldBeEmpty()
        digest.questions.map { it.type } shouldBe listOf(QuestionType.MAIN_IDEA, QuestionType.INFERENCE)
        val (main, inference) = digest.questions
        main.options shouldBe MAIN.options.map { it.drop(3) }
        withClue("la cita de una idea principal se ignora aunque venga, y no esté en el texto") {
            main.sourceCharStart.shouldBeNull()
            main.sourceCharEnd.shouldBeNull()
        }
        inference.correct shouldBe "Porque sus láminas ya no vuelven a abrirse"
        inference.sourceCharStart shouldBe BODY.indexOf("Las arcillas, no")
        inference.sourceCharEnd shouldBe BODY.indexOf("que no se abre otra vez") + "que no se abre otra vez".length
        withClue("una verificación por pregunta, a temperatura 0, con 32 de salida y 60 s") {
            val verifications = transport.callsOf(Kind.VERIFY)
            verifications shouldHaveSize 2
            verifications.forEach { call ->
                call.chat.options.temperature shouldBe 0.0
                call.chat.options.numPredict shouldBe 32
                call.readTimeoutMillis shouldBe 60_000
                call.user shouldContain BODY
            }
        }
    }

    "una inferencia cuya cita no está en el trozo se descarta" {
        val invented = INFERENCE.copy(quote = "Las arcillas vuelven a subir en cuanto llueve un poco")

        val transport = scripted(answer(SUMMARY, MAIN, invented))

        val digest = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK).done()

        digest.questions.map { it.type } shouldBe listOf(QuestionType.MAIN_IDEA)
        digest.discarded shouldBe mapOf("QUOTE_NOT_FOUND" to 1)
    }

    "la verificación que elige otra opción descarta la pregunta; la que elige la correcta barajada, la conserva" {
        val transport = scripted(answer(SUMMARY, MAIN, INFERENCE)) { call ->
            if (stemOf(call) == INFERENCE.stem) {
                verifyReplyChoosing(call, "Porque la lluvia arrastra la arcilla al mar")
            } else {
                agreeing(call)
            }
        }

        val digest = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK).done()

        digest.questions.map { it.stem } shouldBe listOf(MAIN.stem)
        digest.discarded shouldBe mapOf("KEY_MISMATCH" to 1)
        withClue("las opciones se enseñan barajadas, y aun así se acierta la posición de la correcta") {
            val shown = optionsOf(transport.callsOf(Kind.VERIFY).first())
            shown.toSet() shouldBe MAIN.options.map { it.drop(3) }.toSet()
        }
    }

    "«ninguna o más de una» en la verificación también descarta" {
        val transport = scripted(answer(SUMMARY, MAIN)) { chatReply("""{"respuesta": -1}""") }

        val digest = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK).done()

        digest.questions.shouldBeEmpty()
        digest.discarded shouldBe mapOf("KEY_MISMATCH" to 1)
    }

    "cada rechazo cuenta por su motivo: la puerta de calidad, las trivialidades, el enunciado repetido, lo ilegible" {
        val shortStem = MAIN.copy(stem = "¿Y bien?")
        val numeric = MAIN.copy(
            stem = "¿Cuánto bajó el terreno en el pueblo?",
            options = listOf("Unos 3 metros", "Unos 5 metros", "Casi nada de altura", "Lo que tarda en llover"),
        )
        val repeated = MAIN.copy(stem = "  ¿QUÉ sostiene el fragmento   sobre el bombeo de un acuífero? ")
        val transport = scripted(answer(SUMMARY, MAIN, shortStem, numeric, repeated, extra = listOf(JsonPrimitive(42))))

        val digest = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK).done()

        digest.questions.map { it.stem } shouldBe listOf(MAIN.stem)
        digest.discarded shouldBe mapOf(
            "DUPLICATE_STEM" to 1,
            "MALFORMED" to 1,
            "NUMERIC_OPTIONS" to 1,
            "STEM_TOO_SHORT" to 1,
        )
        withClue("lo que cae antes no gasta verificación") { transport.callsOf(Kind.VERIFY) shouldHaveSize 1 }
    }

    "la entrada desbordada, la salida cortada y los estados HTTP, cada uno con su culpa" {
        suspend fun outcomeOf(reply: HttpReply): ModelOutcome =
            OllamaBookQuestionModel(scripted { reply }).digestChunk(TARGET, CHUNK)

        withClue("prompt_eval_count ≥ 4096 − 1024: Ollama recortó la entrada") {
            outcomeOf(chatReply(answer(SUMMARY), promptEvalCount = 3_072)) shouldBe
                ModelOutcome.Unusable("CONTEXT_OVERFLOW")
            outcomeOf(chatReply(answer(SUMMARY), promptEvalCount = 3_071)).shouldBeInstanceOf<ModelOutcome.Done>()
        }
        outcomeOf(chatReply(answer(SUMMARY), doneReason = "length")) shouldBe ModelOutcome.Unusable("OUTPUT_TRUNCATED")
        withClue("404 con «not found»: el modelo no está en el PC, y no es culpa de la fila") {
            outcomeOf(HttpReply(404, """{"error":"model \"qwen3.5:9b\" not found, try pulling it first"}""")) shouldBe
                ModelOutcome.ModelMissing("qwen3.5:9b")
        }
        withClue("un 5xx: el PC contestó, con un error, así que reachedServer (R1, hallazgo 18)") {
            outcomeOf(HttpReply(500, """{"error":"model requires more system memory"}""")) shouldBe
                ModelOutcome.Unreachable("HTTP 500", reachedServer = true)
            outcomeOf(HttpReply(503, "")) shouldBe ModelOutcome.Unreachable("HTTP 503", reachedServer = true)
        }
        withClue("un 400 sigue siendo del contenido (R1)") {
            outcomeOf(HttpReply(400, """{"error":"bad request"}""")) shouldBe ModelOutcome.Unusable("HTTP 400")
        }
        withClue("salvo el 400 de un Ollama anterior a la 0.5, que no admite un esquema en format: es del servidor") {
            val old = """{"error":"json: cannot unmarshal object into Go struct field """ +
                """ChatRequest.format of type string"}"""
            outcomeOf(HttpReply(400, old)) shouldBe ModelOutcome.ServerIncompatible("HTTP 400: FORMAT_NOT_SUPPORTED")
        }
        withClue("y el 400 de un modelo que no conversa (uno de embeddings): es del modelo de Ajustes, no de la fila") {
            val unsupported = HttpReply(400, """{"error":"\"nomic-embed-text\" does not support chat"}""")
            outcomeOf(unsupported) shouldBe ModelOutcome.ServerIncompatible("HTTP 400: MODEL_UNSUPPORTED")
            val parts = listOf(DigestPart("Parte 1", "Un resumen."), DigestPart("Parte 2", "Otro resumen."))
            val request = DigestRequest(SummaryLevel.CHAPTER, "El libro", "Las aguas", parts, "es", "hash-cap", 0)
            OllamaBookQuestionModel(scripted { unsupported }).digest(TARGET, request) shouldBe
                ModelOutcome.ServerIncompatible("HTTP 400: MODEL_UNSUPPORTED")
        }
        withClue("la excepción es estrecha: cualquier otro 400 sigue siendo del contenido, también sin JSON") {
            outcomeOf(HttpReply(400, """{"error":"bad request"}""")) shouldBe ModelOutcome.Unusable("HTTP 400")
            outcomeOf(HttpReply(400, "does not support")) shouldBe ModelOutcome.Unusable("HTTP 400")
        }
        withClue("el JSON de dentro de un sobre bueno que no se entiende es del contenido, no del servidor") {
            outcomeOf(chatReply("esto no es JSON")) shouldBe ModelOutcome.Unusable("MALFORMED_JSON")
        }
    }

    "los estados que nunca son de la fila son ServerIncompatible, y no gastan intento (R1, hallazgo 11)" {
        suspend fun outcomeOf(reply: HttpReply): ModelOutcome =
            OllamaBookQuestionModel(scripted { reply }).digestChunk(TARGET, CHUNK)

        withClue("un 3xx no se sigue, y tampoco es del contenido") {
            outcomeOf(HttpReply(301, "")) shouldBe ModelOutcome.ServerIncompatible("HTTP 301")
            outcomeOf(HttpReply(302, "")) shouldBe ModelOutcome.ServerIncompatible("HTTP 302")
            outcomeOf(HttpReply(307, "")) shouldBe ModelOutcome.ServerIncompatible("HTTP 307")
        }
        withClue("una puerta con credenciales, o algo que no admite POST en /api/chat") {
            outcomeOf(HttpReply(401, "Unauthorized")) shouldBe ModelOutcome.ServerIncompatible("HTTP 401")
            outcomeOf(HttpReply(403, "Forbidden")) shouldBe ModelOutcome.ServerIncompatible("HTTP 403")
            outcomeOf(HttpReply(405, "Method Not Allowed")) shouldBe ModelOutcome.ServerIncompatible("HTTP 405")
        }
        withClue("un 404 que no es el de un modelo: una ruta que no existe, dice «not found» y no es ModelMissing") {
            outcomeOf(HttpReply(404, "404 page not found")) shouldBe ModelOutcome.ServerIncompatible("HTTP 404")
            outcomeOf(HttpReply(404, "<html><body><h1>404 Not Found</h1></body></html>")) shouldBe
                ModelOutcome.ServerIncompatible("HTTP 404")
            outcomeOf(HttpReply(404, """{"error":"not found"}""")) shouldBe
                ModelOutcome.ServerIncompatible("HTTP 404")
        }
        withClue("el 404 de Ollama para un modelo que no tiene, en sus dos redacciones, sí es ModelMissing") {
            outcomeOf(HttpReply(404, """{"error":"model 'qwen3.5:9b' not found"}""")) shouldBe
                ModelOutcome.ModelMissing("qwen3.5:9b")
            outcomeOf(HttpReply(404, OLLAMA_MODEL_MISSING)) shouldBe ModelOutcome.ModelMissing("qwen3.5:9b")
        }
        withClue("un 2xx cuyo sobre no es una respuesta de chat de Ollama") {
            outcomeOf(HttpReply(200, "<html><body>Router</body></html>")) shouldBe
                ModelOutcome.ServerIncompatible("NOT_A_CHAT_REPLY")
            outcomeOf(HttpReply(200, "{}")) shouldBe ModelOutcome.ServerIncompatible("NOT_A_CHAT_REPLY")
            outcomeOf(HttpReply(204, "")) shouldBe ModelOutcome.ServerIncompatible("NOT_A_CHAT_REPLY")
            outcomeOf(HttpReply(200, OPENAI_REPLY)) shouldBe ModelOutcome.ServerIncompatible("NOT_A_CHAT_REPLY")
        }
    }

    "la verificación devuelve la culpa tal cual: un modelo que falta es ModelMissing, no un PC apagado (R1)" {
        suspend fun outcomeWhenVerifying(reply: HttpReply): ModelOutcome =
            OllamaBookQuestionModel(scripted(answer(SUMMARY, MAIN)) { reply }).digestChunk(TARGET, CHUNK)

        outcomeWhenVerifying(HttpReply(404, OLLAMA_MODEL_MISSING)) shouldBe ModelOutcome.ModelMissing("qwen3.5:9b")
        outcomeWhenVerifying(HttpReply(500, """{"error":"runner crashed"}""")) shouldBe
            ModelOutcome.Unreachable("HTTP 500", reachedServer = true)
        outcomeWhenVerifying(HttpReply(302, "")) shouldBe ModelOutcome.ServerIncompatible("HTTP 302")
        outcomeWhenVerifying(HttpReply(200, "<html></html>")) shouldBe
            ModelOutcome.ServerIncompatible("NOT_A_CHAT_REPLY")
        withClue("un 400 en la verificación tira solo esa pregunta: la unidad sigue") {
            val digest = outcomeWhenVerifying(HttpReply(400, """{"error":"bad request"}""")).done()
            digest.questions.shouldBeEmpty()
            digest.discarded shouldBe mapOf("VERIFY_UNUSABLE" to 1)
        }
    }

    "un fallo de condensar también devuelve la culpa tal cual" {
        val parts = (1..30).map { DigestPart("Trozo $it", words(150, word = "resumen")) }
        val request = DigestRequest(SummaryLevel.CHAPTER, "El libro del agua", "Las aguas", parts, "es", "hash-cap", 0)
        val transport = ScriptedTransport { HttpReply(401, "Unauthorized") }

        OllamaBookQuestionModel(transport).digest(TARGET, request) shouldBe
            ModelOutcome.ServerIncompatible("HTTP 401")
        transport.callsOf(Kind.CONDENSE) shouldHaveSize 1
    }

    "un resumen vacío, o de más del doble del límite, no sirve" {
        suspend fun outcomeOf(summary: String): ModelOutcome =
            OllamaBookQuestionModel(scripted(answer(summary))).digestChunk(TARGET, CHUNK)

        outcomeOf("   ") shouldBe ModelOutcome.Unusable("EMPTY_SUMMARY")
        outcomeOf(words(161)) shouldBe ModelOutcome.Unusable("SUMMARY_TOO_LONG")
        withClue("el doble justo todavía vale") { outcomeOf(words(160)).shouldBeInstanceOf<ModelOutcome.Done>() }
    }

    "un fallo de transporte en la verificación deja el trozo entero sin llegar, sin guardar nada" {
        val transport = scripted(answer(SUMMARY, MAIN, INFERENCE)) { throw TransportFailure.Unreachable("TIMEOUT") }

        val outcome = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK)

        outcome shouldBe ModelOutcome.Unreachable("TIMEOUT")
        withClue("en cuanto una no llega, no se intenta la siguiente") {
            transport.callsOf(Kind.VERIFY) shouldHaveSize 1
        }
    }

    "un fallo de transporte en la llamada principal tampoco gasta intento" {
        val transport = ScriptedTransport { throw TransportFailure.Unreachable("CONNECTION_REFUSED") }

        OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK) shouldBe
            ModelOutcome.Unreachable("CONNECTION_REFUSED")
    }

    "si el transporte dice que el PC aceptó la conexión, el resultado lo dice también, en las dos llamadas (R1)" {
        val reached = TransportFailure.Unreachable("TIMEOUT", reachedServer = true)

        OllamaBookQuestionModel(ScriptedTransport { throw reached }).digestChunk(TARGET, CHUNK) shouldBe
            ModelOutcome.Unreachable("TIMEOUT", reachedServer = true)
        withClue("en la verificación, la unidad entera espera con el mismo resultado") {
            val verifying = scripted(answer(SUMMARY, MAIN)) { throw reached }
            OllamaBookQuestionModel(verifying).digestChunk(TARGET, CHUNK) shouldBe
                ModelOutcome.Unreachable("TIMEOUT", reachedServer = true)
        }
    }

    "http fuera de la red local, o una dirección que no se entiende, no llegan a llamar" {
        val transport = scripted(answer(SUMMARY, MAIN))
        val model = OllamaBookQuestionModel(transport)

        model.digestChunk(TARGET.copy(serverUrl = "http://203.0.113.5:11434"), CHUNK) shouldBe
            ModelOutcome.NotAllowed("203.0.113.5")
        model.digestChunk(TARGET.copy(serverUrl = "http://pc/ruta"), CHUNK) shouldBe
            ModelOutcome.NotAllowed("http://pc/ruta")
        transport.calls.shouldBeEmpty()
    }

    "un trozo de 4.000 palabras es TooLong sin llamar a nadie" {
        val transport = scripted(answer(SUMMARY, MAIN))

        val outcome = OllamaBookQuestionModel(transport).digestChunk(TARGET, CHUNK.copy(body = words(4_000)))

        val tooLong = outcome.shouldBeInstanceOf<ModelOutcome.TooLong>()
        tooLong.budgetTokens shouldBe 2_944
        tooLong.estimatedTokens shouldBeGreaterThan 2_944
        transport.calls.shouldBeEmpty()
    }

    "un capítulo que no cabe se condensa por lotes y la llamada final sí cabe" {
        val parts = (1..30).map { DigestPart("Trozo $it", words(150, word = "resumen")) }
        val request = DigestRequest(SummaryLevel.CHAPTER, "El libro del agua", "Las aguas", parts, "es", "hash-cap", 0)
        var condensed = 0
        val transport = ScriptedTransport { call ->
            when (call.kind) {
                Kind.CONDENSE -> chatReply("""{"resumen": "Resumen condensado ${++condensed}."}""")
                Kind.VERIFY -> agreeing(call)
                else -> chatReply(answer(CHAPTER_SUMMARY, CHAPTER_QUESTION))
            }
        }

        val digest = OllamaBookQuestionModel(transport).digest(TARGET, request).done()

        val condenses = transport.callsOf(Kind.CONDENSE)
        condenses.size shouldBeGreaterThan 0
        condenses.forEach { call -> PromptBudget.fits(call.system, call.user) shouldBe true }
        val final = transport.callsOf(Kind.DIGEST).single()
        withClue("la llamada final cabe y lleva lo condensado, no las partes originales") {
            PromptBudget.fits(final.system, final.user) shouldBe true
            final.user shouldContain "Resumen condensado 1."
            final.user shouldNotContain "resumen resumen resumen"
        }
        withClue("la verificación usa como fuente los resúmenes que se enviaron") {
            transport.callsOf(Kind.VERIFY).single().user shouldContain "Resumen condensado 1."
        }
        digest.questions.single().sourceCharStart.shouldBeNull()
    }

    "una parte que no cabe ni sola no se puede condensar: TooLong sin llamar" {
        val parts = listOf(DigestPart("Capítulo 1", words(3_000)), DigestPart("Capítulo 2", "Corto."))
        val request = DigestRequest(SummaryLevel.BOOK, "El libro", "", parts, "es", "hash-libro", 0)
        val transport = scripted(answer(CHAPTER_SUMMARY, CHAPTER_QUESTION))

        OllamaBookQuestionModel(transport).digest(TARGET, request).shouldBeInstanceOf<ModelOutcome.TooLong>()
        transport.calls.shouldBeEmpty()
    }

    "un capítulo que cabe va en una sola llamada, sin cita en el esquema" {
        val parts = listOf(DigestPart("Trozo 1", "El agua baja."), DigestPart("Trozo 2", "El suelo cede."))
        val request = DigestRequest(SummaryLevel.CHAPTER, "El libro", "Las aguas", parts, "es", "hash-cap", 1)
        val transport = scripted(answer(CHAPTER_SUMMARY, CHAPTER_QUESTION))

        val digest = OllamaBookQuestionModel(transport).digest(TARGET, request).done()

        transport.callsOf(Kind.CONDENSE).shouldBeEmpty()
        val call = transport.callsOf(Kind.DIGEST).single()
        call.chat.format shouldBe Prompts.DIGEST_SCHEMA
        call.chat.options.seed shouldBe Seeds.of("hash-cap", SummaryLevel.CHAPTER, 1)
        digest.questions shouldHaveSize 1
    }
})

private val TARGET = RemoteModelTarget("http://192.168.1.20:11434", "qwen3.5:9b")

/** Lo que contesta Ollama a `/api/chat` con un modelo que no tiene. */
private const val OLLAMA_MODEL_MISSING = """{"error":"model \"qwen3.5:9b\" not found, try pulling it first"}"""

/** Una respuesta de la API compatible con OpenAI: JSON, 200, y no es el sobre de `/api/chat` de Ollama. */
private const val OPENAI_REPLY = """{"id":"chatcmpl-1","object":"chat.completion",""" +
    """"choices":[{"index":0,"message":{"role":"assistant","content":"{}"}}]}"""

private const val BODY = "\n\nCuando se bombea un acuífero más deprisa de lo que la lluvia lo repone, " +
    "la presión del agua " +
    "entre los granos baja.\nLos granos se reordenan, se acomodan en posiciones más apretadas y el terreno " +
    "pierde altura. En las arenas el descenso se recupera en parte al volver el agua. Las arcillas, no: sus " +
    "láminas quedan encajadas en una ordenación nueva que no se abre otra vez."

private val CHUNK = ChunkDigestRequest(
    body = BODY,
    chapterLabel = "Las aguas",
    previousSummaries = listOf("Antes se contó de dónde sale el agua."),
    language = "es",
    segmentHash = "hash-trozo",
    attempt = 0,
)

private const val SUMMARY = "Bombear deprisa hunde el terreno, y en las arcillas el hundimiento no tiene vuelta."
private const val CHAPTER_SUMMARY = "El capítulo cuenta cómo el agua sostiene el suelo y qué pasa cuando falta."

/** Una pregunta como la escribe el modelo: con las marcas «a) » que se le pidió que no pusiera. */
private data class Q(
    val type: String,
    val stem: String,
    val options: List<String>,
    val correct: Int,
    val quote: String? = null,
)

private val MAIN = Q(
    type = "IDEA_PRINCIPAL",
    stem = "¿Qué sostiene el fragmento sobre el bombeo de un acuífero?",
    options = listOf(
        "a) Que sacarle agua deprisa hunde el terreno",
        "b) Que la lluvia excesiva hunde el terreno",
        "c) Que las arenas nunca recuperan su altura",
        "d) Que las arcillas suben al volver el agua",
    ),
    correct = 0,
    quote = "una cita que no está en ninguna parte del fragmento",
)

private val INFERENCE = Q(
    type = "INFERENCIA",
    stem = "¿Por qué el terreno de arcilla no recupera su altura?",
    options = listOf(
        "a) Porque sus láminas ya no vuelven a abrirse",
        "b) Porque la lluvia arrastra la arcilla al mar",
        "c) Porque los pozos siguen sacando agua siempre",
        "d) Porque la arena ocupa el hueco de la arcilla",
    ),
    correct = 0,
    quote = "Las arcillas, no: sus láminas quedan encajadas... que no se abre otra vez",
)

private val CHAPTER_QUESTION = Q(
    type = "IDEA_PRINCIPAL",
    stem = "¿Qué une las partes de este capítulo sobre el agua?",
    options = listOf(
        "Que el agua sostiene el suelo que pisamos",
        "Que el agua de lluvia no llega a los pozos",
        "Que las arenas y las arcillas son iguales",
        "Que los pozos se secan siempre en verano",
    ),
    correct = 0,
)

/** La correcta de cada enunciado, ya sin su marca: lo que elige una verificación que está de acuerdo. */
private val CORRECT = listOf(MAIN, INFERENCE, CHAPTER_QUESTION).associate { q ->
    q.stem to DigestParser.stripOptionMarker(q.options[q.correct], q.correct).trim()
}

private fun answer(
    summary: String,
    vararg questions: Q,
    extra: List<JsonElement> = emptyList(),
): String = buildJsonObject {
    put(FIELD_SUMMARY, summary)
    putJsonArray(FIELD_QUESTIONS) {
        questions.forEach { q ->
            addJsonObject {
                put(FIELD_TYPE, q.type)
                put(FIELD_STEM, q.stem)
                putJsonArray(FIELD_OPTIONS) { q.options.forEach { add(it) } }
                put(FIELD_CORRECT, q.correct)
                q.quote?.let { put(FIELD_QUOTE, it) }
            }
        }
        extra.forEach { add(it) }
    }
}.toString()

/** Un transporte que contesta [content] a las llamadas que resumen y [verify] a las que verifican. */
private fun scripted(
    content: String,
    verify: (ScriptedTransport.Call) -> HttpReply = ::agreeing,
) = ScriptedTransport { call ->
    when (call.kind) {
        Kind.VERIFY -> verify(call)
        else -> chatReply(content)
    }
}

/** Un transporte que contesta siempre [reply]. */
private fun scripted(reply: () -> HttpReply) = ScriptedTransport { reply() }

private fun agreeing(call: ScriptedTransport.Call): HttpReply =
    verifyReplyChoosing(call, CORRECT[stemOf(call)].orEmpty())

private fun stemOf(call: ScriptedTransport.Call): String =
    call.user.lineSequence().first { it.startsWith("Pregunta: ") }.removePrefix("Pregunta: ")

private fun optionsOf(call: ScriptedTransport.Call): List<String> =
    Regex("""^\d: (.*)$""", RegexOption.MULTILINE).findAll(call.user).map { it.groupValues[1] }.toList()

private fun words(
    count: Int,
    word: String = "agua",
): String = List(count) { word }.joinToString(" ")

private fun ModelOutcome.done(): ModelDigest = shouldBeInstanceOf<ModelOutcome.Done>().digest
