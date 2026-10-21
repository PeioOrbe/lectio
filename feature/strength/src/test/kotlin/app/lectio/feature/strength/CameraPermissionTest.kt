package app.lectio.feature.strength

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Lo que dice una petición del permiso de la cámara (L6-5), con la explicación de Android leída antes y después de
 * pedirlo. «Android ya no vuelve a preguntar» es una afirmación, y solo se hace cuando la petición la demuestra: hubo
 * una negativa antes —Android enseñaba la explicación— y tras esta ya no la enseña. Cerrar el diálogo sin elegir no es
 * una negativa (desde Android 11), y decir lo contrario mandaría a los ajustes del sistema por un permiso que un toque
 * en «Permitir la cámara» habría vuelto a pedir.
 */
class CameraPermissionTest : StringSpec({

    "concedido es concedido, se leyera lo que se leyera" {
        listOf(null, false, true).forEach { before ->
            listOf(null, false, true).forEach { after ->
                withClue("antes $before, después $after") {
                    afterRequest(granted = true, before = before, after = after) shouldBe CameraAccess.GRANTED
                }
            }
        }
    }

    "la segunda negativa: Android enseñaba la explicación y ya no la enseña, así que ya no pregunta" {
        afterRequest(granted = false, before = true, after = false) shouldBe CameraAccess.BLOCKED
    }

    "cerrar el diálogo sin elegir la primera vez no es una negativa: Android volvería a preguntar" {
        withClue("sin explicación antes ni después: o se cerró sin elegir, o ni se enseñó; la más débil de las dos") {
            afterRequest(granted = false, before = false, after = false) shouldBe CameraAccess.DENIED
        }
    }

    "la primera negativa deja la explicación puesta: Android volvería a preguntar" {
        afterRequest(granted = false, before = false, after = true) shouldBe CameraAccess.DENIED
    }

    "cerrar el diálogo sin elegir tras una negativa deja la explicación como estaba: sigue preguntando" {
        afterRequest(granted = false, before = true, after = true) shouldBe CameraAccess.DENIED
    }

    "sin actividad no se sabe nada, y no se afirma lo más fuerte" {
        afterRequest(granted = false, before = null, after = null) shouldBe CameraAccess.DENIED
        afterRequest(granted = false, before = true, after = null) shouldBe CameraAccess.DENIED
        afterRequest(granted = false, before = null, after = false) shouldBe CameraAccess.DENIED
    }
})
