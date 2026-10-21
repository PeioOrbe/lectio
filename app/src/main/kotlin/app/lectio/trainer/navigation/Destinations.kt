package app.lectio.trainer.navigation

import kotlinx.serialization.Serializable

// Destinos de docs/02 §4, con rutas tipadas (docs/10 §22a). Desde la fase 8 **todos** tienen su módulo
// :feature:*: la pantalla vacía que enseñaban los declarados antes que su pantalla se fue con el último
// que la usaba, `Experiments` (NavHostWiringTest, donde `WITHOUT_MODULE` está vacía).

@Serializable
data object Home

/**
 * Pegar un texto (docs/08 §8, fase 1). Con [shared], el texto que otra app compartió con Lectio
 * (docs/05 §2.4), que espera en `MainViewModel`: no viaja en la ruta.
 */
@Serializable
data class Import(val shared: Boolean = false)

/**
 * Importar un fichero (docs/05, fase 2): PDF, TXT o Markdown, con su revisión. Sin [uri] se abre el
 * selector del sistema; con ella, el fichero que otra app compartió o uno nuevo de la carpeta vigilada.
 *
 * Con [watchedDocumentId] (fase 11, G649), [uri] es ese documento de la carpeta vigilada, y la importación lo da por
 * visto al guardarlo —solo si lo que se guarda es ese fichero—. `ImportFileViewModel` lo lee del `SavedStateHandle`
 * **con esta misma clave** (`WATCHED_DOCUMENT_ID`): renombrarla compila y deja el documento como nuevo para siempre, y
 * lo que lo nota es `LectioNavGraphTest`. Se llega con `importWatched`.
 */
@Serializable
data class ImportFile(
    val uri: String? = null,
    val watchedDocumentId: String? = null,
)

/** La ficha de un texto: capítulos, trozos, seguir o repetir (docs/10 §70d). */
@Serializable
data class TextDetail(val textId: String)

/**
 * El lector, sobre un trozo de un texto (fase 2: se lee por trozos, docs/05 §5); con [sessionId]
 * retoma una sesión abierta (docs/10 §103d), con su trozo.
 *
 * Con [sessionId] y [stepIndex] lee **ese paso** de una sesión con plan (docs/02 §4): el
 * texto, el trozo, el modo y la configuración salen del paso, y [textId] y [segmentId] —los del paso, que
 * los pone `StepRoutes`— solo dicen cuál es. Al terminar no cierra la sesión: marca el paso y vuelve al
 * anfitrión (`TrainingSession`).
 */
@Serializable
data class Reader(
    val textId: String,
    val segmentId: String? = null,
    val sessionId: String? = null,
    /**
     * **Modo 5 — fijaciones guiadas** (docs/07 §2.3): el mismo lector, sobre una página que no se
     * mueve y con una zona que avanza. Al retomar una sesión no hace falta: manda la sesión.
     */
    val guided: Boolean = false,
    /**
     * Una sesión del programa de niveles (docs/07 §6, fase 5): el nivel que la planificó desde
     * «Entrenar». Impone el modo 5 con la presentación del nivel y, al terminar, el cuestionario.
     */
    val levelId: Int? = null,
    val stepIndex: Int? = null,
    /**
     * **Leer de corrido** (fase 9): al acabar un trozo empieza el siguiente dentro del mismo lector, sin
     * resumen ni preguntas, y al parar sale el resumen de la tanda. Es lo que hace «Seguir leyendo» sobre un
     * texto **propio** —la tarjeta del inicio, «Retomar» de una lectura libre suya y el botón principal de la
     * ficha— y lo que abre un texto recién importado o pegado. No es un ajuste ni va al snapshot: encadenar no
     * cambia cómo se presenta ninguna sesión, y cada trozo sigue siendo su propia sesión.
     *
     * Es una **petición**, y quien decide si vale es el lector (`ContinuousReading.applies`): nunca va de
     * corrido un texto curado —su primera lectura gasta variantes que solo sirven para medir—, una sesión
     * del programa con [levelId], ni un paso de una sesión con plan. Con ella el lector elige el trozo por el
     * marcador del libro y no mira [segmentId], así que quien la pide no tiene que saber por dónde va.
     */
    val continuous: Boolean = false,
    /**
     * **Entrenar desde una palabra** (fase 11): «Entrenar desde aquí» en el lector en páginas pide leer de
     * corrido el trozo [segmentId] desde esta palabra, contada desde 0 dentro del trozo —la primera de la
     * página a la vista (G627)—, en vez de desde el marcador. Solo vale con [continuous] y sin [sessionId], y
     * una entrada restaurada tras matar el proceso no la vuelve a usar: retoma la sesión que abrió. No va al
     * snapshot: dice dónde empezar, no cómo se presenta.
     */
    val startWord: Int? = null,
)

/**
 * **Modo 1 — lectura convencional** (docs/07 §2.4): texto maquetado, cronometrado y sin ritmo
 * impuesto. Es la condición de control de docs/08 §3 y lo que lee la línea base.
 *
 * [origin] es el `SessionOrigin` por su nombre: `FREE` cuando lo elige el lector y `BASELINE`
 * cuando lo pide la medida inicial. La sesión lo guarda, y es lo que separa después lo que cuenta
 * de lo que no (docs/03 §2.3).
 *
 * Con [columns] = 2, el texto continuo en dos columnas estrechas (docs/10 §119c, docs/07 §4.1): se abre
 * desde Ejercicios sobre el trozo de «Seguir leyendo». Con [sessionId] y [stepIndex], ese paso de una
 * sesión con plan, como en [Reader]: lo demás sale del paso.
 */
@Serializable
data class Conventional(
    val textId: String,
    val segmentId: String? = null,
    val origin: String = "FREE",
    /** Con marcapasos (docs/07 §2.4): otro modo, `CONVENTIONAL_PACED` (docs/10 §54d). */
    val paced: Boolean = false,
    val sessionId: String? = null,
    val stepIndex: Int? = null,
    val columns: Int = 1,
)

/**
 * El cuestionario de comprensión de una sesión ya cerrada (docs/06 §7, docs/02 §4).
 *
 * [purpose] es el de docs/06 §1 por su nombre, y decide qué generadores son admisibles: entrenar
 * acepta lo que haya, y una línea base o un experimento **solo** corpus curado sin usar. Viaja por
 * la navegación y no por un ajuste para que no se pueda cambiar a mitad de una medida.
 *
 * Con [stepIndex], las preguntas de ese paso `TEST` de una sesión con plan (docs/06 §7),
 * que sigue abierta: entonces [purpose] no cuenta —lo decide el paso— y al terminar se vuelve al
 * anfitrión, no a la fatiga.
 */
@Serializable
data class Comprehension(
    val sessionId: String,
    val blockId: String? = null,
    val purpose: String = "TRAINING",
    val stepIndex: Int? = null,
)

/**
 * La fatiga de una sesión ya cerrada (docs/07 §7.3), después del cuestionario y antes del
 * resumen (docs/02 §4): el ajuste lee el informe, y el orden no es decorativo.
 */
@Serializable
data class Fatigue(val sessionId: String)

/**
 * El resumen de la sesión con «Qué cambia» (docs/07 §7.4): el ajuste del adaptativo explicado y
 * el nivel. Es el último paso del flujo; «Terminar» vuelve a donde se empezó a leer.
 */
@Serializable
data class Adjustment(val sessionId: String)

/**
 * La pantalla donde se responde una **sonda de retención diferida** (docs/06 §7): las preguntas de la
 * ventana de 24 h o de 7 días sobre una lectura de hace días.
 *
 * [probeId] es la fila de `retention_probe`, y es **obligatorio**: una sonda es siempre una en concreto,
 * con su ventana, su lectura y su cita. Por eso viaja como segmento de la ruta y no como parámetro con
 * valor por defecto, y por eso su deep link lleva el identificador dentro:
 * `lectio://retention-probe/{probeId}`, que es lo que abre el aviso del sistema
 * (`RETENTION_PROBE_DEEP_LINK`, en LectioNavHost.kt, y el `<intent-filter>` del manifiesto).
 *
 * No es el destino `Comprehension` con otra ventana, y son dos a propósito: el cuestionario de comprensión
 * escribe en la fila de la sesión y una sonda **no puede** (G311), así que lo que los separa no es qué se
 * pregunta sino dónde acaba la respuesta.
 */
@Serializable
data class RetentionProbe(val probeId: String)

/**
 * **El cuestionario del libro** (fase 9, docs/08 §8): hasta unas quince preguntas sobre lo leído de [textId]
 * (`BookQuizSelection`), de trozos, de capítulos y del libro entero, que escribe un modelo de lenguaje en el PC.
 *
 * **No es una medida**, y por eso es un destino propio y no `Comprehension` con otro `purpose`: sus
 * respuestas viven en `book_quiz_item` y no en `answer`, ni cuelgan de ninguna sesión, así que ninguna media,
 * serie, racha ni adaptativo puede contarlas aunque alguien se olvide de filtrarlas. Tampoco abre ni cierra
 * nada: salir sin entregar deja el cuestionario empezado, y volver con el mismo alcance lo retoma.
 *
 * Se llega por tres caminos. Desde la ficha del texto, **cuando quieras**: es la entrada que
 * `ReachableDestinationsTest` ata por su nombre. Desde el resumen de una tanda de corrido, que lo pone en lugar
 * del lector: el del libro al terminarlo, o el del último capítulo que la tanda dejó leído entero al pararla
 * (fase 11, G609). Y desde el lector en páginas (fase 11), que lo abre **encima**, con atrás de vuelta a la
 * misma página: el de un capítulo desde su página «Fin del capítulo» o desde el índice, y el del libro desde
 * «Fin».
 * `BookQuizViewModel` lee [textId] del `SavedStateHandle` **con esta misma clave**: renombrarla compila y deja
 * la pantalla sin saber de qué libro preguntar, y lo que lo nota es `LectioNavGraphTest`.
 *
 * Con [chapterSegmentId] (fase 11, G595 y G631), el cuestionario **del capítulo** de ese segmento CHAPTER, con
 * las preguntas de lo leído de él: otro alcance del mismo cuestionario, que tampoco es una medida. Sin él, el
 * del libro. `BookQuizViewModel` lo lee con esta misma clave, `savedState["chapterSegmentId"]`.
 */
@Serializable
data class BookQuiz(
    val textId: String,
    val chapterSegmentId: String? = null,
)

/**
 * **El lector en páginas** (fase 11, el lector cómodo): el texto propio [textId] leído página a página, a gusto y
 * **fuera de la medida** (`ReadingMode.COMFORT`, G577): no es una condición de lectura, no pasa por el adaptativo
 * y al salir no deja resumen ni preguntas. Aterriza en el marcador del libro, el mismo que «Seguir leyendo»; con
 * [bodyOffset], en la página de ese offset del cuerpo, solo la primera vez que esta entrada aterriza.
 *
 * Se llega desde la ficha («Leer en páginas»). Desde aquí, «Entrenar desde aquí» abre el RSVP de corrido encima,
 * y al pararlo el RSVP apunta en **esta entrada** dónde se quedó (G628), para que al volver se aterrice ahí; y los
 * cuestionarios del capítulo y del libro se abren encima, con atrás de vuelta a la misma página. Un texto curado o
 * quitado no se abre aunque se llegue aquí por una ruta restaurada: el lector dice por qué y vuelve (G579).
 */
@Serializable
data class BookReader(
    val textId: String,
    val bodyOffset: Int? = null,
)

/** El bloque de calibración de docs/08 §7; también por el deep link `lectio://calibration`, que usa `/timing`. */
@Serializable
data object Calibration

@Serializable
data object Settings

/**
 * La biblioteca (docs/05 §6, fase 11 capa E). Con [author] o [series], abre en esa pestaña con el grupo de ese autor o
 * esa serie (G661): son los enlaces de la ficha, por `showInLibrary`. `LibraryViewModel` los lee del
 * `SavedStateHandle` **con estas mismas claves** (`AUTHOR`, `SERIES`), una vez al crearse.
 */
@Serializable
data class Library(
    val author: String? = null,
    val series: String? = null,
)

@Serializable
data object Train

/**
 * El anfitrión de una sesión con plan (docs/02 §4): pregunta qué paso toca, lo enseña y abre
 * su pantalla; cada paso vuelve a uno nuevo, que vuelve a preguntar a la base. Se llega desde «Entrenar»
 * al empezar la sesión y desde el inicio al retomarla.
 */
@Serializable
data class TrainingSession(val sessionId: String)

/** Los ejercicios (docs/07 §4–§5, fase 6): la lista de los ocho y el calentamiento. */
@Serializable
data object Drills

/**
 * Una pasada de un ejercicio (docs/02 §4). [drillType] es el `DrillType` por su nombre. Sin
 * [sessionId] es práctica libre; con [sessionId] y [stepIndex], ese paso de esa sesión con plan, que al
 * terminar no cierra la sesión: marca el paso y vuelve al anfitrión.
 */
@Serializable
data class DrillRun(
    val drillType: String,
    val sessionId: String? = null,
    val stepIndex: Int? = null,
)

/**
 * El calentamiento visual (docs/10 §120 b+d): [minutes] minutos, 2 en la sesión completa y en la práctica
 * libre, 1 en la corta. Con [sessionId] y [stepIndex], ese paso de esa sesión.
 */
@Serializable
data class Warmup(
    val sessionId: String? = null,
    val stepIndex: Int? = null,
    val minutes: Int = 2,
)

/**
 * El panel y las estadísticas (docs/07 §8). **El destino dice con qué mitad se abre**, porque sus dos
 * entradas no preguntan lo mismo: la del inicio quiere el panel agregado, y «Ver detalle» del resumen
 * (§7.4) pregunta por **esa** sesión y tenía que recibir el panel del grupo con más observaciones.
 */
@Serializable
data class Stats(val openSessions: Boolean = false)

/**
 * La lista de los cinco experimentos del catálogo (docs/08 §2–§3): qué compara cada uno, qué se puede
 * hacer hoy con él, los que ya están preregistrados y la tarjeta de la ronda de transferencia.
 *
 * Es un destino de **primer nivel** (docs/02 §4) y se llega a él desde el inicio, **cuando quieras**, no
 * como consecuencia de haber terminado otra cosa. La lección es de G293 y G326, y va en tres pasos:
 * declarado no es registrado, registrado no es enlazado y enlazado no es usable. Este destino los recorrió
 * los tres: estuvo declarado desde la fase 0, registrado sobre una pantalla vacía hasta la fase 8, y
 * `ReachableDestinationsTest` lo llevaba nombrado como excepción hasta que el inicio le dio su entrada.
 */
@Serializable
data object Experiments

/**
 * El preregistro de un experimento (docs/08 §2), sobre la plantilla [templateId].
 *
 * [templateId] es un `ExperimentId` **por su nombre** y no el enum: `ExperimentId` no es `@Serializable` y
 * una ruta tipada lleva primitivos. `SetupViewModel` lo lee del `SavedStateHandle` **con esta misma
 * clave**, que se indexa por texto: renombrar la propiedad compila y deja la pantalla sin saber qué
 * plantilla abrir. Lo que lo nota es `LectioNavGraphTest`.
 *
 * Lo que se escribe aquí **nace bloqueado** (docs/10 §129a): no hay borrador, y ni la hipótesis ni la
 * predicción tienen camino de escritura en ninguna consulta de ningún DAO. Por eso el formulario no
 * vuelve a abrirse nunca sobre un experimento ya escrito: al preregistrar, [ExperimentRun] lo **sustituye**
 * en la pila, y atrás vuelve a la lista.
 */
@Serializable
data class ExperimentSetup(val templateId: String)

/**
 * Un experimento preregistrado con su informe (docs/08 §3.2), el de la fila [runId], que es el
 * `ExperimentRunRecord.id` y ya es texto. `RunViewModel` lo lee del `SavedStateHandle` con esta clave.
 *
 * **Son el experimento y su informe en una sola pantalla**, y no los dos destinos que dibuja docs/02 §4
 * (`ExperimentRun → ExperimentReport`). La desviación es consciente: el informe de un experimento a
 * medias **es** su progreso, y los mismos números con dos nombres serían dos pantallas que se
 * contradicen el día que una se quede atrás (docs/09 §15).
 */
@Serializable
data class ExperimentRun(val runId: String)

@Serializable
data object Profile
