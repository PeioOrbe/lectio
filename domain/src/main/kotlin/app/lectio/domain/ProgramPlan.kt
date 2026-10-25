package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelLever
import app.lectio.engine.adaptive.LevelPresentation
import app.lectio.engine.adaptive.LevelTable
import kotlinx.coroutines.flow.first

/*
 * La sesión del programa de niveles (docs/07 §6 y §7, docs/02 §4 «Train → SessionPlan → Reader»):
 * qué texto y qué trozo toca leer en el nivel vigente, y con qué presentación.
 */

/**
 * Lo que el nivel pide del texto, en datos, para que «Entrenar» diga qué falta cuando no lo hay en
 * la biblioteca («importa un texto de entre 600 y 900 palabras») en vez de inventar uno.
 *
 * @property chunk un trozo sin leer de un texto troceado (niveles 1–5); si no, un **texto completo**:
 *   un texto cuyo cuerpo entero es un solo trozo (niveles 6–9). Las palabras y la dificultad se miden
 *   sobre ese trozo.
 * @property maxWords `null` es «sin tope»: 1.500 palabras o más.
 * @property difficultyAbove la dificultad tiene que quedar **por encima** de este valor —docs/07 §6
 *   dice «dificultad > 0,65»—, así que un texto de 0,65 justos no la cumple. `null` es cualquiera.
 */
data class TextRequirement(
    val chunk: Boolean,
    val minWords: Int,
    val maxWords: Int?,
    val difficultyAbove: Double?,
)

/** El plan de la próxima sesión del programa: un texto que cumple, o qué falta para que lo haya. */
sealed interface ProgramPlan {
    val level: LevelDefinition

    /**
     * Hay texto. Hasta la capa F —que traerá la sesión de varios bloques de docs/07 §7.1— la sesión
     * del programa es **un solo bloque en el modo 5** (fijaciones guiadas sobre página, docs/07
     * §2.3, «el más cercano a la lectura real»), con la guía del nivel.
     *
     * @property segmentId el trozo que se lee, siempre uno: el que toca de un texto troceado (niveles
     *   1–5), o el único trozo de un texto completo (6–9). El lector y el cuestionario trabajan sobre
     *   un trozo, y así el texto completo no les pide nada distinto.
     * @property chunkPosition dónde cae el trozo entre los del texto, para decirlo antes de empezar;
     *   `null` en un texto completo, que se enseña como «texto entero» y no como «trozo 1 de 1».
     * @property wordCount las palabras del trozo, que en un texto completo son las del texto.
     */
    data class Ready(
        override val level: LevelDefinition,
        val textId: String,
        val title: String,
        val genre: TextGenre,
        val segmentId: String,
        val chunkPosition: ChunkPosition?,
        val wordCount: Int,
        val mode: ReadingMode,
        val presentation: LevelPresentation,
    ) : ProgramPlan

    /** No hay ningún texto que cumpla [requirement]; se dice qué falta y no se inventa uno. */
    data class NoText(
        override val level: LevelDefinition,
        val requirement: TextRequirement,
    ) : ProgramPlan
}

/**
 * La presentación del nivel sobre el snapshot recién congelado (`PrepareReading.adjust`): la guía
 * y las palabras por fijación del nivel, que son las dos palancas de presentación de la tabla de
 * docs/07 §6. Las fijaciones por renglón siguen siendo las de las preferencias: ningún nivel las
 * fija.
 *
 * `wordsPerFixation` se congela **aunque el modo 5 no lo use**: sobre una página las zonas las
 * decide `fixationsPerLine`. Lo lee el paso de grupos de la sesión completa (fase 6, `PlanSteps`), que
 * es donde actúa la palanca de los niveles 2 y 4 (cierra G133); en los pasos sobre página se guarda
 * igual porque es la palanca del nivel, y en el modo 5 no cambia nada de lo que se ve.
 */
fun LevelPresentation.applyTo(snapshot: SessionConfigSnapshot): SessionConfigSnapshot =
    snapshot.copy(guideLevel = guideLevel, wordsPerFixation = wordsPerFixation)

/**
 * Qué toca leer en un nivel (docs/07 §6). Por defecto, en el nivel vigente del perfil.
 *
 * **El material, por nivel.** La tabla dice trozos de 400–600 palabras en el nivel 1 y «textos
 * completos» desde el 6, y `LevelPresentation` solo trae el rango de palabras: que se lea un trozo o
 * un texto completo lo decide aquí la primera palanca `TEXT_LENGTH` de la tabla, porque cada nivel
 * acumula las palancas de los anteriores. Así:
 * - **Niveles 1–5**: un trozo (`CHUNK`) sin leer entero de un texto troceado de la biblioteca, el
 *   que propone la ficha del texto (`ReadingSuggestion.continueWith`, docs/10 §70d). El tamaño del
 *   trozo es el de los ajustes (docs/10 §68d), que por defecto es el 400–600 de la tabla; no se
 *   filtra por él, porque el último trozo de un texto es casi siempre más corto y un nivel que lo
 *   saltara no terminaría nunca ningún texto.
 * - **Niveles 6 y 7**: un texto completo de 600–900 palabras; **8**: uno de 1.500 o más; **9**: uno
 *   de 1.500 o más con dificultad **por encima** de 0,65 (docs/07 §6, docs/04 §5.3).
 *
 * **Texto completo es un texto de un solo trozo.** El lector y el cuestionario trabajan sobre un
 * trozo —una sesión sin trozo no se puede medir—, así que un texto completo es uno ya troceado cuyo
 * cuerpo entero quedó en **exactamente un** trozo, y el plan pasa ese trozo. Las palabras y la
 * dificultad se miden sobre él. Un texto de dos trozos no es completo aunque sumen las palabras del
 * rango, y uno sin trozos (de la fase 1) tampoco: trocearlo aquí escribiría en la base al planificar.
 * Los textos del corpus curado tienen un trozo por texto y valen tal cual si su longitud cae en el
 * rango; uno propio lo es si al trocearlo el máximo de palabras por trozo de Ajustes era mayor que él.
 *
 * **Qué se excluye.** Los textos quitados de la biblioteca y los reservados para la línea base o la
 * prueba de transferencia (`reservedFor`, docs/06 §2.2): entrenar con uno de esos gasta lo que no se
 * puede reponer. Y los terminados: con todos sus trozos leídos, o leídos enteros en la fase 1, antes
 * de tener trozos (`readWholeBeforeChunks`), que como texto completo ya no son nuevos. Y los **trozos
 * que un experimento en curso tiene reservados y sin leer**
 * ([ExperimentRepository.reservedSegmentIds]), por lo mismo: la plaza que los espera necesita el texto
 * virgen, y entrenar con uno lo gastaría para siempre (docs/08 §3.1).
 *
 * **Preferencia.** El texto leído más recientemente sin terminar, como «Seguir leyendo» (docs/10
 * §70d), y después los no empezados, el importado más recientemente primero. En los niveles que
 * piden variedad de géneros (`requiresGenreVariety`, el 6 en adelante) va antes un texto de un
 * género que **todavía no cuente** entre las sesiones que cumplen el criterio del nivel: el 6 pide
 * dos géneros distintos y no se consigue releyendo el mismo. Si no lo hay, se propone igual uno de
 * los géneros ya contados: la sesión cuenta, y el criterio se completará con otro texto.
 *
 * **Lo que no se modela.** Las «palabras frecuentes» del nivel 1 de docs/07 §6: ningún texto lleva
 * esa medida como filtro —`rareWordRatio` describe, no elige—, y el nivel 1 lee cualquier trozo.
 *
 * **Dentro de una sesión con plan** (fase 6, [PlanTrainingSession]) el paso del nivel no es el único
 * que lee: los trozos que ya leen los otros pasos ([invoke] `reserved`) no se proponen, y el texto que
 * leen (`preferTextId`) se mira primero, porque en los niveles 1–5 el paso del nivel lee el trozo
 * siguiente de ese mismo texto (docs/07 §7.1). Sin ellos, la regla es la de siempre.
 */
class PlanProgramSession(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val profiles: ProfileRepository,
    private val table: LevelTable = LevelTable(),
    /**
     * Los experimentos, solo para descontar lo que un experimento en curso tiene reservado
     * ([reservedForExperiments]). Null es «no hay puerto que preguntar», y entonces no se descuenta nada.
     *
     * **Sigue siendo nulable y ya no tiene valor por defecto**, y las dos mitades tienen motivo. Nulable,
     * porque un test que no mide la reserva no tiene por qué montar un puerto entero para decir que no hay
     * ninguna. Sin valor por defecto, porque desde la capa C de la fase 8 hay una implementación de Room
     * (`RoomExperimentRepository`) y **el compilador es la única guarda de que se pase**: mientras esto
     * llevaba `= null`, un módulo de Hilt que no lo pasara compilaba igual y el plan de entrenamiento
     * gastaba en silencio el trozo que una plaza preregistrada esperaba (docs/08 §3.1). Ahora quien
     * construya este plan tiene que decidir, y decir `null` es decidir.
     */
    private val experiments: ExperimentRepository?,
) {
    private val library = ObserveLibrary(texts, sessions)
    private val overview = ObserveTextOverview(texts, sessions)

    /**
     * El plan del nivel [levelId], o del vigente del perfil.
     *
     * @param reserved trozos que ya leen otros pasos de la misma sesión: no se proponen. Se les suman los
     *   que un experimento en curso tiene reservados ([reservedForExperiments]), que quien llama no tiene
     *   por qué conocer. Si el que tocaría está entre ellos, se propone el siguiente sin leer ni reservar
     *   del mismo texto ([nextUnread]); un texto completo reservado no vale.
     * @param preferTextId el texto que leen esos pasos, que se mira antes que los demás.
     * @param corpusFirst detrás de [preferTextId], los textos del corpus antes que los propios
     *   (`UserPreferences.trainingCorpusFirst`, G934); sin él, ningún orden por origen, el de siempre.
     */
    suspend operator fun invoke(
        levelId: Int? = null,
        reserved: Set<String> = emptySet(),
        preferTextId: String? = null,
        corpusFirst: Boolean = false,
    ): ProgramPlan {
        val id = levelId ?: profiles.get(SessionLifecycle.LOCAL_PROFILE)?.currentLevel
            ?: error("el perfil ${SessionLifecycle.LOCAL_PROFILE} no tiene fila: la base no se sembró (docs/03 §2.8)")
        val level = table[id]
        val requirement = requirementOf(level)
        val counted = if (level.presentation.requiresGenreVariety) genresCounting(level) else emptySet()
        val candidates = library().first()
            .filter { it.text.trainable && !it.finished }
            .sortedWith(
                compareBy<LibraryEntry> { it.text.id != preferTextId }
                    .thenBy { corpusFirst && it.text.source != TextSource.CURATED }
                    .then(libraryPreference(counted)),
            )
        // Los de los otros pasos de la sesión y los de un experimento en curso, juntos y en un solo
        // sitio: los dos son «un trozo que otro va a leer», y los dos caminos de abajo —el trozo y el
        // texto completo— ya saben descontarlos. Separarlos daría dos reglas que pueden discrepar.
        val busy = reserved + reservedForExperiments()
        return when {
            requirement.chunk -> chunkPlan(level, requirement, candidates, busy)
            else -> wholePlan(level, requirement, candidates, busy)
        }
    }

    /**
     * Los trozos que un experimento en curso tiene reservados y sin leer, o ninguno si no hay puerto que
     * preguntar ([experiments]). No se filtra por experimento cerrado ni por plaza cumplida: eso ya lo
     * decide el puerto, que devuelve solo la reserva viva (docs/08 §3.1).
     *
     * **Es público porque este no es el único plan que elige texto para entrenar.** En los niveles 1–5 la
     * sesión completa reparte sus pasos de lectura **antes** de llamar aquí
     * ([PlanTrainingSession], `othersFirst`), así que si la reserva solo se descontara dentro de esta
     * clase el par de la completa podría gastar justo el trozo que una plaza espera, y la plaza no tiene
     * forma de enterarse. Lo encontró la revisión de la capa B. El plan de entrenamiento llama aquí en vez
     * de pedir el puerto por su cuenta: así la regla —qué cuenta como reservado— sigue teniendo un solo
     * dueño, y quien inyecta el puerto lo inyecta una vez.
     */
    suspend fun reservedForExperiments(): Set<String> = experiments?.reservedSegmentIds()?.toSet().orEmpty()

    /**
     * Trozo o texto completo, y el rango del nivel. Es texto completo desde la primera palanca
     * `TEXT_LENGTH` de la tabla, incluida: los niveles siguientes la heredan (docs/07 §6).
     */
    fun requirementOf(level: LevelDefinition): TextRequirement = TextRequirement(
        chunk = table.levels.none { it.id <= level.id && it.lever == LevelLever.TEXT_LENGTH },
        minWords = level.presentation.chunkWordsMin,
        maxWords = level.presentation.chunkWordsMax,
        difficultyAbove = level.presentation.minDifficulty,
    )

    /**
     * Los géneros de las sesiones que ya cumplen el criterio del nivel: los mismos que cuenta
     * `LevelVerdict.distinctGenres`, del texto del paso que cuenta para el nivel ([countsForLevelIn]).
     */
    private suspend fun genresCounting(level: LevelDefinition): Set<TextGenre> {
        val threshold = level.criterion?.minComprehensionRaw ?: return emptySet()
        return sessions.levelStepsOf(level.id)
            .filter { it.counts && requireNotNull(it.step.comprehension) >= threshold }
            .mapNotNull { it.step.textGenre }
            .toSet()
    }

    private suspend fun chunkPlan(
        level: LevelDefinition,
        requirement: TextRequirement,
        candidates: List<LibraryEntry>,
        reserved: Set<String>,
    ): ProgramPlan {
        for (entry in candidates) {
            val (text, chunk) = nextChunk(entry, reserved) ?: continue
            return ProgramPlan.Ready(
                level = level,
                textId = entry.text.id,
                title = entry.text.title,
                genre = entry.text.genre,
                segmentId = chunk.segment.id,
                chunkPosition = ChunkPosition(chunk.position, text.chunkCount, chunk.segment.label),
                wordCount = chunk.segment.wordCount,
                mode = PROGRAM_MODE,
                presentation = level.presentation,
            )
        }
        return ProgramPlan.NoText(level, requirement)
    }

    /**
     * La ficha de [entry] y el trozo que propone sin los de [reserved] ([nextUnread]); null sin trozos
     * (un texto de la fase 1) o sin trozo que proponer (terminado, o con lo que queda ya reservado).
     */
    private suspend fun nextChunk(
        entry: LibraryEntry,
        reserved: Set<String>,
    ): Pair<TextOverview, ChunkEntry>? {
        if (entry.chunkCount == 0) return null
        return overview(entry.text.id).first()?.let { text -> text.nextUnread(reserved)?.let { text to it } }
    }

    /**
     * El primer texto completo que cumple: de exactamente un trozo, sin leer entero en la fase 1, y
     * con las palabras y la dificultad de ese trozo en el rango. Un trozo empezado y sin terminar se
     * vuelve a proponer, como en «Seguir leyendo»: no está terminado.
     */
    private suspend fun wholePlan(
        level: LevelDefinition,
        requirement: TextRequirement,
        candidates: List<LibraryEntry>,
        reserved: Set<String>,
    ): ProgramPlan {
        val (entry, only) = candidates
            .filter { it.chunkCount == 1 && !it.readWholeBeforeChunks }
            .firstNotNullOfOrNull { entry ->
                onlyChunkOf(entry)?.takeIf { it.id !in reserved && it.fits(requirement) }?.let { entry to it }
            }
            ?: return ProgramPlan.NoText(level, requirement)
        return ProgramPlan.Ready(
            level = level,
            textId = entry.text.id,
            title = entry.text.title,
            genre = entry.text.genre,
            segmentId = only.id,
            chunkPosition = null,
            wordCount = only.wordCount,
            mode = PROGRAM_MODE,
            presentation = level.presentation,
        )
    }

    /** El único trozo de [entry]; null si tiene otro número de trozos, aunque la biblioteca contara uno. */
    private suspend fun onlyChunkOf(entry: LibraryEntry): TextSegmentRecord? =
        texts.segments(entry.text.id, SegmentKind.CHUNK).singleOrNull()

    /** El rango del nivel sobre el único trozo; la dificultad, estrictamente por encima (docs/07 §6). */
    private fun TextSegmentRecord.fits(requirement: TextRequirement): Boolean = wordCount >= requirement.minWords &&
        (requirement.maxWords == null || wordCount <= requirement.maxWords) &&
        (requirement.difficultyAbove == null || difficultyScore > requirement.difficultyAbove)

    companion object {
        /** Un solo bloque en el modo 5 hasta la capa F (docs/07 §2.3 y §7.1). */
        val PROGRAM_MODE: ReadingMode = ReadingMode.GUIDED_FIXATIONS
    }
}

/**
 * Con qué se puede entrenar: lo que no está reservado para una medida que no se puede repetir (la
 * línea base y la prueba de transferencia, docs/06 §2.2). Lo miran el paso del nivel y los demás pasos
 * de una sesión con plan.
 */
internal val TextRecord.trainable: Boolean
    get() = reservedFor != CorpusReservation.BASELINE.name && reservedFor != CorpusReservation.TRANSFER.name

/**
 * El orden en que el programa mira los textos: primero los géneros que aún no cuentan ([counted],
 * vacío fuera de los niveles con variedad), después los empezados por lectura más reciente —«Seguir
 * leyendo», docs/10 §70d—, después los nuevos, el importado más recientemente primero.
 */
internal fun libraryPreference(counted: Set<TextGenre> = emptySet()): Comparator<LibraryEntry> =
    compareBy<LibraryEntry> { it.text.genre in counted }
        .thenBy { it.lastReadAt == null }
        .thenByDescending { it.lastReadAt ?: it.text.importedAt }
        .thenBy { it.text.title }
        .thenBy { it.text.id }
