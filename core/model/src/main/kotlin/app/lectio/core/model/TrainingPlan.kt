package app.lectio.core.model

// Tipos compartidos de la fase 6: la sesión de varios bloques (docs/07 §7.1–7.2) y los ejercicios
// independientes del texto (docs/07 §4–§5, docs/04 §8). Se guardan por su nombre, como el resto de
// enumeraciones de este módulo: renombrar una constante invalida los datos históricos; se añade al
// final. El diseño que los usa está en docs/07 §6.2 y §7.1–7.2.

/**
 * Qué clase de sesión es (`session.planKind`, v7). Decide cuántos pasos tiene su plan y quién los
 * escribe: una sesión [READING] tiene un solo paso, el 0, que el repositorio mantiene como espejo de
 * la propia sesión; las demás tienen el plan que escribe el dominio al empezarlas.
 */
enum class SessionPlanKind {
    /**
     * Una lectura de un texto: la libre, el modo 1, la del programa de la fase 5. Las filas anteriores
     * a la v7 llevan este valor, y es un hecho, no un centinela: hasta la v7 toda sesión leía un solo
     * texto con una sola configuración (G12).
     */
    READING,

    /** La sesión completa de docs/07 §7.1 (unos 27 minutos, orientativos). */
    FULL,

    /** La sesión corta de docs/07 §7.2 (unos 8 minutos). */
    SHORT,

    /** La línea base de docs/10 §84d: dos textos en el modo 1 con sus preguntas y dos ejercicios. */
    BASELINE,

    /**
     * Una sesión de una plaza de experimento (docs/08 §3): **una** lectura en la condición de su brazo y
     * sus preguntas, con el WPM y la configuración que congeló el preregistro.
     *
     * No es [READING] aunque lea un solo texto: una sesión `READING` tiene **un** paso, el 0, que el
     * repositorio mantiene como espejo de la fila, y esta tiene dos. Y no es [BASELINE], que arrastra sus
     * propias reglas —dos textos, sin nivel, y la referencia que se escribe una sola vez—.
     */
    EXPERIMENT,

    /**
     * Una ronda de pruebas de transferencia (docs/08 §4.1): las pruebas que tocan, en orden sorteado, con
     * dos pasos cada una. Como [EXPERIMENT], ni es una lectura de un texto ni es la línea base.
     */
    TRANSFER,
}

/** En qué punto está un paso del plan (`session_step.status`, v7). */
enum class StepStatus {
    /** Todavía no se ha terminado. Un paso de lectura interrumpido sigue aquí, con sus fragmentos. */
    PENDING,

    /** Terminado: la lectura llegó al final o se cerró, el ejercicio acabó, las preguntas se respondieron. */
    DONE,

    /** No se hizo y no se hará: el calentamiento saltado (docs/10 §120d) o unas preguntas sin nada que preguntar. */
    SKIPPED,
}

/**
 * Los diez ejercicios independientes del texto. Los seis primeros son los de procesamiento de docs/07
 * §5; los dos siguientes, el campo visual (§4) y las columnas de palabras sueltas (§4.1); los dos
 * últimos, la concordancia y la serie dispersa, de procesamiento también (docs/04 §8.2–§8.3). docs/03 §2.8
 * decía `FLASH_RECALL`, que no correspondía a ningún ejercicio, y le faltaba el «Recuento»: nace
 * [COUNTING] en su lugar (decidido al abrir la fase 6, sin datos guardados todavía).
 */
enum class DrillType {
    /** Elemento distinto: `casa casa CASO casa`. Escalera sobre la exposición. */
    ODD_ONE_OUT,

    /** Palabra objetivo entre distractores. Escalera sobre la exposición; la densidad, por nivel. */
    TARGET_DETECTION,

    /** Flash de números: se teclean. Escalera sobre la cantidad de cifras. */
    NUMBER_FLASH,

    /** Flash de letras: se teclean. Escalera sobre la cantidad de letras. */
    LETTER_FLASH,

    /** Recuento: una serie y «¿cuál salió tres veces?». Escalera sobre la longitud de la serie. */
    COUNTING,

    /** Flash de grupo de palabras y «¿qué recuerdas?». Escalera sobre el número de palabras. */
    WORD_GROUP_FLASH,

    /** Campo visual: detección excéntrica (docs/07 §4). Escalera sobre la excentricidad en grados. */
    VISUAL_FIELD,

    /** Columnas de palabras sueltas con guía de ritmo (docs/07 §4.1). Escalera sobre el ritmo. */
    COLUMN_SWITCH,

    /**
     * Concordancia: `los gatos negro` → «¿concuerdan?» (docs/04 §8.2, de los EPM de Turbo-Speed
     * Reader). Escalera sobre la exposición. Va detrás de los ocho de la fase 6: se guarda por su
     * nombre, y lo que lo leyera por su `ordinal` se movería (docs/09 G433).
     */
    AGREEMENT,

    /**
     * Serie dispersa: una serie que sale en casillas al azar de la pantalla y «¿cuál salió dos
     * veces?» (docs/04 §8.3, de los EO2–EO4 de Turbo-Speed Reader). Escalera sobre la exposición de
     * cada elemento.
     */
    SCATTERED_SERIES,
}

/**
 * Cómo se obtuvo la distancia ojo-pantalla de un ejercicio de campo visual (docs/10 §115d). Las
 * medidas con métodos distintos no se comparan en el mismo gráfico (docs/04 §8). En la fase 6 solo
 * existe [USER_ENTERED]; la cámara frontal espera a la fase 10.
 */
enum class EyeDistanceMethod {
    USER_ENTERED,
    FRONT_CAMERA,
}
