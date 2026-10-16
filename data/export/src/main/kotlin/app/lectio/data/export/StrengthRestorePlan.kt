package app.lectio.data.export

/**
 * Qué entra de la fuerza al restaurar (docs/03 §7). Lo llama [RestorePlan.of]; quien escribe es `:data:strength`
 * (`StrengthBackup.write`), con `IGNORE` como todo lo demás: **una restauración no es una fusión**, y lo que ya
 * está se queda.
 *
 * **Todo lo de una sesión entra con ella, y solo con ella** (docs/09 G714, G724). Una sesión que ya está aquí
 * conserva **su** pasada: sus series, sus reps y sus dudas. Las de la copia para esa sesión no se escriben, y no por
 * prudencia sino porque no caben: cada pasada da ids de serie nuevos a la misma sesión, así que la serie 0 de la copia
 * chocaría con el índice único (`sessionId`, `orderIndex`) de la de aquí —`IGNORE` la saltaría— y sus reps quedarían
 * colgando de una serie que no se escribió, que es una clave ajena rota: `OR IGNORE` no cubre las claves ajenas, la
 * inserción lanzaría y se caería la restauración entera. Esas filas se cuentan como **ya presentes**
 * ([alreadyPresent]), no como huérfanas: no se ha perdido nada, su sesión está aquí con lo suyo.
 *
 * Las que cuelgan de una sesión que no está ni en la copia ni aquí sí son **huérfanas** ([orphans]): no tienen dónde
 * colgar. Las sesiones de la copia se planean todas —las que ya estaban las salta el `IGNORE` y salen como saltadas
 * en el informe, como las de la lectura— y los pesos corporales entran enteros: no cuelgan de nada.
 *
 * Lo que este plan **no** hace, dicho para que nadie lo busque aquí: una sesión que ya está no se pone al día con la
 * copia aunque la copia sea más nueva —definitiva allí y provisional aquí, una duda contestada allí y no aquí—. Es la
 * regla general de la restauración, y el informe lo dice con las ya presentes (G724).
 */
internal object StrengthRestorePlan {
    data class Planned(
        val write: StrengthExport,
        /** Por tabla de [StrengthTables], solo las que tienen alguna. */
        val orphans: Map<String, Int>,
        /** Por tabla de [StrengthTables], solo las que tienen alguna. */
        val alreadyPresent: Map<String, Int>,
    )

    fun of(
        backup: StrengthExport,
        existingSessionIds: Set<String>,
    ): Planned {
        val backupSessionIds = backup.sessions.map { it.id }.toSet()
        // Las que entran de verdad: las de la copia que no están aquí. Solo de ellas cuelga algo.
        val enteringSessionIds = backupSessionIds - existingSessionIds

        val (sets, setsOfPresent, orphanSets) =
            split(backup.sets, enteringSessionIds, existingSessionIds) { it.sessionId }
        val keptSetIds = sets.map { it.id }.toSet()
        // Una rep va con su serie: con la escrita, entra; con la de una sesión que ya está, ya presente; si no,
        // huérfana.
        val setsOfPresentIds = setsOfPresent.map { it.id }.toSet()
        val (reps, repsOfPresent, orphanReps) = split(backup.reps, keptSetIds, setsOfPresentIds) { it.setId }
        val (doubts, doubtsOfPresent, orphanDoubts) =
            split(backup.doubts, enteringSessionIds, existingSessionIds) { it.sessionId }

        return Planned(
            write = StrengthExport(
                sessions = backup.sessions,
                sets = sets,
                reps = reps,
                doubts = doubts,
                bodyWeights = backup.bodyWeights,
            ),
            orphans = mapOf(
                StrengthTables.SETS to orphanSets.size,
                StrengthTables.REPS to orphanReps.size,
                StrengthTables.DOUBTS to orphanDoubts.size,
            ).filterValues { it > 0 },
            alreadyPresent = mapOf(
                StrengthTables.SETS to setsOfPresent.size,
                StrengthTables.REPS to repsOfPresent.size,
                StrengthTables.DOUBTS to doubtsOfPresent.size,
            ).filterValues { it > 0 },
        )
    }

    /** Reparte [rows] por su padre: entra, ya está aquí con lo suyo, o no tiene padre. */
    private fun <T> split(
        rows: List<T>,
        entering: Set<String>,
        present: Set<String>,
        parentOf: (T) -> String,
    ): Triple<List<T>, List<T>, List<T>> {
        val (kept, rest) = rows.partition { parentOf(it) in entering }
        val (ofPresent, orphans) = rest.partition { parentOf(it) in present }
        return Triple(kept, ofPresent, orphans)
    }
}
