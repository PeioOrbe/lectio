package app.lectio.data.sessions

import app.lectio.core.database.dao.SessionDao
import app.lectio.domain.ComfortHistory
import app.lectio.domain.ComfortPaceSample

/**
 * Lo leído en páginas de un libro, para su ritmo (fase 11, G608), sobre `SessionDao.recentComfortReadingOf`: los
 * fragmentos [app.lectio.core.model.ReadingMode.COMFORT] más recientes del texto, **el último primero**, de cualquier
 * sesión —también de la que sigue abierta—. Una traducción sin criterio propio: qué fragmentos valen para estimar
 * «aprox. N min de capítulo» lo decide `ComfortPace` en `:domain`, y nunca sale de aquí un WPM (CLAUDE.md, regla 2).
 *
 * Un [ComfortHistory.recent] con `limit` 0 o negativo no da nada: en SQLite un `LIMIT` negativo es «sin límite», y
 * pedir ningún fragmento no puede devolverlos todos.
 *
 * No lleva `@Inject`: lo provee `ComfortDataModule`, como el resto de repositorios de este módulo.
 */
class RoomComfortHistory(private val sessions: SessionDao) : ComfortHistory {
    override suspend fun recent(
        textId: String,
        limit: Int,
    ): List<ComfortPaceSample> = if (limit <= 0) {
        emptyList()
    } else {
        sessions.recentComfortReadingOf(textId, limit).map {
            ComfortPaceSample(words = it.wordsPresented, activeMillis = it.activeMillis)
        }
    }
}
