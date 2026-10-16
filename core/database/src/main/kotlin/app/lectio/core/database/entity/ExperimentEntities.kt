package app.lectio.core.database.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.TextGenre
import java.time.Instant

/**
 * Un experimento **preregistrado** (docs/03 §2.9, docs/08 §2): qué se compara, qué se espera y en qué
 * condiciones, escrito **antes** de la primera sesión. Nace en la **v10** (fase 8).
 *
 * **La fila nace al pulsar «Empezar», y no antes.** docs/10 §129a pide el preregistro «bloqueado tras
 * empezar», y aquí no se implementa como un candado que se echa después sino como la **ausencia del
 * momento** en que [hypothesis] y [prediction] fueran editables: no hay borrador, así que no existe
 * una versión anterior de la fila que alguien pudiera corregir. Lo que lo garantiza es que ninguna
 * consulta de [app.lectio.core.database.dao.ExperimentDao] las escribe —ni `@Update`, ni
 * `@Insert(REPLACE)`, y sus dos únicas sentencias `UPDATE` sobre esta tabla tocan [endedAt] y
 * [conclusion]—, no una bandera que haya que mirar. El preregistro casero es la única defensa
 * realista contra el «ya me lo imaginaba» retrospectivo (docs/08 §2), y una defensa que se pueda
 * editar no defiende de nada.
 *
 * **Tres desviaciones de docs/03 §2.9**, las tres deliberadas:
 * 1. **La predicción se guarda estructurada** ([prediction]) y no como la prosa `predictedOutcome`
 *    del documento. El informe de docs/08 §3.2 tiene que decir «se cumple» o «no se cumple», y una
 *    predicción en prosa no se puede comprobar. Guardar las dos —prosa y estructura— sería el defecto
 *    docs/09 G309 otra vez: dos casas para el mismo hecho, que pueden contradecirse. La prosa la
 *    **redacta** la pantalla desde la estructura. La [hypothesis] sí es prosa libre: es cualitativa y
 *    no la comprueba nadie.
 * 2. **No hay tabla `experiment_arm`**, que el diagrama de docs/03 §1 pinta. Un brazo **es un modo de
 *    lectura** —los cinco experimentos de docs/08 §3 comparan modos—, así que [arms] es una lista de
 *    nombres de `ReadingMode` en esta misma fila, y lo que una tabla de brazos tendría que guardar
 *    —qué lee cada sesión de cada brazo— es justo [ExperimentSlotEntity], que además reserva el texto.
 * 3. **No congela un `SessionConfigSnapshot`.** Congela solo lo que **define la condición**
 *    ([targetWpm], [chunkWordsPerFixation]); de que ningún otro ajuste se moviera a mitad del
 *    experimento se encarga el informe, comparando los snapshots de sus sesiones y **diciendo cuántas
 *    divergen**. Prevención donde define la condición, detección para lo demás: son 56 columnas que no
 *    se escriben y un hecho que no se puede contradecir consigo mismo.
 *
 * **Un experimento en curso como máximo**, y no lo puede garantizar el esquema: SQLite tiene índices
 * parciales pero Room no los declara, así que no hay forma de pedir «único con `endedAt IS NULL`». Lo
 * garantiza `ExperimentDao.preregister` dentro de su transacción, en un solo sitio y con su test. Dos
 * experimentos a la vez intercalarían sus condiciones y arruinarían los dos.
 *
 * **Qué significa que la tabla esté vacía:** «no se ha preregistrado ningún experimento», y **no**
 * «no se ha experimentado». El experimento A de docs/08 §3 es la línea base y no se preregistra
 * —vive en `user_profile` y en las sesiones `BASELINE`—, y una sesión de entrenamiento suelta tampoco
 * deja fila aquí. Quien lo pinte no puede leer una tabla vacía como «nunca se comparó nada».
 *
 * **Ninguna columna de resultado, de ninguna clase.** No hay valor p ni intervalo de confianza
 * (docs/10 §131b: el informe compara la diferencia con la dispersión propia), no hay ganador
 * (§132b: lo interpreta el usuario en [conclusion]) y no hay ningún WPM ni ninguna comprensión: los
 * de cada sesión están en `session` y en `session_step`, donde cada WPM va al lado de su comprensión
 * (CLAUDE.md, regla 2). El informe se recalcula desde las sesiones del experimento cada vez que se
 * abre, así que no puede envejecer respecto de ellas.
 *
 * **Sin índices**: son un puñado de filas —una por experimento— y las consultas las recorren. La
 * única que filtra, `runsInProgress`, lo hace sobre esa misma decena de filas.
 */
@Entity(tableName = "experiment_run")
data class ExperimentRunEntity(
    @PrimaryKey val id: String,
    /**
     * De cuál de los cinco de docs/08 §3 salió, que es lo que permite agrupar dos ejecuciones del
     * mismo experimento hechas en meses distintos.
     *
     * En la práctica las filas son de B y D, los dos de la v1 (docs/10 §176d): A es la línea base y no
     * se preregistra, C se retiró de la v1 —sin fuente de datos— y E queda preconfigurado sin poderse
     * empezar. La columna no lo impide y **ninguna consulta lo comprueba**: es el catálogo de
     * `:core:model` quien dice qué se puede ejecutar, y esta fila solo dice de dónde se copió.
     */
    val templateId: ExperimentId,
    /** El nombre que le puso el usuario («¿Me sirve el ORP?», docs/08 §2). Prosa suya, no traducible. */
    val name: String,
    /**
     * La hipótesis, en las palabras del usuario y **sin estructura**: es cualitativa y no la comprueba
     * nadie, al contrario que [prediction]. Se escribe antes de la primera sesión y no se reescribe
     * nunca (ver el KDoc de la clase).
     *
     * Vacía es un valor que la base admite y que el preregistro no debería dejar pasar; esa guarda es
     * del caso de uso, no del esquema: una cadena en blanco no se distingue en SQL de una hipótesis
     * escrita en dos palabras.
     */
    val hypothesis: String,
    /** `WITHIN_SUBJECT_COUNTERBALANCED` (ABBA, docs/08 §3.1). No es nulo: A, el único sin diseño, no se preregistra. */
    val design: ExperimentDesign,
    /**
     * Los brazos, como **nombres de `ReadingMode`** y en el orden en que se preregistraron, que es el
     * que el informe usa para las columnas de su tabla. Dos, en los cinco experimentos base.
     *
     * Son nombres y no el enum por lo mismo que `session.role`: un modo que dejara de existir tiene que
     * poder leerse de una fila vieja sin que Room falle al convertirla, y un experimento de hace un año
     * sigue describiendo lo que comparó aunque hoy ese modo no se pueda elegir. Room los guarda como
     * JSON con el convertidor de `List<String>` de [app.lectio.core.database.Converters].
     */
    val arms: List<String>,
    /**
     * Cuántas sesiones por brazo se planificaron: 12 (docs/10 §130b), **sin parada anticipada**. Es
     * parte del preregistro y no un objetivo que se ajuste por el camino; cuántas se han hecho de
     * verdad lo dicen las plazas cumplidas ([ExperimentSlotEntity.sessionId] no nulo).
     */
    val plannedSessionsPerArm: Int,
    /**
     * La semilla del reparto: el contrapeso ABBA y el emparejamiento de textos por dificultad de
     * docs/08 §3.1 salen de ella con `SplitMix64Random`, que es reproducible entre versiones de Kotlin
     * —`Random(seed)` no garantiza su secuencia— y el mismo generador que el reparto A/B del ORP
     * (docs/09 G20). Se guarda porque nada de lo que sortea puede quedar sin semilla (CLAUDE.md,
     * convenciones): con ella y con [plannedSessionsPerArm] el reparto de las plazas se vuelve a
     * calcular igual dos años después.
     */
    val textAssignmentSeed: Long,
    /**
     * El género del que salen todos los textos del experimento (docs/08 §2, «Género Divulgación»).
     * Uno solo y congelado: con dos géneros, la diferencia entre brazos y la diferencia entre géneros
     * no se podrían separar con 12 sesiones por condición.
     */
    val genre: TextGenre,
    /**
     * El WPM objetivo de los brazos con ritmo impuesto, congelado al preregistrar. Es lo que hace
     * comparables los dos brazos de B y de D —«mismo WPM objetivo», «mismo WPM nominal» (docs/08 §3)—,
     * y moverlo a mitad del experimento cambiaría la condición sin que la fila lo dijera.
     *
     * Es un **objetivo, no un resultado**, así que verlo solo no incumple la regla 2 (docs/10 §179a);
     * el WPM real de cada sesión va en `session`, al lado de su comprensión. En el brazo del modo 1 no
     * hay ritmo que imponer: el número se guarda igual, porque define la condición del otro brazo.
     */
    val targetWpm: Int,
    /**
     * Las palabras por fijación del brazo con grupos (modo 4); null cuando ningún brazo agrupa, que es
     * todo experimento menos D. Define la condición como [targetWpm]: D compara el modo 4 contra el
     * modo 2 al mismo WPM nominal, y un grupo de dos o de tres no es la misma condición.
     *
     * Null es un valor legítimo y no un centinela: la tabla nace vacía en la v10 y no hay ninguna fila
     * antigua cuyo valor se desconozca.
     */
    val chunkWordsPerFixation: Int?,
    /**
     * El móvil en que se preregistró, tal como lo describe `deviceContext` (`:core:ui`): fabricante, un
     * espacio y modelo (`DeviceModel.of`, «Google Pixel 7»), el mismo formato que `session.deviceModel`.
     * **Un experimento vale en un solo dispositivo** (docs/10 §14a): el timing y la pantalla forman
     * parte de la condición, y comparar dos brazos leídos en dos móviles mide también el cambio de móvil.
     *
     * Nada en esta tabla impide que una sesión del experimento se lea en otro móvil: aquí solo consta
     * en qué móvil se preregistró. La detección le toca al informe, que tiene que dejar fuera de las
     * series las lecturas de otro móvil y contarlas aparte (`ExperimentReport.otherDevice`). Es la misma
     * división de trabajo que con los snapshots: prevención donde define la condición, detección en el
     * informe.
     */
    val deviceModel: String,
    /** La versión de la app al preregistrar: un cambio del lector a mitad del experimento se puede ver. */
    val appVersionCode: Int,
    /**
     * Cuándo se preregistró, que es cuándo empezó: sin borrador no hay dos instantes que distinguir.
     * Reloj de pared, y es por él por el que se ordenan los experimentos.
     */
    val startedAt: Instant,
    /**
     * Cuándo se cerró; **null = en curso**, que es lo que cuenta `runsInProgress` y lo que reserva los
     * textos de sus plazas sin leer. Lo escribe `finish`, que no vuelve a cerrar uno cerrado ni le
     * mueve la fecha: reabrir un experimento para añadirle sesiones sería decidir el final mirando los
     * datos, que es exactamente lo que el preregistro existe para impedir.
     */
    val endedAt: Instant?,
    /**
     * La conclusión, en las palabras del usuario; null mientras no la haya escrito, y eso es «sin
     * interpretar» y no un resultado neutro. La app no declara ganador (docs/10 §132b): pone los
     * números y quien investiga los interpreta.
     *
     * **Es la única columna de la fila que se reescribe** (`setConclusion`), y tiene motivo: es una
     * interpretación y no una medida. Cambiar de opinión sobre lo que significan unos datos es
     * legítimo; cambiar la predicción después de verlos, no.
     */
    val conclusion: String?,
    /**
     * La predicción, estructurada para que el informe pueda decidir si se cumple (docs/08 §3.2, y las
     * tres desviaciones en el KDoc de la clase). Va `@Embedded` con prefijo `pred_`, como la
     * configuración congelada de `session`: sus cuatro columnas son de esta fila y no de otra tabla,
     * porque no tienen vida propia ni se consultan sin ella.
     *
     * Se escribe antes de la primera sesión y no se reescribe nunca. `PredictedOutcome.coherentWith`
     * comprueba que el brazo favorecido sea uno de [arms], y lo comprueba **quien preregistra**, no
     * esta fila: una fila que llega de un volcado ajeno la lee la restauración, y una comprobación
     * aquí haría estallar una consulta de Room en vez de rechazar el fichero.
     */
    @Embedded(prefix = "pred_") val prediction: PredictedOutcome,
)

/**
 * Una **plaza** de un experimento: la sesión número *n* del brazo *X* lee este trozo de este texto.
 * Nace en la **v10** (fase 8), y es lo que en el diagrama de docs/03 §1 hacía de tabla de brazos.
 *
 * Se escriben **todas al preregistrar**, en la misma transacción que
 * [ExperimentRunEntity]: el reparto es el contrapeso ABBA y el emparejamiento por dificultad de
 * docs/08 §3.1, que se calculan de una vez desde [ExperimentRunEntity.textAssignmentSeed]. Decidir el
 * texto de la sesión siguiente cuando le toca sería decidirlo sabiendo cómo van las anteriores.
 *
 * **Reserva y cumplimiento.** Mientras [sessionId] es nulo la plaza está sin cumplir y su [segmentId]
 * queda **reservado**: el plan de entrenamiento no puede gastarlo, porque docs/08 §4.2 y docs/06 §1
 * piden variantes nunca usadas y un trozo leído antes ya no sirve de material nuevo. Quien la cumple
 * escribe [sessionId] con `linkSession`, que no reasigna una plaza ya cumplida.
 *
 * **Los tres índices únicos compran invariantes y no velocidad**, que con 24 filas por experimento no
 * hace falta:
 * - `(runId, sessionIndex)`: el reparto es idempotente. Escribirlo dos veces —la app muere entre la
 *   fila del experimento y sus plazas— falla en vez de duplicar el plan.
 * - `(runId, segmentId)`: **ningún texto se lee dos veces dentro de un experimento**. Un trozo
 *   repetido entre los dos brazos convertiría la segunda lectura en una relectura, y la comparación
 *   mediría memoria del texto. Va por experimento y no por tabla, y **entre dos experimentos no lo
 *   garantiza nadie**: ni este índice ni la regla de uno en curso, porque un experimento cerrado sin
 *   leer sus plazas suelta sus trozos (`reservedSegmentIds` solo reserva los de los que siguen
 *   abiertos). Y no hace falta que nadie lo garantice: lo que contaminaría la comparación es **leer**
 *   dos veces el mismo texto, y un trozo ya leído no se lo da a nadie el reparto, que solo elige entre
 *   los que no se han leído (docs/06 §1).
 * - `(sessionId)`: **una sesión no puede cumplir dos plazas**, y por tanto no puede contar en los dos
 *   brazos. SQLite admite varios nulos en un índice único, así que las 24 plazas sin cumplir de un
 *   experimento recién preregistrado no se estorban entre sí.
 *
 * **Claves ajenas.** [runId] sí lo es, con `CASCADE`: una plaza no significa nada sin su experimento y
 * las dos se escriben en la misma transacción. [textId] y [segmentId] **no**, como en el resto de las
 * tablas que apuntan a un texto: la plaza guarda lo que se **planificó**, y si el texto se quita de la
 * biblioteca el plan sigue diciendo qué se pensaba leer. [sessionId] tampoco, como todas las tablas
 * que apuntan a `session`.
 *
 * **Qué significa que la tabla esté vacía:** que no hay ningún experimento preregistrado, ni en curso
 * ni cerrado. No existe el caso «experimento sin plazas»: las plazas entran con él o no entra ninguno.
 *
 * **Lo que esta tabla no escribe.** `session.experimentRunId` y `session.experimentArm` existen desde
 * la v1 y dicen lo mismo desde el otro lado, para quien lea una sesión sin pasar por aquí. Aquí está
 * el **plan** —escrito antes, con su texto reservado— y allí queda anotado en la sesión lo que de hecho
 * se leyó. Quien cumpla una plaza tiene que escribir las dos cosas en la misma transacción: si no,
 * son dos casas del mismo hecho que pueden contradecirse (docs/09 G309).
 */
@Entity(
    tableName = "experiment_slot",
    foreignKeys = [
        ForeignKey(ExperimentRunEntity::class, ["id"], ["runId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["runId", "sessionIndex"], unique = true),
        Index(value = ["runId", "segmentId"], unique = true),
        Index(value = ["sessionId"], unique = true),
    ],
)
data class ExperimentSlotEntity(
    @PrimaryKey val id: String,
    val runId: String,
    /**
     * El número de orden de la plaza dentro del experimento, desde 0: es la posición en la secuencia
     * ABBA, así que dice **cuándo** toca y no solo cuántas van. Con dos brazos y 12 sesiones por brazo
     * son 24 plazas, 0..23.
     */
    val sessionIndex: Int,
    /** El nombre del `ReadingMode` del brazo, uno de [ExperimentRunEntity.arms]. */
    val arm: String,
    /** El texto planificado. No es clave ajena; ver el KDoc de la clase. */
    val textId: String,
    /**
     * El trozo planificado (`text_segment.id`), que es la unidad que se lee y la que se equipara por
     * dificultad (docs/08 §3.1): un libro no es homogéneo, y la dificultad del texto entero no dice la
     * del trozo. Mientras [sessionId] sea nulo, este trozo está reservado.
     */
    val segmentId: String,
    /**
     * La sesión que cumplió la plaza; **null = sin cumplir**, que es lo que la reserva. Nulo es un valor
     * legítimo y no un centinela: al preregistrar lo son las 24.
     *
     * Una plaza cumplida no se reasigna: `linkSession` lleva `AND sessionId IS NULL`, así que repetir
     * el cierre de una sesión no mueve la plaza a otra y devuelve 0 filas tocadas, que es como quien
     * llama distingue «hecho» de «ya estaba».
     */
    val sessionId: String?,
)
