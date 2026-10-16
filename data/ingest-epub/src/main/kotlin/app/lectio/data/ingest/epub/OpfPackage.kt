package app.lectio.data.ingest.epub

import org.xmlpull.v1.XmlPullParser

/** Un recurso del `<manifest>`: su `id`, su ruta dentro del ZIP, su tipo y sus `properties` de EPUB 3. */
internal data class ManifestItem(
    val id: String,
    val path: String,
    val mediaType: String?,
    val properties: Set<String>,
) {
    val isImage: Boolean get() = mediaType?.startsWith("image/") == true

    /** XHTML o HTML; sin tipo declarado, por la extensión. */
    val isDocument: Boolean
        get() = mediaType?.let { it in DOCUMENT_TYPES } ?: (extension in DOCUMENT_EXTENSIONS)

    private val extension: String get() = path.substringAfterLast('.').lowercase()

    private companion object {
        val DOCUMENT_TYPES = setOf("application/xhtml+xml", "text/html")
        val DOCUMENT_EXTENSIONS = setOf("xhtml", "html", "htm")
    }
}

/** Una entrada del `<spine>`. Las de `linear="no"` (notas, láminas) no se leen de corrido. */
internal data class SpineItem(
    val idref: String,
    val linear: Boolean,
)

/**
 * Lo que el OPF dice del libro, ya limpio: sin espacios de más y con lo vacío como null. Cada valor tiene un
 * tope de longitud 🟦 —el título, [OpfLimits.MAX_TITLE_CHARS] caracteres; un autor o una serie,
 * [OpfLimits.MAX_NAME_CHARS]; el idioma, [OpfLimits.MAX_LANGUAGE_CHARS], el de una etiqueta BCP 47—, y lo que
 * pasa de él **no se toma**, ni recortado: un «título» de miles de caracteres no es un título, y recortarlo
 * daría por bueno un trozo de lo que sea. Sin tope, unos pocos KB comprimidos meterían megas en la fila del
 * texto, que la biblioteca y la exportación leen enteras. Lo mismo un libro con más de
 * [OpfLimits.MAX_AUTHORS] autores: se queda sin ninguno antes que con una lista cortada que no lo diría.
 */
internal data class OpfMetadata(
    val title: String?,
    /** Los autores, en su orden; sin editores, traductores ni ilustradores si el fichero los distingue. */
    val authors: List<String>,
    val language: String?,
    val series: String?,
    /** Finito o null (`DocumentInfo` lo exige): un `series_index` que no es un número finito no es ninguno. */
    val seriesIndex: Double?,
    /** El `content` de `<meta name="cover">` de EPUB 2: el `id` de la imagen de la portada. */
    val coverId: String?,
)

/**
 * El paquete de un EPUB (el OPF, docs/05 §2.2): metadatos, `<manifest>` y `<spine>`. Las rutas del
 * manifiesto ya están resueltas desde la carpeta del OPF, como rutas del ZIP.
 */
internal class OpfPackage(
    /** La ruta del OPF en el ZIP. */
    val path: String,
    val metadata: OpfMetadata,
    val manifest: Map<String, ManifestItem>,
    val spine: List<SpineItem>,
    /** El atributo `toc` del `<spine>`: el `id` del NCX de EPUB 2. */
    private val ncxId: String?,
) {
    /**
     * Los documentos que se leen, en el orden del spine: sin los `linear="no"`, solo XHTML y sin repetidos.
     * Dos rutas que solo se distinguen en mayúsculas son un repetido: [EpubArchive] las busca sin distinguirlas
     * cuando la exacta no está, y un spine que nombrara `a.xhtml`, `A.xhtml` y `a.XHTML` leería el mismo
     * fichero tres veces. Un ZIP que guarde los dos como ficheros distintos no se puede ni descomprimir en
     * Windows o macOS, y de él se lee el primero.
     */
    fun readingOrder(): List<ManifestItem> = spine.filter { it.linear }
        .mapNotNull { manifest[it.idref] }
        .filter { it.isDocument }
        .distinctBy { it.path.lowercase() }

    /** El documento de navegación de EPUB 3 (`properties="nav"`). */
    fun navItem(): ManifestItem? = manifest.values.firstOrNull { NAV in it.properties }

    /** El NCX de EPUB 2: el que nombra el `<spine toc>` o, si no, el primero de su tipo. */
    fun ncxItem(): ManifestItem? =
        ncxId?.let { manifest[it] } ?: manifest.values.firstOrNull { it.mediaType == NCX_TYPE }

    /**
     * La portada, por este orden: la imagen con `properties="cover-image"` (EPUB 3); la que nombra
     * `<meta name="cover">` (EPUB 2), por su `id` o, como hacen algunos, por su ruta; y si no hay ninguna de
     * las dos, la primera imagen cuyo `id` o cuya ruta contienen «cover».
     */
    fun coverItem(): ManifestItem? {
        val images = manifest.values.filter { it.isImage }
        val declared = metadata.coverId?.let { id ->
            manifest[id] ?: images.firstOrNull { it.path == EpubPaths.resolve(EpubPaths.directoryOf(path), id) }
        }
        return images.firstOrNull { COVER_IMAGE in it.properties }
            ?: declared?.takeIf { it.isImage }
            ?: images.firstOrNull { mentionsCover(it) }
    }

    private fun mentionsCover(item: ManifestItem): Boolean =
        item.id.contains(COVER, ignoreCase = true) || item.path.contains(COVER, ignoreCase = true)

    /** Lo que se lee del libro como texto: los documentos del spine, el índice y el propio OPF (para el DRM). */
    fun contentPaths(): Set<String> =
        spine.mapNotNull { manifest[it.idref]?.path }.toSet() + listOfNotNull(navItem()?.path, ncxItem()?.path, path)

    private companion object {
        const val NAV = "nav"
        const val COVER_IMAGE = "cover-image"
        const val COVER = "cover"
        const val NCX_TYPE = "application/x-dtbncx+xml"
    }
}

/** Lee el OPF. Lanza [EpubFailure] si no tiene `<spine>` y `XmlPullParserException` si no es XML. */
internal object OpfReader {
    fun read(
        bytes: ByteArray,
        path: String,
    ): OpfPackage {
        val scan = OpfScan(EpubPaths.directoryOf(path))
        XmlDocuments.walk(XmlDocuments.parser(bytes), scan::start)
        if (scan.spine.isEmpty()) throw EpubFailure("el paquete ($path) no dice en qué orden se lee el libro (spine)")
        return scan.build(path)
    }
}

/** Lee `META-INF/container.xml`: dónde está el OPF. */
internal object ContainerReader {
    const val PATH = "META-INF/container.xml"

    private const val OPF_TYPE = "application/oebps-package+xml"

    /** La ruta del primer `<rootfile>` que es un OPF; null si no hay ninguno. */
    fun packagePath(bytes: ByteArray): String? {
        var found: String? = null
        XmlDocuments.walk(
            parser = XmlDocuments.parser(bytes),
            onStart = { element ->
                if (found == null && element.name == "rootfile") {
                    val type = XmlDocuments.attribute(element, "media-type")
                    val fullPath = XmlDocuments.attribute(element, "full-path")
                    if (fullPath != null && (type == null || type == OPF_TYPE)) found = EpubPaths.resolve("", fullPath)
                }
            },
        )
        return found
    }
}

/** Una pasada por el OPF: lo junta todo tal cual viene y [build] lo limpia y decide. */
private class OpfScan(private val directory: String) {
    val spine = ArrayList<SpineItem>()
    private val manifest = LinkedHashMap<String, ManifestItem>()
    private val titles = ArrayList<String>()
    private val languages = ArrayList<String>()
    private val creators = ArrayList<Creator>()

    /** `<meta name content>` de EPUB 2 (y de calibre, también en EPUB 3); el primero de cada nombre. */
    private val named = HashMap<String, String>()

    /** `<meta refines="#id" property>` de EPUB 3: por el `id` refinado, cada propiedad con su valor. */
    private val refinements = HashMap<String, MutableMap<String, String>>()
    private val collections = ArrayList<SeriesCollection>()
    private var ncxId: String? = null

    fun start(parser: XmlPullParser) {
        when {
            parser.namespace == DUBLIN_CORE -> dublinCore(parser)
            parser.name == "meta" -> meta(parser)
            parser.name == "item" -> item(parser)
            parser.name == "itemref" -> itemref(parser)
            parser.name == "spine" -> ncxId = XmlDocuments.attribute(parser, "toc")
        }
    }

    fun build(path: String): OpfPackage {
        val series = series()
        return OpfPackage(
            path = path,
            metadata = OpfMetadata(
                title = titles.firstNotNullOfOrNull { clean(it, OpfLimits.MAX_TITLE_CHARS) },
                authors = authors(),
                language = languages.firstNotNullOfOrNull { clean(it, OpfLimits.MAX_LANGUAGE_CHARS) },
                series = series?.name,
                seriesIndex = series?.index,
                coverId = named[COVER_META]?.let { clean(it) },
            ),
            manifest = manifest.toMap(),
            spine = spine.toList(),
            ncxId = ncxId,
        )
    }

    private fun dublinCore(parser: XmlPullParser) {
        when (parser.name) {
            "title" -> titles += XmlDocuments.textOf(parser)
            "language" -> languages += XmlDocuments.textOf(parser)
            "creator" -> {
                // los atributos antes que el texto: leer el texto mueve el parser al cierre
                val id = XmlDocuments.attribute(parser, "id")
                val role = XmlDocuments.attribute(parser, "role")
                creators += Creator(id, clean(XmlDocuments.textOf(parser), OpfLimits.MAX_NAME_CHARS), role)
            }
        }
    }

    private fun meta(parser: XmlPullParser) {
        val name = XmlDocuments.attribute(parser, "name")
        val content = XmlDocuments.attribute(parser, "content")
        if (name != null && content != null) named.putIfAbsent(name, content)
        val property = XmlDocuments.attribute(parser, "property") ?: return
        val id = XmlDocuments.attribute(parser, "id")
        val refines = XmlDocuments.attribute(parser, "refines")?.removePrefix("#")
        val value = clean(XmlDocuments.textOf(parser)).orEmpty()
        when {
            refines != null -> refinements.getOrPut(refines) { HashMap() }.putIfAbsent(property, value)
            property == BELONGS_TO_COLLECTION -> collections += SeriesCollection(id, value)
        }
    }

    private fun item(parser: XmlPullParser) {
        val id = XmlDocuments.attribute(parser, "id") ?: return
        val path = XmlDocuments.attribute(parser, "href")?.let { EpubPaths.resolve(directory, it) } ?: return
        val type = XmlDocuments.attribute(parser, "media-type")?.lowercase()
        val properties = XmlDocuments.attribute(parser, "properties").orEmpty().split(WHITESPACE)
        manifest.putIfAbsent(id, ManifestItem(id, path, type, properties.filter { it.isNotEmpty() }.toSet()))
    }

    private fun itemref(parser: XmlPullParser) {
        val idref = XmlDocuments.attribute(parser, "idref") ?: return
        spine += SpineItem(idref, linear = XmlDocuments.attribute(parser, "linear") != "no")
    }

    /**
     * Los autores: los `dc:creator` con el papel `aut` o sin papel —en `opf:role` (EPUB 2) o en un
     * `refines` con `role` (EPUB 3)—. Si el fichero no marca a ninguno como autor, todos. Uno cuyo nombre pasa
     * del tope no cuenta, y con más de [OpfLimits.MAX_AUTHORS] no se toma ninguno ([OpfMetadata]).
     */
    private fun authors(): List<String> {
        val withName = creators.filter { it.name != null }
        val authors = withName.filter { roleOf(it).let { role -> role == null || role == AUTHOR_ROLE } }
        val names = authors.ifEmpty { withName }.mapNotNull { it.name }.distinct()
        return names.takeIf { it.size <= OpfLimits.MAX_AUTHORS }.orEmpty()
    }

    private fun roleOf(creator: Creator): String? = (creator.role ?: refined(creator.id, ROLE))?.lowercase()

    /** El valor de la propiedad [property] con que un `<meta refines>` refina el elemento [id]. */
    private fun refined(
        id: String?,
        property: String,
    ): String? = id?.let { refinements[it]?.get(property) }

    /**
     * La serie: la de calibre (`calibre:series` y `calibre:series_index`) y, si no hay, la colección de EPUB 3
     * (`belongs-to-collection`, preferida la de `collection-type` «series») con su `group-position`.
     */
    private fun series(): Series? {
        val calibre = named[CALIBRE_SERIES]?.let { clean(it, OpfLimits.MAX_NAME_CHARS) }
        if (calibre != null) return Series(calibre, indexOf(named[CALIBRE_SERIES_INDEX]))
        val collection = collections.firstOrNull { refined(it.id, COLLECTION_TYPE) == SERIES }
            ?: collections.firstOrNull()
        return collection?.let { found ->
            clean(found.name, OpfLimits.MAX_NAME_CHARS)?.let { Series(it, indexOf(refined(found.id, GROUP_POSITION))) }
        }
    }

    private class Creator(
        val id: String?,
        val name: String?,
        val role: String?,
    )

    private class SeriesCollection(
        val id: String?,
        val name: String,
    )

    private class Series(
        val name: String,
        val index: Double?,
    )

    private companion object {
        const val DUBLIN_CORE = "http://purl.org/dc/elements/1.1/"
        const val COVER_META = "cover"
        const val AUTHOR_ROLE = "aut"
        const val ROLE = "role"
        const val CALIBRE_SERIES = "calibre:series"
        const val CALIBRE_SERIES_INDEX = "calibre:series_index"
        const val BELONGS_TO_COLLECTION = "belongs-to-collection"
        const val COLLECTION_TYPE = "collection-type"
        const val GROUP_POSITION = "group-position"
        const val SERIES = "series"
        val WHITESPACE = Regex("\\s+")

        /** Sin espacios de más; null si no queda nada o si pasa de [max] caracteres. */
        fun clean(
            text: String,
            max: Int = Int.MAX_VALUE,
        ): String? = text.replace(WHITESPACE, " ").trim().takeIf { it.isNotEmpty() && it.length <= max }

        /** Un número de serie: «2», «2.0», «2.5»; null si no lo es o no es finito («NaN», «Infinity», «1e999»). */
        fun indexOf(text: String?): Double? = text?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}

/** Los topes de longitud de los metadatos del OPF ([OpfMetadata]), en caracteres. Son conjeturas 🟦. */
internal object OpfLimits {
    /** Un título con su subtítulo rara vez pasa de doscientos: el tope deja de sobra. */
    const val MAX_TITLE_CHARS = 500

    /** Un nombre de autor o de serie. */
    const val MAX_NAME_CHARS = 200

    /** Una etiqueta de idioma BCP 47: RFC 5646 §4.4.1 pide admitir al menos 35. */
    const val MAX_LANGUAGE_CHARS = 35

    /** Una antología con muchos autores cabe; una lista de miles no es una lista de autores. */
    const val MAX_AUTHORS = 20
}
