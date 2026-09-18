package app.lectio.core.model

/**
 * Los cuatro temas de lectura (docs/07 §1.1, docs/10 §112d), con su paleta en ARGB.
 *
 * Viven aquí, en Kotlin puro, y no en `:core:designsystem`, porque cada sesión congela sus
 * cuatro colores en [SessionConfigSnapshot] (docs/03 §2.3): el tema es una covariable más. La
 * interfaz los envuelve en `Color`; `ReaderColorsTest` vigila los contrastes.
 *
 * Ni negro puro ni blanco puro fuera del alto contraste: el contraste máximo produce halación y
 * acelera la fatiga. [anchorArgb] se usa **solo** para el marcador del ORP, y cada tema tiene el
 * suyo, ajustado a su fondo para superar el 4,5:1: un color único no pasa de unos 3,8:1 en el
 * peor de los cuatro fondos (decidido el 18-09-2026).
 *
 * Los nombres se guardan en la base de datos: no se renombran.
 */
enum class ReaderTheme(
    val backgroundArgb: Int,
    val textArgb: Int,
    val anchorArgb: Int,
    val guideArgb: Int,
) {
    /** El predeterminado dentro del lector, aunque el sistema esté en claro (docs/10 §108c). */
    DARK(0xFF101014.toInt(), 0xFFE8E6E1.toInt(), 0xFFE06C4A.toInt(), 0xFF2A2A32.toInt()),
    LIGHT(0xFFF4F2ED.toInt(), 0xFF1A1A1E.toInt(), 0xFFC0432A.toInt(), 0xFFDDD9D0.toInt()),
    SEPIA(0xFFEDE4D3.toInt(), 0xFF3A3226.toInt(), 0xFFA8452C.toInt(), 0xFFD6C9B0.toInt()),

    /** Para quien lo necesite; es el único que llega al blanco y negro puros, y por eso no es el predeterminado. */
    HIGH_CONTRAST(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFE06C4A.toInt(), 0xFF3A3A3A.toInt()),
}
