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
)

sealed interface PasteTextIntent {
    data class TitleChanged(val title: String) : PasteTextIntent

    data class TextChanged(val text: String) : PasteTextIntent

    data class GenreChanged(val genre: TextGenre) : PasteTextIntent

    data object Save : PasteTextIntent

    data object Back : PasteTextIntent
}
