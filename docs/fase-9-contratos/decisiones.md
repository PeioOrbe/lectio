# Fase 9 — Decisiones del integrador (30-09-2026)

Documento **temporal**, como el de la fase 6: fija lo que comparten las tareas mientras se escriben y
se reparte en `docs/00`–`docs/10` al cerrar la fase, en la tarea DOCS. Después se borra la carpeta.

**Orden de autoridad** cuando dos textos no coinciden: este fichero manda sobre `critica.md`, y
`critica.md` (sus «arreglos» y su plan de oleadas) manda sobre los tres contratos de área
(`lectura.md` = área 1, `resumenes.md` = área 2, `cuestionario.md` = área 3). Los identificadores de
tarea son los de la crítica: `A1-T2a` es la tarea `T2a` de `lectura.md`, `A2-T7` la `T7` de
`resumenes.md`, `A3-T4` la `T4` de `cuestionario.md`; `APP-DI`, `APP-NAV`, `EXPORT`, `FICHA` y `DOCS`
son tareas fusionadas que solo existen en la crítica.

## Se aceptan todos los arreglos de la crítica (1–24)

Con estas precisiones:

1. **`session.sittingId`** (arreglo 17): **sí**, en la v11. `TEXT` nulo; nulo en lo que no se leyó
   encadenado, y en las filas de la v10 es el hecho («no hubo tanda»), no un valor por defecto. Lo
   escribe `FreeSession` una vez por tanda (A1-T5a), lo llevan los traductores (A1-T2b) y lo cuenta
   `TransferSchedule.trainingSessionsIn` con `distinctBy { it.sittingId ?: it.id }` (A1-T3c, que
   **existe**). Va también a `session_step`, que es su espejo, y al CSV como `sitting_id`, al final.
2. **Volcados de la v10** (H14): **se aceptan** con una subida explícita —`pageMap = 'UNKNOWN'` en
   los PDF y null en el resto, `continuedToEnd = false`, `sittingId = null`, tablas nuevas vacías— y
   su test en EXPORT. Cualquier otra versión se sigue rechazando con `WrongSchema`.
3. **La racha de fatiga** que pone a cero cada trozo encadenado: no se toca el motor; lo escribe DOCS.

## Respuestas a las preguntas abiertas de los contratos

- **Un trozo que nunca se leyó entero bloquea su capítulo** y con él el libro: se aplica la regla
  literal. La ficha y el cuestionario dicen qué trozo falta; lo leído se puede preguntar igual.
- **Al encender la función no se envían los libros leídos antes y no tocados después**: solo los que
  se leen desde `remoteLlmAcceptedAt` (`enqueueTouchedSince`), con su relleno. No hay botón
  «Preparar preguntas» en esta fase.
- **Un servidor que tarda más de 180 s** es fallo de transporte: no gasta intento y se reintenta con
  backoff. Así queda.
- **Texto en inglés**: prompt en español con «escribe en inglés». Basta.
- **La sección «Avanzado / experimental» de Ajustes** es de A2-T12 (arreglo 3).
- **La puerta de la presentación** la sostienen las pantallas que presentan, desde
  `PresentationWindowEffects` (arreglo 2): lector y su calibración, modo 1, ejercicios y
  calentamiento. El cuestionario inmediato no presenta y no la toma.
- **`book_quizzes.csv` y `book_quiz_items.csv`** van al paquete de investigación y al volcado.
- **El cuestionario del libro no pide la seguridad** (desviación deliberada de `docs/10` §79b): no es
  una medida y la seguridad sirve para filtrar el azar en las medidas. DOCS lo escribe.
- **Dirección por defecto vacía.** Nada de `10.0.2.2` por defecto: solo sirve en el emulador.
- **Sin botón «de corrido» en el modo 5** en esta fase.
- **Marcar las sesiones encadenadas para el análisis de fatiga**: ya lo hace `sittingId`.

## Lo que la oleada 1 deja para las siguientes (integrada el 30-09-2026)

- **A2-T12** (`SettingsViewModel`, rama de confirmar el aviso): no con `copy(...)` a mano, sino
  `settings.update { it.withRemoteModelConfirmed(urlDraft, authority, clock.instant()).coherent() }`
  (`app.lectio.core.model.withRemoteModelConfirmed`, escrito en la oleada 1). Sin eso
  `remoteLlmAcceptedAt` no se escribe nunca y `enqueueTouchedSince` no tiene desde cuándo contar.
- **A2-T10** (`SummaryQueueGate`): con acceso READY y `remoteLlmAcceptedAt == null`, **no** se llama a
  `enqueueTouchedSince` (sin instante no se envía nada hacia atrás; nunca `Instant.EPOCH`); se sigue
  con `enqueueAllInPipeline()` y `kick()`. Y quien lea `settings.preferences` para montar el destino
  remoto pasa antes por `coherent()` (o por `RemoteModelAccess.of`): un modelo guardado como `""`
  solo se corrige ahí.
- **A2-T5** (`RemoteModelAccess.of`): compara `remoteLlmAcceptedHost == endpoint.authority` sin más;
  los dos salen en minúsculas y con el puerto siempre explícito.
- **A3-T5** (`RoomBookQuizRepository`): antes de `dao.complete`, cada pregunta con `quizId` del
  cuestionario, `isCorrect` y `responseMillis` no nulos y `answeredAt` (si falta, `at`); una en blanco
  va con `selectedIndex = null` e `isCorrect = false`. El DAO lanza si falta algo. Y en
  `RoomBookQuizRepositoryTest`, `app.lectio.core.database.dao.BOOK_QUESTION_MARK shouldBe
  app.lectio.qgen.api.BookQuestionMarks.MARK`: son dos copias de la marca y solo ese test las ata.
- **Una fila `FAILED` de `text_summary` es final** en la fase 9 (sin `rearmFailed`): sus preguntas no
  llegan nunca. DOCS lo dice en `docs/03`.
- **DOCS**, además: los 40/12/4 del alineador de páginas son 🟦 (`docs/01`); la ventana de búsqueda
  cuenta las letras de las páginas saltadas desde la última localizada; una página cuya ancla sobrevive
  por casualidad a una edición puede correr ±1 a la siguiente. Los nombres de host con tildes no se
  entienden (sin IDN): se escribe la IP o un nombre ASCII.

## Lo que la oleada 2 deja para las siguientes (integrada el 30-09-2026)

- **`BookGeneration` lleva `access` sin valor por defecto** y no hay `NOTHING_PENDING`: se usa
  `BookGeneration.idle(access)`. Un «nada pendiente» sin acceso diría OFF o READY sin saberlo (H12).
  A3-T4 y sus dobles construyen siempre con `access`.
- **`BookSummaryEnqueuer` declara `enqueueTouchedSince(since: Instant): Int`** en la interfaz, para que
  `SummaryQueueGate` (A2-T10), que recibe la interfaz, lo pueda llamar. Lo implementa A2-T6.
- **Cancelar una llamada en curso** propaga `CancellationException` desde el transporte de
  `:qgen:remote`, nunca un `Unreachable`: `ProcessSummaryQueue` no la convierte en fallo ni gasta intento.
- **A1-T5a**: la palabra de partida de una sesión retomada sale de
  `continuationStartOf(use.sessions.blocksOf(id)) ?: 0` (`ResumeProgress`). Y `FreeSession.finish` tiene
  que cerrar una continuación con `continuedToEnd = true` y nunca `completed` (su punto 4): hasta que
  llegue, una continuación de G12/G18 retomada dentro de los 30 minutos que llegue al final se cerraría
  como completa. Ningún test lo recorre hoy; A1-T5a añade el suyo.
- **A1-T5a y A1-T7**: `MemorySessions` de `ReaderPorts` y el doble de `HomeViewModelTest` tienen que
  sobrescribir `lastWordReadIn` en cuanto sus pantallas usen `ObserveBookProgress`.
- **`BookContext` es `class`, no `data class`**: dentro de un `ReaderUiState` de datos compara por
  referencia. Es inocuo; no se compara con uno rehecho.
- **`BookOutline.chapterLabel` es `""` sin nivel de capítulo**, también con un único capítulo titulado.
- **La verificación de la clave admite `-1`** («el texto no respalda ninguna o más de una»), como en la
  prueba real, y cuenta como `KEY_MISMATCH`.
- **DOCS**, además: las claves de `ModelDigest.discarded` (DUPLICATE_OPTIONS, CORRECT_STANDS_OUT,
  STEM_TOO_SHORT, OPTION_TOO_SHORT, STEM_CONTAINS_ANSWER, MALFORMED, UNKNOWN_TYPE, NUMERIC_OPTIONS,
  NAME_OPTIONS, YES_NO, ALL_OR_NONE, DUPLICATE_STEM, QUOTE_NOT_FOUND, KEY_MISMATCH, VERIFY_UNUSABLE) y
  las cifras 🟦 de `:qgen:remote`: 2,8 caracteres por token, las heurísticas de `TriviaFilter`, 20
  caracteres por trozo de cita, 600 de evidencia y los límites de palabras de los resúmenes.

## Lo que la oleada 3 deja para las siguientes (integrada el 30-09-2026)

**Firmas reales de los constructores** (los módulos de Hilt tienen que seguirlas; ninguno lleva un
puerto a null):

- `EnqueueBookSummaries(texts: TextRepository, sessions: SessionRepository, summaries:
  SummaryRepository, settings: SettingsRepository, gate: PresentationGate, scheduler:
  SummaryQueueScheduler, clock: Clock)`, enlazado como `BookSummaryEnqueuer` (el mismo objeto).
- `ProcessSummaryQueue(summaries, texts, questions: QuestionRepository, model: BookQuestionModel,
  settings, gate, clock)`, enlazado como `SummaryQueueRunner` (su `timeSource` tiene valor por defecto).
- `ProbeRemoteModel(settings, model)`.
- `ObserveBookGeneration(summaries: SummaryRepository, texts: TextRepository, sessions:
  SessionRepository, settings: SettingsRepository)`, enlazado como `BookGenerationStatus` con un
  `@Provides`.
- `StartBookQuiz(overview: ObserveTextOverview, quizzes: BookQuizRepository, generation:
  BookGenerationStatus, ids: IdSource, seeds: SeedSource, clock: Clock)`, `CompleteBookQuiz(quizzes:
  BookQuizRepository, clock: Clock)` y `ObserveBookQuizOffer(overview: ObserveTextOverview, quizzes:
  BookQuizRepository, generation: BookGenerationStatus)`: **sin `SettingsRepository`**, porque el
  acceso sale solo de `BookGeneration.access`.
- `RoomSummaryRepository(dao: SummaryDao)`; sus traductores son `internal` y top-level en
  `RoomSummaryRepository.kt`, y EXPORT los usa (`summaries.allForExport().map { it.toRecord() }`,
  `restoreSummaries(data.summaries.map { it.toEntity() })`): no se duplican.

**Para la pantalla del cuestionario (A3-T7) y la ficha (FICHA):**

- `BookQuizOffer` ya no recibe `enabled`: se calcula como `generation.access != OFF`. Gana
  `textEligible`, `quizSize` (el tamaño con los topes: «Empezar con N» usa `quizSize`, no `eligible`),
  `waitingForPc` y `unavailable`. `visible` exige `isEligible`.
- `BookQuizUnavailable` gana tres valores, y todo `when` sobre él los cubre con su cadena:
  `NOT_ELIGIBLE` («Este texto no se envía a tu PC: es del corpus o está reservado para una medida»),
  `NEEDS_SETTINGS` (redactado según `generation.access`: sin dirección, dirección fuera de la red local
  o aviso sin confirmar para esa dirección; con el botón «Abrir Ajustes») y `NOT_SENT` («Todavía no se
  ha enviado nada de este libro a tu PC: se envía lo que leas con la función encendida»).
- Solo `WAITING_FOR_PC` lleva al estado de espera; cualquier otro motivo va a «no disponible». Con
  preguntas elegibles y filas pendientes sin `waitingForPc`, lo pendiente espera a Ajustes, no al PC.
- Ficha: la tarjeta es null si `!offer.visible`; las líneas «faltan N trozos por procesar en tu PC»
  solo con `waitingForPc`; con la función encendida y `!access.sends`, una línea que lleva a Ajustes;
  «no se pudo conectar» con `lastAttemptReachedServer == false`; la nota «unas 15» cuando
  `eligible > BookQuizSelection.TARGET`.

**Para el lector (A1-T5a/T5b) y el inicio (A1-T7):**

- **`sittingId` es nuevo en cada tanda** (un UUID, o el id de su primer trozo): nunca uno por libro ni
  el de una tanda de otro día. «Retomar que sigue encadenando» abre una tanda nueva. Si no, un libro
  entero contaría como una sola sesión de entrenamiento.
- **`BookContext.placeAt` en el último trozo da `finished = true` y 100 %** aunque falten trozos
  anteriores. El resumen de la tanda pone `finished = bookFinished` (`chunksRead == chunkCount`) y,
  con huecos, el lugar real y cuántos trozos quedan (H13, arreglo 13).
- `PresentationWindowEffects` ya sostiene la puerta; el lector no toma ningún cerrojo propio.

**DOCS**, además: una tanda de corrido cuenta como **una** sesión de entrenamiento en el calendario y
en el eje de `docs/08` §4.1 y §4.3 (y la tarjeta «faltan N sesiones» de Experimentos, que llama a
`trainingSessionsIn`); los códigos de `text_summary.lastError` (UNREACHABLE, MODEL_MISSING, UNUSABLE,
TOO_LONG, NO_QUESTIONS, CONTENT_MISSING, SEGMENT_MISSING, SEGMENT_CHANGED, NOTHING_TO_SUMMARIZE, con la
forma «CÓDIGO: detalle»); `MAX_ATTEMPTS = 3` y `PASS_BUDGET = 6 min` 🟦; la regla de `bookPending` sin
fila; que un capítulo con todos sus trozos `FAILED` no tiene fila nunca y entonces el libro no se
resume; los topes 15/2/2 y el turno sorteado de `book_quiz_v1` 🟦; y los tres motivos nuevos de
`BookQuizUnavailable`.

## Lo que la oleada 4 deja para las siguientes (integrada el 30-09-2026)

- **Pendiente de la revisión**: si `EnqueueBookSummaries` lanza dentro de `SummaryQueueGate`,
  `keepInSync` termina y la cola no se despierta hasta el siguiente arranque (lo mismo que
  `RetentionQueueGate`). Y `StartBookQuiz` no tiene cerrojo: si la pantalla no protege «Empezar» del
  doble toque, pueden salir dos cuestionarios del mismo alcance.
- **Confirmar el aviso guarda también el modelo escrito**, además de `withRemoteModelConfirmed`: así
  la pantalla no enseña un modelo mientras la cola usa otro. Se queda así.
- **El cuestionario no empieza solo** desde la espera aunque lo pendiente se acabe (D15 literal): dice
  «Ya no queda nada de este libro esperando a tu PC» y espera a «Empezar».
- **DOCS**, además: el flujo de «Avanzado / experimental» tal como quedó (borradores hasta «Guardar»;
  encender abre el aviso; «Confirmar» en NOT_CONFIRMED lo vuelve a abrir; «Restaurar» apaga, vacía la
  dirección y devuelve `qwen3.5:9b`; en los tres estados que no envían, la línea de estado dice que no
  se envía nada) y los estados de la pantalla del cuestionario con sus cadenas reescritas por P1.

## Lo que la oleada 5 deja para DOCS (integrada el 30-09-2026)

- El `sittingId` de una tanda es el id de la **primera sesión que abre**; una sesión retomada al
  empezar la tanda (ventana de 30 minutos o «Retomar») conserva el suyo, o null. Una sesión trozo a
  trozo retomada de corrido se queda con null y cuenta aparte en el calendario.
- El lugar del resumen, **sin terminar el libro, no pasa de 99 %**. La oferta del cuestionario en el
  lector solo se calcula al llegar al final del libro, con la regla de la ficha, y llega después de
  enseñarse el resumen; con huecos, el lector no la ofrece (la ficha sí).
- La exportación: el paquete gana `book_quizzes.csv` y `book_quiz_items.csv` (18 ficheros);
  `text_summary` va solo en `lectio-full.json`; `sessions.csv` y `steps.csv` acaban en
  `continued_to_end` y `sitting_id`; el volcado gana `bookQuizzes`, `bookQuizItems` y `summaries`. Un
  volcado de la v10 se acepta con la subida de `MIGRATION_10_11`; uno que dice ser v10 y trae algo de la
  v11 se rechaza con `BrokenTable`; cualquier otra versión sigue dando `WrongSchema`. El informe de
  restauración no dice que el fichero se subió de la v10.
- La ficha navega al cuestionario con `launchSingleTop`, por el doble toque.

## Arreglos de la revisión adversarial (30-09-2026)

Seis lentes y dos refutadores por hallazgo: **24 hallazgos, ninguno tumbado** (cuatro con un voto en
contra), unos 20 distintos. Lo que se decide, y manda sobre los contratos de área cuando chocan: donde un
refutador alegó «está decidido así», se mira si lo decidido hace daño, y si lo hace se cambia.

**R1 — La cola distingue por qué no avanza** (hallazgos 3, 4, 11, 12, 14, 18).

- `ModelOutcome.Unreachable` gana `reachedServer: Boolean = false`: **true** con un 5xx o un plazo de
  lectura agotado después de conectar (el PC contestó o aceptó la conexión); **false** con la conexión
  rechazada, sin ruta, host desconocido, plazo de conexión o dirección mala.
- `ModelOutcome.ServerIncompatible(detail: String)`, nuevo: un 3xx, un 401, 403 o 405, un 404 que no es
  de modelo, y un 2xx cuyo **sobre** no es una respuesta de chat de Ollama (el JSON de dentro que no se
  entiende sigue siendo `Unusable`, de contenido). Un 400 sigue siendo `Unusable`.
- `KeyVerifier`: un modelo ausente durante la verificación sale como `ModelOutcome.ModelMissing`, no como
  «UNREACHABLE: MODEL_MISSING».
- `ProcessSummaryQueue`: `Unreachable(reachedServer = false)` → `markWaiting("UNREACHABLE: …")` y la pasada
  para (`QueueStop.UNREACHABLE`, el trabajador reintenta). `Unreachable(reachedServer = true)` →
  `markWaiting("SERVER_ERROR: …")`, **sin gastar intento**, y la pasada **salta ese texto y sigue con los
  demás**; `SummaryQueueOrder` pone detrás los textos cuya última unidad acabó en SERVER_ERROR (por
  `lastAttemptAt`), sin tocar `attempts`. `ServerIncompatible` → `markWaiting("SERVER_INCOMPATIBLE: …")`
  sin gastar intento y la pasada para con `QueueStop.SERVER_INCOMPATIBLE` (el trabajador **no** reintenta:
  espera a un cambio de Ajustes, al arranque o a la salida del lector). `ModelMissing` como hasta ahora,
  pero el trabajador **sí** reintenta con backoff (así un `ollama pull` posterior se nota solo).
- CONTENT_MISSING deja la fila en espera **sin tocar `lastAttemptAt`** (no hubo intento).
- `BookGeneration`: `lastAttemptReachedServer: Boolean?` se sustituye por `lastProblem: QueueProblem?`,
  `enum class QueueProblem { UNREACHABLE, SERVER_ERROR, SERVER_INCOMPATIBLE, MODEL_MISSING, NOT_SENDABLE }`,
  leído del `lastError` de la fila con el `lastAttemptAt` más reciente (NOT_SENDABLE: TOO_LONG,
  SEGMENT_MISSING, SEGMENT_CHANGED o NOTHING_TO_SUMMARIZE, que el móvil cierra sin enviar); null si esa
  fila llegó al PC y se procesó, o si no hubo intentos. Gana `chunksWithoutBody: Int` (filas CHUNK
  PENDING en CONTENT_MISSING), que **no** cuentan en `chunksPending` ni hacen `bookPending`.
  `waitingForPc` exige además `lastProblem` fuera de {MODEL_MISSING, SERVER_INCOMPATIBLE}.
- `BookQuizUnavailable` gana `SERVER_INCOMPATIBLE`, `MODEL_MISSING`, `CONTENT_MISSING` y `NOT_SENDABLE`.
  Precedencia: TEXT_MISSING, NOT_ELIGIBLE, NOTHING_READ, DISABLED, NEEDS_SETTINGS, SERVER_INCOMPATIBLE,
  MODEL_MISSING, WAITING_FOR_PC, CONTENT_MISSING, NOT_SENDABLE, NOT_SENT y NO_QUESTIONS. «Tu PC procesó lo
  leído y no quedó ninguna pregunta utilizable» es **solo** NO_QUESTIONS, cuando el último intento llegó
  al PC y se procesó. Textos (ES; EN equivalente):
  - SERVER_INCOMPATIBLE: «La dirección de Ajustes no responde como un Ollama que entienda la petición.
    Revisa la dirección, o actualiza Ollama: hace falta la 0.5 o posterior.» (+ «Abrir Ajustes»)
  - MODEL_MISSING: «Tu PC no tiene el modelo %s. En el PC: ollama pull %s, o cambia el modelo en
    Ajustes.» (+ «Abrir Ajustes»; sin «se pone al día sola»)
  - CONTENT_MISSING: «Falta el texto de este libro en el móvil (una restauración no lo trae): vuelve a
    importar el original.»
  - NOT_SENDABLE: «No se envió nada de este libro: sus trozos son demasiado largos para el modelo. Baja
    el tamaño del trozo en Ajustes y vuelve a importar el texto.»
  - En la espera, SERVER_ERROR añade «La última vez tu PC contestó con un error; se vuelve a intentar
    solo», y UNREACHABLE conserva «La última vez no se pudo conectar con tu PC».

**R2 — La pasada no se repite sin fin** (hallazgos 9 y 15). Si WorkManager para el trabajador por tiempo
(`STOP_REASON_TIMEOUT`) con una unidad en curso, esa unidad **gasta un intento**: una unidad que no cabe
en una ventana acaba FAILED tras `MAX_ATTEMPTS` en vez de repetirse siempre. `ProcessSummaryQueue` expone
la unidad en curso; el KDoc de `PASS_BUDGET` cuenta las llamadas reales de cada unidad.

**R3 — Encender no rellena libros no tocados** (hallazgos 2 y 13). `enqueueAllInPipeline` ya no crea
filas CHUNK: solo promueve capítulo y libro de los textos que están en la cola. El relleno de trozos
leídos antes solo lo hacen `enqueueRead` y `enqueueTouchedSince`, como dice el aviso.

**R4 — La identidad de un conjunto del libro incluye su texto** (hallazgo 10):
`BookQuestionMarks.versionOf(promptVersion, model, level, textId)` = `"$promptVersion/$model@$textId+book-$level"`
(con `#`, `+`, `@` y `/` del id cambiados por `_`); `levelOf` e `isBookSet` no cambian.

**R5 — Lo demás de la cola:** el transporte abre http con `Proxy.NO_PROXY` (hallazgo 16); la cita
partida con «...» se ancla en la última aparición del primer tramo antes del segundo (17);
`SummaryQueueGate` captura por emisión las excepciones que no son cancelación, registra solo el tipo y
sigue (19).

**R6 — Pantallas y textos:** `book_place_percent` es una **posición** y lo dice («vas por el %1$d %» /
«at %1$d%%»), en vez de «leído» (1 y 21); «¿Parar aquí?» promete volver a la palabra **mientras no leas
otro trozo de este libro desde la lista** (5); la tarjeta de la ficha no enseña la nota del tamaño cuando
el botón retoma uno empezado (6); el diccionario define `sitting_id` vacío como «no la abrió una tanda»
(7); el lector va al cuestionario con `launchSingleTop` y emite `OpenBookQuiz` **una sola vez** (23, 24).

**R7 — El lector:** `PresentationWindowEffects` cuenta **por ventana** (el primer `enter` guarda el modo y
esconde las barras; el último `exit` lo repone) (8); una continuación que quedó abierta sin fragmentos se
retoma en la palabra del marcador, no en la 0 (20); al encadenar, el trozo siguiente empieza en su
marcador si lo tiene (22).

## Reglas para quien implementa

- **No ejecutes Gradle** (`./gradlew`, `gradlew.bat`) ni `--stop`: compila quien integra, y dos
  Gradle sobre el mismo árbol se pisan. **No hagas commits.**
- **Toca solo los ficheros de tu tarea** (la lista de la crítica). Si necesitas un cambio en otro,
  no lo hagas: dilo en tu respuesta con el fichero y el cambio exacto.
- Identificadores en inglés; KDoc y comentarios en español, con la densidad del código de alrededor.
- **Nunca escribas secuencias `\uXXXX`** con Write o Edit: llegan como el carácter invisible. Si
  hace falta un carácter especial, escríbelo literal si se ve, o constrúyelo (`Char(0x2009)`).
- Los tests se ajustan a `docs/` y a estos contratos, no al código (`.claude/rules/tests.md`).
- Si el contrato cita una línea que no existe, busca por el nombre de la función.
