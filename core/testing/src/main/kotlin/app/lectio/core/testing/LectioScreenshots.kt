package app.lectio.core.testing

import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions

/**
 * Cómo se comparan las capturas de Roborazzi (docs/10 §156b).
 *
 * Robolectric suaviza el texto de forma algo distinta en Windows, donde se graban, y en Linux, donde
 * las comprueba el CI. Medido el 19-09-2026 en las cuatro capturas: como mucho el 0,074 % de los
 * píxeles cambia, ninguno en más de 16 niveles sobre 255, y nada se desplaza. La distancia por píxel
 * de [SimpleImageComparator] es la euclídea en RGBA normalizado: 16 niveles de gris son 0,11, y el
 * texto contra el fondo pasa de 1. Con [MAX_PIXEL_DISTANCE] = 0,15 se ignora ese suavizado y se sigue
 * detectando cualquier cambio de contenido; el número de píxeles distintos que se admite sigue en cero.
 */
object LectioScreenshots {
    const val MAX_PIXEL_DISTANCE = 0.15f

    val options: RoborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(
            imageComparator = SimpleImageComparator(maxDistance = MAX_PIXEL_DISTANCE),
        ),
    )
}
