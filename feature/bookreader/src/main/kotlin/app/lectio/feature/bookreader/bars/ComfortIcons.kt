package app.lectio.feature.bookreader.bars

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// Los iconos de las barras del lector cómodo, dibujados con los mismos trazos que la maqueta aprobada («Lector cómodo
// con las barras»). El proyecto no lleva ninguna biblioteca de iconos (los demás controles usan texto o un glifo) y
// no hace falta una por seis trazos: cada icono es un `ImageVector` de 24 × 24 con trazo redondeado, que `Icon` tiñe
// con el color de la barra. Ninguno lleva texto: lo que dice cada botón va en su descripción para TalkBack.

/** El lado del lienzo de cada icono, en las unidades de sus trazos. */
private const val VIEWPORT = 24f

/** El grosor de los trazos de la maqueta. */
private const val STROKE = 1.8f

/** El de «Entrenar desde aquí», algo más grueso porque va más pequeño, dentro de la píldora. */
private const val TRAIN_STROKE = 2f

/** Los iconos, construidos una vez: un `ImageVector` es inmutable. */
internal object ComfortIcons {
    /** Atrás: un ángulo hacia el principio de la línea (se refleja en un idioma de derecha a izquierda). */
    val back: ImageVector by lazy { icon("back", listOf("M15 5l-7 7 7 7"), autoMirror = true) }

    /** El marcador de la página, vacío: la página no tiene ninguno. */
    val bookmark: ImageVector by lazy { icon("bookmark", listOf(BOOKMARK)) }

    /** El marcador de la página, relleno: la página tiene uno. */
    val bookmarked: ImageVector by lazy { icon("bookmarked", listOf(BOOKMARK), filled = true) }

    /** El índice: tres renglones con su punto. */
    val toc: ImageVector by lazy {
        icon("toc", listOf("M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01"))
    }

    /** «Marcadores y subrayados»: un marcador sobre una raya. */
    val marks: ImageVector by lazy { icon("marks", listOf("M7 3h10v14l-5-3.5L7 17z", "M4 21h16")) }

    /** Buscar: una lupa. */
    val search: ImageVector by lazy {
        icon("search", listOf("M18 11a7 7 0 1 1-14 0a7 7 0 1 1 14 0", "M20 20l-3.5-3.5"))
    }

    /** «Entrenar desde aquí»: una flecha entre dos topes. */
    val train: ImageVector by lazy {
        icon("train", listOf("M4 7v10M20 7v10M8 12h8M13 9l3 3-3 3"), stroke = TRAIN_STROKE)
    }

    private const val BOOKMARK = "M6 4h12v16l-6-4-6 4z"

    private fun icon(
        name: String,
        paths: List<String>,
        filled: Boolean = false,
        autoMirror: Boolean = false,
        stroke: Float = STROKE,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = VIEWPORT.dp,
            defaultHeight = VIEWPORT.dp,
            viewportWidth = VIEWPORT,
            viewportHeight = VIEWPORT,
            autoMirror = autoMirror,
        )
        // El color da igual: `Icon` tiñe el icono entero con el de su barra.
        val ink = SolidColor(Color.Black)
        paths.forEach { path ->
            builder.addPath(
                pathData = addPathNodes(path),
                fill = if (filled) ink else null,
                stroke = ink,
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }
}
