package app.lectio.trainer.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR

@Composable
fun LectioNavHost(navController: NavHostController = rememberNavController()) {
    NavHost(navController = navController, startDestination = Home) {
        composable<Home> {
            HomeScreen(onOpen = { destination -> navController.navigate(destination.route) })
        }
        composable<Library> { PendingScreen(I18nR.string.nav_library) }
        composable<Import> { PendingScreen(I18nR.string.nav_import) }
        composable<Train> { PendingScreen(I18nR.string.nav_train) }
        composable<Drills> { PendingScreen(I18nR.string.nav_drills) }
        composable<Stats> { PendingScreen(I18nR.string.nav_stats) }
        composable<Experiments> { PendingScreen(I18nR.string.nav_experiments) }
        composable<Profile> { PendingScreen(I18nR.string.nav_profile) }
        composable<Settings> { PendingScreen(I18nR.string.nav_settings) }
    }
}

/** Inicio provisional: la lista de destinos, para comprobar que la navegación funciona. */
@Composable
private fun HomeScreen(onOpen: (TopLevelDestination) -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(I18nR.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
            )
            TopLevelDestinations.forEach { destination ->
                OutlinedButton(onClick = { onOpen(destination) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(destination.titleRes))
                }
            }
        }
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

@Preview
@Composable
private fun HomeScreenPreview() {
    LectioTheme(dynamicColor = false) {
        HomeScreen(onOpen = {})
    }
}
