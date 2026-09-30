# Área 3 — El cuestionario del libro (selección, persistencia, pantalla, entradas y navegación) y la sección 8 «Avanzado / experimental» de Ajustes, con sus cadenas ES/EN. Rama fase-9-llm-aplicado, lectio.db v10 → v11 (compartida con las áreas 1 y 2).

## Decisiones
- D1 · PERSISTENCIA: tablas propias en la v11 —`book_quiz` (el cuestionario) y `book_quiz_item` (cada pregunta congelada con su respuesta)— y NO una sesión `SessionPlanKind.BOOK_QUIZ`. Porqué: el cuestionario no es una medida y la garantía tiene que ser estructural, como el preregistro de la fase 8: si sus respuestas no están en `session` ni en `answer`, ninguna media, serie, racha, calendario ni adaptativo puede contarlas, se olvide quien se olvide de filtrar. No contradice docs/: amplía docs/03 §2 (dos tablas) y §5 (dos ficheros).
- D2 · Por qué se descarta la sesión BOOK_QUIZ (recorrido de consumidores). `when` exhaustivos sobre SessionPlanKind que tendrían que ganar una rama: feature/comprehension FatigueUiState.kt:106 (scalesFor), PlanSummaryTexts.kt:30 (planKindLine); feature/home HomeScreen.kt:235 (planKindLabel); feature/profile session/TrainingSessionScreen.kt:202 (titleOf); feature/stats StatsScreen.kt:559 (label). Filtros `== / != READING` que la tratarían como «sesión con plan»: domain AdaptiveSteps.kt:93,109; ApplyPendingOutcomes.kt:129 (el barrido `closedWithoutOutcome` la recogería y escribiría adaptive_update NOT_MEASURED y movería la fatiga); SessionLifecycle.kt:98,165 (`canResume`: aparecería como sesión que retomar),228,244; SessionWriteRules.kt:28-74 (createWithSteps exige pasos); StepReading.kt:88,164,268; TrainingSession.kt:86,264; RecordConventionalBlock.kt:167; RetentionProbeQuestions.kt:296; DashboardReadings.kt:395,486; DashboardRetention.kt:573; TextReadings.kt:77; data/sessions RoomSessionRepository.kt:246; data/export SessionCsv.kt:76 (una fila más en sessions.csv); feature/home HomeMapping.kt:29,42 y HomeViewModel.kt:159 (tarjeta de retomar); feature/stats StatsMapping.kt:34,83 y StatsViewModel.kt:168,264 (fila con «0 WPM», regla 2); feature/library TextDetailMapping.kt:60 (lectura en la ficha); feature/comprehension AdjustmentViewModel.kt:133, PlanSummary.kt:259. Por `plannedBy`: FREE alimentaría la curva (AdaptiveSteps.kt:83-84 feedsCurve) y contaría en TransferSchedule.kt:84-92 (G364) y DashboardCards.kt:762-773; haría falta un SessionOrigin nuevo y revisar además ApplySessionOutcome.kt:439, Baseline, ExperimentSession, PlanTransferSession, ConventionalBinding/Route/ViewModel, ReaderProgram, StepSession y SessionNavigation. Además una sesión exige modo, género, dificultad y `SessionConfigSnapshot` que un cuestionario no tiene. Con D1 no cambia NINGUNO de estos ficheros; PreferencesMapper.kt:253 y UserPreferences.coherent():479 tampoco se tocan (no hay valor nuevo en SessionPlanKind).
- D3 · Lo enseñado se CONGELA en `book_quiz_item`: enunciado, opciones en el orden enseñado, la permutación (`optionOrder`), la correcta reindexada, el trozo de la evidencia y sus offsets, el capítulo y su título. Porqué: `RoomQuestionRepository.persist` (data/sessions/.../RoomQuestionRepository.kt:44-47) reescribe un conjunto que no tiene filas en `answer`, y las respuestas del libro no están en `answer`; congelado, lo que se preguntó sigue siendo lo que se preguntó (mismo principio que SessionConfigSnapshot). `questionId` y `questionSetId` se guardan para trazarlo.
- D4 · Las respuestas se escriben AL CORREGIR, en una transacción, con la guarda `completedAt IS NULL` (idempotente: un doble toque no corrige dos veces). Un cuestionario empezado y no entregado se RETOMA con las mismas preguntas si el alcance no ha cambiado (mismos `chunksRead` y `bookFinished`); si has leído más, se crea otro y el viejo queda con `completedAt` nulo, que es «no se entregó» (nada se borra, regla 3). Porqué: sortear otra vez al volver permitiría repetir hasta que salgan las fáciles; y guardar por pregunta añadiría escrituras sin necesidad (no es una medida).
- D5 · Selección `book_quiz_v1` (BookQuizSelection, Kotlin puro en :domain, sorteos solo con `SeededDraws(seed)` de :engine:drills, semilla guardada en `book_quiz.seed`): objetivo 15 🟦; primero TODAS las de libro (tope 2 🟦); luego por capítulos leídos, en orden, cada capítulo con una cola = sus preguntas de capítulo (tope 2 🟦) seguidas de las de sus trozos alternando trozos; reparto por rondas (una por capítulo y ronda); si quedan menos plazas que capítulos, se eligen capítulos repartidos a lo largo del libro con idx_i = ⌊(2i+1)·n / (2·plazas)⌋, sin azar; dentro de cada clase, primero las nunca preguntadas en un cuestionario de ese libro, desempate sorteado. Orden final: por capítulo (trozos por posición, luego las de capítulo) y las del libro al final. Las opciones se barajan con la misma semilla y la correcta se reindexa. docs/08 §8 dice «unas 15» sin fijarlas: los tres números van a docs/01 como 🟦. Cambiar el orden de los sorteos es una `selectionId` nueva.
- D6 · «Sobre lo leído»: una pregunta de trozo entra si su trozo está leído entero (`SessionRepository.observeCompletedSegmentIds`, vía `ObserveTextOverview`); una de capítulo, si todos los trozos del capítulo están leídos; una de libro, solo con el libro terminado (`chunksRead == chunkCount > 0`, la misma definición que `TextHeader.finished`). Porqué: no preguntar por lo que no se leyó (docs/07 §5), aunque el área 2 generara de más.
- D7 · Defensa en profundidad al elegir: solo MAIN_IDEA, INFERENCE y CAUSAL, exactamente 4 opciones distintas y no vacías, `correctIndex` en 0..3, sin trampa. Porqué: la puerta es del área 2, pero una pregunta de fecha o cifra que se colara no llega a la pantalla.
- D8 · Nivel de cada pregunta = el tipo del segmento de `question_set.segmentId` (CHUNK/CHAPTER por JOIN con `text_segment`); las de libro son `segmentId IS NULL AND segmentHash = text.contentHash`. Es el contrato de LECTURA que este área pide al área 2 (ver preguntas abiertas).
- D9 · Evidencia: se recorta sobre `question_set.segmentId` congelado como `evidenceSegmentId`, con el `passageOf` que ya existe (StepQuestionnaire.kt:319, cuerpo del trozo SIN trim) y `evidenceOf` (StepQuestionnaire.kt:334). Nunca `session.segmentId`: aquí no hay sesión. Las de capítulo y libro no tienen evidencia y la corrección lo dice («sobre el capítulo entero / el libro entero», y una nota: se escribieron con resúmenes).
- D10 · «Cita que no aparece» (se pide decidir): MAIN_IDEA se queda SIN evidencia —docs/06 §2.2 ya la deja nula en la idea principal—; INFERENCE y CAUSAL se DESCARTAN. Porqué: la cita es lo único que ata la pregunta a este trozo y no al conocimiento del modelo (la verificación de la clave comprueba coherencia, no anclaje), y corregir sin pasaje deja de ser «volver al texto» (docs/07 §5). La puerta vive en el área 2; esta pantalla solo enseña la evidencia que haya.
- D11 · Resultado SIEMPRE en recuento, nunca en porcentaje: total («En total: 11 de 15») y por capítulo («4 de 5»). Porqué: 1-3 preguntas por capítulo fingirían una resolución que no hay (G51) y un porcentaje se leería como la comprensión medida (P1). Ningún WPM en ninguna pantalla del cuestionario ni de la tarjeta de la ficha (regla 2).
- D12 · Los grupos del resultado se titulan con el TÍTULO del capítulo tal como vino (`chapterLabel`), no con un número: «Antes del primer título» si el segmento no tiene título, «Todo el texto» si el texto no tiene capítulos, «El libro entero» para las de libro. Porqué: el capítulo sin título del prólogo desplaza la numeración, y así no se contradice la de «Capítulo 5 · página 132» del área 1.
- D13 · El cuestionario del libro NO pide la seguridad 1-4. Desvía de docs/10 §79b a propósito: esa escala existe para separar el azar dentro de una medida, y aquí no hay medida que filtrar. Tiempos de respuesta con System.nanoTime, como el cuestionario de siempre.
- D14 · Pantalla dentro de :feature:comprehension (BookQuiz*), sin módulo nuevo. Porqué: reutiliza `QuestionCard`, `ReviewList`/`ReviewedItem`, `passageOf`/`evidenceOf` (internal) y sus cadenas; un módulo aparte no puede depender de :feature:comprehension y tendría que copiar la convención de offsets, que es como volvió el defecto D1 del emulador (dos casas).
- D15 · Estado «Esperando» con lo pendiente al día (trozos, capítulos, libro y si el último intento no llegó al PC) y dos salidas: «Empezar con las N listas» o esperar; la pantalla no arranca sola y NUNCA despierta la cola del modelo (una sola dueña, el área 2; regla 4). Si al entrar no hay nada pendiente y hay preguntas, empieza sin pedir otro toque; si hay uno empezado con el mismo alcance, lo retoma.
- D16 · Entradas: (a) la ficha del texto, una tarjeta con cuántas hay listas, qué falta y el último resultado; oculta si el modelo está apagado y no hay ni preguntas ni cuestionarios de antes; (b) el destino tipado `BookQuiz(textId)`; (c) la oferta al terminar el libro la pinta y la cablea el área 1 con un parámetro `onOpenBookQuiz` de su ReaderRoute, que en LectioNavHost navega a `BookQuiz(textId)` sustituyendo al lector. `ReachableDestinationsTest` ata la entrada de la ficha por su nombre, que es la que existe «cuando quieras».
- D17 · Exportación: las dos tablas van al volcado `lectio-full.json` (claves `bookQuizzes` y `bookQuizItems`, camelCase como las demás) Y al paquete de investigación (`book_quizzes.csv`, `book_quiz_items.csv`, opciones en option_0..option_4 como questions.csv), con una sección del diccionario que dice que no es una medida. Amplía la lista de docs/03 §5, como hizo probes.csv (G259): el hecho no está en ningún otro sitio. Restauración: el cuestionario entra si su texto va a estar; sus preguntas, si su cuestionario entra; `IGNORE` en las dos (claves `id` y `(quizId, orderIndex)`), el cuestionario antes que sus preguntas (clave ajena CASCADE).
- D18 · Sección 8 de Ajustes: solo el modelo del PC. El LLM en el dispositivo está decidido que no (docs/10 §149c) y el seguimiento de la mirada es de la fase 10: una fila que no cambia nada sería peor que no tenerla (mismo criterio que la tasa de muestreo en «Datos»). Contradice la lista literal de docs/07 §9 punto 8: se actualiza el documento.
- D19 · Tres ajustes nuevos en el grupo 110 del proto (fase 9): `remote_llm_host = 110`, `remote_llm_model = 111`, `remote_llm_consent_host = 112`; el interruptor reutiliza `remote_llm_enabled = 60`. No van a SessionConfigSnapshot ni llevan aviso de comparabilidad: no cambian la presentación (regla 6). Contradice la letra de la convención de CLAUDE.md («van a UserSettings y a SessionConfigSnapshot»), como ya hicieron el tamaño del trozo, la distancia y la retención diferida.
- D20 · Aviso de docs/10 §147b, literal, con la dirección normalizada: al ACTIVAR (siempre, cada vez) y al CAMBIAR la dirección con el modelo encendido. Invariante en `UserPreferences.coherent()`: encendido ⇒ dirección admitida y `remoteLlmConsentHost == remoteLlmHost`; si no, se apaga. Apagar borra el consentimiento, así que volver a encender vuelve a preguntar. Porqué: ningún camino —ni un Change suelto, ni una restauración de DataStore— puede dejar el envío encendido hacia una dirección que no se confirmó.
- D21 · La política de red (http solo hacia 127/8, 10/8 —incluye 10.0.2.2—, 172.16/12, 192.168/16, localhost y *.local; https hacia cualquiera) y la normalización de la dirección viven en UNA casa: `RemoteLlmHost` en :core:model, porque la necesitan `coherent()` (:core:model), Ajustes y el cliente de :qgen:remote. Normalizar: recortar; sin esquema y sin puerto → `http://` + host + `:11434`; sin esquema con puerto → `http://`; esquema en minúsculas y host en minúsculas; sin `/` final; con ruta, consulta, puerto > 65535, octeto > 255 o esquema distinto de http/https → mal formada.
- D22 · Dirección por defecto VACÍA (no inventada: en el emulador es 10.0.2.2:11434 y en el móvil la IP del PC, que la app no sabe; misma regla que la distancia a la pantalla) y la pista lo dice. Modelo por defecto `qwen3.5:9b` (docs/10 §146d).
- D23 · «Probar conexión» usa lo escrito aunque no esté guardado, comprueba primero la política local sin tocar la red y después llama al puerto del área 2; no envía texto del libro y no pide el aviso. Un fallo o una excepción se convierte en «no responde» y nunca sube desde viewModelScope.
- D24 · «Restaurar» de Avanzado vuelve a lo de fábrica lo que la sección enseña: apagado, dirección vacía, modelo por defecto y sin consentimiento (docs/07 §9: «Restaurar» restaura lo que la sección tiene en pantalla). `SettingsSection.ADVANCED` es `resettable = true`, así que `SettingsViewModelTest:333` sigue valiendo.
- D25 · El SQL de la v11 de este área va en su propio fichero (`BookQuizSchema.kt`: CREATE_V11_BOOK_QUIZ e INDEX_V11_BOOK_QUIZ) y la ÚNICA `MIGRATION_10_11` los concatena con los de las áreas 1 y 2. Porqué: una base, una versión, una migración (la guarda `cadaSaltoDeVersionTieneSuMigracion`, MigrationTest.kt:598).
- D26 · Guarda de aislamiento que lee el código de los DAO (como la del preregistro): `book_quiz` solo aparece en BookQuizDao.kt; BookQuizDao no lee ni escribe `session`, `session_step`, `answer` ni `adaptive_*`; y sus únicos UPDATE sobre `book_quiz_item` tocan solo las cuatro columnas de la respuesta (lo congelado no tiene camino de reescritura).

## Tipos
// ================= :core:model — core/model/src/main/kotlin/app/lectio/core/model/BookQuizRecords.kt (NUEVO) =================
@file:UseSerializers(InstantSerializer::class)
package app.lectio.core.model

/** De qué nivel de la memoria del modelo sale una pregunta del libro (fase 9). Se guarda por su nombre. */
enum class BookQuestionLevel { CHUNK, CHAPTER, BOOK }

/** Un cuestionario del libro (`book_quiz`, v11). No es una medida y no cuelga de ninguna sesión (regla 8, D1). */
@Serializable
data class BookQuizRecord(
    val id: String,
    val textId: String,
    val seed: Long,                 // SeededDraws(seed): elección y barajado
    val selectionId: String,        // "book_quiz_v1"
    val createdAt: Instant,
    val completedAt: Instant?,      // null = sin entregar
    val bookFinished: Boolean,      // alcance congelado al crearlo
    val chunksRead: Int,
    val chunkCount: Int,
    val chunksPending: Int,         // trozos leídos que el PC no había procesado al crearlo
)

/** Una pregunta de un cuestionario del libro, congelada tal como se enseñó (D3), y su respuesta. */
@Serializable
data class BookQuizItemRecord(
    val quizId: String,
    val orderIndex: Int,
    val questionId: String,
    val questionSetId: String,
    val level: BookQuestionLevel,
    val chapterSegmentId: String?,  // CHAPTER de text_segment; null en BOOK y en un texto sin capítulos
    val chapterOrder: Int?,         // orderIndex de ese capítulo, para ordenar los grupos
    val chapterLabel: String,       // su título tal como vino; "" si no tenía
    val evidenceSegmentId: String?, // question_set.segmentId de una de trozo; null en CHAPTER y BOOK
    val type: QuestionType,
    val stem: String,
    val options: List<String>,      // en el orden enseñado
    val optionOrder: List<Int>,     // optionOrder[i] = índice en question.options de la enseñada en i
    val correctIndex: Int,          // en el orden enseñado
    val sourceCharStart: Int?,      // sobre el cuerpo del trozo SIN trim (docs/06 §2.2)
    val sourceCharEnd: Int?,
    val selectedIndex: Int? = null, // orden enseñado; null = en blanco o sin corregir
    val isCorrect: Boolean? = null, // null = sin corregir; en blanco = false
    val responseMillis: Long? = null,
    val answeredAt: Instant? = null,
)

// ================= :core:model — core/model/src/main/kotlin/app/lectio/core/model/RemoteLlm.kt (NUEVO) =================
object RemoteLlmDefaults {
    const val MODEL = "qwen3.5:9b"      // docs/10 §146d
    const val OLLAMA_PORT = 11434
}
enum class RemoteLlmHostRefusal { EMPTY, MALFORMED, CLEARTEXT_OUTSIDE_LOCAL_NETWORK }
/** La dirección del servidor del modelo y la política de red: una sola casa (D21). */
object RemoteLlmHost {
    /** `esquema://host[:puerto]` normalizado (D21), o null si no se puede leer. Idempotente. */
    fun normalize(raw: String): String?
    /** null si se admite; si no, por qué. "" → EMPTY. */
    fun refusalOf(raw: String): RemoteLlmHostRefusal?
    /** 127/8, 10/8, 172.16/12, 192.168/16, "localhost", "*.local" (sufijo exacto). */
    fun isLocalNetwork(host: String): Boolean
}

// ================= :core:model — UserPreferences.kt (MODIFICAR) =================
// tras remoteLlmEnabled (línea 185):
val remoteLlmHost: String = "",
val remoteLlmModel: String = RemoteLlmDefaults.MODEL,
/** La dirección para la que se confirmó el aviso de docs/10 §147b; "" = ninguna. */
val remoteLlmConsentHost: String = "",
// en coherent() (líneas 448-485), antes del copy:
//   val llmHost = RemoteLlmHost.normalize(remoteLlmHost) ?: remoteLlmHost.trim()
//   val llmOn = remoteLlmEnabled && RemoteLlmHost.refusalOf(llmHost) == null && remoteLlmConsentHost == llmHost
// y en el copy:
//   remoteLlmHost = llmHost, remoteLlmModel = remoteLlmModel.trim().ifEmpty { RemoteLlmDefaults.MODEL },
//   remoteLlmEnabled = llmOn, remoteLlmConsentHost = if (llmOn) llmHost else "",

// ================= proto — core/datastore/src/main/proto/user_settings.proto (MODIFICAR, antes de la línea 166) =================
//  // modelo del PC (fase 9, docs/10 §145–§147): ninguno se congela en la sesión
//  optional string remote_llm_host = 110;          // "" = sin dirección
//  optional string remote_llm_model = 111;         // qwen3.5:9b
//  optional string remote_llm_consent_host = 112;  // dirección confirmada con el aviso de §147b; "" = ninguna

// ================= :core:database — entity/BookQuizEntities.kt (NUEVO) =================
@Entity(tableName = "book_quiz", indices = [Index("textId")])
data class BookQuizEntity(
    @PrimaryKey val id: String, val textId: String, val seed: Long, val selectionId: String,
    val createdAt: Instant, val completedAt: Instant?, val bookFinished: Boolean,
    val chunksRead: Int, val chunkCount: Int, val chunksPending: Int,
)
@Entity(
    tableName = "book_quiz_item",
    primaryKeys = ["quizId", "orderIndex"],
    foreignKeys = [ForeignKey(entity = BookQuizEntity::class, parentColumns = ["id"], childColumns = ["quizId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["quizId", "questionId"], unique = true), Index("questionId")],
)
data class BookQuizItemEntity(
    val quizId: String, val orderIndex: Int, val questionId: String, val questionSetId: String,
    val level: BookQuestionLevel, val chapterSegmentId: String?, val chapterOrder: Int?, val chapterLabel: String,
    val evidenceSegmentId: String?, val type: QuestionType, val stem: String,
    val options: List<String>,      // JSON por Converters.optionsToJson (ya existe)
    val optionOrder: String,        // "2,0,3,1": sin converter nuevo (Converters.kt no se toca)
    val correctIndex: Int, val sourceCharStart: Int?, val sourceCharEnd: Int?,
    val selectedIndex: Int?, val isCorrect: Boolean?, val responseMillis: Long?, val answeredAt: Instant?,
)

// ================= :core:database — BookQuizSchema.kt (NUEVO): lo que MIGRATION_10_11 ejecuta de este área =================
internal val CREATE_V11_BOOK_QUIZ = listOf(
  "CREATE TABLE IF NOT EXISTS `book_quiz` (`id` TEXT NOT NULL, `textId` TEXT NOT NULL, `seed` INTEGER NOT NULL, `selectionId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `completedAt` INTEGER, `bookFinished` INTEGER NOT NULL, `chunksRead` INTEGER NOT NULL, `chunkCount` INTEGER NOT NULL, `chunksPending` INTEGER NOT NULL, PRIMARY KEY(`id`))",
  "CREATE TABLE IF NOT EXISTS `book_quiz_item` (`quizId` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, `questionId` TEXT NOT NULL, `questionSetId` TEXT NOT NULL, `level` TEXT NOT NULL, `chapterSegmentId` TEXT, `chapterOrder` INTEGER, `chapterLabel` TEXT NOT NULL, `evidenceSegmentId` TEXT, `type` TEXT NOT NULL, `stem` TEXT NOT NULL, `options` TEXT NOT NULL, `optionOrder` TEXT NOT NULL, `correctIndex` INTEGER NOT NULL, `sourceCharStart` INTEGER, `sourceCharEnd` INTEGER, `selectedIndex` INTEGER, `isCorrect` INTEGER, `responseMillis` INTEGER, `answeredAt` INTEGER, PRIMARY KEY(`quizId`, `orderIndex`), FOREIGN KEY(`quizId`) REFERENCES `book_quiz`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
)
internal val INDEX_V11_BOOK_QUIZ = listOf(
  "CREATE INDEX IF NOT EXISTS `index_book_quiz_textId` ON `book_quiz` (`textId`)",
  "CREATE UNIQUE INDEX IF NOT EXISTS `index_book_quiz_item_quizId_questionId` ON `book_quiz_item` (`quizId`, `questionId`)",
  "CREATE INDEX IF NOT EXISTS `index_book_quiz_item_questionId` ON `book_quiz_item` (`questionId`)",
)
// LectioDatabase.kt: VERSION = 11; val MIGRATION_10_11 = object : Migration(10, 11) { override fun migrate(c: SQLiteConnection) { (CREATE_V11_BOOK_QUIZ + INDEX_V11_BOOK_QUIZ /* + los de las áreas 1 y 2 */).forEach(c::execSQL) } }
// abstract fun bookQuizDao(): BookQuizDao

// ================= :core:database — dao/BookQuizDao.kt (NUEVO) =================
@Dao
interface BookQuizDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertQuiz(quiz: BookQuizEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertItems(items: List<BookQuizItemEntity>)
    @Transaction suspend fun create(quiz: BookQuizEntity, items: List<BookQuizItemEntity>) { insertQuiz(quiz); insertItems(items) }
    @Query("SELECT * FROM book_quiz WHERE id = :id") suspend fun quiz(id: String): BookQuizEntity?
    @Query("SELECT * FROM book_quiz_item WHERE quizId = :quizId ORDER BY orderIndex") suspend fun itemsOf(quizId: String): List<BookQuizItemEntity>
    @Query("SELECT * FROM book_quiz WHERE textId = :textId AND completedAt IS NULL ORDER BY createdAt DESC LIMIT 1") suspend fun openOf(textId: String): BookQuizEntity?
    @Query("SELECT b.*, COUNT(i.orderIndex) AS asked, COALESCE(SUM(CASE WHEN i.isCorrect = 1 THEN 1 ELSE 0 END), 0) AS correct FROM book_quiz AS b LEFT JOIN book_quiz_item AS i ON i.quizId = b.id WHERE b.textId = :textId GROUP BY b.id ORDER BY b.createdAt DESC")
    fun observeSummariesOf(textId: String): Flow<List<BookQuizSummaryRow>>
    @Query("SELECT i.questionId AS questionId, COUNT(*) AS times FROM book_quiz_item AS i JOIN book_quiz AS b ON b.id = i.quizId WHERE b.textId = :textId GROUP BY i.questionId")
    suspend fun timesAskedIn(textId: String): List<AskedCountRow>
    @Query("SELECT q.*, qs.segmentId AS setSegmentId, ts.kind AS segmentKind FROM question AS q JOIN question_set AS qs ON qs.id = q.questionSetId LEFT JOIN text_segment AS ts ON ts.id = qs.segmentId WHERE qs.generatorId = :generatorId AND q.isTrap = 0 AND (ts.textId = :textId OR (qs.segmentId IS NULL AND qs.segmentHash = :textHash)) ORDER BY qs.createdAt, qs.id, q.orderIndex")
    fun observeRemoteQuestionsOf(textId: String, textHash: String, generatorId: String): Flow<List<BookQuestionRow>>
    @Query("UPDATE book_quiz SET completedAt = :completedAt WHERE id = :quizId AND completedAt IS NULL") suspend fun markCompleted(quizId: String, completedAt: Instant): Int
    @Query("UPDATE book_quiz_item SET selectedIndex = :selectedIndex, isCorrect = :isCorrect, responseMillis = :responseMillis, answeredAt = :answeredAt WHERE quizId = :quizId AND orderIndex = :orderIndex")
    suspend fun answer(quizId: String, orderIndex: Int, selectedIndex: Int?, isCorrect: Boolean, responseMillis: Long, answeredAt: Instant): Int
    /** false sin escribir nada si ya estaba entregado. */
    @Transaction suspend fun complete(quizId: String, answered: List<BookQuizItemEntity>, completedAt: Instant): Boolean
    @Query("SELECT * FROM book_quiz ORDER BY createdAt, id") suspend fun allQuizzesForExport(): List<BookQuizEntity>
    @Query("SELECT * FROM book_quiz_item ORDER BY quizId, orderIndex") suspend fun allItemsForExport(): List<BookQuizItemEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun restoreQuizzes(quizzes: List<BookQuizEntity>): List<Long>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun restoreItems(items: List<BookQuizItemEntity>): List<Long>
}
data class BookQuizSummaryRow(@Embedded val quiz: BookQuizEntity, val asked: Int, val correct: Int)
data class AskedCountRow(val questionId: String, val times: Int)
data class BookQuestionRow(@Embedded val question: QuestionEntity, val setSegmentId: String?, val segmentKind: SegmentKind?)

// ================= :domain — BookQuizPorts.kt (NUEVO) =================
interface BookQuizRepository {
    /** Las preguntas REMOTE_LLM guardadas del texto: de sus trozos y capítulos (question_set.segmentId) y del libro (segmentId nulo y segmentHash = text.contentHash). Al día. */
    fun observeRemoteQuestionsOf(textId: String, textHash: String): Flow<List<StoredBookQuestion>>
    suspend fun timesAskedIn(textId: String): Map<String, Int>
    suspend fun create(quiz: BookQuizRecord, items: List<BookQuizItemRecord>)
    suspend fun quiz(id: String): BookQuizRecord?
    suspend fun itemsOf(quizId: String): List<BookQuizItemRecord>
    suspend fun openOf(textId: String): BookQuizRecord?
    fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>>
    /** [answered] con selectedIndex/isCorrect/responseMillis/answeredAt ya puestos. false si ya estaba entregado. */
    suspend fun complete(quizId: String, answered: List<BookQuizItemRecord>, at: Instant): Boolean
}
data class StoredBookQuestion(val question: QuestionRecord, val segmentId: String?, val segmentKind: SegmentKind?) {
    /** BOOK si segmentId es null; CHUNK/CHAPTER por el tipo del segmento; null si no se reconoce. */
    val level: BookQuestionLevel?
}
data class BookQuizSummary(val quiz: BookQuizRecord, val asked: Int, val correct: Int)

/** Lo que el modelo del PC tiene pendiente de un libro, al día. LO IMPLEMENTA EL ÁREA 2 sobre su cola; solo lee la base, nunca la red. */
fun interface BookGenerationStatus { fun observe(textId: String): Flow<BookGeneration> }
data class BookGeneration(
    val chunksPending: Int,              // leídos y sin procesar (ni con preguntas ni descartados)
    val chaptersPending: Int,            // leídos enteros sin resumen ni preguntas de capítulo
    val bookPending: Boolean,            // terminado y sin preguntas del libro
    val lastAttemptReachedServer: Boolean?, // null = no ha habido intento
) {
    val nothingPending: Boolean get() = chunksPending == 0 && chaptersPending == 0 && !bookPending
    companion object { val NOTHING_PENDING = BookGeneration(0, 0, false, null) }
}

// ================= :domain — LlmConnectionTester.kt (NUEVO; lo implementa :qgen:remote, área 2) =================
fun interface LlmConnectionTester { suspend fun test(host: String, model: String): LlmConnectionResult }
sealed interface LlmConnectionResult {
    data object Ready : LlmConnectionResult
    data class ModelMissing(val installed: List<String>) : LlmConnectionResult
    data class Refused(val reason: RemoteLlmHostRefusal) : LlmConnectionResult
    data class Unreachable(val detail: String?) : LlmConnectionResult
}

// ================= :domain — BookQuizSelection.kt (NUEVO, puro) =================
data class QuizChapter(val index: Int, val segmentId: String?, val order: Int?, val label: String) // index = posición en TextOverview.chapters
data class QuizCandidate(val question: QuestionRecord, val level: BookQuestionLevel, val chapter: QuizChapter?, val chunkSegmentId: String?, val chunkPosition: Int?, val timesAsked: Int)
data class QuizPick(val candidate: QuizCandidate, val optionOrder: List<Int>) {
    val shownOptions: List<String>   // optionOrder.map { question.options[it] }
    val shownCorrectIndex: Int       // optionOrder.indexOf(question.correctIndex)
}
object BookQuizSelection {
    const val ID = "book_quiz_v1"
    const val TARGET = 15            // 🟦
    const val MAX_BOOK = 2           // 🟦
    const val MAX_CHAPTER_LEVEL = 2  // 🟦
    const val OPTION_COUNT = 4
    val ALLOWED_TYPES: Set<QuestionType> = setOf(QuestionType.MAIN_IDEA, QuestionType.INFERENCE, QuestionType.CAUSAL)
    fun eligible(overview: TextOverview, stored: List<StoredBookQuestion>, timesAsked: Map<String, Int>): List<QuizCandidate>
    fun select(candidates: List<QuizCandidate>, seed: Long, target: Int = TARGET): List<QuizPick>
}

// ================= :domain — BookQuiz.kt (NUEVO) =================
data class BookQuizOffer(
    val textId: String, val enabled: Boolean, val eligible: Int,
    val chunksRead: Int, val chunkCount: Int, val bookFinished: Boolean,
    val generation: BookGeneration,
    val openQuiz: BookQuizRecord?,          // empezado, sin entregar y con el alcance de hoy
    val lastCompleted: BookQuizSummary?,
) { val visible: Boolean get() = enabled || eligible > 0 || lastCompleted != null }
class ObserveBookQuizOffer(overview: ObserveTextOverview, quizzes: BookQuizRepository, generation: BookGenerationStatus, settings: SettingsRepository) {
    operator fun invoke(textId: String): Flow<BookQuizOffer?>  // null si el texto no existe
}
enum class BookQuizUnavailable { TEXT_MISSING, NOTHING_READ, DISABLED, WAITING_FOR_PC, NO_QUESTIONS }
sealed interface BookQuizStart {
    data class Ready(val quiz: BookQuizRecord, val items: List<BookQuizItemRecord>, val resumed: Boolean) : BookQuizStart
    data class Unavailable(val reason: BookQuizUnavailable, val generation: BookGeneration) : BookQuizStart
}
class StartBookQuiz(overview: ObserveTextOverview, quizzes: BookQuizRepository, generation: BookGenerationStatus, settings: SettingsRepository, ids: IdSource, seeds: SeedSource, clock: Clock) {
    suspend operator fun invoke(textId: String): BookQuizStart
}
data class BookQuizAnswer(val orderIndex: Int, val selectedIndex: Int?, val responseMillis: Long)
data class BookQuizGroup(val wholeBook: Boolean, val chapterSegmentId: String?, val chapterOrder: Int?, val chapterLabel: String, val items: List<BookQuizItemRecord>) {
    val asked: Int; val correct: Int
}
object BookQuizGroups { fun of(items: List<BookQuizItemRecord>): List<BookQuizGroup> } // capítulos por chapterOrder (null primero), libro al final
data class BookQuizOutcome(val quiz: BookQuizRecord, val items: List<BookQuizItemRecord>, val recorded: Boolean) {
    val groups: List<BookQuizGroup>; val asked: Int; val correct: Int
}
class CompleteBookQuiz(quizzes: BookQuizRepository, clock: Clock) {
    suspend operator fun invoke(quizId: String, answers: List<BookQuizAnswer>): BookQuizOutcome
}

// ================= :feature:comprehension — BookQuizUiState.kt (NUEVO) =================
sealed interface BookQuizUiState {
    data object Loading : BookQuizUiState
    data class Waiting(val ready: Int, val generation: BookGeneration, val enabled: Boolean, val scope: BookQuizScope) : BookQuizUiState
    data class Unavailable(val reason: BookQuizUnavailable, val generation: BookGeneration) : BookQuizUiState
    data class Answering(val questions: List<QuestionRecord>, val groups: List<BookQuizGroupLabel>, val index: Int,
                         val selected: Map<String, Int> = emptyMap(), val scope: BookQuizScope, val resumed: Boolean) : BookQuizUiState
    data class Reviewed(val groups: List<ReviewedGroup>, val correct: Int, val asked: Int, val scope: BookQuizScope) : BookQuizUiState
    data class Failed(val failure: StepFailure) : BookQuizUiState   // StepFailure.PREPARE / SAVE, ya existe
}
data class BookQuizScope(val bookFinished: Boolean, val chunksRead: Int, val chunkCount: Int)
sealed interface BookQuizGroupLabel {
    data class Chapter(val label: String) : BookQuizGroupLabel
    data object UntitledStart : BookQuizGroupLabel
    data object WholeText : BookQuizGroupLabel
    data object WholeBook : BookQuizGroupLabel
}
data class ReviewedGroup(val label: BookQuizGroupLabel, val correct: Int, val asked: Int, val items: List<ReviewedItem>)
sealed interface BookQuizIntent { data object Start; data class Select(val optionIndex: Int); data object Next; data object Previous }
// ReviewedItem (ComprehensionUiState.kt:183) gana: @StringRes val scopeNote: Int? = null
@HiltViewModel class BookQuizViewModel @Inject constructor(savedState: SavedStateHandle, offers: ObserveBookQuizOffer, start: StartBookQuiz, complete: CompleteBookQuiz, texts: TextRepository) : ViewModel() { val state: StateFlow<BookQuizUiState>; fun onIntent(intent: BookQuizIntent) }
@Composable fun BookQuizRoute(onDone: () -> Unit, onOpenSettings: () -> Unit, viewModel: BookQuizViewModel = hiltViewModel())
@Composable fun BookQuizScreen(state: BookQuizUiState, onIntent: (BookQuizIntent) -> Unit, onDone: () -> Unit, onOpenSettings: () -> Unit)

// ================= :feature:library — BookQuizCard.kt (NUEVO) =================
data class BookQuizCardUi(val ready: Int, val chunksPending: Int, val chaptersPending: Int, val bookPending: Boolean,
                          val unreachable: Boolean, val enabled: Boolean, val bookFinished: Boolean, val resume: Boolean, val last: BookQuizTallyUi?)
data class BookQuizTallyUi(val correct: Int, val asked: Int)
internal fun BookQuizOffer.toCard(): BookQuizCardUi?   // null si !visible
@Composable internal fun BookQuizCard(card: BookQuizCardUi, onIntent: (TextDetailIntent) -> Unit, modifier: Modifier = Modifier)
// TextDetailUiState: val bookQuiz: BookQuizCardUi? = null ; TextDetailIntent: data object OpenBookQuiz
// TextDetailRoute: + onOpenBookQuiz: (textId: String) -> Unit
// TextDetailViewModel: + private val observeBookQuizOffer: ObserveBookQuizOffer

// ================= :feature:settings =================
enum class SettingsSection { SPEED, TIMING, ORP, GROUPING, APPEARANCE, TRAINING, DATA(resettable = false), ADVANCED }
data class SettingsUiState(/* … */ val advanced: AdvancedUiState = AdvancedUiState())
data class AdvancedUiState(val hostDraft: String? = null, val modelDraft: String? = null, val hostProblem: RemoteLlmHostRefusal? = null,
                           val consent: RemoteLlmConsent? = null, val connection: ConnectionCheck = ConnectionCheck.Idle)
data class RemoteLlmConsent(val host: String, val change: Boolean)
sealed interface ConnectionCheck { data object Idle; data object Testing; data class Done(val model: String, val result: LlmConnectionResult) }
// SettingsIntent: SetRemoteLlm(enabled: Boolean), EditRemoteLlmHost(text: String), EditRemoteLlmModel(text: String),
//                 SaveRemoteLlmEndpoint, ConfirmRemoteLlmConsent, CancelRemoteLlmConsent, TestRemoteLlmConnection
class SettingsViewModel internal constructor(settings: SettingsRepository, clock: Clock, data: SettingsData, llm: LlmConnectionTester)
//   @Inject internal constructor(settings, clock, data: AndroidSettingsData, llm: LlmConnectionTester) : this(settings, clock, data as SettingsData, llm)
@Composable internal fun AdvancedSection(p: UserPreferences, advanced: AdvancedUiState, onIntent: (SettingsIntent) -> Unit)
@Composable internal fun RemoteLlmConsentDialog(consent: RemoteLlmConsent, onIntent: (SettingsIntent) -> Unit)

// ================= :app =================
@Serializable data class BookQuiz(val textId: String)   // Destinations.kt; la clave "textId" la lee BookQuizViewModel
// di/BookQuizModule.kt: @Provides startBookQuiz(...), completeBookQuiz(...), observeBookQuizOffer(...)
// data/sessions di/BookQuizDataModule.kt: @Provides @Singleton bookQuizRepository(lectio: LectioDatabase): BookQuizRepository = RoomBookQuizRepository(lectio.bookQuizDao())
// Del área 2 (Hilt): @Binds/@Provides BookGenerationStatus y LlmConnectionTester.

## Tareas
### T1 — Registros del cuestionario del libro en :core:model
- crear: ['core/model/src/main/kotlin/app/lectio/core/model/BookQuizRecords.kt', 'core/model/src/test/kotlin/app/lectio/core/model/BookQuizRecordsTest.kt']
- modificar: []
- depende de: []

BookQuestionLevel, BookQuizRecord y BookQuizItemRecord tal como están en «tipos», @Serializable con InstantSerializer (como SessionRecords.kt:1). KDoc en español con el porqué de lo congelado (D3), de que no cuelga de ninguna sesión (D1) y de qué significa cada null (sin entregar, en blanco, sin evidencia). Sin Android (regla 1).

Tests:
  - BookQuizRecordsTest: ida y vuelta por kotlinx-serialization de un BookQuizRecord y de un BookQuizItemRecord con y sin respuesta (null se conserva como null, no como 0/false)
  - BookQuestionLevel y QuestionType viajan por su nombre
  - los valores por defecto de BookQuizItemRecord son los de una pregunta sin corregir: selectedIndex, isCorrect, responseMillis y answeredAt nulos

### T2 — Ajustes del modelo del PC y política de dirección (core:model + datastore)
- crear: ['core/model/src/main/kotlin/app/lectio/core/model/RemoteLlm.kt', 'core/model/src/test/kotlin/app/lectio/core/model/RemoteLlmHostTest.kt']
- modificar: ['core/model/src/main/kotlin/app/lectio/core/model/UserPreferences.kt', 'core/model/src/test/kotlin/app/lectio/core/model/UserPreferencesTest.kt', 'core/datastore/src/main/proto/user_settings.proto', 'core/datastore/src/main/kotlin/app/lectio/core/datastore/PreferencesMapper.kt', 'core/datastore/src/test/kotlin/app/lectio/core/datastore/PreferencesMapperTest.kt']
- depende de: []

RemoteLlm.kt: RemoteLlmDefaults, RemoteLlmHostRefusal y RemoteLlmHost (normalize, refusalOf, isLocalNetwork) con las reglas de D21 (IPv4 estricta, 172.16.0.0–172.31.255.255, sufijo exacto «.local», sin ruta ni consulta). UserPreferences.kt: tres campos tras la línea 185-186 (bloque «privacidad y avanzado») con KDoc (no se congelan: D19) y el invariante de D20 en coherent() (líneas 448-485) + una línea en su KDoc (440-447). user_settings.proto: campos 110-112 antes de la llave final (línea 166) y la cabecera (líneas 11-13) dice «De la fase 9: el modelo del PC, en el grupo 110». PreferencesMapper.kt: leer tras la línea 93 con `if (s.hasRemoteLlmHost()) … else d.…` y escribir tras la línea 183. Nada a SessionConfigSnapshot.

Tests:
  - RemoteLlmHostTest, filas: "192.168.1.20"→"http://192.168.1.20:11434" admitida; "192.168.1.20:11434"→"http://192.168.1.20:11434"; "http://10.0.2.2:11434/"→"http://10.0.2.2:11434"; "  HTTP://MiPC.local:11434 "→"http://mipc.local:11434"; "localhost"→"http://localhost:11434"; http 127.0.0.1, 172.16.0.5, 172.31.255.255 admitidas; http 172.32.0.1, 8.8.8.8, example.com, evil.local.com → CLEARTEXT_OUTSIDE_LOCAL_NETWORK; "https://example.com" admitida sin puerto añadido; "ftp://x", "http://", "http://192.168.1.20:11434/api", "http://192.168.1.256:11434", puerto 99999 → MALFORMED; "" y "   " → EMPTY
  - RemoteLlmHostTest (propiedad, kotest checkAll con Arb de direcciones): normalize es idempotente y refusalOf(normalize(x)) == refusalOf(x) cuando normalize no es null
  - UserPreferencesTest: coherent() apaga si consentHost ≠ host, si la dirección está vacía, mal formada o es http pública; lo mantiene encendido si consentHost == host normalizado; borra el consentimiento cuando está apagado; modelo en blanco → qwen3.5:9b; normaliza la dirección guardada
  - PreferencesMapperTest: ida y vuelta de los tres campos; ausentes → "", "qwen3.5:9b" y "" (valores de UserPreferences, la única fuente de defectos)

### T3 — Entidades, DAO, SQL de la v11 del cuestionario y su guarda (core:database)
- crear: ['core/database/src/main/kotlin/app/lectio/core/database/entity/BookQuizEntities.kt', 'core/database/src/main/kotlin/app/lectio/core/database/dao/BookQuizDao.kt', 'core/database/src/main/kotlin/app/lectio/core/database/BookQuizSchema.kt', 'core/database/src/test/kotlin/app/lectio/core/database/BookQuizDaoTest.kt', 'core/database/src/test/kotlin/app/lectio/core/database/BookQuizIsolationTest.kt']
- modificar: ['core/database/src/main/kotlin/app/lectio/core/database/LectioDatabase.kt', 'core/database/src/test/kotlin/app/lectio/core/database/MigrationTest.kt']
- depende de: ['T1']

Entidades y DAO de «tipos» (BookQuizSummaryRow, AskedCountRow y BookQuestionRow al final de BookQuizDao.kt, sin tocar AggregateRows.kt). `complete`: markCompleted y, solo si devolvió 1, un `answer` por ítem. LectioDatabase.kt: párrafo «Versión 11» en el KDoc (tras la línea 89), las dos entidades en la lista (línea 114), `abstract fun bookQuizDao(): BookQuizDao` tras la 166 con KDoc (no tiene camino para reescribir lo congelado), VERSION 10→11 (línea 176), MIGRATION_10_11 tras la 459 que ejecuta CREATE_V11_BOOK_QUIZ + INDEX_V11_BOOK_QUIZ y, en la misma migración, lo de las áreas 1 y 2 (D25), y la migración en migrations() (línea 477). MigrationTest.kt: caso nuevo tras la línea 596. El 11.json lo escribe KSP al compilar: lo compromete el integrador (core/database/schemas/app.lectio.core.database.LectioDatabase/11.json). Sin fallbackToDestructiveMigration (regla 3).

Tests:
  - MigrationTest.laVersion10MigraALa11ConLasDosTablasDelCuestionarioVacías: una base v10 con un texto y una sesión migra con runMigrationsAndValidate; book_quiz y book_quiz_item existen y están vacías; nulabilidad de cada columna (completedAt, chapterSegmentId, chapterOrder, evidenceSegmentId, offsets y las cuatro de la respuesta nulables; el resto NOT NULL); clave ajena quizId→book_quiz.id con CASCADE; índices textId, (quizId, questionId) único y questionId; las filas de text y session siguen intactas
  - BookQuizDaoTest: create escribe el cuestionario y sus preguntas en orden; una pregunta repetida en el mismo cuestionario viola el índice único y no deja nada escrito (transacción)
  - BookQuizDaoTest: openOf devuelve el más reciente sin entregar y null si todos están entregados
  - BookQuizDaoTest: complete devuelve true la primera vez y false la segunda sin cambiar ninguna respuesta
  - BookQuizDaoTest: observeSummariesOf cuenta preguntas y aciertos (en blanco no es acierto) y emite otra vez al entregar
  - BookQuizDaoTest: timesAskedIn cuenta por pregunta solo los cuestionarios de ese texto
  - BookQuizDaoTest: observeRemoteQuestionsOf devuelve las REMOTE_LLM de los trozos y capítulos del texto (con su kind) y las del libro por segmentHash = hash del texto; excluye LOCAL_HEURISTIC, CURATED, las trampas y las de otro texto
  - BookQuizDaoTest: restoreQuizzes/restoreItems devuelven -1 por lo que ya estaba (IGNORE) y no lo reescriben
  - BookQuizIsolationTest (lee el fuente de dao/*.kt): `book_quiz` solo aparece en BookQuizDao.kt; BookQuizDao.kt no nombra las tablas session, session_step, answer ni adaptive_* en FROM/JOIN/INTO/UPDATE; sus UPDATE sobre book_quiz_item solo asignan selectedIndex, isCorrect, responseMillis y answeredAt; y la guarda caza: inyectar en el texto un `UPDATE book_quiz_item SET stem` la pone en rojo

### T4 — Dominio del cuestionario del libro: puertos, selección y casos de uso
- crear: ['domain/src/main/kotlin/app/lectio/domain/BookQuizPorts.kt', 'domain/src/main/kotlin/app/lectio/domain/LlmConnectionTester.kt', 'domain/src/main/kotlin/app/lectio/domain/BookQuizSelection.kt', 'domain/src/main/kotlin/app/lectio/domain/BookQuiz.kt', 'domain/src/test/kotlin/app/lectio/domain/BookQuizFakes.kt', 'domain/src/test/kotlin/app/lectio/domain/BookQuizSelectionTest.kt', 'domain/src/test/kotlin/app/lectio/domain/BookQuizTest.kt']
- modificar: []
- depende de: ['T1', 'T2']

Kotlin puro (regla 1). eligible(): D6 y D7 sobre `TextOverview.chapters` (ChapterEntry/ChunkEntry de Library.kt:133-145: chunk.read, position, chapter?.orderIndex/label/id); dedupe por id de pregunta. select(): D5; orden de sorteos FIJO y documentado (parte de book_quiz_v1): (1) ordenar candidatos por (capítulo, nivel, posición del trozo, id) para no depender del orden de entrada; (2) barajar con SeededDraws.shuffled y ordenar estable por timesAsked las del libro; (3) por capítulo en orden: las de capítulo, las de trozo y el orden de los trozos; (4) una permutación de 0..3 por pregunta, en el orden final. StartBookQuiz: overview(textId).first(); null → TEXT_MISSING; chunksRead == 0 → NOTHING_READ; openOf con el mismo alcance → Ready(resumed = true) con sus preguntas; si no, eligible vacío → DISABLED si el ajuste está apagado, WAITING_FOR_PC si generation no está vacía, NO_QUESTIONS si no; si hay, seeds.nextSeed(), select, construir los registros (evidenceSegmentId = segmentId de la pregunta de trozo, D9) y quizzes.create. CompleteBookQuiz: require respuestas con orderIndex del cuestionario, sin repetir y selectedIndex null o 0..3; la que falte va en blanco (selectedIndex null, isCorrect false, responseMillis 0); isCorrect = selected == correctIndex enseñado; complete(...); si devuelve false, se relee y recorded = false. ObserveBookQuizOffer: overview(textId) flatMapLatest → combine(observeRemoteQuestionsOf(textId, text.contentHash), observeSummariesOf(textId), generation.observe(textId), settings.preferences); eligible = eligible(...).size (timesAsked da igual para contar); openQuiz = el más reciente sin entregar con el alcance de hoy; lastCompleted = el más reciente entregado. Ninguno de los tres recibe SessionRepository como puerto de escritura ni QuestionRepository: no hay por dónde tocar el adaptativo.

Tests:
  - BookQuizSelectionTest (propiedades, checkAll con semillas y capítulos generados): tamaño = min(15, elegibles); sin preguntas repetidas; misma entrada y semilla → mismo resultado; permutar la entrada no cambia el resultado; optionOrder es una permutación de 0..3 y shownOptions[shownCorrectIndex] == options[correctIndex]
  - BookQuizSelectionTest: con ≤ 2 de libro entran todas; nunca más de 2 de capítulo por capítulo; con capítulos ≤ plazas, cada capítulo con candidatas tiene al menos una; entre capítulos no agotados, la diferencia de preguntas es ≤ 1; con más capítulos que plazas, los elegidos son los de ⌊(2i+1)n/2p⌋ (fila: 20 capítulos y 13 plazas)
  - BookQuizSelectionTest: dentro de una clase, una nunca preguntada va antes que una ya preguntada (fila concreta)
  - BookQuizSelectionTest: eligible() no admite una de trozo sin leer, una de capítulo con algún trozo sin leer, una de libro sin terminar, una LITERAL o DETAIL, una con 3 o 5 opciones, opciones repetidas, correctIndex fuera de rango ni una trampa
  - BookQuizSelectionTest: vector fijo de book_quiz_v1 (tres capítulos, semilla 7): ids y optionOrder exactos; si cambia, es otra selectionId
  - BookQuizTest/StartBookQuiz: TEXT_MISSING, NOTHING_READ, DISABLED (apagado y sin preguntas), WAITING_FOR_PC (encendido, sin preguntas, con pendientes) y NO_QUESTIONS (nada pendiente); con preguntas guardadas y el ajuste apagado sí crea
  - BookQuizTest/StartBookQuiz: guarda la semilla de SeedSource y el id de IdSource; congela bookFinished, chunksRead, chunkCount y chunksPending; retoma el abierto con el mismo alcance (resumed = true, mismas preguntas) y crea otro si se leyó más
  - BookQuizTest/CompleteBookQuiz: corrige contra la correcta ENSEÑADA, no contra la original; en blanco cuenta como no acertada con selectedIndex null; la segunda llamada no escribe y devuelve lo guardado (recorded = false); grupos por capítulo en orden, «libro» al final, con asked/correct
  - BookQuizTest/ObserveBookQuizOffer: visible = false apagado y sin preguntas ni historia; eligible cuenta solo lo leído; openQuiz solo si el alcance coincide; lastCompleted es el último entregado; vuelve a emitir cuando llega una pregunta nueva o cambia lo pendiente

### T5 — Repositorio de Room del cuestionario y su módulo de Hilt (:data:sessions)
- crear: ['data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomBookQuizRepository.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/di/BookQuizDataModule.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomBookQuizRepositoryTest.kt']
- modificar: []
- depende de: ['T1', 'T3', 'T4']

RoomBookQuizRepository(private val dao: BookQuizDao) : BookQuizRepository. observeRemoteQuestionsOf pasa GeneratorIds.REMOTE_LLM (qgen/api QuestionGenerator.kt:76) y mapea con el QuestionEntity.toRecord() que ya existe (RoomQuestionRepository.kt:129). Traductores `internal` en este fichero, como hace RoomTransferRepository: BookQuizEntity↔BookQuizRecord y BookQuizItemEntity↔BookQuizItemRecord, con optionOrder "2,0,3,1"↔List<Int> (T6 los usa para exportar y restaurar). Módulo nuevo en fichero propio (no se toca SessionsModule.kt): @Provides @Singleton bookQuizRepository(lectio: LectioDatabase).

Tests:
  - RoomBookQuizRepositoryTest: ida y vuelta de un cuestionario con sus preguntas, optionOrder incluido
  - RoomBookQuizRepositoryTest: entregar un cuestionario deja vacías session, session_step y answer (no es una medida, D1)
  - RoomBookQuizRepositoryTest: si un conjunto REMOTE_LLM se reescribe después con RoomQuestionRepository.persist (no tiene filas en answer), las preguntas del cuestionario conservan su enunciado y sus opciones congelados (D3)
  - RoomBookQuizRepositoryTest: RoomQuestionRepository.unusedSetsFor(hash) nunca devuelve un conjunto REMOTE_LLM (regla 8: es calidad B)

### T6 — Exportación y restauración de las dos tablas
- crear: ['data/export/src/main/kotlin/app/lectio/data/export/BookQuizCsv.kt', 'data/export/src/test/kotlin/app/lectio/data/export/BookQuizCsvTest.kt']
- modificar: ['data/export/src/main/kotlin/app/lectio/data/export/ExportData.kt', 'data/export/src/main/kotlin/app/lectio/data/export/FullJson.kt', 'data/export/src/main/kotlin/app/lectio/data/export/FullJsonReader.kt', 'data/export/src/main/kotlin/app/lectio/data/export/RestorePlan.kt', 'data/export/src/main/kotlin/app/lectio/data/export/VariableDictionary.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomDataExporter.kt', 'data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomDataImporter.kt', 'data/export/src/test/kotlin/app/lectio/data/export/ResearchBundleTest.kt', 'data/export/src/test/kotlin/app/lectio/data/export/FullJsonTest.kt', 'data/export/src/test/kotlin/app/lectio/data/export/FullJsonReaderTest.kt', 'data/export/src/test/kotlin/app/lectio/data/export/RestorePlanTest.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomDataExporterTest.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomDataImporterTest.kt']
- depende de: ['T1', 'T3', 'T5']

BookQuizCsv.kt: dos objetos. BookQuizCsv.HEADER = book_quiz_id, text_id, seed, selection_id, created_at, completed_at, book_finished, chunks_read, chunk_count, chunks_pending. BookQuizItemCsv.HEADER = book_quiz_id, order_index, question_id, question_set_id, level, chapter_segment_id, chapter_order, chapter_label, evidence_segment_id, type, stem, option_0..option_4 (en el orden ENSEÑADO; require ≤ QuestionCsv.MAX_OPTIONS), option_order, correct_index, source_char_start, source_char_end, selected_index, is_correct, response_millis, answered_at; vacío = nulo (is_correct vacío = sin corregir, distinto de 0). ExportData.kt: campos `bookQuizzes` y `bookQuizItems` tras la línea 81 con KDoc (D17); TABLES (línea 135) + "book_quizzes.csv" y "book_quiz_items.csv"; entries (línea 177). FullJson.kt tras la línea 104: "bookQuizzes" antes que "bookQuizItems" (clave ajena). FullJsonReader.kt tras la 164. RestorePlan.kt kept (tras la 154): bookQuizzes = backup.bookQuizzes.filter { it.textId in textIds }; bookQuizItems = los de los cuestionarios que entran; skipped (tras la 249) con las dos claves en camelCase. VariableDictionary.kt: sección «El cuestionario del libro (no es una medida)» tras la de experimentos (~línea 154-239) y dos filas en la tabla de claves (~línea 274): preguntas de un modelo en el PC, no entran en ninguna comprensión, en blanco ≠ sin corregir, correct_index en el orden enseñado. RoomDataExporter.kt: dao en la línea ~66 y las dos listas tras la 125. RoomDataImporter.kt: restoreQuizzes y después restoreItems tras la línea 149, y los dos recuentos tras la 317 (claves bookQuizzes/bookQuizItems).

Tests:
  - BookQuizCsvTest: una pregunta sin corregir sale con selected_index, is_correct, response_millis y answered_at vacíos; en blanco corregida, selected_index vacío e is_correct 0; option_4 vacío; más de 5 opciones hace fallar la exportación en vez de perderlas
  - ResearchBundleTest: book_quizzes.csv y book_quiz_items.csv viajan con cabecera y cero filas si no hay ninguno, y el schema.json los describe con las mismas cabeceras
  - FullJsonTest: ida y vuelta de bookQuizzes y bookQuizItems
  - FullJsonReaderTest: un volcado v11 con las dos claves se lee entero
  - RestorePlanTest: un cuestionario cuyo texto no va a estar se queda fuera con sus preguntas y se cuenta; las preguntas de un cuestionario que entra, entran; skipped trae bookQuizzes/bookQuizItems solo si > 0
  - RoomDataImporterTest: restaura el cuestionario antes que sus preguntas (sin violar la clave ajena), y un cuestionario ya entregado en la base no se sobrescribe con la copia vieja sin entregar (IGNORE)
  - RoomDataExporterTest: exporta todas las filas de las dos tablas

### T7 — Pantalla del cuestionario del libro en :feature:comprehension
- crear: ['feature/comprehension/src/main/kotlin/app/lectio/feature/comprehension/BookQuizUiState.kt', 'feature/comprehension/src/main/kotlin/app/lectio/feature/comprehension/BookQuizViewModel.kt', 'feature/comprehension/src/main/kotlin/app/lectio/feature/comprehension/BookQuizScreen.kt', 'feature/comprehension/src/main/kotlin/app/lectio/feature/comprehension/BookQuizRoute.kt', 'feature/comprehension/src/test/kotlin/app/lectio/feature/comprehension/BookQuizFakes.kt', 'feature/comprehension/src/test/kotlin/app/lectio/feature/comprehension/BookQuizViewModelTest.kt', 'feature/comprehension/src/test/kotlin/app/lectio/feature/comprehension/BookQuizScreenTest.kt', 'feature/comprehension/src/test/kotlin/app/lectio/feature/comprehension/BookQuizScreenshotTest.kt']
- modificar: ['feature/comprehension/src/main/kotlin/app/lectio/feature/comprehension/ComprehensionUiState.kt', 'feature/comprehension/src/main/kotlin/app/lectio/feature/comprehension/components/ReviewList.kt', 'feature/comprehension/src/main/res/values/strings.xml', 'feature/comprehension/src/main/res/values-en/strings.xml']
- depende de: ['T1', 'T4']

ViewModel: textId = checkNotNull(savedState["textId"]). Recoge ObserveBookQuizOffer mientras está en Loading/Waiting (un Job que se cancela al empezar): primera emisión con openQuiz → start; con eligible > 0 y nothingPending → start; con eligible == 0 y nothingPending → Unavailable (DISABLED si apagado, NOTHING_READ si chunksRead == 0, NO_QUESTIONS si no; null → TEXT_MISSING); si no, Waiting al día (D15). Start → StartBookQuiz; Ready → Answering con las preguntas como QuestionRecord (id = questionId, options/correctIndex ENSEÑADOS, optionCount 4, isTrap false); Unavailable(WAITING_FOR_PC) → Waiting. Tiempo por pregunta acumulado con System.nanoTime (como ComprehensionViewModel.kt:314-319); flag `correcting` contra el doble toque. Al terminar: CompleteBookQuiz → Reviewed agrupado con BookQuizGroups; evidencia = evidenceOf(start, end, texts.passageOf(evidenceSegmentId)) con runCatching y caché por trozo (D9); scopeNote para CHAPTER/BOOK. Todo en runCatching con CancellationException relanzada: fallo al preparar → Failed(PREPARE), al guardar → Failed(SAVE). Sin confianza (D13). Pantalla sin estado (reglas de UI): cabecera con book_quiz_not_a_measure SIEMPRE visible y el alcance (scope_book o scope_read); Answering reutiliza QuestionCard y los botones de comprehension_*; encima del enunciado «Sobre: <grupo>» (D12); Reviewed: total en recuento, «Resultado por capítulo» y por grupo su recuento («4 de 5», comprehension_step_tally) y su ReviewList; nunca %, nunca WPM (D11). ComprehensionUiState.kt:183-189: ReviewedItem gana `@StringRes val scopeNote: Int? = null`. ReviewList.kt:45-54: la etiqueta añade « · <scopeNote>» si no es null. Route: BookQuizRoute(onDone, onOpenSettings).

Tests:
  - BookQuizViewModelTest: con un cuestionario abierto del mismo alcance entra directo en Answering con resumed = true y las mismas preguntas
  - BookQuizViewModelTest: con pendientes entra en Waiting y se pone al día cuando cambia BookGeneration; Start empieza con las listas
  - BookQuizViewModelTest: responder todas y pasar la última da Reviewed con grupos en orden de capítulo, «libro» al final y recuentos correctos; un segundo toque en la última no corrige dos veces
  - BookQuizViewModelTest: la evidencia sale de evidenceSegmentId y del cuerpo SIN trim del trozo (fila con espacios iniciales); las de capítulo y libro no llevan evidencia y sí scopeNote
  - BookQuizViewModelTest: un fallo del repositorio al empezar da Failed(PREPARE) y al entregar Failed(SAVE), sin excepción fuera de viewModelScope
  - BookQuizScreenTest: la etiqueta «no son una medida» está en Waiting, Answering y Reviewed; ningún nodo contiene «%» ni «WPM»; el recuento por capítulo se lee «4 de 5»
  - BookQuizScreenshotTest (Roborazzi, LectioScreenshots.options): book_quiz_waiting.png, book_quiz_answering.png, book_quiz_reviewed.png (pantalla alta), book_quiz_reviewed_large_font.png (200 %, con FontScale.kt), book_quiz_unavailable_disabled.png; los PNG los graba el integrador con recordRoborazziDebug

### T8 — Tarjeta «Preguntas del libro» en la ficha del texto (:feature:library)
- crear: ['feature/library/src/main/kotlin/app/lectio/feature/library/BookQuizCard.kt', 'feature/library/src/test/kotlin/app/lectio/feature/library/BookQuizCardTest.kt', 'feature/library/src/test/kotlin/app/lectio/feature/library/BookQuizFakes.kt']
- modificar: ['feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailUiState.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailViewModel.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailRoute.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailScreen.kt', 'feature/library/src/main/res/values/strings.xml', 'feature/library/src/main/res/values-en/strings.xml', 'feature/library/src/test/kotlin/app/lectio/feature/library/TextDetailViewModelTest.kt', 'feature/library/src/test/kotlin/app/lectio/feature/library/TextDetailScreenshotTest.kt']
- depende de: ['T4']

BookQuizCard.kt: BookQuizCardUi, BookQuizTallyUi, BookQuizOffer.toCard() (null si !visible, D16) y el composable: título, etiqueta honesta, «N preguntas listas» (o «todavía ninguna»), «cada cuestionario elige unas 15» si hay más de 15, lo que falta (trozos, capítulos, libro), «no se pudo conectar» si lastAttemptReachedServer == false, «apagado en Ajustes» si enabled == false, «Último cuestionario: 11 de 15», y un botón (seguir el empezado / responder las del libro / las de lo leído) activo solo con ready > 0 o con uno empezado. TextDetailUiState.kt: `val bookQuiz: BookQuizCardUi? = null` en el estado (líneas 15-43) y `data object OpenBookQuiz` en TextDetailIntent (176-231). TextDetailViewModel.kt: parámetro `observeBookQuizOffer: ObserveBookQuizOffer` (44-52), un cuarto flujo en el combine (56-73) con flatMapLatest y catch { emit(null) } (un fallo no tumba la ficha), OpenBookQuiz en el grupo que resuelve la navegación (88-94). TextDetailRoute.kt: parámetro `onOpenBookQuiz: (textId: String) -> Unit` (21-28) y su rama (41-48). TextDetailScreen.kt: `state.bookQuiz?.let { item(key = "book-quiz") { BookQuizCard(it, onIntent) } }` tras la línea 124. Ningún WPM (la ficha no enseña ninguno). El área 1 también toca estos cuatro ficheros: cambios aditivos.

Tests:
  - BookQuizCardTest: toCard() es null apagado sin preguntas ni historia; visible con preguntas aunque esté apagado (y dice «apagado en Ajustes»); resume = true con uno empezado; last = último entregado; texto del botón según bookFinished/resume
  - TextDetailViewModelTest: el helper viewModel() recibe ObserveBookQuizOffer con fakes; la oferta llega al estado; si su flujo falla, bookQuiz es null y la ficha sigue cargada; OpenBookQuiz no cambia el estado
  - TextDetailScreenshotTest: detail_book_quiz.png con preguntas listas, pendientes y último resultado (lo graba el integrador)

### T9 — Sección 8 «Avanzado / experimental» de Ajustes
- crear: ['feature/settings/src/main/kotlin/app/lectio/feature/settings/AdvancedSection.kt']
- modificar: ['feature/settings/src/main/kotlin/app/lectio/feature/settings/SettingsUiState.kt', 'feature/settings/src/main/kotlin/app/lectio/feature/settings/SettingsViewModel.kt', 'feature/settings/src/main/kotlin/app/lectio/feature/settings/SettingsScreen.kt', 'feature/settings/src/main/res/values/strings.xml', 'feature/settings/src/main/res/values-en/strings.xml', 'feature/settings/src/test/kotlin/app/lectio/feature/settings/SettingsViewModelTest.kt', 'feature/settings/src/test/kotlin/app/lectio/feature/settings/SettingsScreenTest.kt', 'feature/settings/src/test/kotlin/app/lectio/feature/settings/SettingsScreenshotTest.kt']
- depende de: ['T2', 'T4']

SettingsUiState.kt: `advanced` en SettingsUiState (8-15), KDoc de la línea 18 sin «las demás llegan con su fase», ADVANCED al final del enum (tras la 58) con KDoc (D18), AdvancedUiState/RemoteLlmConsent/ConnectionCheck y los siete intents (166-214). SettingsViewModel.kt: `llm: LlmConnectionTester` en los dos constructores (39-57); un MutableStateFlow<AdvancedUiState> en el combine (62-65); onIntent (73-100): SetRemoteLlm(true) → si RemoteLlmHost.refusalOf(borrador ?: guardada) no es null, hostProblem; si no, consent(host normalizado, change = false); SetRemoteLlm(false) → enabled = false y consentHost = ""; Edit* → borradores; SaveRemoteLlmEndpoint → con el modelo encendido y otra dirección, consent(change = true), si no guarda dirección y modelo (vacía se admite apagado); ConfirmRemoteLlmConsent → en UNA update: host, modelo, enabled = true, consentHost = host, y borra borradores; CancelRemoteLlmConsent → cierra y, si era un cambio, descarta el borrador; TestRemoteLlmConnection → política local primero (Done(Refused)) y si pasa Testing → llm.test(host, modelo) → Done, con runCatching (CancellationException relanzada; otra → Unreachable(message)); Reset(ADVANCED) en reset() (140-194): apagado, host "", modelo por defecto, consentHost "" y borradores fuera. SettingsScreen.kt: KDoc línea 64 sin «Avanzado llega con su fase»; `Section(SettingsSection.ADVANCED, R.string.settings_section_advanced, state, onIntent) { AdvancedSection(p, state.advanced, onIntent) }` entre DATA (122-124) y DiagnosticsSection (125); `Setting` (886), `SettingLabel` (893) y `SwitchRow` (979) pasan de private a internal. AdvancedSection.kt: interruptor, explicación, «no es una medida», campo de dirección con pista y error según hostProblem, campo de modelo, Guardar, Probar conexión con su nota y resultado, y RemoteLlmConsentDialog con el cuerpo literal de §147b y la dirección normalizada. Sin aviso de comparabilidad (no van al snapshot).

Tests:
  - SettingsViewModelTest: encender con dirección válida abre el aviso y NO enciende hasta confirmar; confirmar enciende con consentHost == host; cancelar lo deja apagado
  - SettingsViewModelTest: encender con dirección vacía, mal formada o http pública pone hostProblem, no abre el aviso ni enciende
  - SettingsViewModelTest: con el modelo encendido, guardar otra dirección abre el aviso con change = true; cancelar mantiene la dirección vieja encendida y descarta el borrador; confirmar cambia dirección y consentimiento a la vez
  - SettingsViewModelTest: apagar borra el consentimiento, y volver a encender vuelve a pedir el aviso aunque la dirección sea la misma
  - SettingsViewModelTest: Probar conexión usa el borrador; una dirección rechazada da Done(Refused) sin llamar al puerto; Testing y después Done(Ready/ModelMissing/Unreachable); una excepción del puerto da Unreachable y no sube
  - SettingsViewModelTest: Reset(ADVANCED) devuelve los cuatro ajustes a fábrica; Reset(TRAINING) y Reset(SPEED) no tocan ninguno de ellos; la comprobación de la línea 333 (solo DATA sin «Restaurar») sigue valiendo
  - SettingsScreenTest: la sección se titula «Avanzado / experimental»; el diálogo contiene literal «El texto que estás leyendo se enviará a http://192.168.1.20:11434 para generar preguntas. No lo actives con documentos confidenciales.»; «Probar la conexión no envía ningún texto» está a la vista
  - SettingsScreenshotTest: settings_advanced.png (apagado, sin dirección), settings_advanced_enabled.png (encendido, dirección y resultado Ready), settings_advanced_consent.png (el aviso), settings_advanced_large_font.png (200 %); regrabar settings_data.png si la cabecera nueva entra en su captura

### T10 — Navegación tipada, inyección y guardas en :app
- crear: ['app/src/main/kotlin/app/lectio/trainer/di/BookQuizModule.kt']
- modificar: ['app/src/main/kotlin/app/lectio/trainer/navigation/Destinations.kt', 'app/src/main/kotlin/app/lectio/trainer/navigation/LectioNavHost.kt', 'app/src/test/kotlin/app/lectio/trainer/navigation/NavHostWiringTest.kt', 'app/src/test/kotlin/app/lectio/trainer/navigation/LectioNavGraphTest.kt', 'app/src/test/kotlin/app/lectio/trainer/navigation/ReachableDestinationsTest.kt']
- depende de: ['T4', 'T5', 'T7', 'T8']

Destinations.kt: `@Serializable data class BookQuiz(val textId: String)` tras RetentionProbe (línea 129) con KDoc (no es una medida; la clave textId la lee BookQuizViewModel del SavedStateHandle). LectioNavHost.kt: import de BookQuizRoute (líneas 15-18); en composable<TextDetail> (162-178) `onOpenBookQuiz = { textId -> navController.navigate(BookQuiz(textId)) }`; tras RetentionProbe (267) `composable<BookQuiz> { BookQuizRoute(onDone = { navController.popBackStack() }, onOpenSettings = { navController.navigate(Settings) }) }`. La oferta al terminar el libro la añade quien cablee el parámetro del área 1 en composable<Reader> (179-206): `onOpenBookQuiz = { textId -> navController.navigate(BookQuiz(textId)) { popUpTo<Reader> { inclusive = true } } }`. BookQuizModule.kt: @Provides de StartBookQuiz(ObserveTextOverview, BookQuizRepository, BookGenerationStatus, SettingsRepository, IdSource, SeedSource, Clock), CompleteBookQuiz(BookQuizRepository, Clock) y ObserveBookQuizOffer(ObserveTextOverview, BookQuizRepository, BookGenerationStatus, SettingsRepository), sin ningún puerto a null (OptionalPortsTest). BookGenerationStatus y LlmConnectionTester los enlaza el área 2.

Tests:
  - NavHostWiringTest: Screen("BookQuiz", "app.lectio.feature.comprehension.BookQuizRouteKt", "BookQuizRoute") en SCREENS (junto a la línea 90)
  - LectioNavGraphTest: navegar a BookQuiz("text-9") deja arguments.getString("textId") == "text-9" (la clave que lee el ViewModel)
  - ReachableDestinationsTest: TEXT_DETAIL_TO_BOOK_QUIZ = Regex("""onOpenBookQuiz\s*=\s*\{[^}]*navigate\s*\(\s*BookQuiz\s*\(""") casa con el fuente (la entrada de la ficha existe «cuando quieras»)
  - ReachableDestinationsTest: quitando `navigate(BookQuiz\b` del fuente, BookQuiz y solo él vuelve a salir huérfano; UNREACHABLE sigue vacía

### T11 — Documentación de lo que las tareas T1–T10 hicieron (después, no en paralelo)
- crear: []
- modificar: ['docs/03-modelo-de-datos.md', 'docs/07-interfaz-modos-niveles.md', 'docs/06-comprension-y-retencion.md', 'docs/01-revision-critica.md', 'docs/09-revision.md', 'docs/10-cuestionario.md', 'CLAUDE.md']
- depende de: ['T1', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'T8', 'T9', 'T10']

Escrita DESPUÉS de integrar y compilar T1–T10 (G405: quien documenta no corre en paralelo con quien escribe). docs/03: §2 las dos tablas de la v11 con sus centinelas y por qué no son una sesión; §3 los tres ajustes 110-112 sin snapshot; §4 la v10→v11; §5 los dos ficheros nuevos del paquete y las dos claves del volcado. docs/07: §9 punto 8 solo con el modelo del PC (D18) y el flujo del aviso; la pantalla del cuestionario del libro (estados, recuentos, etiqueta). docs/06: la regla de la cita no encontrada (D10) y que las del libro no son medida. docs/01: los tres 🟦 (15, 2, 2). docs/09 §16: las decisiones D1–D26 con los G que asigne el integrador. docs/10: la desviación de §79b (D13). CLAUDE.md: el estado de la fase.

Tests:
  - ForbiddenClaimsTest y TranslationsTest siguen en verde tras integrar (lo comprueba el CI)
  - barrido de honestidad (skill honestidad) sobre las cadenas nuevas de T7, T8 y T9

## Cadenas
- — :feature:comprehension (values/strings.xml | values-en/strings.xml). Se reutilizan comprehension_question_of, comprehension_next, comprehension_previous, comprehension_finish, comprehension_skip_hint, comprehension_review_*, comprehension_done, comprehension_step_tally y comprehension_type_*. En EN, escapar el apóstrofo (don\'t, PC\'s).
- book_quiz_title | Preguntas del libro | Book questions
- book_quiz_not_a_measure | Preguntas generadas por un modelo en tu PC. No son una medida: no cuentan en tus estadísticas ni cambian tu entrenamiento. | Questions generated by a model on your PC. They are not a measurement: they don't count in your statistics or change your training.
- book_quiz_scope_book | Sobre el libro entero. | On the whole book.
- book_quiz_scope_read (plurals, cantidad = %2$d) | one: Sobre lo leído hasta ahora: %1$d de %2$d trozo. · other: Sobre lo leído hasta ahora: %1$d de %2$d trozos. | one: On what you have read so far: %1$d of %2$d chunk. · other: On what you have read so far: %1$d of %2$d chunks.
- book_quiz_resumed | Sigues el cuestionario que empezaste: son las mismas preguntas. | You are continuing the quiz you started: the questions are the same.
- book_quiz_ready (plurals) | one: %d pregunta lista · other: %d preguntas listas | one: %d question ready · other: %d questions ready
- book_quiz_waiting_chunks (plurals) | one: %d trozo espera a que tu PC lo procese. · other: %d trozos esperan a que tu PC los procese. | one: %d chunk is waiting for your PC to process it. · other: %d chunks are waiting for your PC to process them.
- book_quiz_waiting_chapters (plurals) | one: %d capítulo espera su resumen y sus preguntas. · other: %d capítulos esperan su resumen y sus preguntas. | one: %d chapter is waiting for its summary and questions. · other: %d chapters are waiting for their summaries and questions.
- book_quiz_waiting_book | Faltan las preguntas sobre el libro entero. | The questions about the whole book are still missing.
- book_quiz_unreachable | La última vez no se pudo conectar con tu PC. Lo pendiente se vuelve a intentar solo cuando haya red. | The last attempt could not reach your PC. What is pending is retried automatically when there is a network.
- book_quiz_waiting_note | Esta pantalla se pone al día sola. Puedes esperar o empezar ya con las que están listas. | This screen updates by itself. You can wait or start now with the ones that are ready.
- book_quiz_start_with (plurals) | one: Empezar con %d pregunta · other: Empezar con %d preguntas | one: Start with %d question · other: Start with %d questions
- book_quiz_unavailable_title | Todavía no hay preguntas | No questions yet
- book_quiz_unavailable_nothing_read | Todavía no has leído ningún trozo de este libro. | You have not read any chunk of this book yet.
- book_quiz_unavailable_disabled | Las preguntas del libro las genera un modelo en tu PC, y está apagado. Se enciende en Ajustes, en la sección Avanzado. | Book questions are generated by a model on your PC, and it is turned off. You can turn it on in Settings, in the Advanced section.
- book_quiz_unavailable_waiting | Tu PC todavía no ha procesado nada de lo leído. | Your PC has not processed anything you have read yet.
- book_quiz_unavailable_none | Tu PC procesó lo leído y ninguna pregunta pasó la comprobación de su respuesta. | Your PC processed what you read and no question passed the check of its answer.
- book_quiz_unavailable_missing | Este texto ya no está en la biblioteca. | This text is no longer in the library.
- book_quiz_open_settings | Abrir Ajustes | Open Settings
- book_quiz_about | Sobre: %1$s | About: %1$s
- book_quiz_group_book | El libro entero | The whole book
- book_quiz_group_whole_text | Todo el texto | The whole text
- book_quiz_group_untitled_start | Antes del primer título | Before the first heading
- book_quiz_result_title | Resultado por capítulo | Results by chapter
- book_quiz_result_total | En total | In total
- book_quiz_result_counts_note | Se dan los aciertos y no un porcentaje: son pocas preguntas por capítulo, y no son una medida de tu comprensión. | Correct answers are given as counts, not percentages: there are few questions per chapter, and they are not a measure of your comprehension.
- book_quiz_scope_item_chapter | sobre el capítulo entero | about the whole chapter
- book_quiz_scope_item_book | sobre el libro entero | about the whole book
- book_quiz_no_passage_note | Las preguntas sobre un capítulo o sobre el libro entero se escribieron con resúmenes, no con el texto: no señalan un pasaje. | Questions about a chapter or the whole book were written from summaries, not from the text: they do not point to a passage.
- book_quiz_failed_prepare | No se pudieron preparar las preguntas del libro. No se ha guardado nada. | The book questions could not be prepared. Nothing was saved.
- book_quiz_failed_save | No se pudieron guardar tus respuestas. El cuestionario sigue abierto: al volver verás las mismas preguntas. | Your answers could not be saved. The quiz is still open: when you come back you will see the same questions.
- — :feature:library (values | values-en)
- library_book_quiz_title | Preguntas del libro | Book questions
- library_book_quiz_label | Las genera un modelo en tu PC. No son una medida de comprensión. | Generated by a model on your PC. They are not a comprehension measurement.
- library_book_quiz_ready (plurals) | one: %d pregunta lista · other: %d preguntas listas | one: %d question ready · other: %d questions ready
- library_book_quiz_none_ready | Todavía no hay ninguna pregunta lista. | No questions are ready yet.
- library_book_quiz_pick_note | Cada cuestionario elige unas %1$d, repartidas por capítulos. | Each quiz picks about %1$d, spread across chapters.
- library_book_quiz_pending_chunks (plurals) | one: Falta %d trozo por procesar en tu PC. · other: Faltan %d trozos por procesar en tu PC. | one: %d chunk is still to be processed on your PC. · other: %d chunks are still to be processed on your PC.
- library_book_quiz_pending_chapters (plurals) | one: Falta %d capítulo por resumir. · other: Faltan %d capítulos por resumir. | one: %d chapter is still to be summarised. · other: %d chapters are still to be summarised.
- library_book_quiz_pending_book | Faltan las preguntas del libro entero. | The whole-book questions are still missing.
- library_book_quiz_unreachable | La última vez no se pudo conectar con tu PC. | The last attempt could not reach your PC.
- library_book_quiz_disabled | Apagado en Ajustes: lo que leas a partir de ahora no tendrá preguntas. | Turned off in Settings: what you read from now on will have no questions.
- library_book_quiz_last | Último cuestionario: %1$d de %2$d | Last quiz: %1$d of %2$d
- library_book_quiz_answer_book | Responder las preguntas del libro | Answer the book questions
- library_book_quiz_answer_read | Responder las preguntas de lo leído | Answer questions on what you have read
- library_book_quiz_resume | Seguir con el cuestionario empezado | Continue the quiz you started
- — :feature:settings (values | values-en)
- settings_section_advanced | Avanzado / experimental | Advanced / experimental
- settings_remote_llm | Preguntas del libro con el modelo de tu PC | Book questions with the model on your PC
- settings_remote_llm_explain | Al cerrar el lector, cada trozo que has leído y un resumen de lo anterior se envían a un modelo que corre en tu PC con Ollama, que resume y escribe preguntas para responder al terminar el libro. Nunca mientras lees, y nunca el libro entero. | When you close the reader, each chunk you have read and a summary of what came before are sent to a model running on your PC with Ollama, which summarises them and writes questions to answer when you finish the book. Never while you are reading, and never the whole book.
- settings_remote_llm_not_a_measure | No es una medida: esas preguntas no cambian tu entrenamiento ni cuentan en tus estadísticas. Las preguntas de cada trozo siguen siendo las de siempre. | It is not a measurement: those questions do not change your training or count in your statistics. The questions after each chunk stay as they are.
- settings_remote_llm_host | Dirección de tu PC | Your PC\'s address
- settings_remote_llm_host_hint | Por ejemplo, 192.168.1.20:11434. En el emulador, 10.0.2.2:11434. | For example, 192.168.1.20:11434. On the emulator, 10.0.2.2:11434.
- settings_remote_llm_host_empty | Sin dirección: escríbela antes de activar. | No address: enter one before turning it on.
- settings_remote_llm_host_malformed | No se entiende la dirección. Escríbela como 192.168.1.20:11434 o http://mipc.local:11434. | The address cannot be read. Write it like 192.168.1.20:11434 or http://mypc.local:11434.
- settings_remote_llm_host_cleartext | Sin cifrar (http) solo se admite dentro de tu red local. Para cualquier otra dirección, usa https. | Unencrypted (http) is only allowed within your local network. For any other address, use https.
- settings_remote_llm_model | Modelo | Model
- settings_remote_llm_model_hint | El nombre que usa Ollama, por ejemplo qwen3.5:9b. | The name Ollama uses, for example qwen3.5:9b.
- settings_remote_llm_save | Guardar | Save
- settings_remote_llm_test | Probar conexión | Test connection
- settings_remote_llm_testing | Probando… | Testing…
- settings_remote_llm_test_note | Probar la conexión no envía ningún texto. | Testing the connection sends no text.
- settings_remote_llm_test_ready | Conectado: tu PC tiene el modelo %1$s. | Connected: your PC has the model %1$s.
- settings_remote_llm_test_model_missing | Conectado, pero tu PC no tiene el modelo %1$s. Se instala en el PC con: ollama pull %1$s | Connected, but your PC does not have the model %1$s. Install it on the PC with: ollama pull %1$s
- settings_remote_llm_test_unreachable | No responde. Comprueba que el PC está encendido y en la misma red, y que Ollama escucha en la red (OLLAMA_HOST=0.0.0.0). | No response. Check that the PC is on and on the same network, and that Ollama listens on the network (OLLAMA_HOST=0.0.0.0).
- settings_remote_llm_consent_title | Enviar texto a tu PC | Send text to your PC
- settings_remote_llm_consent_change_title | Cambiar la dirección | Change the address
- settings_remote_llm_consent_body (literal de docs/10 §147b con [host] = %1$s) | El texto que estás leyendo se enviará a %1$s para generar preguntas. No lo actives con documentos confidenciales. | The text you are reading will be sent to %1$s to generate questions. Do not turn this on with confidential documents.
- settings_remote_llm_consent_confirm | Activar | Turn on
- settings_remote_llm_consent_change_confirm | Cambiar | Change
- settings_remote_llm_consent_cancel | Cancelar | Cancel
- Nota de honestidad: ninguna cadena promete un beneficio (no hay «mejora», «garantiza», cifras de WPM ni porcentajes); todas describen lo que la app hace o no hace, como las de Ajustes que el barrido P2 de la fase 3 cerró en falso positivo. Todas pasan la lista de ForbiddenClaimsTest (docs/00 §4).

## Riesgos
- La v11 es UNA para las tres áreas: LectioDatabase.kt (VERSION, lista de entidades, MIGRATION_10_11, migrations()), MigrationTest.kt, 11.json, y en la exportación ExportData.kt, FullJson.kt, FullJsonReader.kt, RestorePlan.kt, VariableDictionary.kt, RoomDataExporter.kt y RoomDataImporter.kt los tocarán también las áreas 1 y 2. Los cambios de T3 y T6 son aditivos y el SQL de este área vive aparte (BookQuizSchema.kt), pero el integrador tiene que componer una sola migración y un solo caso de MigrationTest, y comprometer el 11.json que escribe KSP.
- Colisión de identificadores del área 2: `stableIdOf` es generatorId:versión:segmentHash:variante, y un capítulo de un solo trozo tiene el MISMO contentHash que ese trozo (y un libro de un capítulo, el mismo que el capítulo). Si el área 2 guarda los tres niveles con variante nula, `persist` devuelve el primero y el segundo nivel se pierde sin avisar. Propuesta: variante = "CHUNK"/"CHAPTER"/"BOOK" en los conjuntos REMOTE_LLM (la consulta de T3 no depende de ello: el nivel sale del JOIN por segmentId).
- Fuga por la caché del resolutor: `QuestionResolver.forTraining` (QuestionResolver.kt:151) sirve lo guardado por `cache.find(segment.contentHash)` ordenado por calidad, y un conjunto REMOTE_LLM (B) de un trozo ganaría al heurístico (C) al releerlo. Eso metería el modelo en las preguntas inmediatas —contra docs/10 §145c—, pondría sus respuestas en `answer` y alimentaría el adaptativo con ellas, y el cuestionario del libro volvería a preguntarlas. Lo tiene que cerrar el área 2 (excluir REMOTE_LLM de la caché como se excluye RETENTION_MARK) con su test.
- Reescritura bajo un cuestionario: `RoomQuestionRepository.persist` reemplaza un conjunto sin filas en `answer` (RoomQuestionRepository.kt:44-47) y las respuestas del libro no están en `answer`. D3 lo neutraliza congelando lo enseñado, y T5 lo prueba; aun así el área 2 no debería volver a persistir un conjunto ya guardado.
- Dos puertos que implementa el área 2 (BookGenerationStatus y LlmConnectionTester): si no los enlaza en Hilt, la app no compila (falta de binding). Si su contrato los define con otros nombres, se adaptan en T4/T9/T10 sin cambiar la semántica.
- «Leído» es un paso completado con segmentId (`observeCompletedSegmentIds`). Si la lectura de corrido del área 1 guarda la posición aparte y no completa el paso de cada trozo, el cuestionario no verá nada leído y dirá «todavía no has leído ningún trozo», que sería falso (P1).
- Una IP privada en otra red es OTRA máquina: el consentimiento va atado a la cadena de la dirección, no a la red. Con el móvil en otra wifi, 192.168.1.20:11434 puede ser un equipo ajeno y recibiría el texto. Además user_settings viaja en Auto Backup (backup_rules.xml y data_extraction_rules.xml no excluyen datastore/), así que el consentimiento llega al móvil nuevo. Lo tiene que mitigar el cliente del área 2 (por ejemplo, no enviar si /api/tags no tiene el modelo configurado); este área no puede detectar la red sin pedir la ubicación.
- Offsets de la evidencia: si el área 2 calcula sourceCharStart/End sobre el trozo recortado (trim) y no sobre el cuerpo tal cual, la evidencia sale desplazada, igual que el defecto D1 del emulador. Tiene que usar la misma cadena que `passageOf` (StepQuestionnaire.kt:319).
- La ficha del texto (TextDetailUiState/ViewModel/Route/Screen) la tocan las áreas 1 y 3: conflictos de fusión aditivos, no de diseño.
- Empezar antes de que el PC termine congela la selección: las preguntas que lleguen después solo entran en el cuestionario siguiente. Es a propósito (D4/D15) y la pantalla lo avisa, pero puede sorprender.
- Las respuestas se guardan al entregar: si el proceso muere a mitad, se pierden las elegidas pero se conservan las preguntas (se retoma el mismo cuestionario). Aceptable porque no es una medida; si molesta, guardar por pregunta es un cambio local de T3/T7.
- Los números 15, 2 y 2 son conjeturas 🟦 (docs/01) y el algoritmo queda fijado por `selectionId = book_quiz_v1`: cambiar el orden de los sorteos sin cambiar el identificador haría que la semilla guardada no reprodujera lo que se enseñó.
- Capturas: las PNG nuevas y la posible regrabación de settings_data.png las graba quien compila (recordRoborazziDebug); los agentes no compilan (flujo de oleadas).
- Lo que queda fuera, a propósito: EPUB, LLM en el dispositivo, promoción a calidad A, API de pago, pedir la seguridad 1-4 en el cuestionario del libro, borrar cuestionarios, una tarjeta del cuestionario en el panel o las estadísticas, avisos de «preguntas listas», elegir el número de preguntas, y cualquier llamada al modelo desde estas pantallas.

## Preguntas abiertas
- ¿Acepta el área 2 los dos puertos tal como están aquí (BookGenerationStatus.observe(textId): Flow<BookGeneration> y LlmConnectionTester.test(host, model): LlmConnectionResult) o los define con otro nombre? La semántica que necesita este área es la de «tipos».
- ¿Acepta el área 2 el contrato de lectura de D8: conjuntos REMOTE_LLM con segmentId = el trozo o el capítulo, y los del libro con segmentId nulo y segmentHash = text.contentHash? ¿Y marcar el nivel en `question_set.variant` para evitar la colisión de stableIdOf?
- ¿La política de red y la normalización de la dirección viven en :core:model (RemoteLlmHost, D21) y el cliente de :qgen:remote la usa, o el área 2 la pone en otro sitio? Tiene que haber una sola casa: coherent() la necesita en :core:model.
- ¿Confirma el área 1 que cada trozo leído de corrido deja su paso completado con segmentId, que es lo que este área usa como «leído»? ¿Y añade a su ReaderRoute el parámetro `onOpenBookQuiz(textId)` para la oferta al terminar el libro?
- ¿Van `book_quizzes.csv` y `book_quiz_items.csv` también al paquete de investigación (propuesta: sí, D17), o solo al volcado de restauración?
- ¿Se da por buena la desviación de docs/10 §79b (el cuestionario del libro no pide la seguridad, D13)?
- ¿Dirección por defecto vacía (propuesta, D22) o 10.0.2.2:11434, que solo sirve en el emulador?