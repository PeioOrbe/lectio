package app.lectio.feature.strength

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull

/**
 * La velocidad en cm/s del registro solo con escala (L2-5, que decide el motor): la sesión tiene que haber congelado el
 * disco de 20 kg con su diámetro. Las capturas de la maqueta la enseñan porque sus fixtures lo congelan
 * ([MEASURED_CONFIG]); con el inventario de fábrica, sin ningún diámetro, ninguna serie dice cm/s.
 */
class SessionLogMappingTest : StringSpec({

    "con el diámetro del disco de 20 kg congelado, la velocidad sale; sin él, en ninguna serie" {
        val measured = logView(mockupLog()).groups.flatMap { it.sets }.map { it.velocityCmPerS }
        withClue("la maqueta, con sus discos medidos: hay series con velocidad") {
            measured.filterNotNull().shouldNotBeEmpty()
        }

        val unscaled = logView(mockupLog(session = logSession().copy(config = CONFIG)))
        val lines = unscaled.groups.flatMap { it.sets }
        withClue("la misma sesión con el inventario de fábrica: «diámetro sin medir», y ningún cm/s") {
            lines.forEach { it.velocityCmPerS.shouldBeNull() }
            lines.map { it.number } shouldContain 1
        }
    }
})
