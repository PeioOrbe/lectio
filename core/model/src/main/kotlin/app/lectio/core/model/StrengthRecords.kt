@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * El registro de una sesión de fuerza por cámara (fase 12, docs/07 §11 y docs/04 §9), en Kotlin puro: el
 * espejo de las cinco tablas de `strength.db` (docs/03 §7). `:domain`, el motor, el volcado y el paquete de
 * investigación hablan de esto y no de Room.
 *
 * **Los instantes de una sesión son los del vídeo** (`…Micros`): el `presentationTimeUs` del fotograma en que
 * ocurrió cada cosa **menos el del primer fotograma de la grabación** (PTS − PTS₀), así que el primer fotograma
 * es el 0. El mismo origen en el flujo en vivo, en el fichero que se sube, en la base y en el protocolo: si no lo
 * compartieran, la reconciliación de ±2 s no casaría nada (G719). La tableta ancla ese 0 a `System.nanoTime` al
 * empezar a grabar, y con él cuenta el descanso que enseña. Nunca la hora de llegada por la red, que depende de la
 * Wi-Fi y no de lo que se hizo. La hora de pared solo está en `startedAt`, `endedAt` y en los momentos en que el
 * usuario contestó algo (docs/09 G719, encargo §3).
 *
 * **Lo que no se guarda, a propósito, porque se deriva** (G713, G309): los descansos —de dos series
 * consecutivas—, el tempo —de los tres instantes de cada rep—, cuántas reps fueron completas —de sus dos
 * atributos— y el tonelaje. Guardar cualquiera de ellos sería guardar dos veces lo mismo, y dos copias se
 * separan sin que nadie lo note.
 *
 * Como el resto de enumeraciones del módulo, las de este fichero se guardan por su nombre en la base, en el
 * volcado y en el paquete: un valor nuevo va **al final** y ninguno se renombra (G433).
 */

/**
 * Los identificadores de las definiciones con que se mide una sesión de fuerza, en un solo sitio para que el
 * ajuste, el motor y el congelado digan lo mismo (G309). Cambiar una definición es estrenar otro identificador,
 * nunca reescribir uno: las sesiones viejas guardan el suyo, como `chance_corrected_v1` en la lectura.
 */
object StrengthDefinitions {
    /** Qué es una rep, una serie y un descanso (docs/04 §9). */
    const val REP_V1 = "rep_v1"

    /** El 1RM de Epley: el propio peso con 1 rep, `peso · (1 + reps/30)` de 2 a 12, y nada fuera de ahí (G717) 🟦. */
    const val EPLEY_V1 = "epley_v1"

    /**
     * El puerto del servicio de la fuerza en el PC (G742) 🟦, el que `RemoteEndpoint.parse` pone a la dirección de
     * «El PC» cuando no lleva ninguno. Es el de Ollama más uno: los dos viven en el mismo PC, y una dirección de la
     * fuerza sin puerto no puede acabar en el modelo, que además no contesta `"service": "lectio-fuerza"`.
     */
    const val PC_PORT = 11435
}

/** Los tres ejercicios que el detector sabe reconocer (encargo §2). Lo que no encaja en ninguno no es un cuarto. */
enum class StrengthExercise {
    BENCH_PRESS,
    SQUAT,
    PULL_UP,
}

/**
 * De dónde sale el ejercicio o el número de reps de una serie.
 *
 * Solo [UNCONFIRMED] la deja fuera de los totales (P1): es lo dudoso que nadie contestó. [DETECTED] es lo que el
 * detector dio por seguro —su confianza pasó el umbral congelado— y nadie tocó; [CONFIRMED], lo que se preguntó
 * o se abrió y el usuario dio por bueno; [CORRECTED], lo que el usuario cambió.
 */
enum class FieldOrigin {
    DETECTED,
    CONFIRMED,
    CORRECTED,
    UNCONFIRMED,
}

/**
 * De dónde sale la carga de una serie.
 *
 * [UNMEASURED] es «sin medir»: no se pudo leer ni nadie la confirmó, y la serie cuenta sus reps igual; un
 * tonelaje con ella dentro es «incompleto», no un número menor (encargo §3). [BODY_WEIGHT] es la de las
 * dominadas, que no se guarda en la serie: es el peso corporal vigente, que se deriva de `body_weight` (G716).
 */
enum class LoadOrigin {
    DETECTED,
    CONFIRMED,
    CORRECTED,
    UNMEASURED,
    BODY_WEIGHT,
}

/**
 * Cómo acabó una sesión. [USER_STOPPED] es el único cierre normal: parar es siempre a mano (encargo §2). Las
 * demás **no son un cierre automático sino el relato de lo que pasó**: la batería, el espacio, la cámara que
 * dejó de dar fotogramas o el proceso que el sistema mató y que la app descubre al volver.
 */
enum class StrengthEndReason {
    USER_STOPPED,
    INTERRUPTED_BATTERY,
    INTERRUPTED_STORAGE,
    INTERRUPTED_CAMERA,
    INTERRUPTED_PROCESS,
}

/** Si el PC respondía al empezar a grabar: con él, recuento en vivo; sin él, solo se graba (encargo §3). */
enum class StrengthLinkMode {
    LIVE,
    OFFLINE,
}

/**
 * [PROVISIONAL] mientras el registro pueda cambiar —en vivo, o esperando la pasada del fichero—; [DEFINITIVE]
 * cuando salió de una sola pasada sin huecos (encargo §3). Solo con él se borra el vídeo completo.
 */
enum class StrengthRegistryState {
    PROVISIONAL,
    DEFINITIVE,
}

/**
 * La subida de la grabación al PC. [NOT_NEEDED]: el directo no tuvo huecos. [PENDING]: hay que subirla para
 * tener el registro definitivo. [DONE]: el PC la tiene, confirmado. [LOST]: ya no se puede subir —la grabación
 * no está en este dispositivo, por ejemplo tras restaurar en otro—, y la sesión se queda con su registro
 * provisional, que lo dice.
 */
enum class StrengthUploadState {
    NOT_NEEDED,
    PENDING,
    DONE,
    LOST,
}

/** Qué se pregunta de una serie (encargo §3): sus reps, su carga o su ejercicio. */
enum class DoubtKind {
    REPS,
    LOAD,
    EXERCISE,
}

/** Quién abrió la pregunta: el detector, por su confianza; o el usuario, corrigiendo sin que se le pregunte. */
enum class DoubtRaisedBy {
    DETECTOR,
    USER,
}

/**
 * Cuándo se preguntó. [REST], en el descanso siguiente, que es lo normal. [END], al terminar: las que pasaron
 * del tope de la sesión y las que la pasada definitiva no pudo volver a casar (encargo §3). Las dos se distinguen
 * por [StrengthDoubtRecord.reaskOf]: una que se vuelve a preguntar lo lleva, una que no cupo en los descansos no.
 */
enum class DoubtMoment {
    REST,
    END,
}

/**
 * Cómo acabó una pregunta. [UNANSWERED] es final: la sesión terminó sin respuesta, y lo que preguntaba queda
 * «sin confirmar». [PENDING] es que todavía se puede contestar.
 */
enum class DoubtOutcome {
    PENDING,
    CONFIRMED,
    CORRECTED,
    UNANSWERED,
}

/**
 * Un peso de disco del inventario del usuario, con lo que hace falta para leerlo en la imagen (encargo §2:
 * dos de cada, de 5, 10, 15 y 20 kg, con su papel de color y diámetros y grosores distintos).
 *
 * Lo que no se ha medido es null, nunca un número de relleno: un diámetro inventado daría una escala inventada,
 * y con ella velocidades en cm/s que no lo son (docs/04 §9).
 */
@Serializable
data class DiscSpec(
    val weightKg: Double,
    /** Cuántos hay en total. Como la carga es simétrica, por lado caben `count / 2`. */
    val count: Int,
    /** El nombre que le da el usuario a su color; `""` sin nombrar. */
    val colorName: String,
    /** El color de su foto; null sin fotografiar. */
    val colorArgb: Int?,
    val diameterMm: Int?,
    val thicknessMm: Int?,
)

/**
 * Lo que una sesión de fuerza congela al empezar: todo lo que decide su resultado (la regla 6, por analogía;
 * encargo §3). Cambiar un ajuste a mitad no cambia la sesión abierta.
 *
 * **No es `SessionConfigSnapshot`**, que es la presentación de un texto. Y no lleva nada de la red: la
 * dirección del PC no decide qué se midió. Lo que sí lo decide —qué análisis dio el registro definitivo—
 * no se sabe al empezar, y va en la sesión ([StrengthSessionRecord.analyzerId]). El móvil y la versión de la
 * app van también en la sesión, como en `session`.
 */
@Serializable
data class StrengthConfigSnapshot(
    /** Una pausa así de larga entre dos reps cierra la serie (docs/04 §9) 🟦. */
    val setClosingPauseMillis: Int,
    /** Qué es una rep para el motor: `rep_v1` (docs/04 §9). */
    val repDefinitionId: String,
    /**
     * Por debajo de estas confianzas, lo que dio el detector es dudoso y se pregunta 🟦. **Tres y no uno** (G720):
     * el ejercicio sale de un modelo de postura, las reps de una trayectoria y la carga de unos colores, y no hay
     * ninguna razón para que sus confianzas estén en la misma escala. Calibrarlas por separado con las sesiones
     * reales de la capa C no tiene que costar una migración.
     */
    val exerciseDoubtThreshold: Double,
    val repDoubtThreshold: Double,
    val loadDoubtThreshold: Double,
    /** Cuántas dudas se preguntan en los descansos; las que pasan, al terminar, y la sesión queda «poco fiable» 🟦. */
    val maxRestDoubts: Int,
    /**
     * Cuánto puede moverse el inicio de una serie entre la pasada en vivo y la definitiva para seguir siendo la
     * misma 🟦.
     */
    val reconciliationToleranceMillis: Int,
    val barWeightKg: Double,
    val discs: List<DiscSpec>,
    /** Cuántos días vale un peso corporal apuntado, para las dominadas y el tonelaje 🟦. */
    val bodyWeightValidityDays: Int,
    /** Con qué se estima el 1RM: `epley_v1` 🟦. Se guarda como la fórmula de la velocidad efectiva. */
    val oneRmFormulaId: String,
    /** `FRONT`: la cámara frontal, para que la pantalla mire al usuario (encargo §2). */
    val cameraLens: String,
    /**
     * El fotograma **tal como lo recibe el detector, de pie**: con la tableta en vertical, el ancho es el lado
     * corto. Es lo que de verdad dio la captura y no lo que se pidió en los ajustes (G721), así que lo escribe quien
     * abre la cámara ([StrengthPreferences.snapshot] lo recibe en un [CaptureFormat]).
     */
    val videoWidth: Int,
    val videoHeight: Int,
    val videoFps: Int,
    val videoBitrateBps: Int,
)

/**
 * Lo que de verdad dio la captura al empezar a grabar (G721): el tamaño del fotograma de pie, los fotogramas por
 * segundo y la tasa del codificador. Va al congelado de la sesión en lugar de lo pedido en los ajustes, porque una
 * cámara que no admite lo pedido da otra cosa, y lo que decide el resultado es lo que dio.
 */
@Serializable
data class CaptureFormat(
    val widthPx: Int,
    val heightPx: Int,
    val fps: Int,
    val bitrateBps: Int,
    val lens: String,
)

/** Una sesión de fuerza: de «Grabar» a «Parar» (docs/07 §11). */
@Serializable
data class StrengthSessionRecord(
    val id: String,
    /** Reloj de pared, al tocar «Grabar». */
    val startedAt: Instant,
    /** Reloj de pared, al parar o al descubrir que se interrumpió; null con la sesión abierta. */
    val endedAt: Instant?,
    val endReason: StrengthEndReason?,
    /**
     * Lo que dura el vídeo grabado, en micros del vídeo; null hasta que se cierra, y null si no se pudo medir. **Es
     * la duración de la sesión**: [endedAt] de una sesión interrumpida es cuándo se descubrió la interrupción, no
     * cuándo acabó de grabarse, así que restar las horas de pared daría de más.
     */
    val recordedDurationMicros: Long?,
    val linkMode: StrengthLinkMode,
    /** Cuántas veces se cortó el directo. Con alguno, el registro definitivo sale de la pasada del fichero. */
    val liveGapCount: Int,
    val registryState: StrengthRegistryState,
    val definitiveAt: Instant?,
    /**
     * Qué análisis dio **las series que hay ahora** —el servicio del PC y sus modelos—, sea la pasada en vivo o la del
     * fichero; null solo si todavía no hay ninguna serie (G722). Si dependiera del registro definitivo, una sesión cuya
     * subida acabara [StrengthUploadState.LOST] se quedaría para siempre con series sin procedencia (regla 6).
     */
    val analyzerId: String?,
    /** El hash de los umbrales de ese análisis; null solo sin series. */
    val analyzerThresholdsHash: String?,
    /** Hubo más dudas que [StrengthConfigSnapshot.maxRestDoubts]: «poco fiable» (encargo §3). */
    val unreliable: Boolean,
    val uploadState: StrengthUploadState,
    val uploadAttempts: Int,
    /** Un código, nunca un mensaje leído de la red. */
    val uploadLastError: String?,
    val uploadLastAttemptAt: Instant?,
    /** La grabación en la tableta; null cuando se borró o nunca llegó a existir. */
    val videoFileName: String?,
    val videoDeletedAt: Instant?,
    /** `DeviceModel.of(...)`, como `session.deviceModel`: otra cámara es otra serie (docs/10 §25d). */
    val deviceModel: String,
    /** El `versionCode` con que se abrió la sesión (docs/02 §7.2). */
    val appVersionCode: Int,
    val config: StrengthConfigSnapshot,
)

/**
 * Una serie: reps consecutivas separadas por menos de la pausa que la cierra (docs/04 §9).
 *
 * Cada campo que el usuario puede confirmar lleva su origen al lado, y el detectado se guarda aparte del final:
 * es lo que permite medir el criterio de la fase —cuántas reps de más o de menos dio el detector antes de la
 * corrección— desde la base y no de memoria (encargo §5).
 */
@Serializable
data class StrengthSetRecord(
    val id: String,
    val sessionId: String,
    /** 0, 1, 2… dentro de la sesión. */
    val orderIndex: Int,
    /** null: sin clasificar, o «no era una serie» si el usuario lo dijo ([exerciseOrigin] = CORRECTED). */
    val exercise: StrengthExercise?,
    val exerciseOrigin: FieldOrigin,
    val exerciseConfidence: Double?,
    /** El `start` de su primera rep, en micros del vídeo. */
    val startMicros: Long,
    /** El `end` de su última rep, en micros del vídeo. */
    val endMicros: Long,
    val detectedRepCount: Int,
    val repCount: Int,
    val repCountOrigin: FieldOrigin,
    val repCountConfidence: Double?,
    /** null con [LoadOrigin.UNMEASURED] y con [LoadOrigin.BODY_WEIGHT]. */
    val loadKg: Double?,
    val loadOrigin: LoadOrigin,
    /** Lo que leyó el detector, aunque luego se corrigiera; null si no leyó nada. */
    val detectedLoadKg: Double?,
    val loadConfidence: Double?,
    /** Los discos leídos de dentro afuera, izquierda y derecha: `"20+10|20+10"`; null sin lectura. */
    val discsRead: String?,
    /** El clip de la serie en el PC: su nombre y su SHA-256. Los clips no están en la tableta (encargo §3). */
    val clipName: String?,
    val clipSha256: String?,
)

/**
 * Una rep: un ciclo de bajada y subida de la barra, o del cuerpo en las dominadas (docs/04 §9). **Toda rep
 * cuenta**; lo que el plano frontal no deja medir es null, nunca adivinado (encargo §3).
 */
@Serializable
data class StrengthRepRecord(
    val setId: String,
    val repIndex: Int,
    val startMicros: Long,
    /** El punto de giro: abajo en banca y sentadilla, arriba en dominadas. */
    val turnMicros: Long,
    val endMicros: Long,
    /** La confianza del detector en que esto fue una rep, de 0 a 1. */
    val confidence: Double,
    /** Sentadilla: cadera bajo la rodilla. Banca: barra al pecho. Dominadas: brazos extendidos. null = sin medir. */
    val bottomReached: Boolean?,
    /** Banca y sentadilla: bloqueo arriba. Dominadas: barbilla sobre la barra. null = sin medir. */
    val topReached: Boolean?,
    /** Con la escala del disco de 20 kg; null sin disco en la barra o sin diámetro conocido (docs/04 §9). */
    val meanConcentricVelocityCmPerS: Double?,
    val rangeOfMotionCm: Double?,
)

/**
 * Una pregunta sobre una serie: la que hizo el detector en un descanso o al terminar, o la que abrió el usuario
 * corrigiendo sin que se le preguntara (encargo §3). **Toda intervención del usuario deja su fila**, también
 * confirmar lo que se le enseñó (G714): es la materia del criterio de la fase, y lo que no tiene fila se pierde con
 * la pasada que sustituye las series.
 *
 * **No cuelga de la serie por clave ajena**, y es a propósito (G714): la pasada definitiva sustituye las series
 * provisionales, y lo que el usuario contestó no se puede perder con ellas. Se vuelve a casar con la serie por
 * [setStartMicros]. Los valores van en su forma canónica ([StrengthDoubtValues]), así que [detected] y [answer]
 * se comparan con un `==` (G715).
 */
@Serializable
data class StrengthDoubtRecord(
    val id: String,
    val sessionId: String,
    /** La serie por la que pregunta, mientras exista; sin clave ajena. */
    val setId: String?,
    val setStartMicros: Long,
    val kind: DoubtKind,
    val raisedBy: DoubtRaisedBy,
    val moment: DoubtMoment,
    /** La confianza del detector en lo que detectó; null si la abrió el usuario. */
    val confidence: Double?,
    /** Lo detectado, en forma canónica; null si no se detectó nada (una carga ilegible). */
    val detected: String?,
    /** La respuesta, en forma canónica; null sin contestar. */
    val answer: String?,
    val outcome: DoubtOutcome,
    /** Reloj de pared, al enseñarla. */
    val askedAt: Instant?,
    val answeredAt: Instant?,
    /**
     * La duda o la confirmación anterior que esta vuelve a preguntar, porque la pasada definitiva no encontró su
     * serie en el mismo instante (encargo §3); null si es la primera vez. La anterior **no se reescribe**: lo que se
     * contestó en el descanso es lo que mide el criterio, y una fila nueva sin enlace no diría de qué viene (G714).
     */
    val reaskOf: String?,
)

/**
 * El peso corporal, apuntado a mano (encargo §2). Vale para las dominadas y el tonelaje de las sesiones que
 * empiezan a menos de `bodyWeightValidityDays` de él, antes o después (G716).
 */
@Serializable
data class BodyWeightRecord(
    val id: String,
    val recordedAt: Instant,
    val kg: Double,
)

/**
 * La forma canónica de los valores de una duda (G715): un texto por valor, el mismo al detectarlo que al
 * contestarlo, para que comparar lo detectado con lo respondido sea comparar dos cadenas.
 *
 * - Reps: el entero en decimal, `"5"`.
 * - Carga: los kg con punto y sin ceros sobrantes, `"100"` o `"62.5"`; o [UNMEASURED], «no lo sé».
 * - Ejercicio: el nombre del enum, `"SQUAT"`; o [NONE], «no era una serie».
 *
 * Los `decode` devuelven null si el texto no es de su forma, y nunca un valor por defecto: un valor inventado en
 * una medida no se distingue de una medida (docs/00 P1).
 */
object StrengthDoubtValues {
    const val UNMEASURED = "UNMEASURED"
    const val NONE = "NONE"

    fun encodeReps(reps: Int): String {
        require(reps >= 0) { "reps negativas: $reps" }
        return reps.toString()
    }

    fun decodeReps(text: String): Int? = text.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
        ?.toIntOrNull()

    /** Sin ceros sobrantes ni notación científica: 100.0 → `"100"`, 62.5 → `"62.5"`. */
    fun encodeLoad(kg: Double): String {
        require(kg.isFinite() && kg >= 0.0) { "carga imposible: $kg" }
        return java.math.BigDecimal.valueOf(kg).stripTrailingZeros().toPlainString()
    }

    /** null si no es una carga escrita en su forma; [UNMEASURED] se lee aparte con [isUnmeasured]. */
    fun decodeLoad(text: String): Double? = text.takeIf { LOAD_FORM.matches(it) }?.toDoubleOrNull()

    fun isUnmeasured(text: String): Boolean = text == UNMEASURED

    /** [NONE] con null: «no era una serie». */
    fun encodeExercise(exercise: StrengthExercise?): String = exercise?.name ?: NONE

    /**
     * El ejercicio que dice [text], o «no era una serie», o null si no es ninguna de las dos cosas. Va en un tipo
     * propio porque aquí null no puede significar «no era una serie»: ya significa «no se entiende».
     */
    fun decodeExercise(text: String): ExerciseAnswer? = when (text) {
        NONE -> ExerciseAnswer.NotASet
        else -> StrengthExercise.entries.firstOrNull { it.name == text }?.let(ExerciseAnswer::Is)
    }

    /** Si [text] es un valor de [kind] escrito en su forma canónica. */
    fun isCanonical(
        kind: DoubtKind,
        text: String,
    ): Boolean = when (kind) {
        DoubtKind.REPS -> decodeReps(text)?.let { encodeReps(it) == text } == true
        DoubtKind.LOAD -> isUnmeasured(text) || decodeLoad(text)?.let { encodeLoad(it) == text } == true
        DoubtKind.EXERCISE -> text == NONE || StrengthExercise.entries.any { it.name == text }
    }

    private val LOAD_FORM = Regex("""(0|[1-9]\d*)(\.\d*[1-9])?""")
}

/** Lo que dice una respuesta sobre el ejercicio de una serie ([StrengthDoubtValues.decodeExercise]). */
sealed interface ExerciseAnswer {
    data class Is(val exercise: StrengthExercise) : ExerciseAnswer

    /** «No era una serie»: lo que el detector tomó por reps no lo eran. */
    data object NotASet : ExerciseAnswer
}
