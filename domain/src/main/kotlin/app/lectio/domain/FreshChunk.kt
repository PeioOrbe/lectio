package app.lectio.domain

/*
 * Qué trozo se puede medir (fase 11, capa E, G669): una lectura medida de un trozo cuyo principio ya se
 * leyó —en páginas, de corrido o a medias en otra sesión— empezaría desde la palabra 0 con parte del trozo ya
 * leída, y no sería una primera lectura. Si lo leído antes fue en páginas, además queda fuera del análisis y del
 * adaptativo (la sexta causa, G676, `readInPagesBefore`); si fue en otro modo, entra con eso dentro. «Medir»
 * propone uno que nadie ha empezado.
 */

/**
 * Lo que la pestaña «Medir» propone (G669). [fresh]: el trozo que «Medir» abre, sin leer y sin ninguna
 * palabra leída; null si no queda ninguno así o si el texto está terminado. [startedMarker]: el trozo de
 * «Seguir leyendo» cuando ya tiene palabras leídas y por eso no es [fresh] («El trozo 3 ya lo empezaste: leído
 * ahora no sería una primera lectura…»); null si es [fresh] o no hay marcador.
 */
data class MeasureChoice(
    val fresh: ChunkEntry?,
    val startedMarker: ChunkEntry?,
)

/**
 * El primer trozo **sin leer y sin ninguna palabra leída** (G669): [SessionRepository.lastWordReadIn] null,
 * es decir, ningún fragmento con palabra de ninguna sesión ni de ningún modo, las lecturas en páginas
 * incluidas. Se busca desde el de «Seguir leyendo» ([ReadingSuggestion.continueWith]) hacia delante y, si
 * detrás no queda ninguno, desde el principio, como la regla de seguir.
 *
 * Pregunta trozo a trozo y para en el primero que vale: en una lectura en orden son una o dos consultas, y
 * en el peor caso (todos los sin leer empezados) una por trozo. Un texto terminado da los dos null sin
 * preguntar nada. Vale para un curado (su único trozo) y para un texto propio.
 */
class FindFreshChunk(private val sessions: SessionRepository) {
    suspend operator fun invoke(overview: TextOverview): MeasureChoice {
        val marker = overview.suggestion.continueWith ?: return MeasureChoice(fresh = null, startedMarker = null)
        val (before, from) = overview.chunks.filter { !it.read }.partition { it.position < marker.position }
        val queue = from + before
        val fresh = queue.firstOrNull { sessions.lastWordReadIn(it.segment.id) == null }
        // el del marcador va el primero de la cola (nunca está leído): si no es el propuesto, tenía palabras
        val markerStarted = queue.firstOrNull()?.segment?.id == marker.segment.id &&
            fresh?.segment?.id != marker.segment.id
        return MeasureChoice(fresh = fresh, startedMarker = marker.takeIf { markerStarted })
    }
}
