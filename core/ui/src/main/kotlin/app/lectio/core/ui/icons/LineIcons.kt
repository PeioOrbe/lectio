package app.lectio.core.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// Los iconos de línea de la app, dibujados con los mismos trazos que las maquetas aprobadas: los de las barras del
// lector cómodo («Lector cómodo con las barras») y los de la biblioteca y la ficha (capa E). El proyecto no lleva
// ninguna biblioteca de iconos (docs/07 §10; los demás controles usan texto o un glifo) y no hace falta una por una
// docena de trazos: cada icono es un `ImageVector` de 24 × 24 con trazo redondeado, que `Icon` tiñe con el color de
// donde va. Ninguno lleva texto: lo que dice cada botón va en su descripción para TalkBack. Viven en `:core:ui`
// porque los usan el lector cómodo y la biblioteca (G639), y una copia en cada uno se separaría.

/** El lado del lienzo de cada icono, en las unidades de sus trazos. */
private const val VIEWPORT = 24f

/** El grosor de los trazos de las maquetas. */
private const val STROKE = 1.8f

/** El de «Entrenar desde aquí», algo más grueso porque va más pequeño, dentro de la píldora. */
private const val TRAIN_STROKE = 2f

/** El de «Añadir», el de su botón en la maqueta de la biblioteca. */
private const val PLUS_STROKE = 2f

/** Los iconos, construidos una vez: un `ImageVector` es inmutable. */
object LineIcons {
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

    /** Filtrar: tres rayas cada vez más cortas. */
    val filter: ImageVector by lazy { icon("filter", listOf("M4 7h16M7 12h10M10 17h4")) }

    /** La carpeta vigilada: una carpeta con su pestaña. */
    val folder: ImageVector by lazy {
        icon("folder", listOf("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"))
    }

    /** Más opciones (⋮): tres puntos rellenos, sin trazo. */
    val more: ImageVector by lazy {
        icon("more", listOf(dot(DOT_TOP), dot(DOT_MIDDLE), dot(DOT_BOTTOM)), filled = true, stroke = null)
    }

    /** Añadir: una cruz de trazo grueso. */
    val plus: ImageVector by lazy { icon("plus", listOf("M12 5v14M5 12h14"), stroke = PLUS_STROKE) }

    /** Cerrar o vaciar: un aspa. */
    val close: ImageVector by lazy { icon("close", listOf("M6 6l12 12M18 6L6 18")) }

    private const val BOOKMARK = "M6 4h12v16l-6-4-6 4z"

    /** Las alturas de los tres puntos de [more], y su radio: los de la maqueta de la ficha. */
    private const val DOT_TOP = 5
    private const val DOT_MIDDLE = 12
    private const val DOT_BOTTOM = 19
    private const val DOT_RADIUS = "1.7"
    private const val DOT_DIAMETER = "3.4"

    /** Un punto relleno de radio [DOT_RADIUS] centrado en (12, [y]): dos medias circunferencias. */
    private fun dot(y: Int): String =
        "M13.7 ${y}a$DOT_RADIUS $DOT_RADIUS 0 1 1-$DOT_DIAMETER 0a$DOT_RADIUS $DOT_RADIUS 0 1 1 $DOT_DIAMETER 0z"

    /**
     * Un icono de [paths] con trazo de grosor [stroke] (null: sin trazo) y, con [filled], relleno. Los de las barras
     * del lector se construyen exactamente como cuando vivían en `:feature:bookreader`: sus capturas no cambian.
     */
    private fun icon(
        name: String,
        paths: List<String>,
        filled: Boolean = false,
        autoMirror: Boolean = false,
        stroke: Float? = STROKE,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = VIEWPORT.dp,
            defaultHeight = VIEWPORT.dp,
            viewportWidth = VIEWPORT,
            viewportHeight = VIEWPORT,
            autoMirror = autoMirror,
        )
        // El color da igual: `Icon` tiñe el icono entero con el de donde va.
        val ink = SolidColor(Color.Black)
        paths.forEach { path ->
            builder.addPath(
                pathData = addPathNodes(path),
                fill = if (filled) ink else null,
                stroke = if (stroke != null) ink else null,
                strokeLineWidth = stroke ?: 0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }
}
