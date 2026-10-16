package app.lectio.data.ingest.epub

import java.io.ByteArrayInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * Los XML del paquete —`container.xml`, el OPF, el `toc.ncx` y el `encryption.xml`— con el XmlPullParser de
 * Android (docs/05 §2.2, G598), con espacios de nombres y **sin procesar la DTD**: ninguna entidad que
 * declare el documento se define ni se expande, y nada de fuera se abre. Una referencia a una entidad que no
 * es de las cinco de XML (`&amp;`, `&lt;`…) es un error del documento, no texto que se expande: así no hay
 * «mil millones de risas» ni entidades externas que lean un fichero del móvil.
 *
 * El XHTML de los capítulos y el `nav.xhtml` no pasan por aquí: los lee Jsoup ([Html]), que es tolerante con
 * el HTML mal formado de los libros reales.
 */
internal object XmlDocuments {
    fun parser(bytes: ByteArray): XmlPullParser {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        // Viene apagada; se apaga solo si no lo está, porque hay implementaciones que lanzan al tocarla.
        if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        }
        // sin codificación: la dice la marca de orden de bytes o la declaración XML, y si no, UTF-8
        parser.setInput(ByteArrayInputStream(bytes), null)
        return parser
    }

    /**
     * Recorre [parser] hasta el final y pasa cada etiqueta de apertura a [onStart] y cada cierre a [onEnd].
     * Si [onStart] consume el elemento entero ([textOf]), su cierre no llega a [onEnd].
     */
    inline fun walk(
        parser: XmlPullParser,
        onStart: (XmlPullParser) -> Unit,
        onEnd: (XmlPullParser) -> Unit = {},
    ) {
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> onStart(parser)
                XmlPullParser.END_TAG -> onEnd(parser)
            }
            event = parser.next()
        }
    }

    /**
     * El texto del elemento en cuya etiqueta de apertura está [parser], con el de sus hijos, tal cual (sin
     * juntar espacios). Deja el parser en el cierre del elemento.
     */
    fun textOf(parser: XmlPullParser): String {
        val depth = parser.depth
        val text = StringBuilder()
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == depth)) {
            if (event == XmlPullParser.TEXT) text.append(parser.text)
            event = parser.next()
        }
        return text.toString()
    }

    /** El atributo [name], de cualquier espacio de nombres y sin espacios en los extremos; null si falta. */
    fun attribute(
        parser: XmlPullParser,
        name: String,
    ): String? = parser.getAttributeValue(null, name)?.trim()?.takeIf { it.isNotEmpty() }
}
