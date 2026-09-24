package app.lectio.domain

import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.asPaged

/*
 * Qué modo es una lectura según lo que congeló (docs/07 §2), en un solo sitio para el lector y para el
 * plan de la sesión: si el plan dijera un modo y el lector presentara otro, el paso se guardaría con un
 * modo que no se vio, y el adaptativo lo contaría en el bucket equivocado (docs/fase-6-diseno.md §5).
 */

/**
 * El modo en que el lector presenta una lectura con esta configuración: sobre la página con zonas
 * ([paged]), el modo 5; con más de una palabra por fijación, grupos (modo 4), lleve ORP o no; si no,
 * palabra a palabra, con ORP (modo 3) o sin él (modo 2).
 *
 * Con grupos es el modo 4 aunque lleve ORP: si una lectura de grupos se guardara como RSVP, la fase 8 no
 * podría separar las dos condiciones del experimento D; que lleve ORP ya lo dice el snapshot. Y con una
 * sola palabra por fijación **no hay grupos** ([groupsWords]): el paso de grupos de la sesión completa en
 * el nivel 1, que es de una palabra, se presenta y se guarda palabra a palabra.
 */
fun SessionConfigSnapshot.readerMode(paged: Boolean): ReadingMode = when {
    paged -> ReadingMode.GUIDED_FIXATIONS
    groupsWords -> ReadingMode.CHUNKED
    orpEnabled -> ReadingMode.RSVP_ORP
    else -> ReadingMode.RSVP
}

/** Las columnas de la página del modo 1: una, o dos estrechas (docs/10 §119c). */
object ConventionalColumns {
    const val ONE = 1
    const val TWO = 2

    /** Lo que se pide, dentro de lo que el modo 1 sabe maquetar. */
    fun of(requested: Int): Int = requested.coerceIn(ONE, TWO)
}

/**
 * Si la sesión es el **texto continuo en columnas** (docs/10 §119c): el modo 1 en más de una columna.
 * Se guarda con el modo 1 y lo único que la separa de la condición de control es su configuración
 * congelada ([conventionalPage] con `columns`), así que quien la trate aparte la reconoce aquí. Solo el
 * modo 1 maqueta columnas: el `columnCount` que otro modo congele de los ajustes no dice nada.
 */
val SessionRecord.readsInColumns: Boolean
    get() = readsInColumns(mode, config)

/**
 * Lo mismo de un **paso** de lectura (`session_step`): la misma condición, mirada en lo que congeló el
 * paso. Los dos la necesitan y por eso la regla está una sola vez: la sesión, para no alimentar la curva
 * con ella ([feedsCurve]); el paso, para que lo que se agrega por modo no la promedie con la condición de
 * control (las estadísticas de docs/07 §8). Un paso que no lee no lee en columnas, y lo dice su modo.
 */
val SessionStepRecord.readsInColumns: Boolean
    get() = readsInColumns(mode, config)

private fun readsInColumns(
    mode: ReadingMode,
    config: SessionConfigSnapshot,
): Boolean = mode == ReadingMode.CONVENTIONAL && config.columnCount > ConventionalColumns.ONE

/**
 * La configuración congelada de una lectura del modo 1 (docs/07 §2.4): lo que el modo **aplica**, no lo
 * que digan los ajustes. Una fijación por renglón y una palabra por fijación siempre; guía 0 sin
 * marcapasos y el renglón resaltado con él (docs/10 §55b); el marcapasos a [pacerWpm], o ninguno; la
 * página del modo 5 ([asPaged]), y [columns] columnas —dos estrechas para el texto continuo en columnas
 * (docs/10 §119c), una para lo demás—. Congelar el nivel de guía del usuario diría «guía 3» de una sesión
 * que no la tuvo. Así el modo 1 es, en sus datos, el modo 5 con una fijación por renglón y guía 0.
 *
 * La usa la lectura libre del modo 1 y la tiene que usar quien planifique un paso del modo 1 (la línea
 * base): el lector presenta el paso con lo que el plan congeló, tal cual.
 */
fun SessionConfigSnapshot.conventionalPage(
    pacerWpm: Int?,
    columns: Int = ConventionalColumns.ONE,
): SessionConfigSnapshot = copy(
    wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
    fixationsPerLine = FixationLimits.MIN_FIXATIONS_PER_LINE,
    guideLevel = if (pacerWpm != null) GuideLevel.ZONE.level else GuideLevel.NONE.level,
    pacerEnabled = pacerWpm != null,
    pacerWpm = pacerWpm,
    columnCount = ConventionalColumns.of(columns),
).asPaged()
