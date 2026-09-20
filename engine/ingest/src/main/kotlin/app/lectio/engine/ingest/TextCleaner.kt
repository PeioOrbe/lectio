package app.lectio.engine.ingest

/**
 * Un limpiador de la cadena (docs/05 §3). Recibe el documento como lo dejó el anterior y devuelve
 * el suyo, con lo que quitó y lo que cambió para que la pantalla de revisión pueda enseñarlo y
 * deshacerlo (§4). Un limpiador no lee ajustes ni decisiones del usuario por su cuenta: los recibe
 * al construirse, y la cadena se vuelve a ejecutar entera cuando cambian.
 *
 * El esbozo de docs/05 §1 llevaba también `label`, el texto que ve el usuario. Aquí no: el motor no
 * tiene cadenas de interfaz, y la pantalla traduce [id] con sus recursos (español e inglés).
 */
interface TextCleaner {
    /** Uno de [CleanerIds]: estable, porque la revisión recuerda por él qué limpiadores se apagaron. */
    val id: String

    fun clean(doc: DocumentModel): CleanResult
}

data class CleanResult(
    val doc: DocumentModel,
    val removed: List<RemovedSpan> = emptyList(),
    val changed: List<ChangedSpan> = emptyList(),
    /** 0..1. Por debajo de [LOW_CONFIDENCE], la revisión pide al usuario que lo confirme. */
    val confidence: Double = 1.0,
    /**
     * La cifra que la revisión pone junto al limpiador: «12 eliminados», «23 unidas», «41 saltos».
     * Por defecto, lo quitado más lo cambiado que sí se aplicó.
     */
    val affected: Int = removed.size + changed.count { it.applied },
) {
    companion object {
        const val LOW_CONFIDENCE = 0.7
    }
}

/** Texto que un limpiador quitó del cuerpo, o apartó de él (notas, bibliografía, títulos). */
data class RemovedSpan(
    val cleanerId: String,
    /** [Page.index] de la página donde estaba. */
    val pageIndex: Int,
    val text: String,
)

/**
 * Un cambio dentro del texto. Los que el limpiador no se atreve a aplicar solo (confianza menor
 * que [CleanResult.LOW_CONFIDENCE], docs/10 §62b) llegan con [applied] a false: son propuestas que
 * la revisión resalta y que el usuario confirma en bloque.
 */
data class ChangedSpan(
    val cleanerId: String,
    /**
     * Identifica el cambio entre dos ejecuciones de la cadena sobre el mismo documento extraído: la
     * revisión guarda por él la decisión del usuario sobre ese cambio concreto.
     */
    val key: String,
    val pageIndex: Int,
    val before: String,
    val after: String,
    val confidence: Double,
    val applied: Boolean,
)

/**
 * Los identificadores de los limpiadores, en el orden en que se aplican.
 *
 * El orden **no** es el de los apartados de docs/05 §3, aunque el documento dijera que se aplican
 * «en este orden»: las columnas (§3.6) tienen que reordenar las líneas antes de que nadie una
 * líneas consecutivas, y las notas al pie (§3.8), que están al final de cada página, tienen que
 * apartarse antes de unir el final de una página con el principio de la siguiente. Los títulos
 * (§3.7) van antes que la bibliografía, que se detecta por su título, y antes que las uniones,
 * para que un título no se pegue al párrafo de al lado. Corregido al abrir la fase 2 (19-09-2026).
 */
object CleanerIds {
    /** §3.1: comillas, guiones, espacios, ligaduras, controles y NFC. */
    const val NORMALIZE = "normalize"

    /** §3.2: encabezados y pies repetidos, por posición y repetición. */
    const val HEADERS_FOOTERS = "headers-footers"

    /** §3.3: números de página en secuencia. */
    const val PAGE_NUMBERS = "page-numbers"

    /** §3.6: dos columnas, por el histograma de las x de inicio de línea. */
    const val COLUMNS = "columns"

    /** §3.8: notas al pie y llamadas voladas. */
    const val FOOTNOTES = "footnotes"

    /** §3.7: títulos de sección. */
    const val HEADINGS = "headings"

    /** §3.8: bibliografía y referencias. */
    const val BIBLIOGRAPHY = "bibliography"

    /** §3.4: palabras cortadas por guion a final de línea. */
    const val HYPHENATION = "hyphenation"

    /** §3.5: reconstrucción de párrafos. */
    const val PARAGRAPHS = "paragraphs"

    val ORDER: List<String> = listOf(
        NORMALIZE,
        HEADERS_FOOTERS,
        PAGE_NUMBERS,
        COLUMNS,
        FOOTNOTES,
        HEADINGS,
        BIBLIOGRAPHY,
        HYPHENATION,
        PARAGRAPHS,
    )
}
