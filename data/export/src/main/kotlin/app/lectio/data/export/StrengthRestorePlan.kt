package app.lectio.data.export

/**
 * Qué entra de la fuerza al restaurar (docs/03 §7). Lo llama [RestorePlan.of]; quien escribe es `:data:strength`
 * (`StrengthBackup.write`), con `IGNORE` como todo lo demás: **una restauración no es una fusión**, y lo que ya
 * está se queda.
 *
 * **Todo lo de una sesión entra con ella, y solo con ella** (docs/09 G771, G781). Una sesión que ya está aquí
 * conserva **su** versión: sus series, sus reps y sus dudas. De la copia para esa sesión no se escribe **nada**,
 * tampoco lo que aquí falta. Las series y las reps no cabrían: cada pasada da ids de serie nuevos a la misma sesión,
 * así que la serie 0 de la copia chocaría con el índice único (`sessionId`, `orderIndex`) de la de aquí —`IGNORE` la
 * saltaría— y sus reps quedarían colgando de una serie que no se escribió, que es una clave ajena rota: `OR IGNORE`
 * no cubre las claves ajenas, la inserción lanzaría y se caería la restauración entera. Y las dudas, que sí cabrían,
 * mezclarían dos versiones de la misma sesión —una corrección de la copia sobre una serie que aquí es otra—, que es
 * elegir entre dos historiales, y eso no lo hace una restauración.
 *
 * **Lo que sí se hace es contarlo como es, fila a fila por su clave** ([StrengthKeys]), y no por su sesión:
 * - lo de la copia que **también está aquí** es **ya presente** ([Planned.alreadyPresent]): no se ha perdido nada;
 * - lo que **no está aquí** —una respuesta o una corrección que esta base no tiene, otra pasada del análisis— **no se
 *   escribe y se cuenta aparte** ([Planned.notApplied], con cuántas sesiones), porque de eso «ya estaba» sería falso.
 *   No dice cuál de las dos versiones es la más nueva, porque no lo sabe: puede ser la de aquí la que tiene la pasada
 *   definitiva y la copia la vieja.
 *
 * Una fila con la misma clave y otro contenido —una duda contestada en la copia y pendiente aquí, una serie corregida
 * allí y no aquí— es «ya presente»: por su clave lo está, y la de aquí no se toca.
 *
 * Las que cuelgan de una sesión que no está ni en la copia ni aquí son **huérfanas** ([Planned.orphans]): no tienen
 * dónde colgar. Las sesiones de la copia se planean todas —las que ya estaban las salta el `IGNORE` y salen como
 * saltadas en el informe, como las de la lectura— y los pesos corporales entran enteros: no cuelgan de nada.
 */
internal object StrengthRestorePlan {
    data class Planned(
        val write: StrengthExport,
        /** Por tabla de [StrengthTables], solo las que tienen alguna. */
        val orphans: Map<String, Int>,
        /**
         * Las de una sesión que ya está y que también están aquí, por tabla de [StrengthTables]; solo las que tienen
         * alguna.
         */
        val alreadyPresent: Map<String, Int>,
        /**
         * Las de una sesión que ya está y que **no** están aquí, por tabla de [StrengthTables]; solo las que tienen
         * alguna. No se escriben: de una sesión que ya está se queda la versión de aquí.
         */
        val notApplied: Map<String, Int>,
        /** Cuántas sesiones que ya estaban traían en la copia alguna fila de [notApplied]. */
        val notAppliedSessions: Int,
    )

    fun of(
        backup: StrengthExport,
        existing: StrengthKeys,
    ): Planned {
        val backupSessionIds = backup.sessions.map { it.id }.toSet()
        // Las que entran de verdad: las de la copia que no están aquí. Solo de ellas cuelga algo.
        val enteringSessionIds = backupSessionIds - existing.sessionIds

        val (sets, setsOfPresent, orphanSets) =
            split(backup.sets, enteringSessionIds, existing.sessionIds) { it.sessionId }
        val keptSetIds = sets.map { it.id }.toSet()
        // Una rep va con su serie: con la escrita, entra; con la de una sesión que ya está, no se escribe; si no,
        // huérfana.
        val sessionOfPresentSet = setsOfPresent.associate { it.id to it.sessionId }
        val (reps, repsOfPresent, orphanReps) =
            split(backup.reps, keptSetIds, sessionOfPresentSet.keys) { it.setId }
        val (doubts, doubtsOfPresent, orphanDoubts) =
            split(backup.doubts, enteringSessionIds, existing.sessionIds) { it.sessionId }

        // De lo de una sesión que ya está, qué está también aquí y qué no: fila a fila, por su clave.
        val (setsHere, setsNotHere) = setsOfPresent.partition { it.id in existing.setIds }
        val (repsHere, repsNotHere) =
            repsOfPresent.partition { strengthRepKey(it.setId, it.repIndex) in existing.repKeys }
        val (doubtsHere, doubtsNotHere) = doubtsOfPresent.partition { it.id in existing.doubtIds }
        val sessionsNotApplied = setsNotHere.map { it.sessionId } +
            repsNotHere.map { sessionOfPresentSet.getValue(it.setId) } +
            doubtsNotHere.map { it.sessionId }

        return Planned(
            write = StrengthExport(
                sessions = backup.sessions,
                sets = sets,
                reps = reps,
                doubts = doubts,
                bodyWeights = backup.bodyWeights,
            ),
            orphans = countsOf(orphanSets.size, orphanReps.size, orphanDoubts.size),
            alreadyPresent = countsOf(setsHere.size, repsHere.size, doubtsHere.size),
            notApplied = countsOf(setsNotHere.size, repsNotHere.size, doubtsNotHere.size),
            notAppliedSessions = sessionsNotApplied.toSet().size,
        )
    }

    /** Reparte [rows] por su padre: entra, es de una sesión que ya está —o de una serie suya—, o no tiene padre. */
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

    /** Un recuento por tabla de las tres que cuelgan de una sesión, solo las que tienen alguna fila. */
    private fun countsOf(
        sets: Int,
        reps: Int,
        doubts: Int,
    ): Map<String, Int> = mapOf(
        StrengthTables.SETS to sets,
        StrengthTables.REPS to reps,
        StrengthTables.DOUBTS to doubts,
    ).filterValues { it > 0 }
}
