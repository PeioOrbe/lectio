# ÁREA 2 — Cola, resúmenes y preguntas con Ollama (lectio.db v11, :qgen:remote, WorkManager, ajustes 110–112 y guarda automática de la regla 7)

## Decisiones
- D1 · Tabla nueva `text_summary` (v11): una fila por unidad (trozo, capítulo o libro) que es a la vez la cola y el resultado. Id determinista `"$textId/$level/$orderIndex"` más índice ÚNICO (textId, level, orderIndex). Por qué: encolar y restaurar son idempotentes solo con IGNORE, sin tener que mirar antes. Sin claves ajenas, como las demás tablas que apuntan a `text` o a `session`. docs/03 §2 no la tiene: hay que añadirla después.
- D2 · Tres estados, PENDING/DONE/FAILED, y ningún RUNNING. Por qué: un proceso que muere no deja filas colgadas, y la exclusión mutua ya la da el nombre único del trabajo de WorkManager.
- D3 · Un fallo de transporte no gasta intento: PC apagado, conexión rechazada, timeout o HTTP 5xx. Se anotan `lastError` y `lastAttemptAt`, se corta la pasada y se devuelve `Result.retry()`. Un fallo de contenido sí gasta uno: JSON roto, resumen vacío o demasiado largo, HTTP 400, contexto desbordado. Tras 3 intentos (MAX_ATTEMPTS) la fila pasa a FAILED. Un trozo que no cabe en el contexto (TooLong) va a FAILED directamente. Si el modelo no existe en el servidor (ModelMissing), no se tocan los intentos y la pasada para sin reintentar; la cola vuelve a arrancar cuando cambian los ajustes. Por qué: el encargo pide que, con el PC apagado, los trozos esperen y no caduquen.
- D4 · Una fila DONE es inmutable. `markDone`, `markAttempt` y `markWaiting` solo actúan sobre filas PENDING, y no hay `@Update` ni REPLACE. Releer un trozo no lo reenvía: la inserción es IGNORE y `pending()` solo devuelve PENDING. Una fila FAILED solo vuelve a PENDING por `rearmFailed`, que es explícito (RetryFailedSummaries). Por qué: docs/10 §145 y docs/06 §4 prometen que un trozo se envía una sola vez.
- D5 · Nueva columna `text.pageMap TEXT NOT NULL`. Centinela 'UNKNOWN' en todas las filas anteriores a la v11. 'NONE' para un texto sin páginas (TXT, MD, pegado, compartido o curado). En los demás casos, pares `pagina:offset` separados por ';', con offsets ascendentes sobre el cuerpo limpio, por ejemplo "12:0;13:1834". A un texto pegado viejo no se le pone NONE aunque se pudiera deducir: docs/03 §4 prohíbe escribir lo deducido como si fuera medido, igual que con `reservedFor`. El codec vive en `TextPageMap` (:core:model); lo rellena el área 1 al importar y aquí solo se define la columna.
- D6 · `text_summary` va SOLO al volcado `lectio-full.json`, no al paquete de investigación (CSV). Por qué no al paquete: no es una medida ni un hecho del entrenamiento, sino la salida de un modelo más el estado de una cola, y las preguntas ya viajan en `questions.csv` con su generador. Por qué sí al volcado: sin ella, una restauración reenviaría al PC todos los trozos ya resumidos, rompiendo la promesa de §145 de enviar cada trozo una vez, y los conjuntos perderían su enlace con el capítulo.
- D7 · En la restauración, RestorePlan deja entrar las filas de los textos que van a estar en la base (`textId in textIds`) y cuenta las que quedan fuera en `Orphans` con la clave "summaries". RoomDataImporter las escribe con IGNORE, después de los conjuntos de preguntas.
- D8 · Las preguntas van a las tablas `question_set` y `question` que ya existen, con `generatorId = REMOTE_LLM`, calidad B y `variant` nulo. `generatorVersion` sigue la forma "ollama-p1/<modelo>+book-<nivel>" (BookQuestionMarks). `segmentId` es el trozo o el capítulo, o null en el libro. `segmentHash` es el `contentHash` del segmento; en el libro, `text.contentHash`. La marca de nivel dentro de `generatorVersion` sigue el patrón de RETENTION_MARK: evita que `stableIdOf` choque si el hash del trozo, el del capítulo y el del libro coinciden, que pasa en un texto de un solo trozo o de un solo capítulo.
- D9 · Arreglo imprescindible: `StoredQuestionSetCache.find` (domain/StoredQuestionSets.kt:62-65) deja fuera los conjuntos del libro. Hoy devuelve el primer conjunto no curado por orden de calidad, así que un B del modelo le ganaría al C del heurístico local. El QuestionResolver serviría entonces las preguntas del libro como preguntas inmediatas: moverían el adaptativo y se gastarían antes del cuestionario del libro. Es justo lo que docs/10 §145 descarta ('no entra en el QuestionResolver'). Se filtra por la marca y no por el generador, para no cerrar la puerta a un remoto futuro dentro del resolutor.
- D10 · El puerto `BookQuestionModel` va en :qgen:api y no en :domain, para que :qgen:remote dependa solo de :qgen:api, igual que :qgen:local. Los prompts, el presupuesto de contexto, el analizador, la cita, el filtro de trivialidades, la puerta de calidad y la verificación de la clave viven en :qgen:remote. :domain solo orquesta la cola y la persistencia. El remoto no toca Room ni la base.
- D11 · El nivel de capítulo existe solo con 2 capítulos o más. Con uno, el capítulo y el libro son lo mismo y las preguntas saldrían duplicadas. El nivel de libro existe solo con 2 unidades o más: capítulos, o trozos si no hay nivel de capítulo. Un texto sin títulos se resume como libro directamente desde sus trozos. Un texto de un solo trozo tiene únicamente preguntas de trozo.
- D12 · Un capítulo se encola cuando todos sus trozos tienen fila en estado terminal (DONE o FAILED) y al menos uno está DONE. El libro sigue la misma regla con sus capítulos, o con sus trozos si no hay nivel de capítulo. Consecuencia de la regla literal del encargo ('todos sus trozos leídos y resumidos'): un trozo que nunca se leyó entero bloquea su capítulo. Queda como pregunta abierta. Un capítulo con un trozo FAILED se resume con los trozos DONE que tenga.
- D13 · 'Leído entero' significa un paso completado: `session_step.completed`, que se lee con `SessionRepository.observeCompletedSegmentIds(textId).first()`, que ya existe. Da igual que el paso venga de una sesión libre, del programa o de la sesión completa. Condiciones del texto: no curado, `reservedFor` distinto de BASELINE y TRANSFER, sin `removedAt`, y el ajuste `remoteLlmEnabled` encendido. La primera vez que se encola un texto se encolan también los trozos suyos que ya estaban leídos. Por qué: sin ese relleno por texto su primer capítulo nunca se completaría, y hacerlo por texto y no para todo el historial evita que encender la función envíe todo lo leído de golpe.
- D14 · Orden de la cola. Primero por texto, según su fila pendiente más antigua. Dentro de cada texto, CHUNK antes que CHAPTER antes que BOOK, y luego por `orderIndex`. Este orden basta para respetar las dependencias, porque un capítulo o un libro solo se encola con todas sus partes ya terminadas. Contexto de un trozo: los resúmenes DONE de los 3 trozos anteriores de su mismo capítulo como mucho. docs/10 §148b habla de 'el resumen de lo anterior'; se toman tres porque caben de sobra en 4096 tokens y uno solo pierde el hilo. Es una cifra 🟦.
- D15 · Regla 4. `PresentationLatch`, en :domain, es un cerrojo que el lector sostiene mientras está abierto. `ProcessSummaryQueue` no empieza ninguna llamada con el cerrojo cogido. Si alguien lo coge durante una llamada, la cancela (el cliente cierra la conexión), no gasta intento y deja la fila intacta. La cola se dispara al soltarse el cerrojo (SummaryQueueGate), al abrir la app y con los reintentos de WorkManager. Es más estricto que 'mientras presenta palabras': entre dos trozos de una lectura de corrido tampoco se llama, para no tirar 10 s de GPU que el trozo siguiente cortaría.
- D16 · WorkManager. Un único trabajo global, `lectio-book-questions`, y no uno por texto: un PC con una GPU atiende las peticiones en serie, y varios trabajos a la vez competirían entre sí y harían saltar los timeouts. Restricción NetworkType.CONNECTED. Backoff exponencial desde 30 s. Cada pasada dura 6 min como mucho: el límite de WorkManager es 10 min y una llamada puede tardar hasta 3. Si queda cola, la pasada encadena la siguiente con APPEND_OR_REPLACE. `kick()` usa REPLACE si no hay ningún trabajo en RUNNING; así, al abrir la app, se adelanta un backoff que podía durar horas. El trabajador vive en :data:sessions, como en G294, sin módulo nuevo.
- D17 · Cita → evidencia. La comparación es carácter a carácter y guarda un mapa de índices: espacios colapsados; comillas y guiones tipográficos igualados; minúsculas por carácter, sin cambiar la longitud; NFC solo en la cita, porque el cuerpo ya es NFC (CharacterNormalizer). Se ignoran la puntuación y las comillas de los extremos. Si la cita trae '...' o '…', se parte en trozos de 20 caracteres o más que deben aparecer en orden. La evidencia va del inicio del primer trozo al final del último. Un tramo de más de 600 caracteres cuenta como no encontrado. Los offsets son relativos al cuerpo del trozo SIN trim, como pide docs/06 §2.2.
- D18 · Qué pasa con una cita no encontrada. INFERENCE y CAUSAL se descartan (QUOTE_NOT_FOUND): una inferencia que el modelo no sabe anclar en el texto puede ser inventada, y como el cuestionario del libro no es una medida, perder una pregunta cuesta menos que corregir con una evidencia falsa. MAIN_IDEA nunca lleva evidencia, porque docs/06 §2.2 y el KDoc de GeneratedQuestion dicen null en MAIN_IDEA; su cita se ignora. Las preguntas de capítulo y de libro no llevan evidencia.
- D19 · Verificación de la clave: una llamada por pregunta, con temperatura 0 y las opciones barajadas con `Random(semilla)`. Si el índice que devuelve el modelo no coincide con la clave, la pregunta se descarta (KEY_MISMATCH). Si la llamada de verificación no llega al servidor, todo el trozo queda Unreachable: nunca se guarda una pregunta sin verificar. Antes de verificar se pasa la puerta QuestionQualityGate, que es más barata.
- D20 · Semillas. Tanto `options.seed` del muestreo como la del barajado de la verificación salen de FNV-1a sobre (segmentHash, nivel, intento, índice). Cumple 'nada de aleatoriedad sin semilla' sin columna nueva, porque la semilla se reconstruye desde la fila. El intento entra en la semilla para que un reintento no repita exactamente la misma salida mala.
- D21 · Presupuesto de contexto: num_ctx 4096; num_predict 1024 (32 en la verificación); 2,8 caracteres por token, una estimación 🟦 prudente frente a los 1.200–1.500 tokens medidos el 30-09-2026; 128 tokens de margen. Quedan 2.944 tokens de entrada. Si un trozo no cabe, se quitan primero los resúmenes anteriores; si el trozo solo sigue sin caber, TooLong. El usuario puede fijar trozos de hasta 4.000 palabras (ChunkSizeLimits), que no caben. Un capítulo o libro que no cabe se condensa por lotes: llamadas intermedias de resumen sin preguntas, 3 rondas como mucho. El truncado silencioso de Ollama se detecta con `prompt_eval_count` ≥ presupuesto y con `done_reason` = "length".
- D22 · Cliente HTTP: HttpURLConnection, sin biblioteca nueva; sin seguir redirecciones; connect 3 s; read 180 s en chat, 60 s en verificación y 5 s en la prueba de conexión. Es cancelable: `disconnect()` al cancelar la corrutina. Usa la API propia de Ollama: POST /api/chat con stream=false, think=false, format=<esquema JSON>, options {num_ctx, temperature, num_predict, seed} y keep_alive "10m". La prueba de conexión hace GET /api/version y GET /api/tags.
- D23 · Política de red en código: `RemoteEndpoint`, en :core:model, sin resolver DNS. Con https se admite cualquier host. Con http solo literales IPv4 de 10/8, 172.16/12, 192.168/16 y 127/8, además de ::1, localhost, 10.0.2.2 y los nombres *.local. La aplican coherent() y Ajustes, `RemoteModelAccess` en ProcessSummaryQueue, y el transporte antes de abrir cada conexión. El manifiesto de :qgen:remote declara INTERNET y `android:usesCleartextTraffic="true"`, porque un network_security_config no puede expresar rangos de direcciones.
- D24 · Ajustes nuevos 110–112 en user_settings.proto: dirección del servidor, modelo y host aceptado. NO van a SessionConfigSnapshot. La regla 6 habla de ajustes que afectan a la presentación, y estos no cambian cómo se presenta ninguna sesión: solo deciden quién escribe las preguntas del libro. La procedencia ya queda congelada donde se usa: modelo y promptVersion en cada fila de `text_summary`, y el modelo en el `generatorVersion` de cada conjunto. Lo que hace coherent(): normaliza la URL si la entiende y la deja recortada si no; un modelo en blanco vuelve a qwen3.5:9b; el host aceptado se borra al apagar la función, porque docs/10 §147b pide confirmar al activar y cada vez que cambia la dirección.
- D25 · La prueba de conexión no pasa por el aviso de §147: no envía texto, solo pide /api/version y /api/tags. Sí respeta la política de red de D23.
- D26 · Guarda automática de la regla 7: un test en :app, NetworkPermissionOriginTest. Lee `app/build/outputs/logs/manifest-merger-debug-report.txt`; su ruta le llega por systemProperty, y testDebugUnitTest depende de processDebugManifest. Exige que `uses-permission#android.permission.INTERNET` y el atributo `android:usesCleartextTraffic` de `application` vengan solo de `[:qgen:remote]`. Se prueba en negativo con informes sintéticos. Añade una guarda de fuentes: ningún `src/main` fuera de qgen/remote usa HttpURLConnection, Socket o java.net.URL. Es un test y no una tarea de Gradle porque así se puede probar en negativo y sigue el patrón de ForbiddenClaimsTest y OptionalPortsTest. Corre en `testDebugUnitTest`, que el CI ya ejecuta, así que ci.yml no cambia.
- D27 · Servidor falso en los tests de :qgen:remote: `java.net.ServerSocket` escuchando en 127.0.0.1, que está tanto en android.jar como en la JVM. Se descarta `com.sun.net.httpserver`: los tests unitarios de un módulo Android se compilan contra android.jar, que no lo incluye (deducido, no comprobado compilando). Se descarta MockWebServer porque sería una biblioteca nueva. La mayoría de las pruebas usan un doble de la interfaz `OllamaTransport`; el ServerSocket solo cubre la capa HTTP.
- D28 · En Ajustes, la función vive en la sección 8, «Avanzado», que docs/07 §9 ya reserva para el 'LLM remoto (con su aviso)': `SettingsSection.ADVANCED`, después de DATA. El diálogo de §147 nombra host:puerto. Los campos guardan un borrador y solo se escriben en DataStore al pulsar «Guardar», para no normalizar la dirección a cada tecla.
- D29 · Los prompts están en español y piden al modelo que escriba en el idioma del texto (`text.language`). Una sola plantilla por nivel. PROMPT_VERSION = "ollama-p1".
- Contradicciones con docs/, para actualizarlas después de implementar, sin que el documentador corra en paralelo (G405). docs/06 §4 todavía describe clave de API, proveedor externo y promoción a A; docs/10 §145–149 ya lo corrige. A docs/03 §2 y §5 les faltan `text_summary`, `text.pageMap` y la v11. docs/02 §3 no tiene el módulo 43, :qgen:remote. CLAUDE.md dice que la regla 7 'se comprueba a mano'. El comentario de app/src/main/AndroidManifest.xml:5-34 y el de data/sessions/build.gradle.kts:36-39 ('el remoto no entra') dejan de ser verdad; los arregla T11.

## Tipos
// ================= :core:model =================
// core/model/src/main/kotlin/app/lectio/core/model/SummaryRecords.kt  (nuevo)
@file:UseSerializers(InstantSerializer::class)
package app.lectio.core.model
enum class SummaryLevel { CHUNK, CHAPTER, BOOK }
enum class SummaryStatus { PENDING, DONE, FAILED }
@Serializable
data class TextSummaryRecord(
    val id: String,              // SummaryPlanner.idOf(textId, level, orderIndex) = "$textId/$level/$orderIndex"
    val textId: String,
    val level: SummaryLevel,
    val segmentId: String?,      // trozo o capítulo; null en BOOK
    val orderIndex: Int,         // orderIndex del segmento en su tipo; 0 en BOOK
    val segmentHash: String,     // contentHash del segmento; text.contentHash en BOOK
    val status: SummaryStatus,
    val attempts: Int,           // intentos de CONTENIDO gastados; el transporte no cuenta
    val lastError: String?,      // último motivo; en DONE sin preguntas: "NO_QUESTIONS: KEY_MISMATCH=1, ..."
    val summary: String?,        // null hasta DONE
    val model: String?,          // el que contestó; null hasta DONE
    val promptVersion: String?,  // null hasta DONE
    val enqueuedAt: Instant,
    val lastAttemptAt: Instant?,
    val completedAt: Instant?,
    val questionSetId: String?,  // null si no quedó ninguna pregunta
)

// core/model/src/main/kotlin/app/lectio/core/model/TextPageMap.kt  (nuevo)
object TextPageMap {
    const val UNKNOWN = "UNKNOWN"   // filas anteriores a la v11: no se registró (el original no se guarda, docs/10 §28a)
    const val NONE = "NONE"         // el original no tiene páginas
    data class PageStart(val page: Int, val charStart: Int)
    fun encode(starts: List<PageStart>): String        // [] -> NONE; "12:0;13:1834"
    fun decode(value: String): List<PageStart>?        // null en UNKNOWN, NONE, mal formado o no ascendente
    fun pageAt(starts: List<PageStart>, charOffset: Int): Int?   // la de la última marca con charStart <= offset
}

// core/model/src/main/kotlin/app/lectio/core/model/RemoteEndpoint.kt  (nuevo; Kotlin puro, sin InetAddress ni DNS)
data class RemoteEndpoint(val scheme: String, val host: String, val port: Int) {
    val authority: String        // "192.168.1.20:11434"; IPv6 "[::1]:11434"
    val baseUrl: String          // "http://192.168.1.20:11434"
    val isLocal: Boolean         // isLocalHost(host)
    val isAllowed: Boolean       // scheme == "https" || isLocal
    companion object {
        const val OLLAMA_PORT = 11434
        const val HTTPS_PORT = 443
        /** Sin esquema -> http; sin puerto -> 11434 (http) o 443 (https); '/' final admitido; ruta, query, credenciales o esquema distinto de http/https -> null. */
        fun parse(text: String): RemoteEndpoint?
        /** Literales IPv4 10/8, 172.16/12, 192.168/16, 127/8 (sin ceros a la izquierda), "::1", "localhost", "10.0.2.2", "*.local". */
        fun isLocalHost(host: String): Boolean
    }
}

// TextRecord.kt (+ al final, tras hyphenJoinsApplied, línea 131)
val pageMap: String = TextPageMap.UNKNOWN,

// UserPreferences.kt (+ tras remoteLlmEnabled, línea 185)
val remoteLlmServerUrl: String = "",
val remoteLlmModel: String = RemoteModelDefaults.MODEL,
val remoteLlmAcceptedHost: String = "",        // RemoteEndpoint.authority confirmado en el aviso de §147; "" = ninguno
object RemoteModelDefaults { const val MODEL = "qwen3.5:9b" }
// coherent(): remoteLlmServerUrl = RemoteEndpoint.parse(url)?.baseUrl ?: url.trim()
//             remoteLlmModel = model.trim().ifBlank { RemoteModelDefaults.MODEL }
//             remoteLlmAcceptedHost = if (!remoteLlmEnabled) "" else acceptedHost.trim().lowercase()

// ================= user_settings.proto =================
  // modelo en el PC (fase 9, docs/10 §145–§148): ninguno se congela en la sesión (regla 6: no cambian la presentación)
  optional string remote_llm_server_url = 110;    // "" = sin servidor
  optional string remote_llm_model = 111;         // ausente = qwen3.5:9b
  optional string remote_llm_accepted_host = 112; // "host:puerto" confirmado; ausente = ninguno

// ================= lectio.db v11 =================
// SQL de MIGRATION_10_11 (LectioDatabase.kt; ALTER_V11 + CREATE_V11 + INDEX_V11)
ALTER TABLE `text` ADD COLUMN `pageMap` TEXT NOT NULL DEFAULT 'UNKNOWN'
CREATE TABLE IF NOT EXISTS `text_summary` (`id` TEXT NOT NULL, `textId` TEXT NOT NULL, `level` TEXT NOT NULL,
  `segmentId` TEXT, `orderIndex` INTEGER NOT NULL, `segmentHash` TEXT NOT NULL, `status` TEXT NOT NULL,
  `attempts` INTEGER NOT NULL, `lastError` TEXT, `summary` TEXT, `model` TEXT, `promptVersion` TEXT,
  `enqueuedAt` INTEGER NOT NULL, `lastAttemptAt` INTEGER, `completedAt` INTEGER, `questionSetId` TEXT,
  PRIMARY KEY(`id`))
CREATE UNIQUE INDEX IF NOT EXISTS `index_text_summary_textId_level_orderIndex` ON `text_summary` (`textId`, `level`, `orderIndex`)

// core/database/.../entity/TextSummaryEntity.kt (nuevo)
@Entity(tableName = "text_summary", indices = [Index(value = ["textId", "level", "orderIndex"], unique = true)])
data class TextSummaryEntity(
    @PrimaryKey val id: String, val textId: String, val level: SummaryLevel, val segmentId: String?,
    val orderIndex: Int, val segmentHash: String, val status: SummaryStatus, val attempts: Int,
    val lastError: String?, val summary: String?, val model: String?, val promptVersion: String?,
    val enqueuedAt: Instant, val lastAttemptAt: Instant?, val completedAt: Instant?, val questionSetId: String?,
)
// TextEntity.kt (+ tras genreSuggested, línea 125): val pageMap: String,

// core/database/.../dao/SummaryDao.kt (nuevo)
private const val LEVEL_RANK = "CASE level WHEN 'CHUNK' THEN 0 WHEN 'CHAPTER' THEN 1 ELSE 2 END"
@Dao interface SummaryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun enqueue(rows: List<TextSummaryEntity>): List<Long>
    @Query("SELECT * FROM text_summary WHERE textId = :textId ORDER BY $LEVEL_RANK, orderIndex") suspend fun ofText(textId: String): List<TextSummaryEntity>
    @Query("SELECT * FROM text_summary WHERE textId = :textId ORDER BY $LEVEL_RANK, orderIndex") fun observeOfText(textId: String): Flow<List<TextSummaryEntity>>
    @Query("SELECT * FROM text_summary WHERE status = :status") suspend fun withStatus(status: SummaryStatus = SummaryStatus.PENDING): List<TextSummaryEntity>
    @Query("SELECT DISTINCT textId FROM text_summary ORDER BY textId") suspend fun textIds(): List<String>
    @Query("UPDATE text_summary SET status = :done, summary = :summary, model = :model, promptVersion = :promptVersion, questionSetId = :questionSetId, lastError = :note, lastAttemptAt = :at, completedAt = :at WHERE id = :id AND status = :pending")
    suspend fun markDone(id: String, summary: String, model: String, promptVersion: String, questionSetId: String?, note: String?, at: Instant, done: SummaryStatus = SummaryStatus.DONE, pending: SummaryStatus = SummaryStatus.PENDING): Int
    @Query("UPDATE text_summary SET attempts = :attempts, status = :status, lastError = :error, lastAttemptAt = :at WHERE id = :id AND status = :pending")
    suspend fun markAttempt(id: String, attempts: Int, status: SummaryStatus, error: String, at: Instant, pending: SummaryStatus = SummaryStatus.PENDING): Int
    @Query("UPDATE text_summary SET lastError = :error, lastAttemptAt = :at WHERE id = :id AND status = :pending")
    suspend fun markWaiting(id: String, error: String, at: Instant, pending: SummaryStatus = SummaryStatus.PENDING): Int
    @Query("UPDATE text_summary SET status = :pending, attempts = 0, lastError = NULL WHERE textId = :textId AND status = :failed")
    suspend fun rearmFailed(textId: String, pending: SummaryStatus = SummaryStatus.PENDING, failed: SummaryStatus = SummaryStatus.FAILED): Int
    @Query("SELECT * FROM text_summary ORDER BY textId, $LEVEL_RANK, orderIndex") suspend fun allForExport(): List<TextSummaryEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun restoreSummaries(rows: List<TextSummaryEntity>): List<Long>
}
// LectioDatabase: VERSION = 11; entities += TextSummaryEntity::class; abstract fun summaryDao(): SummaryDao; migrations(clock) += MIGRATION_10_11

// ================= :qgen:api =================
// qgen/api/src/main/kotlin/app/lectio/qgen/api/BookQuestionModel.kt (nuevo)
data class RemoteModelTarget(val serverUrl: String, val model: String)
data class ChunkDigestRequest(
    val body: String,                     // cuerpo del trozo SIN trim: texto.substring(charStart, charEnd)
    val chapterLabel: String,             // "" sin títulos
    val previousSummaries: List<String>,  // del más antiguo al más reciente, <= 3
    val language: String,
    val segmentHash: String,              // para las semillas
    val attempt: Int,                     // 0.. ; entra en la semilla
)
data class DigestPart(val label: String, val summary: String)
data class DigestRequest(
    val level: SummaryLevel,              // CHAPTER o BOOK (require)
    val bookTitle: String,
    val chapterLabel: String,             // "" en BOOK
    val parts: List<DigestPart>,          // solo resúmenes, nunca texto (docs/10 §148b)
    val language: String,
    val segmentHash: String,
    val attempt: Int,
)
data class ModelDigest(
    val summary: String,
    val questions: List<GeneratedQuestion>,  // ya verificadas y filtradas; puede estar vacía
    val model: String,                        // el `model` de la respuesta de Ollama
    val promptVersion: String,
    val discarded: Map<String, Int>,          // RemoteRejection.name o Rejection.name -> cuántas
)
sealed interface ModelOutcome {
    data class Done(val digest: ModelDigest) : ModelOutcome
    data class Unreachable(val reason: String) : ModelOutcome        // no gasta intento
    data class ModelMissing(val model: String) : ModelOutcome        // no gasta intento; para la pasada
    data class NotAllowed(val host: String) : ModelOutcome           // http fuera de la red local
    data class Unusable(val reason: String) : ModelOutcome           // gasta intento
    data class TooLong(val estimatedTokens: Int, val budgetTokens: Int) : ModelOutcome  // FAILED directo
}
sealed interface ConnectionProbe {
    data class Ready(val serverVersion: String, val model: String) : ConnectionProbe
    data class ModelMissing(val serverVersion: String, val model: String, val available: List<String>) : ConnectionProbe
    data class Unreachable(val reason: String) : ConnectionProbe
    data class NotAllowed(val host: String) : ConnectionProbe
    data object InvalidAddress : ConnectionProbe
    data class NotOllama(val detail: String) : ConnectionProbe
}
interface BookQuestionModel {
    suspend fun digestChunk(target: RemoteModelTarget, request: ChunkDigestRequest): ModelOutcome
    suspend fun digest(target: RemoteModelTarget, request: DigestRequest): ModelOutcome
    suspend fun probe(target: RemoteModelTarget): ConnectionProbe
}
object BookQuestionMarks {
    const val MARK = "+book-"
    fun versionOf(promptVersion: String, model: String, level: SummaryLevel): String =
        "$promptVersion/${model.replace('#', '_')}$MARK${level.name.lowercase()}"
    fun isBookSet(generatorId: String, generatorVersion: String): Boolean =
        generatorId == GeneratorIds.REMOTE_LLM && MARK in generatorVersion
    fun levelOf(generatorVersion: String): SummaryLevel?
}

// ================= :domain =================
// BookSummaryPorts.kt
interface SummaryRepository {
    suspend fun enqueue(rows: List<TextSummaryRecord>): Int                 // IGNORE; filas nuevas
    suspend fun ofText(textId: String): List<TextSummaryRecord>
    fun observeOfText(textId: String): Flow<List<TextSummaryRecord>>
    suspend fun pending(): List<TextSummaryRecord>
    suspend fun textIds(): List<String>
    suspend fun markDone(id: String, summary: String, model: String, promptVersion: String, questionSetId: String?, note: String?, at: Instant): Boolean
    suspend fun markAttempt(id: String, attempts: Int, failed: Boolean, error: String, at: Instant): Boolean
    suspend fun markWaiting(id: String, error: String, at: Instant): Boolean
    suspend fun rearmFailed(textId: String): Int
}
interface SummaryQueueScheduler {
    suspend fun kick()                  // procesar en cuanto haya red; adelanta un backoff si no hay uno corriendo
    suspend fun continueAfterCurrent()  // otra pasada detrás de la que se quedó sin tiempo
    suspend fun cancel()
}
enum class QueueStop { EMPTY, BUDGET, PRESENTING, NOT_ALLOWED, UNREACHABLE, MODEL_MISSING }
data class QueuePass(val processed: Int, val stop: QueueStop)
fun interface SummaryQueueRunner { suspend fun run(budget: Duration): QueuePass }
interface BookSummaryEnqueuer {
    suspend fun enqueueRead(textId: String): Int     // gancho del área 1 y de la ficha
    suspend fun enqueueAllInPipeline(): Int          // arranque y SummaryQueueGate
}
// PresentationLatch.kt
interface PresentationGate { val presenting: StateFlow<Boolean> }
class PresentationLatch : PresentationGate {
    override val presenting: StateFlow<Boolean>
    fun hold(): AutoCloseable   // cuenta, no alterna; close() idempotente
}
// RemoteModelAccess.kt
enum class RemoteModelAccess { OFF, NO_SERVER, CLEARTEXT_REFUSED, NOT_CONFIRMED, READY;
    val sends: Boolean get() = this == READY
    companion object {
        fun of(preferences: UserPreferences): RemoteModelAccess
        fun targetOf(preferences: UserPreferences): RemoteModelTarget?   // no nulo solo en READY
    }
}
// BookOutline.kt
class BookOutline(chapters: List<TextSegmentRecord>, chunks: List<TextSegmentRecord>) {
    val chapters: List<TextSegmentRecord>     // por orderIndex
    val chunks: List<TextSegmentRecord>       // por orderIndex
    val hasChapterLevel: Boolean              // chapters.size >= 2
    val hasBookLevel: Boolean                 // (hasChapterLevel ? chapters : chunks).size >= 2
    fun chapterIndexOf(chunk: TextSegmentRecord): Int   // 0 sin nivel de capítulo
    fun chunksOfChapter(chapterIndex: Int): List<TextSegmentRecord>
    fun chapterLabel(chapterIndex: Int): String
}
// SummaryPlanner.kt
object SummaryPlanner {
    const val MAX_PREVIOUS_SUMMARIES = 3
    fun idOf(textId: String, level: SummaryLevel, orderIndex: Int): String
    fun isEligible(text: TextRecord): Boolean  // !isCurated && reservedFor !in {BASELINE, TRANSFER} && removedAt == null
    fun missingRows(text: TextRecord, outline: BookOutline, completedChunkIds: Set<String>, existing: List<TextSummaryRecord>, now: Instant): List<TextSummaryRecord>
    fun previousSummaries(row: TextSummaryRecord, outline: BookOutline, rows: List<TextSummaryRecord>): List<String>
    fun partsOf(row: TextSummaryRecord, outline: BookOutline, rows: List<TextSummaryRecord>): List<DigestPart>
}
object SummaryQueueOrder { fun next(pending: List<TextSummaryRecord>, skipTextIds: Set<String>): TextSummaryRecord? }
// EnqueueBookSummaries.kt
class EnqueueBookSummaries(
    private val texts: TextRepository, private val sessions: SessionRepository, private val summaries: SummaryRepository,
    private val settings: SettingsRepository, private val gate: PresentationGate,
    private val scheduler: SummaryQueueScheduler, private val clock: Clock,
) : BookSummaryEnqueuer
// ProcessSummaryQueue.kt
class ProcessSummaryQueue(
    private val summaries: SummaryRepository, private val texts: TextRepository, private val questions: QuestionRepository,
    private val model: BookQuestionModel, private val settings: SettingsRepository, private val gate: PresentationGate,
    private val clock: Clock, private val timeSource: TimeSource = TimeSource.Monotonic,
) : SummaryQueueRunner {
    override suspend fun run(budget: Duration): QueuePass
    companion object { const val MAX_ATTEMPTS = 3; val PASS_BUDGET: Duration = 6.minutes }
}
// ProbeRemoteModel.kt
class ProbeRemoteModel(private val settings: SettingsRepository, private val model: BookQuestionModel) {
    suspend operator fun invoke(serverUrl: String? = null, modelName: String? = null): ConnectionProbe
}
// BookDigest.kt  (contrato hacia el área 3)
data class BookQuestionGroup(val chapterIndex: Int?, val chapterLabel: String, val level: SummaryLevel, val segmentId: String?, val set: StoredQuestionSet)
data class BookDigestProgress(
    val chunkRows: Int, val chunksDone: Int, val chaptersDone: Int, val bookDone: Boolean,
    val pending: Int, val failed: Int, val waitingReason: String?, val lastAttemptAt: Instant?,
) { companion object { fun of(rows: List<TextSummaryRecord>): BookDigestProgress } }
data class BookDigest(val textId: String, val progress: BookDigestProgress, val groups: List<BookQuestionGroup>)
class LoadBookDigest(private val summaries: SummaryRepository, private val texts: TextRepository, private val questions: QuestionRepository) { suspend operator fun invoke(textId: String): BookDigest }
class ObserveBookDigestProgress(private val summaries: SummaryRepository) { operator fun invoke(textId: String): Flow<BookDigestProgress> }
class RetryFailedSummaries(private val summaries: SummaryRepository, private val settings: SettingsRepository, private val gate: PresentationGate, private val scheduler: SummaryQueueScheduler) { suspend operator fun invoke(textId: String): Int }

// ================= :qgen:remote (paquete app.lectio.qgen.remote) =================
class OllamaBookQuestionModel internal constructor(private val transport: OllamaTransport) : BookQuestionModel { constructor() : this(UrlConnectionTransport()) }
internal interface OllamaTransport {
    suspend fun get(endpoint: RemoteEndpoint, path: String, readTimeoutMillis: Int): HttpReply
    suspend fun post(endpoint: RemoteEndpoint, path: String, jsonBody: String, readTimeoutMillis: Int): HttpReply
}
internal data class HttpReply(val status: Int, val body: String)
internal sealed class TransportFailure(message: String) : Exception(message) {
    class Unreachable(reason: String) : TransportFailure(reason)
    class NotAllowed(val host: String) : TransportFailure(host)
}
internal class UrlConnectionTransport : OllamaTransport
internal object OllamaLimits {
    const val NUM_CTX = 4096; const val NUM_PREDICT_DIGEST = 1024; const val NUM_PREDICT_VERIFY = 32
    const val TEMPERATURE_DIGEST = 0.3; const val TEMPERATURE_VERIFY = 0.0; const val KEEP_ALIVE = "10m"
    const val CHARS_PER_TOKEN = 2.8; const val SAFETY_TOKENS = 128
    const val INPUT_BUDGET_TOKENS = NUM_CTX - NUM_PREDICT_DIGEST - SAFETY_TOKENS   // 2944
    const val CONNECT_TIMEOUT_MS = 3_000; const val CHAT_READ_TIMEOUT_MS = 180_000
    const val VERIFY_READ_TIMEOUT_MS = 60_000; const val PROBE_READ_TIMEOUT_MS = 5_000
    const val CHUNK_SUMMARY_WORDS = 80; const val CHAPTER_SUMMARY_WORDS = 150; const val BOOK_SUMMARY_WORDS = 200
    const val CONDENSE_SUMMARY_WORDS = 120; const val MAX_CONDENSE_ROUNDS = 3
    const val MIN_QUOTE_PIECE_CHARS = 20; const val MAX_EVIDENCE_CHARS = 600
}
@Serializable internal data class ChatRequest(val model: String, val messages: List<ChatMessage>, val stream: Boolean = false,
    val think: Boolean = false, val format: JsonObject, val options: ChatOptions, @SerialName("keep_alive") val keepAlive: String = OllamaLimits.KEEP_ALIVE)
@Serializable internal data class ChatMessage(val role: String, val content: String)
@Serializable internal data class ChatOptions(@SerialName("num_ctx") val numCtx: Int, val temperature: Double, @SerialName("num_predict") val numPredict: Int, val seed: Int)
@Serializable internal data class ChatResponse(val model: String = "", val message: ChatMessage? = null, val done: Boolean = false,
    @SerialName("done_reason") val doneReason: String? = null, @SerialName("prompt_eval_count") val promptEvalCount: Int? = null, @SerialName("eval_count") val evalCount: Int? = null)
@Serializable internal data class VersionResponse(val version: String)
@Serializable internal data class TagsResponse(val models: List<TagModel> = emptyList())
@Serializable internal data class TagModel(val name: String, val model: String? = null)
internal object Prompts { const val VERSION = "ollama-p1"; fun system(language: String): String; fun chunk(r: ChunkDigestRequest): String; fun chapter(r: DigestRequest): String; fun book(r: DigestRequest): String; fun condense(parts: List<DigestPart>, level: SummaryLevel): String; fun verify(source: String, stem: String, options: List<String>): String
    val CHUNK_SCHEMA: JsonObject; val DIGEST_SCHEMA: JsonObject; val CONDENSE_SCHEMA: JsonObject; val VERIFY_SCHEMA: JsonObject }
internal object PromptBudget { fun estimateTokens(text: String): Int; fun fits(system: String, user: String): Boolean }
internal data class RawQuestion(val type: String, val stem: String, val options: List<String>, val correct: Int, val quote: String?)
internal data class RawDigest(val summary: String, val questions: List<RawQuestion>)
internal object DigestParser { fun parse(content: String, withQuote: Boolean): RawDigest?; fun stripOptionMarker(option: String, index: Int): String; fun typeOf(raw: String): QuestionType? }
internal data class Evidence(val start: Int, val end: Int)   // [start, end) sobre el cuerpo sin trim
internal object QuoteLocator { fun locate(body: String, quote: String): Evidence? }
internal enum class RemoteRejection { MALFORMED, UNKNOWN_TYPE, NUMERIC_OPTIONS, NAME_OPTIONS, YES_NO, ALL_OR_NONE, DUPLICATE_STEM, QUOTE_NOT_FOUND, KEY_MISMATCH, VERIFY_UNUSABLE }
internal object TriviaFilter { fun reject(options: List<String>): RemoteRejection? }
internal object Seeds { fun of(vararg parts: Any): Int }   // FNV-1a 32 bits, & 0x7fffffff
internal class KeyVerifier(private val transport: OllamaTransport) { suspend fun verify(endpoint: RemoteEndpoint, model: String, source: String, question: GeneratedQuestion, seed: Int): VerifyResult }
internal sealed interface VerifyResult { data object Agrees : VerifyResult; data object Disagrees : VerifyResult; data object Unusable : VerifyResult; data class Unreachable(val reason: String) : VerifyResult }
@Module @InstallIn(SingletonComponent::class) object RemoteModelModule { @Provides @Singleton fun bookQuestionModel(): BookQuestionModel = OllamaBookQuestionModel() }

// ================= :data:sessions =================
class RoomSummaryRepository(private val summaries: SummaryDao) : SummaryRepository
internal fun TextSummaryEntity.toRecord(): TextSummaryRecord
internal fun TextSummaryRecord.toEntity(): TextSummaryEntity
class WorkManagerSummaryScheduler(private val context: Context) : SummaryQueueScheduler {
    companion object { const val WORK_NAME = "lectio-book-questions"; const val TAG = "book-questions"; const val BACKOFF_SECONDS = 30L }
}
@HiltWorker class SummaryQueueWorker @AssistedInject constructor(@Assisted appContext: Context, @Assisted params: WorkerParameters,
    private val runner: SummaryQueueRunner, private val scheduler: SummaryQueueScheduler) : CoroutineWorker(appContext, params)
data class SummaryQueueOutcome(val access: RemoteModelAccess, val presenting: Boolean, val enqueued: Int, val kicked: Boolean)
class SummaryQueueGate @Inject constructor(private val settings: SettingsRepository, private val gate: PresentationGate,
    private val enqueuer: BookSummaryEnqueuer, private val scheduler: SummaryQueueScheduler) {
    suspend fun keepInSync(report: (SummaryQueueOutcome) -> Unit)   // no termina
}
// ExportData (+ en el bloque «solo para lectio-full.json»): val summaries: List<TextSummaryRecord> = emptyList()

## Tareas
### T1 — core:model: registros de la cola, mapa de páginas, dirección remota y preferencias
- crear: ['core/model/src/main/kotlin/app/lectio/core/model/SummaryRecords.kt', 'core/model/src/main/kotlin/app/lectio/core/model/TextPageMap.kt', 'core/model/src/main/kotlin/app/lectio/core/model/RemoteEndpoint.kt', 'core/model/src/test/kotlin/app/lectio/core/model/RemoteEndpointTest.kt', 'core/model/src/test/kotlin/app/lectio/core/model/TextPageMapTest.kt', 'core/model/src/test/kotlin/app/lectio/core/model/RemotePreferencesTest.kt']
- modificar: ['core/model/src/main/kotlin/app/lectio/core/model/TextRecord.kt', 'core/model/src/main/kotlin/app/lectio/core/model/UserPreferences.kt']
- depende de: []

1. Crear SummaryRecords.kt, TextPageMap.kt y RemoteEndpoint.kt con las firmas exactas del bloque de tipos. SummaryRecords lleva @file:UseSerializers(InstantSerializer::class), como TextRecord.kt.

2. TextPageMap: formato "pagina:offset;...". `encode` exige offsets estrictamente ascendentes y páginas positivas, y lanza si no; con la lista vacía devuelve NONE. `decode` es tolerante y devuelve null para UNKNOWN, NONE o cualquier cosa mal formada. El KDoc explica los tres casos y el porqué de UNKNOWN (docs/03 §4 y docs/10 §28a): no se deduce NONE en las filas viejas.

3. RemoteEndpoint.parse, en Kotlin puro y sin InetAddress:
- recorta espacios;
- añade "http://" si no hay "://";
- esquema: solo http o https, en minúsculas;
- rechaza userinfo, ruta distinta de "" o "/", query y fragmento;
- el host se guarda en minúsculas y sin corchetes si es IPv6;
- puerto: 1..65535; si falta, 11434 en http y 443 en https.

isLocalHost: IPv4 literal con exactamente 4 octetos 0..255, sin ceros a la izquierda salvo el propio "0", dentro de 10/8, 172.16/12 (172.16–172.31), 192.168/16 o 127/8; también "::1", "localhost", "10.0.2.2" y los nombres terminados en ".local". Nada más: ni DNS, ni 169.254, ni fc00::/7. El KDoc explica por qué no se resuelven nombres (DNS rebinding).

4. TextRecord.kt: añadir `val pageMap: String = TextPageMap.UNKNOWN` al final, después de hyphenJoinsApplied (línea 131), con un KDoc que remita a TextPageMap. El default UNKNOWN hace dos cosas: las copias viejas se leen como 'no se registró', y ninguna de las 28 construcciones existentes se rompe. El área 1 pone NONE o el mapa en las importaciones.

5. UserPreferences.kt:
- añadir los tres campos después de remoteLlmEnabled (línea 185), con su KDoc;
- añadir `object RemoteModelDefaults { const val MODEL = "qwen3.5:9b" }` junto a FontFamilyId;
- en coherent() (líneas 448-485) añadir las tres normalizaciones del bloque de tipos.

No tocar SessionConfigSnapshot (regla 6: no cambian la presentación).

Tests:
  - RemoteEndpointTest: "192.168.1.20" da http, puerto 11434, authority "192.168.1.20:11434" y baseUrl "http://192.168.1.20:11434"; "http://10.0.2.2:11434/" se entiende y es local; "https://ollama.example.com" da puerto 443 y se admite; "http://8.8.8.8:11434" se entiende pero isAllowed es false; 172.15.0.1 y 172.32.0.1 no son locales y 172.16.0.1 y 172.31.255.255 sí; "mipc.local" es local y "mipc.lan" no; "localhost" y "[::1]" son locales; "10.0.0.1.nip.io" NO es local (no se resuelve); "010.0.0.1" no cuenta como literal privado; ftp://, credenciales, ruta /api, puerto 0 o 70000 y la cadena vacía dan null
  - TextPageMapTest: encode seguido de decode es la identidad; la lista vacía da NONE; UNKNOWN, NONE, "basura" y offsets no ascendentes decodifican a null; pageAt en el borde exacto de cada página, antes de la primera y después de la última
  - RemotePreferencesTest: los valores por defecto ("", qwen3.5:9b, ""); coherent convierte "192.168.1.20" en "http://192.168.1.20:11434"; una dirección que no se entiende se guarda recortada y sin inventar nada; un modelo en blanco vuelve a qwen3.5:9b; con remoteLlmEnabled=false el host aceptado se borra y con true se conserva en minúsculas

### T2 — core:datastore: campos 110–112 y su traducción
- crear: []
- modificar: ['core/datastore/src/main/proto/user_settings.proto', 'core/datastore/src/main/kotlin/app/lectio/core/datastore/PreferencesMapper.kt', 'core/datastore/src/test/kotlin/app/lectio/core/datastore/PreferencesMapperTest.kt']
- depende de: ['T1']

1. user_settings.proto:
- cabecera (líneas 8-19): añadir 'De la fase 9: el modelo del PC, en el grupo 110.';
- después de la línea 165: añadir el grupo con remote_llm_server_url = 110, remote_llm_model = 111 y remote_llm_accepted_host = 112, todos `optional string`, con el comentario del bloque de tipos. Un comentario debe decir que no se congelan en la sesión (regla 6) y que el 113–119 queda libre.

2. PreferencesMapper.toPreferences, junto a la línea 93: los tres campos con el patrón `if (s.hasX()) s.x else d.x`.

3. PreferencesMapper.toProto, junto a la línea 183: escribir los tres siempre. No hay null que omitir, y "" significa 'sin servidor' o 'ninguno aceptado', igual que en UserPreferences.

Ningún ajuste de otra área debe reutilizar los números 110–112.

Tests:
  - un Proto vacío da remoteLlmServerUrl = "", remoteLlmModel = "qwen3.5:9b" y remoteLlmAcceptedHost = ""
  - ida y vuelta sin pérdidas de los tres campos con valores no triviales (URL con https, modelo con ':' y '/', host IPv6 entre corchetes)

### T3 — core:database: la v11 (text.pageMap y text_summary), su DAO, su migración y sus tests
- crear: ['core/database/src/main/kotlin/app/lectio/core/database/entity/TextSummaryEntity.kt', 'core/database/src/main/kotlin/app/lectio/core/database/dao/SummaryDao.kt', 'core/database/src/test/kotlin/app/lectio/core/database/SummaryDaoTest.kt']
- modificar: ['core/database/src/main/kotlin/app/lectio/core/database/LectioDatabase.kt', 'core/database/src/main/kotlin/app/lectio/core/database/entity/TextEntity.kt', 'core/database/src/test/kotlin/app/lectio/core/database/MigrationTest.kt', 'core/database/src/test/kotlin/app/lectio/core/database/TestEntities.kt', 'data/library/src/main/kotlin/app/lectio/data/library/FileTextRepository.kt']
- depende de: ['T1']

1. TextEntity.kt: añadir `val pageMap: String` después de genreSuggested (línea 125), sin valor por defecto, con un KDoc sobre UNKNOWN, NONE y el formato de TextPageMap.

2. Crear TextSummaryEntity y SummaryDao tal como están en el bloque de tipos. El KDoc de la clase explica:
- es a la vez cola y resultado;
- por qué no hay RUNNING;
- por qué una fila DONE no se reescribe (markDone, markAttempt y markWaiting llevan `AND status = :pending`, y no hay @Update);
- por qué no hay claves ajenas.

3. LectioDatabase.kt:
- KDoc de la cabecera (líneas 85-90): añadir el párrafo de la versión 11;
- lista de entidades (92-115): añadir TextSummaryEntity::class;
- después de transferDao() (línea 166): añadir `abstract fun summaryDao(): SummaryDao`, con KDoc;
- línea 176: VERSION = 11;
- después de MIGRATION_9_10 (455-459): añadir MIGRATION_10_11, que ejecuta `(ALTER_V11 + CREATE_V11 + INDEX_V11)`, con un KDoc que diga que el centinela es 'UNKNOWN' y no se deduce NONE ni para los textos pegados (docs/03 §4), que la tabla nace vacía y que funciona con el SQLite 3.18 de la API 26 porque solo usa ALTER ADD COLUMN y CREATE;
- `migrations(clock)` (468-478): añadir MIGRATION_10_11;
- después de INDEX_V10 (hacia la línea 1046): añadir las tres listas privadas ALTER_V11, CREATE_V11 e INDEX_V11 con el SQL exacto del bloque de tipos. El DEFAULT existe solo para poder añadir una columna NOT NULL; la entidad no declara defaultValue, igual que en MIGRATION_2_3.

4. FileTextRepository.kt: en `toEntity()` (229-247) y en `toRecord()` (254-268), mapear `pageMap = pageMap`. Si el área 1 también edita este fichero, el integrador junta las dos líneas.

5. TestEntities.textEntity() (líneas 28-48): nuevo parámetro `pageMap: String = TextPageMap.NONE`.

6. MigrationTest:
- `expectedText` (líneas 898-914): añadir `pageMap = "UNKNOWN"`;
- nuevo caso después del de la v9 a la v10 (línea 596).

7. El `schemas/app.lectio.core.database.LectioDatabase/11.json` lo genera KSP al compilar. No lo escribe el agente: lo genera y lo sube a git el integrador (G296).

Tests:
  - MigrationTest.laVersion10MigraALa11ConElMapaDePaginasSinSaberYLaColaVacia: v10 con V9_TEXT (fuente PASTED), una sesión y su paso; tras migrar, text.pageMap == 'UNKNOWN' y no NONE aunque sea pegado; text_summary existe y está vacía; indicesOf("text_summary") es exactamente [index_text_summary_textId_level_orderIndex, único]; foreignKeysOf("text_summary") está vacío; columns("text_summary") tiene la nulabilidad de la entidad; texto, sesión y paso siguen enteros; Room abre la base, textDao().get("t9")!!.pageMap == "UNKNOWN" y summaryDao().withStatus() está vacío
  - MigrationTest.cadaSaltoDeVersionTieneSuMigracion sigue pasando con VERSION = 11 (sin cambios en el test)
  - SummaryDaoTest: enqueue devuelve -1 para un id repetido y también para otro id con el mismo (textId, level, orderIndex)
  - SummaryDaoTest: markDone sobre una fila PENDING devuelve 1 y escribe summary, model, completedAt y questionSetId; un segundo markDone devuelve 0 y NO cambia el resumen
  - SummaryDaoTest: markAttempt y markWaiting no tocan una fila DONE ni una FAILED; markWaiting no cambia attempts
  - SummaryDaoTest: rearmFailed solo pasa a PENDING, con attempts 0 y lastError null, las FAILED de ese texto
  - SummaryDaoTest: ofText ordena CHUNK < CHAPTER < BOOK y luego por orderIndex; observeOfText emite tras enqueue
  - SummaryDaoTest: withStatus() devuelve solo las PENDING; allForExport sale en orden estable; restoreSummaries es IGNORE

### T4 — qgen:api: el puerto BookQuestionModel y las marcas de los conjuntos del libro
- crear: ['qgen/api/src/main/kotlin/app/lectio/qgen/api/BookQuestionModel.kt', 'qgen/api/src/test/kotlin/app/lectio/qgen/api/BookQuestionMarksTest.kt']
- modificar: []
- depende de: ['T1']

Escribir en un solo fichero todo el bloque «:qgen:api» del contrato: RemoteModelTarget, ChunkDigestRequest, DigestPart, DigestRequest (con `init { require(level != SummaryLevel.CHUNK) }`), ModelDigest, ModelOutcome, ConnectionProbe, BookQuestionModel y BookQuestionMarks.

El KDoc de BookQuestionModel dice:
- que NO es un QuestionGenerator ni entra en el QuestionResolver (docs/10 §145);
- que solo recibe un trozo o resúmenes, nunca el libro entero (§148b);
- el contrato de los offsets: sobre `body` sin trim (docs/06 §2.2);
- que Unreachable y ModelMissing no son culpa de la fila y no deben gastar intentos.

BookQuestionMarks.levelOf devuelve el nivel escrito tras MARK, o null.

Sin dependencias nuevas: SummaryLevel viene de :core:model, que :qgen:api ya expone con api.

Tests:
  - versionOf("ollama-p1", "qwen3.5:9b", CHUNK) == "ollama-p1/qwen3.5:9b+book-chunk"
  - un '#' en el nombre del modelo se sustituye (questionSetIdOf corta por '#')
  - isBookSet es true solo con REMOTE_LLM y la marca; es false con LOCAL_HEURISTIC y con un REMOTE_LLM sin marca
  - levelOf recupera los tres niveles y devuelve null sin marca
  - DigestRequest con level CHUNK lanza

### T5 — domain (A): puertos, cerrojo de la presentación, acceso remoto, plan de la cola y el arreglo de la caché
- crear: ['domain/src/main/kotlin/app/lectio/domain/BookSummaryPorts.kt', 'domain/src/main/kotlin/app/lectio/domain/PresentationLatch.kt', 'domain/src/main/kotlin/app/lectio/domain/RemoteModelAccess.kt', 'domain/src/main/kotlin/app/lectio/domain/BookOutline.kt', 'domain/src/main/kotlin/app/lectio/domain/SummaryPlanner.kt', 'domain/src/main/kotlin/app/lectio/domain/SummaryQueueOrder.kt', 'domain/src/test/kotlin/app/lectio/domain/BookOutlineTest.kt', 'domain/src/test/kotlin/app/lectio/domain/SummaryPlannerTest.kt', 'domain/src/test/kotlin/app/lectio/domain/SummaryQueueOrderTest.kt', 'domain/src/test/kotlin/app/lectio/domain/RemoteModelAccessTest.kt', 'domain/src/test/kotlin/app/lectio/domain/PresentationLatchTest.kt', 'domain/src/test/kotlin/app/lectio/domain/BookQuestionCacheTest.kt']
- modificar: ['domain/src/main/kotlin/app/lectio/domain/StoredQuestionSets.kt']
- depende de: ['T1', 'T4']

Kotlin puro (regla 1), con las firmas exactas del bloque de tipos.

1. BookSummaryPorts.kt: SummaryRepository, SummaryQueueScheduler, QueueStop, QueuePass, SummaryQueueRunner y BookSummaryEnqueuer.

2. PresentationLatch: un contador protegido por `synchronized` y un MutableStateFlow<Boolean> que se pone a true con el primer hold y a false cuando se cierra el último. Cada hold() devuelve un AutoCloseable propio con un flag atómico, así que cerrarlo dos veces no descuenta dos. KDoc: regla 4. Contrato para el área 1: el lector toma el cerrojo al abrirse (ReaderViewModel y ConventionalViewModel) y lo suelta en onCleared.

3. RemoteModelAccess.of: en este orden, OFF si !remoteLlmEnabled; NO_SERVER si RemoteEndpoint.parse da null; CLEARTEXT_REFUSED si !isAllowed; NOT_CONFIRMED si acceptedHost != endpoint.authority; si no, READY. targetOf devuelve RemoteModelTarget(endpoint.baseUrl, remoteLlmModel) solo en READY.

4. BookOutline: ordena capítulos y trozos por orderIndex. chapterIndexOf devuelve el capítulo c con c.charStart <= chunk.charStart < c.charEnd; si no hay nivel de capítulo, 0. chapterLabel devuelve la etiqueta del capítulo, o "" si no hay nivel de capítulo.

5. SummaryPlanner.missingRows(text, outline, completados, existentes, ahora):
(a) Si !isEligible devuelve vacío.
(b) Una fila CHUNK PENDING por cada trozo completado sin fila, con segmentHash = chunk.contentHash y orderIndex = chunk.orderIndex.
(c) Si hasChapterLevel: una fila CHAPTER por cada capítulo que no la tenga y cuyos trozos tengan TODOS una fila terminal (existente o nueva; las nuevas son PENDING, luego no terminales), con al menos una DONE; segmentHash = chapter.contentHash.
(d) Si hasBookLevel y no existe fila BOOK: una fila BOOK cuando todas las unidades (capítulos, o trozos si no hay nivel de capítulo) tengan fila terminal y al menos una DONE; segmentHash = text.contentHash, segmentId = null, orderIndex = 0.
Toda fila nueva nace con attempts 0, enqueuedAt = now y los demás campos a null.

6. previousSummaries: los `summary` de las filas CHUNK en DONE del mismo capítulo con orderIndex menor, los últimos MAX_PREVIOUS_SUMMARIES, del más antiguo al más reciente.

7. partsOf:
- para CHAPTER, los resúmenes DONE de sus trozos, con etiqueta "Parte n";
- para BOOK, los de los capítulos (etiqueta = chapterLabel o "Capítulo n"), o los de los trozos si no hay nivel de capítulo.

8. SummaryQueueOrder.next: agrupa por texto; los textos van por el enqueuedAt mínimo de sus pendientes y después por textId; dentro de un texto, rango de nivel (CHUNK 0, CHAPTER 1, BOOK 2) y después orderIndex; se salta skipTextIds.

9. StoredQuestionSets.kt, líneas 60-65: StoredQuestionSetCache.find filtra además `!BookQuestionMarks.isBookSet(it.set.generatorId, it.set.generatorVersion)`. El KDoc explica que sin este filtro un B del modelo le gana al C local, y el resolutor lo serviría como pregunta inmediata: movería el adaptativo y la gastaría (docs/10 §145).

Tests:
  - BookOutlineTest: con 3 capítulos, cada trozo cae en el suyo; sin capítulos, hasChapterLevel false y chapterIndexOf 0; con 1 capítulo, hasChapterLevel false; un texto de 1 trozo tiene hasBookLevel false
  - SummaryPlannerTest: solo los trozos completados reciben fila; los ids son deterministas; un texto curado, reservado BASELINE o TRANSFER, o quitado no recibe ninguna
  - SummaryPlannerTest: el capítulo NO se encola con un trozo sin leer ni con un trozo PENDING; SÍ con todos terminales y uno DONE; sin nivel de capítulo nunca hay filas CHAPTER
  - SummaryPlannerTest: el libro se encola cuando los capítulos son terminales; sin capítulos, cuando lo son los trozos; nunca en un texto de un solo trozo; su segmentHash es el del texto y su segmentId es null
  - SummaryPlannerTest: una fila existente no se duplica; previousSummaries solo toma las DONE anteriores del MISMO capítulo, como mucho 3 y en orden; partsOf del libro usa los capítulos
  - SummaryQueueOrderTest: el texto con la pendiente más antigua va primero; dentro de un texto, CHUNK antes que CHAPTER y CHAPTER antes que BOOK; el trozo 4 va antes que el 5 aunque el 4 se encolara después; skipTextIds salta ese texto
  - RemoteModelAccessTest: los cinco estados, con http a 8.8.8.8 → CLEARTEXT_REFUSED y un cambio de puerto → NOT_CONFIRMED
  - PresentationLatchTest: hold → true; dos hold y un close → sigue true; close repetido no descuenta dos; todos cerrados → false
  - BookQuestionCacheTest: con un conjunto LOCAL_HEURISTIC C y uno REMOTE_LLM B con marca de libro sobre el mismo hash, StoredQuestionSetCache.find devuelve el local; con solo el del libro devuelve null; un REMOTE_LLM SIN marca sí se devuelve; stableIdOf de los tres niveles con el mismo hash da tres ids distintos

### T6 — domain (B): encolar, procesar la cola, probar la conexión y leer lo que dejó el modelo
- crear: ['domain/src/main/kotlin/app/lectio/domain/EnqueueBookSummaries.kt', 'domain/src/main/kotlin/app/lectio/domain/ProcessSummaryQueue.kt', 'domain/src/main/kotlin/app/lectio/domain/ProbeRemoteModel.kt', 'domain/src/main/kotlin/app/lectio/domain/BookDigest.kt', 'domain/src/test/kotlin/app/lectio/domain/SummaryFakes.kt', 'domain/src/test/kotlin/app/lectio/domain/EnqueueBookSummariesTest.kt', 'domain/src/test/kotlin/app/lectio/domain/ProcessSummaryQueueTest.kt', 'domain/src/test/kotlin/app/lectio/domain/ProbeRemoteModelTest.kt', 'domain/src/test/kotlin/app/lectio/domain/BookDigestTest.kt']
- modificar: []
- depende de: ['T1', 'T4', 'T5']

Kotlin puro, con las firmas del bloque de tipos y sin ningún puerto `= null` (OptionalPortsTest).

1. EnqueueBookSummaries.enqueueRead(textId):
- devuelve 0 si remoteLlmEnabled es false, si el texto no existe o si no es elegible;
- carga los segmentos (texts.segments CHAPTER y CHUNK), los completados (`sessions.observeCompletedSegmentIds(textId).first()`) y las filas existentes;
- inserta `SummaryPlanner.missingRows(...)`;
- después, si RemoteModelAccess.of(prefs) == READY y !gate.presenting.value, llama a scheduler.kick(). Desde el lector el cerrojo está cogido, así que no hay kick; desde la ficha, sí.
enqueueAllInPipeline recorre summaries.textIds() y hace lo mismo sin kick. Sirve para promover capítulos o el libro tras una restauración o un cierre perdido.

2. ProcessSummaryQueue.run(budget), en bucle:
(a) prefs = settings.preferences.first(); si RemoteModelAccess no es READY → NOT_ALLOWED.
(b) Si gate.presenting.value → PRESENTING.
(c) Si el tiempo transcurrido (timeSource.markNow()) ≥ budget → BUDGET.
(d) Se toman las pendientes; se saltan los textos quitados o inexistentes y los que ya fallaron en esta pasada; `SummaryQueueOrder.next`; si no hay nada → EMPTY.
(e) Construir la petición:
- CHUNK: el contenido con `runCatching { texts.content(id) }` (si falla: markWaiting("CONTENT_MISSING") y se salta el texto); el segmento (si no existe: markAttempt(failed = true, "SEGMENT_MISSING")); si segment.contentHash != row.segmentHash → FAILED "SEGMENT_CHANGED"; body = content.substring(charStart, charEnd) SIN trim; previous = SummaryPlanner.previousSummaries.
- CHAPTER y BOOK: DigestRequest con partsOf; si no hay partes → FAILED "NOTHING_TO_SUMMARIZE".
En las dos, attempt = row.attempts.
(f) Llamar al modelo EN CARRERA con el cerrojo. Si gate.presenting pasa a true durante la llamada, se cancela y se devuelve PRESENTING sin tocar la fila. Implementación: coroutineScope con dos async y select, o un launch que cancela el ámbito.
(g) Tratar el resultado:
- Done: si hay preguntas, `questions.persist(GeneratedQuestionSet(segmentHash = row.segmentHash, generatorId = GeneratorIds.REMOTE_LLM, generatorVersion = BookQuestionMarks.versionOf(digest.promptVersion, digest.model, row.level), qualityTier = QualityTier.B, language = text.language, questions = digest.questions, variant = null), segmentId = row.segmentId)`; luego markDone con note = null o "NO_QUESTIONS: A=1, B=2" a partir de discarded; luego enqueue(missingRows) para promover el capítulo o el libro.
- Unreachable: markWaiting("UNREACHABLE: …") → UNREACHABLE.
- ModelMissing: markWaiting("MODEL_MISSING: <m>") → MODEL_MISSING.
- NotAllowed → NOT_ALLOWED.
- Unusable: attempts+1; failed = attempts ≥ MAX_ATTEMPTS; markAttempt; si queda FAILED, promover; seguir el bucle.
- TooLong: markAttempt(failed = true, "TOO_LONG: est/budget") y promover.
Las marcas de tiempo salen de clock.instant(); nada de currentTimeMillis (regla 4 y detekt).

3. ProbeRemoteModel: coge los borradores o, si no hay, los ajustes. Si RemoteEndpoint.parse da null → InvalidAddress sin llamar al modelo. Si !isAllowed → NotAllowed sin llamar. Si no, model.probe(RemoteModelTarget(baseUrl, model)). No exige el aviso de §147.

4. BookDigest.kt:
- LoadBookDigest construye los grupos en orden del libro: por cada capítulo, sus trozos DONE con conjunto (en orderIndex) y después el del capítulo; al final el del libro, con chapterIndex null. Carga cada conjunto con questions.load(questionSetId) y descarta los que falten.
- BookDigestProgress.of cuenta las filas; waitingReason es el lastError de la pendiente con el lastAttemptAt más reciente.
- ObserveBookDigestProgress mapea observeOfText.
- RetryFailedSummaries hace rearmFailed y el kick si READY y sin presentar.
Este fichero es el contrato hacia el área 3 (cuestionario y ficha).

5. SummaryFakes.kt: FakeSummaryRepository (en memoria, con la misma guarda de 'solo sobre PENDING' que el DAO), ScriptedBookQuestionModel (resultados en cola, guarda las peticiones y puede quedarse suspendido hasta que lo cancelen) y RecordingSummaryScheduler. Reutiliza FakeTextRepository, FakeSessionRepository, FakeQuestionRepository, FakeSettingsRepository, TestRecords y fixedClock de Fakes.kt.

Tests:
  - EnqueueBookSummariesTest: con la función apagada no se crea ninguna fila; con un texto curado o reservado, tampoco
  - EnqueueBookSummariesTest: un paso completado de un trozo crea su fila PENDING; los trozos leídos antes se rellenan en la misma llamada; releer un trozo DONE no crea nada; un paso abandonado (completed=false) no cuenta
  - EnqueueBookSummariesTest: con el cerrojo cogido no hay kick; sin cerrojo y READY, sí; NOT_CONFIRMED no hace kick pero sí encola
  - ProcessSummaryQueueTest: orden trozo 1 → trozo 2 (con el resumen del 1 como previous) → capítulo → libro; la petición del capítulo solo lleva resúmenes (ningún fragmento del cuerpo del texto aparece en ella)
  - ProcessSummaryQueueTest: en Done el conjunto se guarda con REMOTE_LLM, calidad B, variant null, la versión con la marca del nivel, segmentId del trozo, del capítulo o null en el libro, y segmentHash del segmento o del texto; la fila pasa a DONE con model, promptVersion y questionSetId
  - ProcessSummaryQueueTest: un Done sin preguntas deja la fila DONE con questionSetId null y un lastError NO_QUESTIONS con los motivos
  - ProcessSummaryQueueTest: Unreachable no cambia attempts, escribe lastError, corta con UNREACHABLE y no hace más llamadas
  - ProcessSummaryQueueTest: tres Unusable dejan la fila FAILED con attempts 3, y el attempt de cada petición crece (0, 1, 2); el capítulo se encola igual si hay otro trozo DONE; TooLong va a FAILED en una sola llamada
  - ProcessSummaryQueueTest: ModelMissing corta con MODEL_MISSING sin gastar intentos; apagado o sin confirmar da NOT_ALLOWED con cero llamadas
  - ProcessSummaryQueueTest (regla 4): con el cerrojo cogido antes de empezar, cero llamadas y PRESENTING; si se coge DURANTE una llamada, esa llamada queda cancelada, la fila no cambia y se para con PRESENTING
  - ProcessSummaryQueueTest: BUDGET con TestTimeSource; un texto quitado se salta; sin contenido, CONTENT_MISSING en esa fila mientras los demás textos siguen; un hash cambiado da FAILED SEGMENT_CHANGED
  - ProbeRemoteModelTest: los borradores mandan sobre los ajustes; una dirección inválida da InvalidAddress sin llamar al modelo; http a una IP pública da NotAllowed sin llamar
  - BookDigestTest: los grupos salen en orden de libro con sus etiquetas y solo de filas DONE con conjunto; los recuentos del progreso y waitingReason salen de la pendiente más reciente

### T7 — qgen:remote: cliente de Ollama, prompts, analizador, cita, verificación de la clave y el módulo con INTERNET
- crear: ['qgen/remote/build.gradle.kts', 'qgen/remote/src/main/AndroidManifest.xml', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/OllamaBookQuestionModel.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/OllamaTransport.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/UrlConnectionTransport.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/OllamaApi.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/OllamaLimits.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/Prompts.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/PromptBudget.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/DigestParser.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/QuoteLocator.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/TriviaFilter.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/KeyVerifier.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/Seeds.kt', 'qgen/remote/src/main/kotlin/app/lectio/qgen/remote/di/RemoteModelModule.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/FakeOllamaServer.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/QuoteLocatorTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/DigestParserTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/TriviaFilterTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/PromptsTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/PromptBudgetTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/OllamaBookQuestionModelTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/UrlConnectionTransportTest.kt', 'qgen/remote/src/test/kotlin/app/lectio/qgen/remote/ProbeTest.kt']
- modificar: ['settings.gradle.kts']
- depende de: ['T1', 'T4']

1. settings.gradle.kts: después de `include(":qgen:curated")` (línea 44), añadir `include(":qgen:remote")` con el comentario 'Fase 9: el modelo que corre en el PC del usuario con Ollama (docs/10 §145–§148); el único módulo con INTERNET (regla 7)'.

2. build.gradle.kts:
- plugins: lectio.android.library, com.google.devtools.ksp, com.google.dagger.hilt.android y org.jetbrains.kotlin.plugin.serialization;
- namespace "app.lectio.qgen.remote";
- dependencias: api(project(":qgen:api")), implementation(libs.kotlinx.serialization.json), implementation(libs.kotlinx.coroutines.android), implementation(libs.hilt.android), ksp(libs.hilt.compiler), testImplementation(libs.kotlinx.coroutines.test);
- NO depende de :domain ni de :core:database.

3. AndroidManifest.xml: `<uses-permission android:name="android.permission.INTERNET"/>` y `<application android:usesCleartextTraffic="true"/>`. Un comentario explica la regla 7, que un network_security_config no expresa rangos, y que la política de http solo a la red local vive en RemoteEndpoint y se aplica antes de cada conexión.

4. UrlConnectionTransport, antes de abrir:
- si !endpoint.isAllowed, lanza TransportFailure.NotAllowed sin abrir ningún socket;
- instanceFollowRedirects = false; connectTimeout 3 s; readTimeout según el parámetro; setFixedLengthStreamingMode; Content-Type application/json; charset=utf-8;
- lee el cuerpo de getInputStream o de getErrorStream;
- ConnectException, NoRouteToHostException, UnknownHostException, SocketTimeoutException o cualquier IOException → TransportFailure.Unreachable;
- cancelable: `coroutineScope { val call = async(Dispatchers.IO) { runInterruptible { exchange() } }; try { call.await() } catch (e: CancellationException) { connection.disconnect(); throw e } }`.
Nada de currentTimeMillis ni delay.

5. OllamaBookQuestionModel.digestChunk:
- parsea el endpoint;
- construye el system y el user del trozo;
- PromptBudget: si no cabe, quita resúmenes previos de uno en uno; si el cuerpo solo sigue sin caber, TooLong;
- POST /api/chat con ChatRequest(format = CHUNK_SCHEMA, options = ChatOptions(4096, 0.3, 1024, Seeds.of(segmentHash, level, attempt)));
- respuestas HTTP: 404 cuyo cuerpo contiene "not found" → ModelMissing; ≥ 500 → Unreachable; otro no-2xx → Unusable("HTTP n");
- `done_reason == "length"` → Unusable("OUTPUT_TRUNCATED"); promptEvalCount ≥ INPUT_BUDGET_TOKENS + SAFETY_TOKENS → Unusable("CONTEXT_OVERFLOW");
- DigestParser.parse(message.content, withQuote = true) nulo → Unusable("MALFORMED_JSON");
- resumen en blanco → Unusable("EMPTY_SUMMARY"); más de 2× el límite de palabras → Unusable("SUMMARY_TOO_LONG").

Cada pregunta pasa, en este orden:
(a) typeOf: IDEA_PRINCIPAL→MAIN_IDEA, INFERENCIA→INFERENCE, CAUSA→CAUSAL; otro valor → UNKNOWN_TYPE;
(b) exactamente 4 opciones y 0 ≤ correcta ≤ 3; si no, MALFORMED;
(c) stripOptionMarker(opcion, i): quita "a) ", "A) ", "a. ", "(a) ", "a - " o "1) " SOLO si la marca es la de su posición i;
(d) TriviaFilter;
(e) enunciado repetido → DUPLICATE_STEM;
(f) evidencia: MAIN_IDEA, null; INFERENCE y CAUSAL, QuoteLocator.locate(body, cita), y si da null → QUOTE_NOT_FOUND;
(g) GeneratedQuestion y QuestionQualityGate.reject; el motivo va a discarded por su nombre;
(h) KeyVerifier sobre el body: Disagrees → KEY_MISMATCH; Unusable → VERIFY_UNUSABLE; Unreachable → todo el resultado es ModelOutcome.Unreachable.
Devuelve Done(ModelDigest(summary.trim(), aceptadas, response.model, Prompts.VERSION, discarded)).

`digest` (capítulo y libro) sigue el mismo flujo con DIGEST_SCHEMA, sin cita y sin evidencia; la verificación usa como fuente los resúmenes unidos. Si las partes no caben, se condensan por lotes con CONDENSE_SCHEMA; las partes nuevas se etiquetan "Partes a–b"; como mucho MAX_CONDENSE_ROUNDS rondas, y si aun así no cabe, TooLong.

6. QuoteLocator:
- construye la versión normalizada del cuerpo con un IntArray de índices originales: los espacios en blanco, incluido U+00A0, se colapsan a uno; «»“”„" pasan a "; ‘’' pasan a '; —– pasan a -; cada carácter pasa a Char.lowercaseChar();
- la cita recibe lo mismo más NFC (java.text.Normalizer), y se le quitan espacios, comillas y .,;: de los extremos;
- se parte por "..." o "…"; cada trozo, recortado, debe tener ≥ 20 caracteres y aparecer en orden (cada búsqueda empieza donde acabó la anterior);
- Evidence(inicio original del primero, fin original del último); si fin − inicio > 600 → null.

7. TriviaFilter:
- NUMERIC_OPTIONS si dos opciones o más contienen algún dígito;
- NAME_OPTIONS si tres o más tienen 1–3 palabras y todas empiezan por mayúscula;
- YES_NO si alguna opción es sí, no, verdadero o falso;
- ALL_OR_NONE si alguna es 'todas las anteriores' o 'ninguna de las anteriores'.
Son heurísticas 🟦 y el KDoc lo dice.

8. Prompts (texto exacto; {x} es un parámetro). La constante `RULES` es:
"Reglas de las preguntas:
- tipo: IDEA_PRINCIPAL (de qué trata o qué sostiene), INFERENCIA (lo que se deduce sin estar dicho) o CAUSA (por qué ocurre algo, según el texto).
- enunciado: una pregunta completa que se entienda sin ver las opciones.
- opciones: exactamente cuatro, plausibles y de longitud parecida, sin letras ni números delante. Solo una es correcta según el texto; las otras tres son falsas según el texto, no solo menos buenas.
- correcta: la posición de la correcta, de 0 a 3.
- Prohibido preguntar por fechas, cifras, cantidades o nombres propios sueltos; preguntas de sí o no; «todas las anteriores» o «ninguna de las anteriores»; opciones que se puedan acertar sin haber leído."

SYSTEM: "Eres un profesor que prepara preguntas de comprensión lectora de opción múltiple sobre un libro que alguien está leyendo. Contestas solo con un objeto JSON que cumple el esquema que se te da, sin texto fuera de él. Escribes el resumen y las preguntas en {idioma}." Aquí idioma es 'español' para es, 'inglés' para en y 'el idioma del texto' en cualquier otro caso.

CHUNK: "Lo anterior en este capítulo, resumido:
<<<
{previos separados por una línea en blanco | (el fragmento abre el capítulo)}
>>>

Capítulo: {etiqueta | (sin título)}

Fragmento que el lector acaba de terminar:
<<<
{body}
>>>

Devuelve:
- resumen: lo que dice este fragmento, en 80 palabras como máximo, en prosa. No resumas lo anterior.
- preguntas: una o dos preguntas sobre este fragmento, no sobre lo anterior.
- cita, en cada pregunta: un pasaje copiado letra por letra del fragmento que justifique la respuesta correcta, de 20 a 200 caracteres. No lo reformules. Si hacen falta dos pasajes separados, únelos con «...».

{RULES}"

CHAPTER: "Libro: {título}
Capítulo: {etiqueta | (sin título)}

Resúmenes de las partes de este capítulo, en el orden en que se leyeron:
1. {…}
2. {…}

Devuelve:
- resumen: el capítulo entero en 150 palabras como máximo: su hilo, no una lista de sus partes.
- preguntas: una o dos preguntas sobre el capítulo en su conjunto —cómo se relacionan sus partes, qué sostiene, por qué pasa lo que pasa— que no se puedan responder con una sola de sus partes. Usa solo lo que dicen los resúmenes: no añadas nada que no esté en ellos.

{RULES}"

BOOK: "Libro: {título}

Resúmenes de sus capítulos, en orden:
1. {etiqueta}: {…}

Devuelve:
- resumen: el libro entero en 200 palabras como máximo.
- preguntas: una o dos preguntas sobre el libro en su conjunto: su tesis o su hilo, cómo cambia algo de principio a fin, por qué termina como termina. Que no se puedan responder con un solo capítulo. Usa solo lo que dicen los resúmenes.

{RULES}"

CONDENSE: "Estos son resúmenes consecutivos de partes de un mismo {capítulo|libro}:
1. …
Júntalos en un solo resumen de 120 palabras como máximo que conserve el orden de los hechos y de las ideas."

VERIFY, con su propio system "Eres un lector atento. Contestas solo con un objeto JSON.": "Texto:
<<<
{fuente}
>>>

Pregunta: {enunciado}
0: …
1: …
2: …
3: …

Según el texto, ¿qué opción es la correcta?"

9. Esquemas, construidos con buildJsonObject. CHUNK_SCHEMA es {type: object, required: [resumen, preguntas], properties: {resumen: string, preguntas: {type: array, minItems: 1, maxItems: 2, items: {type: object, required: [tipo, enunciado, opciones, correcta, cita], properties: {tipo: {enum: [IDEA_PRINCIPAL, INFERENCIA, CAUSA]}, enunciado: string, opciones: {type: array, minItems: 4, maxItems: 4, items: string}, correcta: {type: integer, enum: [0, 1, 2, 3]}, cita: string}}}}}. DIGEST_SCHEMA es igual sin cita. CONDENSE_SCHEMA es {resumen}. VERIFY_SCHEMA es {correcta: integer, enum [0..3]}.

10. KeyVerifier: baraja con kotlin.random.Random(seed), donde la semilla es Seeds.of(segmentHash, "verify", índice, attempt); usa temperatura 0, num_predict 32 y read 60 s; convierte el índice devuelto a la posición original.

11. probe:
- GET /api/version, que debe traer `version` (si no → NotOllama);
- GET /api/tags y busca el modelo por nombre exacto, o por nombre+":latest" si el modelo no lleva etiqueta;
- Ready, o ModelMissing con la lista de modelos disponibles;
- los fallos de transporte dan Unreachable o NotAllowed.

12. RemoteModelModule, tal como está en el bloque de tipos.

13. Servidor falso (FakeOllamaServer): `java.net.ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))` con un hilo que acepta conexiones, lee las cabeceras hasta la línea vacía y Content-Length bytes de cuerpo, guarda (método, ruta, cuerpo) y responde con una respuesta programada y `Connection: close`. Puede retrasar una respuesta para las pruebas de cancelación. No usar com.sun.net.httpserver (no está en android.jar, contra el que compilan los tests unitarios de un módulo Android) ni MockWebServer (sería una biblioteca nueva).

Nunca se registra en el log el texto de un trozo: solo recuentos y motivos.

Tests:
  - QuoteLocatorTest: cita exacta; con saltos de línea y espacios distintos; mayúscula inicial cambiada; comillas rectas contra «» del cuerpo; «...» con dos trozos en orden da el tramo del primero al último; un trozo de menos de 20 caracteres o trozos desordenados dan null; un tramo de más de 600 da null; con un cuerpo que empieza por "\n\n" los offsets son sobre el cuerpo SIN trim; una cita en NFD encuentra un cuerpo NFC
  - DigestParserTest: quita "a) ", "A) ", "a. ", "(a) " y "1) " solo cuando la marca es la de su posición y deja "A) " en la posición 2; tolera ```json; traduce los tres tipos; una correcta fuera de 0..3 da MALFORMED; sin 'preguntas' devuelve null
  - TriviaFilterTest: rechaza cifras en dos opciones, tres nombres propios, sí/no y 'todas las anteriores'; deja pasar opciones normales de idea principal
  - PromptsTest: el prompt de trozo contiene el cuerpo tal cual y los resúmenes previos; los de capítulo y libro contienen los resúmenes y no tienen dónde recibir texto; los esquemas tienen maxItems 2, opciones de 4 exactas, correcta en enum 0..3; cita es obligatoria en CHUNK_SCHEMA y no existe en DIGEST_SCHEMA
  - PromptBudgetTest: un trozo de 600 palabras con 3 resúmenes cabe; uno de 4.000 no cabe ni sin resúmenes, y lo primero que se quita son los resúmenes
  - OllamaBookQuestionModelTest (doble de transporte): el cuerpo del POST lleva model, stream=false, think=false, keep_alive "10m", options con num_ctx 4096, temperature 0.3, num_predict 1024 y seed, y format igual al esquema; attempt 1 y attempt 2 dan seeds distintas
  - OllamaBookQuestionModelTest: camino feliz con prefijos 'a) ' y una cita con '...' → evidencia correcta; INFERENCE sin cita encontrada se descarta; MAIN_IDEA sale con evidencia null
  - OllamaBookQuestionModelTest: la verificación que devuelve otra opción descarta la pregunta con KEY_MISMATCH; una que devuelve la posición barajada de la correcta la conserva; un rechazo de la puerta se cuenta en discarded
  - OllamaBookQuestionModelTest: prompt_eval_count desbordado → Unusable CONTEXT_OVERFLOW; done_reason length → Unusable; 404 'model not found' → ModelMissing; 500 → Unreachable; 400 → Unusable; resumen vacío o de más del doble del límite → Unusable
  - OllamaBookQuestionModelTest: un capítulo que no cabe se condensa (el doble cuenta las llamadas CONDENSE) y la llamada final sí cabe; un fallo de transporte en la verificación hace Unreachable el trozo entero
  - UrlConnectionTransportTest (servidor falso con ServerSocket): POST de ida y vuelta con Content-Length; un puerto cerrado da Unreachable; http a 203.0.113.5 da NotAllowed sin abrir ningún socket; un 302 no se sigue; cancelar durante una respuesta lenta devuelve en menos de 2 s y el servidor ve la conexión cerrada
  - ProbeTest: Ready con la versión y el modelo presente; 'gemma4' encuentra 'gemma4:latest'; ModelMissing lista los disponibles; una respuesta que no es JSON da NotOllama

### T8 — data:export: text_summary en el volcado y en la restauración, no en el paquete
- crear: []
- modificar: ['data/export/src/main/kotlin/app/lectio/data/export/ExportData.kt', 'data/export/src/main/kotlin/app/lectio/data/export/FullJson.kt', 'data/export/src/main/kotlin/app/lectio/data/export/FullJsonReader.kt', 'data/export/src/main/kotlin/app/lectio/data/export/RestorePlan.kt', 'data/export/src/test/kotlin/app/lectio/data/export/FullJsonTest.kt', 'data/export/src/test/kotlin/app/lectio/data/export/FullJsonReaderTest.kt', 'data/export/src/test/kotlin/app/lectio/data/export/RestorePlanTest.kt']
- depende de: ['T1']

1. ExportData.kt: añadir `val summaries: List<TextSummaryRecord> = emptyList()` en el bloque 'Solo para lectio-full.json', después de `profiles` (línea 94). El KDoc justifica la decisión D6: fuera del paquete porque no es una medida; dentro del volcado porque sin ella se reenviarían al PC trozos ya resumidos (§145). ResearchBundleWriter.TABLES no cambia.

2. FullJson.kt: en el mapa de tablas, añadir `"summaries" to array(data.summaries)` después de "profiles" (línea 293), y un párrafo en el KDoc de la clase.

3. FullJsonReader.kt: en tablesOf, añadir `summaries = tables.rows("summaries", TextSummaryRecord.serializer())` (después de la línea 170).

4. RestorePlan.kt:
- en `kept`, después de textSegments (línea 356): `summaries = backup.summaries.filter { it.textId in textIds }`, con el comentario 'como los trozos: sin su texto no hay qué resumir';
- en orphansOf (444-450): añadir `"summaries" to (backup.summaries.size - kept.summaries.size)`;
- en el KDoc de la clase (267-273): una línea que diga que text_summary cuelga de su texto.

Tests:
  - FullJsonTest 'el volcado lleva ... TODAS las tablas': el conjunto de claves incluye "summaries"
  - FullJsonTest: ResearchBundleWriter.TABLES no contiene ninguna tabla de resúmenes
  - FullJsonReaderTest: una fila PENDING con summary, model y completedAt nulos y otra DONE van y vuelven iguales, y los nulos siguen nulos; un volcado sin la clave "summaries" se lee con la lista vacía
  - RestorePlanTest: las filas de un texto que no entra (duplicado por contentHash) quedan fuera y cuentan en Orphans["summaries"]; las de un texto que ya estaba o que entra se quedan

### T9 — data:sessions (persistencia): RoomSummaryRepository, exportar y restaurar
- crear: ['data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomSummaryRepository.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomSummaryRepositoryTest.kt']
- modificar: ['data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomDataExporter.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomDataImporter.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomDataExporterTest.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomDataImporterTest.kt']
- depende de: ['T3', 'T5', 'T8']

1. RoomSummaryRepository(summaries: SummaryDao) : SummaryRepository. No lleva @Inject: se provee en SummaryModule (T10).
- enqueue devuelve el número de filas nuevas, es decir, las que no dieron -1;
- markDone, markAttempt y markWaiting devuelven `filas == 1`; en markAttempt, `failed` se traduce a status = FAILED o PENDING;
- en el mismo fichero, las funciones internas `TextSummaryEntity.toRecord()` y `TextSummaryRecord.toEntity()`.

2. RoomDataExporter.kt:
- añadir el getter `private val summaries get() = lectio.summaryDao()` (hacia la línea 66);
- en el ExportData (después de la línea 131, junto a texts y textSegments): `summaries = summaries.allForExport().map { it.toRecord() }`, con el comentario 'solo la usa el volcado'.

3. RoomDataImporter.kt:
- en write(), dentro de la transacción y después de "questions" (línea 133): `"summaries" to lectio.summaryDao().restoreSummaries(data.summaries.map { it.toEntity() }).inserted()`, con el comentario 'detrás de los textos y de los conjuntos: su questionSetId apunta a un conjunto ya escrito; IGNORE: una fila DONE que ya está no se pisa';
- en skipped() (hacia la línea 296): añadir "summaries".

El pageMap de `text` viaja solo, dentro de TextRecord.

Tests:
  - RoomSummaryRepositoryTest (Room en memoria con Robolectric): enqueue cuenta solo las nuevas; markDone no reescribe una fila DONE; pending devuelve solo PENDING; rearmFailed; observeOfText emite
  - RoomDataExporterTest: el ExportData lleva las filas de text_summary y el pageMap de cada texto
  - RoomDataImporterTest: el viaje entero de una base a otra conserva text_summary (DONE con su resumen y PENDING con sus intentos) y text.pageMap; restaurar dos veces no duplica y la segunda vez cuenta las filas como saltadas

### T10 — data:sessions (cola): trabajador, planificador de WorkManager, puerta de la cola y cableado Hilt
- crear: ['data/sessions/src/main/kotlin/app/lectio/data/sessions/SummaryQueueWorker.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/WorkManagerSummaryScheduler.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/SummaryQueueGate.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/di/SummaryModule.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/SummaryQueueWorkerTest.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/WorkManagerSummarySchedulerTest.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/SummaryQueueGateTest.kt']
- modificar: ['data/sessions/build.gradle.kts']
- depende de: ['T5', 'T6', 'T9']

1. WorkManagerSummaryScheduler. Petición: `OneTimeWorkRequestBuilder<SummaryQueueWorker>()` con `.setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))`, `.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)` y `.addTag(TAG)`.
- kick(): si `getWorkInfosForUniqueWorkFlow(WORK_NAME).first()` tiene alguno en RUNNING, no hace nada; si no, `enqueueUniqueWork(WORK_NAME, REPLACE, petición)`. REPLACE adelanta un backoff de horas al abrir la app.
- continueAfterCurrent(): APPEND_OR_REPLACE.
- cancel(): cancelUniqueWork.
El KDoc explica por qué hay un solo trabajo global y no uno por texto (una GPU en serie). Como en WorkManagerRetentionScheduler, nota que esto no es temporización de presentación (regla 4).

2. SummaryQueueWorker, @HiltWorker, con doWork según el QueueStop que devuelva `runner.run(ProcessSummaryQueue.PASS_BUDGET)`:
- EMPTY, NOT_ALLOWED, PRESENTING o MODEL_MISSING → success();
- BUDGET → scheduler.continueAfterCurrent() y success();
- UNREACHABLE → retry();
- una excepción que no sea CancellationException → Log.w sin contenido del texto y failure(): no se entra en un bucle de reintentos por un error de programación, y el siguiente kick lo vuelve a intentar.

3. SummaryQueueGate.keepInSync(report): `combine(settings.preferences.map { RemoteModelAccess.of(it) to it.remoteLlmModel }.distinctUntilChanged(), gate.presenting) { … }.distinctUntilChanged().collect { … }`:
- OFF → scheduler.cancel();
- presenting → nada (reporta que espera);
- READY → enqueuer.enqueueAllInPipeline() y después scheduler.kick();
- NO_SERVER, CLEARTEXT_REFUSED o NOT_CONFIRMED → nada. Las filas esperan y no se envía nada sin el aviso de §147.
No termina nunca. KDoc con el patrón de RetentionQueueGate.

4. di/SummaryModule (@InstallIn(SingletonComponent)). Provee:
- SummaryRepository = RoomSummaryRepository(dao);
- PresentationLatch (@Singleton) y PresentationGate, que es ese mismo cerrojo;
- SummaryQueueScheduler (@Singleton) = WorkManagerSummaryScheduler(context);
- EnqueueBookSummaries y BookSummaryEnqueuer, que es el mismo objeto;
- SummaryQueueRunner = ProcessSummaryQueue(...). BookQuestionModel llega del RemoteModelModule de :qgen:remote a través del grafo de :app; este módulo solo ve la interfaz de :qgen:api;
- ProbeRemoteModel, LoadBookDigest, ObserveBookDigestProgress y RetryFailedSummaries.
SummaryDao lo provee PersistenceModule (T11).

5. data/sessions/build.gradle.kts, líneas 36-39: reescribir el comentario. El remoto ya está en el grafo, pero por :app y a través del puerto de :qgen:api; este módulo no depende de :qgen:remote. No añade dependencias: WorkManager, hilt-work y sus procesadores ya están.

Tests:
  - SummaryQueueWorkerTest (TestListenableWorkerBuilder con una fábrica a mano y un SummaryQueueRunner lambda): EMPTY → success; UNREACHABLE → retry; BUDGET → success y continueAfterCurrent llamado una vez; PRESENTING → success sin continuar; una excepción → failure
  - WorkManagerSummarySchedulerTest (WorkManagerTestInitHelper): kick deja un único trabajo con nombre WORK_NAME y restricción CONNECTED; dos kick seguidos dejan uno solo; cancel lo quita; continueAfterCurrent encadena
  - SummaryQueueGateTest: apagado → cancel; READY sin presentar → enqueueAllInPipeline y kick; con el cerrojo cogido → ningún kick, y al soltarlo → kick; NOT_CONFIRMED → ningún kick; cambiar un ajuste ajeno (letra) no provoca otro kick

### T11 — app: el módulo en el grafo, la puerta de la cola al arrancar, el DAO y la guarda automática de la regla 7
- crear: ['app/src/test/kotlin/app/lectio/trainer/NetworkPermissionOriginTest.kt']
- modificar: ['app/build.gradle.kts', 'app/src/main/AndroidManifest.xml', 'app/src/main/kotlin/app/lectio/trainer/LectioApplication.kt', 'app/src/main/kotlin/app/lectio/trainer/di/PersistenceModule.kt']
- depende de: ['T3', 'T7', 'T10']

1. app/build.gradle.kts:
- después de `implementation(project(":data:export"))` (línea 44): `implementation(project(":qgen:remote"))`, con el comentario 'el único módulo con INTERNET (regla 7); entra por su RemoteModelModule y su manifiesto';
- al final:
```
tasks.matching { it.name == "testDebugUnitTest" }.configureEach {
  dependsOn("processDebugManifest")
  val report = layout.buildDirectory.file("outputs/logs/manifest-merger-debug-report.txt")
  inputs.file(report).withPropertyName("manifestMergerReport")
  (this as Test).systemProperty("lectio.manifestMergerReport", report.get().asFile.absolutePath)
}
```
El CI no cambia: ya ejecuta testDebugUnitTest.

2. AndroidManifest.xml, líneas 5-34: reescribir los dos comentarios. INTERNET ya aparece en el fusionado, desde :qgen:remote, igual que usesCleartextTraffic. La comprobación ya no es a mano: la hace NetworkPermissionOriginTest. POST_NOTIFICATIONS no cambia.

3. LectioApplication:
- `@Inject lateinit var summaryQueue: dagger.Lazy<SummaryQueueGate>`;
- en onCreate, otro `appScope.launch { summaryQueue.get().keepInSync { Log.i(TAG, describe(it)) } }`, que no termina;
- `describe(SummaryQueueOutcome)` con un `when` exhaustivo sobre RemoteModelAccess, al registro local y sin texto;
- añadir un punto al KDoc: la cola del modelo del PC se dispara al abrir la app y cada vez que el lector suelta el cerrojo.

4. PersistenceModule, después de la línea 81: `@Provides fun summaryDao(db: LectioDatabase): SummaryDao = db.summaryDao()`.

5. NetworkPermissionOriginTest (JUnit 4 con aserciones de kotest, como OptionalPortsTest). El parser es una función privada: busca la línea sin sangría igual a `uses-permission#android.permission.INTERNET` y recoge las líneas siguientes que empiezan por 'ADDED from', 'MERGED from' o 'INJECTED from' hasta la siguiente clave de elemento. El origen es lo que va entre corchetes; sin corchetes, ':app'. Para el atributo, dentro del bloque `application` busca la línea '\tandroid:usesCleartextTraffic' y sus líneas '\t\t…'. Si falta la propiedad o el fichero, el test FALLA diciendo que el informe no está, nunca pasa en vacío.
Guarda de fuentes: recorre `*/src/main/**/*.kt` desde la raíz (el mismo sourceOf que OptionalPortsTest), excluye qgen/remote y los directorios build, y falla si encuentra `HttpURLConnection`, `java.net.Socket`, `java.net.URL` o `openConnection(`.

Tests:
  - elPermisoInternetSoloLoTraeQgenRemote: sobre el informe real, los orígenes son exactamente {":qgen:remote"}
  - usesCleartextTrafficSoloLoTraeQgenRemote: el atributo existe y su único origen es [:qgen:remote]
  - laGuardaCazaUnInternetDeOtroSitio: un informe sintético con 'ADDED from C:\\…\\app\\src\\main\\AndroidManifest.xml' y otro con 'MERGED from [com.squareup.okhttp3:okhttp:4.12.0]' dan una violación cada uno
  - laGuardaCazaQueFalteElPermiso: un informe sin INTERNET falla, porque :qgen:remote se habría salido del grafo
  - ningunCodigoDeProduccionFueraDeQgenRemoteAbreConexiones: pasa sobre el árbol real y, con una línea mutada que usa HttpURLConnection, falla

### T12 — feature:settings: la sección 8 «Avanzado», con el servidor, el modelo, el aviso de §147 y «Probar conexión»
- crear: ['feature/settings/src/main/kotlin/app/lectio/feature/settings/AdvancedSection.kt', 'feature/settings/src/main/kotlin/app/lectio/feature/settings/AdvancedUiState.kt', 'feature/settings/src/test/kotlin/app/lectio/feature/settings/AdvancedSettingsTest.kt']
- modificar: ['feature/settings/src/main/kotlin/app/lectio/feature/settings/SettingsUiState.kt', 'feature/settings/src/main/kotlin/app/lectio/feature/settings/SettingsViewModel.kt', 'feature/settings/src/main/kotlin/app/lectio/feature/settings/SettingsScreen.kt', 'feature/settings/src/main/res/values/strings.xml', 'feature/settings/src/main/res/values-en/strings.xml', 'feature/settings/src/test/kotlin/app/lectio/feature/settings/SettingsViewModelTest.kt', 'feature/settings/src/test/kotlin/app/lectio/feature/settings/SettingsScreenshotTest.kt']
- depende de: ['T1', 'T5', 'T6']

1. AdvancedUiState.kt:
- `data class AdvancedUiState(val urlDraft: String = "", val modelDraft: String = "", val access: RemoteModelAccess = RemoteModelAccess.OFF, val probe: ProbeUiState = ProbeUiState.Idle, val confirmHost: String? = null)`;
- `sealed interface ProbeUiState { data object Idle; data object Running; data class Done(val result: ConnectionProbe) }`.

2. SettingsUiState.kt:
- en el enum, después de DATA (línea 58): `ADVANCED`, con un KDoc que remita a la sección 8 de docs/07 §9;
- en SettingsUiState: el campo `val advanced: AdvancedUiState = AdvancedUiState()`;
- en SettingsIntent (antes de la línea 214): EditRemoteUrl(text), EditRemoteModel(text), SaveRemote, SetRemoteEnabled(enabled), ConfirmRemoteHost, DismissRemoteDialog y ProbeRemote.

3. SettingsViewModel:
- los dos constructores (39-57) reciben además `probe: ProbeRemoteModel`;
- el combine (62-65) incorpora un MutableStateFlow con el borrador; los borradores se inicializan con los ajustes la primera vez;
- SaveRemote: `settings.update { it.copy(remoteLlmServerUrl = urlDraft, remoteLlmModel = modelDraft).coherent() }`. Si la función está encendida y la nueva authority no es la aceptada, se abre el diálogo.
- SetRemoteEnabled(true): si RemoteEndpoint.parse(urlDraft) es nulo o no se admite, no enciende nada y la pantalla muestra el error; si no, confirmHost = authority y se abre el diálogo.
- SetRemoteEnabled(false): enabled = false; coherent() borra el host aceptado.
- ConfirmRemoteHost: `copy(remoteLlmEnabled = true, remoteLlmServerUrl = urlDraft, remoteLlmAcceptedHost = authority).coherent()`.
- ProbeRemote: Running, después Done(probe(urlDraft, modelDraft)), dentro de la misma red de try/catch que perform.
- reset (136-190): rama ADVANCED que vuelve a los valores de UserPreferences() en los cuatro campos remotos.

4. AdvancedSection.kt:
- `internal fun AdvancedSection(state: AdvancedUiState, prefs: UserPreferences, onIntent)`: la nota, el interruptor, los dos campos con «Guardar» (ImeAction.Done también guarda), el aviso de NOT_CONFIRMED con «Confirmar», «Probar conexión» y su resultado;
- `internal fun RemoteHostDialog(host, onIntent)`: el AlertDialog de §147.

5. SettingsScreen.kt, después de la línea 122 (DATA) y antes de DiagnosticsSection: `Section(SettingsSection.ADVANCED, R.string.settings_section_advanced, state, onIntent) { AdvancedSection(state.advanced, p, onIntent) }`, y a nivel de pantalla `state.advanced.confirmHost?.let { RemoteHostDialog(it, onIntent) }`.

6. Añadir las cadenas de la lista en ES y EN; el test de traducción exige las dos. Ninguna muestra un WPM (regla 2) ni promete un beneficio (P2).

7. La captura nueva settings_advanced.png la graba el integrador con recordRoborazziDebug: los agentes no compilan.

Tests:
  - AdvancedSettingsTest: encender con una dirección válida abre el diálogo con 'host:puerto' y no enciende hasta confirmar; confirmar guarda enabled y acceptedHost; «No enviar» lo deja apagado
  - AdvancedSettingsTest: cambiar la dirección con la función encendida pasa el acceso a NOT_CONFIRMED y vuelve a ofrecer el diálogo; http a una IP pública no deja encender y muestra el error de cifrado
  - AdvancedSettingsTest: «Probar conexión» usa los borradores y enseña Ready, ModelMissing o Unreachable; «Restaurar» de ADVANCED apaga la función y devuelve qwen3.5:9b
  - SettingsViewModelTest: sigue pasando con el nuevo constructor (un doble de BookQuestionModel dentro de ProbeRemoteModel)
  - SettingsScreenshotTest: captura nueva settings_advanced, con la sección desplegada, la dirección y el resultado de una prueba

## Cadenas
- settings_section_advanced | Avanzado | Advanced
- settings_remote_note | Un modelo que corre en tu PC con Ollama escribe preguntas sobre lo que terminas de leer de tus propios textos, para que las respondas al acabar el libro o desde su ficha. Son preguntas generadas por un modelo: no son una medida y no cambian tu velocidad, tu nivel ni tus estadísticas. | A model running on your PC with Ollama writes questions about what you finish reading in your own texts, for you to answer when you finish the book or from its page. They are questions generated by a model: they are not a measurement and they do not change your speed, your level or your statistics.
- settings_remote_enabled | Preguntas del libro con el modelo de mi PC | Book questions from the model on my PC
- settings_remote_enabled_desc | Se envía cada trozo que terminas de leer, con un resumen de lo anterior de su capítulo. Nunca el libro entero, nunca mientras lees y nunca los textos del corpus. | Each chunk you finish reading is sent, with a summary of what came before in its chapter. Never the whole book, never while you read and never the corpus texts.
- settings_remote_server | Dirección del servidor | Server address
- settings_remote_server_desc | La de tu PC en tu red, por ejemplo http://192.168.1.20:11434. Desde el emulador, http://10.0.2.2:11434. | Your PC's address on your network, for example http://192.168.1.20:11434. From the emulator, http://10.0.2.2:11434.
- settings_remote_server_invalid | No se entiende esta dirección. Escribe algo como http://192.168.1.20:11434. | This address cannot be understood. Write something like http://192.168.1.20:11434.
- settings_remote_server_cleartext | Una dirección http, sin cifrar, solo se admite dentro de tu red local. Fuera de ella, usa https. | An unencrypted http address is only allowed inside your local network. Outside it, use https.
- settings_remote_model | Modelo | Model
- settings_remote_model_desc | El nombre que tiene en Ollama. Por defecto, qwen3.5:9b. | Its name in Ollama. By default, qwen3.5:9b.
- settings_remote_save | Guardar | Save
- settings_remote_probe | Probar conexión | Test connection
- settings_remote_probe_running | Probando la conexión… | Testing the connection…
- settings_remote_probe_ready | Conectado a Ollama %1$s, con el modelo %2$s. | Connected to Ollama %1$s, with the model %2$s.
- settings_remote_probe_model_missing | El servidor responde, pero no tiene el modelo %1$s. En el PC: ollama pull %1$s | The server responds, but it does not have the model %1$s. On the PC: ollama pull %1$s
- settings_remote_probe_unreachable | El servidor no responde. Comprueba que el PC está encendido, en la misma red y con Ollama abierto. | The server does not respond. Check that the PC is on, on the same network and running Ollama.
- settings_remote_probe_not_ollama | Esa dirección responde, pero no como un servidor de Ollama. | That address responds, but not like an Ollama server.
- settings_remote_not_confirmed | El envío a %1$s está sin confirmar: hasta que lo confirmes no se envía nada. | Sending to %1$s is not confirmed: nothing is sent until you confirm it.
- settings_remote_confirm | Confirmar | Confirm
- settings_remote_dialog_title | ¿Enviar texto a tu PC? | Send text to your PC?
- settings_remote_dialog_body | Los trozos que termines de leer de tus textos se enviarán a %1$s para que un modelo escriba preguntas sobre ellos. No lo actives con documentos confidenciales. | The chunks you finish reading from your texts will be sent to %1$s so that a model can write questions about them. Do not turn this on for confidential documents.
- settings_remote_dialog_confirm | Enviar a %1$s | Send to %1$s
- settings_remote_dialog_cancel | No enviar | Don't send

## Riesgos
- Sin el arreglo D9 del StoredQuestionSetCache, las preguntas del libro (calidad B) le ganan al heurístico local (calidad C) en la caché. Entrarían en la prueba inmediata, moverían el adaptativo y se gastarían antes del cuestionario del libro. Es el único cambio de esta área fuera de su propio código, y tiene su test en T5.
- El cerrojo de la presentación depende del área 1. Si ReaderViewModel y ConventionalViewModel no llaman a `PresentationLatch.hold()` al abrirse y a `close()` en onCleared, la cola puede correr mientras se lee. ProcessSummaryQueue no tiene otra forma de saberlo. Los ejercicios (:feature:drills) tampoco lo toman: un reintento de WorkManager puede caer en mitad de un ejercicio. Se recomienda que el integrador lo añada en DrillsViewModel; ninguna tarea tiene ese fichero.
- Contrato hacia el área 1, que no está en ninguna de estas tareas: (1) tras cerrar cada sesión de un trozo (FreeSession.finish), llamar a `tolerantly { bookSummaries.enqueueRead(textId) }`, que es BookSummaryEnqueuer y nunca bloquea la lectura; (2) sostener PresentationLatch mientras el lector esté abierto; (3) rellenar `TextRecord.pageMap` en ImportDocument (PDF: TextPageMap.encode), ImportPastedText y ImportCuratedText (NONE). Si no lo hace, los textos nuevos quedan como 'UNKNOWN', que es honesto ('no se registró') pero no enseña la página.
- Contrato hacia el área 3: debe usar LoadBookDigest, ObserveBookDigestProgress, RetryFailedSummaries y BookSummaryEnqueuer.enqueueRead para «Preparar preguntas» desde la ficha. La evidencia se recorta sobre question_set.segmentId, no sobre session.segmentId. Las respuestas del cuestionario del libro no pueden entrar en las consultas que puntúan: AnswerDao.scoringAnswersOf y DashboardDao.observeTimedScoringAnswers filtran por stepIndex y delayBucket, no por generador. Tras cerrar el lector en el último trozo, el trozo, el capítulo y el libro tardan del orden de un minuto en generarse: la oferta del cuestionario tiene que decir 'preparando'.
- La v11 deja sin restaurar los `lectio-full.json` de la v10, porque FullJsonReader rechaza cualquier otra versión (WrongSchema). Es la política vigente, pero ahora toca de verdad: hasta la primera copia diaria de la v11, la última copia buena ya no sirve para restaurar. En este salto, subir un volcado de la v10 a la v11 sería trivial (pageMap = UNKNOWN y summaries vacía). Queda como pregunta abierta.
- Todas las áreas de la fase comparten una sola MIGRATION_10_11. Si el área 1 o la 3 necesitan columnas o tablas, van en la misma migración y en el mismo 11.json, y el integrador tiene que unir LectioDatabase.kt y MigrationTest.kt. Lo mismo con TextRecord.kt, TextEntity.kt y FileTextRepository.kt, si el área 1 los toca, y con user_settings.proto: otra área que añada ajustes usa el 113 o superior.
- El 11.json lo genera KSP al compilar, así que los agentes no pueden escribirlo. MigrationTest valida contra él, y hasta que el integrador compile y lo suba a git (G296) el CI no prueba nada de la v11.
- Ollama recorta el prompt en silencio si pasa de num_ctx. La estimación de 2,8 caracteres por token es 🟦: si se queda corta, lo que avisa es la detección por prompt_eval_count y done_reason. Un trozo configurado por encima de unas 1.300 palabras no cabe nunca y queda FAILED con TOO_LONG. Los ajustes permiten hasta 4.000.
- `usesCleartextTraffic="true"` vale para toda la app. La única barrera frente a HTTP sin cifrar a Internet es RemoteEndpoint, que se comprueba antes de cada conexión, más la guarda de fuentes de NetworkPermissionOriginTest. Un nombre *.local puede resolverse a una IP pública si alguien de la red responde por mDNS; se acepta.
- Aún sin comprobar en un build: la API `WorkManager.getWorkInfosForUniqueWorkFlow` (existe desde WorkManager 2.9; el catálogo tiene la 2.12); que `processDebugManifest` siga produciendo `outputs/logs/manifest-merger-debug-report.txt` con AGP 9.4 (hoy está en app/build); y que com.sun.net.httpserver no compile en los tests de un módulo Android, que es deducido y por eso se usa ServerSocket.
- Los filtros de trivialidades (dígitos, nombres propios, sí/no), el tope de 600 caracteres de evidencia, los 3 resúmenes previos, los 3 intentos y los 6 minutos por pasada son cifras 🟦. Van a docs/01 al cerrar. Las cuatro opciones plausibles dependen del modelo: la verificación de la clave caza una clave mal marcada, pero no un distractor absurdo.
- Consentimiento: el host aceptado vive en DataStore, que Auto Backup sí copia (backup_rules y data_extraction_rules no excluyen datastore/). Al restaurar en otro móvil vuelve el consentimiento para el mismo PC. Se acepta, porque es el mismo usuario y la misma dirección.
- Un trozo FAILED no impide resumir su capítulo, pero el resumen del capítulo se hace sin él y las preguntas del capítulo pueden ignorar esa parte. Un trozo que se rearma después ya no mejora el capítulo, que es DONE e inmutable.

## Preguntas abiertas
- ¿Tiene que bloquear para siempre su capítulo, y con él el libro, un trozo que nunca se leyó entero, por ejemplo porque el lector saltó hacia delante? El contrato aplica la regla literal. La alternativa es encolar el capítulo cuando la posición de lectura (área 1) pasa de su final, con los trozos que haya.
- El relleno se hace por texto: la primera vez que se cierra un trozo de un libro con la función encendida, se encolan sus trozos ya leídos. ¿Se confirma que al encender la función NO se envían los libros leídos antes y no tocados desde entonces, salvo que se pida «Preparar preguntas» desde la ficha?
- Un servidor que responde pero tarda más de 180 s se trata como transporte: no gasta intento y se reintenta con backoff indefinidamente. ¿Conviene que, tras varios timeouts de lectura seguidos, cuente como fallo de contenido?
- Con un texto en inglés se usa el prompt en español con 'escribe en inglés'. ¿Basta así o se escribe una plantilla en inglés (sería la versión ollama-p2)?
- ¿Se acepta un volcado de la v10 en la app v11, con pageMap = UNKNOWN y summaries vacía? En este salto es inocuo, pero cambia la política de docs/03 §5, que hoy es rechazar cualquier otra versión.
- ¿La sección «Avanzado» de Ajustes (T12) es de esta área o del área 3? Aquí se incluye porque sin ella no hay forma de configurar ni de consentir el envío.
- ¿Toman el cerrojo de la presentación los ejercicios y el cuestionario inmediato? Solo el lector lo exige por la regla 4, y ninguna tarea tiene esos ficheros.