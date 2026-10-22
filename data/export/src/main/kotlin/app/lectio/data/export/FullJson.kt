package app.lectio.data.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

/**
 * `lectio-full.json` (docs/03 §5): el volcado completo, que es el fichero de **copia de seguridad y
 * restauración** y el que escribe la exportación automática diaria (§5.1).
 *
 * **No sale de los mismos constructores que los CSV, a propósito.** El CSV formatea los reales con
 * tres decimales —y `achievedWpm` con uno—, que es lo correcto para leerlo, y **pierde precisión**.
 * Una copia de seguridad con pérdida no sirve para restaurar: los parámetros de la curva
 * psicométrica y los nanosegundos del timing volverían redondeados, y a partir de ahí el adaptativo
 * no reconstruye el estado que tenía. Aquí cada valor va con su tipo.
 *
 * Por eso los registros del modelo son `@Serializable` y el volcado sale de sus serializadores y no
 * de un mapeo escrito a mano: un mapeo a mano **se olvida de un campo nuevo sin avisar**, y el campo
 * simplemente no estaría en la copia. Así no puede pasar: lo que tiene el registro es lo que va.
 *
 * Queda un riesgo, y es el opuesto: **renombrar una propiedad cambia el formato del fichero**, y una
 * copia vieja dejaría de restaurar. Es ruidoso y no silencioso —la restauración fallaría diciendo
 * qué campo falta— pero conviene saberlo antes de renombrar nada de `:core:model`.
 *
 * **Lo que este fichero NO lleva, y hay que saberlo antes de fiarse de él como copia de seguridad:
 * los cuerpos de los textos.** Viven en `filesDir/texts/` y aquí no vienen (docs/03 §5.1). Y
 * **el respaldo en la nube tampoco se los lleva**: `backup_rules.xml` y el `<cloud-backup>` de
 * `data_extraction_rules.xml` excluyen los dos `texts/`, porque un libro de 300 páginas se come
 * el tope de 25 MB que dejaría fuera el histórico entero. Solo viajan en la transferencia entre
 * dispositivos de Android 12+, que no tiene ese tope y no los excluye.
 *
 * **Sí lleva las marcas de cambio de dispositivo** (`device_discontinuity`, la tabla que estrena la
 * v9; docs/10 §25d), y hace falta decir por qué, porque durante una oleada no las llevó. La
 * restauración escribe la marca del salto que ella misma ve (`RoomDataImporter`), así que el caso
 * normal —cambiar de móvil una vez— quedaba cubierto; lo que se perdía era el **histórico**: al
 * restaurar en un tercer móvil el corte de hace un año no viajaba, el gráfico dibujaba un corte menos
 * de los que hubo y «un salto de 40 WPM parecería progreso», que es justo lo que §25d existe para
 * evitar. Ahora viajan, con [DeviceDiscontinuityRecord], y una marca restaurada no duplica una que ya
 * esté: su clave primaria es el instante y la inserción va con `IGNORE` (docs/03 §5).
 *
 * **Y lleva las tres tablas de la v10** (`experiment_run`, `experiment_slot` y `transfer_test`; fase
 * 8). Sin ellas una restauración deja un experimento a medias **sin su preregistro**, que es lo único
 * que distingue una predicción de un comentario escrito después de ver los números (docs/08 §2), y una
 * serie de transferencia sin saber qué prueba era cada punto ni contra qué se equiparó. Lo que la
 * restauración hace con ellas —y en qué se desvía de «entra todo»— está en [RestorePlan].
 *
 * **Y las tres de la v11** (fase 9). `book_quiz` y `book_quiz_item`, el cuestionario del libro, van a
 * los dos ficheros: sus respuestas no están en `answer`, a propósito, y sin ellas restaurar perdería lo
 * que se preguntó y cómo salió. `text_summary`, la cola y los resúmenes del modelo del PC, va **solo
 * aquí**: no es una medida y el paquete no la lleva, pero de aquí se restaura, y sin ella una
 * restauración volvería a enviar al PC cada trozo ya resumido (docs/10 §145). Las columnas nuevas de
 * `text`, `session` y `session_step` —el mapa de páginas, la continuación terminada y la tanda— no
 * necesitan nada: viajan dentro de sus registros, que son `@Serializable`.
 *
 * **Y las dos de la v12** (fase 11): `bookmark` y `highlight`, las marcas del lector cómodo, van a los dos
 * ficheros. No son una medida, pero son del lector y no se pueden rehacer. Las columnas nuevas de `text`
 * (la serie), de `book_quiz` (el alcance) y de la configuración congelada (el interlineado, el justificado,
 * los guiones y la animación) viajan dentro de sus registros, como las de la v11.
 *
 * Restaurar solo con este JSON deja las filas de `text` con un `contentPath`
 * que apunta a un fichero que no está, y la biblioteca enseñaría textos que no se pueden abrir —que
 * es justo lo que docs/03 §5.1 advierte—. Quien restaure tiene que comprobarlo y decirlo; el volcado
 * no puede arreglarlo solo.
 */
object FullJson {
    /**
     * `encodeDefaults = true` **no es cosmético**: sin él, kotlinx omite toda propiedad que valga su
     * valor por defecto. En una copia de seguridad eso significa que si mañana el valor por defecto
     * cambia, una copia de ayer se restaura con el nuevo y **los datos cambian solos**. Con los
     * valores escritos, la copia dice lo que había.
     *
     * `prettyPrint` porque este fichero se abre a mano cuando algo ha ido mal, que es justo cuando
     * hace falta. Ocupa más; una copia diaria de un solo lector lo admite.
     */
    private val FORMAT = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    /** Nombre del fichero, el mismo que nombra docs/03 §5. */
    const val FILE_NAME = "lectio-full.json"

    fun dump(
        data: ExportData,
        context: ExportContext,
    ): String {
        val tables = JsonObject(
            mapOf(
                "sessions" to array(data.sessions),
                "steps" to array(data.steps),
                "blocks" to array(data.blocks),
                "segments" to array(data.segments),
                "events" to array(data.events),
                // Los conjuntos van aparte de sus preguntas, como en la base: un conjunto sin
                // responder no tiene por qué perder sus ítems al restaurar.
                "questionSets" to array(data.questions.map { it.second }.distinctBy { it.id }),
                "questions" to array(data.questions.map { it.first }),
                "answers" to array(data.answers),
                "timing" to array(data.timing),
                "drills" to array(data.drills),
                "drillTrials" to array(data.drillTrials),
                "fatigue" to array(data.fatigue),
                "probes" to array(data.probes),
                // Esta va a los dos ficheros, y sin ella una restauración en un tercer móvil pierde
                // los cortes anteriores (docs/10 §25d).
                "discontinuities" to array(data.discontinuities),
                // Las tres de la v10 (fase 8). Van a los dos ficheros y por el mismo motivo que la
                // anterior: el hecho no está en ningún otro sitio. Aquí pesa el doble, porque de aquí
                // se restaura: un experimento que no viajara volvería sin su hipótesis ni su
                // predicción, y una hipótesis escrita después de ver los números no es un preregistro
                // (docs/08 §2). Los experimentos van **antes** que sus plazas, que es el orden en que
                // hay que escribirlas: `experiment_slot.runId` es clave ajena con CASCADE.
                "experiments" to array(data.experiments),
                "experimentSlots" to array(data.experimentSlots),
                "transfers" to array(data.transfers),
                // Las dos del cuestionario del libro (v11), a los dos ficheros: sus respuestas no están
                // en `answer`. Los cuestionarios **antes** que sus preguntas, que es el orden en que hay
                // que escribirlas: `book_quiz_item.quizId` es clave ajena con CASCADE.
                "bookQuizzes" to array(data.bookQuizzes),
                "bookQuizItems" to array(data.bookQuizItems),
                // Las seis que el paquete de investigación no lleva y el volcado sí, porque es de
                // aquí de donde se restaura: sin `text` y `text_segment` cada sesión apuntaría a un
                // texto que no existe, y sin las tres del adaptativo se perdería la curva, la
                // velocidad sostenible y la meseta, que es lo más irreemplazable que hay.
                "texts" to array(data.texts),
                "textSegments" to array(data.textSegments),
                // Las dos de la v12 (fase 11): las marcas del lector cómodo, a los dos ficheros. **Detrás de
                // los textos**, que es el orden en que hay que escribirlas: `textId` es clave ajena con
                // CASCADE, y una marca escrita antes que su texto haría fallar la restauración entera.
                "bookmarks" to array(data.bookmarks),
                "highlights" to array(data.highlights),
                "adaptiveStates" to array(data.adaptiveStates),
                "adaptiveUpdates" to array(data.adaptiveUpdates),
                "levels" to array(data.levels),
                "profiles" to array(data.profiles),
                // La séptima que el paquete no lleva (v11): la cola del modelo del PC. Sin ella, restaurar
                // volvería a enviar al PC los trozos ya resumidos (docs/10 §145).
                "summaries" to array(data.summaries),
            ),
        )
        return FORMAT.encodeToString(
            JsonObject.serializer(),
            JsonObject(
                mapOf(
                    "exportedAt" to JsonPrimitive(context.exportedAt),
                    "appVersionCode" to JsonPrimitive(context.appVersionCode),
                    // Las dos versiones de esquema, que es lo que docs/03 §5 pide del volcado: sin
                    // ellas, quien restaure no sabe contra qué migraciones está leyendo el fichero.
                    "lectioSchemaVersion" to JsonPrimitive(context.lectioSchemaVersion),
                    "timingSchemaVersion" to JsonPrimitive(context.timingSchemaVersion),
                    "tables" to tables,
                    // La fuerza (fase 12), en su propia sección y con su versión, porque es otra base (docs/09
                    // G767). Va siempre, también vacía: «no hubo ninguno» es distinto de «este fichero no lo sabía».
                    StrengthJson.KEY to StrengthJson.section(data.strength, context.strengthSchemaVersion),
                ),
            ),
        )
    }

    private inline fun <reified T> array(rows: List<T>): JsonArray =
        JsonArray(rows.map { FORMAT.encodeToJsonElement(it) })
}
