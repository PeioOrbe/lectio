package app.lectio.qgen.api

import app.lectio.core.model.SummaryLevel

/**
 * A qué servidor y a qué modelo se le pide (docs/10 §146): los dos los pone el usuario en Ajustes.
 *
 * [serverUrl] es la `RemoteEndpoint.baseUrl` —esquema, host y puerto, sin ruta—. Quien construye el
 * destino ya la ha pasado por `RemoteEndpoint`, y el adaptador **la vuelve a comprobar antes de abrir
 * cada conexión**: http solo a la red local (regla 7). La política de red no se fía de quien llama.
 */
data class RemoteModelTarget(
    val serverUrl: String,
    val model: String,
)

/**
 * Lo que se envía por un trozo: **el trozo y el resumen de lo anterior de su capítulo, nada más**
 * (docs/10 §148b).
 */
data class ChunkDigestRequest(
    /**
     * El cuerpo del trozo **sin `trim`**: `texto.substring(segment.charStart, segment.charEnd)`.
     *
     * Es la misma unidad que [GeneratedQuestion.sourceCharStart] (docs/06 §2.2): la evidencia que
     * vuelva se cuenta sobre este `String` exacto. Recortarlo antes de enviarlo desplazaría todas las
     * citas del trozo tantos caracteres como blancos tuviera delante, y la pantalla de corrección
     * enseñaría otro pasaje.
     */
    val body: String,
    /** El título del capítulo del trozo, o `""` en un texto sin títulos. */
    val chapterLabel: String,
    /**
     * Los resúmenes ya hechos de los trozos anteriores **del mismo capítulo**, del más antiguo al más
     * reciente, y tres como mucho (`SummaryPlanner.MAX_PREVIOUS_SUMMARIES`, una cifra 🟦). Son lo
     * primero que se quita si el trozo no cabe en el contexto.
     */
    val previousSummaries: List<String>,
    /** El de `text.language`: el prompt está en español y pide escribir en este idioma. */
    val language: String,
    /** El `contentHash` del trozo. Solo entra en las semillas (ver [attempt]). */
    val segmentHash: String,
    /**
     * Los intentos de contenido que la fila ya ha gastado, desde 0. Entra en las semillas junto con
     * [segmentHash] y el nivel —nada de aleatoriedad sin semilla, y la semilla se reconstruye desde la
     * fila, sin columna propia—, y entra para que un reintento no repita exactamente la salida mala
     * que lo provocó.
     */
    val attempt: Int,
)

/** Una parte de un capítulo o del libro: su etiqueta y **su resumen**, nunca su texto (docs/10 §148b). */
data class DigestPart(
    val label: String,
    val summary: String,
)

/**
 * Lo que se envía por un capítulo o por el libro: **solo resúmenes** (docs/10 §148b). El capítulo
 * recibe los de sus trozos; el libro, los de sus capítulos, o los de sus trozos si el texto no tiene
 * nivel de capítulo.
 *
 * [SummaryLevel.CHUNK] no se admite, y no por forma: un trozo se resume desde su cuerpo y sus
 * preguntas llevan evidencia sobre él, que es [ChunkDigestRequest]. Aquí el modelo no ve ningún
 * texto, y las preguntas de capítulo y de libro no llevan evidencia.
 */
data class DigestRequest(
    val level: SummaryLevel,
    val bookTitle: String,
    /** El título del capítulo; `""` en [SummaryLevel.BOOK]. */
    val chapterLabel: String,
    val parts: List<DigestPart>,
    val language: String,
    /** El `contentHash` del capítulo o, en el libro, el del texto entero (`text.contentHash`). */
    val segmentHash: String,
    /** Como [ChunkDigestRequest.attempt]. */
    val attempt: Int,
) {
    init {
        require(level != SummaryLevel.CHUNK) { "un trozo se pide con ChunkDigestRequest, con su cuerpo" }
    }
}

/**
 * Lo que devuelve el modelo por una unidad, ya pasado por todos los filtros del adaptador.
 *
 * [questions] son las que quedan **después** de la puerta de calidad de docs/06 §3.3, del filtro de
 * trivialidades y de la segunda llamada que comprueba cada clave (docs/10 §146), y puede estar vacía:
 * un resumen sin ninguna pregunta utilizable sigue siendo un resumen, y el capítulo lo necesita para
 * el suyo. Las de un trozo llevan evidencia sobre [ChunkDigestRequest.body], salvo las de
 * `MAIN_IDEA`, que no la llevan nunca (docs/06 §2.2); las de capítulo y de libro, ninguna.
 *
 * [discarded] cuenta por qué cayeron las demás, por el nombre del motivo —un [Rejection] o uno del
 * adaptador—, porque «no quedó ninguna» y «no quedó ninguna porque todas marcaban mal la clave» no se
 * arreglan igual.
 */
data class ModelDigest(
    val summary: String,
    val questions: List<GeneratedQuestion>,
    /** El modelo que contestó, tal como lo nombra la respuesta del servidor. Es el que se guarda. */
    val model: String,
    val promptVersion: String,
    val discarded: Map<String, Int>,
)

/**
 * Cómo acabó una petición al modelo. Lo que importa de cada caso es **de quién es la culpa**, porque
 * decide si la fila de la cola gasta uno de sus intentos:
 *
 *  - Del PC, de la red o de los ajustes —[Unreachable], [ModelMissing], [ServerIncompatible] y
 *    [NotAllowed]—: la fila no ha hecho nada mal y **no gasta ninguno**. Con el PC apagado los trozos
 *    esperan; no caducan.
 *  - Del contenido —[Unusable]—: gasta uno.
 *  - [TooLong] no cabrá nunca en el contexto: reintentarlo daría lo mismo, y la fila falla a la
 *    primera.
 */
sealed interface ModelOutcome {

    data class Done(val digest: ModelDigest) : ModelOutcome

    /**
     * El PC no dio una respuesta que leer —no se llegó a él, no terminó a tiempo o contestó un 5xx—, y no
     * por culpa de la fila: no gasta intento. También cuando es la llamada que comprueba una clave la que
     * no llega: entonces cae la unidad entera, porque nunca se guarda una pregunta sin comprobar.
     *
     * [reason] es un código (`CONNECTION_REFUSED`, `TIMEOUT`, `HTTP 500`…), nunca texto leído de la red.
     * [reachedServer] dice si el PC llegó a atender, porque la cola no trata igual los dos casos (R1 de la
     * revisión de la fase 9):
     *
     *  - **false**: la conexión no se abrió —rechazada, sin ruta, host desconocido, plazo de conexión
     *    agotado o una dirección que no se puede abrir—. Es el PC apagado o fuera de la red, y con él así
     *    ninguna otra fila iría mejor.
     *  - **true**: el PC aceptó la conexión y contestó un 5xx, o no terminó dentro del plazo de lectura.
     *    Puede ser cosa de **esta** unidad —un trozo que tarda más que el plazo, un runner que cae con esa
     *    entrada—, y decir «no se pudo conectar» sería falso: el PC contestó.
     */
    data class Unreachable(
        val reason: String,
        val reachedServer: Boolean = false,
    ) : ModelOutcome

    /**
     * El servidor contesta y no tiene ese modelo. Para la pasada entera: con los ajustes como están,
     * ninguna otra fila iría mejor.
     */
    data class ModelMissing(val model: String) : ModelOutcome

    /**
     * Lo que contesta en la dirección de Ajustes no responde como el Ollama que espera este cliente: un
     * 3xx —que no se sigue: llevaría el trozo a un host sin comprobar—, un 401, un 403 o un 405, un 404
     * que no es «modelo no encontrado», o un 2xx cuyo **sobre** no es una respuesta de chat de Ollama.
     * Falla igual con todas las filas, así que ninguna gasta intento, y ninguna iría mejor hasta que
     * cambie la dirección o el servidor.
     *
     * No lo es un 400, que es [Unusable]; ni el JSON **de dentro** de un sobre bueno que no se entiende,
     * que es el contenido y también es [Unusable]. [detail] es un código (`HTTP 401`,
     * `NOT_A_CHAT_REPLY`), nunca texto leído de la red.
     */
    data class ServerIncompatible(val detail: String) : ModelOutcome

    /** http a un host fuera de la red local (`RemoteEndpoint`): no se ha abierto ninguna conexión. */
    data class NotAllowed(val host: String) : ModelOutcome

    /**
     * La respuesta no sirve: JSON roto, resumen vacío o demasiado largo, salida cortada, contexto
     * desbordado, o un HTTP 400 u otro 4xx que no es de [ModelMissing] ni de [ServerIncompatible].
     */
    data class Unusable(val reason: String) : ModelOutcome

    /**
     * Un trozo que no cabe en el contexto ni sin los resúmenes anteriores, o un capítulo o un libro
     * que no cabe ni tras condensar sus partes. Las dos cifras son estimaciones en tokens.
     */
    data class TooLong(
        val estimatedTokens: Int,
        val budgetTokens: Int,
    ) : ModelOutcome
}

/**
 * Lo que dice «Probar conexión» en Ajustes. No envía texto —solo pide la versión del servidor y la
 * lista de sus modelos—, así que no pasa por el aviso de docs/10 §147b; sí por la política de red.
 */
sealed interface ConnectionProbe {

    data class Ready(
        val serverVersion: String,
        val model: String,
    ) : ConnectionProbe

    /** Hay un Ollama y no tiene el modelo: [available] son los que sí tiene. */
    data class ModelMissing(
        val serverVersion: String,
        val model: String,
        val available: List<String>,
    ) : ConnectionProbe

    data class Unreachable(val reason: String) : ConnectionProbe

    /** http a un host fuera de la red local: no se intenta. */
    data class NotAllowed(val host: String) : ConnectionProbe

    /** La dirección no se entiende (`RemoteEndpoint.parse` da null): no se intenta nada. */
    data object InvalidAddress : ConnectionProbe

    /** Algo contesta en esa dirección y no es un Ollama. */
    data class NotOllama(val detail: String) : ConnectionProbe
}

/**
 * El modelo de lenguaje que escribe **las preguntas del libro** (docs/10 §145–§148): un servidor de
 * Ollama en el PC del usuario, dentro de su red. Lo implementa `:qgen:remote`, el único módulo que
 * declara `INTERNET` (regla 7), y lo orquesta la cola de `:domain`. El puerto está aquí y no en
 * `:domain` para que `:qgen:remote` dependa solo del contrato, igual que `:qgen:local`.
 *
 * **No es un [QuestionGenerator] ni entra en el `QuestionResolver`** (docs/10 §145). Las preguntas
 * inmediatas de cada trozo siguen siendo las del heurístico local; las de este modelo no mueven el
 * adaptativo ni son una medida, y se guardan con la marca de [BookQuestionMarks] para que nada que
 * lea la caché las confunda con las de una lectura. Por eso tiene interfaz propia y no un propósito
 * más en el resolutor: ese propósito sería la puerta por la que acabarían moviendo el adaptativo.
 *
 * **Nunca recibe el libro entero** (docs/10 §148b): por un trozo, su cuerpo y los resúmenes de los
 * anteriores de su capítulo; por un capítulo o por el libro, solo resúmenes. El contexto de un modelo
 * local es pequeño, y cada trozo se envía una sola vez, que es una promesa de privacidad (docs/06 §4).
 *
 * **Los offsets** de la evidencia de un trozo son índices de `String` sobre
 * [ChunkDigestRequest.body] tal como llegó, **sin `trim`** (docs/06 §2.2): la unidad de todos los
 * generadores, la que lee la pantalla que corrige.
 *
 * **[ModelOutcome.Unreachable], [ModelOutcome.ModelMissing] y [ModelOutcome.ServerIncompatible] no son
 * culpa de la fila** y no deben gastarle intentos: con el PC apagado, con el modelo sin descargar o con
 * otra cosa escuchando en esa dirección, los trozos esperan. Tampoco [ModelOutcome.NotAllowed], que es un
 * ajuste. [ModelOutcome.Unusable] gasta uno, y [ModelOutcome.TooLong] deja la fila fallida a la primera.
 *
 * Un fallo de red no se lanza: sale como resultado. Lo único que se propaga es la cancelación, porque
 * la cola cancela la llamada en curso en cuanto empieza una presentación (regla 4), y el adaptador
 * tiene que cerrar la conexión al recibirla.
 */
interface BookQuestionModel {

    /** Resume un trozo y escribe sus preguntas, con evidencia en todas menos en `MAIN_IDEA`. */
    suspend fun digestChunk(
        target: RemoteModelTarget,
        request: ChunkDigestRequest,
    ): ModelOutcome

    /** Resume un capítulo o el libro desde los resúmenes de sus partes y escribe sus preguntas. */
    suspend fun digest(
        target: RemoteModelTarget,
        request: DigestRequest,
    ): ModelOutcome

    /** «Probar conexión». No envía texto. */
    suspend fun probe(target: RemoteModelTarget): ConnectionProbe
}

/**
 * La versión de un conjunto del libro y la marca que lo distingue de cualquier otro, dentro de su
 * `generatorVersion`: `<promptVersion>/<modelo>@<textId>+book-<nivel>`, por ejemplo
 * `ollama-p1/qwen3.5:9b@7c9e6679-7425-40de-944b-e07fc1f90ae7+book-chunk`.
 *
 * Tiene tres trabajos. Los dos primeros, porque el identificador de un conjunto (`stableIdOf`) sale de
 * `generatorId:generatorVersion:segmentHash:variant`, y la versión es lo único de ahí que puede separar
 * lo que el hash no separa:
 *
 *  1. **Separar los niveles**, por la misma razón que la marca de las sondas del resolutor
 *     (`+retention-`). En un texto de un solo trozo o de un solo capítulo el hash del trozo, el del
 *     capítulo y el del libro pueden coincidir: sin el nivel en la versión serían el mismo conjunto, y
 *     `persist` devolvería el primero. Va aquí y no en `variant`, que es de la `A`, la `B` y la `C` del
 *     corpus curado.
 *  2. **Separar los textos** (R4 de la revisión de la fase 9). Dos textos pueden tener un trozo
 *     idéntico —el mismo PDF importado con otro rango de páginas o con otro limpiador deja iguales los
 *     capítulos que no toca—, y sin el texto en la versión sus dos conjuntos serían uno: `persist` lo
 *     reescribiría con el `segmentId` del segundo, y el cuestionario del primero, que encuentra sus
 *     conjuntos por ese `segmentId`, perdería esas preguntas para siempre.
 *  3. **Reconocerlos.** La caché de conjuntos de `:domain` deja fuera los marcados. Sin eso, un
 *     conjunto B del modelo le ganaría por calidad al C del heurístico, y el resolutor lo serviría
 *     como pregunta inmediata: movería el adaptativo y se gastaría antes del cuestionario del libro
 *     (docs/10 §145). Se reconoce por la marca y no solo por el generador, para no cerrar la puerta a
 *     un generador remoto futuro dentro del resolutor.
 *
 * Todo lo que escribe esto **acaba guardado** dentro del identificador de cada conjunto, así que
 * cambiar la forma deja huérfanos los conjuntos ya escritos y sus respuestas. La consulta de
 * `BookQuizDao` repite la marca a mano en su `LIKE`, porque SQL no puede leer esta constante: si
 * cambia una, cambian las dos.
 */
object BookQuestionMarks {

    /**
     * Con `+` delante, como `+retention-`, para que se vea a simple vista en la fila guardada. Que el
     * nombre del modelo traiga otro `+`, o la marca entera, no confunde a [levelOf], que lee la última;
     * el identificador del texto, que va detrás del modelo, no puede traer ninguna ([versionOf]).
     */
    const val MARK = "+book-"

    /**
     * La versión con la que se guarda un conjunto del libro, el de la unidad de [textId] en [level].
     *
     * Un `#` pasa a `_`, en el nombre del modelo y en [textId]: `#` separa el conjunto del número de la
     * pregunta (`stableQuestionIdOf`), `questionSetIdOf` corta por él y un identificador de conjunto no
     * lo lleva nunca. El nombre lo escribe el servidor, así que no se puede dar por hecho.
     *
     * De [textId] pasan también a `_` el `+`, para que nunca traiga una marca que [levelOf] leyera como
     * la última; el `@`, que lo separa del modelo; y la `/`, que separa la versión de los prompts. Hoy
     * son UUID y no llevan ninguno de los cuatro: se cambian para no depender de eso.
     */
    fun versionOf(
        promptVersion: String,
        model: String,
        level: SummaryLevel,
        textId: String,
    ): String {
        val safeModel = model.replace('#', REPLACEMENT)
        return "$promptVersion/$safeModel$TEXT_SEPARATOR${safeTextId(textId)}$MARK${tokenOf(level)}"
    }

    /** Un conjunto del libro: el generador remoto **y** la marca. Una sola de las dos no basta. */
    fun isBookSet(
        generatorId: String,
        generatorVersion: String,
    ): Boolean = generatorId == GeneratorIds.REMOTE_LLM && MARK in generatorVersion

    /**
     * El nivel escrito tras la **última** marca, o null si no hay marca o lo que la sigue no es un
     * nivel. La última y no la primera porque la marca va siempre al final y el nombre del modelo, que
     * va delante, no se controla desde aquí. No adivina: `+book-CHUNK` o `+book-page` dan null.
     */
    fun levelOf(generatorVersion: String): SummaryLevel? {
        val at = generatorVersion.lastIndexOf(MARK)
        if (at < 0) return null
        val token = generatorVersion.substring(at + MARK.length)
        return SummaryLevel.entries.firstOrNull { tokenOf(it) == token }
    }

    /**
     * Literales escritos a mano y no `name.lowercase()`, como las ventanas de las sondas del
     * resolutor: acaban guardados, y renombrar un valor de [SummaryLevel] no puede cambiar lo que ya
     * está escrito. El `when` sin `else` obliga a un nivel nuevo a elegir el suyo.
     */
    private fun tokenOf(level: SummaryLevel): String = when (level) {
        SummaryLevel.CHUNK -> "chunk"
        SummaryLevel.CHAPTER -> "chapter"
        SummaryLevel.BOOK -> "book"
    }

    private fun safeTextId(textId: String): String =
        textId.map { if (it in TEXT_ID_RESERVED) REPLACEMENT else it }.joinToString("")

    private const val TEXT_SEPARATOR = '@'
    private const val REPLACEMENT = '_'

    /** Lo que no puede ir en el identificador del texto dentro de la versión ([versionOf]). */
    private val TEXT_ID_RESERVED = setOf('#', '+', TEXT_SEPARATOR, '/')
}
