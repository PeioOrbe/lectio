package app.lectio.engine.adaptive

import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.SessionConfigSnapshot

/** La palanca que se propone mover en vez del WPM (docs/04 §6.5, punto 2). */
enum class Lever {
    WORDS_PER_FIXATION,
    GUIDE_LEVEL,
}

/**
 * Qué hacer con una meseta (docs/04 §6.5): no insistir con más de lo mismo. Son datos, en el orden
 * del documento; la interfaz les pone las palabras.
 */
sealed interface PlateauAdvice {
    /** Una sesión de sondeo al 115 % de la velocidad sostenible, para ver si el techo se movió. */
    data object Probe : PlateauAdvice

    /** Subir palabras por fijación o bajar la guía, en lugar de subir WPM. */
    data class ChangeLever(
        val lever: Lever,
        val from: Int,
        val to: Int,
    ) : PlateauAdvice

    /** Las mesetas de un género son frecuentes: entrenar en otro y volver. */
    data object ChangeGenre : PlateauAdvice

    /** Si además la fatiga sube: dos días sin entrenar. */
    data object Rest : PlateauAdvice

    companion object {
        /**
         * Los consejos que tocan, en el orden de §6.5. [probeDue] lo decide el contador; la
         * palanca se lee del snapshot: primero palabras por fijación hasta las tres del nivel 4
         * (docs/07 §6), después la guía hasta cero; [fatigueRising] añade el descanso.
         */
        fun of(
            probeDue: Boolean,
            snapshot: SessionConfigSnapshot,
            fatigueRising: Boolean,
        ): List<PlateauAdvice> = buildList {
            if (probeDue) add(Probe)
            leverFor(snapshot)?.let(::add)
            add(ChangeGenre)
            if (fatigueRising) add(Rest)
        }

        private fun leverFor(snapshot: SessionConfigSnapshot): ChangeLever? = when {
            snapshot.wordsPerFixation < MAX_WORDS_FOR_LEVER ->
                ChangeLever(Lever.WORDS_PER_FIXATION, snapshot.wordsPerFixation, snapshot.wordsPerFixation + 1)
            snapshot.guideLevel > GuideLevel.MIN_LEVEL ->
                ChangeLever(Lever.GUIDE_LEVEL, snapshot.guideLevel, snapshot.guideLevel - 1)
            else -> null
        }

        /**
         * Hasta tres palabras por fijación, que es donde llega el programa (docs/07 §6, nivel 4):
         * el tope del modelo es 6 (docs/10 §52b), pero eso es el modo libre. Se comprueba contra él
         * para que el programa no pida más de lo que el lector admite.
         */
        private val MAX_WORDS_FOR_LEVER = minOf(3, FixationLimits.MAX_WORDS_PER_FIXATION)
    }
}
