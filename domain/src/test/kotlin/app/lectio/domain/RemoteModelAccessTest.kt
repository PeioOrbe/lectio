package app.lectio.domain

import app.lectio.core.model.RemoteModelDefaults
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.withRemoteModelConfirmed
import app.lectio.qgen.api.RemoteModelTarget
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Si los ajustes dejan enviar texto al modelo del PC (`RemoteModelAccess`, docs/10 §145–§147). Cinco
 * estados y no un `Boolean`, porque cada «no» se arregla en un sitio distinto de Ajustes, y la pantalla
 * que diga «espera a tu PC» cuando espera a que confirmes el aviso dice algo falso (P1).
 */
class RemoteModelAccessTest : StringSpec({

    val at = Instant.parse("2026-09-30T10:00:00Z")

    /** Encendida con [url] y el aviso confirmado para [accepted], como la deja Ajustes al confirmar. */
    fun confirmed(
        url: String,
        accepted: String,
    ): UserPreferences = UserPreferences().withRemoteModelConfirmed(url, accepted, at).coherent()

    val ready = confirmed("192.168.1.20", "192.168.1.20:11434")

    "los cinco estados, en el orden de lo que hay que arreglar primero" {
        val cases = listOf(
            UserPreferences() to RemoteModelAccess.OFF,
            UserPreferences(remoteLlmServerUrl = "http://192.168.1.20:11434") to RemoteModelAccess.OFF,
            UserPreferences(remoteLlmEnabled = true) to RemoteModelAccess.NO_SERVER,
            UserPreferences(remoteLlmEnabled = true, remoteLlmServerUrl = "ftp://pc") to RemoteModelAccess.NO_SERVER,
            confirmed("http://8.8.8.8:11434", "8.8.8.8:11434") to RemoteModelAccess.CLEARTEXT_REFUSED,
            UserPreferences(remoteLlmEnabled = true, remoteLlmServerUrl = "192.168.1.20") to
                RemoteModelAccess.NOT_CONFIRMED,
            ready to RemoteModelAccess.READY,
        )
        cases.forEach { (preferences, expected) ->
            withClue("$expected: ${preferences.remoteLlmServerUrl} / ${preferences.remoteLlmAcceptedHost}") {
                RemoteModelAccess.of(preferences) shouldBe expected
            }
        }
    }

    "sin dirección de fábrica: encender la función no se inventa un servidor" {
        UserPreferences().remoteLlmServerUrl shouldBe ""
        RemoteModelAccess.of(UserPreferences(remoteLlmEnabled = true)) shouldBe RemoteModelAccess.NO_SERVER
    }

    "http a una IP pública se entiende y no se admite, aunque se hubiera confirmado" {
        RemoteModelAccess.of(confirmed("8.8.8.8", "8.8.8.8:11434")) shouldBe RemoteModelAccess.CLEARTEXT_REFUSED
        withClue("con https, cualquier host") {
            RemoteModelAccess.of(confirmed("https://ollama.example.com", "ollama.example.com:443")) shouldBe
                RemoteModelAccess.READY
        }
    }

    "el aviso vale para un host:puerto: otro puerto u otro host vuelven a pedirlo" {
        val otherPort = ready.copy(remoteLlmServerUrl = "http://192.168.1.20:11435")
        val otherHost = ready.copy(remoteLlmServerUrl = "http://192.168.1.21:11434")

        RemoteModelAccess.of(otherPort) shouldBe RemoteModelAccess.NOT_CONFIRMED
        RemoteModelAccess.of(otherHost) shouldBe RemoteModelAccess.NOT_CONFIRMED
    }

    "el servidor aceptado se compara tal cual: sin puerto no es el mismo, y no se deduce el de Ollama" {
        RemoteModelAccess.of(ready.copy(remoteLlmAcceptedHost = "192.168.1.20")) shouldBe
            RemoteModelAccess.NOT_CONFIRMED
    }

    "los ajustes sin normalizar pasan por coherent(): se leen igual que guardados" {
        val raw = UserPreferences(
            remoteLlmEnabled = true,
            remoteLlmServerUrl = " 192.168.1.20 ",
            remoteLlmAcceptedHost = "192.168.1.20:11434",
            remoteLlmModel = "  ",
        )

        RemoteModelAccess.of(raw) shouldBe RemoteModelAccess.READY
        withClue("un modelo en blanco vuelve al de fábrica") {
            RemoteModelAccess.targetOf(raw) shouldBe
                RemoteModelTarget("http://192.168.1.20:11434", RemoteModelDefaults.MODEL)
        }
    }

    "apagar borra el aviso: volver a encender sin confirmar no envía" {
        val off = ready.copy(remoteLlmEnabled = false).coherent()
        val onAgain = off.copy(remoteLlmEnabled = true)

        RemoteModelAccess.of(off) shouldBe RemoteModelAccess.OFF
        RemoteModelAccess.of(onAgain) shouldBe RemoteModelAccess.NOT_CONFIRMED
    }

    "targetOf da la dirección base y el modelo solo en READY" {
        RemoteModelAccess.targetOf(ready.copy(remoteLlmModel = "llama3.2:3b")) shouldBe
            RemoteModelTarget(serverUrl = "http://192.168.1.20:11434", model = "llama3.2:3b")

        val refused = listOf(
            UserPreferences(),
            UserPreferences(remoteLlmEnabled = true),
            confirmed("8.8.8.8", "8.8.8.8:11434"),
            ready.copy(remoteLlmAcceptedHost = ""),
        )
        refused.forEach { preferences ->
            withClue("${RemoteModelAccess.of(preferences)}") { RemoteModelAccess.targetOf(preferences).shouldBeNull() }
        }
    }

    "solo READY envía" {
        RemoteModelAccess.entries.filter { it.sends } shouldBe listOf(RemoteModelAccess.READY)
        RemoteModelAccess.READY.sends.shouldBeTrue()
        RemoteModelAccess.NOT_CONFIRMED.sends.shouldBeFalse()
    }
})
