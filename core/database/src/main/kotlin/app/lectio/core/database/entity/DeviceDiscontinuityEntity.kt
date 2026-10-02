package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * Una **discontinuidad por cambio de dispositivo** (docs/10 §25d, hueco H5; docs/03 §5.1): el
 * instante en que una copia de seguridad con sesiones de otro móvil entró en esta base. Nace en la
 * **v9** (fase 7).
 *
 * Para qué existe, en las palabras de §25d: los gráficos por tiempo tienen que dibujar **una línea
 * vertical donde cambió el hardware**, «si no, un salto de 40 WPM parecerá progreso». El timing y la
 * pantalla ya no son los mismos, así que las series de antes y las de después no son la misma serie.
 * §25d pide además **proponer** volver a medir la línea base: propone, no obliga, y **no descarta el
 * histórico** —esta tabla no borra ni excluye nada, solo dice dónde está el corte—.
 *
 * **Es un hecho, no una medida.** No lleva ningún número que alguien pueda confundir con un
 * resultado: ni WPM, ni comprensión, ni cuántas filas entraron. Solo cuándo, de qué modelos y a cuál.
 * Por eso tampoco le hace falta la regla 2 de CLAUDE.md: no hay nada que enseñar «sin su
 * comprensión».
 *
 * **Por qué una tabla propia y no una columna en `session`.** El gráfico que la necesita es el de las
 * series por tiempo (docs/07 §8.2: velocidad sostenible, ejercicios, transferencia, volumen), que lee
 * «todas las discontinuidades, en orden» y no pregunta por ninguna sesión: son un puñado de filas sin
 * `WHERE`. Y una columna en `session` no podría decir lo que hay que decir:
 * - la fila de una sesión guarda **un** `deviceModel`, así que no cabe «de estos modelos a este»;
 * - la restauración ocurre **entre** dos sesiones y puede que después no haya ninguna todavía: no
 *   existe la fila a la que colgarle la marca;
 * - dos restauraciones en el mismo hueco serían dos hechos y una columna solo guardaría uno.
 *
 * **Por qué no se deduce de `session.deviceModel`.** Se podría mirar dónde cambia el modelo entre dos
 * sesiones consecutivas, y eso no es lo mismo: no distingue «cambié de móvil y traje mi historial» de
 * «leí una sesión en la tablet», no dice de dónde vino el volcado, y no existe hasta que hay una
 * sesión nueva. La marca es un hecho de la **restauración**, con su fecha, y quien la escribe es quien
 * la vio pasar (`RoomDataImporter`).
 *
 * **Qué significa que la tabla esté vacía**, porque no es lo que parece: «no se registró ninguna
 * discontinuidad», y **no** «no hubo ningún cambio de dispositivo». Las dos cosas son
 * indistinguibles en una base que viene de la v8, donde no había dónde registrarlo, y también en una
 * en la que el cambio de móvil se hizo con el respaldo del sistema y sin importar ningún volcado
 * —entonces nadie pasa por [app.lectio.core.database.dao.DiscontinuityDao]—. Quien lo pinte no puede
 * prometer que no haya cortes antes de la primera marca (docs/00 P1).
 *
 * **Quién la escribe y cuándo:** `RoomDataImporter`, dentro de la misma transacción que la
 * restauración, cuando el volcado trae sesiones de otro móvil (docs/03 §5.1). **Haya entrado o no alguna
 * sesión**: tras un cambio de móvil con Auto Backup las sesiones del viejo ya están aquí y no entra
 * ninguna, y ese es justo el cambio que hay que marcar. Lo único que no se marca es **restaurar dos veces
 * el mismo fichero**: si no entró ninguna sesión y la última marca ya apunta a este móvil, otra diría que
 * el hardware cambió dos veces.
 *
 * Una consecuencia que hay que saber: si este móvil ya tiene sesiones propias y ninguna marca —se cambió
 * por Auto Backup, se leyó unos días y luego se restauró el volcado—, la marca queda con la fecha de la
 * restauración, **detrás** de esas sesiones y no en el cambio de verdad. Marcar el cambio al arrancar lo
 * colocaría bien, y está pendiente y sin decidir (ver arriba por qué no basta con deducirlo de las
 * sesiones).
 */
@Entity(tableName = "device_discontinuity")
data class DeviceDiscontinuityEntity(
    /**
     * Cuándo entró la copia, que es **dónde va la línea vertical**: las sesiones del otro móvil son
     * anteriores a este instante y las de aquí, posteriores.
     *
     * **Es la clave primaria, y eso es la idempotencia.** Una discontinuidad se identifica por cuándo
     * pasó, como `fatigue_report` se identifica por su sesión: dos marcas con el mismo instante son el
     * mismo hecho, así que la segunda inserción no escribe nada en vez de duplicar la línea del
     * gráfico (`DiscontinuityDao.insert`, con `IGNORE`). No hace falta ningún identificador aparte, y
     * con él haría falta además un índice único sobre esta columna para conseguir lo mismo.
     *
     * Va con la precisión de `Converters`, que son milisegundos: dos restauraciones en el mismo
     * milisegundo serían la misma, y una restauración tarda segundos.
     */
    @PrimaryKey val detectedAt: Instant,
    /**
     * Los modelos de dispositivo que traían las sesiones del volcado, ordenados.
     *
     * **Son varios a propósito y puede haber uno que sea este mismo.** Un volcado del móvil B ya
     * contiene las sesiones que B restauró del móvil A, así que al restaurarlo en C vienen los dos
     * modelos; y `RestorePlan` avisa en cuanto el conjunto del volcado no es exactamente este móvil,
     * de modo que el conjunto puede incluirlo. Se guarda **tal como venía** en vez de restarle el
     * actual: lo que se sabe es qué modelos hay en el fichero, y deducir «de cuál vengo» sería
     * inventar un orden que las sesiones no dan.
     *
     * Room lo guarda como JSON por el convertidor de `List<String>` de [app.lectio.core.database.Converters].
     */
    val fromDeviceModels: List<String>,
    /**
     * El modelo de este móvil en el momento de restaurar, con el mismo formato que `session.deviceModel`
     * (fabricante, espacio y modelo): el otro lado del corte. Es con lo que se reconoce que ya hay una
     * marca hacia este dispositivo, así que los dos tienen que salir del mismo formato.
     */
    val toDeviceModel: String,
)
