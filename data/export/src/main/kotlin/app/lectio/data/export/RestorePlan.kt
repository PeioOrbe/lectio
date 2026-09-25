package app.lectio.data.export

import app.lectio.core.model.AnswerRecord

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
    // --- Las tres tablas de clave autogenerada, que no se pueden deduplicar con `IGNORE` ---
    //
    // Antes se daban por escritas si su padre ya estaba, y era falso en el caso que más importa:
    // `presentation_sample` vive en `timing.db`, que la copia en la nube **no** se lleva mientras
    // que sí se lleva `lectio.db` (docs/03 §5.1). Tras un cambio de móvil los fragmentos están y las
    // muestras no, y aquella regla tiraba justo lo que la exportación existe para rescatar.
    /** `"sessionId|questionId|delayBucket|stepIndex"`, con `-1` por un paso nulo. */
    val answerKeys: Set<String> = emptySet(),
    val blockIdsWithEvents: Set<String> = emptySet(),
    val blockIdsWithSamples: Set<String> = emptySet(),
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
     * Filas de `answer`, `interaction_event` y `presentation_sample` que **ya están en la base**.
     *
     * Esas tres tablas tienen clave primaria **autogenerada** y ningún índice único, así que un
     * `IGNORE` no las distingue: volver a insertarlas duplicaría cada respuesta, cada pulsación y
     * cada muestra, y una comprensión recalculada sobre respuestas duplicadas saldría mal.
     *
     * Se comparan **una a una contra lo que hay**, y no contra si su sesión o su fragmento existen.
     * Esa era la regla anterior y estaba mal donde más dolía: `presentation_sample` vive en
     * `timing.db`, que la copia del sistema no se lleva mientras que sí se lleva `lectio.db`, así
     * que tras cambiar de móvil los fragmentos están y las muestras no. Dar por escritas las
     * muestras porque su fragmento existía tiraba exactamente lo que la exportación rescata.
     */
    data class AlreadyPresent(val byTable: Map<String, Int>) : RestoreWarning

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
 * La clave con la que se reconoce una respuesta ya escrita. **Tiene que coincidir exactamente con la
 * que construye `AnswerDao.answerKeys`**: si las dos formas se separaran, la comparación dejaría de
 * encontrar nada y cada restauración duplicaría todas las respuestas.
 */
internal fun AnswerRecord.key(): String = "$sessionId|$questionId|${delayBucket.name}|${stepIndex ?: -1}"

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
        // Solo es «el mismo texto con otro identificador» si el identificador es otro. Con el mismo
        // id el `IGNORE` ya hace lo correcto, y anunciarlo como duplicado sería decir algo falso
        // sobre la biblioteca de quien restaura —el caso más frecuente: restaurar dos veces—.
        val duplicates = backup.texts.count {
            it.contentHash in existing.textContentHashes && it.id !in existing.textIds
        }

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
            // También por su propio texto: una sesión con plan tiene `textId` nulo —lo nombran sus
            // pasos—, así que sin esto entraría con pasos apuntando a un texto que no se importó, y
            // `session_step` no tiene clave ajena sobre `text` que lo impida.
            steps = backup.steps.filter {
                it.sessionId in sessionIds && (it.textId == null || it.textId in textIds)
            },
            blocks = blocks,
            segments = backup.segments.filter { it.blockId in blockIds },
            events = backup.events.filter { it.blockId in blockIds && it.blockId !in existing.blockIdsWithEvents },
            questions = backup.questions.filter { it.second.id in setIds },
            // Una a una contra las que hay: `answer` tiene clave autogenerada y volver a insertar
            // una duplicaría la respuesta, que es lo que echaría a perder una comprensión recalculada.
            answers = backup.answers.filter { it.sessionId in sessionIds && it.key() !in existing.answerKeys },
            timing = backup.timing.filter { it.blockId in blockIds && it.blockId !in existing.blockIdsWithSamples },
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
        return Planned(
            kept,
            warnings(backup, kept, duplicates, existing, currentDevice),
        )
    }

    private fun warnings(
        backup: ExportData,
        kept: ExportData,
        duplicates: Int,
        existing: ExistingKeys,
        currentDevice: String,
    ): List<RestoreWarning> {
        val deduped = dedupedOf(backup, existing)
        val orphans = orphansOf(backup, kept).mapValues { (tabla, fuera) -> fuera - (deduped[tabla] ?: 0) }
            .filterValues { it > 0 }
        val devices = backup.sessions.map { it.deviceModel }.filter { it.isNotBlank() }.toSet()
        return listOfNotNull(
            RestoreWarning.DuplicateTexts(duplicates).takeIf { duplicates > 0 },
            RestoreWarning.Orphans(orphans).takeIf { orphans.isNotEmpty() },
            RestoreWarning.AlreadyPresent(deduped).takeIf { deduped.isNotEmpty() },
            RestoreWarning.DifferentDevice(devices, currentDevice)
                .takeIf { devices.isNotEmpty() && devices != setOf(currentDevice) },
        )
    }

    /**
     * Las de las tres tablas de clave autogenerada que **ya están en la base**, que no es lo mismo
     * que quedarse huérfanas: ver [RestoreWarning.AlreadyPresent].
     */
    private fun dedupedOf(
        backup: ExportData,
        existing: ExistingKeys,
    ): Map<String, Int> = mapOf(
        "answers" to backup.answers.count { it.key() in existing.answerKeys },
        "events" to backup.events.count { it.blockId in existing.blockIdsWithEvents },
        "timing" to backup.timing.count { it.blockId in existing.blockIdsWithSamples },
    ).filterValues { it > 0 }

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
