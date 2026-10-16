package app.lectio.feature.home

import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.engine.adaptive.LevelDefinition

/*
 * El inicio (docs/07 §8): valores de presentación, sin objetos del dominio, para que la pantalla se
 * pueda probar y capturar sin dominio (docs/02 §3.1). Ningún WPM: el inicio no enseña ninguno.
 */

/**
 * «Entrenar» (docs/02 §4, fase 5): el nivel vigente del perfil con su palanca, «Nivel 3 · Guía 2»,
 * que es lo único que el inicio dice del programa. La definición es una fila de la tabla de
 * docs/07 §6, datos y nada más.
 */
data class TrainCard(val level: LevelDefinition)

/**
 * La lectura de un texto sin terminar que se ofrece retomar (docs/10 §103d): la sesión abierta con
 * actividad guardada en los últimos 30 minutos (docs/10 §103), y no hace 30 minutos que
 * empezó.
 */
data class ResumeCard(
    val sessionId: String,
    val textId: String,
    /** null si el texto ya no está: la pantalla dice «Sin título». */
    val title: String?,
    val wordsRead: Int,
    /**
     * Retomarla sigue encadenando trozos (fase 9): es una sesión libre, sin nivel, de un texto propio.
     * Una del programa o de un texto curado se retoma trozo a trozo, y una de un texto que ya no está en
     * la biblioteca también, porque no se sabe si era curado. No cambia lo que la tarjeta dice: solo
     * adónde lleva «Retomar».
     */
    val continuous: Boolean = false,
)

/**
 * Una sesión con plan sin terminar que se ofrece retomar (docs/02 §4 y docs/10 §103): qué es y por
 * dónde va, «Sesión completa · paso 5 de 11». Se retoma por su anfitrión, que sigue por el primer paso
 * pendiente; no nombra ningún texto, porque sus pasos leen varios.
 *
 * @property nextStep el paso que toca, desde 1; null si ya no queda ninguno y solo falta cerrarla (la
 *   app murió entre el último paso y la fatiga).
 * @property stepCount cuántos pasos tiene el plan; null con [nextStep] null.
 */
data class PlanResumeCard(
    val sessionId: String,
    val kind: SessionPlanKind,
    val nextStep: Int?,
    val stepCount: Int?,
) {
    init {
        require(kind != SessionPlanKind.READING) { "una lectura de un texto se retoma con su ResumeCard, no con plan" }
    }
}

/**
 * «Seguir leyendo»: el trozo que toca del texto leído más recientemente sin terminar (docs/10 §70d).
 * No es lo mismo que retomar: aquella sesión se quedó abierta, esta empieza una nueva.
 *
 * En un texto propio es **de corrido** (fase 9): el lector sigue por la palabra exacta donde se quedó y
 * encadena los trozos sin resumen ni preguntas, y la tarjeta dice dónde está eso en el libro —capítulo,
 * página y porcentaje— en lugar de qué trozo toca. En uno curado sigue siendo trozo a trozo, porque su
 * primera lectura gasta preguntas que solo sirven como medida (docs/06 §2.5).
 */
data class ContinueCard(
    val textId: String,
    val segmentId: String,
    val title: String,
    /** El título del capítulo; vacío en un texto sin títulos (docs/10 §65b). */
    val chapter: String,
    /** Desde 1. */
    val chunkNumber: Int,
    val chunkCount: Int,
    /** «Seguir» lee de corrido: el texto es propio. */
    val continuous: Boolean = false,
    /**
     * Dónde sigue la lectura en el libro, con la palabra del marcador. Nunca «terminado»: si hay tarjeta
     * es que queda algún trozo sin leer. La pantalla lo enseña solo de corrido; trozo a trozo enseña el
     * trozo, que es lo que se va a leer.
     */
    val place: BookPlaceLabel? = null,
)

/** Un texto reciente de la biblioteca: tocarlo abre su ficha, no el lector. */
data class RecentText(
    val textId: String,
    val title: String,
    val author: String?,
    val genre: TextGenre,
    val words: Int,
    /** Dificultad compuesta 0..1 (docs/04 §5.3); la pantalla la enseña en tramos. */
    val difficulty: Double,
)

data class HomeUiState(
    val loading: Boolean = true,
    /** El subtítulo de la entrada «Entrenar»; null mientras el perfil no ha llegado. */
    val train: TrainCard? = null,
    val resume: ResumeCard? = null,
    /** La sesión con plan que se puede retomar; como mucho hay una de las dos tarjetas. */
    val resumePlan: PlanResumeCard? = null,
    val continueReading: ContinueCard? = null,
    /** Los más recientes, no la biblioteca entera: para eso está la biblioteca. */
    val recent: List<RecentText> = emptyList(),
) {
    /** Todavía no hay ningún texto: solo las entradas para conseguir el primero. */
    val empty: Boolean get() = !loading && recent.isEmpty()
}

sealed interface HomeIntent {
    /** «Entrenar»: el plan de la próxima sesión del programa (docs/02 §4). */
    data object Train : HomeIntent

    /** «Perfil y niveles» (docs/07 §6). */
    data object OpenProfile : HomeIntent

    /**
     * «Estadísticas»: el panel de docs/07 §8.1–8.3, en la barra superior junto al perfil y a los ajustes
     * (decidido el 26-09-2026).
     *
     * Es la **única** entrada que no exige haber terminado una sesión: hasta la fase 7 al panel solo se
     * llegaba por el «Ver detalle» del resumen (docs/07 §7.4), que solo existe justo después de cerrar una
     * sesión y guardar la fatiga, así que recién instalada la app no había forma de abrirlo. Es la misma
     * forma del defecto que G293 dejó escrita, un paso más allá: declarado ≠ alcanzable, y alcanzable ≠
     * usable.
     */
    data object OpenStats : HomeIntent

    data object OpenLibrary : HomeIntent

    /** Importar un PDF, un EPUB, un TXT o un Markdown (docs/05 §2). */
    data object ImportFile : HomeIntent

    data object PasteText : HomeIntent

    /** Abre la ficha del texto en la biblioteca. */
    data class OpenText(val textId: String) : HomeIntent

    /**
     * «Seguir leyendo»: de corrido en un texto propio, desde la palabra del marcador; el trozo que propone
     * en uno curado (ver [ContinueCard]).
     */
    data object ContinueReading : HomeIntent

    /** Retoma la sesión sin terminar (docs/10 §103d); de corrido si lo dice [ResumeCard.continuous]. */
    data object Resume : HomeIntent

    /** Retoma la sesión con plan sin terminar, por su anfitrión (docs/02 §4). */
    data object ResumePlan : HomeIntent

    /** «Ejercicios»: los de campo visual y procesamiento y el calentamiento, sueltos (docs/07 §4–§5). */
    data object OpenDrills : HomeIntent

    /**
     * «Experimentos»: la lista de los cinco del catálogo, con lo que se puede hacer hoy con cada uno
     * (docs/08 §2–§3, fase 8).
     *
     * Es la **única** entrada, y está aquí por lo mismo que [OpenStats]: es un destino de primer nivel
     * (docs/02 §4) y tiene que alcanzarse cuando quieras. Colgarlo de otra pantalla lo dejaría
     * «alcanzable» —alguien navegaría a él— y no usable, que es el tercer paso del defecto de G293 y
     * G326. Este destino llevaba registrado desde la fase 0 sobre una pantalla vacía.
     */
    data object OpenExperiments : HomeIntent

    data object OpenSettings : HomeIntent
}
