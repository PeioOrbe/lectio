package app.lectio.feature.importer

import app.lectio.core.model.TextGenre

data class PasteTextUiState(
    val title: String = "",
    val text: String = "",
    val genre: TextGenre = TextGenre.DIVULGACION,
    /** Palabras aproximadas del texto pegado, contadas por espacios: el tokenizador cuenta al guardar. */
    val approxWords: Int = 0,
    val saving: Boolean = false,
    val error: PasteTextError? = null,
    /** El texto llegó compartido desde otra app (docs/05 §2.4, docs/10 §67b): se dice, para revisarlo. */
    val shared: Boolean = false,
) {
    val canSave: Boolean get() = text.isNotBlank() && !saving
}

enum class PasteTextError {
    EMPTY,
    FAILED,
}

/** Qué pasó al guardar: se navega al lector con este texto. */
data class PasteTextSaved(
    val textId: String,
    val alreadyExisted: Boolean,
    /** El primer trozo (`ImportOutcome.firstChunk`), por donde se empieza; null en un texto sin trozos. */
    val segmentId: String? = null,
    /** Estaba quitado de la biblioteca y ha vuelto (docs/03 §2.1). */
    val restored: Boolean = false,
)

sealed interface PasteTextIntent {
    data class TitleChanged(val title: String) : PasteTextIntent

    data class TextChanged(val text: String) : PasteTextIntent

    data class GenreChanged(val genre: TextGenre) : PasteTextIntent

    data object Save : PasteTextIntent

    data object Back : PasteTextIntent
}
