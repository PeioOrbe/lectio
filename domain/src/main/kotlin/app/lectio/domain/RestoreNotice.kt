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
     * Textos que ya estaban con **otro identificador**: mismo `contentHash`, misma lectura. Se dejan
     * fuera para no duplicar la biblioteca, y con ellos se cae todo lo que colgaba de ellos.
     */
    data class DuplicateTexts(val count: Int) : RestoreNotice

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
     */
    data class AlreadyPresent(val byTable: Map<String, Int>) : RestoreNotice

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
     * El volcado era de otro móvil y **no** se ha marcado ninguna discontinuidad, porque de esa copia
     * no entró ninguna sesión: las series no cambian y no hay corte que señalar.
     *
     * Existe para que no se pueda callar (P1, en la dirección que G315 añade): sin este caso, quien
     * restaura dos veces el mismo fichero vería el aviso de «otro dispositivo» y creería que hay una
     * línea en el gráfico que no está.
     */
    data object DiscontinuityNotMarked : RestoreNotice
}
