package app.lectio.data.ingest.epub

import org.xmlpull.v1.XmlPullParser

/**
 * Si un EPUB lleva DRM (G598). El DRM de los EPUB —Adobe ADEPT, Readium LCP, el de Apple o el de Barnes &
 * Noble— cifra los documentos y lo declara en `META-INF/encryption.xml`, un `EncryptedData` por fichero con
 * su algoritmo. Ese fichero también existe en libros **sin** DRM, para la ofuscación de fuentes: una fuente
 * incrustada se «cifra» con el identificador del libro, para que no se pueda sacar y usar en otro sitio, y
 * el texto sigue en claro. Por eso no basta con que el fichero esté.
 *
 * Es DRM si alguna entrada usa un algoritmo que no es de ofuscación de fuentes (el de IDPF o el de Adobe), o
 * si cifra —con lo que sea— algo de lo que se lee como texto: un documento del spine, el índice o el OPF.
 * Una entrada sin algoritmo cuenta como cifrado: lo que no se sabe no se da por legible.
 *
 * Un `rights.xml` sin `encryption.xml` no es DRM: es una licencia, y el texto está en claro. Lectio no
 * descifra nada ni lo intenta (docs/encargos, fase 11 §7): un libro con DRM es ilegible con el motivo
 * `UnreadableReasons.DRM`, que la pantalla de importar dice con sus palabras.
 */
internal object EpubDrm {
    const val ENCRYPTION = "META-INF/encryption.xml"

    /** La ofuscación de fuentes de IDPF (EPUB 3) y la de Adobe: no cifran texto. */
    private val FONT_OBFUSCATION = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

    fun protects(
        archive: EpubArchive,
        opf: OpfPackage,
    ): Boolean {
        val encryption = archive.bytesOrNull(ENCRYPTION) ?: return false
        return encrypts(encryption, opf.contentPaths())
    }

    /** Si [encryption] cifra algo con un algoritmo que no es de fuentes, o cifra algo de [content]. */
    fun encrypts(
        encryption: ByteArray,
        content: Set<String>,
    ): Boolean {
        val scan = EncryptionScan()
        XmlDocuments.walk(XmlDocuments.parser(encryption), scan::start, scan::end)
        return scan.found.any { it.algorithm !in FONT_OBFUSCATION || it.target in content }
    }

    private class Encrypted(
        val algorithm: String?,
        /** El fichero cifrado, como ruta del ZIP: las URI de `CipherReference` van desde la raíz. */
        val target: String?,
    )

    /**
     * Una pasada por `encryption.xml`. El algoritmo de cada `EncryptedData` es el de su `EncryptionMethod`
     * **hijo**: dentro de su `KeyInfo` puede ir la clave cifrada con su propio método (RSA), que no es el del
     * fichero.
     */
    private class EncryptionScan {
        val found = ArrayList<Encrypted>()
        private var depth = NONE
        private var algorithm: String? = null
        private var target: String? = null

        fun start(parser: XmlPullParser) {
            when (parser.name) {
                ENCRYPTED_DATA -> {
                    depth = parser.depth
                    algorithm = null
                    target = null
                }
                METHOD -> if (parser.depth == depth + 1) algorithm = XmlDocuments.attribute(parser, "Algorithm")
                REFERENCE -> if (depth != NONE) target = XmlDocuments.attribute(parser, "URI")?.let(::resolved)
            }
        }

        fun end(parser: XmlPullParser) {
            if (parser.name == ENCRYPTED_DATA && parser.depth == depth) {
                found += Encrypted(algorithm, target)
                depth = NONE
            }
        }

        private fun resolved(uri: String): String? = EpubPaths.resolve("", uri)

        private companion object {
            const val NONE = -1
            const val ENCRYPTED_DATA = "EncryptedData"
            const val METHOD = "EncryptionMethod"
            const val REFERENCE = "CipherReference"
        }
    }
}
