package app.lectio.data.strength.pairing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cifra y descifra el token del PC (fase 12, contrato de la capa B, §4.5, G805). Es un puerto pequeño para poder probar
 * el almacén ([KeystorePcPairingStore]) sin el Keystore de Android, que Robolectric no tiene: los tests le dan uno
 * falso.
 *
 * Los dos lanzan `GeneralSecurityException` (o `java.security.ProviderException`, que es lo que lanza el Keystore de
 * algunos dispositivos) si no pueden; el almacén lo convierte en «sin emparejar» al leer.
 */
internal interface TokenCipher {
    fun encrypt(plain: ByteArray): ByteArray

    fun decrypt(sealed: ByteArray): ByteArray
}

/**
 * AES-GCM con una clave del Android Keystore (docs/10 §26c: la clave de API se cifra), con el alias
 * [ALIAS]. La clave **no sale nunca del Keystore** —ni viaja en un respaldo—, y por eso un token cifrado en una tableta
 * no se descifra en otra: tras restaurar, se vuelve a emparejar (G805).
 *
 * Lo cifrado es `u8 n`, los `n` bytes del vector de inicio —lo elige el Keystore, uno nuevo cada vez— y el cifrado con
 * su etiqueta de 128 bits. La clave se crea al cifrar la primera vez, nunca al descifrar: descifrar sin clave es un
 * fallo, no una clave nueva que no descifra nada.
 *
 * **Sin test, a propósito**: Robolectric no tiene `AndroidKeyStore`. Se prueba en la tableta.
 */
internal class KeystoreTokenCipher(private val alias: String = ALIAS) : TokenCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain)
        return ByteBuffer.allocate(1 + iv.size + sealed.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(sealed)
            .array()
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        val ivSize = sealed.firstOrNull()?.toInt() ?: 0
        if (ivSize !in IV_SIZES || sealed.size <= 1 + ivSize) {
            throw GeneralSecurityException("el token cifrado no tiene la forma de este almacén")
        }
        val key = existingKey() ?: throw UnrecoverableKeyException("no hay clave $alias en este Keystore")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 1, ivSize))
        return cipher.doFinal(sealed, 1 + ivSize, sealed.size - 1 - ivSize)
    }

    private fun existingKey(): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return store.getKey(alias, null) as? SecretKey
    }

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        /** El alias de la clave en el Keystore (contrato §4.5). */
        const val ALIAS = "lectio_strength_pc"

        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128

        /**
         * Los vectores de inicio que se admiten al descifrar: 12 bytes, el de GCM; hasta 16, por si un Keystore lo
         * alarga.
         */
        private val IV_SIZES = 12..16
    }
}
