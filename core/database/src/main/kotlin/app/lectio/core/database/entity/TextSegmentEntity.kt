package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre

/**
 * Un segmento de un texto (docs/03 §2.1): un capítulo o un trozo de entrenamiento, según [kind].
 * Los offsets apuntan al fichero del texto limpio, `[charStart, charEnd)`: el contenido no se
 * copia aquí, igual que en [TextEntity].
 *
 * Añadido en la v3 (20-09-2026): [charCount], que el texto ya tenía y el segmento no.
 *
 * Añadido a docs/03 en la fase 2: [kind]. Un libro tiene a la vez capítulos (salen de los títulos,
 * docs/10 §65b) y trozos de 400–600 palabras (§68d), solapados; el orden va por tipo, y por eso la
 * clave única es `(textId, kind, orderIndex)`.
 *
 * Borrar el texto borra sus segmentos (CASCADE): un segmento no significa nada sin el fichero al
 * que apuntan sus offsets. `session.segmentId`, como `session.textId`, no es clave ajena; por eso
 * un texto con sesiones no se borra, se quita de la biblioteca ([TextEntity.removedAt]), y un texto
 * con algún segmento leído no se vuelve a trocear: sus segmentos se quedan como estaban
 * (`TextDao.replaceSegments`).
 */
@Entity(
    tableName = "text_segment",
    foreignKeys = [
        ForeignKey(
            entity = TextEntity::class,
            parentColumns = ["id"],
            childColumns = ["textId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("textId"), Index("textId", "kind", "orderIndex", unique = true)],
)
data class TextSegmentEntity(
    /** UUID. */
    @PrimaryKey val id: String,
    val textId: String,
    /** Capítulo o trozo; por su nombre, como los demás enums. */
    val kind: SegmentKind,
    /**
     * El título del capítulo tal como venía en el documento («CAPÍTULO 3»), y en un trozo el de su
     * capítulo (docs/10 §65b). Dos títulos seguidos sin palabras entre ellos dan uno solo con las
     * etiquetas unidas por « · » (`SegmentPlanner.LABEL_SEPARATOR`). Vacío en un texto sin títulos y
     * en el capítulo anterior al primero.
     *
     * Antes decía también «Páginas 12–18» y «Selección», que `SegmentPlanner` no genera: los offsets
     * apuntan al cuerpo compuesto, que ya no sabe de qué página salió cada párrafo, y la selección
     * libre llega por el editor sin marca ninguna. Lo que se importó del original lo dice
     * `TextEntity.sourcePages`, no la etiqueta del segmento. Corregido en la v3 (20-09-2026).
     */
    val label: String,
    /** Orden entre los segmentos del mismo [kind] de un texto, desde 0. */
    val orderIndex: Int,
    /** Offsets dentro del fichero del texto limpio. */
    val charStart: Int,
    val charEnd: Int,
    /** SHA-256 del texto del segmento: caché de preguntas (docs/06 §1). */
    val contentHash: String,
    /** Las palabras del cuerpo, sin el título (docs/10 §65b). */
    val wordCount: Int,
    val syllableCount: Int,
    /**
     * Letras y cifras del segmento, la definición de `TextMetrics.charCount`: el trozo es la unidad
     * comparable entre sesiones y le faltaba el denominador de los caracteres por minuto de docs/04
     * §7.3, que el texto sí tenía. -1 en las filas de la v2, que no lo midieron (v3).
     */
    val charCount: Int,
    /** Recalculada por segmento: un libro no es homogéneo. */
    val difficultyScore: Double,
    /** Un libro puede cambiar de registro entre capítulos; null = el del texto. */
    val genreOverride: TextGenre?,
    val hasQuestionSet: Boolean,
)
