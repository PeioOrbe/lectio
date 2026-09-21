package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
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
 * @property chunk un trozo sin leer de un texto troceado (niveles 1–5); si no, un texto entero.
 * @property maxWords `null` es «sin tope»: 1.500 palabras o más.
 * @property minDifficulty `null` es cualquiera.
 */
data class TextRequirement(
    val chunk: Boolean,
    val minWords: Int,
    val maxWords: Int?,
    val minDifficulty: Double?,
)

/** El plan de la próxima sesión del programa: un texto que cumple, o qué falta para que lo haya. */
sealed interface ProgramPlan {
    val level: LevelDefinition

    /**
     * Hay texto. Hasta la capa F —que traerá la sesión de varios bloques de docs/07 §7.1— la sesión
     * del programa es **un solo bloque en el modo 5** (fijaciones guiadas sobre página, docs/07
     * §2.3, «el más cercano a la lectura real»), con la guía del nivel.
     *
     * @property segmentId el trozo (niveles 1–5); `null` en el texto entero (6–9), que se lee como
     *   se leían los textos de la fase 1.
     * @property chunkPosition dónde cae el trozo entre los del texto, para decirlo antes de empezar.
     * @property wordCount las palabras de lo que se va a leer: del trozo o del texto entero.
     */
    data class Ready(
        override val level: LevelDefinition,
        val textId: String,
        val title: String,
        val genre: TextGenre,
        val segmentId: String?,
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
 * decide `fixationsPerLine`, y el bloque de grupos que lo leerá es de la capa F. Se guarda igual
 * porque es la palanca del nivel, y una sesión del nivel 4 tiene que poder decir «tres palabras
 * por fijación» cuando la fase 8 separe los niveles; en el modo 5 no cambia nada de lo que se ve.
 */
fun LevelPresentation.applyTo(snapshot: SessionConfigSnapshot): SessionConfigSnapshot =
    snapshot.copy(guideLevel = guideLevel, wordsPerFixation = wordsPerFixation)

/**
 * Qué toca leer en un nivel (docs/07 §6). Por defecto, en el nivel vigente del perfil.
 *
 * **El material, por nivel.** La tabla dice trozos de 400–600 palabras en el nivel 1 y «textos
 * completos» desde el 6, y `LevelPresentation` solo trae el rango de palabras: que se lea un trozo o
 * el texto entero lo decide aquí la primera palanca `TEXT_LENGTH` de la tabla, porque cada nivel
 * acumula las palancas de los anteriores. Así:
 * - **Niveles 1–5**: un trozo (`CHUNK`) sin leer entero de un texto troceado de la biblioteca, el
 *   que propone la ficha del texto (`ReadingSuggestion.continueWith`, docs/10 §70d). El tamaño del
 *   trozo es el de los ajustes (docs/10 §68d), que por defecto es el 400–600 de la tabla; no se
 *   filtra por él, porque el último trozo de un texto es casi siempre más corto y un nivel que lo
 *   saltara no terminaría nunca ningún texto.
 * - **Niveles 6 y 7**: un texto entero de 600–900 palabras; **8**: uno de 1.500 o más; **9**: uno de
 *   1.500 o más con dificultad ≥ 0,65 (`minDifficulty`, docs/04 §5.3). Se lee sin trozo, como los
 *   textos de la fase 1.
 *
 * **Qué se excluye.** Los textos quitados de la biblioteca y los reservados para la línea base o la
 * prueba de transferencia (`reservedFor`, docs/06 §2.2): entrenar con uno de esos gasta lo que no se
 * puede reponer. Y los terminados: por trozos (todos leídos) o entero (una sesión completa sin trozo).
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
 */
class PlanProgramSession(
    texts: TextRepository,
    private val sessions: SessionRepository,
    private val profiles: ProfileRepository,
    private val table: LevelTable = LevelTable(),
) {
    private val library = ObserveLibrary(texts, sessions)
    private val overview = ObserveTextOverview(texts, sessions)

    suspend operator fun invoke(levelId: Int? = null): ProgramPlan {
        val id = levelId ?: profiles.get(SessionLifecycle.LOCAL_PROFILE)?.currentLevel
            ?: error("el perfil ${SessionLifecycle.LOCAL_PROFILE} no tiene fila: la base no se sembró (docs/03 §2.8)")
        val level = table[id]
        val requirement = requirementOf(level)
        val counted = if (level.presentation.requiresGenreVariety) genresCounting(level) else emptySet()
        val candidates = library().first()
            .filter { it.text.trainable && !it.finished }
            .sortedWith(preference(counted))
        return when {
            requirement.chunk -> chunkPlan(level, requirement, candidates)
            else -> wholePlan(level, requirement, candidates)
        }
    }

    /**
     * Trozo o texto entero, y el rango del nivel. Es texto entero desde la primera palanca
     * `TEXT_LENGTH` de la tabla, incluida: los niveles siguientes la heredan (docs/07 §6).
     */
    fun requirementOf(level: LevelDefinition): TextRequirement = TextRequirement(
        chunk = table.levels.none { it.id <= level.id && it.lever == LevelLever.TEXT_LENGTH },
        minWords = level.presentation.chunkWordsMin,
        maxWords = level.presentation.chunkWordsMax,
        minDifficulty = level.presentation.minDifficulty,
    )

    /**
     * Los géneros de las sesiones que ya cumplen el criterio del nivel: los mismos que cuenta
     * `LevelVerdict.distinctGenres`.
     */
    private suspend fun genresCounting(level: LevelDefinition): Set<TextGenre> {
        val threshold = level.criterion?.minComprehensionRaw ?: return emptySet()
        return sessions.ofLevel(level.id)
            .filter { it.countsForLevel && requireNotNull(it.comprehension) >= threshold }
            .map { it.textGenre }
            .toSet()
    }

    private suspend fun chunkPlan(
        level: LevelDefinition,
        requirement: TextRequirement,
        candidates: List<LibraryEntry>,
    ): ProgramPlan {
        for (entry in candidates) {
            val (text, chunk) = nextChunk(entry) ?: continue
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
     * La ficha de [entry] y el trozo que propone; null sin trozos (un texto de la fase 1) o sin
     * trozo que proponer (terminado).
     */
    private suspend fun nextChunk(entry: LibraryEntry): Pair<TextOverview, ChunkEntry>? {
        if (entry.chunkCount == 0) return null
        return overview(entry.text.id).first()?.let { text -> text.suggestion.continueWith?.let { text to it } }
    }

    private fun wholePlan(
        level: LevelDefinition,
        requirement: TextRequirement,
        candidates: List<LibraryEntry>,
    ): ProgramPlan {
        val entry = candidates.firstOrNull { !it.readWholeBeforeChunks && it.text.fits(requirement) }
            ?: return ProgramPlan.NoText(level, requirement)
        return ProgramPlan.Ready(
            level = level,
            textId = entry.text.id,
            title = entry.text.title,
            genre = entry.text.genre,
            segmentId = null,
            chunkPosition = null,
            wordCount = entry.text.wordCount,
            mode = PROGRAM_MODE,
            presentation = level.presentation,
        )
    }

    private fun TextRecord.fits(requirement: TextRequirement): Boolean = wordCount >= requirement.minWords &&
        (requirement.maxWords == null || wordCount <= requirement.maxWords) &&
        (requirement.minDifficulty == null || difficultyScore >= requirement.minDifficulty)

    /** Con qué se puede entrenar: lo que no está reservado para una medida que no se puede repetir. */
    private val TextRecord.trainable: Boolean
        get() = reservedFor != CorpusReservation.BASELINE.name && reservedFor != CorpusReservation.TRANSFER.name

    /** Primero los géneros que aún no cuentan, después los empezados por lectura más reciente, después los nuevos. */
    private fun preference(counted: Set<TextGenre>): Comparator<LibraryEntry> =
        compareBy<LibraryEntry> { it.text.genre in counted }
            .thenBy { it.lastReadAt == null }
            .thenByDescending { it.lastReadAt ?: it.text.importedAt }
            .thenBy { it.text.title }
            .thenBy { it.text.id }

    companion object {
        /** Un solo bloque en el modo 5 hasta la capa F (docs/07 §2.3 y §7.1). */
        val PROGRAM_MODE: ReadingMode = ReadingMode.GUIDED_FIXATIONS
    }
}
