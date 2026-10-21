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
 * Hay DRM que no se declara en `encryption.xml`: el de Kobo deja en el libro un `META-INF/rights.xml` con su
 * `<kdrm>` y apunta en su propia base, fuera del EPUB, qué ficheros cifró. Por eso, además, se miran los
 * primeros documentos del spine ([TextSniffer]). Si la mayoría no parecen texto, el libro no se puede leer:
 * es DRM si trae alguno de los ficheros que solo lleva un libro con DRM ([DRM_FILES]), y si no trae ninguno
 * no se sabe por qué, y el motivo ([NOT_TEXT]) no culpa al DRM.
 *
 * Un `rights.xml` con el texto en claro no es DRM: es una licencia, y el texto se lee. Lectio no descifra
 * nada ni lo intenta (docs/encargos, fase 11 §7): un libro con DRM es ilegible con el motivo
 * `UnreadableReasons.DRM`, que la pantalla de importar dice con sus palabras.
 */
internal object EpubDrm {
    const val ENCRYPTION = "META-INF/encryption.xml"

    /**
     * Lo que solo trae un libro con DRM: el `rights.xml` que OCF reserva a la información del DRM (el de
     * Kobo, el de Adobe), la licencia de Readium LCP y el `sinf.xml` de Apple.
     */
    val DRM_FILES = listOf("META-INF/rights.xml", "META-INF/license.lcpl", "META-INF/sinf.xml")

    /** El motivo de un libro cuyos documentos no son texto y que no dice llevar DRM. */
    const val NOT_TEXT = "los documentos del libro no son texto: pueden estar cifrados o dañados"

    /** Los documentos del spine que se miran, los primeros que no están vacíos. */
    private const val SAMPLED_DOCUMENTS = 3

    /** La ofuscación de fuentes de IDPF (EPUB 3) y la de Adobe: no cifran texto. */
    private val FONT_OBFUSCATION = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

    /**
     * Si el libro de [archive] lleva DRM. Lanza [EpubFailure] con [NOT_TEXT] si sus documentos no son texto y
     * nada dice que sea por DRM.
     */
    fun protects(
        archive: EpubArchive,
        opf: OpfPackage,
    ): Boolean {
        val encryption = archive.bytesOrNull(ENCRYPTION)
        return when {
            encryption != null && encrypts(encryption, opf.contentPaths()) -> true
            looksLikeText(archive, opf) -> false
            DRM_FILES.any { archive.contains(it) } -> true
            else -> throw EpubFailure(NOT_TEXT)
        }
    }

    /**
     * Si parecen texto los primeros documentos del spine que tienen algo: todos menos, como mucho, la mitad.
     * Uno raro entre tres —un documento mal declarado— no hace ilegible el libro; un libro cifrado lo está
     * entero. Sin ninguno que mirar, no hay nada que decir, y pasa.
     */
    private fun looksLikeText(
        archive: EpubArchive,
        opf: OpfPackage,
    ): Boolean {
        val sampled = opf.readingOrder().asSequence()
            .mapNotNull { archive.bytesOrNull(it.path) }
            .filter { it.isNotEmpty() }
            .take(SAMPLED_DOCUMENTS)
            .toList()
        val notText = sampled.count { !TextSniffer.looksLikeMarkup(it) }
        return notText * 2 <= sampled.size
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
