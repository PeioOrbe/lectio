package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la biblioteca (docs/10 §156b, §5 del diseño de la capa E). En el móvil: «Libros» como la maqueta
 * «Biblioteca en lista», con el aviso de la carpeta; la misma con la letra al 200 % (G672); «Corpus» con dos
 * reservados; y el vacío dentro de «Libros», con las pestañas a la vista (G674). En la tableta, la rejilla con la ficha
 * al lado (G659). Los estados salen de [LibrarySamples] y `DetailSamples`, los mismos que las previsualizaciones, y
 * solo con portadas generadas: la real se descodifica en otro hilo y la captura podría salir antes o después de que
 * llegue.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bibliotecaEnLista() {
        capture("library_books") { LibraryScreen(LibrarySamples.books(), wide = false, onIntent = {}) }
    }

    /**
     * Con la letra grande del sistema, que hay que respetar fuera del lector (docs/07 §10): los chips ruedan de lado,
     * la línea del formato, el lugar y la fecha baja de renglón y las pestañas ruedan (G672).
     */
    @Test
    fun bibliotecaEnListaConLetraGrande() {
        capture("library_books_large_font", fontScale = LARGE_FONT_SCALE) {
            LibraryScreen(LibrarySamples.books(), wide = false, onIntent = {})
        }
    }

    @Test
    fun elCorpusAparte() {
        capture("library_corpus") { LibraryScreen(LibrarySamples.corpus(), wide = false, onIntent = {}) }
    }

    @Test
    fun bibliotecaVacia() {
        capture("library_empty") { LibraryScreen(LibrarySamples.empty(), wide = false, onIntent = {}) }
    }

    /**
     * La maqueta «Tableta biblioteca y ficha» (G659): la barra con el campo de búsqueda, «Todos» elegido con los
     * chips sin cuenta (G642), la rejilla con el libro elegido marcado, «Añadir» abajo a la derecha y la ficha al lado,
     * con los enlaces de autor y serie. La tableta es la de las capturas del lector cómodo.
     */
    @Test
    @Config(qualifiers = TABLET)
    fun tabletaConLaFichaAlLado() {
        capture("library_tablet") {
            LibraryScreen(LibrarySamples.tablet(), wide = true, onIntent = {}) { modifier ->
                TextDetailScreen(DetailSamples.chapters(), onIntent = {}, modifier = modifier, embedded = true)
            }
        }
    }

    private fun capture(
        name: String,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // El tamaño de letra se emula aquí y no con los cualificadores: la escala de fuente no
            // es un cualificador de recursos, y así la captura no depende del entorno.
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale * base.fontScale),
            ) {
                LectioTheme(dynamicColor = false) { content() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f

/** La tableta en vertical, la de `RichPageScreenshotTest` de `:feature:bookreader` (§5 del diseño de la capa E). */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
