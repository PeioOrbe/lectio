package app.lectio.trainer.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import app.lectio.core.i18n.R as I18nR
import app.lectio.feature.home.HomeRoute
import app.lectio.feature.importer.PasteTextRoute
import app.lectio.feature.reader.CalibrationRoute
import app.lectio.feature.reader.ReaderRoute
import app.lectio.feature.settings.SettingsRoute

@Composable
fun LectioNavHost(navController: NavHostController = rememberNavController()) {
    NavHost(navController = navController, startDestination = Home) {
        composable<Home> {
            HomeRoute(
                onReadText = { textId -> navController.navigate(Reader(textId)) },
                onResumeSession = { sessionId, textId -> navController.navigate(Reader(textId, sessionId)) },
                onPasteText = { navController.navigate(Import) },
                onOpenSettings = { navController.navigate(Settings) },
            )
        }
        composable<Import> {
            PasteTextRoute(
                onSaved = { saved ->
                    // del texto recién pegado se pasa al lector; atrás desde ahí vuelve a Inicio
                    navController.navigate(Reader(saved.textId)) { popUpTo<Home>() }
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable<Reader> { entry ->
            val route = entry.toRoute<Reader>()
            ReaderRoute(
                textId = route.textId,
                sessionId = route.sessionId,
                onExit = { navController.popBackStack() },
                onOpenSettings = { navController.navigate(Settings) },
            )
        }
        composable<Calibration>(deepLinks = listOf(navDeepLink<Calibration>(basePath = CALIBRATION_DEEP_LINK))) {
            CalibrationRoute(onExit = { navController.popBackStack() })
        }
        composable<Settings> {
            SettingsRoute(
                onBack = { navController.popBackStack() },
                onOpenTimingCheck = { navController.navigate(Calibration) },
            )
        }
        composable<Library> { PendingScreen(I18nR.string.nav_library) }
        composable<Train> { PendingScreen(I18nR.string.nav_train) }
        composable<Drills> { PendingScreen(I18nR.string.nav_drills) }
        composable<Stats> { PendingScreen(I18nR.string.nav_stats) }
        composable<Experiments> { PendingScreen(I18nR.string.nav_experiments) }
        composable<Profile> { PendingScreen(I18nR.string.nav_profile) }
    }
}

/** Pantalla vacía de un destino que todavía no tiene su módulo :feature:*. */
@Composable
private fun PendingScreen(@StringRes titleRes: Int) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = stringResource(titleRes), style = MaterialTheme.typography.headlineMedium)
            Text(text = stringResource(I18nR.string.common_screen_pending), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** `adb shell am start -a android.intent.action.VIEW -d lectio://calibration` abre el bloque de calibración. */
private const val CALIBRATION_DEEP_LINK = "lectio://calibration"
