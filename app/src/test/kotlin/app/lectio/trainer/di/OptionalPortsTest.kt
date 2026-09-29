package app.lectio.trainer.di

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import org.junit.Test

/**
 * **Un puerto con valor por defecto se olvida en silencio.**
 *
 * `:domain` es Kotlin puro y sus casos de uso se construyen a mano en los módulos de Hilt de `:app`.
 * Cuando un puerto llega con `= null` —para no romper a quien ya construye la clase—, quien escribe el
 * proveedor puede dejarlo fuera **y seguir compilando**: la clase se queda sin él, se comporta como si
 * ese dato no existiera y nada falla. Es lo que pasó con `TransferRepository`, el puerto del criterio
 * del nivel 7: `ObserveLevelStatus` y `ApplySessionOutcome` lo recibían a null y la prueba de
 * transferencia entraba siempre como **no superada**, sin que ninguna guarda lo viera (fase 8, capa D).
 *
 * Esta guarda mira el **fuente** de las dos partes, como `ReachableDestinationsTest`: saca de `:domain`
 * qué constructores dejan un puerto a null y exige que el `@Provides` que construye esa clase pida ese
 * puerto entre sus parámetros. Sobre lo compilado no se vería: un parámetro omitido y uno pasado dejan
 * la misma llamada al constructor sintético.
 *
 * **Lo que no cubre**, dicho para que nadie lo dé por cubierto: los constructores escritos en una sola
 * línea, que aquí no hay ninguno con puertos; y los puertos que no se llaman `…Repository`.
 */
class OptionalPortsTest {

    @Test
    fun ningunProveedorDejaFueraUnPuertoOpcional() {
        val ports = optionalPorts()
        withClue("ningún caso de uso de :domain deja un puerto a null: esta guarda ya no mira nada y sobra") {
            ports.keys.shouldNotBeEmpty()
        }
        val violations = violationsIn(providerSource(), ports)
        withClue("proveedores que construyen un caso de uso sin su puerto opcional: $violations") {
            violations.shouldBeEmpty()
        }
    }

    /**
     * **La guarda caza de verdad**, comprobado quitando el puerto del proveedor en vez de confiando en
     * que una lista vacía signifique algo: sin `TransferRepository` entre los parámetros, los dos
     * proveedores que lo construyen tienen que salir señalados.
     */
    @Test
    fun laGuardaCazaUnProveedorSinSuPuerto() {
        val mutated = providerSource().replace(": TransferRepository", ": Removed")
        withClue("con el puerto fuera del proveedor la guarda tiene que fallar: si no, no mira") {
            violationsIn(mutated, optionalPorts()).shouldNotBeEmpty()
        }
    }

    /** Los proveedores que construyen una de [ports] sin pedir alguno de sus puertos, con su nombre. */
    private fun violationsIn(
        source: String,
        ports: Map<String, Set<String>>,
    ): List<String> = source.split(PROVIDES).drop(1).flatMap { provider ->
        ports
            .filterKeys { useCase -> provider.contains("$useCase(") }
            .flatMap { (useCase, types) ->
                types.filterNot { provider.contains(": $it") }.map { "$useCase, sin $it" }
            }
    }

    /**
     * Qué constructor de `:domain` deja algún puerto a null, y de qué tipo. Se lee del fuente: el valor
     * por defecto es justo lo que no se ve desde fuera.
     */
    private fun optionalPorts(): Map<String, Set<String>> {
        val source = sourceOf("domain/src/main/kotlin")
        withClue("no se leyó ningún fuente de :domain: la guarda estaría pasando en vacío") {
            source.isBlank() shouldBe false
        }
        return CONSTRUCTOR.findAll(source)
            .associate { match ->
                match.groupValues[1] to OPTIONAL_PORT.findAll(match.groupValues[2])
                    .map { it.groupValues[1] }
                    .toSet()
            }
            .filterValues { it.isNotEmpty() }
    }

    /** Los módulos de Hilt de `:app`, sin comentarios: una clase nombrada en un KDoc no la construye. */
    private fun providerSource(): String {
        val source = sourceOf("app/src/main/kotlin/app/lectio/trainer/di")
        withClue("no se leyó ningún módulo de Hilt: la guarda estaría pasando en vacío") {
            source.isBlank() shouldBe false
        }
        return source.replace(BLOCK_COMMENT, "").replace(LINE_COMMENT, "")
    }

    /** Todo el Kotlin de [path], relativo a la raíz del repositorio, concatenado. */
    private fun sourceOf(path: String): String {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        return File(dir, path).walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
    }

    private companion object {
        /** `class X(` en su línea hasta el `)` en la columna 0: el bloque de parámetros, en el grupo 2. */
        val CONSTRUCTOR = Regex("""^(?:\w+ )*class (\w+)\(\s*\n([\s\S]*?)^\)""", RegexOption.MULTILINE)

        /** Un puerto con valor por defecto: `transfers: TransferRepository? = null,`. */
        val OPTIONAL_PORT = Regex("""\w+: (\w+Repository)\? = null""")

        val PROVIDES = Regex("""@Provides""")
        val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")
        val LINE_COMMENT = Regex("""//[^\n]*""")
    }
}
