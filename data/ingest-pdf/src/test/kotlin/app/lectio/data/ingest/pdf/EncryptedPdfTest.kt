package app.lectio.data.ingest.pdf

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los tres cifrados de contraseña que se encuentran en la práctica (docs/05 §2.1): RC4 de 128 bits,
 * el de los PDF antiguos —el del fixture `protegido.pdf`—, AES de 128 y **AES de 256**, que es lo
 * que escriben hoy Acrobat, Word y LibreOffice.
 *
 * El test existe por una decisión de tamaño: PdfBox-Android arrastra BouncyCastle (bcprov 8,9 MB,
 * bcpkix 1,0 y bcutil 0,7), que solo hace falta para el cifrado de clave pública y las firmas, no
 * para la contraseña. Si los tres cifrados se descifran sin él, se puede excluir del APK y ahorrar
 * esos ~10 MB; si alguno falla, se queda. Sin este test, excluirlo sería una apuesta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EncryptedPdfTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val extractor = PdfDocumentExtractor(context, PdfExtractorConfig(), UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        // las fuentes estándar que escribe el test salen de los assets de PdfBox
        PdfDocumentExtractor.ensureResourceLoader(context)
    }

    @Test
    fun seLeeUnPdfConRc4De128() = runTest { readsWithPassword(keyLength = 128, aes = false) }

    @Test
    fun seLeeUnPdfConAesDe128() = runTest { readsWithPassword(keyLength = 128, aes = true) }

    @Test
    fun seLeeUnPdfConAesDe256() = runTest { readsWithPassword(keyLength = 256, aes = true) }

    private suspend fun readsWithPassword(
        keyLength: Int,
        aes: Boolean,
    ) {
        val name = "cifrado-${if (aes) "aes" else "rc4"}-$keyLength"
        val ref = ref(encrypted(name, keyLength, aes))
        withClue("$name: sin contraseña tiene que pedirla") {
            extractor.open(ref) shouldBe OpenResult.PasswordRequired
        }
        withClue("$name: con otra contraseña, no es la buena") {
            extractor.open(ref, password = "otra") shouldBe OpenResult.WrongPassword
        }
        val extracted = extractor.extract(ref, password = PASSWORD).shouldBeInstanceOf<ExtractResult.Extracted>()
        withClue("$name: el texto descifrado") {
            extracted.doc.allLines().joinToString(" ") { it.text } shouldContain "memoria de trabajo"
        }
    }

    /** Un PDF de una página con su contraseña de usuario, escrito en el propio test. */
    private fun encrypted(
        name: String,
        keyLength: Int,
        aes: Boolean,
    ): File {
        val pdf = SyntheticPdf()
        pdf.upright("La memoria de trabajo sostiene", "lo que se acaba de leer.")
        val policy = StandardProtectionPolicy("$PASSWORD-propietario", PASSWORD, AccessPermission())
        policy.encryptionKeyLength = keyLength
        policy.isPreferAES = aes
        pdf.protect(policy)
        val dir = File(context.cacheDir, "cifrados").also { it.mkdirs() }
        return pdf.save(File(dir, "$name.pdf"))
    }

    private fun ref(file: File) = DocumentRef(Uri.fromFile(file).toString(), file.name, "application/pdf")

    private companion object {
        const val PASSWORD = "lectio"
    }
}
