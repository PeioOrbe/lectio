package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.LoadAlternative
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.PreviousReading
import app.lectio.engine.strength.RepObservation
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/*
 * Lo que hace falta para probar la sesión en vivo (contrato de la capa D, §4.4): el PC que analiza, en pequeño, las
 * reps y las lecturas que manda, los guiones del modo de prueba tal como están en `pc/fuerza/protocol/examples`, y una
 * grabación lista para mirarla desde fuera.
 */

/** El analizador de un PC que analiza de verdad: el del ejemplo `analyzer.json` (`protocol.md` §3.4). */
val ANALYZER = PcEvent.Analyzer(id = "fuerza-0.2+pose-x", thresholdsHash = "h-umbrales-1")

/** La pausa que cierra una serie con los ajustes de fábrica, en micros del vídeo: 15 s 🟦. */
const val PAUSE = 15_000_000L

/** Un segundo del vídeo, en micros. */
const val SECOND = 1_000_000L

/** Lo que dura una rep de las de [rep], del inicio al fin, como las sentadillas del guion de dos series. */
const val REP_LENGTH = 2_400_000L

/** Una rep de [exercise] que empieza en [start], con el giro 1,2 s después y el fin a los [REP_LENGTH]. */
fun rep(
    start: Long,
    exercise: StrengthExercise? = StrengthExercise.SQUAT,
    confidence: Double = 0.95,
    exerciseConfidence: Double = 0.97,
): PcEvent.Rep = PcEvent.Rep(
    RepObservation(
        startMicros = start,
        turnMicros = start + REP_LENGTH / 2,
        endMicros = start + REP_LENGTH,
        exercise = exercise,
        exerciseConfidence = exerciseConfidence,
        confidence = confidence,
        bottomReached = null,
        topReached = true,
        meanConcentricVelocityCmPerS = 41.5,
        rangeOfMotionCm = null,
    ),
)

/**
 * Una lectura de los discos en [at]; de fábrica, la de 80 kg del guion, con la tarjeta a la vista y **segura**: 0,97,
 * por encima del umbral de fábrica de la carga (0,95, capa C2a). Con [method], la lectura por el grosor, con sus
 * [alternatives] y su [previous].
 */
@Suppress("LongParameterList") // cada campo de la lectura, con su nombre; cada test pone solo los suyos
fun load(
    at: Long,
    left: List<Double>? = listOf(20.0, 10.0),
    right: List<Double>? = left,
    confidence: Double = 0.97,
    cardVisible: Boolean = true,
    method: String? = null,
    alternatives: List<LoadAlternative> = emptyList(),
    previous: PreviousReading? = null,
): PcEvent.Load = PcEvent.Load(LoadReading(at, left, right, confidence, cardVisible, method, alternatives, previous))

/**
 * Los ajustes de una sesión **de antes de la capa C2a**: el umbral de la carga en 0,80, el de la lectura por color. Con
 * ellos corren los guiones de la C1 (`guion-dos-series.jsonl`, `guion-dominadas.jsonl`), cuyas lecturas de 0,93 y 0,91
 * eran seguras entonces; con el de fábrica de ahora se preguntarían.
 */
val C1_PREFERENCES = StrengthPreferences(loadDoubtThreshold = 0.80)

/**
 * Una lectura por el grosor (capa C2a) de 80 kg en [at], con [confidence]; con [sameAs], el PC dice con 0,99 que los
 * discos son los de su lectura de ese instante.
 */
fun thick(
    at: Long,
    confidence: Double,
    sameAs: Long? = null,
): PcEvent.Load = load(
    at = at,
    confidence = confidence,
    cardVisible = false,
    method = LoadReading.METHOD_THICKNESS_V1,
    previous = sameAs?.let { PreviousReading(atMicros = it, sameConfidence = 0.99) },
)

/** El `progress` que cierra una serie cuya última rep acaba en [lastEnd]: justo la pausa después. */
fun closing(lastEnd: Long): PcEvent.Progress = PcEvent.Progress(lastEnd + PAUSE)

/**
 * Un ejemplo de `pc/fuerza/protocol/examples`, por la propiedad que pone `domain/build.gradle.kts` en la tarea de test.
 * **Sin la propiedad o sin el fichero, falla**: un test que no encuentra el guion no puede pasar en vacío.
 */
fun protocolExample(name: String): ByteArray {
    val dir = withClue(
        "falta la propiedad lectio.lfzExamples: la pone domain/build.gradle.kts en la tarea de test, con " +
            "pc/fuerza/protocol/examples como entrada",
    ) { System.getProperty("lectio.lfzExamples").shouldNotBeNull() }
    val file = File(dir, name)
    withClue("no está $file: lo genera pc/fuerza/protocol/examples/generar.py y va en git") {
        file.isFile shouldBe true
    }
    return file.readBytes()
}

/** Las líneas de un guion del modo de prueba (contrato §2.1), en los tipos del motor y en su orden. */
fun guion(name: String): List<PcEvent> = protocolExample(name)
    .decodeToString()
    .lines()
    .filter { it.isNotBlank() }
    .map { line -> guionEvent(Json.parseToJsonElement(line).jsonObject) }

/** Un ejemplo de un solo evento, con su sangría (`load-grosor.json`), leído como una línea de un guion. */
fun exampleEvent(name: String): PcEvent =
    guionEvent(Json.parseToJsonElement(protocolExample(name).decodeToString()).jsonObject)

/** El analizador del modo de prueba para el guion [name]: `replay/` y los 12 primeros dígitos de su SHA-256. */
fun replayAnalyzer(name: String): PcEvent.Analyzer = PcEvent.Analyzer(
    id = "replay/" + sha256Hex(protocolExample(name)).take(12),
    thresholdsHash = "replay",
)

/**
 * Una línea de un guion, leída con los nombres de campo del protocolo (§3.4). No valida como el PC ni como la tableta
 * —eso lo prueban ellos—: los guiones los escribe `generar.py` y los valida el PC al arrancar. Los tres campos de la
 * lectura por el grosor (capa C2a), ausentes, son null o una lista vacía, como en la tableta: sin ellos,
 * `guion-grosor.jsonl` daría `CARD_NOT_VISIBLE` en todas sus series y ningún arrastre.
 */
private fun guionEvent(json: JsonObject): PcEvent = when (val type = json.getValue("type").jsonPrimitive.content) {
    "rep" -> PcEvent.Rep(
        RepObservation(
            startMicros = json.micros("startMicros"),
            turnMicros = json.micros("turnMicros"),
            endMicros = json.micros("endMicros"),
            exercise = json.optional("exercise")?.let { StrengthExercise.valueOf(it.jsonPrimitive.content) },
            exerciseConfidence = json.number("exerciseConfidence"),
            confidence = json.number("confidence"),
            bottomReached = json.optional("bottomReached")?.jsonPrimitive?.boolean,
            topReached = json.optional("topReached")?.jsonPrimitive?.boolean,
            meanConcentricVelocityCmPerS = json.optional("meanConcentricVelocityCmPerS")?.jsonPrimitive?.double,
            rangeOfMotionCm = json.optional("rangeOfMotionCm")?.jsonPrimitive?.double,
        ),
    )
    "load" -> PcEvent.Load(
        LoadReading(
            atMicros = json.micros("atMicros"),
            leftKg = json.optional("leftKg")?.jsonArray?.map { it.jsonPrimitive.double },
            rightKg = json.optional("rightKg")?.jsonArray?.map { it.jsonPrimitive.double },
            confidence = json.number("confidence"),
            referenceCardVisible = json.getValue("referenceCardVisible").jsonPrimitive.boolean,
            method = json.absentOrNull("method")?.jsonPrimitive?.content,
            alternatives = json.absentOrNull("alternatives")?.jsonArray.orEmpty().map { element ->
                val alternative = element.jsonObject
                LoadAlternative(
                    leftKg = alternative.getValue("leftKg").jsonArray.map { it.jsonPrimitive.double },
                    rightKg = alternative.getValue("rightKg").jsonArray.map { it.jsonPrimitive.double },
                    probability = alternative.number("probability"),
                )
            },
            previous = json.absentOrNull("previous")?.jsonObject?.let { previous ->
                PreviousReading(
                    atMicros = previous.micros("atMicros"),
                    sameConfidence = previous.number("sameConfidence"),
                )
            },
        ),
    )
    else -> error("un guion solo trae rep y load, y esta línea es $type")
}

private fun JsonObject.micros(key: String): Long = getValue(key).jsonPrimitive.long

private fun JsonObject.number(key: String): Double = getValue(key).jsonPrimitive.double

/** El campo [key], o null si es `null`: un guion lo trae siempre escrito. */
private fun JsonObject.optional(key: String) = getValue(key).takeUnless { it is JsonNull }

/** El campo [key], o null si es `null` o si falta: los de la lectura por el grosor, que los guiones viejos no traen. */
private fun JsonObject.absentOrNull(key: String) = get(key)?.takeUnless { it is JsonNull }

/**
 * El PC del modo de prueba en pequeño (contrato de la capa D, §2), sobre un canal de pega: al conectar, su
 * analizador; cada evento del guion en cuanto ve un fotograma de su instante o posterior —el fin de una rep, el
 * instante de una lectura—; detrás, un `progress` que solo sube, hasta lo visto o hasta el inicio del primer evento sin
 * mandar, que es lo que cumple la promesa del §1; y al `stop`, el `progress` final con lo último visto, antes del `ack`
 * final. Sin huecos: el test solo le enseña fotogramas que la tableta mandó.
 */
class ScriptedPc(
    private val script: List<PcEvent>,
    private val analyzer: PcEvent.Analyzer,
) {
    private var cursor = 0
    private var promised: Long? = null
    private var seen: Long? = null

    /** La conexión acaba de abrirse y el PC aceptó la cabecera. */
    fun connect(channel: FakeLiveChannel) {
        channel.pcSends(analyzer)
        channel.beforeFinalAck = { stopped -> seen?.let { stopped.pcSends(PcEvent.Progress(it)) } }
    }

    /** El PC recibió un fotograma de [ptsMicros]. */
    fun saw(
        channel: FakeLiveChannel,
        ptsMicros: Long,
    ) {
        seen = ptsMicros
        while (cursor < script.size && instantOf(script[cursor]) <= ptsMicros) channel.pcSends(script[cursor++])
        val promise = minOf(ptsMicros, script.getOrNull(cursor)?.let(::startOf) ?: Long.MAX_VALUE)
        if (promised.let { it == null || promise > it }) {
            channel.pcSends(PcEvent.Progress(promise))
            promised = promise
        }
    }

    private fun instantOf(event: PcEvent): Long = when (event) {
        is PcEvent.Rep -> event.rep.endMicros
        is PcEvent.Load -> event.reading.atMicros
        else -> error("un guion solo trae rep y load: $event")
    }

    private fun startOf(event: PcEvent): Long = when (event) {
        is PcEvent.Rep -> event.rep.startMicros
        is PcEvent.Load -> event.reading.atMicros
        else -> error("un guion solo trae rep y load: $event")
    }
}

/** Una grabación con el canal del directo del principio: lo que hace falta para mirar su sesión en vivo desde fuera. */
class LiveRig(
    val world: StrengthWorld,
    val channel: FakeLiveChannel,
    val recording: LiveRecording,
) {
    val live: LiveSession
        get() = recording.live

    val view: LiveView
        get() = live.view.value

    val phase: LivePhase
        get() = view.phase

    val sessionId: String
        get() = recording.sessionId

    /** Lo que manda el PC por la conexión del principio. */
    fun pc(vararg events: PcEvent) = channel.pcSends(*events)

    fun sets(): List<StrengthSetRecord> = world.liveStore.setsOfSession(sessionId)

    fun doubts(): List<StrengthDoubtRecord> = world.liveStore.doubtsOfSession(sessionId)

    fun row(): StrengthSessionRecord = world.sessions.row(sessionId)

    /** La cámara graba un fotograma en [ptsMicros], que sale por el directo si se puede. */
    fun frame(
        ptsMicros: Long,
        key: Boolean = false,
    ) {
        world.camera.frame(ptsMicros, key)
    }
}

/**
 * Empieza a grabar con el directo abierto, la configuración y el primer fotograma, clave, en el 0; y el PC manda
 * [analyzer], si lo hay, como hace en cuanto acepta la cabecera.
 */
suspend fun TestScope.liveRig(
    world: StrengthWorld = StrengthWorld(),
    analyzer: PcEvent.Analyzer? = ANALYZER,
): LiveRig {
    val channel = world.liveChannel()
    val recording = world.start(DEVICE, backgroundScope)
    world.camera.config()
    world.camera.frame(0, key = true)
    analyzer?.let { channel.pcSends(it) }
    runCurrent()
    return LiveRig(world, channel, recording)
}

/**
 * Empieza a grabar con el directo abierto y un [ScriptedPc] que reproduce [script] con [analyzer] por la conexión del
 * principio; el PC todavía no ha visto ningún fotograma más que el clave del 0.
 */
suspend fun TestScope.scriptedRig(
    script: List<PcEvent>,
    analyzer: PcEvent.Analyzer = ANALYZER,
    world: StrengthWorld = StrengthWorld(),
): Pair<LiveRig, ScriptedPc> {
    val rig = liveRig(world, analyzer = null)
    val pc = ScriptedPc(script, analyzer)
    pc.connect(rig.channel)
    runCurrent()
    return rig to pc
}

/**
 * Graba un fotograma por segundo, del 1 al [seconds], y el PC de pega ve los que van hasta [seenUpTo]: lo que manda
 * por cada uno llega a la sesión en vivo antes del siguiente. [each] corre tras cada segundo, con su número.
 */
fun TestScope.play(
    rig: LiveRig,
    pc: ScriptedPc,
    seconds: Int,
    seenUpTo: Int = seconds,
    each: (Int) -> Unit = {},
) {
    for (second in 1..seconds) {
        rig.frame(second * SECOND)
        if (second <= seenUpTo) pc.saw(rig.channel, second * SECOND)
        each(second)
        runCurrent()
    }
}

/** Los pitidos de [live] desde ahora, todos y en su orden. */
fun TestScope.signalsOf(live: LiveSession): List<LiveSignal> {
    val heard = mutableListOf<LiveSignal>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { live.signals.collect { heard += it } }
    return heard
}

/** La duda pendiente o no de [kind] de la serie [setId]. */
fun List<StrengthDoubtRecord>.of(
    setId: String,
    kind: DoubtKind,
): StrengthDoubtRecord = single { it.setId == setId && it.kind == kind }
