package app.lectio.feature.strength

/*
 * «Todas las sesiones» (fase 12, capa E, G825; contrato de la capa E §5): la lista entera, de la más nueva a la más
 * vieja, con las mismas filas que las últimas de Fuerza —cuándo, lo que duró el vídeo con su registro y dónde está la
 * grabación— y cada una lleva a su registro. Como en Fuerza, **ninguna fila es un resultado** (CLAUDE.md regla 2): las
 * series, las reps y las cargas están en el registro, cada una con su origen.
 */

/** @property sessions todas, como las dice la lista de Fuerza ([StrengthMapping.recent]). */
data class SessionsUiState(val sessions: RecentSessions = RecentSessions.Loading)

sealed interface SessionsIntent {
    data object Back : SessionsIntent

    /** Una fila: su registro. Navegación. */
    data class Open(val sessionId: String) : SessionsIntent
}
