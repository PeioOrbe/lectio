@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * Las marcas del lector en un texto (fase 11, G594): los marcadores y los subrayados con su nota. Son el
 * espejo en Kotlin puro de `bookmark` y `highlight` (v12); `:domain`, las pantallas y el volcado de
 * docs/03 §5 hablan de esto y no de Room.
 *
 * **Se anclan al texto y no a una sesión ni a un trozo.** Los offsets son del **cuerpo entero** del texto
 * —el fichero `texts/{id}.txt`—, no del cuerpo de un trozo, porque los trozos se pueden rehacer: cambiar
 * el tamaño de trozo y volver a trocear un texto sin trozos leídos (`TextDao.replaceSegments`) movería
 * cualquier ancla relativa a un trozo, y una sobre el cuerpo entero no se mueve. La cita va al lado, tal
 * cual se marcó, para que la marca diga algo aunque el cuerpo no esté (en la nube no viaja, docs/03 §5.1)
 * y para poder comprobar que el ancla sigue apuntando a lo que se marcó.
 *
 * **La cita tiene un solo contrato**, el mismo que el de `bookmark` y `highlight` y el del paquete de
 * investigación: se guarda **tal como la da quien crea la marca**, sin recortar ni normalizar, y cuánto
 * texto lleva lo decide quien la crea. Nadie la toca después ni la comprueba contra el cuerpo.
 *
 * No son una medida y no entran en ninguna: son del lector y no del instrumento. Como el resto de registros
 * del volcado, aquí no se comprueba nada al construir; una fila de una copia tiene que poder leerse.
 */

/** Un marcador (`bookmark`, v12): un sitio del texto al que volver. */
@Serializable
data class BookmarkRecord(
    val id: String,
    val textId: String,
    /** Dónde está, como offset de carácter del **cuerpo entero** del texto (no del trozo). */
    val bodyOffset: Int,
    /**
     * La cita del cuerpo en [bodyOffset], **tal como la dio** quien puso el marcador: sin recortar ni
     * normalizar, y con la longitud que él eligió. Es lo que enseña la lista.
     */
    val quote: String,
    /** Reloj de pared: cuándo se marcó. */
    val createdAt: Instant,
)

/**
 * Un subrayado (`highlight`, v12): un tramo del texto en un color, con una nota opcional. El color y la
 * nota se pueden cambiar después de subrayar, y por eso lleva [updatedAt] además de [createdAt].
 */
@Serializable
data class HighlightRecord(
    val id: String,
    val textId: String,
    /**
     * El tramo subrayado, `[startOffset, endOffset)`, en offsets de carácter del **cuerpo entero** del
     * texto (no del trozo): puede cruzar de un trozo al siguiente.
     */
    val startOffset: Int,
    val endOffset: Int,
    /**
     * La cita del tramo subrayado, **tal como la dio** quien subraya: sin recortar ni normalizar. Que
     * coincida con el cuerpo entre [startOffset] y [endOffset] es cosa de quien subraya; aquí no se comprueba.
     */
    val quote: String,
    /** Por su nombre. */
    val color: HighlightColor,
    /** La nota del lector; **null = sin nota**, que no es lo mismo que una nota vacía que se dejó así. */
    val note: String?,
    /** Reloj de pared: cuándo se subrayó. */
    val createdAt: Instant,
    /** Reloj de pared: el último cambio de color o de nota; igual a [createdAt] si no ha cambiado. */
    val updatedAt: Instant,
)

/**
 * Los colores de un subrayado. Se guardan **por su nombre**: lo que se pinta para cada uno lo decide la
 * interfaz con el tema, así que el nombre dice la intención y no un ARGB. Se añade al final.
 */
enum class HighlightColor {
    YELLOW,
    GREEN,
    BLUE,
    PINK,
}
