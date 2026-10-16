package app.lectio.qgen.remote

/**
 * Las cifras del cliente de Ollama (docs/10 §146–§148). Casi todas son conjeturas 🟦 (docs/01): se
 * midieron contra un solo modelo (`qwen3.5:9b`) y un puñado de trozos el 30-09-2026, y se ajustan cuando
 * haya libros de verdad detrás.
 */
internal object OllamaLimits {

    /**
     * El contexto que se pide. 4096 es lo que un modelo de 7–9 B con cuantización de 4 bits sostiene sin
     * ahogar una GPU de consumo, y es también por lo que al modelo **nunca** se le envía el libro entero
     * (docs/10 §148b).
     */
    const val NUM_CTX = 4096

    /** La salida de un resumen con sus preguntas: medida entre 450 y 670 tokens, con margen. */
    const val NUM_PREDICT_DIGEST = 1024

    /** La de la verificación: un objeto con un solo número, que se midió en 9 tokens. */
    const val NUM_PREDICT_VERIFY = 32

    const val TEMPERATURE_DIGEST = 0.3

    /** La verificación contesta una pregunta cerrada: sin temperatura, lo que diga es su mejor respuesta. */
    const val TEMPERATURE_VERIFY = 0.0

    /** Cuánto se queda el modelo cargado entre dos peticiones: una pasada de la cola encadena varias. */
    const val KEEP_ALIVE = "10m"

    /**
     * Caracteres por token, a la baja 🟦: los trozos del piloto dieron entre 1.200 y 1.500 tokens de
     * entrada, y con esta cifra se estiman por encima. Estimar de más solo quita resúmenes previos antes
     * de tiempo; estimar de menos haría que Ollama recortara la entrada sin avisar.
     */
    const val CHARS_PER_TOKEN = 2.8

    /** Las plantillas del chat del modelo y el error de la estimación. */
    const val SAFETY_TOKENS = 128

    /** Lo que puede ocupar la entrada: el contexto menos la salida y el margen. 2944. */
    const val INPUT_BUDGET_TOKENS = NUM_CTX - NUM_PREDICT_DIGEST - SAFETY_TOKENS

    /** Un PC de la red local contesta al conectar en milisegundos; tres segundos es que no está. */
    const val CONNECT_TIMEOUT_MS = 3_000

    /**
     * Un resumen con sus preguntas tardó de 9 a 22 s con el modelo ya cargado, y cargarlo son otros 10.
     * Con `stream = false` no llega nada hasta el final, así que el plazo de lectura es el de la llamada
     * entera. Pasarlo es un fallo de transporte: no gasta intento (docs/10 §146).
     */
    const val CHAT_READ_TIMEOUT_MS = 180_000

    /** Una verificación tardó menos de un segundo. */
    const val VERIFY_READ_TIMEOUT_MS = 60_000

    /** «Probar conexión» pide la versión y la lista de modelos: si tarda más, al lector no le sirve. */
    const val PROBE_READ_TIMEOUT_MS = 5_000

    /** Los límites de palabras que piden los prompts. Una respuesta de más del doble no se acepta. */
    const val CHUNK_SUMMARY_WORDS = 80
    const val CHAPTER_SUMMARY_WORDS = 150
    const val BOOK_SUMMARY_WORDS = 200
    const val CONDENSE_SUMMARY_WORDS = 120

    /** Cuántas veces se puede condensar por lotes un capítulo o un libro que no cabe. */
    const val MAX_CONDENSE_ROUNDS = 3

    /** Una cita más corta se encuentra por casualidad en cualquier sitio: no ancla nada. */
    const val MIN_QUOTE_PIECE_CHARS = 20

    /** Una evidencia más larga ya no señala un pasaje, sino medio trozo. */
    const val MAX_EVIDENCE_CHARS = 600
}
