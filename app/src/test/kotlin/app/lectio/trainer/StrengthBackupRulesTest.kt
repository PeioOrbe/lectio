package app.lectio.trainer

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/**
 * **La fuerza viaja entera a otro dispositivo** (fase 12, docs/03 §7, docs/09 G758): `strength.db`, con sus ficheros
 * auxiliares de SQLite, y `strength_settings.pb`, en los tres destinos de las dos reglas de respaldo. Es pequeña —unas
 * filas por serie— y no hay otra copia de ella, al revés que `timing.db`, que se queda fuera de la nube por volumen.
 *
 * Los dos XML no tienen ningún `<include>`, así que lo que no se excluye viaja: hoy no hay que tocarlos. Esta guarda
 * existe para que mañana una exclusión demasiado ancha —`databases/` entera, o un `datastore/` que se lleve también
 * los ajustes de la fuerza— no deje la fuerza fuera sin que nada falle.
 *
 * **Es una clase aparte de `BackupRulesTest` a propósito** (G763): la fase 11 amplía aquella con sus tablas, y esta
 * evita el conflicto. La lógica que lee el efecto de las reglas es la misma —una ruta viaja si ninguna exclusión la
 * cubre y, con `include`, alguno la incluye—, y la capa G de la fase 12 puede juntarlas.
 *
 * **Lo que no cubre**: la grabación de la capa B, que vive en `noBackupFilesDir/strength/` (G782), fuera de los
 * dominios de estas reglas: es Android quien deja fuera `no_backup/`, no estos ficheros.
 */
class StrengthBackupRulesTest {

    @Test
    fun laBaseDeLaFuerzaYSusAjustesViajanALosTresDestinos() {
        val destinos = destinations()
        withClue("se esperaban los tres destinos: full-backup-content, cloud-backup y device-transfer") {
            destinos.map { it.first }.toSet() shouldBe setOf(FULL_BACKUP, CLOUD_BACKUP, DEVICE_TRANSFER)
        }
        val missing = destinos.flatMap { (name, rules) ->
            MUST_TRAVEL.filterNot { rules.backsUp(it) }.map { "$it no viaja en $name" }
        }
        withClue("la fuerza tiene que viajar entera (G758):\n${missing.joinToString("\n")}") {
            missing.shouldBeEmpty()
        }
    }

    @Test
    fun laGuardaVeUnaExclusionQueSeLlevaLaBaseDeLaFuerza() {
        val rules = rulesOf(
            """
            <full-backup-content>
                <exclude domain="database" path="strength.db" />
            </full-backup-content>
            """.trimIndent(),
        ).single().second
        rules.backsUp(STRENGTH_DB) shouldBe false
        withClue("una exclusión de la base deja fuera solo la base, no sus ajustes") {
            rules.backsUp(STRENGTH_SETTINGS) shouldBe true
        }
    }

    private data class Rule(val path: String) {
        fun covers(target: String): Boolean =
            path.isEmpty() || target == path || target.startsWith(path.trimEnd('/') + "/")
    }

    private data class Rules(val includes: List<Rule>, val excludes: List<Rule>) {
        fun backsUp(target: String): Boolean = (includes.isEmpty() || includes.any { it.covers(target) }) &&
            excludes.none { it.covers(target) }
    }

    private fun destinations(): List<Pair<String, Rules>> =
        rulesOf(xmlFile(BACKUP_RULES).readText()) + rulesOf(xmlFile(DATA_EXTRACTION_RULES).readText())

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
            section.tagName to Rules(includes = section.rules("include"), excludes = section.rules("exclude"))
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

        const val STRENGTH_DB = "databases/strength.db"
        const val STRENGTH_SETTINGS = "files/datastore/strength_settings.pb"

        /** La base con sus tres auxiliares de SQLite, y los ajustes: viajan juntos o la base vuelve a medias. */
        val MUST_TRAVEL = listOf(
            STRENGTH_DB,
            "$STRENGTH_DB-wal",
            "$STRENGTH_DB-shm",
            "$STRENGTH_DB-journal",
            STRENGTH_SETTINGS,
        )

        val DOMAIN_DIRS = mapOf(
            "root" to "",
            "file" to "files/",
            "database" to "databases/",
            "sharedpref" to "shared_prefs/",
        )
    }
}
