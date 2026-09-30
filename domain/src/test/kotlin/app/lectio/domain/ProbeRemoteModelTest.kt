package app.lectio.domain

import app.lectio.core.model.RemoteModelDefaults
import app.lectio.core.model.UserPreferences
import app.lectio.qgen.api.ConnectionProbe
import app.lectio.qgen.api.RemoteModelTarget
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * «Probar conexión» (`ProbeRemoteModel`, fase 9, docs/10 §146). Prueba lo escrito en la pantalla y no lo
 * guardado, no envía texto —así que no pide el aviso de docs/10 §147b— y sí respeta la política de red:
 * una dirección que no se entiende o una `http` a Internet no llegan al adaptador.
 */
class ProbeRemoteModelTest : StringSpec({

    val saved = UserPreferences(remoteLlmServerUrl = "http://192.168.1.20:11434", remoteLlmModel = "qwen3.5:9b")

    fun probeOf(
        preferences: UserPreferences,
        model: ScriptedBookQuestionModel,
    ) = ProbeRemoteModel(FakeSettingsRepository(preferences), model)

    "los borradores mandan sobre los ajustes" {
        val model = ScriptedBookQuestionModel()

        probeOf(saved, model)("192.168.1.30", "llama3.2:3b")

        model.probed shouldContainExactly listOf(RemoteModelTarget("http://192.168.1.30:11434", "llama3.2:3b"))
    }

    "sin borradores se prueba lo guardado, y el resultado es el del servidor" {
        val model = ScriptedBookQuestionModel()
        val missing = ConnectionProbe.ModelMissing("0.12.3", "qwen3.5:9b", available = listOf("llama3.2:3b"))
        model.probeResult = missing

        probeOf(saved, model)() shouldBe missing
        model.probed shouldContainExactly listOf(RemoteModelTarget("http://192.168.1.20:11434", "qwen3.5:9b"))
    }

    "no pide el aviso: con la función apagada y nada confirmado también se prueba" {
        val model = ScriptedBookQuestionModel()

        probeOf(UserPreferences(), model)("http://10.0.2.2:11434", "qwen3.5:9b") shouldBe model.probeResult
        model.probed shouldContainExactly listOf(RemoteModelTarget("http://10.0.2.2:11434", "qwen3.5:9b"))
    }

    "un modelo en blanco es el de fábrica, como al guardarlo" {
        val model = ScriptedBookQuestionModel()

        probeOf(saved, model)("192.168.1.20", "   ")

        model.probed.single().model shouldBe RemoteModelDefaults.MODEL
    }

    "una dirección que no se entiende da InvalidAddress sin llamar al modelo" {
        listOf("", "ftp://pc", "http://192.168.1.20:11434/api", "http://usuario@192.168.1.20").forEach { url ->
            withClue(url) {
                val model = ScriptedBookQuestionModel()

                probeOf(saved, model)(url, "qwen3.5:9b") shouldBe ConnectionProbe.InvalidAddress
                model.probed.shouldBeEmpty()
            }
        }
    }

    "http a una IP pública da NotAllowed sin llamar al modelo; con https, cualquier host" {
        val model = ScriptedBookQuestionModel()

        probeOf(saved, model)("http://8.8.8.8:11434", "qwen3.5:9b") shouldBe ConnectionProbe.NotAllowed("8.8.8.8")
        model.probed.shouldBeEmpty()

        probeOf(saved, model)("https://ollama.example.com", "qwen3.5:9b")
        model.probed shouldContainExactly listOf(RemoteModelTarget("https://ollama.example.com:443", "qwen3.5:9b"))
    }

    "lo guardado también pasa por la política de red" {
        val model = ScriptedBookQuestionModel()
        val public = UserPreferences(remoteLlmServerUrl = "http://8.8.8.8:11434")

        probeOf(public, model)() shouldBe ConnectionProbe.NotAllowed("8.8.8.8")
        probeOf(UserPreferences(), model)() shouldBe ConnectionProbe.InvalidAddress
        model.probed.shouldBeEmpty()
    }
})
