package app.lectio.domain.strength

import app.lectio.core.model.RemoteEndpoint
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * «Ver clip» (contrato de la capa E, §3.2; G767): cada respuesta del PC con su resultado —«el PC no responde» nunca es
 * «no hay clip»—, el clip pedido por el nombre y el SHA-256 guardados, y sin preguntarle a nadie cuando la serie no
 * tiene clip o no hay PC en la red local.
 */
class FetchClipTest : StringSpec({

    /** La sesión `d1` con su serie 0 con clip y su serie 1 sin él. */
    fun world(pairing: PcPairing? = LAN_PAIRING): StrengthWorld = StrengthWorld(pairing).apply {
        sessions.put(definitiveSession("d1"))
        liveStore.seedSet(strengthSet("d1", 0, clip = true))
        liveStore.seedSet(strengthSet("d1", 1))
    }

    fun StrengthWorld.fetch(): FetchClip = FetchClip(history, pairings, link)

    "cada respuesta del PC da la suya, y se pide con el nombre y el SHA-256 guardados" {
        val file = File("clip.mp4")
        listOf(
            ClipDownload.Saved(file) to ClipFetch.Saved(file),
            ClipDownload.NotOnPc to ClipFetch.NotOnPc,
            ClipDownload.Unauthorized to ClipFetch.Unauthorized,
            ClipDownload.Unreachable to ClipFetch.PcUnreachable,
            ClipDownload.Corrupt to ClipFetch.Corrupt,
        ).forEach { (download, expected) ->
            withClue("$download") {
                val world = world()
                world.link.downloadAnswer = download
                world.fetch()("d1", "d1-0") shouldBe expected
                val saved = world.liveStore.set("d1-0")
                world.link.clipDownloads shouldContainExactly listOf(Triple("d1", saved.clipName, saved.clipSha256))
            }
        }
    }

    "sin clip guardado, NoClip, sin preguntar al PC: la serie, una que no está y una sesión que no está" {
        val world = world()
        world.fetch()("d1", "d1-1") shouldBe ClipFetch.NoClip
        world.fetch()("d1", "no-esta") shouldBe ClipFetch.NoClip
        world.fetch()("no-esta", "d1-0") shouldBe ClipFetch.NoClip
        world.link.clipDownloads.shouldBeEmpty()
    }

    "sin PC emparejado, o con una dirección que no es de la red local, NotPaired y no se abre nada" {
        val notLocal = PcPairing(RemoteEndpoint("http", "8.8.8.8", 11435), "t")
        listOf(world(pairing = null), world(pairing = notLocal)).forEach { world ->
            world.fetch()("d1", "d1-0") shouldBe ClipFetch.NotPaired
            world.link.clipDownloads.shouldBeEmpty()
        }
    }
})
