package app.lectio.data.export

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.stringPattern
import io.kotest.property.checkAll

/**
 * La carpeta de la copia diaria según la compilación (docs/02 §7.3). Si las dos apps escribieran en la
 * misma, la copia de la de depuración se tomaría por la de la de publicación: el aviso de fecha de
 * `scripts/movil/instalar.sh` callaría y al restaurar nada diría de cuál es cada fichero.
 */
class MediaStoreDocumentsFolderTest : StringSpec({
    val packages = Arb.stringPattern("[a-z]{1,8}(\\.[a-z][a-z0-9_]{0,10}){1,4}")

    "la de publicación escribe en Documents/Lectio" {
        MediaStoreDocumentsFolder.folderFor("app.lectio.trainer") shouldBe "Lectio"
    }

    "la de depuración escribe en otra carpeta" {
        MediaStoreDocumentsFolder.folderFor("app.lectio.trainer.debug") shouldBe "Lectio-dev"
    }

    "cualquier paquete con el sufijo de depuración va a Lectio-dev, y sin él, a Lectio" {
        checkAll(PropTestConfig(seed = 20_261_007), packages.filter { !it.endsWith(".debug") }) { name ->
            MediaStoreDocumentsFolder.folderFor(name) shouldBe "Lectio"
            MediaStoreDocumentsFolder.folderFor("$name.debug") shouldBe "Lectio-dev"
        }
    }

    "un paquete que solo lleva «debug» en medio no cuenta como de depuración" {
        MediaStoreDocumentsFolder.folderFor("app.debug.lectio") shouldBe "Lectio"
    }
})
