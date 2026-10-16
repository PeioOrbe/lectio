package app.lectio.data.ingest.epub.fixtures

import java.io.File
import java.util.TreeMap
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Escribe los `.epub` de docs/05 §7 en `src/test/resources/fixtures/` a partir de su árbol en `source/`:
 * cada fichero del árbol es una entrada del ZIP con su misma ruta, en orden alfabético, detrás de
 * `mimetype` ([EpubZip]); y se añaden las imágenes dibujadas en código ([EpubFixtures.COVERS] y
 * [EpubFixtures.OTHER_IMAGES]) y el capítulo «cifrado» del de DRM ([EpubFixtures.ENCRYPTED]). Los
 * `.expected.txt` y `.expected-styles.txt` **no** los escribe: son la verdad contra la que se mide el
 * extractor, escrita a mano, y sacarlos de él los haría pasar siempre. Lo que los ata a su fuente es
 * `FixturesMatchExpectedTest`.
 *
 * Solo se ejecuta a petición, porque reescribe ficheros del repositorio:
 *
 * ```
 * ./gradlew :data:ingest-epub:testDebugUnitTest --tests '*FixtureGenerator*' -Plectio.regenerateFixtures
 * ```
 *
 * o con `LECTIO_REGENERATE_FIXTURES=1` en el entorno y `--rerun`. La salida es determinista y no depende de la
 * máquina: el orden de las entradas, la fecha fija, las entradas y las imágenes sin comprimir y un ZIP escrito
 * byte a byte ([EpubZip]). `FixturesMatchSourceTest` comprueba que los `.epub` del repositorio son, byte a
 * byte, lo que esto escribe.
 */
class FixtureGenerator {
    @Test
    fun regenerate() {
        assumeTrue("solo con -Plectio.regenerateFixtures o LECTIO_REGENERATE_FIXTURES=1", requested())
        val dir = File(checkNotNull(System.getProperty(DIR_PROPERTY)) { "falta $DIR_PROPERTY" })
        for (name in EpubFixtures.ALL) {
            File(dir, "$name.epub").writeBytes(EpubZip.write(entriesOf(File(dir, "source/$name"), name)))
        }
    }

    internal companion object {
        const val DIR_PROPERTY = "lectio.fixturesDir"

        /** Las entradas del `.epub` de [name], sin `mimetype`, en el orden en que se escriben. */
        fun entriesOf(
            source: File,
            name: String,
        ): Map<String, ByteArray> {
            check(source.isDirectory) { "no está el árbol de $name en $source" }
            val files = TreeMap<String, ByteArray>()
            for (file in source.walkTopDown().filter { it.isFile }) {
                files[file.relativeTo(source).invariantSeparatorsPath] = file.readBytes()
            }
            EpubFixtures.COVERS[name]?.let { (path, cover) -> files[path] = cover.png() }
            EpubFixtures.OTHER_IMAGES[name]?.let { (path, picture) -> files[path] = picture.png() }
            EpubFixtures.ENCRYPTED[name]?.let { path -> files[path] = EpubFixtures.cipherText(path) }
            return files
        }

        private fun requested(): Boolean = System.getProperty("lectio.regenerateFixtures") == "true" ||
            System.getenv("LECTIO_REGENERATE_FIXTURES") == "1"
    }
}
