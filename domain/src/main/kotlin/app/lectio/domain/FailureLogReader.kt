package app.lectio.domain

/**
 * Leer el registro local de fallos (docs/10 §30b: «los fallos a un fichero local», sin telemetría). Lo
 * escribe `FailureLog`, en `:data:sessions`, y lo lee Ajustes → Diagnóstico.
 *
 * **Un puerto y no la clase de datos**: así la pantalla de Ajustes depende de esta interfaz de `:domain` y
 * no ensancha su dependencia de la capa de datos, que su `build.gradle.kts` ya trata como deuda acotada.
 *
 * Lo que devuelve son solo **tipos de excepción, marcos de pila e instantes**: nunca el mensaje de un fallo,
 * que puede llevar texto del libro (el de un analizador de JSON, por ejemplo, arrastra un trozo de la
 * respuesta del modelo). El texto no sale del móvil salvo que el lector lo comparta.
 */
interface FailureLogReader {
    /** El registro entero, o null si no hay ninguno o no se pudo leer. Nunca lanza. */
    suspend fun read(): String?
}
