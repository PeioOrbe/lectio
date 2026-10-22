package app.lectio.trainer

import app.lectio.trainer.ManifestMergerReport.APP_MODULE
import app.lectio.trainer.ManifestMergerReport.elementOrigins
import app.lectio.trainer.ManifestMergerReport.fake
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.Test

/**
 * **`CAMERA` llega al manifiesto fusionado solo desde `:data:strength`** (fase 12, contrato de la capa B §6.3; G800),
 * con la misma vigilancia de origen que `INTERNET` (`NetworkPermissionOriginTest`) y el mismo analizador del informe
 * del fusionado ([ManifestMergerReport]).
 *
 * El permiso nace en esta fase y con él la cámara frontal de la tableta, que graba la sesión de fuerza; la fase 10 (la
 * mirada) reutilizará el mismo módulo de captura. Lo que se vigila es **de dónde viene**: una biblioteca nueva —un SDK
 * de visión, un escáner— puede traer `CAMERA` en su manifiesto sin tocar ningún fichero del proyecto, y el fusionado lo
 * uniría al de `:data:strength` sin quejarse. Mirar el APK no basta: lo tendría igual en los dos casos.
 *
 * **Igualdad exacta**, sin bibliotecas admitidas como la de OkHttp en la regla 7: CameraX no declara `CAMERA` (el
 * permiso lo pide la app que la usa), así que cualquier otro origen, también uno de `androidx.camera`, es una
 * violación. Y que **falte** también: querría decir que `:data:strength` se salió del grafo de `:app` o que dejó de
 * declararlo, y entonces la sección de la fuerza no podría pedirlo nunca.
 *
 * **Lo que no cubre**: cuándo se pide ni qué se hace con la imagen —eso es de `:feature:strength` y de la captura—, ni
 * los `uses-feature` de la cámara, que no son permisos.
 */
class CameraPermissionOriginTest {

    @Test
    fun elPermisoCamaraSoloLoTraeDataStrength() {
        withClue("de dónde llega CAMERA al fusionado; solo puede ser $STRENGTH_MODULE") {
            elementOrigins(ManifestMergerReport.real, CAMERA) shouldBe setOf(STRENGTH_MODULE)
        }
    }

    /** Desde la propia app y desde una biblioteca de la cámara: una violación cada uno, nombrando quién lo trae. */
    @Test
    fun laGuardaCazaUnaCamaraDeOtroSitio() {
        val fromApp = fake(
            CAMERA,
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:21:5-65",
            "MERGED from [:data:strength] C:\\lectio\\data\\strength\\build\\AndroidManifest.xml:12:5-65",
            "\tandroid:name",
            "\t\tADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:21:22-62",
        )
        val fromLibrary = fake(
            CAMERA,
            "ADDED from [:data:strength] C:\\lectio\\data\\strength\\build\\AndroidManifest.xml:12:5-65",
            "MERGED from [androidx.camera:camera-core:1.6.2] C:\\gradle\\camera-core\\AndroidManifest.xml:5:5-65",
            "\tandroid:name",
            "\t\tADDED from [:data:strength] C:\\lectio\\data\\strength\\build\\AndroidManifest.xml:12:22-62",
        )

        violations(elementOrigins(fromApp, CAMERA)).also {
            it shouldHaveSize 1
            it.single() shouldContain APP_MODULE
        }
        violations(elementOrigins(fromLibrary, CAMERA)).also {
            it shouldHaveSize 1
            it.single() shouldContain "androidx.camera:camera-core:1.6.2"
        }
    }

    /** Sin él, o con él solo desde otro sitio, también: `:data:strength` se habría salido o dejado de pedirlo. */
    @Test
    fun laGuardaCazaQueFalteLaCamaraDeDataStrength() {
        val none = fake(
            "uses-permission#android.permission.POST_NOTIFICATIONS",
            "ADDED from C:\\lectio\\app\\src\\main\\AndroidManifest.xml:49:5-77",
        )
        violations(elementOrigins(none, CAMERA)).single() shouldContain "no está"

        val otherModule = fake(
            CAMERA,
            "ADDED from [:feature:strength] C:\\lectio\\feature\\strength\\build\\AndroidManifest.xml:8:5-65",
        )
        violations(elementOrigins(otherModule, CAMERA)).also { found ->
            found shouldHaveSize 2
            found.single { "falta" in it } shouldContain STRENGTH_MODULE
            found.single { "también" in it } shouldContain ":feature:strength"
        }
    }

    /** Con el permiso solo desde `:data:strength`, la guarda no ve nada: lo que se comprueba arriba es esto. */
    @Test
    fun conLaCamaraSoloDeDataStrengthNoHayViolaciones() {
        val clean = fake(
            CAMERA,
            "ADDED from [:data:strength] C:\\lectio\\data\\strength\\build\\AndroidManifest.xml:12:5-65",
            "\tandroid:name",
            "\t\tADDED from [:data:strength] C:\\lectio\\data\\strength\\build\\AndroidManifest.xml:12:22-62",
            "uses-permission#android.permission.WAKE_LOCK",
            "ADDED from [androidx.work:work-runtime:2.12.0] C:\\gradle\\work-runtime\\AndroidManifest.xml:23:5-68",
        )
        violations(elementOrigins(clean, CAMERA)).shouldBeEmpty()
    }

    /** Qué está mal en [origins]: que no esté, que no venga de `:data:strength`, o cada origen que no sea él. */
    private fun violations(origins: Set<String>?): List<String> {
        if (origins.isNullOrEmpty()) return listOf("CAMERA no está en el fusionado: $STRENGTH_MODULE se ha salido")
        val missing = if (STRENGTH_MODULE in origins) emptyList() else listOf("CAMERA: falta el de $STRENGTH_MODULE")
        return missing + (origins - STRENGTH_MODULE).map { "CAMERA llega también desde $it" }
    }

    private companion object {
        const val STRENGTH_MODULE = ":data:strength"
        const val CAMERA = "uses-permission#android.permission.CAMERA"
    }
}
