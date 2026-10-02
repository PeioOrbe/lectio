package app.lectio.trainer

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/**
 * **Qué viaja a otro móvil y qué no** (docs/03 §5.1), leído de las dos reglas de respaldo de la app:
 * `backup_rules.xml` (Auto Backup hasta Android 11, `full-backup-content`) y `data_extraction_rules.xml`
 * (desde Android 12, con sus dos destinos, `cloud-backup` y `device-transfer`).
 *
 * Lo que tiene que quedar **fuera** de los tres destinos:
 *  - **`files/datastore/export_state.pb`**, la marca de la última copia diaria. Es un hecho del
 *    almacenamiento de otro móvil: si viajara con `lectio.db`, el móvil nuevo vería «ya se copió» y no
 *    escribiría su copia, cuando docs/03 §5.1 (punto 2) pide que un día con actividad acabe copiado.
 *  - **`files/logs/`**, el registro local de fallos: el de otro móvil no dice nada de este.
 *
 * Y lo que tiene que quedar **dentro**, porque es lo que el respaldo existe para salvar: `lectio.db`,
 * meses de sesiones (regla 3), y `files/datastore/user_settings.pb`, los ajustes. Sin esta mitad, una
 * exclusión demasiado ancha —`datastore/` entero, o `file` sin ruta— dejaría pasar la guarda de arriba
 * llevándose los ajustes por delante.
 *
 * Se mira el **efecto** de las reglas y no el texto de una línea: una ruta queda fuera si alguna
 * exclusión la cubre —la misma ruta o un directorio que la contiene—, y dentro si ninguna la cubre y,
 * cuando el destino tiene `include`, alguno la incluye.
 *
 * **Lo que no cubre**: las condiciones del sistema que no están en estos ficheros (el límite de 25 MB de
 * la nube, el cifrado de extremo a extremo que pide `requireFlags`) ni que el manifiesto apunte a estos
 * dos ficheros.
 */
class BackupRulesTest {

    @Test
    fun laMarcaDeLaCopiaDiariaYElRegistroDeFallosNoViajanANingunSitio() {
        val leaks = destinations().flatMap { (name, rules) ->
            MUST_STAY.filter { rules.backsUp(it) }.map { "$name respalda $it" }
        }
        withClue("rutas que tienen que quedar fuera de todo respaldo y no quedan") {
            leaks.shouldBeEmpty()
        }
    }

    @Test
    fun lectioDbYLosAjustesSiViajan() {
        val lost = destinations().flatMap { (name, rules) ->
            MUST_TRAVEL.filterNot { rules.backsUp(it) }.map { "$name deja fuera $it" }
        }
        withClue("lo que el respaldo existe para salvar tiene que seguir dentro") {
            lost.shouldBeEmpty()
        }
    }

    @Test
    fun hayTresDestinosYCadaUnoTieneReglas() {
        withClue("full-backup-content, cloud-backup y device-transfer: si falta uno, la guarda no lo mira") {
            destinations().map { it.first }.toSet() shouldBe setOf(FULL_BACKUP, CLOUD_BACKUP, DEVICE_TRANSFER)
        }
        destinations().forEach { (name, rules) ->
            withClue("$name sin ninguna exclusión: o no se leyó o alguien vació el fichero") {
                rules.excludes.shouldNotBeEmpty()
            }
        }
    }

    /**
     * **La guarda caza de verdad**, comprobado con reglas de mentira en vez de confiando en que una lista
     * vacía signifique algo: sin la exclusión de la marca, la marca viaja; con `datastore/` entero fuera,
     * los ajustes se quedan; y con un `include` que no los nombra, tampoco viajan.
     */
    @Test
    fun laGuardaDistingueLoQueCubreCadaRegla() {
        val withoutMark = rulesOf(
            """<full-backup-content><exclude domain="file" path="logs/" /></full-backup-content>""",
        ).single().second
        withoutMark.backsUp(EXPORT_STATE) shouldBe true
        withoutMark.backsUp(FAILURE_LOG) shouldBe false

        val tooWide = rulesOf(
            """<full-backup-content><exclude domain="file" path="datastore" /></full-backup-content>""",
        ).single().second
        tooWide.backsUp(EXPORT_STATE) shouldBe false
        tooWide.backsUp(USER_SETTINGS) shouldBe false
        tooWide.backsUp(LECTIO_DB) shouldBe true

        val wholeDomain = rulesOf(
            """<full-backup-content><exclude domain="database" path="" /></full-backup-content>""",
        ).single().second
        wholeDomain.backsUp(LECTIO_DB) shouldBe false

        val onlyIncluded = rulesOf(
            """
            <data-extraction-rules><cloud-backup>
              <include domain="database" path="lectio.db" />
            </cloud-backup></data-extraction-rules>
            """.trimIndent(),
        ).single().second
        onlyIncluded.backsUp(LECTIO_DB) shouldBe true
        onlyIncluded.backsUp(USER_SETTINGS) shouldBe false
    }

    /** Una regla, con su ruta completa desde la raíz de los datos de la app: `files/datastore/…`. */
    private data class Rule(val path: String) {
        /** La misma ruta o un directorio que la contiene; una ruta vacía cubre todo su dominio. */
        fun covers(target: String): Boolean =
            path.isEmpty() || target == path || target.startsWith(path.trimEnd('/') + "/")
    }

    private data class Rules(val includes: List<Rule>, val excludes: List<Rule>) {
        fun backsUp(target: String): Boolean = (includes.isEmpty() || includes.any { it.covers(target) }) &&
            excludes.none { it.covers(target) }
    }

    /** Los tres destinos de los dos ficheros de la app, por su nombre. */
    private fun destinations(): List<Pair<String, Rules>> =
        rulesOf(xmlFile(BACKUP_RULES).readText()) + rulesOf(xmlFile(DATA_EXTRACTION_RULES).readText())

    /**
     * Las reglas de un fichero: el propio `full-backup-content` es un destino, y en el formato de
     * Android 12 lo son sus hijos `cloud-backup` y `device-transfer`. Los comentarios no cuentan: el
     * analizador no los da como elementos.
     */
    private fun rulesOf(xml: String): List<Pair<String, Rules>> {
        val root = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(xml.byteInputStream())
            .documentElement
        val sections = if (root.tagName == FULL_BACKUP) {
            listOf(root)
        } else {
            root.childElements().filter { it.tagName == CLOUD_BACKUP || it.tagName == DEVICE_TRANSFER }
        }
        return sections.map { section ->
            section.tagName to Rules(
                includes = section.rules("include"),
                excludes = section.rules("exclude"),
            )
        }
    }

    private fun Element.rules(tag: String): List<Rule> = childElements()
        .filter { it.tagName == tag }
        .map { rule ->
            val base = DOMAIN_DIRS[rule.getAttribute("domain")]
                ?: error("dominio sin traducir en esta guarda: ${rule.getAttribute("domain")}")
            Rule(base + rule.getAttribute("path"))
        }

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    private fun xmlFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        val file = File(dir, "app/src/main/res/xml/$name")
        withClue("$file no existe: la guarda no puede pasar en vacío") { file.isFile shouldBe true }
        return file
    }

    private companion object {
        const val BACKUP_RULES = "backup_rules.xml"
        const val DATA_EXTRACTION_RULES = "data_extraction_rules.xml"

        const val FULL_BACKUP = "full-backup-content"
        const val CLOUD_BACKUP = "cloud-backup"
        const val DEVICE_TRANSFER = "device-transfer"

        const val EXPORT_STATE = "files/datastore/export_state.pb"
        const val FAILURE_LOG = "files/logs/failures.log"
        const val USER_SETTINGS = "files/datastore/user_settings.pb"
        const val LECTIO_DB = "databases/lectio.db"

        val MUST_STAY = listOf(EXPORT_STATE, FAILURE_LOG)
        val MUST_TRAVEL = listOf(LECTIO_DB, USER_SETTINGS)

        /**
         * Dónde empieza cada dominio dentro de los datos de la app. `root` es el directorio de datos
         * entero; los demás, el suyo dentro de él.
         */
        val DOMAIN_DIRS = mapOf(
            "root" to "",
            "file" to "files/",
            "database" to "databases/",
            "sharedpref" to "shared_prefs/",
        )
    }
}
