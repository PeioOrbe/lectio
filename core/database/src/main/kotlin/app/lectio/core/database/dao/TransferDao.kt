package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.lectio.core.database.entity.TransferTestEntity
import kotlinx.coroutines.flow.Flow

/**
 * La prueba más reciente de un número, **por la fecha de su sesión**: `transfer_test` no guarda fecha
 * —la de la prueba es la de su sesión, y esa es la única casa (docs/03 §2.3)—, así que el orden sale de
 * un `JOIN session` y no de una columna de aquí. Desempata por el paso, que es el orden dentro de una
 * sesión: dos pruebas del mismo número en una sesión con plan son dos pasos distintos.
 *
 * El `JOIN` es interno a propósito: una prueba cuya sesión no esté en la base no tiene fecha con la que
 * ordenarse, así que no puede ser «la más reciente» de nada. No debería pasar —quien restaura escribe
 * las sesiones antes—, y si pasa es mejor que no salga que que salga en cualquier posición.
 */
private const val LATEST_OF =
    "SELECT t.* FROM transfer_test AS t " +
        "JOIN session AS s ON s.id = t.sessionId " +
        "WHERE t.probe = :probe " +
        "ORDER BY s.startedAt DESC, t.stepIndex DESC LIMIT 1"

/**
 * Las pruebas de transferencia (docs/08 §4): anotarlas, encontrar la anterior con la que equiparar el
 * texto de la siguiente y volcarlas.
 *
 * **Ninguna consulta escribe un resultado, porque aquí no hay ninguno.** La comprensión y el WPM de una
 * prueba son los de su paso, en `session_step`, donde cada velocidad va al lado de su comprensión
 * (CLAUDE.md, regla 2). Lo que decide el diseño de estas consultas es que una prueba **se anota una vez
 * y no se toca**: sin `@Update` y sin `REPLACE`, porque la equiparación de la siguiente se apoya en lo
 * que decía esta el día que se hizo (`difficultyDelta`, `lengthRatio`, `matched`), y reescribirla
 * cambiaría la referencia de una comparación ya hecha.
 *
 * La regla del nivel 7 —una prueba número 2 medida con comprensión bruta ≥ 0,80— y los agregados del
 * gráfico de §4.3 son reglas y viven en `:domain`: aquí no hay ninguna consulta que las calcule.
 */
@Dao
interface TransferDao {

    /**
     * Anota una prueba. **ABORT y no REPLACE**: el índice único de `(sessionId, stepIndex)` rechaza la
     * segunda del mismo paso y esta inserción **falla** con `SQLiteConstraintException`. Un paso de
     * lectura es una prueba y solo una; escribirla dos veces —la app muere entre anotar y seguir—
     * duplicaría un punto de la serie de docs/08 §4.3, y con `REPLACE` además borraría la equiparación
     * de aquel día.
     *
     * Quien llama tiene que tratar ese fallo como «ya estaba» y no como un error, igual que con
     * [RetentionDao.insert].
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(test: TransferTestEntity)

    /** Las pruebas de una sesión, en el orden de sus pasos: una sesión con plan puede llevar más de una. */
    @Query("SELECT * FROM transfer_test WHERE sessionId = :sessionId ORDER BY stepIndex")
    suspend fun of(sessionId: String): List<TransferTestEntity>

    /**
     * La prueba más reciente de ese número, o null si es la primera. Es lo que consume la **equiparación**
     * de la prueba siguiente (docs/08 §4.2: ±0,05 de dificultad y ±10 % de longitud contra «el de la
     * prueba anterior»), y por eso va por número: comparar la 2 con la 1 sería comparar dos formatos.
     *
     * Ordena por la fecha de su sesión y no por el `id`; el detalle, en el KDoc de [LATEST_OF]. Que
     * devuelva null es lo que escribe el null de `TransferTestEntity.matched`: «no había con qué
     * equiparar», que no es un veredicto negativo.
     */
    @Query(LATEST_OF)
    suspend fun latestOf(probe: Int): TransferTestEntity?

    /**
     * Todas, al día: lo que el panel cruza con las sesiones para dibujar la serie de docs/08 §4.3.
     *
     * **No ordena, y no puede.** El eje de ese gráfico son las sesiones de entrenamiento acumuladas y su
     * fecha, y ninguna de las dos cosas está en esta tabla: la fecha es la de su sesión y el recuento lo
     * cuenta el panel. Ordenar por `probe` o por `id` daría un orden estable que **no** es el de la
     * serie, y quien lo pintara podría tomarlo por cronológico. Quien la lee ordena cruzando con
     * `session`; para un orden estable y sin cruce está [allForExport].
     */
    @Query("SELECT * FROM transfer_test")
    fun observeAll(): Flow<List<TransferTestEntity>>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento. Agrupadas
     * por número de prueba, que es como se leen: una serie por prueba.
     */
    @Query("SELECT * FROM transfer_test ORDER BY probe, id")
    suspend fun allForExport(): List<TransferTestEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreTests(tests: List<TransferTestEntity>): List<Long>
}
