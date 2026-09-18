package app.lectio.trainer.navigation

import androidx.annotation.StringRes
import app.lectio.core.i18n.R as I18nR
import kotlinx.serialization.Serializable

// Destinos de primer nivel de docs/02 §4, con rutas tipadas (docs/10 §22a). En la fase 0
// todos salvo Home son pantallas vacías; cada uno pasa a su módulo :feature:* en la fase
// que lo estrena, y las subrutas (Reader, Comprehension, Summary…) llegan con él.

@Serializable
data object Home

@Serializable
data object Library

@Serializable
data object Import

@Serializable
data object Train

@Serializable
data object Drills

@Serializable
data object Stats

@Serializable
data object Experiments

@Serializable
data object Profile

@Serializable
data object Settings

/** Un destino accesible desde Home, con la cadena que lo nombra. */
internal data class TopLevelDestination(
    val route: Any,
    @StringRes val titleRes: Int,
)

/** En el orden de docs/02 §4. */
internal val TopLevelDestinations = listOf(
    TopLevelDestination(Library, I18nR.string.nav_library),
    TopLevelDestination(Import, I18nR.string.nav_import),
    TopLevelDestination(Train, I18nR.string.nav_train),
    TopLevelDestination(Drills, I18nR.string.nav_drills),
    TopLevelDestination(Stats, I18nR.string.nav_stats),
    TopLevelDestination(Experiments, I18nR.string.nav_experiments),
    TopLevelDestination(Profile, I18nR.string.nav_profile),
    TopLevelDestination(Settings, I18nR.string.nav_settings),
)
