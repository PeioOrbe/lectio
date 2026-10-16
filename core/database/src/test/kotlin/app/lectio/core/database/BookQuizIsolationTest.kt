package app.lectio.core.database

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * La guarda de aislamiento del cuestionario del libro (fase 9). El cuestionario **no es una medida**, y
 * lo que lo garantiza no es un filtro que alguien tenga que acordarse de poner sino **que no haya camino**:
 * sus respuestas viven en `book_quiz_item` y ninguna consulta las mezcla con lo que mide, y lo que se
 * enseñó se congela y ninguna consulta lo reescribe. Eso no se puede comprobar por reflexión —las
 * anotaciones de Room son `BINARY` y no llegan al tiempo de ejecución, así que un test que las buscara
 * saldría verde sobre una lista vacía—, así que este lee los ficheros de los DAO, como la guarda del
 * preregistro de `ExperimentDaoTest`.
 *
 * Lo que vigila:
 * 1. `book_quiz` y sus dos entidades **solo aparecen en `BookQuizDao.kt`**: un segundo DAO con acceso a
 *    estas tablas sería un segundo sitio por donde reescribirlas.
 * 2. `BookQuizDao.kt` **no nombra `session`, `session_step`, `answer` ni las del adaptativo** en un
 *    `FROM`, un `JOIN`, un `INTO` ni un `UPDATE`, ni sus entidades (un `@Insert` de una `AnswerEntity` no
 *    nombra la tabla y escribe igual). Y solo escribe en sus dos tablas, sin borrar nada.
 * 3. **Ningún `@Update`, `@Upsert`, `@Delete` ni `REPLACE`**, escrito como se escriba.
 * 4. Los `UPDATE` sobre `book_quiz_item` asignan **solo** las cuatro columnas de la respuesta, y los de
 *    `book_quiz` solo `completedAt`: ni el enunciado, ni las opciones, ni la permutación, ni la correcta,
 *    ni la semilla, ni el alcance tienen camino de reescritura.
 *
 * El SQL se lee de los literales de cadena, con las concatenaciones (`"…" + "…"`) unidas antes: una
 * columna escondida detrás de un salto de literal cuenta igual. Y sin distinguir mayúsculas, porque a
 * SQLite le da igual. **La guarda se prueba a sí misma**: cada forma de abrir un boquete se inyecta en el
 * código y tiene que ponerla en rojo.
 */
class BookQuizIsolationTest : StringSpec({

    "el código de hoy no tiene ningún camino que mezcle o reescriba el cuestionario del libro" {
        val sources = daoSources()
        withClue("sin el DAO del cuestionario delante este test no comprueba nada") {
            sources shouldContainKey DAO_FILE
        }

        violationsOf(sources).shouldBeEmpty()

        withClue("la guarda ve de verdad los dos UPDATE del DAO: si no los viera, pasaría sobre nada") {
            updatedColumns(sources.getValue(DAO_FILE), "book_quiz_item") shouldBe ANSWER_COLUMNS
            updatedColumns(sources.getValue(DAO_FILE), "book_quiz") shouldBe setOf("completedAt")
        }
    }

    "inyectar un UPDATE book_quiz_item SET stem la pone en rojo" {
        val mutate = withQuery("UPDATE book_quiz_item SET stem = :stem WHERE quizId = :quizId AND orderIndex = :i")

        withClue("lo congelado tendría por dónde reescribirse") {
            violationsOf(mutate(daoSources())) shouldContain "$DAO_FILE reescribe book_quiz_item.stem"
        }
    }

    "cada forma de abrir un boquete la pone en rojo" {
        val sources = daoSources()
        MUTATIONS.forEach { (description, mutate) ->
            withClue(description) {
                violationsOf(mutate(sources)).shouldNotBeEmpty()
            }
        }
    }
})

/** Las cuatro columnas de la respuesta: lo único de `book_quiz_item` que se escribe después de crearla. */
private val ANSWER_COLUMNS = setOf("selectedIndex", "isCorrect", "responseMillis", "answeredAt")

private const val DAO_DIR = "core/database/src/main/kotlin/app/lectio/core/database/dao"

private const val DAO_FILE = "BookQuizDao.kt"

/** Las tablas de lo que mide, que el cuestionario no puede ni leer ni escribir (docs/03 §2). */
private val MEASUREMENT_TABLES = setOf("session", "session_step", "answer")
private const val ADAPTIVE_PREFIX = "adaptive_"

/** Las entidades de esas tablas: un `@Insert` o un `@Delete` de una de ellas escribe sin nombrar la tabla. */
private val MEASUREMENT_ENTITY = Regex("""\b(AnswerEntity|SessionEntity|SessionStepEntity|Adaptive\w*Entity)\b""")

/** Las dos únicas tablas que el DAO del cuestionario puede escribir. */
private val OWN_TABLES = setOf("book_quiz", "book_quiz_item")

private val OWN_ENTITY = Regex("""\bBookQuiz(Item)?Entity\b""")

/** `@Update` y `@Upsert` reescriben la fila entera; `@Delete` la borra, y en estas tablas nada se borra. */
private val ROW_WRITING_ANNOTATION = Regex("""@(Update|Upsert|Delete)\b""")

/** `REPLACE` escrito de cualquier forma: la estrategia de `@Insert` o `INSERT OR REPLACE` en SQL. */
private val REPLACE_STRATEGY = Regex("""\bREPLACE\b""", RegexOption.IGNORE_CASE)

/** La tabla que sigue a cada `FROM`, `JOIN`, `INTO` o `UPDATE` de un literal, con o sin comillas invertidas. */
private val NAMED_TABLE = Regex(
    """\b(?:FROM|JOIN|INTO|UPDATE)\s+(?:OR\s+\w+\s+)?`?(\w+)`?""",
    RegexOption.IGNORE_CASE,
)

/** Las tablas en las que escribe un literal. */
private val WRITTEN_TABLE = Regex(
    """\b(?:INSERT\s+(?:OR\s+\w+\s+)?INTO|UPDATE(?:\s+OR\s+\w+)?|DELETE\s+FROM)\s+`?(\w+)`?""",
    RegexOption.IGNORE_CASE,
)

private val DELETE_STATEMENT = Regex("""\bDELETE\s+FROM\b""", RegexOption.IGNORE_CASE)

/** Un `UPDATE` con su tabla y su cláusula `SET`, hasta el `WHERE` o el final del literal. */
private val UPDATE_STATEMENT = Regex(
    """\bUPDATE\s+(?:OR\s+\w+\s+)?`?(\w+)`?\s+SET\b(.*?)(?:\bWHERE\b|$)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)

/** Cada `columna =` de una cláusula `SET`, que pueden ser varias separadas por comas. */
private val ASSIGNED_COLUMN = Regex("""`?(\w+)`?\s*=""")

/** Un literal de triple comilla (el SQL de varias líneas). Con `"{3}` para no cerrar este mismo literal. */
private val TRIPLE_QUOTED = Regex("\"{3}(.*?)\"{3}", RegexOption.DOT_MATCHES_ALL)

/** Dos literales de una comilla unidos con `+`: se juntan en uno antes de leerlos. */
private val CONCATENATION = Regex("\"\\s*\\+\\s*\"")

private val SINGLE_QUOTED = Regex("\"((?:\\\\.|[^\"\\\\])*)\"")

/** El DAO ajeno donde se inyectan las mutaciones que prueban la regla 1. */
private const val OTHER_DAO = "Daos.kt"

/**
 * Las formas de abrir un boquete, cada una con lo que rompe. Se añaden al final del código porque la
 * guarda mira el texto entero: dónde caigan no cambia nada.
 */
private val MUTATIONS: List<Pair<String, (Map<String, String>) -> Map<String, String>>> = listOf(
    "una segunda columna escondida detrás de un salto de literal" to
        withQuery("UPDATE book_quiz_item SET isCorrect = :c, \" + \"correctIndex = :i WHERE quizId = :q"),
    "un UPDATE en minúsculas, que a SQLite le da igual" to
        withQuery("update book_quiz_item set options = :o where quizId = :q"),
    "reescribir el alcance congelado del cuestionario" to
        withQuery("UPDATE book_quiz SET chunksRead = :n WHERE id = :id"),
    "un @Update de la pregunta entera" to
        withLine("@Update suspend fun rewrite(item: BookQuizItemEntity)"),
    "un @Insert con REPLACE, que borra la fila y la vuelve a escribir" to
        withLine("@Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(items: List<BookQuizItemEntity>)"),
    "borrar las preguntas de un cuestionario" to
        withQuery("DELETE FROM book_quiz_item WHERE quizId = :q"),
    "leer las respuestas de las sesiones" to
        withQuery("SELECT COUNT(*) FROM answer AS a JOIN book_quiz_item AS i ON i.questionId = a.questionId"),
    "cruzar con los pasos de una sesión" to
        withQuery("SELECT i.* FROM book_quiz_item AS i JOIN session_step AS s ON s.questionSetId = i.questionSetId"),
    "tocar el estado del adaptativo" to
        withQuery("UPDATE adaptive_state SET observationCount = observationCount + 1"),
    "escribir una respuesta de sesión sin nombrar la tabla" to
        withLine("@Insert suspend fun leak(answers: List<AnswerEntity>)"),
    "escribir en una tabla ajena, aunque no sea de lo que mide" to
        withQuery("UPDATE question SET stem = :s WHERE id = :id"),
    "un segundo DAO con acceso a las preguntas congeladas" to
        withQuery("UPDATE book_quiz_item SET selectedIndex = NULL WHERE quizId = :q", file = OTHER_DAO),
    "un segundo DAO que inserta la entidad sin nombrar la tabla" to
        withLine("@Insert suspend fun x(quiz: BookQuizEntity)", file = OTHER_DAO),
)

/** Una consulta más en [file], con [sql] tal cual dentro de su literal. */
private fun withQuery(
    sql: String,
    file: String = DAO_FILE,
): (Map<String, String>) -> Map<String, String> = withLine("@Query(\"$sql\") suspend fun mutant(): Int", file)

/** Una línea de código más al final de [file]. */
private fun withLine(
    line: String,
    file: String = DAO_FILE,
): (Map<String, String>) -> Map<String, String> = { sources ->
    sources.withCode(file) { code -> code + "\n" + line }
}

/**
 * Lo que puede escribir un `UPDATE` en cada tabla del cuestionario: las cuatro columnas de la respuesta en
 * la pregunta, y la entrega en el cuestionario. Todo lo demás es lo congelado.
 */
private val WRITABLE_COLUMNS = mapOf(
    "book_quiz_item" to ANSWER_COLUMNS,
    "book_quiz" to setOf("completedAt"),
)

/** Lo que incumple la guarda en [sources] (código sin comentarios por nombre de fichero); vacío si nada. */
private fun violationsOf(sources: Map<String, String>): List<String> {
    val code = sources[DAO_FILE] ?: return listOf("no está $DAO_FILE")
    return sources.flatMap { (file, other) -> foreignAccessIn(file, other) + frozenRewritesIn(file, other) } +
        measurementAccessIn(code) +
        (MEASUREMENT_ENTITY.findAll(code) + ROW_WRITING_ANNOTATION.findAll(code) + REPLACE_STRATEGY.findAll(code))
            .map { "$DAO_FILE usa ${it.value}" }
}

/** Regla 1: fuera de [DAO_FILE], ni la tabla ni sus entidades. */
private fun foreignAccessIn(
    file: String,
    code: String,
): List<String> = when {
    file == DAO_FILE -> emptyList()
    else -> listOfNotNull("$file nombra book_quiz".takeIf { "book_quiz" in code }) +
        OWN_ENTITY.findAll(code).map { "$file usa ${it.value}" }
}

/** Regla 4, en cualquier fichero: un `UPDATE` sobre el cuestionario que asigne algo congelado. */
private fun frozenRewritesIn(
    file: String,
    code: String,
): List<String> = updatesOf(code).flatMap { (table, columns) ->
    WRITABLE_COLUMNS[table]?.let { writable -> (columns - writable).map { "$file reescribe $table.$it" } }.orEmpty()
}

/** Regla 2, en [DAO_FILE]: las tablas de lo que mide, escribir fuera de las suyas y borrar. */
private fun measurementAccessIn(code: String): List<String> = sqlLiteralsOf(code).flatMap { literal ->
    val named = NAMED_TABLE.findAll(literal).map { it.groupValues[1].lowercase() }
        .filter { it in MEASUREMENT_TABLES || it.startsWith(ADAPTIVE_PREFIX) }
        .map { "$DAO_FILE nombra la tabla $it" }
    val written = WRITTEN_TABLE.findAll(literal).map { it.groupValues[1].lowercase() }
        .filterNot { it in OWN_TABLES }
        .map { "$DAO_FILE escribe en $it" }
    val deleted = listOfNotNull("$DAO_FILE borra: «$literal»".takeIf { DELETE_STATEMENT.containsMatchIn(literal) })
    named.toList() + written.toList() + deleted
}

/** Cada `UPDATE` de [code]: su tabla, en minúsculas, y las columnas que asigna. */
private fun updatesOf(code: String): List<Pair<String, Set<String>>> = sqlLiteralsOf(code)
    .flatMap { sql -> UPDATE_STATEMENT.findAll(sql).toList() }
    .map { update ->
        update.groupValues[1].lowercase() to
            ASSIGNED_COLUMN.findAll(update.groupValues[2]).map { it.groupValues[1] }.toSet()
    }

/** Las columnas que asignan los `UPDATE` de [code] sobre [table]. */
private fun updatedColumns(
    code: String,
    table: String,
): Set<String> = updatesOf(code).filter { it.first == table }.flatMap { it.second }.toSet()

/**
 * El contenido de cada literal de cadena de [code]: primero los de triple comilla, y después los de una,
 * con las concatenaciones ya unidas para que un `"… SET a = :a, " + "b = :b WHERE …"` se lea entero.
 */
private fun sqlLiteralsOf(code: String): List<String> {
    val tripleQuoted = TRIPLE_QUOTED.findAll(code).map { it.groupValues[1] }.toList()
    val rest = TRIPLE_QUOTED.replace(code, " ").replace(CONCATENATION, "")
    return tripleQuoted + SINGLE_QUOTED.findAll(rest).map { it.groupValues[1] }.toList()
}

private fun Map<String, String>.withCode(
    file: String,
    mutate: (String) -> String,
): Map<String, String> = this + (file to mutate(getValue(file)))

/**
 * El código —sin comentarios— de **todos** los DAO de la base, por su nombre de fichero. Son todos y no
 * solo [DAO_FILE] porque una consulta que reescribiera lo congelado vale igual escrita en otro DAO, y el
 * KDoc se quita porque ahí las palabras `UPDATE`, `session` o `REPLACE` salen justo para decir que no se
 * usan.
 */
private fun daoSources(): Map<String, String> {
    var dir = File("").absoluteFile
    while (!File(dir, "settings.gradle.kts").isFile) {
        dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
    }
    val daos = File(dir, DAO_DIR).listFiles { file: File -> file.extension == "kt" }
        ?: error("el directorio de los DAO tiene que estar donde dice $DAO_DIR")
    return daos.associate { it.name to withoutComments(it.readText()) }
}

private fun withoutComments(source: String): String = source
    .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ")
    .replace(Regex("""//[^\n]*"""), " ")
