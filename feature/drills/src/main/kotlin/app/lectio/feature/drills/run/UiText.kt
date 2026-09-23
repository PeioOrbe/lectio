package app.lectio.feature.drills.run

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/** Un texto de la pantalla por sus recursos, para que las funciones que lo eligen sean puras y se prueben. */
sealed interface UiText {
    data class Res(
        @StringRes val res: Int,
        val args: List<Any> = emptyList(),
    ) : UiText

    data class Plural(
        @PluralsRes val res: Int,
        val count: Int,
        val args: List<Any> = listOf(count),
    ) : UiText
}

@Suppress("SpreadOperator") // unos pocos argumentos, una vez por recomposición
@Composable
fun UiText.resolve(): String = when (this) {
    is UiText.Res -> stringResource(res, *args.toTypedArray())
    is UiText.Plural -> pluralStringResource(res, count, *args.toTypedArray())
}
