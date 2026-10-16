package app.lectio.data.strength.pairing

import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthDefinitions
import app.lectio.domain.strength.PcPairing
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

/**
 * El emparejamiento con el PC (contrato de la capa B, §4.5; G748) con un cifrado de mentira: Robolectric no tiene
 * `AndroidKeyStore`, y el cifrado de verdad ([KeystoreTokenCipher]) se prueba en la tableta. Lo que fija es lo del
 * almacén: la ida y vuelta, que el token no queda en claro, que **lo que no se lee o no se descifra es «sin
 * emparejar»** y no un fallo, que guardar es todo o nada, y olvidar.
 */
class KeystorePcPairingStoreTest {
    private val dir: File = Files.createTempDirectory("fuerza-pc").toFile()
    private val file = File(dir, "strength/pc.bin")
    private val cipher = FakeCipher()
    private val warnings = mutableListOf<String>()
    private val store = KeystorePcPairingStore(file, cipher, warn = { warnings += it })

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun loGuardadoVuelveIgualYElTokenNoQuedaEnClaro() = runTest {
        store.read().shouldBeNull()

        store.save(PAIRING)

        store.read() shouldBe PAIRING
        withClue("la dirección, en claro; el token, no") {
            val stored = file.readBytes().toString(Charsets.ISO_8859_1)
            stored.contains(PAIRING.endpoint.baseUrl) shouldBe true
            stored shouldNotContain TOKEN
        }
        withClue("no queda el temporal") {
            dir.walk().filter { it.isFile }.map { it.name }.toList() shouldBe listOf("pc.bin")
        }
        warnings.shouldBeEmpty()
    }

    @Test
    fun guardarOtroLoSustituyeEntero() = runTest {
        store.save(PAIRING)
        val other = PcPairing(RemoteEndpoint.parse("192.168.1.31", StrengthDefinitions.PC_PORT)!!, "otro-token")

        store.save(other)

        store.read() shouldBe other
    }

    @Test
    fun unFicheroQueNoSeEntiendeEsSinEmparejarYNoUnFallo() = runTest {
        store.save(PAIRING)
        val good = file.readBytes()
        val damaged = listOf(
            "vacío" to ByteArray(0),
            "basura" to "esto no es un emparejamiento".toByteArray(),
            "cortado" to good.copyOf(good.size - 3),
            "con algo detrás" to good + byteArrayOf(0),
            "de otro formato" to good.copyOf().also { it[3] = '2'.code.toByte() },
        )

        damaged.forEach { (what, bytes) ->
            file.writeBytes(bytes)
            withClue(what) { store.read().shouldBeNull() }
        }
        withClue("cada uno se dice, con la clase del error y nada del contenido") {
            warnings.forEach { it shouldNotContain TOKEN }
        }
    }

    @Test
    fun unTokenQueNoSeDescifraEsSinEmparejar() = runTest {
        store.save(PAIRING)

        cipher.decryptFailure = AEADBadTagException("la clave es de otra tableta")
        store.read().shouldBeNull()
        cipher.decryptFailure = ProviderException("el Keystore se queja")
        store.read().shouldBeNull()

        warnings shouldContainExactly listOf(
            "el emparejamiento guardado no se puede leer (AEADBadTagException): sin emparejar",
            "el emparejamiento guardado no se puede leer (ProviderException): sin emparejar",
        )
        withClue("y vuelve a leerse en cuanto se descifra") {
            cipher.decryptFailure = null
            store.read() shouldBe PAIRING
        }
    }

    @Test
    fun siNoSePuedeCifrarNoSeGuardaNadaYLoDeAntesSeQueda() = runTest {
        store.save(PAIRING)
        cipher.encryptFailure = GeneralSecurityException("sin Keystore")

        shouldThrow<IOException> { store.save(PcPairing(PAIRING.endpoint, "otro-token")) }

        cipher.encryptFailure = null
        store.read() shouldBe PAIRING
    }

    @Test
    fun olvidarDejaSinEmparejar() = runTest {
        store.save(PAIRING)

        store.clear()

        store.read().shouldBeNull()
        file.exists() shouldBe false
        withClue("olvidar sin nada guardado no falla") { store.clear() }
    }
}

private const val TOKEN = "q0Zr-token-de-prueba_7Yx"

private val PAIRING = PcPairing(RemoteEndpoint.parse("192.168.1.20", StrengthDefinitions.PC_PORT)!!, TOKEN)

/**
 * Un cifrado de mentira y reversible —una marca y cada byte con un XOR—, que falla cuando se le dice. Basta para que
 * el token no salga en claro y para ver qué hace el almacén con un fallo.
 */
private class FakeCipher : TokenCipher {
    var encryptFailure: Exception? = null
    var decryptFailure: Exception? = null

    override fun encrypt(plain: ByteArray): ByteArray {
        encryptFailure?.let { throw it }
        return byteArrayOf(MARK) + plain.map { (it.toInt() xor KEY).toByte() }
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        decryptFailure?.let { throw it }
        if (sealed.firstOrNull() != MARK) throw AEADBadTagException("no es de este cifrado")
        return sealed.drop(1).map { (it.toInt() xor KEY).toByte() }.toByteArray()
    }

    private companion object {
        const val MARK: Byte = 0x5C
        const val KEY = 0x5A
    }
}
