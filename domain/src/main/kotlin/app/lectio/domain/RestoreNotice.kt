package app.lectio.domain

import java.time.Instant

/**
 * Qué pasó al restaurar una copia de seguridad (docs/03 §5): **un caso por hecho, con sus datos y
 * sin una sola frase dentro**.
 *
 * **Por qué es un tipo y no una lista de cadenas.** Antes lo era, y la capa de datos escribía los
 * avisos en español —`RoomDataImporter` los componía a mano— y la pantalla los pintaba literales. Un
 * móvil con el sistema en inglés los leía en español. El proyecto tiene una guarda del build que
 * exige las mismas claves en `values/` y en `values-en/` justamente para que esto no pase, y **a una
 * cadena embebida en Kotlin no la ve**: no hay ninguna clave que comparar. Con un sellado el
 * compilador obliga a que cada caso tenga su cadena en la pantalla, que es donde hay dos idiomas.
 *
 * **Y por qué «aviso» y no «lo que se dejó fuera».** [DiscontinuityMarked] no es nada que se dejara
 * fuera: es una fila que la restauración **escribió**. P1 (docs/00) manda en las dos direcciones
 * (G315): lo que no se hizo no se afirma, y lo que sí se hizo no se calla. Las dos cosas se cuentan
 * aquí, así que el nombre no puede prometer solo una.
 *
 * Los recuentos por tabla usan la misma clave que `RestoreReport.written` y `RestoreReport.skipped`
 * —el nombre de la tabla tal como lo nombra el volcado— para que quien pinte las tres cosas pueda
 * traducir el nombre en un solo sitio.
 */
sealed interface RestoreNotice {
    /**
     * Textos que ya estaban con **otro identificador** —mismo `contentHash`, misma lectura— y que **no se
     * han podido enlazar** con el de aquí, porque sus trozos no coinciden con los de aquí (otro tamaño de
     * trozo al importar, por ejemplo). Se dejan fuera para no duplicar la biblioteca, y con ellos se cae
     * lo que colgaba de ellos **menos sus marcadores y subrayados**, que se anclan al contenido y no a los
     * trozos, así que pasan al texto de aquí (G594). Quien lo pinte tiene que dar **esa** causa, la de los
     * trozos: el mismo contenido con otro identificador lo tienen también los que sí se enlazan, y si salen
     * los dos avisos juntos el mismo motivo no puede explicar dos resultados opuestos.
     *
     * Los que sí se enlazan no cuentan aquí: los dice [TextsRelinked], y no se pierde nada de ellos.
     */
    data class DuplicateTexts(val count: Int) : RestoreNotice

    /**
     * Textos de la copia que ya estaban aquí con **otro identificador**, el mismo contenido y los mismos
     * trozos, y que se han **enlazado** con los de aquí: lo que la copia tenga de ellos —sesiones, pasos,
     * preguntas, pruebas de transferencia, resúmenes y cuestionarios— apunta a los de aquí en vez de
     * perderse, y la biblioteca no se duplica (docs/03 §5). Es el caso normal de los textos curados, que
     * reciben un identificador nuevo en cada instalación.
     *
     * **No dice que entre nada**, y quien lo pinte tampoco puede decirlo: restaurar dos veces el mismo
     * fichero vuelve a enlazar los mismos textos —el de la copia nunca se escribe aquí, así que su
     * identificador sigue sin estar— y de la segunda no entra ninguna fila. Lo que es verdad en las dos
     * pasadas es que nada de lo que colgaba de ellos se pierde.
     *
     * Quien lo pinte tiene que decir también lo que **no** se ha hecho: la ficha del texto es la de aquí, y
     * lo que la copia decía de ella —cuándo se abrió por última vez, si estaba quitado, un género cambiado—
     * no se toma, porque una restauración no es una fusión. Lo que sale de las lecturas, como cuándo se
     * leyó por última vez, sí queda bien: sale de los pasos, que sí entran.
     */
    data class TextsRelinked(val count: Int) : RestoreNotice

    /**
     * Filas que se quedan fuera porque **aquello de lo que cuelgan** no va a estar: una sesión de un
     * texto que no se importa, un fragmento de una sesión que no se importa. No se escriben a
     * propósito: una sesión que apunta a un `textId` que no existe no se puede abrir ni analizar.
     */
    data class Orphans(val byTable: Map<String, Int>) : RestoreNotice

    /**
     * Filas de `answer`, `interaction_event` y `presentation_sample` que **ya están en la base**.
     *
     * Esas tres tablas tienen clave primaria autogenerada y ningún índice único, así que un `IGNORE`
     * no las distingue: volver a insertarlas duplicaría cada respuesta, cada pulsación y cada
     * muestra, y una comprensión recalculada sobre respuestas duplicadas saldría mal.
     *
     * Y, de la fuerza (fase 12), las series, las reps y las dudas de una sesión que ya estaba que **también**
     * están aquí, comparadas por su clave. Las que la copia traía de esa sesión y aquí no están no van aquí,
     * aunque tampoco se escriban: son [StrengthRowsNotApplied].
     */
    data class AlreadyPresent(val byTable: Map<String, Int>) : RestoreNotice

    /**
     * Sesiones de fuerza (fase 12) que **ya estaban aquí** y para las que la copia traía filas suyas que aquí
     * **no están**: las series y las reps de otra pasada del análisis, las dudas que abrió una corrección, una
     * pregunta repetida al final. **No se han escrito**: de una sesión que ya está se queda la versión de aquí,
     * entera, porque una restauración no es una fusión (docs/03 §5, G781), y mezclar dos versiones de la misma
     * sesión daría una que no es ninguna de las dos.
     *
     * [sessions] es cuántas sesiones; [byTable], cuántas filas de cada tabla, con las claves de la fuerza del
     * volcado (`strengthSets`, `strengthReps`, `strengthDoubts`) y solo las que tienen alguna.
     *
     * Quien lo pinte **no puede decir que ya estuvieran**, porque no están —por eso no van en [AlreadyPresent]—,
     * **ni que la copia sea la más nueva**: puede ser al revés, la de aquí con la pasada definitiva y la copia con
     * la provisional. Lo que es verdad en los dos sentidos es que la copia traía algo de esas sesiones que aquí no
     * está y que no se ha escrito.
     */
    data class StrengthRowsNotApplied(
        val sessions: Int,
        val byTable: Map<String, Int>,
    ) : RestoreNotice

    /**
     * El volcado viene de **otro dispositivo** (docs/10 §25d): el timing y la pantalla ya no son los
     * mismos, así que lo de antes y lo de después no son la misma serie.
     *
     * [inBackup] son los modelos que traían las sesiones del fichero, **ordenados** para que el aviso
     * no dependa del orden en que salieron, y pueden ser varios e incluir este mismo móvil: un
     * volcado del móvil B ya contiene las sesiones que B restauró del A.
     *
     * Este caso dice lo que trae el **fichero**. Si además se marcó la discontinuidad lo dice
     * [DiscontinuityMarked], y si no se marcó, [DiscontinuityNotMarked]: siempre viene uno de los
     * dos al lado de este.
     */
    data class DifferentDevice(
        val inBackup: List<String>,
        val current: String,
    ) : RestoreNotice

    /**
     * Textos restaurados cuyo **cuerpo no está en el disco** (docs/03 §5.1): el volcado no lo lleva y
     * el respaldo en la nube tampoco, que excluye `files/texts/` por el tope de 25 MB. La fila entra
     * igual —quitarla dejaría sus sesiones sin texto— y la biblioteca los enseñará sin poder abrirlos
     * hasta que se vuelva a importar el documento original.
     *
     * Quien lo pinte tiene que decir **eso**, y no que el cuerpo esté a salvo en algún respaldo: no
     * lo está, y prometerlo haría que nadie reimportara el original, que es lo único que lo repone.
     */
    data class MissingTextBodies(val count: Int) : RestoreNotice

    /**
     * El perfil y los niveles de la copia **no** se han escrito, porque este móvil ya tenía progreso
     * propio y una restauración no elige entre dos historiales (CLAUDE.md, regla 3). La línea base,
     * el nivel y los totales siguen siendo los de aquí.
     */
    data object ProfileNotOverwritten : RestoreNotice

    /**
     * Queda escrita una discontinuidad por cambio de dispositivo con la fecha de esta restauración
     * (docs/10 §25d): lo de antes y lo de después no se midió en el mismo móvil.
     *
     * **No se ha excluido ni borrado nada del histórico**, y quien lo pinte no puede decir lo
     * contrario: §25d **propone** volver a medir la línea base, no obliga. Tampoco puede prometer la
     * línea vertical de ningún gráfico: la fila dice dónde está el corte y el panel que la dibuja es
     * de otra oleada.
     */
    data class DiscontinuityMarked(val at: Instant) : RestoreNotice

    /**
     * El volcado era de otro móvil y **no** se ha marcado otra discontinuidad, porque de esa copia no
     * entró ninguna sesión **y ya hay una registrada hacia este dispositivo**: es lo que pasa al restaurar
     * dos veces el mismo fichero, y una segunda marca diría que el hardware cambió dos veces.
     *
     * Que no entre ninguna sesión **no basta** para no marcar: tras un cambio de móvil con Auto Backup
     * todas las sesiones ya están aquí, y es justo el caso que hay que marcar (docs/03 §5.1, docs/10 §25d).
     *
     * Existe para que no se pueda callar (P1, en la dirección que G315 añade): sin este caso, quien
     * restaura dos veces el mismo fichero vería el aviso de «otro dispositivo» y no sabría si se ha
     * registrado un corte nuevo. Quien lo pinte no puede decir que no hay ningún corte: lo hay, y es el
     * que ya estaba.
     */
    data object DiscontinuityNotMarked : RestoreNotice

    /**
     * Experimentos que entran **en curso**, con su `endedAt` nulo (docs/03 §5, la v10 de la fase 8).
     *
     * **No es un recuento cosmético.** Como mucho puede haber un experimento en curso, y eso no lo
     * garantiza el esquema —SQLite tiene índices parciales y Room no los declara— sino
     * [ExperimentRepository.preregister], mirando dentro de su transacción. Una restauración **no
     * atraviesa esa transacción**: escribe las filas del fichero tal como están. Así que después de
     * restaurar puede haber uno abierto que el lector no ha abierto, y con él no se puede preregistrar
     * ninguno: enterarse por el informe es enterarse a tiempo, y no por una negativa que no espera.
     *
     * Cuenta **los que entran** y no los que trae el fichero: uno que ya estaba en esta base con ese
     * mismo identificador no lo escribe esta restauración y ya bloqueaba antes. Es el mismo criterio
     * que [DuplicateTexts], que solo cuenta el duplicado de verdad.
     *
     * Por eso quien lo pinte **no puede prometer que cerrando estos se pueda preregistrar otro**: esta
     * base puede tener además el suyo, y este caso no lo sabe. Lo que dice es cuántos entran abiertos.
     */
    data class ExperimentsInProgress(val count: Int) : RestoreNotice

    /**
     * Plazas de un experimento que entran **cumplidas y sin su sesión**: su `sessionId` nombra una
     * lectura que no va a estar —ni entra del fichero, porque no venía o porque se quedó fuera con su
     * texto, ni la tiene ya esta base—.
     *
     * **El `sessionId` se conserva, y ahí está la decisión.** Ponerlo a null «para que la plaza se
     * pueda volver a leer» **inventaría historia**: diría que la plaza está libre cuando su trozo ya
     * se leyó, y soltaría un texto gastado para que una sesión de entrenamiento lo usara como material
     * nuevo, que es justo lo que la reserva existe para impedir (docs/06 §1). La plaza se queda
     * cumplida y lo que se puede decir es **cuántas**: su lectura no está aquí, así que ese
     * experimento no se puede analizar entero en esta base. Eso es la verdad, y es peor esconderla.
     *
     * **Qué cuenta exactamente [count]**, porque de ahí depende cómo se pueda redactar: de las plazas
     * que trae el fichero y pueden entrar, las que nombran una sesión que no está en esta base. No es
     * «filas escritas» —una que ya estuviera con ese mismo identificador sigue contando, porque el
     * hecho que describe sigue siendo verdad de esta base— ni es el total de plazas huérfanas de la
     * base, que puede tener las suyas de otra copia. Restaurar dos veces el mismo fichero vuelve a
     * decirlo, y es correcto: la lectura sigue sin estar.
     *
     * Quien lo pinte **no puede ofrecer volver a leerlas**: nada en la aplicación libera una plaza
     * cumplida, y ofrecerlo prometería una operación que no existe.
     */
    data class SlotsWithMissingSession(val count: Int) : RestoreNotice
}
