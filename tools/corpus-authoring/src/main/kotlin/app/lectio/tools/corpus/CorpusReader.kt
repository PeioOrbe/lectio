package app.lectio.tools.corpus

import app.lectio.core.model.corpus.CorpusQuestion
import app.lectio.core.model.corpus.CorpusQuestionSet
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.core.model.corpus.CorpusText
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Lo que sale de intentar leer un fichero del corpus. */
sealed interface ReadOutcome {
    val file: Path

    /** Se pudo leer. [fileFindings] son los defectos de codificación, que no impiden validar. */
    data class Parsed(
        override val file: Path,
        val doc: CorpusText,
        val source: String,
        val fileFindings: List<Finding>,
    ) : ReadOutcome

    /** No se pudo leer. [findings] dice **todo** lo que está mal, no solo lo primero. */
    data class Unreadable(
        override val file: Path,
        val findings: List<Finding>,
    ) : ReadOutcome
}

/**
 * Lee ficheros del corpus. Su trabajo delicado es el fallo: con el lector estricto, una clave mal
 * escrita en el tercer ítem deja invisibles los catorce restantes, y editar un fichero de 168 ítems
 * de uno en uno es el ciclo de trabajo normal al escribir el corpus, no un caso raro. Por eso,
 * cuando el análisis estricto falla, vuelve a recorrer el JSON como árbol y dice **todas** las
 * claves que sobran, las que faltan y los recuentos que no cuadran, con su ruta.
 */
object CorpusReader {

    /** Permisivo a propósito: solo para diagnosticar lo que el estricto ya rechazó. */
    private val lenient = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /** Los ficheros del corpus que cuelgan de una ruta, ordenados para que el informe sea estable. */
    fun collect(root: Path): List<Path> = when {
        !Files.exists(root) -> emptyList()
        root.isDirectory() -> Files.walk(root).use { stream ->
            stream.filter { it.extension == "json" }.sorted().toList()
        }
        else -> listOf(root)
    }

    fun read(path: Path): ReadOutcome {
        val bytes = Files.readAllBytes(path)
        val findings = mutableListOf<Finding>()
        val name = path.name

        if (bytes.size >= BOM.size && BOM.indices.all { bytes[it] == BOM[it] }) {
            return ReadOutcome.Unreadable(
                path,
                listOf(error("TEXT_UNITS", "«$name» empieza con BOM: el corpus es UTF-8 sin BOM")),
            )
        }
        val source = String(bytes, StandardCharsets.UTF_8)
        if (source.contains('\r')) {
            findings += error("TEXT_UNITS", "«$name» tiene finales de línea CRLF: el corpus es LF")
        }

        return runCatching { CorpusSchema.parse(source) }.fold(
            // Las dos comprobaciones de contenido van sobre el texto **ya decodificado**, no sobre
            // el JSON: un emoji o una descomposición escritos con escapes son ASCII puro en el
            // fichero, así que mirando la fuente pasarían de largo. Y es el caso normal, no el
            // raro: `json.dumps` de Python escapa así por omisión, y el corpus se redacta con ayuda.
            onSuccess = { ReadOutcome.Parsed(path, it, source, findings + content(name, it)) },
            onFailure = { cause ->
                // Sin documento no queda más que mirar la fuente, que es mejor que no mirar nada.
                ReadOutcome.Unreadable(path, findings + content(name, source) + explain(name, source, cause))
            },
        )
    }

    /** NFC y BMP sobre todas las cadenas de un documento leído. */
    private fun content(
        name: String,
        doc: CorpusText,
    ): List<Finding> = content(
        name,
        buildString {
            append(doc.title).append(doc.attribution).append(doc.text)
            doc.questionSets.forEach { set ->
                set.questions.forEach { q ->
                    append(q.stem)
                    q.options.forEach { append(it) }
                    q.notes?.let { append(it) }
                }
            }
        },
    )

    private fun content(
        name: String,
        decoded: String,
    ): List<Finding> {
        val out = mutableListOf<Finding>()
        if (Normalizer.normalize(decoded, Normalizer.Form.NFC) != decoded) {
            // No se normaliza: hacerlo desplazaría los offsets y validaríamos otro texto.
            out += error("TEXT_UNITS", "«$name» no está en NFC. No se normaliza aquí: los offsets se moverían")
        }
        val outsideBmp = decoded.count { it.isSurrogate() }
        if (outsideBmp > 0) {
            out += error(
                "TEXT_UNITS",
                "«$name» trae $outsideBmp caracteres fuera del BMP: con pares subrogados, «índice de String» " +
                    "y «carácter» dejan de ser lo mismo y los offsets se vuelven ambiguos",
            )
        }
        return out
    }

    /**
     * Por qué no se pudo leer, con todo lo que se ve de una pasada. Empieza por el mensaje del
     * lector, que suele nombrar la clave, y sigue recorriendo el árbol a mano.
     */
    private fun explain(
        name: String,
        source: String,
        cause: Throwable,
    ): List<Finding> {
        val out = mutableListOf(
            error("SCHEMA", "«$name» no encaja en el esquema v1: ${cause.message?.lines()?.first().orEmpty()}"),
        )
        val root = runCatching { lenient.parseToJsonElement(source) as? JsonObject }.getOrNull()
        if (root == null) {
            out += error("SCHEMA", "«$name» no es un objeto JSON válido")
            return out
        }

        out += unknownKeys(root, TEXT_KEYS, "raíz")
        out += missingKeys(root, TEXT_REQUIRED, "raíz")
        val sets = root["questionSets"] as? JsonArray ?: JsonArray(emptyList())
        sets.forEachIndexed { i, element ->
            val set = element as? JsonObject ?: return@forEachIndexed
            val where = "questionSets[$i]"
            out += unknownKeys(set, SET_KEYS, where)
            out += missingKeys(set, SET_REQUIRED, where)
            val questions = set["questions"] as? JsonArray ?: return@forEachIndexed
            questions.forEachIndexed { j, q ->
                val item = q as? JsonObject ?: return@forEachIndexed
                val label = item["id"]?.toString()?.trim('"') ?: "$where.questions[$j]"
                out += unknownKeys(item, QUESTION_KEYS, label)
                out += missingKeys(item, QUESTION_REQUIRED, label)
            }
        }
        return out
    }

    private fun unknownKeys(
        obj: JsonObject,
        known: Set<String>,
        where: String,
    ): List<Finding> = obj.keys.filter { it !in known }.map {
        error(
            "SCHEMA",
            "clave desconocida «$it» en $where. El lector es estricto a propósito: una clave " +
                "que se ignorase podría ser un «trap» mal tecleado, y esa trampa contaría en la comprensión",
        )
    }

    private fun missingKeys(
        obj: JsonObject,
        required: Set<String>,
        where: String,
    ): List<Finding> = required.filter { it !in obj.keys }.map { error("SCHEMA", "falta la clave «$it» en $where") }

    private fun error(
        rule: String,
        message: String,
    ) = Finding(rule, Severity.ERROR, Scope.Corpus, message)

    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    // Los nombres salen del propio serializador, así que no pueden quedarse atrás del esquema.
    private val TEXT_KEYS = CorpusText.serializer().descriptor.let { d ->
        (0 until d.elementsCount).map { d.getElementName(it) }.toSet()
    }
    private val TEXT_REQUIRED = CorpusText.serializer().descriptor.let { d ->
        (0 until d.elementsCount).filterNot { d.isElementOptional(it) }.map { d.getElementName(it) }.toSet()
    }
    private val SET_KEYS = CorpusQuestionSet.serializer().descriptor.let { d ->
        (0 until d.elementsCount).map { d.getElementName(it) }.toSet()
    }
    private val SET_REQUIRED = CorpusQuestionSet.serializer().descriptor.let { d ->
        (0 until d.elementsCount).filterNot { d.isElementOptional(it) }.map { d.getElementName(it) }.toSet()
    }
    private val QUESTION_KEYS = CorpusQuestion.serializer().descriptor.let { d ->
        (0 until d.elementsCount).map { d.getElementName(it) }.toSet()
    }
    private val QUESTION_REQUIRED = CorpusQuestion.serializer().descriptor.let { d ->
        (0 until d.elementsCount).filterNot { d.isElementOptional(it) }.map { d.getElementName(it) }.toSet()
    }
}
