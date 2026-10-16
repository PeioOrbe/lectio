package app.lectio.core.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/**
 * La dirección del servidor del modelo del PC y la política de red de la fase 9 (docs/10 §145–§147):
 * con `https`, cualquier host; con `http`, solo la red local, reconocida **por su forma** y sin resolver
 * ningún nombre. Es la única barrera frente a un HTTP en claro hacia Internet (CLAUDE.md, regla 7), así
 * que lo que se prueba sobre todo es lo que **no** debe pasar.
 *
 * Desde la fase 12, también el puerto por defecto que pasa quien llama —la fuerza, el suyo— sin cambiar nada de
 * las llamadas de la fase 9, y [RemoteEndpoint.isLanHttp], la regla más estricta del servicio de la fuerza (G745).
 */
class RemoteEndpointTest : StringSpec({
    "una IP sin esquema ni puerto es http al puerto de Ollama" {
        val endpoint = RemoteEndpoint.parse("192.168.1.20").shouldNotBeNull()
        endpoint.scheme shouldBe "http"
        endpoint.host shouldBe "192.168.1.20"
        endpoint.port shouldBe 11434
        endpoint.authority shouldBe "192.168.1.20:11434"
        endpoint.baseUrl shouldBe "http://192.168.1.20:11434"
        endpoint.isLocal.shouldBeTrue()
        endpoint.isAllowed.shouldBeTrue()
    }

    "la dirección del PC desde el emulador, con la barra final, se entiende y es local" {
        val endpoint = RemoteEndpoint.parse("http://10.0.2.2:11434/").shouldNotBeNull()
        endpoint.authority shouldBe "10.0.2.2:11434"
        endpoint.baseUrl shouldBe "http://10.0.2.2:11434"
        endpoint.isLocal.shouldBeTrue()
        endpoint.isAllowed.shouldBeTrue()
    }

    "https sin puerto va al 443 y se admite fuera de la red local" {
        val endpoint = RemoteEndpoint.parse("https://ollama.example.com").shouldNotBeNull()
        endpoint.port shouldBe 443
        endpoint.authority shouldBe "ollama.example.com:443"
        endpoint.isLocal.shouldBeFalse()
        endpoint.isAllowed.shouldBeTrue()
    }

    "http a una IP pública se entiende, pero no se admite" {
        // Se entiende para que Ajustes diga «sin cifrar solo en tu red» y no «no se entiende».
        val endpoint = RemoteEndpoint.parse("http://8.8.8.8:11434").shouldNotBeNull()
        endpoint.authority shouldBe "8.8.8.8:11434"
        endpoint.isLocal.shouldBeFalse()
        endpoint.isAllowed.shouldBeFalse()
    }

    "172.16/12 va de 172.16 a 172.31, ni uno más" {
        listOf(
            "172.15.0.1" to false,
            "172.16.0.1" to true,
            "172.31.255.255" to true,
            "172.32.0.1" to false,
        ).forEach { (host, local) ->
            withClue(host) { RemoteEndpoint.isLocalHost(host) shouldBe local }
        }
    }

    "los nombres locales son localhost, ::1 y los .local de mDNS, y nada más" {
        listOf(
            "mipc.local" to true,
            "MiPC.Local" to true,
            "mipc.lan" to false,
            "localhost" to true,
            "LOCALHOST" to true,
            "::1" to true,
            "local" to false,
            ".local" to false,
            "mipc.local.example.com" to false,
            "localhost.example.com" to false,
        ).forEach { (host, local) ->
            withClue(host) { RemoteEndpoint.isLocalHost(host) shouldBe local }
        }
        RemoteEndpoint.parse("localhost").shouldNotBeNull().isLocal.shouldBeTrue()
        RemoteEndpoint.parse("[::1]").shouldNotBeNull().isLocal.shouldBeTrue()
        RemoteEndpoint.parse("http://mipc.local:11434").shouldNotBeNull().isAllowed.shouldBeTrue()
        RemoteEndpoint.parse("http://mipc.lan:11434").shouldNotBeNull().isAllowed.shouldBeFalse()
    }

    "un nombre que un DNS público resolvería a una IP privada no es local: no se resuelve nada" {
        RemoteEndpoint.isLocalHost("10.0.0.1.nip.io").shouldBeFalse()
        RemoteEndpoint.parse("http://10.0.0.1.nip.io:11434").shouldNotBeNull().isAllowed.shouldBeFalse()
    }

    "solo un literal IPv4 estricto cuenta como privado" {
        listOf(
            // Ceros a la izquierda: unas bibliotecas los leen en octal y otras en decimal.
            "010.0.0.1",
            "10.00.0.1",
            "192.168.001.20",
            // Ni tres octetos, ni cinco, ni uno fuera de rango, ni otras bases.
            "10.0.1",
            "10.0.0.1.2",
            "10.0.0.256",
            "0x0a.0.0.1",
            "167772161",
            // Fuera de los cuatro bloques: enlace local, IPv6 privada, la red «esta» y una pública.
            "169.254.1.1",
            "fd00::1",
            "fe80::1",
            "0.0.0.0",
            "192.169.0.1",
            "11.0.0.1",
        ).forEach { host ->
            withClue(host) { RemoteEndpoint.isLocalHost(host).shouldBeFalse() }
        }
        RemoteEndpoint.parse("http://010.0.0.1:11434").shouldNotBeNull().isAllowed.shouldBeFalse()
    }

    "los cuatro bloques privados, octeto a octeto" {
        val firstOctets = Arb.choice(Arb.of(10, 127, 172, 192), Arb.int(0..255))
        checkAll(firstOctets, Arb.int(0..255), Arb.int(0..255), Arb.int(0..255)) { a, b, c, d ->
            val expected = a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
            withClue("$a.$b.$c.$d") { RemoteEndpoint.isLocalHost("$a.$b.$c.$d") shouldBe expected }
        }
    }

    "el esquema y el host se guardan en minúsculas, y el IPv6 sin corchetes" {
        val named = RemoteEndpoint.parse("  HTTP://MiPC.Local:8080  ").shouldNotBeNull()
        named shouldBe RemoteEndpoint("http", "mipc.local", 8080)
        named.baseUrl shouldBe "http://mipc.local:8080"

        val loopback = RemoteEndpoint.parse("[::1]").shouldNotBeNull()
        loopback shouldBe RemoteEndpoint("http", "::1", 11434)
        loopback.authority shouldBe "[::1]:11434"
        loopback.baseUrl shouldBe "http://[::1]:11434"

        RemoteEndpoint.parse("https://[FE80::1]:8443").shouldNotBeNull().authority shouldBe "[fe80::1]:8443"
    }

    "lo que no es una dirección de servidor no se entiende" {
        listOf(
            "",
            "   ",
            "ftp://192.168.1.20",
            "file:///etc/hosts",
            "http://usuario:clave@192.168.1.20:11434",
            "usuario@192.168.1.20",
            "http://192.168.1.20:11434/api",
            "http://192.168.1.20:11434/api/chat",
            "http://192.168.1.20:11434//",
            "http://192.168.1.20:11434?x=1",
            "http://192.168.1.20:11434/?x=1",
            "http://192.168.1.20#f",
            "http://192.168.1.20\\@8.8.8.8",
            "http://192.168.1.20:0",
            "http://192.168.1.20:70000",
            "http://192.168.1.20:",
            "http://192.168.1.20:11434:1",
            "http://192.168.1.20:-1",
            "http://192.168.1.20:1e3",
            "http://",
            "http://:11434",
            "::1",
            "[::1",
            "[::1]x",
            "[]",
            "[:]",
            "[1.2.3.4]",
            "[fe80::1%eth0]",
            "mi pc.local",
            "mipc..local",
            "mipc.local.",
            "portátil.local",
            "http:/192.168.1.20",
        ).forEach { text ->
            withClue(text) { RemoteEndpoint.parse(text).shouldBeNull() }
        }
    }

    "el puerto vale de 1 a 65535, ni uno más" {
        RemoteEndpoint.parse("192.168.1.20:1").shouldNotBeNull().port shouldBe 1
        RemoteEndpoint.parse("192.168.1.20:65535").shouldNotBeNull().port shouldBe 65535
        RemoteEndpoint.parse("192.168.1.20:65536").shouldBeNull()
        checkAll(Arb.int(1..65_535)) { port ->
            RemoteEndpoint.parse("192.168.1.20:$port").shouldNotBeNull().port shouldBe port
        }
    }

    "una dirección entendida se vuelve a entender igual desde su baseUrl" {
        // Es lo que hace idempotente a coherent(): guarda la baseUrl y la vuelve a leer al siguiente.
        val addresses = Arb.bind(
            Arb.of("", " ", "\t"),
            Arb.of("", "http://", "https://", "HTTP://", "HttpS://", "ftp://"),
            Arb.of(
                "192.168.1.20",
                "10.0.2.2",
                "127.0.0.1",
                "[::1]",
                "[FE80::1]",
                "MiPC.Local",
                "ollama.example.com",
                "8.8.8.8",
                "localhost",
                "010.0.0.1",
                "a..b",
                "[::1",
                "",
            ),
            Arb.of("", ":11434", ":443", ":8080", ":65535", ":0", ":70000", ":"),
            Arb.of("", "/", "/api", "?x=1", "#f"),
        ) { pad, scheme, host, port, path -> "$pad$scheme$host$port$path$pad" }
        checkAll(addresses) { text ->
            val endpoint = RemoteEndpoint.parse(text)
            if (endpoint != null) {
                val local = RemoteEndpoint.isLocalHost(endpoint.host)
                withClue(text) {
                    RemoteEndpoint.parse(endpoint.baseUrl) shouldBe endpoint
                    endpoint.isAllowed shouldBe (endpoint.scheme == "https" || local)
                }
            }
        }
    }

    "cualquier texto, por raro que sea, da una dirección o null, nunca una excepción" {
        val texts = Arb.choice(
            Arb.string(0..40, "abcñáé019:/.-_[]@?#%\\ ¿¡«»—"),
            Arb.string(0..40),
        )
        checkAll(texts) { text ->
            val endpoint = RemoteEndpoint.parse(text)
            if (endpoint != null) {
                withClue(text) {
                    endpoint.port shouldBeInRange 1..65_535
                    endpoint.scheme shouldBeIn listOf("http", "https")
                    RemoteEndpoint.parse(endpoint.baseUrl) shouldBe endpoint
                }
            }
        }
    }

    // --- fase 12: el puerto por defecto de quien llama y la red local en claro de la fuerza (G745) ---

    "la fuerza pasa su puerto: sin puerto, http va al 11435; con él, el escrito; https sigue en el 443" {
        val pc = StrengthDefinitions.PC_PORT
        pc shouldBe 11435
        RemoteEndpoint.parse("192.168.1.20", pc) shouldBe RemoteEndpoint("http", "192.168.1.20", 11435)
        RemoteEndpoint.parse("http://mipc.local", pc) shouldBe RemoteEndpoint("http", "mipc.local", 11435)
        RemoteEndpoint.parse("192.168.1.20:8080", pc).shouldNotBeNull().port shouldBe 8080
        RemoteEndpoint.parse("192.168.1.20:11434", pc).shouldNotBeNull().port shouldBe 11434
        RemoteEndpoint.parse("https://192.168.1.20", pc).shouldNotBeNull().port shouldBe 443
        RemoteEndpoint.parse("http://192.168.1.20:11435/", pc).shouldNotBeNull().baseUrl shouldBe
            "http://192.168.1.20:11435"
    }

    "sin decir puerto por defecto, todo sigue como en la fase 9: http al de Ollama" {
        RemoteEndpoint.parse("192.168.1.20").shouldNotBeNull().port shouldBe RemoteEndpoint.OLLAMA_PORT
        RemoteEndpoint.parse("192.168.1.20", RemoteEndpoint.OLLAMA_PORT) shouldBe RemoteEndpoint.parse("192.168.1.20")
    }

    "el puerto por defecto solo cambia el puerto de una http sin puerto, y nada más" {
        val addresses = Arb.bind(
            Arb.of("", "http://", "https://", "HTTP://", "ftp://"),
            Arb.of("192.168.1.20", "10.0.2.2", "[::1]", "MiPC.Local", "8.8.8.8", "a..b", ""),
            Arb.of("", ":11434", ":11435", ":8080", ":0", ":"),
            Arb.of("", "/", "/api", "?x=1"),
        ) { scheme, host, port, path -> "$scheme$host$port$path" }
        checkAll(addresses, Arb.int(1..65_535)) { text, defaultPort ->
            val plain = RemoteEndpoint.parse(text)
            val withDefault = RemoteEndpoint.parse(text, defaultPort)
            withClue("$text con $defaultPort") {
                (withDefault == null) shouldBe (plain == null)
                if (plain != null && withDefault != null) {
                    withDefault.copy(port = plain.port) shouldBe plain
                    val portWritten = Regex(""":\d+(/|$)""").containsMatchIn(text.substringAfter("://"))
                    val expectedPort = when {
                        portWritten || plain.scheme == "https" -> plain.port
                        else -> defaultPort
                    }
                    withDefault.port shouldBe expectedPort
                }
            }
        }
    }

    "un puerto por defecto imposible es un fallo de quien llama, no un texto que no se entiende" {
        listOf(0, -1, 65_536, Int.MAX_VALUE).forEach { port ->
            withClue(port) { shouldThrow<IllegalArgumentException> { RemoteEndpoint.parse("192.168.1.20", port) } }
        }
    }

    "isLanHttp: en claro y en la red local, las dos cosas; https no vale ni a un host local" {
        listOf(
            "http://192.168.1.20" to true,
            "192.168.1.20:11435" to true,
            "http://10.0.2.2:11435" to true,
            "http://127.0.0.1:11435" to true,
            "http://[::1]:11435" to true,
            "http://localhost:11435" to true,
            "http://mipc.local:11435" to true,
            "http://172.16.0.5:11435" to true,
            "https://192.168.1.20:11435" to false,
            "https://mipc.local" to false,
            "https://localhost" to false,
            "http://8.8.8.8:11435" to false,
            "http://mipc.lan:11435" to false,
            "http://10.0.0.1.nip.io:11435" to false,
            "http://169.254.1.1:11435" to false,
            "https://ollama.example.com" to false,
        ).forEach { (text, lanHttp) ->
            withClue(text) {
                RemoteEndpoint.parse(text, StrengthDefinitions.PC_PORT).shouldNotBeNull().isLanHttp shouldBe lanHttp
            }
        }
    }

    "isLanHttp es isAllowed sin https: toda dirección que la fuerza acepta la acepta la política general" {
        val addresses = Arb.bind(
            Arb.of("http://", "https://", ""),
            Arb.of("192.168.1.20", "10.0.2.2", "127.0.0.1", "[::1]", "[fe80::1]", "mipc.local", "8.8.8.8", "a.com"),
        ) { scheme, host -> "$scheme$host" }
        checkAll(addresses) { text ->
            val endpoint = RemoteEndpoint.parse(text, StrengthDefinitions.PC_PORT).shouldNotBeNull()
            withClue(text) {
                endpoint.isLanHttp shouldBe (endpoint.scheme == "http" && endpoint.isLocal)
                if (endpoint.isLanHttp) endpoint.isAllowed.shouldBeTrue()
            }
        }
    }
})
