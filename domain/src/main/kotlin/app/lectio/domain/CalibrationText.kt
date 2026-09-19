package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import java.time.Instant

/**
 * El bloque de calibración de docs/08 §7: 200 palabras a 400 WPM. El texto es fijo y sin cifras,
 * para que cada dispositivo se verifique con el mismo material; no está en la biblioteca y no
 * deja sesión. Un párrafo, frases de longitud variada, vocabulario corriente.
 */
object CalibrationText {
    const val ID = "calibration"
    const val WPM = 400
    const val WORDS = 200

    const val CONTENT: String =
        "La sala estaba en silencio y la luz de la tarde entraba por la ventana grande. Sobre la mesa había " +
            "un libro abierto, una taza vacía y un cuaderno con notas escritas a lápiz. Nadie tenía prisa. El reloj " +
            "de la pared marcaba las horas sin ruido, y el gato dormía en la silla. Fuera, en la calle, pasaban " +
            "pocos coches, y el viento movía las hojas de los árboles con calma. Ella leía despacio, línea a " +
            "línea, y de vez en cuando levantaba la vista para pensar en lo que acababa de leer. Cada página traía " +
            "una idea nueva, y cada idea pedía su tiempo. Cuando terminó el capítulo, cerró el libro con cuidado y " +
            "apuntó dos frases en el cuaderno. Después abrió la ventana del todo. El aire fresco olía a lluvia " +
            "reciente y a pan del horno de la esquina. Pensó en la cena, en la carta que debía escribir a su " +
            "hermana y en el paseo de la mañana siguiente. Luego volvió a la mesa, encendió la lámpara pequeña y " +
            "siguió leyendo hasta que la luz de fuera se apagó del todo. La casa entera parecía respirar con " +
            "ella, tranquila, mientras las palabras seguían su camino."

    /** El registro que el lector espera; el título no se enseña en ninguna pantalla. */
    fun record(): TextRecord = TextRecord(
        id = ID, title = "Bloque de calibración", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "", contentHash = ID, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.CURATED, wordCount = WORDS, charCount = CONTENT.length, syllableCount = 0,
        sentenceCount = 0, paragraphCount = 1, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
        meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0, ocrUsed = false,
        extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = true,
    )
}
