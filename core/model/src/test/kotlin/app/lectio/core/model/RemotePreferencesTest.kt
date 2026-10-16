package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant

/**
 * Los ajustes del modelo del PC (fase 9, docs/10 §145–§147): la dirección del servidor, el modelo, el
 * servidor al que se confirmó el envío y desde cuándo. Lo que se prueba es lo que hace [coherent] con
 * ellos —normalizar sin inventar, y no dejar un consentimiento vivo con la función apagada— y la
 * confirmación del aviso, que es la única que estampa el instante.
 */
class RemotePreferencesTest : StringSpec({
    val confirmedAt = Instant.parse("2026-09-30T18:00:00Z")
    val later = Instant.parse("2026-10-02T09:30:00Z")

    "de fábrica no hay servidor, el modelo es qwen3.5:9b y no se ha confirmado nada" {
        val prefs = UserPreferences()
        prefs.remoteLlmEnabled shouldBe false
        prefs.remoteLlmServerUrl shouldBe ""
        prefs.remoteLlmModel shouldBe "qwen3.5:9b"
        prefs.remoteLlmAcceptedHost shouldBe ""
        prefs.remoteLlmAcceptedAt.shouldBeNull()
        RemoteModelDefaults.MODEL shouldBe "qwen3.5:9b"
        prefs.coherent() shouldBe prefs
    }

    "una dirección que se entiende se guarda en su forma completa" {
        listOf(
            "192.168.1.20" to "http://192.168.1.20:11434",
            "  http://10.0.2.2:11434/  " to "http://10.0.2.2:11434",
            "HTTPS://Ollama.Example.com" to "https://ollama.example.com:443",
            "[::1]" to "http://[::1]:11434",
            "MiPC.local:8080" to "http://mipc.local:8080",
        ).forEach { (typed, stored) ->
            val coherent = UserPreferences(remoteLlmServerUrl = typed).coherent()
            withClue(typed) { coherent.remoteLlmServerUrl shouldBe stored }
        }
    }

    "una dirección que no se entiende se guarda recortada y sin inventar nada" {
        listOf(
            "  http://192.168.1.20:11434/api  " to "http://192.168.1.20:11434/api",
            "ftp://192.168.1.20" to "ftp://192.168.1.20",
            "mi pc" to "mi pc",
            "portátil.local" to "portátil.local",
            "   " to "",
        ).forEach { (typed, stored) ->
            val coherent = UserPreferences(remoteLlmServerUrl = typed).coherent()
            withClue(typed) { coherent.remoteLlmServerUrl shouldBe stored }
        }
    }

    "una http a una IP pública se guarda entendida: no se admite, pero lo dice el acceso y no los ajustes" {
        val prefs = UserPreferences(remoteLlmServerUrl = "8.8.8.8").coherent()
        prefs.remoteLlmServerUrl shouldBe "http://8.8.8.8:11434"
        RemoteEndpoint.parse(prefs.remoteLlmServerUrl).shouldNotBeNull().isAllowed shouldBe false
    }

    "un modelo en blanco vuelve a qwen3.5:9b, y uno escrito se guarda recortado" {
        listOf(
            "" to "qwen3.5:9b",
            "   " to "qwen3.5:9b",
            "\t" to "qwen3.5:9b",
            " llama3.2:3b " to "llama3.2:3b",
            "hf.co/bartowski/Qwen3-8B-GGUF:Q4_K_M" to "hf.co/bartowski/Qwen3-8B-GGUF:Q4_K_M",
        ).forEach { (typed, stored) ->
            val coherent = UserPreferences(remoteLlmModel = typed).coherent()
            withClue(typed) { coherent.remoteLlmModel shouldBe stored }
        }
    }

    "con la función apagada no queda servidor aceptado ni instante" {
        val off = UserPreferences(
            remoteLlmEnabled = false,
            remoteLlmServerUrl = "http://192.168.1.20:11434",
            remoteLlmAcceptedHost = "192.168.1.20:11434",
            remoteLlmAcceptedAt = confirmedAt,
        ).coherent()
        off.remoteLlmAcceptedHost shouldBe ""
        off.remoteLlmAcceptedAt.shouldBeNull()
        // La dirección y el modelo no son un consentimiento: se quedan para cuando se vuelva a encender.
        off.remoteLlmServerUrl shouldBe "http://192.168.1.20:11434"
    }

    "con la función encendida el servidor aceptado se conserva, en minúsculas, y el instante también" {
        val on = UserPreferences(
            remoteLlmEnabled = true,
            remoteLlmServerUrl = "http://mipc.local:11434",
            remoteLlmAcceptedHost = "  MiPC.Local:11434 ",
            remoteLlmAcceptedAt = confirmedAt,
        ).coherent()
        on.remoteLlmAcceptedHost shouldBe "mipc.local:11434"
        on.remoteLlmAcceptedAt shouldBe confirmedAt
        val endpoint = RemoteEndpoint.parse(on.remoteLlmServerUrl).shouldNotBeNull()
        on.remoteLlmAcceptedHost shouldBe endpoint.authority
    }

    "confirmar el aviso partiendo de apagada enciende la función y estampa el instante" {
        val prefs = UserPreferences()
            .withRemoteModelConfirmed(" 192.168.1.20 ", "192.168.1.20:11434", confirmedAt)
            .coherent()
        prefs.remoteLlmEnabled.shouldBeTrue()
        prefs.remoteLlmServerUrl shouldBe "http://192.168.1.20:11434"
        prefs.remoteLlmAcceptedHost shouldBe "192.168.1.20:11434"
        prefs.remoteLlmAcceptedAt shouldBe confirmedAt
        // Lo que `RemoteModelAccess` compara para dejar enviar: el servidor aceptado es el de la dirección.
        val endpoint = RemoteEndpoint.parse(prefs.remoteLlmServerUrl).shouldNotBeNull()
        prefs.remoteLlmAcceptedHost shouldBe endpoint.authority
    }

    "cambiar de dirección con la función encendida vuelve a confirmar, pero no mueve el instante" {
        val moved = UserPreferences()
            .withRemoteModelConfirmed("192.168.1.20", "192.168.1.20:11434", confirmedAt)
            .coherent()
            .withRemoteModelConfirmed("192.168.1.30", "192.168.1.30:11434", later)
            .coherent()
        moved.remoteLlmServerUrl shouldBe "http://192.168.1.30:11434"
        moved.remoteLlmAcceptedHost shouldBe "192.168.1.30:11434"
        moved.remoteLlmAcceptedAt shouldBe confirmedAt
    }

    "apagar y volver a encender empieza a contar otra vez" {
        val again = UserPreferences()
            .withRemoteModelConfirmed("192.168.1.20", "192.168.1.20:11434", confirmedAt)
            .coherent()
            .copy(remoteLlmEnabled = false)
            .coherent()
            .withRemoteModelConfirmed("192.168.1.20", "192.168.1.20:11434", later)
            .coherent()
        again.remoteLlmAcceptedAt shouldBe later
    }

    "encendida sin haber confirmado nunca, la primera confirmación estampa el instante" {
        // Un ajuste de antes de la fase 9 podía traer el interruptor encendido sin aviso ni instante.
        val prefs = UserPreferences(remoteLlmEnabled = true)
            .withRemoteModelConfirmed("192.168.1.20", "192.168.1.20:11434", confirmedAt)
            .coherent()
        prefs.remoteLlmAcceptedAt shouldBe confirmedAt
    }

    "coherent() sobre los ajustes del modelo del PC es idempotente" {
        val texts = Arb.choice(
            Arb.of(
                "",
                "   ",
                "192.168.1.20",
                "http://10.0.2.2:11434/",
                "https://Ollama.Example.com",
                "[::1]",
                "MiPC.Local:11434",
                "http://portátil-de-ñandú.local:11434",
                "http://192.168.1.20:11434/api",
                "qwen3.5:9b",
            ),
            Arb.string(0..40, "abcxyzñáéíóúü0123456789:/.-_[]@ ¿?"),
        )
        val instants = Arb.long(0L..4_000_000_000_000L).map(Instant::ofEpochMilli)
        checkAll(Arb.boolean(), texts, texts, texts, instants.orNull()) { enabled, url, model, host, at ->
            val once = UserPreferences(
                remoteLlmEnabled = enabled,
                remoteLlmServerUrl = url,
                remoteLlmModel = model,
                remoteLlmAcceptedHost = host,
                remoteLlmAcceptedAt = at,
            ).coherent()
            once.coherent() shouldBe once
            if (!once.remoteLlmEnabled) {
                once.remoteLlmAcceptedHost shouldBe ""
                once.remoteLlmAcceptedAt.shouldBeNull()
            }
        }
    }
})
