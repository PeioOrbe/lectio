package app.lectio.domain

import app.lectio.core.model.TextRecord

/**
 * Qué textos se abren en el lector cómodo (fase 11, G579): los propios que siguen en la biblioteca. **Un
 * curado no se abre en páginas por ningún camino.**
 *
 * Lo decide el lector **con el texto delante**, como `ContinuousReading.applies` decide si una lectura va de
 * corrido, y no la pantalla que ofrece el botón: una ruta restaurada tras matar el proceso, un enlace o un
 * destino escrito a mano llegan al lector sin pasar por esa pantalla. Si no aplica, el lector dice por qué
 * ([refusalOf]) y vuelve, sin abrir sesión.
 *
 * - **Un curado nunca**: su primera lectura gasta variantes de preguntas que solo sirven como medida (docs/06
 *   §2.5, CLAUDE.md regla 8), y leerlo a gusto antes de medirlo lo dejaría leído para la medida. Un texto
 *   reservado para la línea base o la transferencia es siempre curado (`TextRecord.reservedFor`), así que
 *   esta misma regla lo cubre.
 * - **Un texto quitado de la biblioteca tampoco**: sigue en la base para que sus sesiones digan qué leyeron
 *   (docs/03 §2.1), y abrirlo en páginas abriría sesiones nuevas sobre lo que se quitó.
 */
object ComfortReading {
    /** Si [text] se abre en el lector cómodo. */
    fun applies(text: TextRecord): Boolean = !text.isCurated && text.removedAt == null

    /**
     * Por qué [text] no se abre en el lector cómodo, o null si se abre ([applies]). Un curado quitado —que no
     * debería existir, porque un curado no se quita— dice que es curado: es la razón que no se arregla.
     */
    fun refusalOf(text: TextRecord): ComfortRefusal? = when {
        text.isCurated -> ComfortRefusal.CURATED
        text.removedAt != null -> ComfortRefusal.REMOVED
        else -> null
    }
}

/** Por qué un texto no se abre en el lector cómodo ([ComfortReading.refusalOf]); cada una se dice distinto. */
enum class ComfortRefusal {
    /** Es del corpus curado: se lee trozo a trozo, con sus preguntas, porque es una medida. */
    CURATED,

    /** Se quitó de la biblioteca: se devuelve a ella antes de leerlo. */
    REMOVED,
}
