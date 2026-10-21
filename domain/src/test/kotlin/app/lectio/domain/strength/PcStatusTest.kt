package app.lectio.domain.strength

import app.lectio.core.model.RemoteEndpoint
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

/**
 * La tarjeta del PC y «Probar conexión» (contrato de la capa B, §4.5 y §8.2; `pc/fuerza/protocol.md` §2.2): cada
 * respuesta de `hello` con lo que se dice de ella, y ninguna conexión a una dirección que no es `http` de la red local
 * (G745). Y el emparejamiento: el puerto de la fuerza si no se escribe ninguno, el token sin espacios, y nada guardado
 * que no valga.
 */
class PcStatusTest : StringSpec({

    "sin emparejar, no se pregunta a nadie" {
        val link = FakePcLink()
        PcStatus(FakePairings(null), link)() shouldBe PcState.NotPaired
        link.hellos.shouldBeEmpty()
    }

    "con el token guardado, cada respuesta de hello dice lo suyo" {
        listOf(
            PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = true) to PcState.Responds,
            PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = false) to PcState.WrongToken,
            PcHello.Lectio(protocol = 2, version = "0.9.0", authorized = true) to PcState.OtherProtocol,
            PcHello.Lectio(protocol = 2, version = "0.9.0", authorized = false) to PcState.OtherProtocol,
            PcHello.Lectio(protocol = 0, version = "0.0.1", authorized = true) to PcState.OtherProtocol,
            PcHello.NotLectio to PcState.NotLectio,
            PcHello.Unreachable to PcState.Unreachable,
            PcHello.NotLocal to PcState.NotLocal,
        ).forEach { (hello, expected) ->
            val link = FakePcLink().apply { helloAnswer = hello }
            withClue("$hello") {
                PcStatus(FakePairings(LAN_PAIRING), link)() shouldBe expected
                link.hellos shouldContainExactly listOf(LAN_PAIRING.endpoint to LAN_PAIRING.token)
            }
        }
    }

    "el modo de prueba y la red rechazada tienen su estado: ni «responde» ni «no es de tu red» (L4-2, L4-3)" {
        listOf(
            REPLAY_PC_HELLO to PcState.Replay,
            REPLAY_PC_HELLO.copy(authorized = false) to PcState.WrongToken,
            REPLAY_PC_HELLO.copy(protocol = 2) to PcState.OtherProtocol,
            REAL_PC_HELLO.copy(replay = false) to PcState.Responds,
            PcHello.NetworkRejected to PcState.NetworkRejected,
        ).forEach { (hello, expected) ->
            val link = FakePcLink().apply { helloAnswer = hello }
            withClue("$hello") { PcStatus(FakePairings(LAN_PAIRING), link)() shouldBe expected }
        }
        withClue("«Probar conexión» sin token, contra el de pega: dice que es el modo de prueba") {
            val link = FakePcLink().apply { helloAnswer = REPLAY_PC_HELLO.copy(authorized = false) }
            PairPc(FakePairings(), link).test("192.168.1.20", "") shouldBe PairingTest.Answered(PcState.Replay)
        }
        withClue("y con el 403 del PC, «Probar conexión» no dice que la dirección no sea local") {
            val link = FakePcLink().apply { helloAnswer = PcHello.NetworkRejected }
            PairPc(FakePairings(), link).test("10.0.0.5", "t") shouldBe PairingTest.Answered(PcState.NetworkRejected)
        }
    }

    "una dirección guardada que no es http de la red local no se abre: NotLocal sin preguntar" {
        listOf(
            RemoteEndpoint("https", "192.168.1.20", 443),
            RemoteEndpoint("http", "8.8.8.8", 11435),
            RemoteEndpoint("http", "mipc.lan", 11435),
        ).forEach { endpoint ->
            val link = FakePcLink()
            withClue(endpoint.baseUrl) {
                PcStatus(FakePairings(PcPairing(endpoint, "t")), link)() shouldBe PcState.NotLocal
                link.hellos.shouldBeEmpty()
            }
        }
    }

    "probar: sin puerto, el de la fuerza; y con el token escrito, si vale" {
        val link = FakePcLink().apply { helloAnswer = PcHello.Lectio(1, "0.1.0", authorized = false) }
        val pair = PairPc(FakePairings(), link)
        pair.test("192.168.1.20", "  otro-token \n") shouldBe PairingTest.Answered(PcState.WrongToken)
        link.hellos shouldContainExactly listOf(RemoteEndpoint("http", "192.168.1.20", 11435) to "otro-token")
    }

    "probar sin token solo dice si es el servicio de Lectio: responde aunque authorized sea false" {
        val link = FakePcLink().apply { helloAnswer = PcHello.Lectio(1, "0.1.0", authorized = false) }
        PairPc(FakePairings(), link).test("http://mipc.local", "   ") shouldBe PairingTest.Answered(PcState.Responds)
        link.hellos shouldContainExactly listOf(RemoteEndpoint("http", "mipc.local", 11435) to null)
        link.helloAnswer = PcHello.NotLectio
        PairPc(FakePairings(), link).test("192.168.1.20:11434", "") shouldBe PairingTest.Answered(PcState.NotLectio)
    }

    "probar una dirección que no se entiende, o que no es de la red local, no abre nada" {
        val link = FakePcLink()
        val pair = PairPc(FakePairings(), link)
        listOf("", "http://", "ftp://192.168.1.20", "192.168.1.20:70000", "http://192.168.1.20/api").forEach { text ->
            withClue("«$text»") { pair.test(text, "t") shouldBe PairingTest.InvalidAddress }
        }
        listOf("8.8.8.8", "https://192.168.1.20", "http://mipc.lan").forEach { text ->
            withClue("«$text»") { pair.test(text, "t") shouldBe PairingTest.Answered(PcState.NotLocal) }
        }
        link.hellos.shouldBeEmpty()
    }

    "guardar: la dirección con el puerto de la fuerza si no lleva ninguno, y el token sin espacios en los extremos" {
        val pairings = FakePairings()
        val saved = PairPc(pairings, FakePcLink()).save(" 192.168.1.20 ", "\tabc-123_XYZ ")
        val expected = PcPairing(RemoteEndpoint("http", "192.168.1.20", 11435), "abc-123_XYZ")
        saved shouldBe PairingSave.Saved(expected)
        pairings.pairing shouldBe expected
        PairPc(pairings, FakePcLink()).current() shouldBe expected
        PairPc(pairings, FakePcLink()).save("http://mipc.local:9000", "t")
        pairings.pairing?.endpoint shouldBe RemoteEndpoint("http", "mipc.local", 9000)
    }

    "no se guarda lo que no vale, y se dice por qué" {
        listOf(
            ("no es una dirección" to "t") to PairingSave.InvalidAddress,
            ("8.8.8.8" to "t") to PairingSave.NotLocal,
            ("https://192.168.1.20" to "t") to PairingSave.NotLocal,
            ("192.168.1.20" to "  ") to PairingSave.MissingToken,
        ).forEach { (input, expected) ->
            val pairings = FakePairings()
            withClue("$input") {
                PairPc(pairings, FakePcLink()).save(input.first, input.second) shouldBe expected
                pairings.saves shouldBe 0
                pairings.pairing.shouldBeNull()
            }
        }
    }

    "olvidar el PC lo deja sin emparejar" {
        val pairings = FakePairings(LAN_PAIRING)
        PairPc(pairings, FakePcLink()).forget()
        pairings.pairing.shouldBeNull()
        PcStatus(pairings, FakePcLink())() shouldBe PcState.NotPaired
    }

    "el token no sale nunca en el texto de un emparejamiento" {
        LAN_PAIRING.toString() shouldNotContain LAN_PAIRING.token
        LAN_PAIRING.copy(token = "secreto").toString() shouldNotContain "secreto"
    }
})
