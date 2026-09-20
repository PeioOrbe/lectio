package app.lectio.qgen.curated

import app.lectio.core.model.QualityTier
import app.lectio.core.model.corpus.CorpusQuestionSet
import java.security.MessageDigest

/**
 * **Quién decide que un conjunto del corpus es de calidad A** (docs/06 §2.4).
 *
 * Una persona, y nadie más. Ni el validador de `:tools:corpus-authoring`, que comprueba la forma
 * y lo dice en cada pasada, ni un LLM: un ítem que bendice una máquina se queda en **B**. Y la
 * distinción no es de etiqueta, es de uso: la regla de oro de docs/06 §1 deja fuera de una línea
 * base, una transferencia o un experimento todo lo que no sea A.
 *
 * Además de la firma se comprueba **el texto**. `CorpusQuestionSet.textSha256` es el hash del
 * cuerpo que se revisó; si el texto ha cambiado desde entonces, aunque sea una coma, la revisión
 * ya no se refiere a este texto y el conjunto vuelve a B. Sin esa comprobación la firma sería un
 * campo que se copia y pega.
 */
object CuratedQuality {

    /**
     * La calidad de un conjunto **para este texto**. Devuelve [QualityTier.A] solo si lo firmó
     * alguien y el hash del cuerpo coincide con el que firmó.
     */
    fun tierOf(
        set: CorpusQuestionSet,
        text: String,
    ): QualityTier = when {
        set.reviewedBy.isNullOrBlank() -> QualityTier.B
        set.textSha256.isNullOrBlank() -> QualityTier.B
        !set.textSha256.equals(sha256(text), ignoreCase = true) -> QualityTier.B
        else -> QualityTier.A
    }

    /**
     * Por qué un conjunto firmado no llega a A. `null` cuando sí llega o cuando ni siquiera está
     * firmado, que no es un problema sino un borrador.
     */
    fun demotionReason(
        set: CorpusQuestionSet,
        text: String,
    ): String? = when {
        set.reviewedBy.isNullOrBlank() -> null
        set.textSha256.isNullOrBlank() ->
            "la variante ${set.variant} la firma ${set.reviewedBy} pero no dice sobre qué texto"

        !set.textSha256.equals(sha256(text), ignoreCase = true) ->
            "el texto ha cambiado desde que ${set.reviewedBy} revisó la variante ${set.variant}"

        else -> null
    }

    /** En minúsculas, como lo escribe el fichero. */
    fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> HEX[byte.toInt() shr NIBBLE and LOW_NIBBLE] + HEX[byte.toInt() and LOW_NIBBLE] }

    private val HEX = "0123456789abcdef".map { it.toString() }

    private const val NIBBLE = 4
    private const val LOW_NIBBLE = 0xF
}
