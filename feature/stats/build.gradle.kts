// Estadísticas básicas (docs/08 §8, fase 3). El dashboard con la curva WPM × comprensión de
// docs/07 §8.1–8.3 es de la fase 7: aquí solo está lo que hace falta para ver lo que ya se mide.
//
// Es la pantalla donde más fácil sería incumplir la regla 2 de CLAUDE.md, porque una lista de
// sesiones invita a enseñar una columna de WPM. No hay tal columna: cada sesión enseña sus tres
// números o dice «sin medir».

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.stats"
}
