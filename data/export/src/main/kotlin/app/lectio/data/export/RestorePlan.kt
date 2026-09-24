package app.lectio.data.export

/**
 * Lo que la base ya tiene, que es contra lo que se detectan los conflictos (docs/03 §5).
 *
 * Solo las claves, no las filas: para decidir qué se escribe basta con saber qué existe, y leer las
 * filas enteras de una base con meses de entrenamiento para compararlas sería trabajo por nada.
 */
data class ExistingKeys(
    val textIds: Set<String> = emptySet(),
    /** El otro criterio que pide docs/03 §5: el **mismo contenido** importado dos veces. */
    val textContentHashes: Set<String> = emptySet(),
    val sessionIds: Set<String> = emptySet(),
    val blockIds: Set<String> = emptySet(),
    val drillIds: Set<String> = emptySet(),
    val questionSetIds: Set<String> = emptySet(),
)

/** Lo que una restauración deja sin escribir, y por qué. Cada caso se dice distinto. */
sealed interface RestoreWarning {
    /**
     * Textos que ya estaban con **otro identificador**: mismo `contentHash`, misma lectura. Se dejan
     * fuera para no duplicar la biblioteca, y con ellos se cae todo lo que colgaba de ellos.
     */
    data class DuplicateTexts(val count: Int) : RestoreWarning

    /**
     * Filas que se quedan fuera porque **aquello de lo que cuelgan** no va a estar: una sesión de un
     * texto que no se importa, un fragmento de una sesión que no se importa. No se escriben a
     * propósito: una sesión que apunta a un `textId` que no existe no se puede abrir ni analizar, y
     * dejarla dentro llenaría la base de filas que solo estorban.
     */
    data class Orphans(val byTable: Map<String, Int>) : RestoreWarning

    /**
     * El volcado viene de **otro dispositivo**. docs/10 §25d pide marcar una discontinuidad en las
     * series y proponer volver a medir la línea base, porque el timing y la pantalla ya no son los
     * mismos y un salto de 40 WPM parecería progreso.
     *
     * **La marca no se guarda todavía**: sería una columna nueva y por tanto un cambio de esquema.
     * Aquí se detecta y se avisa; persistirla está pendiente.
     */
    data class DifferentDevice(
        val inBackup: Set<String>,
        val current: String,
    ) : RestoreWarning
}

/**
 * Qué se va a escribir de un volcado y qué no (docs/03 §5).
 *
 * **Una restauración no es una fusión, y esa es la decisión de fondo.** Nunca se reescribe una fila
 * que ya está: los datos del usuario son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3)
 * y una fila que vuelve de una copia **no es más reciente** que la que hay, es más vieja. Así que lo
 * que ya existe se queda como está y lo que falta se añade; nada se pisa.
 *
 * De eso se encarga la base, con `IGNORE` en cada inserción: una clave repetida no se escribe y no
 * es un error. Lo que la base **no** puede decidir sola es lo que hay aquí:
 *
 *  1. **El mismo texto con otro identificador.** `contentHash` no es clave primaria, así que un
 *     `IGNORE` lo dejaría entrar y la biblioteca acabaría con dos veces el mismo texto.
 *  2. **La integridad de lo que cuelga.** Si un texto no entra, sus trozos y las sesiones que lo
 *     leyeron tampoco pueden entrar: apuntarían a algo que no existe.
 *
 * El corte es **en cascada** y por eso va en un solo sitio: un texto que se cae arrastra sus
 * segmentos, sus sesiones, los pasos y fragmentos de esas sesiones, y las respuestas, sondas y
 * partes de fatiga que colgaban de ellas.
 */
object RestorePlan {
    /**
     * @param backup lo que trae el fichero.
     * @param existing lo que la base ya tiene.
     * @param currentDevice el `deviceModel` de este móvil, para detectar el cambio de dispositivo.
     */
    fun of(
        backup: ExportData,
        existing: ExistingKeys,
        currentDevice: String,
    ): Planned {
        val texts = backup.texts.filterNot { it.contentHash in existing.textContentHashes }
        val duplicates = backup.texts.size - texts.size

        // A partir de aquí, «va a estar» significa: o se importa ahora, o ya estaba.
        val textIds = texts.map { it.id }.toSet() + existing.textIds
        val sessions = backup.sessions.filter { it.textId == null || it.textId in textIds }
        val sessionIds = sessions.map { it.id }.toSet() + existing.sessionIds
        val blocks = backup.blocks.filter { it.sessionId in sessionIds }
        val blockIds = blocks.map { it.id }.toSet() + existing.blockIds
        val drills = backup.drills.filter { it.sessionId == null || it.sessionId in sessionIds }
        val drillIds = drills.map { it.id }.toSet() + existing.drillIds
        val sets = backup.questions.map { it.second }.distinctBy { it.id }
        val setIds = sets.map { it.id }.toSet() + existing.questionSetIds

        val kept = ExportData(
            sessions = sessions,
            steps = backup.steps.filter { it.sessionId in sessionIds },
            blocks = blocks,
            segments = backup.segments.filter { it.blockId in blockIds },
            events = backup.events.filter { it.blockId in blockIds },
            questions = backup.questions.filter { it.second.id in setIds },
            // Una respuesta cuelga de su sesión **y** de su pregunta: sin la sesión no se sabe en qué
            // lectura se dio, y sin la pregunta no se puede volver a puntuar.
            answers = backup.answers.filter { it.sessionId in sessionIds },
            timing = backup.timing.filter { it.blockId in blockIds },
            drills = drills,
            drillTrials = backup.drillTrials.filter { it.drillResultId in drillIds },
            fatigue = backup.fatigue.filter { it.sessionId in sessionIds },
            probes = backup.probes.filter { it.originSessionId in sessionIds },
            texts = texts,
            textSegments = backup.textSegments.filter { it.textId in textIds },
            adaptiveUpdates = backup.adaptiveUpdates.filter { it.sessionId in sessionIds },
            // El estado del adaptativo, los niveles y el perfil no cuelgan de nada: son el estado del
            // lector. Entran enteros y la base ignora las claves que ya tenga.
            adaptiveStates = backup.adaptiveStates,
            levels = backup.levels,
            profiles = backup.profiles,
        )
        return Planned(kept, warnings(backup, kept, duplicates, currentDevice))
    }

    private fun warnings(
        backup: ExportData,
        kept: ExportData,
        duplicates: Int,
        currentDevice: String,
    ): List<RestoreWarning> {
        val orphans = orphansOf(backup, kept)
        val devices = backup.sessions.map { it.deviceModel }.filter { it.isNotBlank() }.toSet()
        return listOfNotNull(
            RestoreWarning.DuplicateTexts(duplicates).takeIf { duplicates > 0 },
            RestoreWarning.Orphans(orphans).takeIf { orphans.isNotEmpty() },
            RestoreWarning.DifferentDevice(devices, currentDevice)
                .takeIf { devices.isNotEmpty() && devices != setOf(currentDevice) },
        )
    }

    private fun orphansOf(
        backup: ExportData,
        kept: ExportData,
    ): Map<String, Int> = mapOf(
        "sessions" to (backup.sessions.size - kept.sessions.size),
        "steps" to (backup.steps.size - kept.steps.size),
        "blocks" to (backup.blocks.size - kept.blocks.size),
        "segments" to (backup.segments.size - kept.segments.size),
        "events" to (backup.events.size - kept.events.size),
        "answers" to (backup.answers.size - kept.answers.size),
        "timing" to (backup.timing.size - kept.timing.size),
        "drills" to (backup.drills.size - kept.drills.size),
        "drillTrials" to (backup.drillTrials.size - kept.drillTrials.size),
        "fatigue" to (backup.fatigue.size - kept.fatigue.size),
        "probes" to (backup.probes.size - kept.probes.size),
        "textSegments" to (backup.textSegments.size - kept.textSegments.size),
        "adaptiveUpdates" to (backup.adaptiveUpdates.size - kept.adaptiveUpdates.size),
    ).filterValues { it > 0 }

    /** Lo que se escribirá, y lo que se queda fuera con su motivo. */
    data class Planned(
        val write: ExportData,
        val warnings: List<RestoreWarning>,
    )
}
