package app.lectio.domain

import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import kotlinx.coroutines.flow.first

/**
 * Todo lo que el lector necesita para presentar un texto: el texto, sus tokens y la
 * configuración ya congelada. La disposición de ítems y el plan se construyen en la pantalla,
 * después de medir qué palabras caben (docs/04 §3.2): no dependen de nada más.
 */
class ReadingMaterial(
    val text: TextRecord,
    val content: String,
    val tokens: List<Token>,
    val snapshot: SessionConfigSnapshot,
    /** Los ajustes vigentes al preparar, para lo que no se congela: WPM inicial, paso, límites. */
    val preferences: UserPreferences,
) {
    val sentenceIndices: IntArray = OrpResolver.sentenceIndices(tokens)
    val sentenceCount: Int = if (tokens.isEmpty()) 0 else sentenceIndices.last() + 1
}

/**
 * Prepara la lectura de un texto: lo tokeniza con el perfil de lengua y congela los ajustes en
 * un snapshot (docs/03 §2.3). Si la estrategia ORP es A/B, sortea la semilla de la alternancia
 * y la deja en el snapshot: es lo que permite reconstruir el reparto dos años después (el
 * sorteo es del motor y no depende de la versión de Kotlin). Una sesión que se retoma pasa su
 * snapshot [frozen] y no se congela nada nuevo: lo que se presenta es lo que la sesión guarda.
 */
class PrepareReading(
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val seeds: SeedSource,
) {
    suspend operator fun invoke(
        textId: String,
        frozen: SessionConfigSnapshot? = null,
    ): ReadingMaterial {
        val text = requireNotNull(texts.get(textId)) { "no existe el texto $textId" }
        val content = texts.content(textId)
        // coherentes también aquí: el lector compara con lo coherente, y un fichero de ajustes viejo
        // que no lo fuera haría reabrir la sesión (G12) cada vez que la app vuelve al primer plano
        val prefs = settings.preferences.first().coherent()
        val snapshot = frozen ?: run {
            val seed = if (usesAbStrategy(prefs.orpEnabled, prefs.orpStrategyId)) seeds.nextSeed() else null
            SessionConfigSnapshot.of(prefs, lexiconId = profile.lexicon.id, orpAbSeed = seed)
        }
        return ReadingMaterial(
            text = text,
            content = content,
            tokens = Tokenizer(profile).tokenize(content),
            snapshot = snapshot,
            preferences = prefs,
        )
    }

    /**
     * El material del bloque de calibración (docs/08 §7): el texto fijo de [CalibrationText] con
     * los ajustes vigentes forzados a lo que la medición necesita: modo constante, sin ORP, tema
     * oscuro (donde la marca blanca contrasta) y 400 WPM. No hay sesión que congelar, pero el
     * snapshot se construye igual porque el lector lo lee.
     */
    suspend fun calibration(): ReadingMaterial {
        val prefs = settings.preferences.first().coherent().copy(
            timingMode = TimingModeId.CONSTANT,
            orpEnabled = false,
            readerTheme = ReaderTheme.DARK,
            defaultWpm = CalibrationText.WPM,
        )
        val content = CalibrationText.CONTENT
        return ReadingMaterial(
            text = CalibrationText.record(),
            content = content,
            tokens = Tokenizer(profile).tokenize(content),
            snapshot = SessionConfigSnapshot.of(prefs, lexiconId = profile.lexicon.id, orpAbSeed = null),
            preferences = prefs,
        )
    }
}
